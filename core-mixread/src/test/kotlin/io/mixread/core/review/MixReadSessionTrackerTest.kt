package io.mixread.core.review

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadSessionTrackerTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private fun sampleEncounter(
        id: String,
        tapped: Boolean = false,
        isDue: Boolean = false,
        isNew: Boolean = false,
        count: Int = 1,
        seenAt: Long = 1_000L,
        snippet: String = "句中出现 $id。",
    ) = EncounterInput(
        wordId = id,
        bookKey = "book-1",
        bookTitle = "面壁者，但元婴期",
        chapterTitle = "第 575 章",
        snippet = snippet,
        seenAtMillis = seenAt,
        tapped = tapped,
        encounterCount = count,
        isDue = isDue,
        isNew = isNew,
    )

    @Test
    fun defaultConfigUsesThirtyMinutesAndClampsTenToSixty() {
        val defaults = MixReadSessionConfig()
        assertEquals(30, defaults.effectiveReviewMinutes)
        assertEquals(1800.0, defaults.targetSeconds, 0.0)
        assertEquals(10, MixReadSessionConfig(reviewMinutes = 1).effectiveReviewMinutes)
        assertEquals(10, MixReadSessionConfig(reviewMinutes = 10).effectiveReviewMinutes)
        assertEquals(60, MixReadSessionConfig(reviewMinutes = 60).effectiveReviewMinutes)
        assertEquals(60, MixReadSessionConfig(reviewMinutes = 120).effectiveReviewMinutes)
    }

    @Test
    fun ignoresQuickFlipsInvalidDurationsAndBackgroundTime() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 10))
        tracker.recordPageRead(
            pageKey = "p1",
            hanziCount = 300,
            foregroundSeconds = 3.9,
            encounters = listOf(sampleEncounter("quick")),
            nowMillis = 1_000L,
        )
        tracker.recordPageRead(pageKey = "p2", hanziCount = 300, foregroundSeconds = Double.NaN, nowMillis = 2_000L)
        tracker.recordPageRead(pageKey = "p3", hanziCount = 300, foregroundSeconds = Double.POSITIVE_INFINITY, nowMillis = 3_000L)
        tracker.recordPageRead(pageKey = "p4", hanziCount = 300, foregroundSeconds = -10.0, nowMillis = 4_000L)
        tracker.onBackground()
        tracker.recordPageRead(
            pageKey = "p5",
            hanziCount = 500,
            foregroundSeconds = 600.0,
            encounters = listOf(sampleEncounter("bg")),
            nowMillis = 5_000L,
        )
        tracker.onForeground()

        assertEquals(0.0, tracker.currentEffectiveSeconds, 0.0)
        assertEquals(0, tracker.currentHanziCount)
        assertTrue(tracker.sessionEncounters().isEmpty())
        assertEquals(InvitationState.Reading, tracker.currentState)

        // Valid dwell >= 4s accumulates normally.
        tracker.recordPageRead(
            pageKey = "p6",
            hanziCount = 200,
            foregroundSeconds = 4.0,
            encounters = listOf(sampleEncounter("kept")),
            nowMillis = 6_000L,
        )
        assertEquals(4.0, tracker.currentEffectiveSeconds, 0.0)
        assertEquals(200, tracker.currentHanziCount)
        assertEquals(listOf("kept"), tracker.sessionEncounters().map { it.wordId })
    }

    @Test
    fun incrementalDwellBufferDiscardsSubFourSecondPageAndCommitsQualifiedPage() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 10))
        tracker.observeForegroundDwell("fast", hanziCount = 120, deltaSeconds = 1.5, encounters = listOf(sampleEncounter("w1")))
        tracker.observeForegroundDwell("fast", hanziCount = 120, deltaSeconds = 2.0, encounters = listOf(sampleEncounter("w1")))
        tracker.commitPendingPage("fast", nowMillis = 10_000L)
        assertEquals(0.0, tracker.currentEffectiveSeconds, 0.0)
        assertTrue(tracker.sessionEncounters().isEmpty())

        tracker.observeForegroundDwell("slow", hanziCount = 250, deltaSeconds = 2.0, encounters = listOf(sampleEncounter("w2")))
        tracker.observeForegroundDwell("slow", hanziCount = 250, deltaSeconds = 2.5, encounters = listOf(sampleEncounter("w2")))
        tracker.commitPendingPage("slow", nowMillis = 15_000L)
        assertEquals(4.5, tracker.currentEffectiveSeconds, 0.001)
        assertEquals(250, tracker.currentHanziCount)
        assertEquals(listOf("w2"), tracker.sessionEncounters().map { it.wordId })
    }

    @Test
    fun boundedSessionBufferCapsAtSixtyFourAndOrdersByPriority() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(maxSessionEncounters = 64))
        val bulk = (1..70).map { i ->
            sampleEncounter("w-$i", isNew = i > 35, count = 1, seenAt = i.toLong())
        }
        tracker.recordPageRead(
            pageKey = "p-bulk",
            hanziCount = 1000,
            foregroundSeconds = 60.0,
            encounters = bulk,
            nowMillis = 100_000L,
        )
        assertEquals(64, tracker.sessionEncounters().size)

        // Add high-frequency, due, and active lookup words; they must survive eviction and lead order.
        tracker.recordPageRead(
            pageKey = "p-freq",
            hanziCount = 200,
            foregroundSeconds = 10.0,
            encounters = listOf(
                sampleEncounter("freq", count = 5, seenAt = 101_000L),
                sampleEncounter("due", isDue = true, count = 1, seenAt = 102_000L),
            ),
            nowMillis = 102_000L,
        )
        tracker.recordActiveLookup(
            wordId = "tapped",
            bookKey = "book-1",
            bookTitle = "面壁者，但元婴期",
            chapterTitle = "第 576 章",
            snippet = "他主动查了这个词。",
            nowMillis = 103_000L,
        )

        val ordered = tracker.sessionEncounters()
        assertEquals(64, ordered.size)
        assertEquals("tapped", ordered[0].wordId)
        assertTrue(ordered[0].tapped)
        assertEquals("due", ordered[1].wordId)
        assertEquals("freq", ordered[2].wordId)
        assertEquals(5, ordered[2].encounterCount)
        assertEquals("他主动查了这个词。", ordered[0].snippet)
    }

    @Test
    fun duplicateEncounterMergesCountAndPreservesTappedFlag() {
        val tracker = MixReadSessionTracker()
        tracker.recordActiveLookup(
            wordId = "dust",
            bookKey = "book-1",
            bookTitle = "故乡",
            chapterTitle = "第一章",
            snippet = "查词时的原句。",
            nowMillis = 1_000L,
        )
        tracker.recordPageRead(
            pageKey = "p1",
            hanziCount = 100,
            foregroundSeconds = 20.0,
            encounters = listOf(sampleEncounter("dust", tapped = false, isDue = true, count = 2, seenAt = 2_000L, snippet = "普通曝光句。")),
            nowMillis = 2_000L,
        )
        val entry = tracker.sessionEncounters().single()
        assertEquals(3, entry.encounterCount)
        assertTrue(entry.tapped)
        assertTrue(entry.isDue)
        assertEquals("查词时的原句。", entry.snippet)
        assertEquals(3, tracker.currentTotalEncounterCount)
    }

    @Test
    fun capsEffectiveSecondsAtSixtyMinutes() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 60, reviewEnabled = false))
        tracker.recordPageRead(hanziCount = 5000, foregroundSeconds = 2500.0, nowMillis = 1_000L)
        tracker.recordPageRead(hanziCount = 5000, foregroundSeconds = 2500.0, nowMillis = 2_000L)
        assertEquals(3600.0, tracker.currentEffectiveSeconds, 0.0)
        assertEquals(InvitationState.Reading, tracker.currentState)
    }

    @Test
    fun invitesOnlyAtQuietBoundaryAndCompletesReviewIntoReceipt() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 30, targetReviewSize = 4))
        val words = listOf(
            sampleEncounter("w1", tapped = true),
            sampleEncounter("w2", isDue = true),
            sampleEncounter("w3", count = 3),
            sampleEncounter("w4", isNew = true),
            sampleEncounter("w5", isNew = true),
        )
        // Reach 30 min while uiQuiet = false -> must wait.
        val busy = tracker.recordPageRead(
            pageKey = "p1",
            hanziCount = 4166,
            foregroundSeconds = 1800.0,
            encounters = words,
            atChapterEnd = true,
            uiQuiet = false,
            eyeCareKelvin = 5000,
            nowMillis = 10_000L,
        )
        assertEquals(InvitationState.Reading, busy)

        // Next quiet non-boundary observation still waits.
        val midPage = tracker.recordPageRead(
            pageKey = "p2",
            hanziCount = 50,
            foregroundSeconds = 10.0,
            atChapterEnd = false,
            isPageBoundary = false,
            uiQuiet = true,
            eyeCareKelvin = 5000,
            nowMillis = 20_000L,
        )
        assertEquals(InvitationState.Reading, midPage)

        // Natural quiet page boundary invites 4 words.
        val invited = tracker.recordPageRead(
            pageKey = "p3",
            hanziCount = 100,
            foregroundSeconds = 50.0,
            atChapterEnd = false,
            isPageBoundary = true,
            uiQuiet = true,
            eyeCareKelvin = 3501,
            nowMillis = 30_000L,
        )
        assertTrue(invited is InvitationState.Invited)
        invited as InvitationState.Invited
        assertEquals(4, invited.suggestedReviewCount)
        assertEquals(1860.0, invited.effectiveSeconds, 0.001)

        val reviewing = tracker.acceptInvitation(nowMillis = 32_000L)
        assertTrue(reviewing is InvitationState.Reviewing)
        assertEquals(4, (reviewing as InvitationState.Reviewing).totalCount)
        assertEquals(2, (tracker.updateReviewProgress(2) as InvitationState.Reviewing).completedCount)

        tracker.recordNewFamiliarWords(6)
        val receipt = tracker.completeReview(reviewedCount = 4, newFamiliarCount = 6, recognizedCount = 4, nowMillis = 90_000L)
        assertTrue(tracker.currentState is InvitationState.Receipt)
        assertFalse(receipt.skippedQuiz)
        assertFalse(receipt.nightQuiet)
        assertEquals(4, receipt.reviewedCount)
        assertEquals(6, receipt.newFamiliarCount)
        assertEquals(1860.0, receipt.effectiveSeconds, 0.001)
        assertEquals(1, tracker.archivedReceipts().size)
        assertEquals(1, tracker.recentSessionSummaries().size)

        assertEquals(InvitationState.Reading, tracker.dismissReceipt())
        assertEquals(0.0, tracker.currentEffectiveSeconds, 0.0)
    }

    @Test
    fun continueReadingSkipHasZeroPenaltyAndArchivesWarmReceipt() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 10))
        tracker.recordPageRead(
            pageKey = "c1",
            hanziCount = 1200,
            foregroundSeconds = 600.0,
            encounters = listOf(sampleEncounter("a"), sampleEncounter("b"), sampleEncounter("c")),
            atChapterEnd = true,
            uiQuiet = true,
            nowMillis = 100_000L,
        )
        assertTrue(tracker.currentState is InvitationState.Invited)

        val receipt = tracker.continueReadingSkip(nowMillis = 102_000L)
        assertNotNull(receipt)
        assertTrue(receipt!!.skippedQuiz)
        assertFalse(receipt.nightQuiet)
        assertEquals(0, receipt.reviewedCount)
        assertEquals(InvitationState.Reading, tracker.currentState)
        assertEquals(0.0, tracker.currentEffectiveSeconds, 0.0)
        assertEquals(1, tracker.archivedReceipts().size)

        // Next 10-minute cycle triggers again with zero escalating cooldown.
        val secondInvite = tracker.recordPageRead(
            pageKey = "c2",
            hanziCount = 1200,
            foregroundSeconds = 600.0,
            encounters = listOf(sampleEncounter("a"), sampleEncounter("b"), sampleEncounter("c")),
            atChapterEnd = true,
            uiQuiet = true,
            nowMillis = 702_000L,
        )
        assertTrue(secondInvite is InvitationState.Invited)
    }

    @Test
    fun invitationAutoFadesAfterTwoPageTurnsOrTwelveSeconds() {
        val trackerByTurns = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 10))
        trackerByTurns.recordPageRead(
            pageKey = "p0",
            hanziCount = 1000,
            foregroundSeconds = 600.0,
            encounters = listOf(sampleEncounter("a"), sampleEncounter("b"), sampleEncounter("c")),
            atChapterEnd = true,
            nowMillis = 10_000L,
        )
        assertTrue(trackerByTurns.currentState is InvitationState.Invited)
        // First quick flip keeps ribbon visible (1 turn).
        trackerByTurns.recordPageRead(pageKey = "p1", hanziCount = 100, foregroundSeconds = 1.0, isPageBoundary = true, nowMillis = 11_000L)
        assertTrue(trackerByTurns.currentState is InvitationState.Invited)
        assertEquals(1, (trackerByTurns.currentState as InvitationState.Invited).pageTurnsSinceShown)
        // Second quick flip dismisses and archives quiet receipt; does not credit 1s flip.
        trackerByTurns.recordPageRead(pageKey = "p2", hanziCount = 100, foregroundSeconds = 1.0, isPageBoundary = true, nowMillis = 12_000L)
        assertEquals(InvitationState.Reading, trackerByTurns.currentState)
        assertEquals(1, trackerByTurns.archivedReceipts().size)
        assertTrue(trackerByTurns.archivedReceipts().single().skippedQuiz)
        assertEquals(0.0, trackerByTurns.currentEffectiveSeconds, 0.0)

        val trackerByTime = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 10))
        trackerByTime.recordPageRead(
            pageKey = "t0",
            hanziCount = 1000,
            foregroundSeconds = 600.0,
            encounters = listOf(sampleEncounter("a"), sampleEncounter("b"), sampleEncounter("c")),
            atChapterEnd = true,
            nowMillis = 50_000L,
        )
        assertTrue(trackerByTime.tick(61_999L) is InvitationState.Invited)
        assertEquals(InvitationState.Reading, trackerByTime.tick(62_000L))
        assertEquals(1, trackerByTime.archivedReceipts().size)
        assertTrue(trackerByTime.archivedReceipts().single().skippedQuiz)
    }

    @Test
    fun nightQuietAtOrBelow3500KDefersNightSummaryUntilBookshelfExit() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 30))
        val pending = tracker.recordPageRead(
            pageKey = "n1",
            hanziCount = 3000,
            foregroundSeconds = 1800.0,
            encounters = listOf(sampleEncounter("night1")),
            atChapterEnd = true,
            uiQuiet = true,
            eyeCareKelvin = 3500,
            nowMillis = 10_000L,
        )
        assertTrue(pending is InvitationState.QuietSummaryPending)
        assertEquals(3500, (pending as InvitationState.QuietSummaryPending).eyeCareKelvin)

        // Reading 5 extra minutes before leaving bookshelf is reflected in final night receipt.
        tracker.recordPageRead(
            pageKey = "n2",
            hanziCount = 500,
            foregroundSeconds = 300.0,
            encounters = listOf(sampleEncounter("night2")),
            eyeCareKelvin = 3000,
            nowMillis = 310_000L,
        )
        val nightReceipt = tracker.exitToBookshelf(nowMillis = 315_000L)
        assertNotNull(nightReceipt)
        assertTrue(nightReceipt!!.nightQuiet)
        assertTrue(nightReceipt.skippedQuiz)
        assertTrue(nightReceipt.headline.startsWith("今夜阅读小结"))
        assertEquals(2100.0, nightReceipt.effectiveSeconds, 0.001)
        assertEquals(2, nightReceipt.encounterCount)
        assertTrue(tracker.currentState is InvitationState.NightReceipt)

        assertEquals(InvitationState.Reading, tracker.dismissReceipt())
    }

    @Test
    fun nightQuietAllowsExplicitUserStartedReviewAndEarlyReturnToText() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 10))
        tracker.recordPageRead(
            pageKey = "n1",
            hanziCount = 1000,
            foregroundSeconds = 600.0,
            encounters = listOf(sampleEncounter("only", tapped = true)),
            eyeCareKelvin = 2900,
            nowMillis = 1_000L,
        )
        assertTrue(tracker.currentState is InvitationState.QuietSummaryPending)

        val started = tracker.startReviewNow(nowMillis = 2_000L)
        assertTrue(started is InvitationState.Reviewing)
        assertEquals(1, (started as InvitationState.Reviewing).totalCount)

        val returnedReceipt = tracker.returnToText(nowMillis = 5_000L)
        assertNotNull(returnedReceipt)
        assertTrue(returnedReceipt!!.skippedQuiz)
        assertEquals(InvitationState.Reading, tracker.currentState)
    }

    @Test
    fun mutedWordsPreventUnwantedInvitationAndSnapshotRoundTrips() {
        val tracker = MixReadSessionTracker(MixReadSessionConfig(reviewMinutes = 10))
        val state = tracker.recordPageRead(
            pageKey = "m1",
            hanziCount = 900,
            foregroundSeconds = 600.0,
            encounters = listOf(sampleEncounter("m1"), sampleEncounter("m2"), sampleEncounter("m3")),
            atChapterEnd = true,
            uiQuiet = true,
            eyeCareKelvin = 6500,
            nowMillis = 20_000L,
            mutedWordIds = setOf("m1", "m2", "m3"),
        )
        assertEquals(InvitationState.Reading, state)

        val encoded = json.encodeToString(SessionTrackerSnapshot.serializer(), tracker.exportSnapshot())
        val restored = MixReadSessionTracker()
        restored.restoreSnapshot(json.decodeFromString(SessionTrackerSnapshot.serializer(), encoded))
        assertEquals(600.0, restored.currentEffectiveSeconds, 0.0)
        assertEquals(3, restored.sessionEncounters().size)
        assertEquals(10, restored.currentConfig.effectiveReviewMinutes)
    }
}
