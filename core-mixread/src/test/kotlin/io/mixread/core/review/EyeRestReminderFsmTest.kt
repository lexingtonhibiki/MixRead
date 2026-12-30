package io.mixread.core.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EyeRestReminderFsmTest {

    @Test
    fun defaultsAndTipRotationWrapSafelyForPositiveAndNegativeIndices() {
        assertEquals(25 * 60, EyeRestState.DEFAULT_INTERVAL_SEC)
        assertEquals(20, EyeRestState.DEFAULT_REST_SEC)

        val initial = EyeRestState()
        assertEquals(EyeRestPhase.Reading, initial.phase)
        assertEquals(0, initial.elapsedReadSec)
        assertEquals(1500, initial.intervalSec)
        assertEquals(20, initial.restDurationSec)
        assertEquals(0, initial.skipsToday)
        assertEquals(0, initial.tipIndex)
        assertFalse(EyeRestReminderFsm.canShowEncouragement(initial))

        assertEquals(
            listOf(
                EyeRestTip.RULE_20_20_20,
                EyeRestTip.SLOW_BLINK,
                EyeRestTip.WARM_PALM,
                EyeRestTip.STRETCH_HYDRATE,
            ),
            EyeRestTip.entries,
        )
        for (tip in EyeRestTip.entries) {
            assertTrue(tip.title.isNotBlank())
            assertTrue(tip.guidance.isNotBlank())
        }

        assertEquals(EyeRestTip.RULE_20_20_20, EyeRestReminderFsm.currentTip(initial.copy(tipIndex = 0)))
        assertEquals(EyeRestTip.SLOW_BLINK, EyeRestReminderFsm.currentTip(initial.copy(tipIndex = 1)))
        assertEquals(EyeRestTip.WARM_PALM, EyeRestReminderFsm.currentTip(initial.copy(tipIndex = 2)))
        assertEquals(EyeRestTip.STRETCH_HYDRATE, EyeRestReminderFsm.currentTip(initial.copy(tipIndex = 3)))
        assertEquals(EyeRestTip.RULE_20_20_20, EyeRestReminderFsm.currentTip(initial.copy(tipIndex = 4)))
        assertEquals(EyeRestTip.STRETCH_HYDRATE, EyeRestReminderFsm.currentTip(initial.copy(tipIndex = -1)))
        assertEquals(EyeRestTip.RULE_20_20_20, EyeRestReminderFsm.currentTip(initial.copy(tipIndex = -4)))
    }

    @Test
    fun timerExpiryNeverInterruptsMidPage() {
        // EyeRestFsm.lean Theorem 1: from Reading, onReadTick only stays Reading or arms PendingBoundary.
        val intervals = listOf(0, 1, 60, 1500)
        val deltas = listOf(-5, 0, 1, 59, 60, 1500, 10_000)

        for (interval in intervals) {
            for (delta in deltas) {
                for (enabled in listOf(false, true)) {
                    val start = EyeRestState(
                        phase = EyeRestPhase.Reading,
                        elapsedReadSec = 10,
                        intervalSec = interval,
                    )
                    val next = EyeRestReminderFsm.onReadTick(start, deltaSec = delta, enabled = enabled)

                    assertTrue(
                        "onReadTick must never jump mid-page to Resting or Encouragement, got ${next.phase}",
                        next.phase is EyeRestPhase.Reading || next.phase is EyeRestPhase.PendingBoundary,
                    )
                    assertFalse(EyeRestReminderFsm.canShowEncouragement(next))

                    if (!enabled) {
                        assertEquals(start, next)
                    } else if (delta <= 0 && (interval <= 0 || start.elapsedReadSec < interval)) {
                        assertEquals(start.elapsedReadSec, next.elapsedReadSec)
                    }
                }
            }
        }

        // Exact threshold test: 1499s remains Reading, 1500s arms PendingBoundary, extra ticks stay PendingBoundary.
        val beforeExpiry = EyeRestReminderFsm.onReadTick(EyeRestState(), deltaSec = 1499, enabled = true)
        assertEquals(EyeRestPhase.Reading, beforeExpiry.phase)
        assertEquals(1499, beforeExpiry.elapsedReadSec)

        val atExpiry = EyeRestReminderFsm.onReadTick(beforeExpiry, deltaSec = 1, enabled = true)
        assertEquals(EyeRestPhase.PendingBoundary, atExpiry.phase)
        assertEquals(1500, atExpiry.elapsedReadSec)

        val afterExpiry = EyeRestReminderFsm.onReadTick(atExpiry, deltaSec = 300, enabled = true)
        assertEquals(atExpiry, afterExpiry)
    }

    @Test
    fun pageBoundaryAndStartRestTriggerRestingOnlyWhenPending() {
        // EyeRestFsm.lean Theorem 5: Reading is untouched; PendingBoundary enters Resting(restDurationSec, restDurationSec).
        val reading = EyeRestState(phase = EyeRestPhase.Reading, elapsedReadSec = 420, restDurationSec = 20)
        assertEquals(reading, EyeRestReminderFsm.onPageBoundary(reading))
        assertEquals(reading, EyeRestReminderFsm.onStartRest(reading))

        val pending = EyeRestState(phase = EyeRestPhase.PendingBoundary, elapsedReadSec = 1500, restDurationSec = 25)
        val viaBoundary = EyeRestReminderFsm.onPageBoundary(pending)
        assertEquals(EyeRestPhase.Resting(remainingSec = 25, totalSec = 25), viaBoundary.phase)
        assertEquals(0, viaBoundary.elapsedReadSec)
        assertFalse(EyeRestReminderFsm.canShowEncouragement(viaBoundary))

        val viaStartRest = EyeRestReminderFsm.onStartRest(pending)
        assertEquals(EyeRestPhase.Resting(remainingSec = 25, totalSec = 25), viaStartRest.phase)
        assertEquals(0, viaStartRest.elapsedReadSec)

        // Already Resting or RestCompleteEncouragement remain untouched by page boundary / start rest.
        val midRest = viaBoundary.copy(phase = EyeRestPhase.Resting(remainingSec = 12, totalSec = 25))
        assertEquals(midRest, EyeRestReminderFsm.onPageBoundary(midRest))
        assertEquals(midRest, EyeRestReminderFsm.onStartRest(midRest))

        val done = viaBoundary.copy(phase = EyeRestPhase.RestCompleteEncouragement)
        assertEquals(done, EyeRestReminderFsm.onPageBoundary(done))
        assertEquals(done, EyeRestReminderFsm.onStartRest(done))
    }

    @Test
    fun encouragementAppearsStrictlyAfterCountdownHitsZero() {
        // EyeRestFsm.lean Theorems 2 & 3:
        // canShowEncouragement(st) == true iff phase == RestCompleteEncouragement,
        // and onRestTick(Resting(r, total)) enters RestCompleteEncouragement iff r <= 1.
        var state = EyeRestReminderFsm.onPageBoundary(
            EyeRestState(phase = EyeRestPhase.PendingBoundary, restDurationSec = 20),
        )
        assertEquals(EyeRestPhase.Resting(20, 20), state.phase)
        assertFalse(EyeRestReminderFsm.canShowEncouragement(state))

        // First 19 ticks count down 20 -> 1 without ever showing encouragement.
        for (expectedRemaining in 19 downTo 1) {
            state = EyeRestReminderFsm.onRestTick(state)
            assertEquals(EyeRestPhase.Resting(expectedRemaining, 20), state.phase)
            assertFalse(
                "Encouragement must remain hidden while $expectedRemaining seconds remain",
                EyeRestReminderFsm.canShowEncouragement(state),
            )
        }

        // 20th tick (remainingSec == 1 -> <= 1) unlocks RestCompleteEncouragement.
        state = EyeRestReminderFsm.onRestTick(state)
        assertEquals(EyeRestPhase.RestCompleteEncouragement, state.phase)
        assertTrue(EyeRestReminderFsm.canShowEncouragement(state))

        // Zero remaining also completes immediately on tick.
        val zeroRest = EyeRestState(phase = EyeRestPhase.Resting(remainingSec = 0, totalSec = 20))
        assertFalse(EyeRestReminderFsm.canShowEncouragement(zeroRest))
        assertEquals(EyeRestPhase.RestCompleteEncouragement, EyeRestReminderFsm.onRestTick(zeroRest).phase)

        // onRestTick is a no-op outside Resting.
        assertEquals(state, EyeRestReminderFsm.onRestTick(state))
        val reading = EyeRestState(phase = EyeRestPhase.Reading, elapsedReadSec = 50)
        assertEquals(reading, EyeRestReminderFsm.onRestTick(reading))
        val pending = EyeRestState(phase = EyeRestPhase.PendingBoundary, elapsedReadSec = 1500)
        assertEquals(pending, EyeRestReminderFsm.onRestTick(pending))
    }

    @Test
    fun skipIncrementsCounterResetsNonBlockingAndRotatesTipsAcrossAllPhases() {
        // EyeRestFsm.lean Theorem 4: skip always yields Reading, elapsedReadSec = 0, skipsToday + 1.
        val phases = listOf(
            EyeRestPhase.Reading,
            EyeRestPhase.PendingBoundary,
            EyeRestPhase.Resting(remainingSec = 14, totalSec = 20),
            EyeRestPhase.RestCompleteEncouragement,
        )

        var state = EyeRestState(elapsedReadSec = 900, skipsToday = 0, tipIndex = 0)
        val seenTips = ArrayList<EyeRestTip>()
        for ((index, phase) in phases.withIndex()) {
            val beforeSkip = state.copy(phase = phase, elapsedReadSec = 900)
            seenTips.add(EyeRestReminderFsm.currentTip(beforeSkip))
            state = EyeRestReminderFsm.onSkip(beforeSkip)

            assertEquals(EyeRestPhase.Reading, state.phase)
            assertEquals(0, state.elapsedReadSec)
            assertEquals(index + 1, state.skipsToday)
            assertEquals((index + 1) % EyeRestTip.entries.size, state.tipIndex)
            assertFalse(EyeRestReminderFsm.canShowEncouragement(state))
        }

        // All 4 distinct tips were visited in order and tipIndex wrapped cleanly back to 0.
        assertEquals(EyeRestTip.entries, seenTips)
        assertEquals(0, state.tipIndex)
        assertEquals(EyeRestTip.RULE_20_20_20, EyeRestReminderFsm.currentTip(state))

        // Immediately usable for the next reading interval (zero lockout).
        val reArmed = EyeRestReminderFsm.onReadTick(state, deltaSec = state.intervalSec, enabled = true)
        assertEquals(EyeRestPhase.PendingBoundary, reArmed.phase)
        assertEquals(4, reArmed.skipsToday)
    }

    @Test
    fun fullLifecycleResumesCleanlyAfterEncouragementAndRotatesTipsWithoutCountingSkip() {
        var state = EyeRestState(intervalSec = 10, restDurationSec = 3, skipsToday = 2, tipIndex = 0)

        for (cycle in 0 until EyeRestTip.entries.size) {
            assertEquals(EyeRestTip.entries[cycle], EyeRestReminderFsm.currentTip(state))

            // Read 10 seconds -> PendingBoundary (never interrupts mid-page).
            repeat(10) {
                state = EyeRestReminderFsm.onReadTick(state, deltaSec = 1, enabled = true)
            }
            assertEquals(EyeRestPhase.PendingBoundary, state.phase)

            // Turn page -> Resting(3, 3).
            state = EyeRestReminderFsm.onPageBoundary(state)
            assertEquals(EyeRestPhase.Resting(3, 3), state.phase)
            assertEquals(0, state.elapsedReadSec)

            // Complete 3-second countdown -> RestCompleteEncouragement.
            state = EyeRestReminderFsm.onRestTick(state)
            assertEquals(EyeRestPhase.Resting(2, 3), state.phase)
            state = EyeRestReminderFsm.onRestTick(state)
            assertEquals(EyeRestPhase.Resting(1, 3), state.phase)
            assertFalse(EyeRestReminderFsm.canShowEncouragement(state))
            state = EyeRestReminderFsm.onRestTick(state)
            assertEquals(EyeRestPhase.RestCompleteEncouragement, state.phase)
            assertTrue(EyeRestReminderFsm.canShowEncouragement(state))

            // Resume after encouragement -> Reading, elapsedReadSec = 0, skipsToday preserved, tip rotated.
            state = EyeRestReminderFsm.onResumeAfterEncouragement(state)
            assertEquals(EyeRestPhase.Reading, state.phase)
            assertEquals(0, state.elapsedReadSec)
            assertEquals(2, state.skipsToday)
            assertFalse(EyeRestReminderFsm.canShowEncouragement(state))
        }

        // Wrapped back to first tip after 4 full cycles.
        assertEquals(0, state.tipIndex)
        assertEquals(EyeRestTip.RULE_20_20_20, EyeRestReminderFsm.currentTip(state))
    }
}
