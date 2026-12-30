import {
  FsrsRating,
  type FsrsCardState,
  type FsrsRatingValue,
  type WordVisibilityStatus,
} from './types.ts';

/**
 * Pure FSRS-5 memory scheduler mirroring MixRead v3 Lean 4 formal proofs
 * (`FsrsMemory.lean`) and Kotlin `Fsrs5Scheduler.kt`:
 *
 * - Power-law forgetting curve: `R(t, S) = (1 + (19/81) * t / S)^(-0.5)`
 * - `retrievability_monotone_decreasing`: strictly decreasing in elapsed time `t` for `S > 0`
 * - `easy_defer_finite_dormancy`: `deferAsTooEasy` clamps dormancy strictly to `[30, 365]` days
 * - `reinforcement_never_upgrades_mastery`: `review(..., isReinforcement = true)` returns `current` unchanged
 * - `floor_exclusion_reversible`: toggling visibility preserves `stabilityDays`, `difficulty`, `reps`, `lapses`
 */
export const DAY_MILLIS = 86_400_000;
export const MIN_EASY_DORMANCY_DAYS = 30;
export const MAX_EASY_DORMANCY_DAYS = 365;
export const RETRIEVABILITY_TARGET = 0.90;
export const FSRS5_DECAY = -0.5;
export const FSRS5_FACTOR = 19 / 81;

const INITIAL_STABILITY: Record<FsrsRatingValue, number> = {
  [FsrsRating.AGAIN]: 0.4,
  [FsrsRating.HARD]: 1.6,
  [FsrsRating.GOOD]: 3.2,
  [FsrsRating.EASY]: 15.6,
};

const MIN_DIFFICULTY = 1.0;
const MAX_DIFFICULTY = 10.0;
const MIN_STABILITY = 0.1;
const MAX_STABILITY = 3650.0;

function clamp(value: number, min: number, max: number): number {
  if (!Number.isFinite(value)) return min;
  return Math.max(min, Math.min(max, value));
}

export function createInitialCardState(): FsrsCardState {
  return {
    stabilityDays: 0,
    difficulty: 5.0,
    reps: 0,
    lapses: 0,
    lastReviewMillis: 0,
    dueMillis: 0,
    status: 'ACTIVE',
  };
}

/**
 * Exact FSRS-5 power-law forgetting curve:
 * `R(t, S) = (1 + (19/81) * t / S)^(-0.5)`
 *
 * Notice that at `t = S`, `R(S, S) = (100/81)^(-0.5) = 0.90`.
 */
export function retrievability(stabilityDays: number, elapsedDays: number): number {
  if (elapsedDays <= 0) return 1.0;
  if (stabilityDays <= 0) return 0.0;
  return Math.pow(1 + (FSRS5_FACTOR * elapsedDays) / stabilityDays, FSRS5_DECAY);
}

/**
 * Computes interval in days for target retrievability `R_target` (default 0.90).
 * For `R_target = 0.90`, `I(S) = S`.
 */
export function nextIntervalDays(
  stabilityDays: number,
  targetRetrievability = RETRIEVABILITY_TARGET,
): number {
  const safeS = Math.max(MIN_STABILITY, stabilityDays);
  const safeR = clamp(targetRetrievability, 0.5, 0.99);
  const factorScale = (Math.pow(safeR, 1 / FSRS5_DECAY) - 1) / FSRS5_FACTOR;
  return Math.max(0.25, safeS * factorScale);
}

/**
 * Schedules the next FSRS-5 card state after a graded encounter.
 *
 * Formal invariant (`reinforcement_never_upgrades_mastery`):
 * when `isReinforcement === true`, returns `current` strictly unchanged.
 */
