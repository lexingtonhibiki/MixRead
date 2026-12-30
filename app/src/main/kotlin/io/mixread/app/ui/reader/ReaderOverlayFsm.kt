package io.mixread.app.ui.reader

import io.mixread.app.data.ai.MixReadAiLookupUi
import io.mixread.app.ui.mixread.MixReadReceiptUi
import io.mixread.app.ui.mixread.MixReadReviewCardUi
import io.mixread.app.ui.mixread.MixReadWordLookupUi

/**
 * Nine mutually exclusive top-level UI states of the MixRead reader screen.
 * Mirrors `formal/MixReadSpec/MixReadSpec/ReaderOverlayFsm.lean` 1:1.
 */
sealed interface ReaderOverlayState {
    data object CleanReading : ReaderOverlayState
    data object HudVisible : ReaderOverlayState
    data class WordLookup(
        val ui: MixReadWordLookupUi,
        val aiState: MixReadAiLookupUi = MixReadAiLookupUi.Idle,
    ) : ReaderOverlayState

    data class LightReview(val ui: MixReadReviewCardUi) : ReaderOverlayState
    data class ReadingReceipt(val ui: MixReadReceiptUi) : ReaderOverlayState
    data object StyleSheet : ReaderOverlayState
    data object TocSheet : ReaderOverlayState
    data object MixReadSheet : ReaderOverlayState
    data class EyeRestInterstitial(val ui: EyeRestOverlayUi) : ReaderOverlayState
}

/**
 * Exhaustive user, navigation, and async UI update events handled by [ReaderOverlayFsm].
 */
sealed interface ReaderOverlayEvent {
    data object TapCenter : ReaderOverlayEvent
    data object PageTurn : ReaderOverlayEvent
    data object SwipeAction : ReaderOverlayEvent
    data object VolumeKey : ReaderOverlayEvent
    data class TapToken(val ui: MixReadWordLookupUi) : ReaderOverlayEvent
    data class UpdateLookupAi(val tokenId: String, val aiState: MixReadAiLookupUi) : ReaderOverlayEvent
    data class OpenReview(val ui: MixReadReviewCardUi) : ReaderOverlayEvent
    data class UpdateReview(val ui: MixReadReviewCardUi) : ReaderOverlayEvent
    data class ShowReceipt(val ui: MixReadReceiptUi) : ReaderOverlayEvent
    data object OpenStyle : ReaderOverlayEvent
    data object OpenToc : ReaderOverlayEvent
    data object OpenMixRead : ReaderOverlayEvent
    data class OpenEyeRest(val ui: EyeRestOverlayUi) : ReaderOverlayEvent
    data class UpdateEyeRest(val ui: EyeRestOverlayUi) : ReaderOverlayEvent
    data object HudBack : ReaderOverlayEvent
    data object SystemBack : ReaderOverlayEvent
    data object Dismiss : ReaderOverlayEvent
}

/**
 * Side effects emitted by the pure [ReaderOverlayFsm.reduce] transition function
 * for [ReaderActivity] to execute imperatively.
 */
sealed interface OverlayEffect {
    data object ExitToBookshelf : OverlayEffect
    data object DismissReceiptTracker : OverlayEffect
    data object ClearTokenSelection : OverlayEffect
    data object ShowSystemBars : OverlayEffect
    data object HideSystemBars : OverlayEffect
}

/**
 * Result of a pure overlay state transition.
 */
data class OverlayTransition(
    val state: ReaderOverlayState,
    val effects: Set<OverlayEffect> = emptySet(),
)

