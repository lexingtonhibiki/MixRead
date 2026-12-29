package io.mixread.core.model

import kotlinx.serialization.Serializable

/** Legacy single-vocabulary IDs preserved for strict MixRead Backup v1/v2 validation. */
enum class MixReadVocabulary(val id: String, val domain: String) {
    NOVEL("general", "general"),
    NOVEL_DAILY("novel-daily", "general"),
    EXAM_PRACTICE("exam-practice", "general"),
    TECHNICAL("technical", "technical");

    companion object {
        fun find(id: String?): MixReadVocabulary? = entries.firstOrNull { it.id == id }
        fun resolve(id: String?): MixReadVocabulary = find(id) ?: NOVEL
    }
}

object MixReadPackIds {
    const val CORE_NOVEL = "core-novel"
    const val NOVEL_CORE_EXT = "novel-core-ext"
    const val NOVEL_DAILY = "novel-daily"
    const val EXAM_PRACTICE = "exam-practice"
    const val NOVEL_GENRE = "novel-genre"
    const val OFFICE_TECH = "office-tech"
    const val TECHNICAL = "technical"
    const val DEFAULT_LANGUAGE_PAIR = "zh-en"

    val builtInOrder: List<String> = listOf(
        CORE_NOVEL,
        NOVEL_DAILY,
        EXAM_PRACTICE,
        NOVEL_GENRE,
        OFFICE_TECH,
        TECHNICAL,
    )

    fun defaultPacksForLegacyDomain(domain: String?): Set<String> = when (domain) {
        MixReadVocabulary.NOVEL_DAILY.id -> setOf(CORE_NOVEL, NOVEL_DAILY)
        MixReadVocabulary.EXAM_PRACTICE.id -> setOf(CORE_NOVEL, EXAM_PRACTICE)
        MixReadVocabulary.TECHNICAL.id -> setOf(TECHNICAL)
        else -> setOf(CORE_NOVEL)
    }

    fun legacyDomainForPacks(packIds: Collection<String>): String = when {
        packIds.isEmpty() -> MixReadVocabulary.NOVEL.id
        packIds.all { it == TECHNICAL } -> MixReadVocabulary.TECHNICAL.id
        EXAM_PRACTICE in packIds -> MixReadVocabulary.EXAM_PRACTICE.id
        NOVEL_DAILY in packIds -> MixReadVocabulary.NOVEL_DAILY.id
        else -> MixReadVocabulary.NOVEL.id
    }

    fun normalizePacks(packIds: Collection<String>, fallbackDomain: String = "general"): Set<String> {
        val cleaned = packIds.map(String::trim).filter(String::isNotEmpty).toSet()
        return cleaned.ifEmpty { defaultPacksForLegacyDomain(fallbackDomain) }
    }
}

/**
 * Legacy-compatible `mixread.json` v2 settings payload.
 * Field names, types, and default values MUST stay aligned with Backup v1/v2 round-trip integrity.
 * Extended R16 fields (`english_accent`, `vocab_floor_tier`, `review_minutes` 10..60, `quote_policy`)
 * live in host preferences / sidecar JSON rather than mutating this schema.
 */
