package io.mixread.core.review

import kotlinx.serialization.Serializable

/** Shared constants for MixRead 30-minute gentle review, receipts, and scaffolding attenuation. */
object MixReadReviewConstants {
    const val DEFAULT_REVIEW_MINUTES = 30
    const val MIN_REVIEW_MINUTES = 10
    const val MAX_REVIEW_MINUTES = 60

    const val MIN_TARGET_REVIEW_SIZE = 3
    const val DEFAULT_TARGET_REVIEW_SIZE = 4
    const val MAX_TARGET_REVIEW_SIZE = 5

    const val MAX_SESSION_ENCOUNTERS = 64
    const val MAX_ARCHIVED_RECEIPTS = 60
    const val MAX_RECENT_SESSION_SUMMARIES = 12
    const val UPGRADE_WINDOW_SIZE = 3

    const val MIN_QUALIFIED_DWELL_SECONDS = 4.0
    const val MAX_EFFECTIVE_SECONDS = 3_600.0
    const val SPEED_LIMIT_CHARS_PER_SECOND = 15.0
    const val MIN_WORD_VISIBLE_SECONDS = 2.0

    const val INVITATION_AUTO_HIDE_MILLIS = 12_000L
    const val INVITATION_IGNORE_PAGE_TURNS = 2
    const val NIGHT_QUIET_KELVIN_THRESHOLD = 3500

    const val DAY_MILLIS = 86_400_000L
    const val SEVEN_DAYS_MILLIS = 7L * DAY_MILLIS
    const val RECHECK_INTERVAL_MILLIS = 14L * DAY_MILLIS
    const val RETRY_DELAY_MILLIS = 600_000L
    const val MAX_INTERVAL_MILLIS = 30L * DAY_MILLIS

    const val PHASE_QUESTION = "question"
    const val PHASE_REVEALED = "revealed"

    const val UPGRADE_MAX_LOOKUP_RATE = 0.05
    const val UPGRADE_MIN_RECOGNITION_RATE = 0.85
    const val DEFAULT_UPGRADE_MIN_SESSION_SECONDS = MIN_REVIEW_MINUTES * 60.0

    fun normalizeReviewMinutes(minutes: Int): Int =
        minutes.coerceIn(MIN_REVIEW_MINUTES, MAX_REVIEW_MINUTES)

    fun normalizeTargetReviewSize(size: Int): Int =
        size.coerceIn(MIN_TARGET_REVIEW_SIZE, MAX_TARGET_REVIEW_SIZE)
}

/** Input describing one word exposure or active lookup observed during reading. */
@Serializable
data class EncounterInput(
    val wordId: String,
    val bookKey: String,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val snippet: String = "",
    val seenAtMillis: Long = 0L,
    val tapped: Boolean = false,
    val encounterCount: Int = 1,
    val isDue: Boolean = false,
    val isNew: Boolean = false,
    val contextOffset: Int? = null,
) {
    init {
        require(wordId.isNotBlank()) { "wordId must not be blank" }
        require(encounterCount >= 1) { "encounterCount must be >= 1" }
        require(seenAtMillis >= 0L) { "seenAtMillis must be >= 0" }
    }
}

/** Bounded session encounter record prioritized for the current reading cycle's gentle recap. */
@Serializable
data class SessionEncounter(
    val wordId: String,
    val bookKey: String,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val snippet: String = "",
    val seenAtMillis: Long = 0L,
    val tapped: Boolean = false,
    val encounterCount: Int = 1,
    val isDue: Boolean = false,
    val isNew: Boolean = false,
    val contextOffset: Int? = null,
) {
    init {
        require(wordId.isNotBlank()) { "wordId must not be blank" }
        require(encounterCount >= 1) { "encounterCount must be >= 1" }
        require(seenAtMillis >= 0L) { "seenAtMillis must be >= 0" }
    }
}

/** Bookmark-ribbon invitation and review lifecycle state machine. */
@Serializable
sealed interface InvitationState {
    @Serializable
    data object Reading : InvitationState

    @Serializable
    data class QuietSummaryPending(
        val effectiveSeconds: Double,
        val encounterCount: Int,
        val uniqueWordCount: Int,
        val eyeCareKelvin: Int,
        val bookTitle: String = "",
        val chapterTitle: String = "",
        val triggeredAtMillis: Long = 0L,
    ) : InvitationState

