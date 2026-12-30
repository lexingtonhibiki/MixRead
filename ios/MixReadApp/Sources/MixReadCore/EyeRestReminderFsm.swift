import Foundation

/// Rotating eye-rest guidance tips shown on the boundary-deferred interstitial card.
public enum EyeRestTip: String, CaseIterable, Identifiable, Codable, Sendable {
    case rule202020
    case slowBlink
    case warmPalm
    case stretchHydrate

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .rule202020: return "20-20-20 远眺放松"
        case .slowBlink: return "刻意慢眨眼 10 次"
        case .warmPalm: return "轻闭眼放松 20 秒"
        case .stretchHydrate: return "舒展肩颈 · 喝口温水"
        }
    }

    public var guidance: String {
        switch self {
        case .rule202020:
            return "抬头看 6 米（20 英尺）外的远景 20 秒，让睫状肌彻底松弛。"
        case .slowBlink:
            return "专注阅读时眨眼频次会减半，轻闭再缓缓睁开 10 次润滑泪膜。"
        case .warmPalm:
            return "轻轻合上双眼远离屏幕光亮，深呼吸 3 次，等倒计时结束再睁眼。"
        case .stretchHydrate:
            return "放松下沉双肩、缓转脖颈，顺手补一口温水再继续。"
        }
    }
}

/// Lifecycle phases of the boundary-deferred eye-rest reminder FSM.
/// Mirrors `formal/MixReadSpec/MixReadSpec/EyeRestFsm.lean`.
public enum EyeRestPhase: Equatable, Hashable, Codable, Sendable {
    case idle
    case pendingAtBoundary
    case resting(remainingSeconds: Int, totalSeconds: Int)
    case encouragement
}

/// Immutable pure state of the eye-rest reminder timer and rest-break controller.
public struct EyeRestState: Equatable, Hashable, Codable, Sendable {
    public static let defaultIntervalSeconds: Int = 25 * 60
    public static let defaultRestDurationSeconds: Int = 20

    public let phase: EyeRestPhase
    public let elapsedReadSeconds: Int
    public let intervalSeconds: Int
    public let restDurationSeconds: Int
    public let skipsToday: Int
    public let tipIndex: Int

    public init(
        phase: EyeRestPhase = .idle,
        elapsedReadSeconds: Int = 0,
        intervalSeconds: Int = EyeRestState.defaultIntervalSeconds,
        restDurationSeconds: Int = EyeRestState.defaultRestDurationSeconds,
        skipsToday: Int = 0,
        tipIndex: Int = 0
    ) {
        self.phase = phase
        self.elapsedReadSeconds = max(0, elapsedReadSeconds)
        self.intervalSeconds = max(0, intervalSeconds)
        self.restDurationSeconds = max(1, restDurationSeconds)
        self.skipsToday = max(0, skipsToday)
        self.tipIndex = max(0, tipIndex)
    }
}

/// Pure boundary-deferred eye-rest reminder FSM mirroring `MixReadSpec.EyeRestFsm` 1:1.
///
/// Machine-checked invariants preserved:
/// 1. `timer_expiry_never_interrupts_mid_page`: reading timer ticks from `.idle` can only stay
///    in `.idle` or arm `.pendingAtBoundary` — NEVER jumping mid-page into `.resting` or `.encouragement`.
/// 2. `encouragement_only_after_countdown_zero` & `rest_tick_completes_iff_final`: encouragement
///    is emitted strictly in `.encouragement`, entered from `.resting` iff `remainingSeconds <= 1`.
/// 3. `skip_increments_counter_and_resets_non_blocking`: skipping always returns to `.idle`,
///    resets `elapsedReadSeconds = 0`, increments `skipsToday`, and advances the rotating tip.
/// 4. `page_boundary_triggers_rest_only_when_pending`: natural page boundaries enter `.resting`
///    strictly when `.pendingAtBoundary` is armed, leaving `.idle` untouched.
public enum EyeRestReminderFsm {
    /// Returns `true` strictly in `.encouragement` (`encouragement_only_after_countdown_zero`).
    public static func canShowEncouragement(_ state: EyeRestState) -> Bool {
        state.phase == .encouragement
    }

    /// Returns the rotating eye-rest guidance tip for `state`.
    public static func currentTip(for state: EyeRestState) -> EyeRestTip {
        let all = EyeRestTip.allCases
        let count = all.count
        let idx = ((state.tipIndex % count) + count) % count
        return all[idx]
    }

