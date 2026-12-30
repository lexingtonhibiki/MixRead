package io.mixread.core.review

import io.mixread.core.fsrs.Fsrs5Scheduler
import io.mixread.core.fsrs.FsrsCardState
import io.mixread.core.fsrs.WordVisibilityStatus
import kotlin.math.abs

data class StudyQuizSnippet(
    val text: String,
    val bookTitle: String = "",
    val chapterTitle: String = "",
)

data class StudyQuizWordCandidate(
    val entry: ReviewWordEntry,
    val exposures: Int,
    val familiar: Boolean,
    val muted: Boolean,
    val dueMillis: Long,
    val lastSeenMillis: Long,
    val snippet: StudyQuizSnippet?,
) {
    /** Explicit permanent user mute: never auto-wakes. */
    fun isExplicitlySuppressed(): Boolean =
        muted && (dueMillis == Long.MAX_VALUE || dueMillis <= 0L)

    /** Finite FSRS-5 dormancy still active at [nowMillis] (`nowMillis < dueMillis`). */
    fun isDormantAt(nowMillis: Long): Boolean =
        muted && dueMillis in 1L until Long.MAX_VALUE && nowMillis < dueMillis

    /** Finite FSRS-5 dormancy expired at [nowMillis] (`nowMillis >= dueMillis`) and ready for recheck. */
    fun isDormancyExpiredAt(nowMillis: Long): Boolean =
        muted && dueMillis in 1L until Long.MAX_VALUE && nowMillis >= dueMillis
}

data class StudyQuizOption(
    val optionId: String,
    val label: String,
    val isCorrect: Boolean,
)

data class StudyQuizCard(
    val attemptId: String,
    val wordId: String,
    val target: String,
    val source: String,
    val reading: String,
    val ipaUk: String?,
    val tier: Int,
    val correctMeaning: String,
    val options: List<StudyQuizOption>,
    val novelSnippet: String,
    val maskedSnippet: String,
    val bookTitle: String,
    val chapterTitle: String,
    val fromEncounter: Boolean,
    val familiar: Boolean = false,
    val isReinforcement: Boolean = false,
) {
    val defaultShowContext: Boolean
        get() = !familiar && novelSnippet.isNotBlank()
}

enum class StudySwipeAction {
    SWIPE_RIGHT_TOO_EASY,
    SWIPE_LEFT_UNFAMILIAR,
    CHOICE_CORRECT,
    CHOICE_WRONG,
}

/**
 * Pure JVM engine for the voluntary, lightweight Baicizhan-style swipe card quiz
 * inside the Learn tab. Supports:
 * - Encounter-first ordering (due & unfamiliar encountered words before fresh calibration words)
 * - Novel context snippet masking so Chinese source words never spoil the 4-choice quiz
 * - Zero-pressure right-swipe "太简单 · 已掌握" (auto-mutes in novel reading) and left-swipe "还不熟"
 */
object StudySwipeQuizEngine {

    const val DEFAULT_DECK_SIZE = 12
    const val MAX_SNIPPET_CHARS = 90

    private val SENTENCE_BREAKS = setOf('。', '！', '？', '；', '\n', '\r')
    private val TERMINAL_PUNCTUATION = setOf('。', '！', '？', '；')
    private val CJK_PUNCTUATION = setOf(
        '，', '。', '！', '？', '；', '：', '、',
        '（', '）', '【', '】', '《', '》', '「', '」', '『', '』',
    )

