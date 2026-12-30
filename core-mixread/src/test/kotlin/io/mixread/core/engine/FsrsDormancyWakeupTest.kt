package io.mixread.core.engine

import io.mixread.core.fsrs.Fsrs5Scheduler
import io.mixread.core.fsrs.FsrsCardState
import io.mixread.core.model.MixReadRule
import io.mixread.core.model.MixReadRuleOrigin
import io.mixread.core.model.VocabTier
import io.mixread.core.review.MixReadReviewConstants
import io.mixread.core.review.MixReadScaffoldingPolicy
import io.mixread.core.review.MixReadWordProgress
import io.mixread.core.review.ScaffoldingStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FsrsDormancyWakeupTest {

    private val day = MixReadReviewConstants.DAY_MILLIS
    private val baseNow = 1_700_000_000_000L

    private val dustRule = MixReadRule(
        id = "b:dust",
        source = "灰尘",
        target = "dust",
        level = 1,
        tier = VocabTier.G3_SENIOR,
        origin = MixReadRuleOrigin.BUILTIN,
    )

    private val clueRule = MixReadRule(
        id = "b:clue",
        source = "线索",
        target = "clue",
        level = 1,
        tier = VocabTier.G3_SENIOR,
        origin = MixReadRuleOrigin.BUILTIN,
    )

    @Test
    fun finiteDormantWordIsSkippedBeforeExpiryAndWakesAsStage2BareReadOnExpiry() {
        val dueAt = baseNow + 30L * day
        val dormantState = WordMatchState(
            exposures = 6,
            correct = 5,
            familiar = true,
            muted = true,
            dueMillis = dueAt,
            streak = 4,
            firstSeenMillis = baseNow - 14L * day,
            masteredAtMillis = baseNow - 10L * day,
        )

        // Predicate checks before vs. at/after expiry.
        assertFalse(dormantState.isExplicitlySuppressed())
        assertTrue(dormantState.isDormantAt(dueAt - 1L))
        assertFalse(dormantState.isDormancyExpiredAt(dueAt - 1L))
        assertFalse(dormantState.isDormantAt(dueAt))
        assertTrue(dormantState.isDormancyExpiredAt(dueAt))

        val chapter = "角落里落满了灰尘。"

        // Before expiry: skipped cleanly.
        val beforeExpiry = MixReadChapterPlanner.planWithRules(
            content = chapter,
            rules = listOf(dustRule),
            densityLevel = 4,
            states = mapOf(dustRule.id to dormantState),
            nowMillis = dueAt - 1L,
        )
        assertTrue("Finite dormant word must stay silent before dueMillis", beforeExpiry.isEmpty())

        // At exact expiry: wakes automatically as Stage 2 bare-read recheck (no hint, no underline).
        val atExpiry = MixReadChapterPlanner.planWithRules(
            content = chapter,
            rules = listOf(dustRule),
            densityLevel = 4,
            states = mapOf(dustRule.id to dormantState),
            nowMillis = dueAt,
        )
        assertEquals(1, atExpiry.size)
        val woken = atExpiry.single()
        assertEquals(dustRule.id, woken.tokenId)
        assertEquals(ScaffoldingStage.STAGE_2_BARE.stage, woken.stage)
        assertFalse(woken.showHint)
        assertFalse(woken.showUnderline)
        assertEquals(0f, woken.hintOpacity, 0.0001f)

        // Also verifies end-to-end with Fsrs5Scheduler.deferAsTooEasy.
        val deferred = Fsrs5Scheduler.deferAsTooEasy(FsrsCardState(), nowMillis = baseNow)
        val fsrsState = WordMatchState(
            exposures = 1,
            familiar = true,
            muted = true,
            dueMillis = deferred.dueMillis,
            streak = 0,
            firstSeenMillis = baseNow,
            masteredAtMillis = baseNow,
        )
        assertTrue(
            MixReadChapterPlanner.planWithRules(
                content = chapter,
                rules = listOf(dustRule),
                densityLevel = 4,
                states = mapOf(dustRule.id to fsrsState),
                nowMillis = deferred.dueMillis - day,
            ).isEmpty(),
        )
        val fsrsWoken = MixReadChapterPlanner.planWithRules(
            content = chapter,
            rules = listOf(dustRule),
            densityLevel = 4,
            states = mapOf(dustRule.id to fsrsState),
            nowMillis = deferred.dueMillis,
        )
        assertEquals(1, fsrsWoken.size)
        assertEquals(ScaffoldingStage.STAGE_2_BARE.stage, fsrsWoken.single().stage)
        assertFalse(fsrsWoken.single().showHint)
        assertFalse(fsrsWoken.single().showUnderline)
    }

    @Test
    fun explicitPermanentMuteNeverAutoWakesEvenFarInFuture() {
        val farFuture = baseNow + 10_000L * day
        val sentinelMax = WordMatchState(muted = true, dueMillis = Long.MAX_VALUE)
        val sentinelZero = WordMatchState(muted = true, dueMillis = 0L)
        val sentinelNeg = WordMatchState(muted = true, dueMillis = -1L)

        for (st in listOf(sentinelMax, sentinelZero, sentinelNeg)) {
            assertTrue(st.isExplicitlySuppressed())
            assertFalse(st.isDormantAt(farFuture))
            assertFalse(st.isDormancyExpiredAt(farFuture))

            val hits = MixReadChapterPlanner.planWithRules(
                content = "角落里落满了灰尘。",
                rules = listOf(dustRule),
                densityLevel = 4,
                states = mapOf(dustRule.id to st),
                nowMillis = farFuture,
            )
            assertTrue("Explicit permanent mute must never auto-wake for $st", hits.isEmpty())
        }
    }

    @Test
    fun mutedWordIdsParameterNeverAutoWakesEvenWhenStateDormancyExpired() {
        val dueAt = baseNow + 30L * day
        val expiredDormant = WordMatchState(
            exposures = 3,
            familiar = true,
            muted = true,
            dueMillis = dueAt,
            streak = 2,
        )

        val hits = MixReadChapterPlanner.planWithRules(
            content = "角落里落满了灰尘，旁边却留下一条线索。",
            rules = listOf(dustRule, clueRule),
            densityLevel = 4,
            states = mapOf(dustRule.id to expiredDormant),
            mutedWordIds = setOf(dustRule.id),
            nowMillis = dueAt + 10L * day,
        )
        assertEquals(listOf(clueRule.id), hits.map { it.tokenId })
    }

    @Test
    fun wokenExpiredDormantWordOutranksStage3RetiredWordUnderTightSpacing() {
        val now = baseNow + 45L * day
        val retiredState = WordMatchState(
            exposures = 8,
            correct = 8,
            familiar = true,
            muted = false,
            dueMillis = Long.MAX_VALUE,
            streak = 5,
            firstSeenMillis = now - 20L * day,
            masteredAtMillis = now - 15L * day,
        )
        val wokenDormantState = WordMatchState(
            exposures = 0,
            correct = 0,
            familiar = true,
            muted = true,
            dueMillis = now,
            streak = 0,
            firstSeenMillis = baseNow,
            masteredAtMillis = baseNow,
        )

        // Placed within d=1 minSpacing (18 chars) with retired word first so only bucket priority lets woken win.
        val chapter = "桌上有线索，旁有灰尘。"
        val hits = MixReadChapterPlanner.planWithRules(
            content = chapter,
            rules = listOf(clueRule, dustRule),
            densityLevel = 1,
            states = mapOf(
                clueRule.id to retiredState,
                dustRule.id to wokenDormantState,
            ),
            nowMillis = now,
        )
        assertEquals(listOf(dustRule.id), hits.map { it.tokenId })
        assertEquals(ScaffoldingStage.STAGE_2_BARE.stage, hits.single().stage)
        assertFalse(hits.single().showHint)
        assertFalse(hits.single().showUnderline)
    }

    @Test
    fun scaffoldingPolicyEvaluateHandlesDueMillisDefaultAndJustTappedFallback() {
        val dueAt = baseNow + 30L * day

        // Default dueMillis (Long.MAX_VALUE) keeps muted words permanently suppressed.
        val permMutedPrimitive = MixReadScaffoldingPolicy.evaluate(
            exposures = 5,
            streak = 4,
            familiar = true,
            masteredAtMillis = baseNow - 10L * day,
            firstSeenMillis = baseNow - 15L * day,
            nowMillis = dueAt + 365L * day,
            muted = true,
        )
        assertTrue(permMutedPrimitive.isMuted)
        assertTrue(permMutedPrimitive.suppressReplacement)

        // Permanently muted word stays muted even if justTapped = true.
        val permMutedTapped = MixReadScaffoldingPolicy.evaluate(
            progress = MixReadWordProgress(
                exposures = 5,
                streak = 4,
                familiar = true,
                muted = true,
                dueMillis = Long.MAX_VALUE,
            ),
            nowMillis = dueAt,
            justTapped = true,
        )
        assertTrue(permMutedTapped.isMuted)

        // Finite dormant progress stays muted before expiry.
        val dormantProgress = MixReadWordProgress(
            exposures = 5,
            streak = 4,
            familiar = true,
            muted = true,
            dueMillis = dueAt,
            firstSeenMillis = baseNow - 15L * day,
            masteredAtMillis = baseNow - 10L * day,
        )
        val beforeDecision = MixReadScaffoldingPolicy.evaluate(dormantProgress, nowMillis = dueAt - 1L)
        assertTrue(beforeDecision.isMuted)

        // Expired finite dormant progress wakes as Stage 2 bare-read via both overloads.
        val wokenProgress = MixReadScaffoldingPolicy.evaluate(dormantProgress, nowMillis = dueAt)
        val wokenPrimitive = MixReadScaffoldingPolicy.evaluate(
            exposures = dormantProgress.exposures,
            streak = dormantProgress.streak,
            familiar = dormantProgress.familiar,
            masteredAtMillis = dormantProgress.masteredAtMillis,
            firstSeenMillis = dormantProgress.firstSeenMillis,
            nowMillis = dueAt,
            muted = true,
            dueMillis = dueAt,
        )
        assertEquals(ScaffoldingStage.STAGE_2_BARE, wokenProgress.stage)
        assertFalse(wokenProgress.isMuted)
        assertFalse(wokenProgress.showHint)
        assertFalse(wokenProgress.showUnderline)
        assertEquals(wokenProgress, wokenPrimitive)

        // Tapping a woken dormant word falls back to Stage 0 full hint.
        val tappedWoken = MixReadScaffoldingPolicy.evaluate(
            progress = dormantProgress,
            nowMillis = dueAt,
            justTapped = true,
        )
        assertEquals(ScaffoldingStage.STAGE_0_NEW, tappedWoken.stage)
        assertFalse(tappedWoken.isMuted)
        assertTrue(tappedWoken.showHint)
        assertTrue(tappedWoken.showUnderline)

        // Recent miss on an expired dormant word also falls back to Stage 0.
        val missedWoken = MixReadScaffoldingPolicy.evaluate(
            exposures = 2,
            streak = 0,
            familiar = false,
            masteredAtMillis = 0L,
            firstSeenMillis = baseNow,
            nowMillis = dueAt,
            lastReviewAttemptCorrect = false,
            justTapped = false,
            muted = true,
            dueMillis = dueAt,
        )
        assertEquals(ScaffoldingStage.STAGE_0_NEW, missedWoken.stage)
        assertFalse(missedWoken.isMuted)
        assertTrue(missedWoken.showHint)
    }
}
