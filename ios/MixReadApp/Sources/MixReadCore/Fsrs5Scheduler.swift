import Foundation

/// Four-grade FSRS-5 recall rating matching `FsrsMemory.lean` and Android `FsrsRating`.
public enum FsrsRating: Int, Codable, Sendable, CaseIterable {
    case again = 1
    case hard = 2
    case good = 3
    case easy = 4
}

/// Non-destructive visibility lifecycle for a tracked lexicon word.
/// Matches `FsrsMemory.lean` (`WordStatus`) and Android `WordVisibilityStatus`.
public enum WordVisibilityStatus: String, Codable, Sendable, CaseIterable {
    /// Eligible for sparse inline immersion replacement and spaced review.
    case active = "ACTIVE"
    /// Temporarily deferred via "太简单 · 暂缓复现" for a finite `30...365` day window.
    case dormant = "DORMANT"
    /// Excluded by the user's vocabulary floor tier (reversible without erasing FSRS history).
    case floorExcluded = "FLOOR_EXCLUDED"
    /// Explicitly suppressed by the user in wordpack management (reversible without erasing FSRS history).
    case userSuppressed = "USER_SUPPRESSED"
}

/// Immutable per-word FSRS-5 memory state aligned 1:1 with `FsrsMemory.lean` and Android `FsrsCardState`.
public struct FsrsCardState: Equatable, Hashable, Codable, Sendable {
    public let stabilityDays: Double
    public let difficulty: Double
    public let reps: Int
    public let lapses: Int
    public let lastReviewMillis: Int64
    public let dueMillis: Int64
    public let status: WordVisibilityStatus

    public init(
        stabilityDays: Double = 0.0,
        difficulty: Double = 5.0,
        reps: Int = 0,
        lapses: Int = 0,
        lastReviewMillis: Int64 = 0,
        dueMillis: Int64 = 0,
        status: WordVisibilityStatus = .active
    ) {
        self.stabilityDays = stabilityDays
        self.difficulty = difficulty
        self.reps = reps
        self.lapses = lapses
        self.lastReviewMillis = lastReviewMillis
        self.dueMillis = dueMillis
        self.status = status
    }

    /// Scheduled interval in whole days between `lastReviewMillis` and `dueMillis`.
    public var scheduledIntervalDays: Int {
        guard dueMillis > lastReviewMillis else { return 0 }
        return Int((dueMillis - lastReviewMillis) / Fsrs5Scheduler.dayMillis)
    }
}

/// Pure, deterministic FSRS-5 spaced-repetition scheduler.
///
/// Mirrors the Lean 4 formal contracts in `formal/MixReadSpec/MixReadSpec/FsrsMemory.lean`:
/// - `retrievability_monotone_decreasing`: `R(t, S) = (1 + (19/81) * t / S)^(-0.5)` is monotonically decreasing in `t`.
/// - `easy_defer_finite_dormancy`: `deferAsTooEasy` always sets `.dormant` with a finite interval in `30...365` days.
/// - `reinforcement_never_upgrades_mastery`: `review(..., isReinforcement: true)` returns `current` verbatim.
/// - `floor_exclusion_reversible`: switching to `.floorExcluded` and calling `restoreActive` preserves memory history.
/// - `dormant_word_wakes_on_expiry`: `.dormant` with finite `dueMillis` auto-wakes once `nowMillis >= dueMillis`;
///   explicit `.userSuppressed` never auto-wakes.
public enum Fsrs5Scheduler {
    public static let dayMillis: Int64 = 86_400_000
    public static let minEasyDormancyDays: Int = 30
    public static let maxEasyDormancyDays: Int = 365
    public static let retrievabilityTarget: Double = 0.90

    /// Canonical FSRS-5 power-law forgetting curve parameters.
    public static let decay: Double = -0.5
    public static let factor: Double = 19.0 / 81.0

    public static let minDifficulty: Double = 1.0
    public static let maxDifficulty: Double = 10.0

