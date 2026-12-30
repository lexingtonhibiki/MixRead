package io.mixread.core.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class Fsrs5SchedulerTest {

    @Test
    fun retrievabilityMatchesCanonicalFsrs5PowerLawAndIsMonotone() {
        val factor = 19.0 / 81.0
        val decay = -0.5

        for (s in listOf(0.4, 1.6, 3.2, 15.6, 90.0)) {
            assertEquals(1.0, Fsrs5Scheduler.retrievability(s, 0.0), 1e-12)
            assertEquals(
                Fsrs5Scheduler.RETRIEVABILITY_TARGET,
                Fsrs5Scheduler.retrievability(s, s),
                1e-9,
            )

            var prevR = 1.0
            for (t in listOf(0.5, 1.0, 3.0, 10.0, 30.0, 120.0, 365.0)) {
                val expected = (1.0 + factor * t / s).pow(decay)
                val actual = Fsrs5Scheduler.retrievability(s, t)
                assertEquals(expected, actual, 1e-12)
                assertTrue("Retrievability must decrease with elapsed time", actual <= prevR)
                assertTrue(actual in 0.0..1.0)
                prevR = actual
            }
        }

        // Higher stability implies higher retrievability at identical elapsed time.
        val rLow = Fsrs5Scheduler.retrievability(stabilityDays = 3.2, elapsedDays = 10.0)
        val rHigh = Fsrs5Scheduler.retrievability(stabilityDays = 30.0, elapsedDays = 10.0)
        assertTrue("Higher stability must yield higher retrievability", rHigh > rLow)

        // Defensive edge inputs never produce NaN or out-of-range values.
        assertEquals(0.0, Fsrs5Scheduler.retrievability(0.0, 5.0), 0.0)
        assertEquals(0.0, Fsrs5Scheduler.retrievability(-2.0, 5.0), 0.0)
        assertEquals(0.0, Fsrs5Scheduler.retrievability(Double.NaN, 5.0), 0.0)
        assertEquals(1.0, Fsrs5Scheduler.retrievability(5.0, -3.0), 1e-12)
    }

    @Test
    fun firstReviewProducesCanonicalInitialStabilitiesAndOrderedDifficulty() {
        val now = 1_700_000_000_000L
        val fresh = FsrsCardState()

        val again = Fsrs5Scheduler.review(fresh, FsrsRating.AGAIN, now)
        val hard = Fsrs5Scheduler.review(fresh, FsrsRating.HARD, now)
        val good = Fsrs5Scheduler.review(fresh, FsrsRating.GOOD, now)
        val easy = Fsrs5Scheduler.review(fresh, FsrsRating.EASY, now)

        assertEquals(0.4, again.stabilityDays, 1e-9)
        assertEquals(1.6, hard.stabilityDays, 1e-9)
        assertEquals(3.2, good.stabilityDays, 1e-9)
        assertEquals(15.6, easy.stabilityDays, 1e-9)

        assertEquals(1, again.reps)
        assertEquals(1, again.lapses)
        assertEquals(0, hard.lapses)
        assertEquals(0, good.lapses)
        assertEquals(0, easy.lapses)

        assertTrue(again.difficulty in 1.0..10.0)
        assertTrue(hard.difficulty in 1.0..10.0)
        assertTrue(good.difficulty in 1.0..10.0)
        assertTrue(easy.difficulty in 1.0..10.0)
        assertTrue(again.difficulty > hard.difficulty)
        assertTrue(hard.difficulty > good.difficulty)
        assertTrue(good.difficulty > easy.difficulty)

        assertTrue(now < again.dueMillis)
        assertTrue(again.dueMillis < hard.dueMillis)
        assertTrue(hard.dueMillis < good.dueMillis)
        assertTrue(good.dueMillis < easy.dueMillis)
        assertEquals(WordVisibilityStatus.ACTIVE, good.status)
    }

    @Test
    fun subsequentReviewsGrowOnRecallDropOnLapseAndClampDifficulty() {
        var now = 1_700_000_000_000L
        var state = Fsrs5Scheduler.review(FsrsCardState(), FsrsRating.GOOD, now)
        assertEquals(3.2, state.stabilityDays, 1e-9)

        // Repeated on-schedule GOOD reviews grow stability steadily.
        repeat(4) {
            val prevStability = state.stabilityDays
            now = state.dueMillis
            state = Fsrs5Scheduler.review(state, FsrsRating.GOOD, now)
            assertTrue(
                "Stability must grow on scheduled recall: prev=$prevStability next=${state.stabilityDays}",
                state.stabilityDays > prevStability,
            )
            assertTrue(state.difficulty in 1.0..10.0)
        }
        assertEquals(5, state.reps)
        assertEquals(0, state.lapses)

        // Compare all four ratings at due time.
        val reviewTime = state.dueMillis
        val afterAgain = Fsrs5Scheduler.review(state, FsrsRating.AGAIN, reviewTime)
        val afterHard = Fsrs5Scheduler.review(state, FsrsRating.HARD, reviewTime)
        val afterGood = Fsrs5Scheduler.review(state, FsrsRating.GOOD, reviewTime)
        val afterEasy = Fsrs5Scheduler.review(state, FsrsRating.EASY, reviewTime)

        assertTrue("Lapse must drop stability", afterAgain.stabilityDays < state.stabilityDays)
        assertEquals(1, afterAgain.lapses)
        assertTrue(afterAgain.difficulty > state.difficulty)
        assertTrue(afterHard.stabilityDays > state.stabilityDays)
        assertTrue(afterGood.stabilityDays > afterHard.stabilityDays)
        assertTrue(afterEasy.stabilityDays > afterGood.stabilityDays)

        // Extreme repetition clamps difficulty strictly to [1.0, 10.0].
        var hardest = state
        var easiest = state
        var t = reviewTime
        repeat(30) {
            t += Fsrs5Scheduler.DAY_MILLIS
            hardest = Fsrs5Scheduler.review(hardest, FsrsRating.AGAIN, t)
            easiest = Fsrs5Scheduler.review(easiest, FsrsRating.EASY, t)
            assertTrue("Difficulty upper clamp violated: ${hardest.difficulty}", hardest.difficulty in 1.0..10.0)
            assertTrue("Difficulty lower clamp violated: ${easiest.difficulty}", easiest.difficulty in 1.0..10.0)
        }
    }

    @Test
    fun sameDayReviewsRemainOrderedAndFinite() {
        val t0 = 1_700_000_000_000L
        val learned = Fsrs5Scheduler.review(FsrsCardState(), FsrsRating.GOOD, t0)
        val tSameDay = t0 + 3_600_000L // +1 hour

        val again = Fsrs5Scheduler.review(learned, FsrsRating.AGAIN, tSameDay)
        val hard = Fsrs5Scheduler.review(learned, FsrsRating.HARD, tSameDay)
        val good = Fsrs5Scheduler.review(learned, FsrsRating.GOOD, tSameDay)
        val easy = Fsrs5Scheduler.review(learned, FsrsRating.EASY, tSameDay)

        assertTrue(again.stabilityDays < learned.stabilityDays)
        assertTrue(hard.stabilityDays > learned.stabilityDays)
        assertTrue(good.stabilityDays > hard.stabilityDays)
        assertTrue(easy.stabilityDays > good.stabilityDays)
    }

    @Test
    fun reinforcementReviewLeavesCardStateStrictlyUnchanged() {
        val now = 1_700_000_000_000L
        val states = listOf(
            FsrsCardState(),
            Fsrs5Scheduler.review(FsrsCardState(), FsrsRating.AGAIN, now),
            Fsrs5Scheduler.review(FsrsCardState(), FsrsRating.GOOD, now),
            Fsrs5Scheduler.deferAsTooEasy(FsrsCardState(), now),
        )

        for (original in states) {
            for (rating in FsrsRating.entries) {
                val after = Fsrs5Scheduler.review(
                    current = original,
                    rating = rating,
                    nowMillis = now + 5 * Fsrs5Scheduler.DAY_MILLIS,
                    isReinforcement = true,
                )
                assertEquals(
                    "Reinforcement attempt ($rating) must return exact unchanged state",
                    original,
                    after,
                )
            }
        }
    }

    @Test
    fun deferAsTooEasyEnforcesFiniteDormancyBetween30And365DaysAndScalesSmoothly() {
        var now = 1_700_000_000_000L
        var state = Fsrs5Scheduler.deferAsTooEasy(FsrsCardState(), now)

        assertEquals(WordVisibilityStatus.DORMANT, state.status)
        val firstDays = Fsrs5Scheduler.dormancyDaysRemaining(state, now)
        assertTrue(
            "First dormancy must be within 30..365 days, got $firstDays",
            firstDays in Fsrs5Scheduler.MIN_EASY_DORMANCY_DAYS..Fsrs5Scheduler.MAX_EASY_DORMANCY_DAYS,
        )
        assertEquals(45, firstDays)

        // Repeated easy defers scale smoothly up to 365 days and clamp cleanly.
        var prevDays = firstDays
        repeat(6) {
            now = state.dueMillis
            state = Fsrs5Scheduler.deferAsTooEasy(state, now)
            val days = Fsrs5Scheduler.dormancyDaysRemaining(state, now)
            assertEquals(WordVisibilityStatus.DORMANT, state.status)
            assertTrue("Dormancy days must stay in 30..365, got $days", days in 30..365)
            assertTrue("Dormancy days must be non-decreasing: prev=$prevDays next=$days", days >= prevDays)
            prevDays = days
        }
        assertEquals(Fsrs5Scheduler.MAX_EASY_DORMANCY_DAYS, prevDays)

        // Defensive extreme inputs still strictly obey [30, 365].
        val extremeInputs = listOf(
            FsrsCardState(stabilityDays = -10.0, reps = -5),
            FsrsCardState(stabilityDays = Double.NaN, difficulty = Double.NaN),
            FsrsCardState(stabilityDays = 9_999.0, reps = 500),
        )
        for (input in extremeInputs) {
            val deferred = Fsrs5Scheduler.deferAsTooEasy(input, now)
            val days = Fsrs5Scheduler.dormancyDaysRemaining(deferred, now)
            assertEquals(WordVisibilityStatus.DORMANT, deferred.status)
            assertTrue("Clamped dormancy violated for $input: $days", days in 30..365)
            assertTrue(deferred.difficulty in 1.0..10.0)
        }
    }

    @Test
    fun dormancyDaysRemainingAlwaysReturnsAtLeastOneRoundedDay() {
        val now = 1_700_000_000_000L
        val day = Fsrs5Scheduler.DAY_MILLIS

        assertEquals(45, Fsrs5Scheduler.dormancyDaysRemaining(FsrsCardState(dueMillis = now + 45 * day), now))
        assertEquals(45, Fsrs5Scheduler.dormancyDaysRemaining(FsrsCardState(dueMillis = now + (44.6 * day).toLong()), now))
        assertEquals(44, Fsrs5Scheduler.dormancyDaysRemaining(FsrsCardState(dueMillis = now + (44.4 * day).toLong()), now))
        assertEquals(1, Fsrs5Scheduler.dormancyDaysRemaining(FsrsCardState(dueMillis = now + 3_600_000L), now))
        assertEquals(1, Fsrs5Scheduler.dormancyDaysRemaining(FsrsCardState(dueMillis = now), now))
        assertEquals(1, Fsrs5Scheduler.dormancyDaysRemaining(FsrsCardState(dueMillis = now - 10 * day), now))
    }

    @Test
    fun floorExclusionPreservesMemoryHistoryWhenRestored() {
        val now = 1_700_000_000_000L
        val learned = Fsrs5Scheduler.review(FsrsCardState(), FsrsRating.GOOD, now)
        val excluded = learned.copy(status = WordVisibilityStatus.FLOOR_EXCLUDED)
        val restored = excluded.copy(status = WordVisibilityStatus.ACTIVE)

        assertEquals(learned.stabilityDays, restored.stabilityDays, 0.0)
        assertEquals(learned.difficulty, restored.difficulty, 0.0)
        assertEquals(learned.reps, restored.reps)
        assertEquals(learned.lapses, restored.lapses)
        assertEquals(learned.dueMillis, restored.dueMillis)
        assertEquals(WordVisibilityStatus.ACTIVE, restored.status)
    }
}
