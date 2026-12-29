package io.mixread.app.ui.mixread

import androidx.compose.runtime.Immutable

@Immutable
data class MixReadPackChip(
    val id: String,
    val displayName: String,
    val wordCount: Int,
    val languagePair: String = "zh-en",
    val isBuiltIn: Boolean = true,
)

@Immutable
data class MixReadWordLookupUi(
    val wordId: String,
    val target: String,
    val source: String,
    val reading: String = "",
    val ipaUk: String? = null,
    val meaning: String = "",
    val pos: String = "",
    val snippet: String = "",
    val tier: Int = 1,
    val stage: Int = 0,
    val exposures: Int = 0,
    val firstBookTitle: String = "",
    val firstChapterTitle: String = "",
    val muted: Boolean = false,
    val languagePair: String = "zh-en",
)

@Immutable
data class MixReadInvitationUi(
    val effectiveMinutes: Int,
    val encounterCount: Int,
    val isNightQuiet: Boolean = false,
)

@Immutable
data class MixReadReviewOptionUi(
    val wordId: String,
    val label: String,
)

enum class MixReadReviewMode(val label: String) {
    CHOICE("轻四选一"),
    FLASHCARD("一秒闪卡"),
    LISTENING("听音辨词"),
}

@Immutable
data class MixReadReviewCardUi(
    val attemptId: String,
    val wordId: String,
    val target: String,
    val source: String = "",
    val reading: String = "",
    val correctMeaning: String,
    val sourceSnippet: String = "",
    val options: List<MixReadReviewOptionUi> = emptyList(),
    val index: Int = 0,
    val total: Int = 1,
    val mode: MixReadReviewMode = MixReadReviewMode.CHOICE,
    val revealed: Boolean = false,
    val answeredCorrect: Boolean? = null,
    val voiceEnabled: Boolean = true,
    val isReinforcement: Boolean = false,
    val familiar: Boolean = false,
    val reinforcementQueued: Boolean = false,
)

@Immutable
data class MixReadReceiptUi(
    val receiptId: String,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val effectiveMinutes: Int,
    val hanziCount: Int = 0,
    val encounterCount: Int = 0,
    val newFamiliarCount: Int = 0,
    val reviewedCount: Int = 0,
    val skippedQuiz: Boolean = false,
    val nightQuiet: Boolean = false,
    val message: String = "",
    val isNightSummary: Boolean = false,
)
