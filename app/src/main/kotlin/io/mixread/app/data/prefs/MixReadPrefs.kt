package io.mixread.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.util.Locale

/**
 * Minimal key-value abstraction so [MixReadPrefs] is 100% unit-testable on pure JVM
 * without Robolectric. Production uses [SharedPreferencesKeyValueStore] with async `apply()`.
 */
interface MixReadKeyValueStore {
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun getInt(key: String, defaultValue: Int): Int
    fun getLong(key: String, defaultValue: Long): Long =
        getString(key, "").toLongOrNull() ?: defaultValue
    fun getFloat(key: String, defaultValue: Float): Float
    fun getString(key: String, defaultValue: String): String
    fun getStringSet(key: String, defaultValue: Set<String>): Set<String>
    fun edit(block: MixReadKeyValueEditor.() -> Unit)
}

interface MixReadKeyValueEditor {
    fun putBoolean(key: String, value: Boolean)
    fun putInt(key: String, value: Int)
    fun putLong(key: String, value: Long) {
        putString(key, value.toString())
    }
    fun putFloat(key: String, value: Float)
    fun putString(key: String, value: String)
    fun putStringSet(key: String, value: Set<String>)
    fun remove(key: String)
    fun clear()
}

class SharedPreferencesKeyValueStore(
    private val prefs: SharedPreferences,
) : MixReadKeyValueStore {
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        prefs.getBoolean(key, defaultValue)

    override fun getInt(key: String, defaultValue: Int): Int =
        prefs.getInt(key, defaultValue)

    override fun getLong(key: String, defaultValue: Long): Long =
        prefs.getLong(key, defaultValue)

    override fun getFloat(key: String, defaultValue: Float): Float =
        prefs.getFloat(key, defaultValue)

    override fun getString(key: String, defaultValue: String): String =
        prefs.getString(key, defaultValue) ?: defaultValue

    override fun getStringSet(key: String, defaultValue: Set<String>): Set<String> =
        prefs.getStringSet(key, null)?.toSet() ?: defaultValue

    override fun edit(block: MixReadKeyValueEditor.() -> Unit) {
        val editor = prefs.edit()
        val adapter = object : MixReadKeyValueEditor {
            override fun putBoolean(key: String, value: Boolean) {
                editor.putBoolean(key, value)
            }

            override fun putInt(key: String, value: Int) {
                editor.putInt(key, value)
            }

            override fun putLong(key: String, value: Long) {
                editor.putLong(key, value)
            }

            override fun putFloat(key: String, value: Float) {
                editor.putFloat(key, value)
            }

            override fun putString(key: String, value: String) {
                editor.putString(key, value)
            }

            override fun putStringSet(key: String, value: Set<String>) {
                editor.putStringSet(key, value.toSet())
            }

            override fun remove(key: String) {
                editor.remove(key)
            }

            override fun clear() {
                editor.clear()
            }
        }
        adapter.block()
        // Always asynchronous apply() to keep UI & startup strictly non-blocking.
        editor.apply()
    }
}

/**
 * Immutable snapshot of all user preferences in MixRead v2.
 */
