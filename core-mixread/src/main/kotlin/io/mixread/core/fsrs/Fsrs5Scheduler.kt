package io.mixread.core.fsrs

import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class FsrsRating(val value: Int) { AGAIN(1), HARD(2), GOOD(3), EASY(4) }

enum class WordVisibilityStatus { ACTIVE, DORMANT, FLOOR_EXCLUDED, USER_SUPPRESSED }

data class FsrsCardState(
    val stabilityDays: Double = 0.0,
    val difficulty: Double = 5.0,
    val reps: Int = 0,
    val lapses: Int = 0,
    val lastReviewMillis: Long = 0L,
    val dueMillis: Long = 0L,
    val status: WordVisibilityStatus = WordVisibilityStatus.ACTIVE,
)

/**
 * Pure Kotlin FSRS-5 spaced-repetition scheduler (zero Android dependencies).
 *
 * Implements the canonical FSRS-5 power-law forgetting curve:
 *   R(t, S) = (1 + FACTOR * t / S)^DECAY,  DECAY = -0.5,  FACTOR = 19 / 81
 * so that R(S, S) == 0.90 ([RETRIEVABILITY_TARGET]).
 *
 * Key invariants aligned with formal specs:
 * - Difficulty is always clamped to `[1.0, 10.0]`.
 * - Reinforcement reviews (`isReinforcement = true`) return [current] strictly unchanged.
 * - [deferAsTooEasy] enters finite [WordVisibilityStatus.DORMANT] scheduling strictly in
 *   `[MIN_EASY_DORMANCY_DAYS, MAX_EASY_DORMANCY_DAYS]` (`30..365` days), never deleting history.
 */
object Fsrs5Scheduler {
    const val DAY_MILLIS: Long = 86_400_000L
    const val MIN_EASY_DORMANCY_DAYS: Int = 30
    const val MAX_EASY_DORMANCY_DAYS: Int = 365
    const val RETRIEVABILITY_TARGET: Double = 0.90

    private const val DECAY: Double = -0.5
    private const val FACTOR: Double = 19.0 / 81.0

    private const val MIN_DIFFICULTY: Double = 1.0
    private const val MAX_DIFFICULTY: Double = 10.0
    private const val MIN_STABILITY_DAYS: Double = 0.1
    private const val MAX_STABILITY_DAYS: Double = 36_500.0
    private const val FIRST_EASY_DORMANCY_DAYS: Double = 45.0
    private const val DORMANCY_REP_STEP_DAYS: Double = 15.0

    // Initial stability (days) for AGAIN, HARD, GOOD, EASY.
    private const val W0_INIT_S_AGAIN: Double = 0.4
    private const val W1_INIT_S_HARD: Double = 1.6
    private const val W2_INIT_S_GOOD: Double = 3.2
    private const val W3_INIT_S_EASY: Double = 15.6

    // Canonical FSRS-5 weights w[4..18].
    private const val W4_INIT_D_BASE: Double = 7.1949
    private const val W5_INIT_D_EXP: Double = 0.5345
    private const val W6_D_DELTA: Double = 1.4604
    private const val W7_D_MEAN_REVERSION: Double = 0.0046
    private const val W8_RECALL_EXP: Double = 1.54575
    private const val W9_RECALL_S_DECAY: Double = 0.1192
    private const val W10_RECALL_R_BOOST: Double = 1.01925
    private const val W11_FORGET_BASE: Double = 1.9395
    private const val W12_FORGET_D_EXP: Double = 0.11
    private const val W13_FORGET_S_EXP: Double = 0.29605
    private const val W14_FORGET_R_EXP: Double = 2.2698
    private const val W15_HARD_PENALTY: Double = 0.2315
    private const val W16_EASY_BONUS: Double = 2.9898
    private const val W17_SHORT_TERM_SCALE: Double = 0.51655
    private const val W18_SHORT_TERM_OFFSET: Double = 0.6621

    fun retrievability(stabilityDays: Double, elapsedDays: Double): Double {
        if (stabilityDays.isNaN() || elapsedDays.isNaN()) return 0.0
        if (stabilityDays == Double.POSITIVE_INFINITY) return 1.0
        if (!stabilityDays.isFinite() || stabilityDays <= 0.0) return 0.0
        if (elapsedDays == Double.POSITIVE_INFINITY) return 0.0
        val t = elapsedDays.coerceAtLeast(0.0)
        if (t == 0.0) return 1.0
        val r = (1.0 + FACTOR * t / stabilityDays).pow(DECAY)
        return if (r.isFinite()) r.coerceIn(0.0, 1.0) else 0.0
    }