    @Serializable
    data class Invited(
        val effectiveSeconds: Double,
        val encounterCount: Int,
        val suggestedReviewCount: Int,
        val shownAtMillis: Long,
        val pageTurnsSinceShown: Int = 0,
        val bookTitle: String = "",
        val chapterTitle: String = "",
        val isResume: Boolean = false,
    ) : InvitationState

    @Serializable
    data class Reviewing(
        val totalCount: Int,
        val completedCount: Int = 0,
        val startedAtMillis: Long = 0L,
    ) : InvitationState

    @Serializable
    data class Receipt(
        val receipt: MixReadReadingReceipt,
    ) : InvitationState

    @Serializable
    data class NightReceipt(
        val receipt: MixReadReadingReceipt,
    ) : InvitationState
}

/** First-encounter memory anchor attached to a word card and learning wordbook. */
@Serializable
data class MixReadWordFootprint(
    val firstBookTitle: String,
    val firstChapterTitle: String,
    val firstSnippet: String,
    val firstSeenAtMillis: Long = 0L,
    val firstBookKey: String = "",
) {
    fun formatLabelZh(): String = when {
        firstBookTitle.isNotBlank() && firstChapterTitle.isNotBlank() ->
            "初见于《$firstBookTitle》· $firstChapterTitle"
        firstBookTitle.isNotBlank() -> "初见于《$firstBookTitle》"
        firstChapterTitle.isNotBlank() -> "初见于 $firstChapterTitle"
        else -> ""
    }

    companion object {
        /** Writes the footprint only on first encounter; subsequent encounters preserve the origin. */
        fun recordIfAbsent(
            existing: MixReadWordFootprint?,
            encounter: SessionEncounter,
        ): MixReadWordFootprint = existing ?: MixReadWordFootprint(
            firstBookTitle = encounter.bookTitle.trim(),
            firstChapterTitle = encounter.chapterTitle.trim(),
            firstSnippet = encounter.snippet.trim(),
            firstSeenAtMillis = encounter.seenAtMillis,
            firstBookKey = encounter.bookKey.trim(),
        )

        /** Records footprints into a map without overwriting any existing word origin. */
        fun mergeInto(
            existingMap: Map<String, MixReadWordFootprint>,
            encounters: Collection<SessionEncounter>,
        ): Map<String, MixReadWordFootprint> {
            if (encounters.isEmpty()) return existingMap
            var result: LinkedHashMap<String, MixReadWordFootprint>? = null
            for (encounter in encounters) {
                if (encounter.wordId in existingMap) continue
                if (result == null) result = LinkedHashMap(existingMap)
                if (encounter.wordId !in result) {
                    result[encounter.wordId] = MixReadWordFootprint(
                        firstBookTitle = encounter.bookTitle.trim(),
                        firstChapterTitle = encounter.chapterTitle.trim(),
                        firstSnippet = encounter.snippet.trim(),
                        firstSeenAtMillis = encounter.seenAtMillis,
                        firstBookKey = encounter.bookKey.trim(),
                    )
                }
            }
            return result ?: existingMap
        }
    }
}

/** Pure JVM per-word learning state consumed by scaffolding and review grading. */
@Serializable
data class MixReadWordProgress(
    val exposures: Int = 0,
    val correct: Int = 0,
    val familiar: Boolean = false,
    val dueMillis: Long = Long.MAX_VALUE,
    val streak: Int = 0,
    val intervalMillis: Long = 0L,
    val lastReviewAttemptId: String = "",
    val lastReviewAttemptCorrect: Boolean? = null,
    val lastExposurePageKey: String = "",
    val firstSeenMillis: Long = 0L,
    val lastReviewedMillis: Long = 0L,
    val masteredAtMillis: Long = 0L,
    val muted: Boolean = false,
    val footprint: MixReadWordFootprint? = null,
) {
    init {
        require(exposures >= 0 && correct >= 0 && streak >= 0 && intervalMillis >= 0L) {
            "Learning counts must be nonnegative"
        }
    }
}

