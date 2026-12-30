package io.mixread.core.review

/** Rotating eye-rest guidance tips shown on the boundary-deferred interstitial card. */
enum class EyeRestTip(
    val title: String,
    val guidance: String,
) {
    RULE_20_20_20(
        title = "20-20-20 远眺放松",
        guidance = "抬头看 6 米（20 英尺）外的远景 20 秒，让睫状肌彻底松弛。",
    ),
    SLOW_BLINK(
        title = "刻意慢眨眼 10 次",
        guidance = "专注阅读时眨眼频次会减半，轻闭再缓缓睁开 10 次润滑泪膜。",
    ),
    WARM_PALM(
        title = "轻闭眼放松 20 秒",
        guidance = "轻轻合上双眼远离屏幕光亮，深呼吸 3 次，等倒计时轻振提醒。",
    ),
    STRETCH_HYDRATE(
        title = "舒展肩颈 · 喝口温水",
        guidance = "放松下沉双肩、缓转脖颈，顺手补一口温水再继续。",
    ),
}

/** Lifecycle phases of the boundary-deferred eye-rest reminder FSM. */
sealed interface EyeRestPhase {
    data object Reading : EyeRestPhase
    data object PendingBoundary : EyeRestPhase
    data class Resting(val remainingSec: Int, val totalSec: Int) : EyeRestPhase
    data object RestCompleteEncouragement : EyeRestPhase
}

/** Immutable pure state of the eye-rest reminder timer and rest-break controller. */
data class EyeRestState(
    val phase: EyeRestPhase = EyeRestPhase.Reading,
    val elapsedReadSec: Int = 0,
    val intervalSec: Int = DEFAULT_INTERVAL_SEC,
    val restDurationSec: Int = DEFAULT_REST_SEC,
    val skipsToday: Int = 0,
    val tipIndex: Int = 0,
) {
    companion object {
        const val DEFAULT_INTERVAL_SEC: Int = 25 * 60
        const val DEFAULT_REST_SEC: Int = 20
    }
}

/**
 * Pure boundary-deferred eye-rest reminder FSM mirroring `MixReadSpec.EyeRestFsm`.
 *
 * Machine-checked invariants preserved 1:1:
 * 1. Reading timer ticks from [EyeRestPhase.Reading] can only remain in [EyeRestPhase.Reading]
 *    or arm [EyeRestPhase.PendingBoundary] — never interrupting mid-page.
 * 2. Post-rest encouragement is shown strictly in [EyeRestPhase.RestCompleteEncouragement],
 *    entered from [EyeRestPhase.Resting] iff `remainingSec <= 1`.
 * 3. Skipping always transitions cleanly to [EyeRestPhase.Reading], resets `elapsedReadSec = 0`,
 *    increments `skipsToday`, and advances the rotating tip index.
 * 4. Natural page boundaries trigger [EyeRestPhase.Resting] strictly when [EyeRestPhase.PendingBoundary]
 *    is armed, leaving [EyeRestPhase.Reading] untouched.
 */
object EyeRestReminderFsm {

    fun canShowEncouragement(state: EyeRestState): Boolean =
        state.phase is EyeRestPhase.RestCompleteEncouragement

    fun currentTip(state: EyeRestState): EyeRestTip =
        EyeRestTip.entries[state.tipIndex.mod(EyeRestTip.entries.size)]

    fun onReadTick(
        state: EyeRestState,
        deltaSec: Int = 1,
        enabled: Boolean = true,
    ): EyeRestState {
        if (!enabled) return state
        if (state.phase !is EyeRestPhase.Reading) return state
        val safeDelta = deltaSec.coerceAtLeast(0)
        val next = (state.elapsedReadSec.toLong() + safeDelta.toLong())
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        return if (state.intervalSec > 0 && next >= state.intervalSec) {
            state.copy(phase = EyeRestPhase.PendingBoundary, elapsedReadSec = next)
        } else {
            state.copy(elapsedReadSec = next)
        }
    }

    fun onPageBoundary(state: EyeRestState): EyeRestState = when (state.phase) {
        EyeRestPhase.PendingBoundary -> state.copy(
            phase = EyeRestPhase.Resting(
                remainingSec = state.restDurationSec,
                totalSec = state.restDurationSec,
            ),
            elapsedReadSec = 0,
        )
        else -> state
    }

    fun onStartRest(state: EyeRestState): EyeRestState = when (state.phase) {
        EyeRestPhase.PendingBoundary -> state.copy(
            phase = EyeRestPhase.Resting(
                remainingSec = state.restDurationSec,
                totalSec = state.restDurationSec,
            ),
            elapsedReadSec = 0,
        )
        else -> state
    }

    fun onRestTick(state: EyeRestState): EyeRestState = when (val phase = state.phase) {
        is EyeRestPhase.Resting -> {
            if (phase.remainingSec <= 1) {
                state.copy(phase = EyeRestPhase.RestCompleteEncouragement)
            } else {
                state.copy(phase = phase.copy(remainingSec = phase.remainingSec - 1))
            }
        }
        else -> state
    }

    fun onSkip(state: EyeRestState): EyeRestState = state.copy(
        phase = EyeRestPhase.Reading,
        elapsedReadSec = 0,
        skipsToday = state.skipsToday + 1,
        tipIndex = (state.tipIndex + 1).mod(EyeRestTip.entries.size),
    )

    fun onResumeAfterEncouragement(state: EyeRestState): EyeRestState = state.copy(
        phase = EyeRestPhase.Reading,
        elapsedReadSec = 0,
        tipIndex = (state.tipIndex + 1).mod(EyeRestTip.entries.size),
    )
}