/**
 * Pure total state transition reducer for the MixRead reader overlay state machine.
 *
 * Guarantees proved in `formal/MixReadSpec/MixReadSpec/ReaderOverlayFsm.lean`:
 * 1. Mutual exclusion across all 9 states (`activeCount(state) <= 1`, `0` iff [ReaderOverlayState.CleanReading]).
 * 2. Non-blocking reading micro-receipt: every reading, navigation, dismissal, review, eye-rest, or sheet-open
 *    event exits [ReaderOverlayState.ReadingReceipt] immediately and emits [OverlayEffect.DismissReceiptTracker].
 * 3. Direct bookshelf exit on [ReaderOverlayEvent.HudBack] from [ReaderOverlayState.HudVisible].
 * 4. [ReaderOverlayEvent.SystemBack] exits from [ReaderOverlayState.CleanReading] and collapses every
 *    other overlay back to [ReaderOverlayState.CleanReading] with its cleanup effect.
 * 5. Calm review invitation banner is shown strictly in [ReaderOverlayState.CleanReading].
 * 6. Async [ReaderOverlayEvent.UpdateLookupAi] is race-safe: updates ONLY if currently in
 *    [ReaderOverlayState.WordLookup] with matching `ui.wordId == tokenId`.
 * 7. [ReaderOverlayEvent.UpdateEyeRest] is race-safe: updates ONLY when currently in
 *    [ReaderOverlayState.EyeRestInterstitial].
 */
object ReaderOverlayFsm {

    /** Number of active overlays (`0` for [ReaderOverlayState.CleanReading], `1` for all other 8 states). */
    fun activeCount(state: ReaderOverlayState): Int = when (state) {
        ReaderOverlayState.CleanReading -> 0
        ReaderOverlayState.HudVisible,
        is ReaderOverlayState.WordLookup,
        is ReaderOverlayState.LightReview,
        is ReaderOverlayState.ReadingReceipt,
        ReaderOverlayState.StyleSheet,
        ReaderOverlayState.TocSheet,
        ReaderOverlayState.MixReadSheet,
        is ReaderOverlayState.EyeRestInterstitial,
        -> 1
    }

    /** Calm review invitation ribbon is strictly restricted to [ReaderOverlayState.CleanReading]. */
    fun canShowInvitationBanner(state: ReaderOverlayState): Boolean =
        state is ReaderOverlayState.CleanReading

    fun reduce(state: ReaderOverlayState, event: ReaderOverlayEvent): OverlayTransition = when (state) {
        ReaderOverlayState.CleanReading -> reduceCleanReading(event)
        ReaderOverlayState.HudVisible -> reduceHudVisible(event)
        is ReaderOverlayState.WordLookup -> reduceWordLookup(state, event)
        is ReaderOverlayState.ReadingReceipt -> reduceReadingReceipt(state, event)
        is ReaderOverlayState.LightReview -> reduceLightReview(state, event)
        ReaderOverlayState.StyleSheet -> reduceModalSheet(state, event)
        ReaderOverlayState.TocSheet -> reduceModalSheet(state, event)
        ReaderOverlayState.MixReadSheet -> reduceModalSheet(state, event)
        is ReaderOverlayState.EyeRestInterstitial -> reduceEyeRestInterstitial(state, event)
    }

    private fun reduceCleanReading(event: ReaderOverlayEvent): OverlayTransition = when (event) {
        ReaderOverlayEvent.TapCenter -> OverlayTransition(
            state = ReaderOverlayState.HudVisible,
            effects = setOf(OverlayEffect.ShowSystemBars),
        )
        ReaderOverlayEvent.PageTurn,
        ReaderOverlayEvent.SwipeAction,
        ReaderOverlayEvent.VolumeKey,
        ReaderOverlayEvent.Dismiss,
        is ReaderOverlayEvent.UpdateLookupAi,
        is ReaderOverlayEvent.UpdateReview,
        is ReaderOverlayEvent.UpdateEyeRest,
        -> OverlayTransition(ReaderOverlayState.CleanReading)

        is ReaderOverlayEvent.TapToken -> OverlayTransition(ReaderOverlayState.WordLookup(event.ui))
        is ReaderOverlayEvent.OpenReview -> OverlayTransition(ReaderOverlayState.LightReview(event.ui))
        is ReaderOverlayEvent.ShowReceipt -> OverlayTransition(ReaderOverlayState.ReadingReceipt(event.ui))
        ReaderOverlayEvent.OpenStyle -> OverlayTransition(ReaderOverlayState.StyleSheet)
        ReaderOverlayEvent.OpenToc -> OverlayTransition(ReaderOverlayState.TocSheet)
        ReaderOverlayEvent.OpenMixRead -> OverlayTransition(ReaderOverlayState.MixReadSheet)
        is ReaderOverlayEvent.OpenEyeRest -> OverlayTransition(ReaderOverlayState.EyeRestInterstitial(event.ui))
        ReaderOverlayEvent.HudBack,
        ReaderOverlayEvent.SystemBack,
        -> OverlayTransition(
            state = ReaderOverlayState.CleanReading,
            effects = setOf(OverlayEffect.ExitToBookshelf),
        )
    }