    fun review(
        current: FsrsCardState,
        rating: FsrsRating,
        nowMillis: Long,
        isReinforcement: Boolean = false,
    ): FsrsCardState {
        if (isReinforcement) return current

        val safeReps = current.reps.coerceAtLeast(0)
        val safeLapses = current.lapses.coerceAtLeast(0)
        val isFirstReview = safeReps == 0 || !current.stabilityDays.isFinite() || current.stabilityDays <= 0.0

        val newDifficulty: Double
        val newStability: Double

        if (isFirstReview) {
            newStability = initialStability(rating)
            newDifficulty = initialDifficulty(rating)
        } else {
            val prevS = current.stabilityDays.coerceIn(MIN_STABILITY_DAYS, MAX_STABILITY_DAYS)
            val prevD = sanitizeDifficulty(current.difficulty)
            val elapsedDays = if (current.lastReviewMillis > 0L && nowMillis > current.lastReviewMillis) {
                (nowMillis - current.lastReviewMillis).toDouble() / DAY_MILLIS.toDouble()
            } else {
                0.0
            }
            newDifficulty = nextDifficulty(prevD, rating)
            newStability = if (elapsedDays < 1.0) {
                shortTermStability(prevS, rating)
            } else {
                val r = retrievability(prevS, elapsedDays)
                if (rating == FsrsRating.AGAIN) {
                    nextForgetStability(prevD, prevS, r)
                } else {
                    nextRecallStability(prevD, prevS, r, rating)
                }
            }.coerceIn(MIN_STABILITY_DAYS, MAX_STABILITY_DAYS)
        }

        val intervalDays = nextIntervalDays(newStability, RETRIEVABILITY_TARGET)
        val intervalMillis = (intervalDays * DAY_MILLIS.toDouble()).roundToLong().coerceAtLeast(1L)
        val nextLapses = if (rating == FsrsRating.AGAIN) safeLapses + 1 else safeLapses

        return FsrsCardState(
            stabilityDays = newStability,
            difficulty = newDifficulty,
            reps = safeReps + 1,
            lapses = nextLapses,
            lastReviewMillis = nowMillis,
            dueMillis = safeAddMillis(nowMillis, intervalMillis),
            status = WordVisibilityStatus.ACTIVE,
        )
    }

    fun deferAsTooEasy(current: FsrsCardState, nowMillis: Long): FsrsCardState {
        val safeReps = current.reps.coerceAtLeast(0)
        val safeLapses = current.lapses.coerceAtLeast(0)
        val safeStability = if (current.stabilityDays.isFinite() && current.stabilityDays > 0.0) {
            current.stabilityDays.coerceAtMost(MAX_STABILITY_DAYS)
        } else {
            0.0
        }
        val safeDifficulty = sanitizeDifficulty(current.difficulty)

        val rawDays = if (safeStability <= 0.0 && safeReps == 0) {
            FIRST_EASY_DORMANCY_DAYS
        } else {
            val stabilityScaled = safeStability * 2.0
            val repFloor = FIRST_EASY_DORMANCY_DAYS + safeReps.toDouble() * DORMANCY_REP_STEP_DAYS
            maxOf(stabilityScaled, repFloor)
        }
        val clampedDays = rawDays
            .coerceIn(MIN_EASY_DORMANCY_DAYS.toDouble(), MAX_EASY_DORMANCY_DAYS.toDouble())
            .roundToInt()
            .coerceIn(MIN_EASY_DORMANCY_DAYS, MAX_EASY_DORMANCY_DAYS)

        val nextStability = maxOf(safeStability, clampedDays.toDouble()).coerceAtMost(MAX_STABILITY_DAYS)
        val nextDifficulty = nextDifficulty(safeDifficulty, FsrsRating.EASY)
        val intervalMillis = clampedDays.toLong() * DAY_MILLIS

        return FsrsCardState(
            stabilityDays = nextStability,
            difficulty = nextDifficulty,
            reps = safeReps + 1,
            lapses = safeLapses,
            lastReviewMillis = nowMillis,
            dueMillis = safeAddMillis(nowMillis, intervalMillis),
            status = WordVisibilityStatus.DORMANT,
        )
    }