    /**
     * Clips [raw] to the single sentence containing [anchor] (splitting on `。！？；\n\r`
     * while preserving terminal punctuation). If the sentence exceeds [maxChars], trims
     * a window of at most [maxChars] centered on [anchor].
     */
    fun clipSingleSentence(raw: String, anchor: String, maxChars: Int = MAX_SNIPPET_CHARS): String {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return ""
        val limit = maxChars.coerceAtLeast(1)

        val anchorIdx = if (anchor.isNotEmpty()) cleaned.indexOf(anchor) else -1
        if (anchorIdx >= 0) {
            var start = anchorIdx
            while (start > 0 && cleaned[start - 1] !in SENTENCE_BREAKS) start--
            var end = (anchorIdx + anchor.length).coerceAtMost(cleaned.length)
            while (end < cleaned.length && cleaned[end] !in SENTENCE_BREAKS) end++
            if (end < cleaned.length && cleaned[end] in TERMINAL_PUNCTUATION) end++

            val rawSlice = cleaned.substring(start, end)
            val leadingWs = rawSlice.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val sentence = rawSlice.trim()
            if (sentence.length <= limit) return sentence

            val rel = (anchorIdx - start - leadingWs)
                .coerceIn(0, (sentence.length - anchor.length).coerceAtLeast(0))
            val anchorCenter = rel + anchor.length / 2
            val windowStart = (anchorCenter - limit / 2)
                .coerceIn(0, (sentence.length - limit).coerceAtLeast(0))
            val windowEnd = (windowStart + limit).coerceAtMost(sentence.length)
            return sentence.substring(windowStart, windowEnd).trim()
        }

        // Fallback when anchor is blank or absent: first non-blank sentence, capped to limit.
        var cursor = 0
        while (cursor < cleaned.length) {
            var end = cursor
            while (end < cleaned.length && cleaned[end] !in SENTENCE_BREAKS) end++
            if (end < cleaned.length && cleaned[end] in TERMINAL_PUNCTUATION) end++
            val candidate = cleaned.substring(cursor, end).trim()
            if (candidate.isNotEmpty()) {
                return if (candidate.length <= limit) candidate else candidate.take(limit).trim()
            }
            cursor = end + 1
        }
        return if (cleaned.length <= limit) cleaned else cleaned.take(limit).trim()
    }

    /**
     * Replaces the occurrence of [source] closest to the snippet center with [target]
     * so readers get natural novel context without leaking the Chinese answer before choosing.
     * Pads a single ASCII space around [target] when adjacent to CJK/letter/digit characters,
     * never adding spaces next to CJK punctuation or existing whitespace.
     */
    fun maskSourceInSnippet(snippet: String, source: String, target: String): String {
        if (snippet.isBlank()) return ""
        if (source.isBlank() || target.isBlank()) return snippet
        val center = snippet.length / 2.0
        var bestStart = -1
        var bestDist = Double.POSITIVE_INFINITY
        var from = 0
        while (from <= snippet.length - source.length) {
            val idx = snippet.indexOf(source, startIndex = from)
            if (idx < 0) break
            val occCenter = idx + source.length / 2.0
            val dist = abs(occCenter - center)
            if (dist < bestDist) {
                bestDist = dist
                bestStart = idx
            }
            from = idx + 1
        }
        if (bestStart < 0) return snippet
        val bestEnd = bestStart + source.length
        val padBefore = bestStart > 0 &&
            !target.first().isWhitespace() &&
            needsSpaceAroundTarget(snippet[bestStart - 1])
        val padAfter = bestEnd < snippet.length &&
            !target.last().isWhitespace() &&
            needsSpaceAroundTarget(snippet[bestEnd])
        return buildString(snippet.length - source.length + target.length + 2) {
            append(snippet, 0, bestStart)
            if (padBefore) append(' ')
            append(target)
            if (padAfter) append(' ')
            append(snippet, bestEnd, snippet.length)
        }
    }

    private fun needsSpaceAroundTarget(ch: Char): Boolean {
        if (ch.isWhitespace() || ch in CJK_PUNCTUATION) return false
        if (ch.isLetterOrDigit()) return true
        return ch in '\u3400'..'\u4DBF' ||
            ch in '\u4E00'..'\u9FFF' ||
            ch in '\uF900'..'\uFAFF'
    }

    /**
     * Creates at most one end-of-round reinforcement card for a missed word.
     * Returns `null` if [missed] is already a reinforcement card or [missed.wordId]
     * is already in [reinforcedWordIds].
     */
    fun createReinforcementCard(
        missed: StudyQuizCard,
        reinforcedWordIds: Set<String>,
    ): StudyQuizCard? {
        if (missed.isReinforcement || missed.wordId in reinforcedWordIds) return null
        val recheckAttemptId = "${missed.attemptId}:recheck"
        val rotatedOptions = if (missed.options.size <= 1) {
            missed.options
        } else {
            val shift = ((recheckAttemptId.hashCode() and Int.MAX_VALUE) % (missed.options.size - 1)) + 1
            missed.options.drop(shift) + missed.options.take(shift)
        }
        return missed.copy(
            attemptId = recheckAttemptId,
            options = rotatedOptions,
            isReinforcement = true,
            familiar = false,
        )
    }