data class MixReadPrefsState(
    val onboardingDone: Boolean = false,
    val mixreadEnabled: Boolean = true,
    val densityLevel: Int = MixReadPrefs.DEFAULT_DENSITY_LEVEL,
    val vocabFloorTier: Int = MixReadPrefs.DEFAULT_VOCAB_FLOOR_TIER,
    val vocabCeilingTier: Int = MixReadPrefs.DEFAULT_VOCAB_CEILING_TIER,
    val languagePair: String = MixReadPrefs.DEFAULT_LANGUAGE_PAIR,
    val enabledPacks: Set<String> = MixReadPrefs.DEFAULT_ENABLED_PACKS,
    val hintsEnabled: Boolean = true,
    val englishAccent: String = MixReadPrefs.ACCENT_US,
    val autoSpeak: Boolean = false,
    val reviewMinutes: Int = MixReadPrefs.DEFAULT_REVIEW_MINUTES,
    val reviewEnabled: Boolean = true,
    val reviewVoice: Boolean = true,
    val protectedWords: Set<String> = emptySet(),
    val quotePolicy: String = MixReadPrefs.QUOTE_POLICY_AUTO,
    val fontSizeSp: Float = MixReadPrefs.DEFAULT_FONT_SIZE_SP,
    val lineSpacingEm: Float = MixReadPrefs.DEFAULT_LINE_SPACING_EM,
    val pageTurnMode: String = MixReadPrefs.PAGE_TURN_COVER,
    val themeId: String = MixReadPrefs.DEFAULT_THEME_ID,
    val isDark: Boolean = false,
    val bgAsset: String = "",
    val eyeCareEnabled: Boolean = false,
    val eyeCareKelvin: Int = MixReadPrefs.DEFAULT_EYE_CARE_KELVIN,
    val updateMirrorUrl: String = "",
    val tokenItalic: Boolean = true,
    val leftHandMode: Boolean = false,
    val swipeUpAction: String = MixReadPrefs.SWIPE_ACTION_NEXT_PAGE,
    val swipeDownAction: String = MixReadPrefs.SWIPE_ACTION_TOGGLE_BOOKMARK,
    val aiEnabled: Boolean = false,
    val aiProvider: String = MixReadPrefs.AI_PROVIDER_OPENAI,
    val aiBaseUrl: String = "",
    val aiApiKey: String = "",
    val aiModel: String = "",
    val lastVocabEstimate: Int = 0,
    val lastVocabCefr: String = "",
    val lastVocabTestedAtMillis: Long = 0L,
    val eyeRestEnabled: Boolean = true,
    val eyeRestIntervalMinutes: Int = MixReadPrefs.DEFAULT_EYE_REST_INTERVAL_MINUTES,
    val eyeRestVibrate: Boolean = true,
    val eyeRestSkipsToday: Int = 0,
    val eyeRestSkipDateIso: String = "",
) {
    override fun toString(): String =
        "MixReadPrefsState(" +
            "onboardingDone=$onboardingDone, mixreadEnabled=$mixreadEnabled, " +
            "densityLevel=$densityLevel, vocabFloorTier=$vocabFloorTier, " +
            "vocabCeilingTier=$vocabCeilingTier, languagePair=$languagePair, " +
            "enabledPacks=$enabledPacks, hintsEnabled=$hintsEnabled, " +
            "englishAccent=$englishAccent, autoSpeak=$autoSpeak, " +
            "reviewMinutes=$reviewMinutes, reviewEnabled=$reviewEnabled, " +
            "reviewVoice=$reviewVoice, protectedWords=$protectedWords, " +
            "quotePolicy=$quotePolicy, fontSizeSp=$fontSizeSp, " +
            "lineSpacingEm=$lineSpacingEm, pageTurnMode=$pageTurnMode, " +
            "themeId=$themeId, isDark=$isDark, bgAsset=$bgAsset, " +
            "eyeCareEnabled=$eyeCareEnabled, eyeCareKelvin=$eyeCareKelvin, " +
            "updateMirrorUrl=$updateMirrorUrl, tokenItalic=$tokenItalic, " +
            "leftHandMode=$leftHandMode, swipeUpAction=$swipeUpAction, " +
            "swipeDownAction=$swipeDownAction, aiEnabled=$aiEnabled, " +
            "aiProvider=$aiProvider, aiBaseUrl=$aiBaseUrl, " +
            "aiApiKey=${if (aiApiKey.isEmpty()) "" else "***"}, aiModel=$aiModel, " +
            "lastVocabEstimate=$lastVocabEstimate, lastVocabCefr=$lastVocabCefr, " +
            "lastVocabTestedAtMillis=$lastVocabTestedAtMillis, " +
            "eyeRestEnabled=$eyeRestEnabled, eyeRestIntervalMinutes=$eyeRestIntervalMinutes, " +
            "eyeRestVibrate=$eyeRestVibrate, eyeRestSkipsToday=$eyeRestSkipsToday, " +
            "eyeRestSkipDateIso=$eyeRestSkipDateIso)"
}

/**
 * Lightweight, zero-blocking preference store backed by `SharedPreferences`.
 * Exposes a reactive [StateFlow] of [MixReadPrefsState] and strict normalization on every read/write.
 */