    private fun reduceHudVisible(event: ReaderOverlayEvent): OverlayTransition = when (event) {
        ReaderOverlayEvent.TapCenter,
        ReaderOverlayEvent.PageTurn,
        ReaderOverlayEvent.SwipeAction,
        ReaderOverlayEvent.VolumeKey,
        ReaderOverlayEvent.SystemBack,
        ReaderOverlayEvent.Dismiss,
        -> OverlayTransition(
            state = ReaderOverlayState.CleanReading,
            effects = setOf(OverlayEffect.HideSystemBars),
        )

        is ReaderOverlayEvent.TapToken -> OverlayTransition(
            state = ReaderOverlayState.WordLookup(event.ui),
            effects = setOf(OverlayEffect.HideSystemBars),
        )
        is ReaderOverlayEvent.OpenReview -> OverlayTransition(
            state = ReaderOverlayState.LightReview(event.ui),
            effects = setOf(OverlayEffect.HideSystemBars),
        )
        is ReaderOverlayEvent.ShowReceipt -> OverlayTransition(
            state = ReaderOverlayState.ReadingReceipt(event.ui),
            effects = setOf(OverlayEffect.HideSystemBars),
        )
        ReaderOverlayEvent.OpenStyle -> OverlayTransition(
            state = ReaderOverlayState.StyleSheet,
            effects = setOf(OverlayEffect.HideSystemBars),
        )
        ReaderOverlayEvent.OpenToc -> OverlayTransition(
            state = ReaderOverlayState.TocSheet,
            effects = setOf(OverlayEffect.HideSystemBars),
        )
        ReaderOverlayEvent.OpenMixRead -> OverlayTransition(
            state = ReaderOverlayState.MixReadSheet,
            effects = setOf(OverlayEffect.HideSystemBars),
        )
        is ReaderOverlayEvent.OpenEyeRest -> OverlayTransition(
            state = ReaderOverlayState.EyeRestInterstitial(event.ui),
            effects = setOf(OverlayEffect.HideSystemBars),
        )
        ReaderOverlayEvent.HudBack -> OverlayTransition(
            state = ReaderOverlayState.CleanReading,
            effects = setOf(OverlayEffect.ExitToBookshelf),
        )
        is ReaderOverlayEvent.UpdateLookupAi,
        is ReaderOverlayEvent.UpdateReview,
        is ReaderOverlayEvent.UpdateEyeRest,
        -> OverlayTransition(ReaderOverlayState.HudVisible)
    }

