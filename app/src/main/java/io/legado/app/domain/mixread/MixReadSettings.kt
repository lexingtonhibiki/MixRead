package io.legado.app.domain.mixread

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

internal enum class MixReadVocabulary(val id: String, val domain: String) {
    NOVEL("general", "general"),
    NOVEL_DAILY("novel-daily", "general"),
    EXAM_PRACTICE("exam-practice", "general"),
    TECHNICAL("technical", "technical");

    companion object {
        fun find(id: String?): MixReadVocabulary? = entries.firstOrNull { it.id == id }
        fun resolve(id: String?): MixReadVocabulary = find(id) ?: NOVEL
    }
}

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
) {
    companion object {
        const val DEFAULT_HINT_SCALE = 0.40f
        const val DEFAULT_HINT_SPACING_EM = 0.02f

        fun normalizeHintScale(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0.30f, 0.60f) else DEFAULT_HINT_SCALE

        fun normalizeHintSpacingEm(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0f, 0.25f) else DEFAULT_HINT_SPACING_EM
    }
}

interface MixReadSettingsGateway {
    val currentSettings: MixReadSettings
    val settings: StateFlow<MixReadSettings>
    val wordStates: StateFlow<Map<String, MixReadWordState>>
    val reviewState: StateFlow<MixReadReviewState>

    suspend fun update(transform: (MixReadSettings) -> MixReadSettings)

    suspend fun updateWordState(
        wordId: String,
        transform: (MixReadWordState) -> MixReadWordState,
    )

    suspend fun updateReviewState(transform: (MixReadReviewState) -> MixReadReviewState)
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
) {
    init {
        require(exposures >= 0 && correct >= 0 && streak >= 0 && intervalMillis >= 0) { "Learning counts must be nonnegative" }
    }
}

/** Bounded, local review state. A hidden/skipped current card remains here until resumed. */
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
    /** question -> revealed -> correction; correction never grades mastery. */
    val phase: String = "question",
    val answeredCorrect: Boolean? = null,
)