    fun buildDeck(
        candidates: List<StudyQuizWordCandidate>,
        distractorIndex: MixReadReviewPolicy.DistractorIndex,
        deckSize: Int = DEFAULT_DECK_SIZE,
        nowMillis: Long = 0L,
        englishAccent: String = "en-US",
        fallbackSnippetProvider: ((source: String) -> StudyQuizSnippet?)? = null,
    ): List<StudyQuizCard> {
        val targetCount = deckSize.coerceIn(1, 50)
        val eligible = candidates
            .asSequence()
            .filter { candidate ->
                val isVisible = !candidate.muted || candidate.isDormancyExpiredAt(nowMillis)
                isVisible && candidate.entry.target.isNotBlank() && candidate.entry.meaning.isNotBlank()
            }
            .distinctBy { it.entry.id }
            .toList()
        if (eligible.isEmpty()) return emptyList()

        val encounteredLearning = eligible
            .filter { it.exposures > 0 && !it.familiar }
            .sortedWith(
                compareByDescending<StudyQuizWordCandidate> { it.dueMillis <= nowMillis }
                    .thenByDescending { it.exposures }
                    .thenByDescending { it.lastSeenMillis }
                    .thenBy { it.entry.id },
            )
        val encounteredFamiliar = eligible
            .filter {
                (it.exposures > 0 && it.familiar) ||
                    (it.exposures <= 0 && it.isDormancyExpiredAt(nowMillis))
            }
            .sortedWith(
                compareBy<StudyQuizWordCandidate> { it.dueMillis }
                    .thenByDescending { it.lastSeenMillis }
                    .thenBy { it.entry.id },
            )
        val unencountered = spreadAcrossTiers(
            eligible
                .filter { it.exposures <= 0 && !it.isDormancyExpiredAt(nowMillis) }
                .sortedWith(
                    compareBy<StudyQuizWordCandidate> { it.entry.tier }
                        .thenBy { ((it.entry.id.hashCode().toLong() xor nowMillis) and Long.MAX_VALUE) },
                ),
        )

        val picked = (encounteredLearning + encounteredFamiliar + unencountered).take(targetCount)
        return picked.mapIndexed { idx, candidate ->
            val entry = candidate.entry
            val resolvedSnippet = candidate.snippet?.takeIf { it.text.isNotBlank() }
                ?: fallbackSnippetProvider?.invoke(entry.source)?.takeIf { it.text.isNotBlank() }
            val rawSnippet = resolvedSnippet?.text
                ?.let { clipSingleSentence(it, entry.source, MAX_SNIPPET_CHARS) }
                .orEmpty()
            val masked = if (rawSnippet.isNotBlank()) {
                maskSourceInSnippet(rawSnippet, entry.source, entry.target)
            } else {
                ""
            }
            val answer = entry.meaning.ifBlank { entry.source }
            val distractors = distractorIndex.buildDistractors(
                wordId = entry.id,
                domain = entry.domain,
                pos = entry.pos,
                answer = answer,
            )
            val rawOptions = distractors.mapIndexed { dIdx, dLabel ->
                StudyQuizOption(
                    optionId = "${entry.id}:d:$dIdx",
                    label = dLabel,
                    isCorrect = false,
                )
            } + StudyQuizOption(
                optionId = entry.id,
                label = answer,
                isCorrect = true,
            )
            val attemptId = "swipe:$nowMillis:$idx:${entry.id}"
            val shift = (attemptId.hashCode() and Int.MAX_VALUE) % rawOptions.size
            val rotated = rawOptions.drop(shift) + rawOptions.take(shift)
            val reading = if (englishAccent == "en-GB" && !entry.ipaUk.isNullOrBlank()) {
                "${entry.ipaUk} (UK)"
            } else {
                entry.reading
            }

            StudyQuizCard(
                attemptId = attemptId,
                wordId = entry.id,
                target = entry.target,
                source = entry.source,
                reading = reading,
                ipaUk = entry.ipaUk,
                tier = entry.tier,
                correctMeaning = answer,
                options = rotated,
                novelSnippet = rawSnippet,
                maskedSnippet = masked,
                bookTitle = resolvedSnippet?.bookTitle.orEmpty(),
                chapterTitle = resolvedSnippet?.chapterTitle.orEmpty(),
                fromEncounter = candidate.exposures > 0,
                familiar = candidate.familiar,
                isReinforcement = false,
            )
        }
    }