    private fun reduceWordLookup(
        state: ReaderOverlayState.WordLookup,
        event: ReaderOverlayEvent,
    ): OverlayTransition = when (event) {
        ReaderOverlayEvent.TapCenter,
        ReaderOverlayEvent.PageTurn,
        ReaderOverlayEvent.SwipeAction,
        ReaderOverlayEvent.VolumeKey,
        ReaderOverlayEvent.HudBack,
        ReaderOverlayEvent.SystemBack,
        ReaderOverlayEvent.Dismiss,
        -> OverlayTransition(
            state = ReaderOverlayState.CleanReading,
            effects = setOf(OverlayEffect.ClearTokenSelection),
        )

        is ReaderOverlayEvent.TapToken -> OverlayTransition(
            state = ReaderOverlayState.WordLookup(event.ui, MixReadAiLookupUi.Idle),
        )
        is ReaderOverlayEvent.UpdateLookupAi -> {
            if (state.ui.wordId == event.tokenId) {
                OverlayTransition(state.copy(aiState = event.aiState))
            } else {
                OverlayTransition(state)
            }
        }
        is ReaderOverlayEvent.UpdateReview,
        is ReaderOverlayEvent.UpdateEyeRest,
        -> OverlayTransition(state)
        is ReaderOverlayEvent.OpenReview -> OverlayTransition(
            state = ReaderOverlayState.LightReview(event.ui),
            effects = setOf(OverlayEffect.ClearTokenSelection),
        )
        is ReaderOverlayEvent.ShowReceipt -> OverlayTransition(
            state = ReaderOverlayState.ReadingReceipt(event.ui),
            effects = setOf(OverlayEffect.ClearTokenSelection),
        )
        ReaderOverlayEvent.OpenStyle -> OverlayTransition(
            state = ReaderOverlayState.StyleSheet,
            effects = setOf(OverlayEffect.ClearTokenSelection),
        )
        ReaderOverlayEvent.OpenToc -> OverlayTransition(
            state = ReaderOverlayState.TocSheet,
            effects = setOf(OverlayEffect.ClearTokenSelection),
        )
        ReaderOverlayEvent.OpenMixRead -> OverlayTransition(
            state = ReaderOverlayState.MixReadSheet,
            effects = setOf(OverlayEffect.ClearTokenSelection),
        )
        is ReaderOverlayEvent.OpenEyeRest -> OverlayTransition(
            state = ReaderOverlayState.EyeRestInterstitial(event.ui),
            effects = setOf(OverlayEffect.ClearTokenSelection),
        )
    }

    private fun reduceReadingReceipt(
        state: ReaderOverlayState.ReadingReceipt,
        event: ReaderOverlayEvent,
    ): OverlayTransition = when (event) {
        ReaderOverlayEvent.TapCenter,
        ReaderOverlayEvent.PageTurn,
        ReaderOverlayEvent.SwipeAction,
        ReaderOverlayEvent.VolumeKey,
        ReaderOverlayEvent.SystemBack,
        ReaderOverlayEvent.Dismiss,
        -> OverlayTransition(
            state = ReaderOverlayState.CleanReading,
            effects = setOf(OverlayEffect.DismissReceiptTracker),
        )

        is ReaderOverlayEvent.TapToken -> OverlayTransition(
            state = ReaderOverlayState.WordLookup(event.ui),
            effects = setOf(OverlayEffect.DismissReceiptTracker),
        )
        is ReaderOverlayEvent.OpenReview -> OverlayTransition(
            state = ReaderOverlayState.LightReview(event.ui),
            effects = setOf(OverlayEffect.DismissReceiptTracker),
        )
        is ReaderOverlayEvent.ShowReceipt -> OverlayTransition(
            state = ReaderOverlayState.ReadingReceipt(event.ui),
        )
        ReaderOverlayEvent.OpenStyle -> OverlayTransition(
            state = ReaderOverlayState.StyleSheet,
            effects = setOf(OverlayEffect.DismissReceiptTracker),
        )
        ReaderOverlayEvent.OpenToc -> OverlayTransition(
            state = ReaderOverlayState.TocSheet,
            effects = setOf(OverlayEffect.DismissReceiptTracker),
        )
        ReaderOverlayEvent.OpenMixRead -> OverlayTransition(
            state = ReaderOverlayState.MixReadSheet,
            effects = setOf(OverlayEffect.DismissReceiptTracker),
        )
        is ReaderOverlayEvent.OpenEyeRest -> OverlayTransition(
            state = ReaderOverlayState.EyeRestInterstitial(event.ui),
            effects = setOf(OverlayEffect.DismissReceiptTracker),
        )
        ReaderOverlayEvent.HudBack -> OverlayTransition(
            state = ReaderOverlayState.CleanReading,
            effects = setOf(OverlayEffect.ExitToBookshelf),
        )
        is ReaderOverlayEvent.UpdateLookupAi,
        is ReaderOverlayEvent.UpdateReview,
        is ReaderOverlayEvent.UpdateEyeRest,
        -> OverlayTransition(state)
    }