    /// Initial stabilities (in days) for `[again, hard, good, easy]`.
    private static let initialStabilityByRating: [Double] = [0.4, 1.6, 3.2, 15.6]
    private static let initialDifficultyByRating: [Double] = [7.2, 6.1, 5.0, 3.6]

    /// Evaluates the canonical FSRS-5 power-law forgetting curve:
    /// `R(t, S) = (1 + (19/81) * t / S)^(-0.5)`.
    public static func retrievability(stabilityDays: Double, elapsedDays: Double) -> Double {
        guard stabilityDays.isFinite, elapsedDays.isFinite else { return 0.0 }
        if elapsedDays <= 0.0 { return 1.0 }
        if stabilityDays <= 0.0 { return 0.0 }
        let base = 1.0 + (factor * elapsedDays / stabilityDays)
        let value = pow(base, decay)
        return min(1.0, max(0.0, value))
    }

    /// Integer-scaled retrievability model matching `FsrsMemory.lean`:
    /// `(1000 * stabilityDays) / (stabilityDays + elapsedDays)`.
    public static func retrievabilityPermille(stabilityDays: Int, elapsedDays: Int) -> Int {
        guard stabilityDays > 0 else { return 0 }
        let safeElapsed = max(0, elapsedDays)
        return (1000 * stabilityDays) / (stabilityDays + safeElapsed)
    }

    /// Computes the next review interval in whole days for a target retention `r` (default `0.90`).
    /// For `r = 0.90`, `(0.90^(-2) - 1) == 19/81 == factor`, so `nextIntervalDays(stabilityDays: S) == round(S)`.
    public static func nextIntervalDays(
        stabilityDays: Double,
        desiredRetention: Double = retrievabilityTarget
    ) -> Int {
        guard stabilityDays.isFinite, stabilityDays > 0.0 else { return 1 }
        let clampedRetention = min(0.99, max(0.50, desiredRetention))
        let rawInterval = (stabilityDays / factor) * (pow(clampedRetention, 1.0 / decay) - 1.0)
        return max(1, Int(rawInterval.rounded()))
    }

    /// Advances a card's FSRS-5 state after a review event.
    ///
    /// Formal invariant (`reinforcement_never_upgrades_mastery`):
    /// When `isReinforcement == true`, returns `current` strictly unchanged so end-of-round
    /// `+1` re-check cards never erase a first-attempt miss or inflate mastery.
    public static func review(
        current: FsrsCardState,
        rating: FsrsRating,
        nowMillis: Int64,
        isReinforcement: Bool = false
    ) -> FsrsCardState {
        if isReinforcement {
            return current
        }

        let ratingIdx = rating.rawValue - 1
        let isFirstReview = current.reps <= 0 || current.stabilityDays <= 0.0

        let nextDifficulty: Double
        let nextStability: Double
        let nextLapses: Int

        if isFirstReview {
            nextDifficulty = clampDifficulty(initialDifficultyByRating[ratingIdx])
            nextStability = initialStabilityByRating[ratingIdx]
            nextLapses = rating == .again ? (current.lapses + 1) : current.lapses
        } else {
            let elapsedDays = current.lastReviewMillis > 0
                ? max(0.0, Double(nowMillis - current.lastReviewMillis) / Double(dayMillis))
                : 0.0
            let r = retrievability(stabilityDays: current.stabilityDays, elapsedDays: elapsedDays)

            // Mean-reverting difficulty update clamped strictly into [1.0, 10.0].
            let deltaD = -0.65 * Double(rating.rawValue - 3)
            let meanReverted = 0.05 * 5.0 + 0.95 * (current.difficulty + deltaD)
            nextDifficulty = clampDifficulty(meanReverted)

            if rating == .again {
                nextLapses = current.lapses + 1
                let postLapse = 0.45
                    * pow(nextDifficulty, -0.18)
                    * pow(max(1.0, current.stabilityDays), 0.25)
                    * exp(0.25 * (1.0 - r))
                nextStability = max(0.4, min(current.stabilityDays * 0.6, postLapse))
            } else {
                nextLapses = current.lapses
                let ratingBonus: Double
                switch rating {
                case .hard: ratingBonus = 0.80
                case .good: ratingBonus = 1.00
                case .easy: ratingBonus = 1.35
                case .again: ratingBonus = 0.50
                }
                let growth = exp(0.85)
                    * (11.0 - nextDifficulty)
                    * pow(max(0.4, current.stabilityDays), -0.18)
                    * (exp(0.22 * (1.0 - r)) - 1.0)
                    * ratingBonus
                let floorMultiplier: Double = (rating == .hard) ? 1.05 : 1.15
                nextStability = min(
                    Double(maxEasyDormancyDays * 2),
                    max(current.stabilityDays * floorMultiplier, current.stabilityDays * (1.0 + max(0.05, growth)))
                )
            }
        }

        let intervalDays: Int
        switch rating {
        case .again:
            intervalDays = 1
        case .hard, .good, .easy:
            intervalDays = nextIntervalDays(stabilityDays: nextStability)
        }

        return FsrsCardState(
            stabilityDays: nextStability,
            difficulty: nextDifficulty,
            reps: current.reps + 1,
            lapses: nextLapses,
            lastReviewMillis: nowMillis,
            dueMillis: nowMillis + Int64(intervalDays) * dayMillis,
            status: .active
        )
    }

