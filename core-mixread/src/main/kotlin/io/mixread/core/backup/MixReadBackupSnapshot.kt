package io.mixread.core.backup

import io.mixread.core.model.MixReadDailyStat
import io.mixread.core.model.MixReadPackIds
import io.mixread.core.model.MixReadReviewItem
import io.mixread.core.model.MixReadReviewProgress
import io.mixread.core.model.MixReadReviewState
import io.mixread.core.model.MixReadSettings
import io.mixread.core.model.MixReadVocabulary
import io.mixread.core.model.MixReadWordState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Legacy-compatible `mixread.json` backup snapshot (strict v1/v2 round-trip integrity).
 * Preserves lossless migration for existing MixRead v1/v2 users switching devices.
 */
@Serializable
data class MixReadBackupSnapshot(
    val version: Int,
    val settings: MixReadSettings,
    val wordStates: Map<String, MixReadWordState>,
    val reviewState: MixReadReviewState,
    val dailyStats: Map<String, MixReadDailyStat> = emptyMap(),
) {
    fun encode(): String {
        validate()
        return format.encodeToString(serializer(), this).also {
            require(it.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "MixRead 备份数据过大" }
        }
    }

    private fun validate() {
        require(version == VERSION)
        require(settings.level in 1..4 && settings.reviewMinutes in 1..30)
        require(settings.densityLevel in 1..4 && settings.difficultyMax in 1..4)
        require(settings.enabledPackIds.isNotEmpty() && settings.enabledPackIds.none(String::isBlank))
        require(settings.languagePair.isNotBlank())
        require(MixReadVocabulary.find(settings.domain) != null)
        require(settings.hintScale == MixReadSettings.normalizeHintScale(settings.hintScale))
        require(settings.hintSpacingEm == MixReadSettings.normalizeHintSpacingEm(settings.hintSpacingEm))
        require(wordStates.keys.none(String::isBlank))
        require(dailyStats.size <= MAX_DAILY_STATS && dailyStats.keys.all { DATE_KEY_PATTERN.matches(it) })

        val review = reviewState
        require(review.queue.size <= 8 && review.pendingWords.size <= 100 && review.creditedPageKeys.size <= 256)
        require(review.partialPageSeconds.size <= MAX_PARTIAL_PAGES)
        require(review.partialPageSeconds.keys.none(String::isBlank))
        require(review.partialPageSeconds.values.all { it.isFinite() && it >= 0.0 })
        require(review.effectiveSeconds.isFinite() && review.effectiveSeconds >= 0.0)
        require(review.skipCount in 0..4 && review.completed in 0..review.total)
        require(review.pendingWords.keys.none(String::isBlank))
        review.current?.let { require(it.phase in setOf("question", "revealed", "correction")) }
        val items = review.queue + listOfNotNull(review.current?.item)
        require(items.all { it.attemptId.isNotBlank() && it.wordId.isNotBlank() })
    }

    @Serializable
    private data class SnapshotV1(
        val version: Int,
        val settings: SettingsV1,
        val wordStates: Map<String, WordStateV1>,
        val reviewState: ReviewStateV1,
    ) {
        fun validateAndUpgrade(): MixReadBackupSnapshot {
            require(version == VERSION_1)
            require(settings.level in 1..4 && settings.reviewMinutes in 1..30)
            require(MixReadVocabulary.find(settings.domain) != null)
            require(settings.hintScale == MixReadSettings.normalizeHintScale(settings.hintScale))
            require(settings.hintSpacingEm == MixReadSettings.normalizeHintSpacingEm(settings.hintSpacingEm))
            require(wordStates.keys.none(String::isBlank))
            require(reviewState.queue.size <= 8 && reviewState.pendingWords.size <= 100 && reviewState.creditedPageKeys.size <= 256)
            require(reviewState.effectiveSeconds.isFinite() && reviewState.effectiveSeconds >= 0.0)
            require(reviewState.skipCount in 0..4 && reviewState.completed in 0..reviewState.total)
            require(reviewState.pendingWords.keys.none(String::isBlank))
            reviewState.current?.let { require(it.phase in setOf("question", "revealed", "correction")) }
            val items = reviewState.queue + listOfNotNull(reviewState.current?.item)
            require(items.all { it.attemptId.isNotBlank() && it.wordId.isNotBlank() })

            val upgradedSettings = MixReadSettings(
                enabled = settings.enabled,
                level = settings.level,
                hints = settings.hints,
                autoSpeak = settings.autoSpeak,
                protectedWords = settings.protectedWords,
                domain = settings.domain,
                reviewEnabled = settings.reviewEnabled,
                reviewVoice = settings.reviewVoice,
                reviewMinutes = settings.reviewMinutes,
                hintScale = settings.hintScale,
                hintSpacingEm = settings.hintSpacingEm,
                densityLevel = settings.level,
                difficultyMax = settings.level,
                enabledPackIds = MixReadPackIds.defaultPacksForLegacyDomain(settings.domain),
                languagePair = MixReadPackIds.DEFAULT_LANGUAGE_PAIR,
            )
            val upgradedWordStates = wordStates.mapValues { (_, ws) ->
                MixReadWordState(
                    exposures = ws.exposures,
                    correct = ws.correct,
                    familiar = ws.familiar,
                    dueMillis = ws.dueMillis,
                    streak = ws.streak,
                    intervalMillis = ws.intervalMillis,
                    lastReviewAttemptId = ws.lastReviewAttemptId,
                    lastReviewAttemptCorrect = ws.lastReviewAttemptCorrect,
                    lastExposurePageKey = ws.lastExposurePageKey,
                )
            }
            val upgradedReview = MixReadReviewState(
                queue = reviewState.queue,
                current = reviewState.current,
                pendingWords = reviewState.pendingWords,
                effectiveSeconds = reviewState.effectiveSeconds,
                creditedPageKeys = reviewState.creditedPageKeys,
                lastPromptAtMillis = reviewState.lastPromptAtMillis,
                promptCooldownUntilMillis = reviewState.promptCooldownUntilMillis,
                skipCount = reviewState.skipCount,
                completed = reviewState.completed,
                total = reviewState.total,
            )
            return MixReadBackupSnapshot(
                version = VERSION,
                settings = upgradedSettings,
                wordStates = upgradedWordStates,
                reviewState = upgradedReview,
                dailyStats = emptyMap(),
            ).also { it.validate() }
        }
    }

    @Serializable
    private data class SettingsV1(
        val enabled: Boolean = true,
        val level: Int = 1,
        val hints: Boolean = true,
        val autoSpeak: Boolean = false,
        val protectedWords: Set<String> = emptySet(),
        val domain: String = "general",
        val reviewEnabled: Boolean = true,
        val reviewVoice: Boolean = true,
        val reviewMinutes: Int = 8,
        val hintScale: Float = MixReadSettings.DEFAULT_HINT_SCALE,
        val hintSpacingEm: Float = MixReadSettings.DEFAULT_HINT_SPACING_EM,
    )

    @Serializable
    private data class WordStateV1(
        val exposures: Int = 0,
        val correct: Int = 0,
        val familiar: Boolean = false,
        val dueMillis: Long = Long.MAX_VALUE,
        val streak: Int = 0,
        val intervalMillis: Long = 0,
        val lastReviewAttemptId: String = "",
        val lastReviewAttemptCorrect: Boolean? = null,
        val lastExposurePageKey: String = "",
    ) {
        init {
            require(exposures >= 0 && correct >= 0 && streak >= 0 && intervalMillis >= 0) {
                "Learning counts must be nonnegative"
            }
        }
    }

    @Serializable
    private data class ReviewStateV1(
        val queue: List<MixReadReviewItem> = emptyList(),
        val current: MixReadReviewProgress? = null,
        val pendingWords: Map<String, String> = emptyMap(),
        val effectiveSeconds: Double = 0.0,
        val creditedPageKeys: List<String> = emptyList(),
        val lastPromptAtMillis: Long = 0,
        val promptCooldownUntilMillis: Long = 0,
        val skipCount: Int = 0,
        val completed: Int = 0,
        val total: Int = 0,
    )

    companion object {
        const val FILE_NAME = "mixread.json"
        const val VERSION_1 = 1
        const val VERSION = 2
        const val MAX_PARTIAL_PAGES = 32
        const val MAX_DAILY_STATS = 365
        private const val MAX_BYTES = 2 * 1024 * 1024
        private val DATE_KEY_PATTERN = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val format = Json { encodeDefaults = true }

        fun readFrom(directory: File): MixReadBackupSnapshot? {
            val file = File(directory, FILE_NAME)
            if (!file.exists()) return null
            return try {
                require(file.isFile && file.length() in 1L..MAX_BYTES.toLong())
                val rawBytes = file.readBytes()
                val content = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(rawBytes))
                    .toString()
                decode(content)
            } catch (_: Exception) {
                // JSON parser errors may contain a passage from the reader.
                throw IllegalArgumentException("MixRead 备份文件损坏或版本不受支持")
            }
        }

        fun decode(content: String): MixReadBackupSnapshot {
            return try {
                require(content.toByteArray(Charsets.UTF_8).size in 1..MAX_BYTES)
                val rawElement = format.parseToJsonElement(content)
                val version = rawElement.jsonObject["version"]?.jsonPrimitive?.intOrNull
                when (version) {
                    VERSION_1 -> {
                        val v1 = format.decodeFromString<SnapshotV1>(content)
                        // Legacy v1 backups must still pass strict round-trip integrity validation.
                        require(format.encodeToJsonElement(SnapshotV1.serializer(), v1) == rawElement)
                        v1.validateAndUpgrade()
                    }
                    VERSION -> {
                        val snapshot = format.decodeFromString<MixReadBackupSnapshot>(content)
                        snapshot.validate()
                        require(format.encodeToJsonElement(serializer(), snapshot) == rawElement)
                        snapshot
                    }
                    else -> throw IllegalArgumentException("Unsupported MixRead backup version: $version")
                }
            } catch (_: Exception) {
                throw IllegalArgumentException("MixRead 备份文件损坏或版本不受支持")
            }
        }
    }
}