/** Four-stage progressive scaffolding attenuation levels. */
@Serializable
enum class ScaffoldingStage(val stage: Int, val labelZh: String) {
    STAGE_0_NEW(0, "初见"),
    STAGE_1_FAMILIAR(1, "眼熟"),
    STAGE_2_BARE(2, "裸读"),
    STAGE_3_RETIRED(3, "隐退让位"),
}

/** Rendering and scheduling decision produced by [MixReadScaffoldingPolicy]. */
@Serializable
data class ScaffoldingDecision(
    val stage: ScaffoldingStage,
    val showHint: Boolean,
    val showUnderline: Boolean,
    /**
     * Normalized hint visibility weight for callers that need a scalar token:
     * Stage 0 = 1.0f, Stage 1 = 0.55f, Stage 2/3 = 0.0f.
     *
     * IMPORTANT: To preserve WCAG contrast on dark/OLED backgrounds, never multiply
     * [darkHintAlpha] by this value; use [resolvedHintAlpha] directly instead.
     */
    val hintOpacity: Float,
    val lightHintAlpha: Float,
    val darkHintAlpha: Float,
    val lightUnderlineAlpha: Float,
    val darkUnderlineAlpha: Float,
    val cooldownMultiplier: Double,
    val priorityWeight: Double,
    val suppressReplacement: Boolean = false,
    val allowRareRecheck: Boolean = false,
    val isMuted: Boolean = false,
) {
    fun resolvedHintAlpha(isDark: Boolean): Float = when {
        !showHint -> 0f
        isDark -> darkHintAlpha
        else -> lightHintAlpha
    }

    fun resolvedUnderlineAlpha(isDark: Boolean): Float = when {
        !showUnderline -> 0f
        isDark -> darkUnderlineAlpha
        else -> lightUnderlineAlpha
    }
}

/** Ultra-light 60-second review interaction modes. */
@Serializable
enum class MixReadReviewMode {
    CONTEXT_REPLAY,
    FLASHCARD,
    QUIZ_4,
    LISTENING,
}

/** Lightweight lexicon descriptor consumed by [MixReadReviewPolicy] without coupling module internals. */
@Serializable
data class ReviewWordEntry(
    val id: String,
    val source: String,
    val target: String,
    val meaning: String,
    val pos: String = "n.",
    val domain: String = "general",
    val reading: String = "",
    val ipaUk: String? = null,
    val tier: Int = 1,
)

@Serializable
data class MixReadReviewOption(
    val optionId: String,
    val meaning: String,
    val isCorrect: Boolean = false,
)

@Serializable
data class MixReadReviewItem(
    val attemptId: String,
    val wordId: String,
    val context: String = "",
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val mode: MixReadReviewMode = MixReadReviewMode.CONTEXT_REPLAY,
    val tapped: Boolean = false,
    val contextOffset: Int? = null,
    val isReinforcement: Boolean = false,
    val familiar: Boolean = false,
)

@Serializable
data class MixReadReviewCard(
    val attemptId: String,
    val wordId: String,
    val target: String,
    val source: String,
    val reading: String = "",
    val ipaUk: String? = null,
    val correctMeaning: String,
    val contextSnippet: String,
    val highlightStart: Int = -1,
    val highlightEnd: Int = -1,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val mode: MixReadReviewMode = MixReadReviewMode.CONTEXT_REPLAY,
    val options: List<MixReadReviewOption> = emptyList(),
    val phase: String = MixReadReviewConstants.PHASE_QUESTION,
    val answeredCorrect: Boolean? = null,
    val tapped: Boolean = false,
    val audioEnabled: Boolean = true,
    val footprint: MixReadWordFootprint? = null,
    val encouragementNote: String = "",
    val isReinforcement: Boolean = false,
    val familiar: Boolean = false,
)

/** Warm, anti-anxiety reading receipt generated at review completion, skip, or night exit. */
@Serializable
data class MixReadReadingReceipt(
    val receiptId: String,
    val endedAtMillis: Long,
    val bookTitle: String,
    val chapterTitle: String,
    val effectiveSeconds: Double,
    val hanziCount: Int,
    val encounterCount: Int,
    val newFamiliarCount: Int,
    val reviewedCount: Int,
    val skippedQuiz: Boolean,
    val nightQuiet: Boolean,
    val headline: String = "",
    val durationLine: String = "",
    val statsLine: String = "",
    val encouragement: String = "",
    val gentleUpgradeSuggestion: String? = null,
    val encounteredWordIds: List<String> = emptyList(),
)