    /// Implements in-reader「太简单 · 暂缓复现」finite dormancy.
    ///
    /// Formal invariant (`easy_defer_finite_dormancy`):
    /// - Sets `status = .dormant` (never deletes the word permanently).
    /// - Clamps dormancy duration strictly into `30...365` days.
    /// - Scales smoothly from ~45 days on first deferral up to 365 days on repeated deferrals.
    public static func deferAsTooEasy(current: FsrsCardState, nowMillis: Int64) -> FsrsCardState {
        let baseDays: Double
        if current.stabilityDays <= 0.0 {
            baseDays = 45.0
        } else if current.status == .dormant {
            baseDays = current.stabilityDays * 2.0
        } else {
            baseDays = max(45.0, current.stabilityDays * 2.5)
        }

        let clampedDays = min(
            maxEasyDormancyDays,
            max(minEasyDormancyDays, Int(baseDays.rounded()))
        )
        let updatedStability = max(current.stabilityDays, Double(clampedDays))
        let updatedDifficulty = clampDifficulty(current.difficulty - 0.5)

        return FsrsCardState(
            stabilityDays: updatedStability,
            difficulty: updatedDifficulty,
            reps: current.reps + 1,
            lapses: current.lapses,
            lastReviewMillis: nowMillis,
            dueMillis: nowMillis + Int64(clampedDays) * dayMillis,
            status: .dormant
        )
    }

    /// Remaining dormancy days (>= 1 while due in the future, 0 when expired or not dormant).
    public static func dormancyDaysRemaining(state: FsrsCardState, nowMillis: Int64) -> Int {
        guard state.status == .dormant else { return 0 }
        let remainingMillis = state.dueMillis - nowMillis
        guard remainingMillis > 0 else { return 0 }
        let days = Int(ceil(Double(remainingMillis) / Double(dayMillis)))
        return max(1, days)
    }

    /// Returns `true` iff a card in finite `.dormant` status has reached or passed its finite
    /// `dueMillis` and should wake up for a gentle Stage 2 re-check.
    ///
    /// Formal invariant (`FsrsMemory.lean` `dormant_word_wakes_on_expiry`):
    /// - `.dormant` with finite `dueMillis` (`< Int64.max`) wakes once `nowMillis >= dueMillis`.
    /// - `.userSuppressed` (explicit permanent mute) NEVER auto-wakes for any `nowMillis`.
    /// - `.active` and `.floorExcluded` are not awaiting dormancy wake-up (`false`).
    public static func shouldWakeDormant(state: FsrsCardState, nowMillis: Int64) -> Bool {
        switch state.status {
        case .dormant:
            return state.dueMillis < Int64.max && nowMillis >= state.dueMillis
        case .userSuppressed, .active, .floorExcluded:
            return false
        }
    }