class MixReadPrefs(
    private val store: MixReadKeyValueStore,
) {
    private val _state = MutableStateFlow(readSnapshot())
    val state: StateFlow<MixReadPrefsState> = _state.asStateFlow()

    val current: MixReadPrefsState get() = _state.value

    var onboardingDone: Boolean
        get() = current.onboardingDone
        set(value) = update { it.copy(onboardingDone = value) }

    var mixreadEnabled: Boolean
        get() = current.mixreadEnabled
        set(value) = update { it.copy(mixreadEnabled = value) }

    var densityLevel: Int
        get() = current.densityLevel
        set(value) = update { it.copy(densityLevel = value.coerceIn(1, 4)) }

    var vocabFloorTier: Int
        get() = current.vocabFloorTier
        set(value) = update {
            val floor = value.coerceIn(1, 6)
            val ceiling = maxOf(floor, it.vocabCeilingTier)
            it.copy(vocabFloorTier = floor, vocabCeilingTier = ceiling)
        }

    var vocabCeilingTier: Int
        get() = current.vocabCeilingTier
        set(value) = update {
            val ceiling = value.coerceIn(1, 6)
            val floor = minOf(it.vocabFloorTier, ceiling)
            it.copy(vocabFloorTier = floor, vocabCeilingTier = ceiling)
        }

    var languagePair: String
        get() = current.languagePair
        set(value) = update { it.copy(languagePair = normalizeLanguagePair(value)) }

    var enabledPacks: Set<String>
        get() = current.enabledPacks
        set(value) = update { it.copy(enabledPacks = normalizeStringSet(value).ifEmpty { DEFAULT_ENABLED_PACKS }) }

    var hintsEnabled: Boolean
        get() = current.hintsEnabled
        set(value) = update { it.copy(hintsEnabled = value) }

    var englishAccent: String
        get() = current.englishAccent
        set(value) = update { it.copy(englishAccent = normalizeEnglishAccent(value)) }

    var autoSpeak: Boolean
        get() = current.autoSpeak
        set(value) = update { it.copy(autoSpeak = value) }

    var reviewMinutes: Int
        get() = current.reviewMinutes
        set(value) = update { it.copy(reviewMinutes = value.coerceIn(MIN_REVIEW_MINUTES, MAX_REVIEW_MINUTES)) }

    var reviewEnabled: Boolean
        get() = current.reviewEnabled
        set(value) = update { it.copy(reviewEnabled = value) }

    var reviewVoice: Boolean
        get() = current.reviewVoice
        set(value) = update { it.copy(reviewVoice = value) }

    var protectedWords: Set<String>
        get() = current.protectedWords
        set(value) = update { it.copy(protectedWords = normalizeStringSet(value)) }

    var quotePolicy: String
        get() = current.quotePolicy
        set(value) = update { it.copy(quotePolicy = normalizeQuotePolicy(value)) }

    var fontSizeSp: Float
        get() = current.fontSizeSp
        set(value) = update { it.copy(fontSizeSp = normalizeFontSize(value)) }

    var lineSpacingEm: Float
        get() = current.lineSpacingEm
        set(value) = update { it.copy(lineSpacingEm = normalizeLineSpacing(value)) }

    var pageTurnMode: String
        get() = current.pageTurnMode
        set(value) = update { it.copy(pageTurnMode = normalizePageTurnMode(value)) }

    var themeId: String
        get() = current.themeId
        set(value) = update { it.copy(themeId = value.trim().ifEmpty { DEFAULT_THEME_ID }) }

    var isDark: Boolean
        get() = current.isDark
        set(value) = update { it.copy(isDark = value) }

    var bgAsset: String
        get() = current.bgAsset
        set(value) = update { it.copy(bgAsset = value.trim()) }

    var eyeCareEnabled: Boolean
        get() = current.eyeCareEnabled
        set(value) = update { it.copy(eyeCareEnabled = value) }

    var eyeCareKelvin: Int
        get() = current.eyeCareKelvin
        set(value) = update { it.copy(eyeCareKelvin = value.coerceIn(MIN_EYE_CARE_KELVIN, MAX_EYE_CARE_KELVIN)) }

    var updateMirrorUrl: String
        get() = current.updateMirrorUrl
        set(value) = update { it.copy(updateMirrorUrl = normalizeMirrorUrl(value)) }

    var tokenItalic: Boolean
        get() = current.tokenItalic
        set(value) = update { it.copy(tokenItalic = value) }

    var leftHandMode: Boolean
        get() = current.leftHandMode
        set(value) = update { it.copy(leftHandMode = value) }

    var swipeUpAction: String
        get() = current.swipeUpAction
        set(value) = update { it.copy(swipeUpAction = normalizeSwipeAction(value, SWIPE_ACTION_NEXT_PAGE)) }

    var swipeDownAction: String
        get() = current.swipeDownAction
        set(value) = update { it.copy(swipeDownAction = normalizeSwipeAction(value, SWIPE_ACTION_TOGGLE_BOOKMARK)) }

    var aiEnabled: Boolean
        get() = current.aiEnabled
        set(value) = update { it.copy(aiEnabled = value) }

    var aiProvider: String
        get() = current.aiProvider
        set(value) = update { it.copy(aiProvider = normalizeAiProvider(value)) }

    var aiBaseUrl: String
        get() = current.aiBaseUrl
        set(value) = update { it.copy(aiBaseUrl = normalizeAiBaseUrl(value)) }

    var aiApiKey: String
        get() = current.aiApiKey
        set(value) = update { it.copy(aiApiKey = value.trim()) }

    var aiModel: String
        get() = current.aiModel
        set(value) = update { it.copy(aiModel = value.trim()) }

    var lastVocabEstimate: Int
        get() = current.lastVocabEstimate
        set(value) = update { it.copy(lastVocabEstimate = value.coerceAtLeast(0)) }

    var lastVocabCefr: String
        get() = current.lastVocabCefr
        set(value) = update { it.copy(lastVocabCefr = normalizeVocabCefr(value)) }

    var lastVocabTestedAtMillis: Long
        get() = current.lastVocabTestedAtMillis
        set(value) = update { it.copy(lastVocabTestedAtMillis = value.coerceAtLeast(0L)) }

    var eyeRestEnabled: Boolean
        get() = current.eyeRestEnabled
        set(value) = update { it.copy(eyeRestEnabled = value) }

    var eyeRestIntervalMinutes: Int
        get() = current.eyeRestIntervalMinutes
        set(value) = update { it.copy(eyeRestIntervalMinutes = normalizeEyeRestIntervalMinutes(value)) }

    var eyeRestVibrate: Boolean
        get() = current.eyeRestVibrate
        set(value) = update { it.copy(eyeRestVibrate = value) }

    var eyeRestSkipsToday: Int
        get() = current.eyeRestSkipsToday
        set(value) = update { it.copy(eyeRestSkipsToday = value.coerceAtLeast(0)) }

    var eyeRestSkipDateIso: String
        get() = current.eyeRestSkipDateIso
        set(value) = update { it.copy(eyeRestSkipDateIso = value.trim()) }

    @Synchronized
    fun update(transform: (MixReadPrefsState) -> MixReadPrefsState) {
        val next = normalize(transform(_state.value))
        if (next == _state.value) return
        writeSnapshot(next)
        _state.value = next
    }

    @Synchronized
    fun replaceAll(nextState: MixReadPrefsState) {
        val normalized = normalize(nextState)
        writeSnapshot(normalized)
        _state.value = normalized
    }

    @Synchronized
    fun reload() {
        _state.value = readSnapshot()
    }

    private fun readSnapshot(): MixReadPrefsState = normalize(
        MixReadPrefsState(
            onboardingDone = store.getBoolean(KEY_ONBOARDING_DONE, false),
            mixreadEnabled = store.getBoolean(KEY_MIXREAD_ENABLED, true),
            densityLevel = store.getInt(KEY_DENSITY_LEVEL, DEFAULT_DENSITY_LEVEL),
            vocabFloorTier = store.getInt(KEY_VOCAB_FLOOR_TIER, DEFAULT_VOCAB_FLOOR_TIER),
            vocabCeilingTier = store.getInt(KEY_VOCAB_CEILING_TIER, DEFAULT_VOCAB_CEILING_TIER),
            languagePair = store.getString(KEY_LANGUAGE_PAIR, DEFAULT_LANGUAGE_PAIR),
            enabledPacks = store.getStringSet(KEY_ENABLED_PACKS, DEFAULT_ENABLED_PACKS),
            hintsEnabled = store.getBoolean(KEY_HINTS_ENABLED, true),
            englishAccent = store.getString(KEY_ENGLISH_ACCENT, ACCENT_US),
            autoSpeak = store.getBoolean(KEY_AUTO_SPEAK, false),
            reviewMinutes = store.getInt(KEY_REVIEW_MINUTES, DEFAULT_REVIEW_MINUTES),
            reviewEnabled = store.getBoolean(KEY_REVIEW_ENABLED, true),
            reviewVoice = store.getBoolean(KEY_REVIEW_VOICE, true),
            protectedWords = store.getStringSet(KEY_PROTECTED_WORDS, emptySet()),
            quotePolicy = store.getString(KEY_QUOTE_POLICY, QUOTE_POLICY_AUTO),
            fontSizeSp = store.getFloat(KEY_FONT_SIZE_SP, DEFAULT_FONT_SIZE_SP),
            lineSpacingEm = store.getFloat(KEY_LINE_SPACING_EM, DEFAULT_LINE_SPACING_EM),
            pageTurnMode = store.getString(KEY_PAGE_TURN_MODE, PAGE_TURN_COVER),
            themeId = store.getString(KEY_THEME_ID, DEFAULT_THEME_ID),
            isDark = store.getBoolean(KEY_IS_DARK, false),
            bgAsset = store.getString(KEY_BG_ASSET, ""),
            eyeCareEnabled = store.getBoolean(KEY_EYE_CARE_ENABLED, false),
            eyeCareKelvin = store.getInt(KEY_EYE_CARE_KELVIN, DEFAULT_EYE_CARE_KELVIN),
            updateMirrorUrl = store.getString(KEY_UPDATE_MIRROR_URL, ""),
            tokenItalic = store.getBoolean(KEY_TOKEN_ITALIC, true),
            leftHandMode = store.getBoolean(KEY_LEFT_HAND_MODE, false),
            swipeUpAction = store.getString(KEY_SWIPE_UP_ACTION, SWIPE_ACTION_NEXT_PAGE),
            swipeDownAction = store.getString(KEY_SWIPE_DOWN_ACTION, SWIPE_ACTION_TOGGLE_BOOKMARK),
            aiEnabled = store.getBoolean(KEY_AI_ENABLED, false),
            aiProvider = store.getString(KEY_AI_PROVIDER, AI_PROVIDER_OPENAI),
            aiBaseUrl = store.getString(KEY_AI_BASE_URL, ""),
            aiApiKey = store.getString(KEY_AI_API_KEY, ""),
            aiModel = store.getString(KEY_AI_MODEL, ""),
            lastVocabEstimate = store.getInt(KEY_LAST_VOCAB_ESTIMATE, 0),
            lastVocabCefr = store.getString(KEY_LAST_VOCAB_CEFR, ""),
            lastVocabTestedAtMillis = store.getLong(KEY_LAST_VOCAB_TESTED_AT_MILLIS, 0L),
            eyeRestEnabled = store.getBoolean(KEY_EYE_REST_ENABLED, true),
            eyeRestIntervalMinutes = store.getInt(
                KEY_EYE_REST_INTERVAL_MINUTES,
                DEFAULT_EYE_REST_INTERVAL_MINUTES,
            ),
            eyeRestVibrate = store.getBoolean(KEY_EYE_REST_VIBRATE, true),
            eyeRestSkipsToday = store.getInt(KEY_EYE_REST_SKIPS_TODAY, 0),
            eyeRestSkipDateIso = store.getString(KEY_EYE_REST_SKIP_DATE_ISO, ""),
        ),
    )

    private fun writeSnapshot(s: MixReadPrefsState) {
        store.edit {
            putBoolean(KEY_ONBOARDING_DONE, s.onboardingDone)
            putBoolean(KEY_MIXREAD_ENABLED, s.mixreadEnabled)
            putInt(KEY_DENSITY_LEVEL, s.densityLevel)
            putInt(KEY_VOCAB_FLOOR_TIER, s.vocabFloorTier)
            putInt(KEY_VOCAB_CEILING_TIER, s.vocabCeilingTier)
            putString(KEY_LANGUAGE_PAIR, s.languagePair)
            putStringSet(KEY_ENABLED_PACKS, s.enabledPacks)
            putBoolean(KEY_HINTS_ENABLED, s.hintsEnabled)
            putString(KEY_ENGLISH_ACCENT, s.englishAccent)
            putBoolean(KEY_AUTO_SPEAK, s.autoSpeak)
            putInt(KEY_REVIEW_MINUTES, s.reviewMinutes)
            putBoolean(KEY_REVIEW_ENABLED, s.reviewEnabled)
            putBoolean(KEY_REVIEW_VOICE, s.reviewVoice)
            putStringSet(KEY_PROTECTED_WORDS, s.protectedWords)
            putString(KEY_QUOTE_POLICY, s.quotePolicy)
            putFloat(KEY_FONT_SIZE_SP, s.fontSizeSp)
            putFloat(KEY_LINE_SPACING_EM, s.lineSpacingEm)
            putString(KEY_PAGE_TURN_MODE, s.pageTurnMode)
            putString(KEY_THEME_ID, s.themeId)
            putBoolean(KEY_IS_DARK, s.isDark)
            putString(KEY_BG_ASSET, s.bgAsset)
            putBoolean(KEY_EYE_CARE_ENABLED, s.eyeCareEnabled)
            putInt(KEY_EYE_CARE_KELVIN, s.eyeCareKelvin)
            putString(KEY_UPDATE_MIRROR_URL, s.updateMirrorUrl)
            putBoolean(KEY_TOKEN_ITALIC, s.tokenItalic)
            putBoolean(KEY_LEFT_HAND_MODE, s.leftHandMode)
            putString(KEY_SWIPE_UP_ACTION, s.swipeUpAction)
            putString(KEY_SWIPE_DOWN_ACTION, s.swipeDownAction)
            putBoolean(KEY_AI_ENABLED, s.aiEnabled)
            putString(KEY_AI_PROVIDER, s.aiProvider)
            putString(KEY_AI_BASE_URL, s.aiBaseUrl)
            putString(KEY_AI_API_KEY, s.aiApiKey)
            putString(KEY_AI_MODEL, s.aiModel)
            putInt(KEY_LAST_VOCAB_ESTIMATE, s.lastVocabEstimate)
            putString(KEY_LAST_VOCAB_CEFR, s.lastVocabCefr)
            putLong(KEY_LAST_VOCAB_TESTED_AT_MILLIS, s.lastVocabTestedAtMillis)
            putBoolean(KEY_EYE_REST_ENABLED, s.eyeRestEnabled)
            putInt(KEY_EYE_REST_INTERVAL_MINUTES, s.eyeRestIntervalMinutes)
            putBoolean(KEY_EYE_REST_VIBRATE, s.eyeRestVibrate)
            putInt(KEY_EYE_REST_SKIPS_TODAY, s.eyeRestSkipsToday)
            putString(KEY_EYE_REST_SKIP_DATE_ISO, s.eyeRestSkipDateIso)
        }
    }

    companion object {
        const val PREFS_NAME = "mixread_prefs"

        const val KEY_ONBOARDING_DONE = "onboarding_done"
        const val KEY_MIXREAD_ENABLED = "mixread_enabled"
        const val KEY_DENSITY_LEVEL = "density_level"
        const val KEY_VOCAB_FLOOR_TIER = "vocab_floor_tier"
        const val KEY_VOCAB_CEILING_TIER = "vocab_ceiling_tier"
        const val KEY_LANGUAGE_PAIR = "language_pair"
        const val KEY_ENABLED_PACKS = "enabled_packs"
        const val KEY_HINTS_ENABLED = "hints_enabled"
        const val KEY_ENGLISH_ACCENT = "english_accent"
        const val KEY_AUTO_SPEAK = "auto_speak"
        const val KEY_REVIEW_MINUTES = "review_minutes"
        const val KEY_REVIEW_ENABLED = "review_enabled"
        const val KEY_REVIEW_VOICE = "review_voice"
        const val KEY_PROTECTED_WORDS = "protected_words"
        const val KEY_QUOTE_POLICY = "quote_policy"
        const val KEY_FONT_SIZE_SP = "font_size_sp"
        const val KEY_LINE_SPACING_EM = "line_spacing_em"
        const val KEY_PAGE_TURN_MODE = "page_turn_mode"
        const val KEY_THEME_ID = "theme_id"
        const val KEY_IS_DARK = "is_dark"
        const val KEY_BG_ASSET = "bg_asset"
        const val KEY_EYE_CARE_ENABLED = "eye_care_enabled"
        const val KEY_EYE_CARE_KELVIN = "eye_care_kelvin"
        const val KEY_UPDATE_MIRROR_URL = "update_mirror_url"
        const val KEY_TOKEN_ITALIC = "token_italic"
        const val KEY_LEFT_HAND_MODE = "left_hand_mode"
        const val KEY_SWIPE_UP_ACTION = "swipe_up_action"
        const val KEY_SWIPE_DOWN_ACTION = "swipe_down_action"
        const val KEY_AI_ENABLED = "ai_enabled"
        const val KEY_AI_PROVIDER = "ai_provider"
        const val KEY_AI_BASE_URL = "ai_base_url"
        const val KEY_AI_API_KEY = "ai_api_key"
        const val KEY_AI_MODEL = "ai_model"
        const val KEY_LAST_VOCAB_ESTIMATE = "last_vocab_estimate"
        const val KEY_LAST_VOCAB_CEFR = "last_vocab_cefr"
        const val KEY_LAST_VOCAB_TESTED_AT_MILLIS = "last_vocab_tested_at_millis"
        const val KEY_EYE_REST_ENABLED = "eye_rest_enabled"
        const val KEY_EYE_REST_INTERVAL_MINUTES = "eye_rest_interval_minutes"
        const val KEY_EYE_REST_VIBRATE = "eye_rest_vibrate"
        const val KEY_EYE_REST_SKIPS_TODAY = "eye_rest_skips_today"
        const val KEY_EYE_REST_SKIP_DATE_ISO = "eye_rest_skip_date_iso"

        const val DEFAULT_EYE_REST_INTERVAL_MINUTES = 25
        val EYE_REST_INTERVAL_CHOICES: List<Int> = listOf(15, 20, 25, 30, 45)

        const val DEFAULT_DENSITY_LEVEL = 2
        const val DEFAULT_VOCAB_FLOOR_TIER = 1
        const val DEFAULT_VOCAB_CEILING_TIER = 6
        const val DEFAULT_LANGUAGE_PAIR = "zh-en"
        const val DEFAULT_REVIEW_MINUTES = 30
        const val MIN_REVIEW_MINUTES = 10
        const val MAX_REVIEW_MINUTES = 60
        const val DEFAULT_FONT_SIZE_SP = 19f
        const val MIN_FONT_SIZE_SP = 12f
        const val MAX_FONT_SIZE_SP = 36f
        const val DEFAULT_LINE_SPACING_EM = 1.6f
        const val MIN_LINE_SPACING_EM = 1.1f
        const val MAX_LINE_SPACING_EM = 2.6f
        const val DEFAULT_THEME_ID = "mixread_paper"
        const val DEFAULT_EYE_CARE_KELVIN = 6500
        const val MIN_EYE_CARE_KELVIN = 2700
        const val MAX_EYE_CARE_KELVIN = 6500

        const val ACCENT_US = "en-US"
        const val ACCENT_UK = "en-GB"

        const val QUOTE_POLICY_AUTO = "auto"
        const val QUOTE_POLICY_BLOCK_ALL = "block_all"
        const val QUOTE_POLICY_TITLE_AND_SHORT_6 = "title_and_short_6"

        const val PAGE_TURN_COVER = "cover"
        const val PAGE_TURN_SLIDE = "slide"
        const val PAGE_TURN_CURL = "curl"
        const val PAGE_TURN_SCROLL = "scroll"

        const val SWIPE_ACTION_NONE = "none"
        const val SWIPE_ACTION_NEXT_PAGE = "next_page"
        const val SWIPE_ACTION_PREV_PAGE = "prev_page"
        const val SWIPE_ACTION_TOGGLE_BOOKMARK = "toggle_bookmark"
        const val SWIPE_ACTION_OPEN_MENU = "open_menu"

        const val AI_PROVIDER_OPENAI = "openai"
        const val AI_PROVIDER_DEEPSEEK = "deepseek"
        const val AI_PROVIDER_GEMINI = "gemini"
        const val AI_PROVIDER_OLLAMA = "ollama"

        val DEFAULT_ENABLED_PACKS: Set<String> = setOf("core-novel", "novel-core-ext", "office-tech")

        private val ALLOWED_QUOTE_POLICIES = setOf(
            QUOTE_POLICY_AUTO,
            QUOTE_POLICY_BLOCK_ALL,
            QUOTE_POLICY_TITLE_AND_SHORT_6,
        )
        private val ALLOWED_PAGE_TURN_MODES = setOf(
            PAGE_TURN_COVER,
            PAGE_TURN_SLIDE,
            PAGE_TURN_CURL,
            PAGE_TURN_SCROLL,
        )
        private val ALLOWED_SWIPE_ACTIONS = setOf(
            SWIPE_ACTION_NONE,
            SWIPE_ACTION_NEXT_PAGE,
            SWIPE_ACTION_PREV_PAGE,
            SWIPE_ACTION_TOGGLE_BOOKMARK,
            SWIPE_ACTION_OPEN_MENU,
        )
        private val ALLOWED_AI_PROVIDERS = setOf(
            AI_PROVIDER_OPENAI,
            AI_PROVIDER_DEEPSEEK,
            AI_PROVIDER_GEMINI,
            AI_PROVIDER_OLLAMA,
        )
        private val ALLOWED_CEFR_GRADES = setOf("A1", "A2", "B1", "B2", "C1", "C2")

        fun fromContext(context: Context): MixReadPrefs {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return MixReadPrefs(SharedPreferencesKeyValueStore(sp))
        }

        fun normalize(raw: MixReadPrefsState): MixReadPrefsState {
            val floor = raw.vocabFloorTier.coerceIn(1, 6)
            val ceiling = raw.vocabCeilingTier.coerceIn(floor, 6)
            return raw.copy(
                densityLevel = raw.densityLevel.coerceIn(1, 4),
                vocabFloorTier = floor,
                vocabCeilingTier = ceiling,
                languagePair = normalizeLanguagePair(raw.languagePair),
                enabledPacks = normalizeStringSet(raw.enabledPacks).ifEmpty { DEFAULT_ENABLED_PACKS },
                englishAccent = normalizeEnglishAccent(raw.englishAccent),
                reviewMinutes = raw.reviewMinutes.coerceIn(MIN_REVIEW_MINUTES, MAX_REVIEW_MINUTES),
                protectedWords = normalizeStringSet(raw.protectedWords),
                quotePolicy = normalizeQuotePolicy(raw.quotePolicy),
                fontSizeSp = normalizeFontSize(raw.fontSizeSp),
                lineSpacingEm = normalizeLineSpacing(raw.lineSpacingEm),
                pageTurnMode = normalizePageTurnMode(raw.pageTurnMode),
                themeId = raw.themeId.trim().ifEmpty { DEFAULT_THEME_ID },
                bgAsset = raw.bgAsset.trim(),
                eyeCareKelvin = raw.eyeCareKelvin.coerceIn(MIN_EYE_CARE_KELVIN, MAX_EYE_CARE_KELVIN),
                updateMirrorUrl = normalizeMirrorUrl(raw.updateMirrorUrl),
                swipeUpAction = normalizeSwipeAction(raw.swipeUpAction, SWIPE_ACTION_NEXT_PAGE),
                swipeDownAction = normalizeSwipeAction(raw.swipeDownAction, SWIPE_ACTION_TOGGLE_BOOKMARK),
                aiProvider = normalizeAiProvider(raw.aiProvider),
                aiBaseUrl = normalizeAiBaseUrl(raw.aiBaseUrl),
                aiApiKey = raw.aiApiKey.trim(),
                aiModel = raw.aiModel.trim(),
                lastVocabEstimate = raw.lastVocabEstimate.coerceAtLeast(0),
                lastVocabCefr = normalizeVocabCefr(raw.lastVocabCefr),
                lastVocabTestedAtMillis = raw.lastVocabTestedAtMillis.coerceAtLeast(0L),
                eyeRestIntervalMinutes = normalizeEyeRestIntervalMinutes(raw.eyeRestIntervalMinutes),
                eyeRestSkipsToday = raw.eyeRestSkipsToday.coerceAtLeast(0),
                eyeRestSkipDateIso = raw.eyeRestSkipDateIso.trim(),
            )
        }

        fun normalizeEyeRestIntervalMinutes(value: Int): Int {
            if (value in EYE_REST_INTERVAL_CHOICES) return value
            return EYE_REST_INTERVAL_CHOICES.minBy { kotlin.math.abs(it - value) }
        }

        fun effectiveEyeRestSkipsToday(
            skipsToday: Int,
            skipDateIso: String,
            todayIso: String,
        ): Int = if (skipDateIso.trim() == todayIso.trim()) skipsToday.coerceAtLeast(0) else 0

        fun normalizeEnglishAccent(value: String?): String = when (
            value?.trim()?.lowercase()?.replace('_', '-')
        ) {
            "en-gb", "en-uk", "uk", "gb", "british" -> ACCENT_UK
            else -> ACCENT_US
        }

        fun normalizeQuotePolicy(value: String?): String {
            val cleaned = value?.trim()?.lowercase().orEmpty()
            return if (cleaned in ALLOWED_QUOTE_POLICIES) cleaned else QUOTE_POLICY_AUTO
        }

        fun normalizePageTurnMode(value: String?): String {
            val cleaned = value?.trim()?.lowercase().orEmpty()
            return if (cleaned in ALLOWED_PAGE_TURN_MODES) cleaned else PAGE_TURN_COVER
        }

        fun normalizeSwipeAction(value: String?, fallback: String): String {
            val cleaned = value?.trim()?.lowercase().orEmpty()
            return if (cleaned in ALLOWED_SWIPE_ACTIONS) cleaned else fallback
        }

        fun normalizeLanguagePair(value: String?): String =
            value?.trim()?.ifEmpty { DEFAULT_LANGUAGE_PAIR } ?: DEFAULT_LANGUAGE_PAIR

        fun normalizeFontSize(value: Float): Float =
            if (value.isFinite()) value.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP) else DEFAULT_FONT_SIZE_SP

        fun normalizeLineSpacing(value: Float): Float =
            if (value.isFinite()) value.coerceIn(MIN_LINE_SPACING_EM, MAX_LINE_SPACING_EM) else DEFAULT_LINE_SPACING_EM

        fun normalizeMirrorUrl(value: String?): String {
            val cleaned = value?.trim().orEmpty().trimEnd('/')
            if (cleaned.isEmpty()) return ""
            val uri = runCatching { URI(cleaned) }.getOrNull() ?: return ""
            val scheme = uri.scheme?.lowercase()
            return if (scheme == "https" && !uri.host.isNullOrBlank()) cleaned else ""
        }

        fun normalizeAiProvider(value: String?): String {
            val cleaned = value?.trim()?.lowercase().orEmpty()
            return if (cleaned in ALLOWED_AI_PROVIDERS) cleaned else AI_PROVIDER_OPENAI
        }

        fun normalizeAiBaseUrl(value: String?): String =
            value?.trim().orEmpty().trimEnd('/')

        fun normalizeVocabCefr(value: String?): String {
            val cleaned = value?.trim()?.uppercase(Locale.ROOT).orEmpty()
            return if (cleaned in ALLOWED_CEFR_GRADES) cleaned else ""
        }

        private fun normalizeStringSet(values: Set<String>): Set<String> =
            values.map(String::trim).filter(String::isNotEmpty).toSet()
    }
}
