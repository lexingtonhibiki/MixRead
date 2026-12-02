package io.legado.app.data.mixread

import android.content.Context
import android.content.SharedPreferences
import io.legado.app.domain.mixread.MixReadSettings
import io.legado.app.domain.mixread.MixReadSettingsGateway
import io.legado.app.domain.mixread.MixReadWordState
import io.legado.app.domain.mixread.MixReadReviewState
import io.legado.app.domain.mixread.MixReadReviewItem
import io.legado.app.domain.mixread.MixReadReviewProgress
import io.legado.app.domain.mixread.MixReadVocabulary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import splitties.init.appCtx

object MixReadRepository : MixReadSettingsGateway {

    private val lock = Any()

    private val preferences: SharedPreferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appCtx.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    }

    private val mutableSettings: MutableStateFlow<MixReadSettings> by lazy(
        LazyThreadSafetyMode.SYNCHRONIZED,
    ) {
        MutableStateFlow(readSettings())
    }

    private val mutableWordStates: MutableStateFlow<Map<String, MixReadWordState>> by lazy(
        LazyThreadSafetyMode.SYNCHRONIZED,
    ) {
        MutableStateFlow(readWordStates())
    }

    override val currentSettings: MixReadSettings
        get() = mutableSettings.value

    override val settings: StateFlow<MixReadSettings> by lazy {
        mutableSettings.asStateFlow()
    }

    override val wordStates: StateFlow<Map<String, MixReadWordState>> by lazy {
        mutableWordStates.asStateFlow()
    }

    private val mutableReviewState by lazy { MutableStateFlow(readReviewState()) }
    override val reviewState: StateFlow<MixReadReviewState> by lazy { mutableReviewState.asStateFlow() }

    internal fun exportBackup(): String = synchronized(lock) {
        MixReadBackupSnapshot(
            version = MixReadBackupSnapshot.VERSION,
            settings = readSettings(),
            wordStates = mutableWordStates.value,
            reviewState = mutableReviewState.value,
        ).encode()
    }

    internal suspend fun restoreBackup(snapshot: MixReadBackupSnapshot) {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                check(
                    preferences.edit()
                        .write(snapshot.settings)
                        .putString(KEY_WORD_STATES, snapshot.wordStates.toJson().toString())
                        .putString(KEY_REVIEW_STATE, reviewJson(snapshot.reviewState).toString())
                        .commit(),
                ) { "无法保存恢复的 MixRead 数据" }
                mutableSettings.value = snapshot.settings
                mutableWordStates.value = snapshot.wordStates
                mutableReviewState.value = snapshot.reviewState
            }
        }
    }

    override suspend fun updateReviewState(transform: (MixReadReviewState) -> MixReadReviewState) {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val updated = transform(mutableReviewState.value)
                check(preferences.edit().putString(KEY_REVIEW_STATE, reviewJson(updated).toString()).commit())
                mutableReviewState.value = updated
            }
        }
    }

    private fun itemJson(item: MixReadReviewItem): JSONObject = JSONObject()
        .put("attemptId", item.attemptId).put("wordId", item.wordId)
        .put("context", item.context).put("remedial", item.remedial)

    private fun parseItem(json: JSONObject): MixReadReviewItem = MixReadReviewItem(
        json.getString("attemptId"), json.getString("wordId"), json.optString("context"), json.optBoolean("remedial"),
    )

    private fun reviewJson(state: MixReadReviewState): JSONObject = JSONObject().apply {
        put("queue", JSONArray().apply { state.queue.forEach { put(itemJson(it)) } })
        state.current?.let { current -> put("current", JSONObject().put("item", itemJson(current.item))
            .put("phase", current.phase).put("answeredCorrect", current.answeredCorrect ?: JSONObject.NULL)) }
        put("pendingWords", JSONObject(state.pendingWords))
        put("effectiveSeconds", state.effectiveSeconds).put("creditedPageKeys", JSONArray(state.creditedPageKeys))
        put("lastPromptAtMillis", state.lastPromptAtMillis).put("promptCooldownUntilMillis", state.promptCooldownUntilMillis)
        put("skipCount", state.skipCount).put("completed", state.completed).put("total", state.total)
    }

    private fun readReviewState(): MixReadReviewState = runCatching {
        val json = JSONObject(preferences.getString(KEY_REVIEW_STATE, "{}").orEmpty())
        val queue = json.optJSONArray("queue") ?: JSONArray()
        val keys = json.optJSONArray("creditedPageKeys") ?: JSONArray()
        val pending = json.optJSONObject("pendingWords") ?: JSONObject()
        val current = json.optJSONObject("current")
        MixReadReviewState(
            queue = List(queue.length().coerceAtMost(8)) { parseItem(queue.getJSONObject(it)) },
            current = current?.let { MixReadReviewProgress(parseItem(it.getJSONObject("item")),
                it.optString("phase", "question"), if (it.isNull("answeredCorrect")) null else it.getBoolean("answeredCorrect")) },
            pendingWords = pending.keys().asSequence().take(100).associateWith { pending.getString(it) },
            effectiveSeconds = json.optDouble("effectiveSeconds", 0.0).coerceAtLeast(0.0),
            creditedPageKeys = List(keys.length().coerceAtMost(256)) { keys.getString(it) },
            lastPromptAtMillis = json.optLong("lastPromptAtMillis"),
            promptCooldownUntilMillis = json.optLong("promptCooldownUntilMillis"),
            skipCount = json.optInt("skipCount"), completed = json.optInt("completed"), total = json.optInt("total"),
        )
    }.getOrDefault(MixReadReviewState())

    override suspend fun update(transform: (MixReadSettings) -> MixReadSettings) {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val updated = transform(mutableSettings.value).let { candidate ->
                    candidate.copy(
                        level = candidate.level.coerceIn(1, 4),
                        hintScale = MixReadSettings.normalizeHintScale(candidate.hintScale),
                        hintSpacingEm = MixReadSettings.normalizeHintSpacingEm(candidate.hintSpacingEm),
                        protectedWords = candidate.protectedWords.toSet(),
                        domain = MixReadVocabulary.resolve(candidate.domain).id,
                    )
                }
                check(preferences.edit().write(updated).commit()) {
                    "Could not persist MixRead settings"
                }
                mutableSettings.value = updated
            }
        }
    }

    override suspend fun updateWordState(
        wordId: String,
        transform: (MixReadWordState) -> MixReadWordState,
    ) {
        require(wordId.isNotBlank()) { "Word ID must not be blank" }
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val updated = mutableWordStates.value.toMutableMap().apply {
                    this[wordId] = transform(getValueOrDefault(wordId))
                }.toMap()
                check(
                    preferences.edit()
                        .putString(KEY_WORD_STATES, updated.toJson().toString())
                        .commit(),
                ) { "Could not persist MixRead word state" }
                mutableWordStates.value = updated
            }
        }
    }

    private fun readSettings(): MixReadSettings = with(preferences) {
        MixReadSettings(
            enabled = getBoolean(KEY_ENABLED, true),
            level = getInt(KEY_LEVEL, 1).coerceIn(1, 4),
            hints = getBoolean(KEY_HINTS, true),
            hintScale = MixReadSettings.normalizeHintScale(getFloat(KEY_HINT_SCALE, MixReadSettings.DEFAULT_HINT_SCALE)),
            hintSpacingEm = MixReadSettings.normalizeHintSpacingEm(getFloat(KEY_HINT_SPACING_EM, MixReadSettings.DEFAULT_HINT_SPACING_EM)),
            autoSpeak = getBoolean(KEY_AUTO_SPEAK, false),
            protectedWords = getStringSet(KEY_PROTECTED_WORDS, emptySet())
                .orEmpty()
                .toSet(),
            domain = MixReadVocabulary.resolve(getString(KEY_DOMAIN, null)).id,
            reviewEnabled = getBoolean("review_enabled", true),
            reviewVoice = getBoolean("review_voice", true),
            reviewMinutes = getInt("review_minutes", 8).coerceIn(1, 30),
        )
    }

    private fun readWordStates(): Map<String, MixReadWordState> = runCatching {
        val json = JSONObject(preferences.getString(KEY_WORD_STATES, "{}").orEmpty())
        buildMap {
            val keys = json.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                if (id.isBlank()) continue
                val value = json.optJSONObject(id) ?: continue
                val exposures = value.optInt("exposures", 0).coerceAtLeast(0)
                val correct = value.optInt("correct", 0).coerceAtLeast(0)
                put(
                    id,
                    MixReadWordState(
                        exposures = exposures,
                        correct = correct,
                        familiar = value.optBoolean("familiar", false),
                        dueMillis = value.optLong("dueMillis", Long.MAX_VALUE),
                        streak = value.optInt("streak", 0).coerceAtLeast(0),
                        intervalMillis = value.optLong("intervalMillis", 0).coerceAtLeast(0),
                        lastReviewAttemptId = value.optString("lastReviewAttemptId"),
                        lastReviewAttemptCorrect = if (value.isNull("lastReviewAttemptCorrect")) null else value.getBoolean("lastReviewAttemptCorrect"),
                        lastExposurePageKey = value.optString("lastExposurePageKey"),
                    ),
                )
            }
        }
    }.getOrDefault(emptyMap())

    private fun Map<String, MixReadWordState>.toJson(): JSONObject = JSONObject().also { json ->
        forEach { (id, state) ->
            json.put(
                id,
                JSONObject()
                    .put("exposures", state.exposures)
                    .put("correct", state.correct)
                    .put("familiar", state.familiar)
                    .put("dueMillis", state.dueMillis)
                    .put("streak", state.streak).put("intervalMillis", state.intervalMillis)
                    .put("lastReviewAttemptId", state.lastReviewAttemptId)
                    .put("lastReviewAttemptCorrect", state.lastReviewAttemptCorrect ?: JSONObject.NULL)
                    .put("lastExposurePageKey", state.lastExposurePageKey),
            )
        }
    }

    private fun Map<String, MixReadWordState>.getValueOrDefault(wordId: String) =
        get(wordId) ?: MixReadWordState()

    private fun SharedPreferences.Editor.write(settings: MixReadSettings): SharedPreferences.Editor =
        putBoolean(KEY_ENABLED, settings.enabled)
            .putInt(KEY_LEVEL, settings.level.coerceIn(1, 4))
            .putBoolean(KEY_HINTS, settings.hints)
            .putFloat(KEY_HINT_SCALE, MixReadSettings.normalizeHintScale(settings.hintScale))
            .putFloat(KEY_HINT_SPACING_EM, MixReadSettings.normalizeHintSpacingEm(settings.hintSpacingEm))
            .putBoolean(KEY_AUTO_SPEAK, settings.autoSpeak)
            .putBoolean("review_enabled", settings.reviewEnabled)
            .putBoolean("review_voice", settings.reviewVoice)
            .putInt("review_minutes", settings.reviewMinutes.coerceIn(1, 30))
            .putStringSet(KEY_PROTECTED_WORDS, settings.protectedWords.toSet())
            .putString(KEY_DOMAIN, MixReadVocabulary.resolve(settings.domain).id)

    private const val PREFERENCES_NAME = "mixread_settings"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LEVEL = "level"
    private const val KEY_HINTS = "hints"
    private const val KEY_HINT_SCALE = "hint_scale"
    private const val KEY_HINT_SPACING_EM = "hint_spacing_em"
    private const val KEY_AUTO_SPEAK = "auto_speak"
    private const val KEY_PROTECTED_WORDS = "protected_words"
    private const val KEY_DOMAIN = "domain"
    private const val KEY_WORD_STATES = "word_states"
    private const val KEY_REVIEW_STATE = "review_state"
}