/** Target knob referenced by the gentle adaptive upgrade hint. */
@Serializable
enum class UpgradeSuggestionTarget {
    VOCAB_FLOOR,
    DENSITY,
}

/** Compact per-session metrics retained for rolling 3-session adaptive suggestions. */
@Serializable
data class SessionSummarySnapshot(
    val endedAtMillis: Long,
    val effectiveSeconds: Double,
    val encounterCount: Int,
    val lookupCount: Int,
    val reviewedCount: Int,
    val recognizedCount: Int,
) {
    init {
        require(effectiveSeconds.isFinite() && effectiveSeconds >= 0.0) {
            "effectiveSeconds must be finite and >= 0"
        }
        require(encounterCount >= 0 && lookupCount >= 0 && reviewedCount >= 0 && recognizedCount >= 0) {
            "Session summary counts must be nonnegative"
        }
    }

    val lookupRate: Double
        get() = if (encounterCount <= 0) 0.0 else lookupCount.toDouble() / encounterCount.toDouble()

    val recognitionRate: Double
        get() = if (reviewedCount <= 0) 0.0 else recognizedCount.toDouble() / reviewedCount.toDouble()
}

/** Immutable configuration controlling foreground session tracking and ribbon invitations. */
@Serializable
data class MixReadSessionConfig(
    val reviewEnabled: Boolean = true,
    val reviewMinutes: Int = MixReadReviewConstants.DEFAULT_REVIEW_MINUTES,
    val reviewVoice: Boolean = true,
    val nightQuietKelvinThreshold: Int = MixReadReviewConstants.NIGHT_QUIET_KELVIN_THRESHOLD,
    val maxSessionEncounters: Int = MixReadReviewConstants.MAX_SESSION_ENCOUNTERS,
    val targetReviewSize: Int = MixReadReviewConstants.DEFAULT_TARGET_REVIEW_SIZE,
    val autoHideMillis: Long = MixReadReviewConstants.INVITATION_AUTO_HIDE_MILLIS,
    val ignorePageTurns: Int = MixReadReviewConstants.INVITATION_IGNORE_PAGE_TURNS,
    val minDwellSeconds: Double = MixReadReviewConstants.MIN_QUALIFIED_DWELL_SECONDS,
) {
    val effectiveReviewMinutes: Int
        get() = MixReadReviewConstants.normalizeReviewMinutes(reviewMinutes)

    val targetSeconds: Double
        get() = effectiveReviewMinutes * 60.0

    val effectiveTargetReviewSize: Int
        get() = MixReadReviewConstants.normalizeTargetReviewSize(targetReviewSize)

    fun normalized(): MixReadSessionConfig = copy(
        reviewMinutes = effectiveReviewMinutes,
        nightQuietKelvinThreshold = nightQuietKelvinThreshold.coerceIn(1000, 6500),
        maxSessionEncounters = maxSessionEncounters.coerceIn(1, 256),
        targetReviewSize = effectiveTargetReviewSize,
        autoHideMillis = autoHideMillis.coerceAtLeast(1_000L),
        ignorePageTurns = ignorePageTurns.coerceAtLeast(1),
        minDwellSeconds = if (minDwellSeconds.isFinite() && minDwellSeconds > 0.0) {
            minDwellSeconds
        } else {
            MixReadReviewConstants.MIN_QUALIFIED_DWELL_SECONDS
        },
    )
}

/** Serializable persistence snapshot for `session_journal.json`. */
@Serializable
data class SessionTrackerSnapshot(
    val config: MixReadSessionConfig = MixReadSessionConfig(),
    val effectiveSeconds: Double = 0.0,
    val hanziCount: Int = 0,
    val totalEncounterCount: Int = 0,
    val lookupCount: Int = 0,
    val newFamiliarCount: Int = 0,
    val currentBookTitle: String = "",
    val currentChapterTitle: String = "",
    val state: InvitationState = InvitationState.Reading,
    val sessionEncounters: List<SessionEncounter> = emptyList(),
    val archivedReceipts: List<MixReadReadingReceipt> = emptyList(),
    val recentSessionSummaries: List<SessionSummarySnapshot> = emptyList(),
    val receiptSequence: Long = 0L,
)