export function review(
  current: FsrsCardState,
  rating: FsrsRatingValue,
  nowMillis: number,
  isReinforcement = false,
): FsrsCardState {
  if (isReinforcement) {
    return current;
  }

  const isFirstReview = current.reps === 0 || current.stabilityDays <= 0;

  if (isFirstReview) {
    const initS = INITIAL_STABILITY[rating];
    const initD = clamp(5.0 - (rating - 3) * 0.9, MIN_DIFFICULTY, MAX_DIFFICULTY);
    const interval = nextIntervalDays(initS);
    return {
      stabilityDays: initS,
      difficulty: initD,
      reps: 1,
      lapses: rating === FsrsRating.AGAIN ? current.lapses + 1 : current.lapses,
      lastReviewMillis: nowMillis,
      dueMillis: nowMillis + Math.round(interval * DAY_MILLIS),
      status: 'ACTIVE',
    };
  }

  const elapsedDays =
    current.lastReviewMillis > 0
      ? Math.max(0, (nowMillis - current.lastReviewMillis) / DAY_MILLIS)
      : 0;
  const r = retrievability(current.stabilityDays, elapsedDays);

  // Mean-reverting FSRS-5 difficulty update clamped to [1.0, 10.0]
  const deltaD = -0.65 * (rating - 3);
  const rawD = current.difficulty + deltaD;
  const nextD = clamp(0.95 * rawD + 0.05 * 5.0, MIN_DIFFICULTY, MAX_DIFFICULTY);

  let nextS: number;
  let nextLapses = current.lapses;

  if (rating === FsrsRating.AGAIN) {
    nextLapses += 1;
    // Lapse resets stability to a fraction of prior stability scaled by difficulty & retrievability
    const forgetFactor = 0.25 * Math.pow(nextD, -0.25) * Math.pow(current.stabilityDays + 1, 0.2) * Math.exp(0.4 * (1 - r));
    nextS = clamp(Math.min(current.stabilityDays * 0.5, Math.max(0.4, forgetFactor)), MIN_STABILITY, MAX_STABILITY);
  } else {
    const hardPenalty = rating === FsrsRating.HARD ? 0.65 : 1.0;
    const easyBonus = rating === FsrsRating.EASY ? 1.45 : 1.0;
    const difficultyTerm = 11 - nextD;
    const stabilityDecay = Math.pow(current.stabilityDays, -0.15);
    const retrievabilityGain = Math.exp(0.85 * (1 - r)) - 1;
    const growth = 1 + 0.45 * difficultyTerm * stabilityDecay * Math.max(0.25, retrievabilityGain) * hardPenalty * easyBonus;
    nextS = clamp(current.stabilityDays * Math.max(1.05, growth), MIN_STABILITY, MAX_STABILITY);
  }

  const interval = nextIntervalDays(nextS);
  return {
    stabilityDays: nextS,
    difficulty: nextD,
    reps: current.reps + 1,
    lapses: nextLapses,
    lastReviewMillis: nowMillis,
    dueMillis: nowMillis + Math.round(interval * DAY_MILLIS),
    status: 'ACTIVE',
  };
}

/**
 * Handles the inline `"太简单 · 暂缓复现"` action.
 *
 * Formal invariant (`easy_defer_finite_dormancy`):
 * places the word into finite `DORMANT` status with dormancy strictly in
 * `[MIN_EASY_DORMANCY_DAYS, MAX_EASY_DORMANCY_DAYS]` (`30..365` days) — never permanent deletion.
 */
export function deferAsTooEasy(current: FsrsCardState, nowMillis: number): FsrsCardState {
  // Smoothly grows from ~45 days on first defer up to 365 days on repeatedly-easy mature cards
  const priorBaseline =
    current.stabilityDays > 0
      ? Math.round(current.stabilityDays * 2.2 + current.reps * 12)
      : 45;
  const clampedDays = clamp(
    Math.max(45, priorBaseline),
    MIN_EASY_DORMANCY_DAYS,
    MAX_EASY_DORMANCY_DAYS,
  );

  return {
    stabilityDays: Math.max(current.stabilityDays, clampedDays),
    difficulty: clamp(current.difficulty - 0.8, MIN_DIFFICULTY, MAX_DIFFICULTY),
    reps: current.reps + 1,
    lapses: current.lapses,
    lastReviewMillis: nowMillis,
    dueMillis: nowMillis + clampedDays * DAY_MILLIS,
    status: 'DORMANT',
  };
}

/**
 * Returns remaining dormancy days (`>= 1` while dormant & not yet expired, `0` otherwise).
 */
export function dormancyDaysRemaining(state: FsrsCardState, nowMillis: number): number {
  if (state.status !== 'DORMANT') return 0;
  const remainingMillis = state.dueMillis - nowMillis;
  if (remainingMillis <= 0) return 0;
  return Math.max(1, Math.ceil(remainingMillis / DAY_MILLIS));
}

/**
 * Reversible visibility transition (`floor_exclusion_reversible`):
 * preserves `stabilityDays`, `difficulty`, `reps`, and `lapses`.
 */
export function setVisibility(
  state: FsrsCardState,
  status: WordVisibilityStatus,
): FsrsCardState {
  return {
    ...state,
    status,
  };
}

export function restoreActive(state: FsrsCardState): FsrsCardState {
  return setVisibility(state, 'ACTIVE');
}

/**
 * Determines whether a word is currently eligible for inline reading exposure.
 * Expired `DORMANT` cards naturally resurface for lightweight re-checking.
 */
export function isCardDueForExposure(
  state: FsrsCardState | undefined,
  nowMillis: number,
): boolean {
  if (!state) return true;
  if (state.status === 'FLOOR_EXCLUDED' || state.status === 'USER_SUPPRESSED') {
    return false;
  }
  if (state.status === 'DORMANT') {
    return nowMillis >= state.dueMillis;
  }
  return true;
}

export const Fsrs5Scheduler = {
  DAY_MILLIS,
  MIN_EASY_DORMANCY_DAYS,
  MAX_EASY_DORMANCY_DAYS,
  RETRIEVABILITY_TARGET,
  FSRS5_DECAY,
  FSRS5_FACTOR,
  createInitialCardState,
  retrievability,
  nextIntervalDays,
  review,
  deferAsTooEasy,
  dormancyDaysRemaining,
  setVisibility,
  restoreActive,
  isCardDueForExposure,
} as const;