    private fun reduceLightReview(
        state: ReaderOverlayState.LightReview,
        event: ReaderOverlayEvent,
    ): OverlayTransition = when (event) {
        is ReaderOverlayEvent.ShowReceipt -> OverlayTransition(ReaderOverlayState.ReadingReceipt(event.ui))
        is ReaderOverlayEvent.OpenReview -> OverlayTransition(ReaderOverlayState.LightReview(event.ui))
        is ReaderOverlayEvent.UpdateReview -> OverlayTransition(ReaderOverlayState.LightReview(event.ui))
        ReaderOverlayEvent.HudBack,
        ReaderOverlayEvent.SystemBack,
        ReaderOverlayEvent.Dismiss,
        -> OverlayTransition(ReaderOverlayState.CleanReading)

        ReaderOverlayEvent.TapCenter,
        ReaderOverlayEvent.PageTurn,
        ReaderOverlayEvent.SwipeAction,
        ReaderOverlayEvent.VolumeKey,
        is ReaderOverlayEvent.TapToken,
        is ReaderOverlayEvent.UpdateLookupAi,
        ReaderOverlayEvent.OpenStyle,
        ReaderOverlayEvent.OpenToc,
        ReaderOverlayEvent.OpenMixRead,
        is ReaderOverlayEvent.OpenEyeRest,
        is ReaderOverlayEvent.UpdateEyeRest,
        -> OverlayTransition(state)
    }

    private fun reduceModalSheet(
        state: ReaderOverlayState,
        event: ReaderOverlayEvent,
    ): OverlayTransition = when (event) {
        ReaderOverlayEvent.HudBack,
        ReaderOverlayEvent.SystemBack,
        ReaderOverlayEvent.Dismiss,
        -> OverlayTransition(ReaderOverlayState.CleanReading)

        ReaderOverlayEvent.TapCenter,
        ReaderOverlayEvent.PageTurn,
        ReaderOverlayEvent.SwipeAction,
        ReaderOverlayEvent.VolumeKey,
        is ReaderOverlayEvent.TapToken,
        is ReaderOverlayEvent.UpdateLookupAi,
        is ReaderOverlayEvent.OpenReview,
        is ReaderOverlayEvent.UpdateReview,
        is ReaderOverlayEvent.ShowReceipt,
        ReaderOverlayEvent.OpenStyle,
        ReaderOverlayEvent.OpenToc,
        ReaderOverlayEvent.OpenMixRead,
        is ReaderOverlayEvent.OpenEyeRest,
        is ReaderOverlayEvent.UpdateEyeRest,
        -> OverlayTransition(state)
    }

    private fun reduceEyeRestInterstitial(
        state: ReaderOverlayState.EyeRestInterstitial,
        event: ReaderOverlayEvent,
    ): OverlayTransition = when (event) {
        is ReaderOverlayEvent.ShowReceipt -> OverlayTransition(ReaderOverlayState.ReadingReceipt(event.ui))
        is ReaderOverlayEvent.OpenEyeRest -> OverlayTransition(ReaderOverlayState.EyeRestInterstitial(event.ui))
        is ReaderOverlayEvent.UpdateEyeRest -> OverlayTransition(ReaderOverlayState.EyeRestInterstitial(event.ui))
        ReaderOverlayEvent.HudBack,
        ReaderOverlayEvent.SystemBack,
        ReaderOverlayEvent.Dismiss,
        -> OverlayTransition(ReaderOverlayState.CleanReading)

        ReaderOverlayEvent.TapCenter,
        ReaderOverlayEvent.PageTurn,
        ReaderOverlayEvent.SwipeAction,
        ReaderOverlayEvent.VolumeKey,
        is ReaderOverlayEvent.TapToken,
        is ReaderOverlayEvent.UpdateLookupAi,
        is ReaderOverlayEvent.OpenReview,
        is ReaderOverlayEvent.UpdateReview,
        ReaderOverlayEvent.OpenStyle,
        ReaderOverlayEvent.OpenToc,
        ReaderOverlayEvent.OpenMixRead,
        -> OverlayTransition(state)
    }
}