    fun dormancyDaysRemaining(state: FsrsCardState, nowMillis: Long): Int {
        if (state.dueMillis <= nowMillis) return 1
        val diffMillis = if (nowMillis < 0L && state.dueMillis > Long.MAX_VALUE + nowMillis) {
            Long.MAX_VALUE
        } else {
            state.dueMillis - nowMillis
        }
        val days = (diffMillis.toDouble() / DAY_MILLIS.toDouble()).roundToInt()
        return days.coerceAtLeast(1)
    }

    private fun initialStability(rating: FsrsRating): Double = when (rating) {
        FsrsRating.AGAIN -> W0_INIT_S_AGAIN
        FsrsRating.HARD -> W1_INIT_S_HARD
        FsrsRating.GOOD -> W2_INIT_S_GOOD
        FsrsRating.EASY -> W3_INIT_S_EASY
    }

    private fun initialDifficulty(rating: FsrsRating): Double {
        val raw = W4_INIT_D_BASE - exp(W5_INIT_D_EXP * (rating.value - 1)) + 1.0
        return raw.coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY)
    }

    private fun sanitizeDifficulty(difficulty: Double): Double =
        if (difficulty.isFinite()) difficulty.coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY) else 5.0

    private fun nextDifficulty(currentD: Double, rating: FsrsRating): Double {
        val deltaD = -W6_D_DELTA * (rating.value - 3)
        val damped = currentD + deltaD * (MAX_DIFFICULTY - currentD) / (MAX_DIFFICULTY - MIN_DIFFICULTY)
        val targetEasyD = initialDifficulty(FsrsRating.EASY)
        val reverted = W7_D_MEAN_REVERSION * targetEasyD + (1.0 - W7_D_MEAN_REVERSION) * damped
        return reverted.coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY)
    }

    private fun nextRecallStability(d: Double, s: Double, r: Double, rating: FsrsRating): Double {
        val hardPenalty = if (rating == FsrsRating.HARD) W15_HARD_PENALTY else 1.0
        val easyBonus = if (rating == FsrsRating.EASY) W16_EASY_BONUS else 1.0
        val growth = exp(W8_RECALL_EXP) *
            (11.0 - d) *
            s.pow(-W9_RECALL_S_DECAY) *
            (exp(W10_RECALL_R_BOOST * (1.0 - r)) - 1.0) *
            hardPenalty *
            easyBonus
        return s * (1.0 + growth.coerceAtLeast(0.0))
    }

    private fun nextForgetStability(d: Double, s: Double, r: Double): Double {
        val raw = W11_FORGET_BASE *
            d.pow(-W12_FORGET_D_EXP) *
            ((s + 1.0).pow(W13_FORGET_S_EXP) - 1.0) *
            exp(W14_FORGET_R_EXP * (1.0 - r))
        val upperBound = if (s > MIN_STABILITY_DAYS) min(s * 0.85, s) else s
        return min(raw, upperBound).coerceAtLeast(MIN_STABILITY_DAYS)
    }

    private fun shortTermStability(s: Double, rating: FsrsRating): Double {
        val factor = exp(W17_SHORT_TERM_SCALE * (rating.value - 3 + W18_SHORT_TERM_OFFSET))
        return when (rating) {
            FsrsRating.AGAIN -> (s * factor).coerceAtMost(s * 0.85).coerceAtLeast(MIN_STABILITY_DAYS)
            FsrsRating.HARD -> s * maxOf(1.05, factor)
            FsrsRating.GOOD -> s * maxOf(1.15, factor)
            FsrsRating.EASY -> s * maxOf(1.50, factor)
        }
    }

    private fun nextIntervalDays(stabilityDays: Double, targetRetention: Double): Double {
        val clampedR = targetRetention.coerceIn(0.5, 0.99)
        val interval = (stabilityDays / FACTOR) * (clampedR.pow(1.0 / DECAY) - 1.0)
        return interval.coerceIn(MIN_STABILITY_DAYS, MAX_STABILITY_DAYS)
    }

    private fun safeAddMillis(base: Long, delta: Long): Long {
        if (delta <= 0L) return base
        return if (base > Long.MAX_VALUE - delta) Long.MAX_VALUE else base + delta
    }
}
