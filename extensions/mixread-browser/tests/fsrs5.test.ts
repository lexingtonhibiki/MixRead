import { describe, expect, it } from 'vitest';
import {
  createInitialCardState,
  DAY_MILLIS,
  deferAsTooEasy,
  dormancyDaysRemaining,
  FSRS5_DECAY,
  FSRS5_FACTOR,
  isCardDueForExposure,
  MAX_EASY_DORMANCY_DAYS,
  MIN_EASY_DORMANCY_DAYS,
  restoreActive,
  retrievability,
  review,
  setVisibility,
} from '../src/core/fsrs5.ts';
import { FsrsRating } from '../src/core/types.ts';

describe('FSRS-5 Memory Scheduler invariants', () => {
  const BASE_NOW = 1_750_000_000_000;

  it('matches exact FSRS-5 power-law forgetting curve R(t, S) = (1 + (19/81) * t / S)^(-0.5)', () => {
    expect(FSRS5_FACTOR).toBeCloseTo(19 / 81, 12);
    expect(FSRS5_DECAY).toBe(-0.5);

    // At t = 0, R = 1.0
    expect(retrievability(10, 0)).toBe(1.0);
    // At t = S, R(S, S) = (100/81)^(-0.5) = 0.90 exactly
    expect(retrievability(5, 5)).toBeCloseTo(0.9, 12);
    expect(retrievability(30, 30)).toBeCloseTo(0.9, 12);

    // General point check
    const expected = Math.pow(1 + (19 / 81) * (14 / 7), -0.5);
    expect(retrievability(7, 14)).toBeCloseTo(expected, 12);
  });

  it('proves retrievability_monotone_decreasing across elapsed time', () => {
    for (const s of [0.5, 3.2, 15.6, 90]) {
      let prev = retrievability(s, 0);
      for (const t of [0.5, 1, 3, 7, 14, 30, 90, 365]) {
        const cur = retrievability(s, t);
        expect(cur).toBeLessThan(prev);
        expect(cur).toBeGreaterThan(0);
        prev = cur;
      }
    }
  });

  it('enforces easy_defer_finite_dormancy strictly within [30, 365] days', () => {
    // Fresh card
    const fresh = createInitialCardState();
    const d1 = deferAsTooEasy(fresh, BASE_NOW);
    expect(d1.status).toBe('DORMANT');
    const days1 = dormancyDaysRemaining(d1, BASE_NOW);
    expect(days1).toBeGreaterThanOrEqual(MIN_EASY_DORMANCY_DAYS);
    expect(days1).toBeLessThanOrEqual(MAX_EASY_DORMANCY_DAYS);
    expect(isCardDueForExposure(d1, BASE_NOW + 10 * DAY_MILLIS)).toBe(false);
    // Expires naturally when dueMillis arrives (never permanently deleted!)
    expect(isCardDueForExposure(d1, d1.dueMillis)).toBe(true);

    // Mature card with very high stability still clamps <= 365d
    const mature = {
      ...createInitialCardState(),
      stabilityDays: 500,
      reps: 25,
    };
    const d2 = deferAsTooEasy(mature, BASE_NOW);
    expect(d2.status).toBe('DORMANT');
    const days2 = dormancyDaysRemaining(d2, BASE_NOW);
    expect(days2).toBe(MAX_EASY_DORMANCY_DAYS);
    expect(days2).toBeLessThanOrEqual(365);
  });

  it('enforces reinforcement_never_upgrades_mastery when isReinforcement = true', () => {
    const initial = review(createInitialCardState(), FsrsRating.AGAIN, BASE_NOW);
    const later = BASE_NOW + 5 * DAY_MILLIS;

    for (const rating of [FsrsRating.AGAIN, FsrsRating.HARD, FsrsRating.GOOD, FsrsRating.EASY]) {
      const result = review(initial, rating, later, true);
      expect(result).toBe(initial);
      expect(result.stabilityDays).toBe(initial.stabilityDays);
      expect(result.difficulty).toBe(initial.difficulty);
      expect(result.reps).toBe(initial.reps);
      expect(result.lapses).toBe(initial.lapses);
    }
  });

  it('enforces floor_exclusion_reversible without losing memory stats', () => {
    const trained = review(
      review(createInitialCardState(), FsrsRating.GOOD, BASE_NOW),
      FsrsRating.EASY,
      BASE_NOW + 4 * DAY_MILLIS,
    );
    const excluded = setVisibility(trained, 'FLOOR_EXCLUDED');
    expect(excluded.status).toBe('FLOOR_EXCLUDED');
    expect(isCardDueForExposure(excluded, BASE_NOW + 5 * DAY_MILLIS)).toBe(false);

    const restored = restoreActive(excluded);
    expect(restored.status).toBe('ACTIVE');
    expect(restored.stabilityDays).toBe(trained.stabilityDays);
    expect(restored.difficulty).toBe(trained.difficulty);
    expect(restored.reps).toBe(trained.reps);
    expect(restored.lapses).toBe(trained.lapses);
  });

  it('grows stability on GOOD/EASY and penalizes on AGAIN while clamping difficulty in [1, 10]', () => {
    let card = review(createInitialCardState(), FsrsRating.GOOD, BASE_NOW);
    expect(card.stabilityDays).toBeCloseTo(3.2, 5);
    expect(card.reps).toBe(1);

    const afterGood = review(card, FsrsRating.GOOD, BASE_NOW + 3 * DAY_MILLIS);
    expect(afterGood.stabilityDays).toBeGreaterThan(card.stabilityDays);
    expect(afterGood.difficulty).toBeGreaterThanOrEqual(1.0);
    expect(afterGood.difficulty).toBeLessThanOrEqual(10.0);

    const afterAgain = review(afterGood, FsrsRating.AGAIN, BASE_NOW + 10 * DAY_MILLIS);
    expect(afterAgain.stabilityDays).toBeLessThan(afterGood.stabilityDays);
    expect(afterAgain.lapses).toBe(afterGood.lapses + 1);
  });
});