@Serializable
data class MixReadSettings(
    val enabled: Boolean = true,
    val level: Int = 1,
    val hints: Boolean = true,
    val autoSpeak: Boolean = false,
    val protectedWords: Set<String> = emptySet(),
    val domain: String = "general",
    val reviewEnabled: Boolean = true,
    val reviewVoice: Boolean = true,
    val reviewMinutes: Int = 8,
    val hintScale: Float = DEFAULT_HINT_SCALE,
    val hintSpacingEm: Float = DEFAULT_HINT_SPACING_EM,
    val densityLevel: Int = level,
    val difficultyMax: Int = level,
    val enabledPackIds: Set<String> = MixReadPackIds.defaultPacksForLegacyDomain(domain),
    val languagePair: String = MixReadPackIds.DEFAULT_LANGUAGE_PAIR,
) {
    val effectiveDensityLevel: Int get() = densityLevel.coerceIn(1, 4)
    val effectiveDifficultyMax: Int get() = difficultyMax.coerceIn(1, 4)
    val effectivePackIds: Set<String> get() = MixReadPackIds.normalizePacks(enabledPackIds, domain)
    val effectiveLanguagePair: String get() = languagePair.trim().ifEmpty { MixReadPackIds.DEFAULT_LANGUAGE_PAIR }

    fun normalized(): MixReadSettings {
        val normalizedDensity = densityLevel.coerceIn(1, 4)
        val normalizedDifficulty = difficultyMax.coerceIn(1, 4)
        val normalizedPacks = MixReadPackIds.normalizePacks(enabledPackIds, domain)
        val normalizedDomain = MixReadPackIds.legacyDomainForPacks(normalizedPacks)
        return copy(
            level = normalizedDensity,
            domain = normalizedDomain,
            reviewMinutes = reviewMinutes.coerceIn(1, 30),
            hintScale = normalizeHintScale(hintScale),
            hintSpacingEm = normalizeHintSpacingEm(hintSpacingEm),
            protectedWords = protectedWords.map(String::trim).filter(String::isNotEmpty).toSet(),
            densityLevel = normalizedDensity,
            difficultyMax = normalizedDifficulty,
            enabledPackIds = normalizedPacks,
            languagePair = effectiveLanguagePair,
        )
    }

    fun densityShortLabelZh(): String = when (effectiveDensityLevel) {
        1 -> "极轻"
        2 -> "适中"
        3 -> "较密"
        else -> "密集"
    }

    fun difficultyShortLabelZh(): String = when (effectiveDifficultyMax) {
        1 -> "基础"
        2 -> "常用"
        3 -> "进阶"
        else -> "全部"
    }

    fun statusBadgeLabel(): String = if (!enabled) "混读·关" else "混读·${densityShortLabelZh()}"

    companion object {
        const val DEFAULT_HINT_SCALE = 0.40f
        const val DEFAULT_HINT_SPACING_EM = 0.02f

        fun normalizeHintScale(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0.30f, 0.60f) else DEFAULT_HINT_SCALE

        fun normalizeHintSpacingEm(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0f, 0.25f) else DEFAULT_HINT_SPACING_EM
    }
}

@Serializable
data class MixReadDailyStat(
    val newWords: Int = 0,
    val exposures: Int = 0,
    val reviewsAttempted: Int = 0,
    val reviewsCorrect: Int = 0,
    val sessionsCompleted: Int = 0,
) {
    init {
        require(
            newWords >= 0 && exposures >= 0 &&
                reviewsAttempted >= 0 && reviewsCorrect >= 0 && sessionsCompleted >= 0,
        ) { "Daily learning counts must be nonnegative" }
    }
}

@Serializable
data class MixReadWordState(
    val exposures: Int = 0,
    val correct: Int = 0,
    val familiar: Boolean = false,
    val dueMillis: Long = Long.MAX_VALUE,
    val streak: Int = 0,
    val intervalMillis: Long = 0,
    val lastReviewAttemptId: String = "",
    val lastReviewAttemptCorrect: Boolean? = null,
    val lastExposurePageKey: String = "",
    val firstSeenMillis: Long = 0L,
    val lastReviewedMillis: Long = 0L,
    val masteredAtMillis: Long = 0L,
) {
    init {
        require(exposures >= 0 && correct >= 0 && streak >= 0 && intervalMillis >= 0) {
            "Learning counts must be nonnegative"
        }
    }
}

@Serializable
data class MixReadReviewState(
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
    val partialPageSeconds: Map<String, Double> = emptyMap(),
    val invitationCooldownUntilMillis: Long = 0L,
)

@Serializable
data class MixReadReviewItem(
    val attemptId: String,
    val wordId: String,
    val context: String = "",
    val remedial: Boolean = false,
)

@Serializable
data class MixReadReviewProgress(
    val item: MixReadReviewItem,
    val phase: String = "question",
    val answeredCorrect: Boolean? = null,
)