    /// Advances active reading time by `deltaSeconds` without ever interrupting mid-page.
    public static func onReadTick(
        _ state: EyeRestState,
        deltaSeconds: Int = 1,
        enabled: Bool = true
    ) -> EyeRestState {
        guard enabled, state.phase == .idle else { return state }
        let safeDelta = max(0, deltaSeconds)
        let nextElapsed = state.elapsedReadSeconds > (Int.max - safeDelta)
            ? Int.max
            : (state.elapsedReadSeconds + safeDelta)

        if state.intervalSeconds > 0 && nextElapsed >= state.intervalSeconds {
            return EyeRestState(
                phase: .pendingAtBoundary,
                elapsedReadSeconds: nextElapsed,
                intervalSeconds: state.intervalSeconds,
                restDurationSeconds: state.restDurationSeconds,
                skipsToday: state.skipsToday,
                tipIndex: state.tipIndex
            )
        }
        return EyeRestState(
            phase: .idle,
            elapsedReadSeconds: nextElapsed,
            intervalSeconds: state.intervalSeconds,
            restDurationSeconds: state.restDurationSeconds,
            skipsToday: state.skipsToday,
            tipIndex: state.tipIndex
        )
    }

    /// Handles a natural page boundary: triggers `.resting` strictly when `.pendingAtBoundary` is armed.
    public static func onPageBoundary(_ state: EyeRestState) -> EyeRestState {
        guard state.phase == .pendingAtBoundary else { return state }
        return EyeRestState(
            phase: .resting(
                remainingSeconds: state.restDurationSeconds,
                totalSeconds: state.restDurationSeconds
            ),
            elapsedReadSeconds: 0,
            intervalSeconds: state.intervalSeconds,
            restDurationSeconds: state.restDurationSeconds,
            skipsToday: state.skipsToday,
            tipIndex: state.tipIndex
        )
    }

    /// Explicitly starts a rest break (from `.pendingAtBoundary` or an intentional user trigger).
    public static func onStartRest(_ state: EyeRestState, allowManualFromIdle: Bool = false) -> EyeRestState {
        guard state.phase == .pendingAtBoundary || (allowManualFromIdle && state.phase == .idle) else {
            return state
        }
        return EyeRestState(
            phase: .resting(
                remainingSeconds: state.restDurationSeconds,
                totalSeconds: state.restDurationSeconds
            ),
            elapsedReadSeconds: 0,
            intervalSeconds: state.intervalSeconds,
            restDurationSeconds: state.restDurationSeconds,
            skipsToday: state.skipsToday,
            tipIndex: state.tipIndex
        )
    }

    /// Advances the active rest countdown by 1 second; transitions to `.encouragement` iff `remainingSeconds <= 1`.
    public static func onRestTick(_ state: EyeRestState) -> EyeRestState {
        guard case let .resting(remaining, total) = state.phase else {
            return state
        }
        if remaining <= 1 {
            return EyeRestState(
                phase: .encouragement,
                elapsedReadSeconds: state.elapsedReadSeconds,
                intervalSeconds: state.intervalSeconds,
                restDurationSeconds: state.restDurationSeconds,
                skipsToday: state.skipsToday,
                tipIndex: state.tipIndex
            )
        }
        return EyeRestState(
            phase: .resting(remainingSeconds: remaining - 1, totalSeconds: total),
            elapsedReadSeconds: state.elapsedReadSeconds,
            intervalSeconds: state.intervalSeconds,
            restDurationSeconds: state.restDurationSeconds,
            skipsToday: state.skipsToday,
            tipIndex: state.tipIndex
        )
    }

    /// Non-blocking skip: returns straight to `.idle`, resets `elapsedReadSeconds`, increments `skipsToday`.
    public static func onSkip(_ state: EyeRestState) -> EyeRestState {
        EyeRestState(
            phase: .idle,
            elapsedReadSeconds: 0,
            intervalSeconds: state.intervalSeconds,
            restDurationSeconds: state.restDurationSeconds,
            skipsToday: state.skipsToday + 1,
            tipIndex: (state.tipIndex + 1) % EyeRestTip.allCases.count
        )
    }

    /// Resumes clean reading after viewing the `.encouragement` state.
    public static func onResumeAfterEncouragement(_ state: EyeRestState) -> EyeRestState {
        EyeRestState(
            phase: .idle,
            elapsedReadSeconds: 0,
            intervalSeconds: state.intervalSeconds,
            restDurationSeconds: state.restDurationSeconds,
            skipsToday: state.skipsToday,
            tipIndex: (state.tipIndex + 1) % EyeRestTip.allCases.count
        )
    }
}
