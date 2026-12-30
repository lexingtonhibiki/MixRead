package io.mixread.app.ui.reader

import io.mixread.app.data.ai.AiWordExplain
import io.mixread.app.data.ai.MixReadAiLookupUi
import io.mixread.app.ui.mixread.MixReadReceiptUi
import io.mixread.app.ui.mixread.MixReadReviewCardUi
import io.mixread.app.ui.mixread.MixReadWordLookupUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderOverlayFsmTest {

    private val lookupWordA = MixReadWordLookupUi(
        wordId = "bleak",
        target = "bleak",
        source = "苍黄",
        reading = "/bliːk/",
        meaning = "荒凉的；萧瑟的",
        pos = "adj.",
        snippet = "苍黄的天底下，远近横着几个萧索的荒村。",
    )

    private val lookupWordB = MixReadWordLookupUi(
        wordId = "hesitation",
        target = "hesitation",
        source = "踌躇",
        reading = "/ˌhezɪˈteɪʃən/",
        meaning = "犹豫；踌躇",
        pos = "n.",
        snippet = "我踌躇了片刻，终于迈开了步子。",
    )

    private val reviewCard1 = MixReadReviewCardUi(
        attemptId = "att-1",
        wordId = "bleak",
        target = "bleak",
        source = "苍黄",
        correctMeaning = "荒凉的；萧瑟的",
    )

    private val reviewCard2 = MixReadReviewCardUi(
        attemptId = "att-2",
        wordId = "hesitation",
        target = "hesitation",
        source = "踌躇",
        correctMeaning = "犹豫；踌躇",
        revealed = true,
        answeredCorrect = true,
    )

    private val receipt1 = MixReadReceiptUi(
        receiptId = "receipt-1",
        bookTitle = "故乡",
        chapterTitle = "第一章",
        effectiveMinutes = 30,
        encounterCount = 12,
    )

    private val receipt2 = MixReadReceiptUi(
        receiptId = "receipt-2",
        bookTitle = "故乡",
        chapterTitle = "第二章",
        effectiveMinutes = 35,
        encounterCount = 18,
    )

    private val eyeRest1 = EyeRestOverlayUi(
        tipTitle = "20-20-20 远眺放松",
        tipGuidance = "抬头看 6 米（20 英尺）外的远景 20 秒，让睫状肌彻底松弛。",
        isRestingCountdown = false,
        remainingSec = 20,
        totalSec = 20,
        showEncouragement = false,
        skipsToday = 0,
        todayReadMinutes = 25,
        appSessionMinutes = 25,
        streakDays = 3,
        todayEncounteredWords = 14,
    )

    private val eyeRest2 = eyeRest1.copy(
        isRestingCountdown = false,
        remainingSec = 0,
        showEncouragement = true,
    )

    private val sampleExplain = AiWordExplain(
        contextMeaning = "此处描绘冬日原野的萧瑟荒凉",
        nuance = "偏向冷清、缺乏生机的语感",
        etymology = "源自古诺尔斯语 bleikr（苍白）",
        fromCache = false,
        redactedCount = 0,
    )

    private val allNineStates: List<ReaderOverlayState> = listOf(
        ReaderOverlayState.CleanReading,
        ReaderOverlayState.HudVisible,
        ReaderOverlayState.WordLookup(lookupWordA),
        ReaderOverlayState.LightReview(reviewCard1),
        ReaderOverlayState.ReadingReceipt(receipt1),
        ReaderOverlayState.StyleSheet,
        ReaderOverlayState.TocSheet,
        ReaderOverlayState.MixReadSheet,
        ReaderOverlayState.EyeRestInterstitial(eyeRest1),
    )

    private val allEvents: List<ReaderOverlayEvent> = listOf(
        ReaderOverlayEvent.TapCenter,
        ReaderOverlayEvent.PageTurn,
        ReaderOverlayEvent.SwipeAction,
        ReaderOverlayEvent.VolumeKey,
        ReaderOverlayEvent.TapToken(lookupWordB),
        ReaderOverlayEvent.UpdateLookupAi(lookupWordA.wordId, MixReadAiLookupUi.Loading),
        ReaderOverlayEvent.UpdateLookupAi("stale-other-word", MixReadAiLookupUi.Ready(sampleExplain)),
        ReaderOverlayEvent.OpenReview(reviewCard2),
        ReaderOverlayEvent.UpdateReview(reviewCard2),
        ReaderOverlayEvent.ShowReceipt(receipt2),
        ReaderOverlayEvent.OpenStyle,
        ReaderOverlayEvent.OpenToc,
        ReaderOverlayEvent.OpenMixRead,
        ReaderOverlayEvent.OpenEyeRest(eyeRest2),
        ReaderOverlayEvent.UpdateEyeRest(eyeRest2),
        ReaderOverlayEvent.HudBack,
        ReaderOverlayEvent.SystemBack,
        ReaderOverlayEvent.Dismiss,
    )

    @Test
    fun mutualExclusionHoldsForAllNineStatesAndEveryTransition() {
        assertEquals(9, allNineStates.size)
        for (state in allNineStates) {
            val count = ReaderOverlayFsm.activeCount(state)
            assertTrue("activeCount($state) must be <= 1", count <= 1)
            assertEquals(
                "activeCount($state) == 0 iff CleanReading",
                state is ReaderOverlayState.CleanReading,
                count == 0,
            )
        }

        for (state in allNineStates) {
            for (event in allEvents) {
                val next = ReaderOverlayFsm.reduce(state, event).state
                val count = ReaderOverlayFsm.activeCount(next)
                assertTrue("Transition $state + $event broke mutual exclusion", count <= 1)
                assertEquals(next is ReaderOverlayState.CleanReading, count == 0)
            }
        }
    }

    @Test
    fun readingReceiptExitsOnEveryReadingNavigationAndActionEventWithDismissReceiptTracker() {
        val receiptState = ReaderOverlayState.ReadingReceipt(receipt1)
        val expectedTransitions: List<Pair<ReaderOverlayEvent, ReaderOverlayState>> = listOf(
            ReaderOverlayEvent.TapCenter to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.PageTurn to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.SwipeAction to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.VolumeKey to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.TapToken(lookupWordA) to ReaderOverlayState.WordLookup(lookupWordA),
            ReaderOverlayEvent.OpenReview(reviewCard1) to ReaderOverlayState.LightReview(reviewCard1),
            ReaderOverlayEvent.OpenStyle to ReaderOverlayState.StyleSheet,
            ReaderOverlayEvent.OpenToc to ReaderOverlayState.TocSheet,
            ReaderOverlayEvent.OpenMixRead to ReaderOverlayState.MixReadSheet,
            ReaderOverlayEvent.OpenEyeRest(eyeRest1) to ReaderOverlayState.EyeRestInterstitial(eyeRest1),
            ReaderOverlayEvent.SystemBack to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.Dismiss to ReaderOverlayState.CleanReading,
        )

        for ((event, expectedState) in expectedTransitions) {
            val transition = ReaderOverlayFsm.reduce(receiptState, event)
            assertNotEquals(
                "ReadingReceipt must never block $event",
                ReaderOverlayState.ReadingReceipt::class,
                transition.state::class,
            )
            assertEquals("Unexpected target state for ReadingReceipt + $event", expectedState, transition.state)
            assertEquals(
                "ReadingReceipt + $event must emit DismissReceiptTracker",
                setOf(OverlayEffect.DismissReceiptTracker),
                transition.effects,
            )
        }

        assertEquals(
            OverlayTransition(ReaderOverlayState.ReadingReceipt(receipt2), emptySet()),
            ReaderOverlayFsm.reduce(receiptState, ReaderOverlayEvent.ShowReceipt(receipt2)),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.CleanReading, setOf(OverlayEffect.ExitToBookshelf)),
            ReaderOverlayFsm.reduce(receiptState, ReaderOverlayEvent.HudBack),
        )
    }

    @Test
    fun hudBackFromHudVisibleAlwaysExitsToBookshelf() {
        assertEquals(
            OverlayTransition(ReaderOverlayState.CleanReading, setOf(OverlayEffect.ExitToBookshelf)),
            ReaderOverlayFsm.reduce(ReaderOverlayState.HudVisible, ReaderOverlayEvent.HudBack),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.CleanReading, setOf(OverlayEffect.ExitToBookshelf)),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.HudBack),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.CleanReading, emptySet()),
            ReaderOverlayFsm.reduce(ReaderOverlayState.EyeRestInterstitial(eyeRest1), ReaderOverlayEvent.HudBack),
        )
    }

    @Test
    fun systemBackExitsFromCleanReadingAndCollapsesAllOtherEightStatesToCleanReading() {
        assertEquals(
            OverlayTransition(ReaderOverlayState.CleanReading, setOf(OverlayEffect.ExitToBookshelf)),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.SystemBack),
        )

        val expectedNonCleanEffects: List<Pair<ReaderOverlayState, Set<OverlayEffect>>> = listOf(
            ReaderOverlayState.HudVisible to setOf(OverlayEffect.HideSystemBars),
            ReaderOverlayState.WordLookup(lookupWordA) to setOf(OverlayEffect.ClearTokenSelection),
            ReaderOverlayState.ReadingReceipt(receipt1) to setOf(OverlayEffect.DismissReceiptTracker),
            ReaderOverlayState.LightReview(reviewCard1) to emptySet(),
            ReaderOverlayState.StyleSheet to emptySet(),
            ReaderOverlayState.TocSheet to emptySet(),
            ReaderOverlayState.MixReadSheet to emptySet(),
            ReaderOverlayState.EyeRestInterstitial(eyeRest1) to emptySet(),
        )

        assertEquals(8, expectedNonCleanEffects.size)
        for ((state, expectedEffects) in expectedNonCleanEffects) {
            val transition = ReaderOverlayFsm.reduce(state, ReaderOverlayEvent.SystemBack)
            assertEquals("SystemBack from $state must collapse to CleanReading", ReaderOverlayState.CleanReading, transition.state)
            assertEquals("SystemBack from $state must emit expected cleanup effect", expectedEffects, transition.effects)
        }
    }

    @Test
    fun invitationBannerIsAllowedStrictlyInCleanReading() {
        for (state in allNineStates) {
            assertEquals(
                "canShowInvitationBanner($state) must be true iff CleanReading",
                state is ReaderOverlayState.CleanReading,
                ReaderOverlayFsm.canShowInvitationBanner(state),
            )
        }
    }

    @Test
    fun updateLookupAiIgnoresWrongTokenIdAndNonLookupStates() {
        val initialLookup = ReaderOverlayState.WordLookup(lookupWordA, MixReadAiLookupUi.Idle)

        // Matching tokenId updates aiState cleanly with zero side effects
        val loading = ReaderOverlayFsm.reduce(
            initialLookup,
            ReaderOverlayEvent.UpdateLookupAi(lookupWordA.wordId, MixReadAiLookupUi.Loading),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.WordLookup(lookupWordA, MixReadAiLookupUi.Loading), emptySet()),
            loading,
        )

        val ready = ReaderOverlayFsm.reduce(
            loading.state,
            ReaderOverlayEvent.UpdateLookupAi(lookupWordA.wordId, MixReadAiLookupUi.Ready(sampleExplain)),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.WordLookup(lookupWordA, MixReadAiLookupUi.Ready(sampleExplain)), emptySet()),
            ready,
        )

        val errored = ReaderOverlayFsm.reduce(
            ready.state,
            ReaderOverlayEvent.UpdateLookupAi(lookupWordA.wordId, MixReadAiLookupUi.Error("offline")),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.WordLookup(lookupWordA, MixReadAiLookupUi.Error("offline")), emptySet()),
            errored,
        )

        // Mismatched tokenId is strictly ignored
        val mismatched = ReaderOverlayFsm.reduce(
            loading.state,
            ReaderOverlayEvent.UpdateLookupAi(lookupWordB.wordId, MixReadAiLookupUi.Ready(sampleExplain)),
        )
        assertEquals(OverlayTransition(loading.state, emptySet()), mismatched)

        // Switching to a new token resets aiState to Idle and ignores late AI responses for old token
        val switched = ReaderOverlayFsm.reduce(
            ready.state,
            ReaderOverlayEvent.TapToken(lookupWordB),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.WordLookup(lookupWordB, MixReadAiLookupUi.Idle), emptySet()),
            switched,
        )
        val lateOldTokenResponse = ReaderOverlayFsm.reduce(
            switched.state,
            ReaderOverlayEvent.UpdateLookupAi(lookupWordA.wordId, MixReadAiLookupUi.Ready(sampleExplain)),
        )
        assertEquals(OverlayTransition(switched.state, emptySet()), lateOldTokenResponse)

        // Closed/other states NEVER re-open WordLookup on late AI responses
        val nonLookupStates = allNineStates.filter { it !is ReaderOverlayState.WordLookup }
        assertEquals(8, nonLookupStates.size)
        for (state in nonLookupStates) {
            for (aiState in listOf(
                MixReadAiLookupUi.Loading,
                MixReadAiLookupUi.Ready(sampleExplain),
                MixReadAiLookupUi.Error("timeout"),
            )) {
                val res = ReaderOverlayFsm.reduce(
                    state,
                    ReaderOverlayEvent.UpdateLookupAi(lookupWordA.wordId, aiState),
                )
                assertEquals(OverlayTransition(state, emptySet()), res)
                assertFalse("Late UpdateLookupAi must never re-open WordLookup from $state", res.state is ReaderOverlayState.WordLookup)
            }
        }
    }

    @Test
    fun updateReviewOnlyUpdatesActiveLightReview() {
        val activeReview = ReaderOverlayState.LightReview(reviewCard1)
        assertEquals(
            OverlayTransition(ReaderOverlayState.LightReview(reviewCard2), emptySet()),
            ReaderOverlayFsm.reduce(activeReview, ReaderOverlayEvent.UpdateReview(reviewCard2)),
        )

        val nonReviewStates = allNineStates.filter { it !is ReaderOverlayState.LightReview }
        assertEquals(8, nonReviewStates.size)
        for (state in nonReviewStates) {
            assertEquals(
                OverlayTransition(state, emptySet()),
                ReaderOverlayFsm.reduce(state, ReaderOverlayEvent.UpdateReview(reviewCard2)),
            )
        }
    }

    @Test
    fun updateEyeRestOnlyUpdatesActiveEyeRestInterstitial() {
        val activeEyeRest = ReaderOverlayState.EyeRestInterstitial(eyeRest1)
        assertEquals(
            OverlayTransition(ReaderOverlayState.EyeRestInterstitial(eyeRest2), emptySet()),
            ReaderOverlayFsm.reduce(activeEyeRest, ReaderOverlayEvent.UpdateEyeRest(eyeRest2)),
        )

        val nonEyeRestStates = allNineStates.filter { it !is ReaderOverlayState.EyeRestInterstitial }
        assertEquals(8, nonEyeRestStates.size)
        for (state in nonEyeRestStates) {
            val res = ReaderOverlayFsm.reduce(state, ReaderOverlayEvent.UpdateEyeRest(eyeRest2))
            assertEquals(OverlayTransition(state, emptySet()), res)
            assertFalse(
                "Stale UpdateEyeRest must never re-open EyeRestInterstitial from $state",
                res.state is ReaderOverlayState.EyeRestInterstitial,
            )
        }
    }

    @Test
    fun cleanHudLookupReviewEyeRestAndModalSheetTransitionTablesMatchFormalSpec() {
        // CleanReading
        assertEquals(
            OverlayTransition(ReaderOverlayState.HudVisible, setOf(OverlayEffect.ShowSystemBars)),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.TapCenter),
        )
        for (noop in listOf(
            ReaderOverlayEvent.PageTurn,
            ReaderOverlayEvent.SwipeAction,
            ReaderOverlayEvent.VolumeKey,
            ReaderOverlayEvent.Dismiss,
        )) {
            assertEquals(
                OverlayTransition(ReaderOverlayState.CleanReading, emptySet()),
                ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, noop),
            )
        }
        assertEquals(
            OverlayTransition(ReaderOverlayState.WordLookup(lookupWordA), emptySet()),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.TapToken(lookupWordA)),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.LightReview(reviewCard1), emptySet()),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.OpenReview(reviewCard1)),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.ReadingReceipt(receipt1), emptySet()),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.ShowReceipt(receipt1)),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.StyleSheet, emptySet()),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.OpenStyle),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.TocSheet, emptySet()),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.OpenToc),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.MixReadSheet, emptySet()),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.OpenMixRead),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.EyeRestInterstitial(eyeRest1), emptySet()),
            ReaderOverlayFsm.reduce(ReaderOverlayState.CleanReading, ReaderOverlayEvent.OpenEyeRest(eyeRest1)),
        )

        // HudVisible always hides system bars on transitions other than HudBack
        for ((event, target) in listOf(
            ReaderOverlayEvent.TapCenter to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.PageTurn to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.SwipeAction to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.VolumeKey to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.Dismiss to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.TapToken(lookupWordA) to ReaderOverlayState.WordLookup(lookupWordA),
            ReaderOverlayEvent.OpenReview(reviewCard1) to ReaderOverlayState.LightReview(reviewCard1),
            ReaderOverlayEvent.ShowReceipt(receipt1) to ReaderOverlayState.ReadingReceipt(receipt1),
            ReaderOverlayEvent.OpenStyle to ReaderOverlayState.StyleSheet,
            ReaderOverlayEvent.OpenToc to ReaderOverlayState.TocSheet,
            ReaderOverlayEvent.OpenMixRead to ReaderOverlayState.MixReadSheet,
            ReaderOverlayEvent.OpenEyeRest(eyeRest1) to ReaderOverlayState.EyeRestInterstitial(eyeRest1),
        )) {
            assertEquals(
                OverlayTransition(target, setOf(OverlayEffect.HideSystemBars)),
                ReaderOverlayFsm.reduce(ReaderOverlayState.HudVisible, event),
            )
        }

        // WordLookup clears token selection on every exit/switch-to-other-overlay event
        val lookupState = ReaderOverlayState.WordLookup(lookupWordA)
        for ((event, target) in listOf(
            ReaderOverlayEvent.TapCenter to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.PageTurn to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.SwipeAction to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.VolumeKey to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.HudBack to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.SystemBack to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.Dismiss to ReaderOverlayState.CleanReading,
            ReaderOverlayEvent.OpenReview(reviewCard1) to ReaderOverlayState.LightReview(reviewCard1),
            ReaderOverlayEvent.ShowReceipt(receipt1) to ReaderOverlayState.ReadingReceipt(receipt1),
            ReaderOverlayEvent.OpenStyle to ReaderOverlayState.StyleSheet,
            ReaderOverlayEvent.OpenToc to ReaderOverlayState.TocSheet,
            ReaderOverlayEvent.OpenMixRead to ReaderOverlayState.MixReadSheet,
            ReaderOverlayEvent.OpenEyeRest(eyeRest1) to ReaderOverlayState.EyeRestInterstitial(eyeRest1),
        )) {
            assertEquals(
                OverlayTransition(target, setOf(OverlayEffect.ClearTokenSelection)),
                ReaderOverlayFsm.reduce(lookupState, event),
            )
        }

        // LightReview transitions to ReadingReceipt on ShowReceipt, collapses on HudBack/SystemBack/Dismiss, absorbs reading events
        val reviewState = ReaderOverlayState.LightReview(reviewCard1)
        assertEquals(
            OverlayTransition(ReaderOverlayState.ReadingReceipt(receipt1), emptySet()),
            ReaderOverlayFsm.reduce(reviewState, ReaderOverlayEvent.ShowReceipt(receipt1)),
        )
        for (closeEvent in listOf(
            ReaderOverlayEvent.HudBack,
            ReaderOverlayEvent.SystemBack,
            ReaderOverlayEvent.Dismiss,
        )) {
            assertEquals(
                OverlayTransition(ReaderOverlayState.CleanReading, emptySet()),
                ReaderOverlayFsm.reduce(reviewState, closeEvent),
            )
        }
        for (absorbedEvent in listOf(
            ReaderOverlayEvent.TapCenter,
            ReaderOverlayEvent.PageTurn,
            ReaderOverlayEvent.SwipeAction,
            ReaderOverlayEvent.VolumeKey,
            ReaderOverlayEvent.TapToken(lookupWordB),
            ReaderOverlayEvent.OpenStyle,
            ReaderOverlayEvent.OpenToc,
            ReaderOverlayEvent.OpenMixRead,
            ReaderOverlayEvent.OpenEyeRest(eyeRest1),
        )) {
            assertEquals(
                OverlayTransition(reviewState, emptySet()),
                ReaderOverlayFsm.reduce(reviewState, absorbedEvent),
            )
        }

        // EyeRestInterstitial transitions to ReadingReceipt on ShowReceipt, collapses on HudBack/SystemBack/Dismiss, absorbs reading/sheet events
        val eyeRestState = ReaderOverlayState.EyeRestInterstitial(eyeRest1)
        assertEquals(
            OverlayTransition(ReaderOverlayState.ReadingReceipt(receipt1), emptySet()),
            ReaderOverlayFsm.reduce(eyeRestState, ReaderOverlayEvent.ShowReceipt(receipt1)),
        )
        assertEquals(
            OverlayTransition(ReaderOverlayState.EyeRestInterstitial(eyeRest2), emptySet()),
            ReaderOverlayFsm.reduce(eyeRestState, ReaderOverlayEvent.OpenEyeRest(eyeRest2)),
        )
        for (closeEvent in listOf(
            ReaderOverlayEvent.HudBack,
            ReaderOverlayEvent.SystemBack,
            ReaderOverlayEvent.Dismiss,
        )) {
            assertEquals(
                OverlayTransition(ReaderOverlayState.CleanReading, emptySet()),
                ReaderOverlayFsm.reduce(eyeRestState, closeEvent),
            )
        }
        for (absorbedEvent in listOf(
            ReaderOverlayEvent.TapCenter,
            ReaderOverlayEvent.PageTurn,
            ReaderOverlayEvent.SwipeAction,
            ReaderOverlayEvent.VolumeKey,
            ReaderOverlayEvent.TapToken(lookupWordB),
            ReaderOverlayEvent.OpenReview(reviewCard1),
            ReaderOverlayEvent.OpenStyle,
            ReaderOverlayEvent.OpenToc,
            ReaderOverlayEvent.OpenMixRead,
        )) {
            assertEquals(
                OverlayTransition(eyeRestState, emptySet()),
                ReaderOverlayFsm.reduce(eyeRestState, absorbedEvent),
            )
        }

        // Modal sheets (StyleSheet, TocSheet, MixReadSheet) collapse on HudBack/SystemBack/Dismiss and absorb all other events
        for (sheet in listOf(
            ReaderOverlayState.StyleSheet,
            ReaderOverlayState.TocSheet,
            ReaderOverlayState.MixReadSheet,
        )) {
            for (closeEvent in listOf(
                ReaderOverlayEvent.HudBack,
                ReaderOverlayEvent.SystemBack,
                ReaderOverlayEvent.Dismiss,
            )) {
                assertEquals(
                    OverlayTransition(ReaderOverlayState.CleanReading, emptySet()),
                    ReaderOverlayFsm.reduce(sheet, closeEvent),
                )
            }
            for (absorbedEvent in listOf(
                ReaderOverlayEvent.TapCenter,
                ReaderOverlayEvent.PageTurn,
                ReaderOverlayEvent.SwipeAction,
                ReaderOverlayEvent.VolumeKey,
                ReaderOverlayEvent.TapToken(lookupWordB),
                ReaderOverlayEvent.OpenReview(reviewCard1),
                ReaderOverlayEvent.ShowReceipt(receipt1),
                ReaderOverlayEvent.OpenStyle,
                ReaderOverlayEvent.OpenToc,
                ReaderOverlayEvent.OpenMixRead,
                ReaderOverlayEvent.OpenEyeRest(eyeRest1),
            )) {
                assertEquals(
                    OverlayTransition(sheet, emptySet()),
                    ReaderOverlayFsm.reduce(sheet, absorbedEvent),
                )
            }
        }
    }
}