    /**
     * Applies a swipe or 4-choice quiz decision and returns `(updatedProgress, shouldMute)`.
     * Right swipe ("太简单") schedules finite FSRS-5 dormancy (`30..365` days via [Fsrs5Scheduler.deferAsTooEasy])
     * with `muted = true` and `shouldMute = true` so the word pauses cleanly and wakes on expiry.
     * When [isReinforcement] is true, only [StudySwipeAction.SWIPE_RIGHT_TOO_EASY] mutates state
     * so reinforcement never erases a first-attempt miss or upgrades streak/familiar/interval.
     */
    fun applyDecision(
        current: MixReadWordProgress,
        action: StudySwipeAction,
        attemptId: String,
        nowMillis: Long,
        isReinforcement: Boolean = false,
    ): Pair<MixReadWordProgress, Boolean> {
        if (isReinforcement && action != StudySwipeAction.SWIPE_RIGHT_TOO_EASY) {
            return current to false
        }
        return when (action) {
            StudySwipeAction.SWIPE_RIGHT_TOO_EASY -> {
                if (attemptId.isNotBlank() && current.lastReviewAttemptId == attemptId) {
                    return current to current.muted
                }
                val fsrsState = FsrsCardState(
                    stabilityDays = if (current.intervalMillis > 0L) {
                        current.intervalMillis.toDouble() / Fsrs5Scheduler.DAY_MILLIS.toDouble()
                    } else {
                        0.0
                    },
                    reps = current.streak.coerceAtLeast(0),
                    lapses = (current.exposures - current.correct).coerceAtLeast(0),
                    lastReviewMillis = current.lastReviewedMillis.coerceAtLeast(0L),
                    dueMillis = if (current.dueMillis == Long.MAX_VALUE) 0L else current.dueMillis.coerceAtLeast(0L),
                    status = if (current.muted) WordVisibilityStatus.DORMANT else WordVisibilityStatus.ACTIVE,
                )
                val deferred = Fsrs5Scheduler.deferAsTooEasy(fsrsState, nowMillis)
                val minDormancyMillis = Fsrs5Scheduler.MIN_EASY_DORMANCY_DAYS * Fsrs5Scheduler.DAY_MILLIS
                val maxDormancyMillis = Fsrs5Scheduler.MAX_EASY_DORMANCY_DAYS * Fsrs5Scheduler.DAY_MILLIS
                val nextIntervalMillis = (deferred.dueMillis - nowMillis)
                    .coerceIn(minDormancyMillis, maxDormancyMillis)
                val nextDueMillis = if (nowMillis > Long.MAX_VALUE - nextIntervalMillis) {
                    Long.MAX_VALUE - 1L
                } else {
                    nowMillis + nextIntervalMillis
                }
                val nextStreak = maxOf(
                    (current.streak + 1).coerceAtMost(1000),
                    MixReadScaffoldingPolicy.STAGE_2_MIN_STREAK,
                )
                val safeFirstSeen = if (current.firstSeenMillis > 0L) current.firstSeenMillis else nowMillis
                val mastered = current.copy(
                    correct = if (current.correct < Int.MAX_VALUE) current.correct + 1 else current.correct,
                    streak = nextStreak,
                    intervalMillis = nextIntervalMillis,
                    dueMillis = nextDueMillis,
                    familiar = true,
                    muted = true,
                    lastReviewAttemptId = attemptId,
                    lastReviewAttemptCorrect = true,
                    firstSeenMillis = safeFirstSeen,
                    lastReviewedMillis = nowMillis,
                    masteredAtMillis = if (current.masteredAtMillis > 0L) current.masteredAtMillis else nowMillis,
                )
                mastered to true
            }
            StudySwipeAction.SWIPE_LEFT_UNFAMILIAR,
            StudySwipeAction.CHOICE_WRONG,
            -> {
                val graded = MixReadReviewPolicy.grade(
                    current = current,
                    known = false,
                    attemptId = attemptId,
                    nowMillis = nowMillis,
                )
                graded to false
            }
            StudySwipeAction.CHOICE_CORRECT -> {
                val graded = MixReadReviewPolicy.grade(
                    current = current,
                    known = true,
                    attemptId = attemptId,
                    nowMillis = nowMillis,
                )
                graded to false
            }
        }
    }

    private fun spreadAcrossTiers(items: List<StudyQuizWordCandidate>): List<StudyQuizWordCandidate> {
        if (items.size <= 1) return items
        val buckets = items.groupBy { it.entry.tier }.toSortedMap().values.map { it.toMutableList() }
        val result = ArrayList<StudyQuizWordCandidate>(items.size)
        var added = true
        while (added) {
            added = false
            for (bucket in buckets) {
                if (bucket.isNotEmpty()) {
                    result.add(bucket.removeAt(0))
                    added = true
                }
            }
        }
        return result
    }
}
