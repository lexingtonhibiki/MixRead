package io.legado.app.feature.mixread

import androidx.compose.runtime.Stable
import io.legado.app.domain.mixread.MixReadSettings
import io.legado.app.domain.mixread.MixReadVocabulary
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Stable
data class MixReadSettingsDraft(
    val enabled: Boolean = true,
    val level: Int = 1,
    val hints: Boolean = true,
    val autoSpeak: Boolean = false,
    val protectedWords: String = "",
    val domain: String = "general",
    val reviewEnabled: Boolean = true,
    val reviewVoice: Boolean = true,
    val reviewMinutes: Int = 8,
    val hintScale: Float = MixReadSettings.DEFAULT_HINT_SCALE,
    val hintSpacingEm: Float = MixReadSettings.DEFAULT_HINT_SPACING_EM,
) {
    fun toSettings() = MixReadSettings(
        enabled = enabled,
        level = level.coerceIn(1, 4),
        hints = hints,
        autoSpeak = autoSpeak,
        protectedWords = protectedWords.split(',', '，', '\n', '\r')
            .map(String::trim).filter(String::isNotEmpty).toSet(),
        domain = MixReadVocabulary.resolve(domain).id,
        reviewEnabled = reviewEnabled,
        reviewVoice = reviewVoice,
        reviewMinutes = reviewMinutes.coerceIn(1, 30),
        hintScale = MixReadSettings.normalizeHintScale(hintScale),
        hintSpacingEm = MixReadSettings.normalizeHintSpacingEm(hintSpacingEm),
    )

    companion object {
        fun from(settings: MixReadSettings) = MixReadSettingsDraft(
            settings.enabled, settings.level, settings.hints, settings.autoSpeak,
            settings.protectedWords.sorted().joinToString("，"), settings.domain,
            settings.reviewEnabled, settings.reviewVoice, settings.reviewMinutes,
            MixReadSettings.normalizeHintScale(settings.hintScale),
            MixReadSettings.normalizeHintSpacingEm(settings.hintSpacingEm),
        )
    }
}

@Stable
data class MixReadWordUiState(
    val id: String,
    val english: String,
    val chinese: String,
    val pos: String,
    val phonetic: String,
    val context: String,
)

enum class MixReadNotice { SAVE_FAILED, VOICE_UNAVAILABLE, SPEECH_FAILED, REVIEW_SAVE_FAILED }

@Stable
data class MixReadReviewOption(val wordId: String, val meaning: String)

@Stable
data class MixReadReviewCard(
    val attemptId: String,
    val wordId: String,
    val english: String,
    val correctMeaning: String,
    val context: String,
    val options: ImmutableList<MixReadReviewOption> = persistentListOf(),
    val phase: String = "question",
    val answeredCorrect: Boolean? = null,
    val remedial: Boolean = false,
)

/** Only foreground time for this actually visible page/word, supplied by the reader host. */
data class MixReadVisibleWord(
    val wordId: String,
    val context: String,
    val visibleSeconds: Double,
    val contextOffset: Int? = null,
)

@Stable
data class MixReadUiState(
    val settingsVisible: Boolean = false,
    val draft: MixReadSettingsDraft = MixReadSettingsDraft(),
    val persistedEnabled: Boolean = true,
    val saving: Boolean = false,
    val word: MixReadWordUiState? = null,
    val notice: MixReadNotice? = null,
    /** Durable renderer request; the host acknowledges after rebuilding. */
    val relayoutRevision: Long = 0,
    val appliedRelayoutRevision: Long = 0,
    val review: MixReadReviewCard? = null,
    val reviewVisible: Boolean = false,
    val reviewPending: Boolean = false,
    val reviewBusy: Boolean = false,
    val reviewVoice: Boolean = true,
    val reviewCompleted: Int = 0,
    val reviewTotal: Int = 0,
    val reviewAllowed: Boolean = true,
)

sealed interface MixReadIntent {
    data object OpenSettings : MixReadIntent
    data object DismissSettings : MixReadIntent
    data class EditDraft(val draft: MixReadSettingsDraft) : MixReadIntent
    data object ResetHintAppearance : MixReadIntent
    data object SaveSettings : MixReadIntent
    data object EnableAndApply : MixReadIntent
    data class OpenWord(val id: String, val context: String, val contextOffset: Int? = null) : MixReadIntent
    data object DismissWord : MixReadIntent
    data object SpeakWord : MixReadIntent
    data class SpeechFailed(val unavailable: Boolean) : MixReadIntent
    data class RelayoutApplied(val revision: Long) : MixReadIntent
    data object ClearNotice : MixReadIntent
    data class RecordPageReading(
        val pageKey: String,
        val originalChineseChars: Int,
        val foregroundSeconds: Double,
        val visibleWords: List<MixReadVisibleWord>,
        val nowMillis: Long = System.currentTimeMillis(),
        val allowReviewPrompt: Boolean = false,
    ) : MixReadIntent
    data object ResumeReview : MixReadIntent
    data object SkipReview : MixReadIntent
    data class AnswerReview(val optionId: String?) : MixReadIntent
    data object ContinueReview : MixReadIntent
    data object SpeakReview : MixReadIntent
    data class SetReviewVoice(val enabled: Boolean) : MixReadIntent
}

sealed interface MixReadEffect {
    data class Speak(val english: String) : MixReadEffect
    data object StopSpeech : MixReadEffect
}