    /// Applies the dormancy wake-up check at `nowMillis`: restores expired `.dormant` cards back
    /// to `.active` without mutating learned FSRS memory parameters; leaves all other cards
    /// (including `.userSuppressed`) strictly untouched.
    public static func wakeIfDormancyExpired(
        state: FsrsCardState,
        nowMillis: Int64
    ) -> FsrsCardState {
        guard shouldWakeDormant(state: state, nowMillis: nowMillis) else {
            return state
        }
        return restoreActive(current: state)
    }

    /// Updates only visibility status while preserving FSRS memory parameters verbatim.
    public static func setVisibility(
        current: FsrsCardState,
        status: WordVisibilityStatus
    ) -> FsrsCardState {
        FsrsCardState(
            stabilityDays: current.stabilityDays,
            difficulty: current.difficulty,
            reps: current.reps,
            lapses: current.lapses,
            lastReviewMillis: current.lastReviewMillis,
            dueMillis: current.dueMillis,
            status: status
        )
    }

    /// Restores a `.floorExcluded`, `.dormant`, or `.userSuppressed` word back to `.active`
    /// while strictly preserving `stabilityDays`, `difficulty`, `reps`, and `lapses`.
    /// Formal invariant (`floor_exclusion_reversible`).
    public static func restoreActive(
        current: FsrsCardState,
        nowMillis: Int64? = nil
    ) -> FsrsCardState {
        FsrsCardState(
            stabilityDays: current.stabilityDays,
            difficulty: current.difficulty,
            reps: current.reps,
            lapses: current.lapses,
            lastReviewMillis: current.lastReviewMillis,
            dueMillis: nowMillis ?? current.dueMillis,
            status: .active
        )
    }

    private static func clampDifficulty(_ value: Double) -> Double {
        guard value.isFinite else { return 5.0 }
        return min(maxDifficulty, max(minDifficulty, value))
    }
}

/// Default `MemorySchedulerPort` adapter backed by `Fsrs5Scheduler`.
public struct Fsrs5MemorySchedulerAdapter: MemorySchedulerPort {
    public init() {}

    public func retrievability(stabilityDays: Double, elapsedDays: Double) -> Double {
        Fsrs5Scheduler.retrievability(stabilityDays: stabilityDays, elapsedDays: elapsedDays)
    }

    public func review(
        current: FsrsCardState,
        rating: FsrsRating,
        nowMillis: Int64,
        isReinforcement: Bool
    ) -> FsrsCardState {
        Fsrs5Scheduler.review(
            current: current,
            rating: rating,
            nowMillis: nowMillis,
            isReinforcement: isReinforcement
        )
    }

    public func deferAsTooEasy(current: FsrsCardState, nowMillis: Int64) -> FsrsCardState {
        Fsrs5Scheduler.deferAsTooEasy(current: current, nowMillis: nowMillis)
    }

    public func dormancyDaysRemaining(state: FsrsCardState, nowMillis: Int64) -> Int {
        Fsrs5Scheduler.dormancyDaysRemaining(state: state, nowMillis: nowMillis)
    }

    public func shouldWakeDormant(state: FsrsCardState, nowMillis: Int64) -> Bool {
        Fsrs5Scheduler.shouldWakeDormant(state: state, nowMillis: nowMillis)
    }

    public func wakeIfDormancyExpired(state: FsrsCardState, nowMillis: Int64) -> FsrsCardState {
        Fsrs5Scheduler.wakeIfDormancyExpired(state: state, nowMillis: nowMillis)
    }
}
