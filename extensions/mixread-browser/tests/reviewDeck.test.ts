import { afterEach, describe, expect, it } from 'vitest';
import {
  buildContextSnippet,
  buildReviewDeck,
  gradeReviewCard,
  MAX_SNIPPET_LENGTH,
  skipReviewDeck,
} from '../src/core/reviewDeck.ts';
import {
  createInitialCardState,
  DAY_MILLIS,
  deferAsTooEasy,
  review,
  setVisibility,
} from '../src/core/fsrs5.ts';
import { handleRuntimeRequest, MAX_ENCOUNTERS } from '../src/background/index.ts';
import {
  FsrsRating,
  STORAGE_KEYS,
  type FsrsCardState,
  type ReviewDeckState,
  type WebEncounterRecord,
} from '../src/core/types.ts';

const NOW = 1_760_000_000_000;

function makeEncounter(
  id: string,
  target: string,
  meaning: string,
  overrides: Partial<WebEncounterRecord> = {},
): WebEncounterRecord {
  return {
    wordId: id,
    target,
    source: meaning,
    meaning,
    reading: '/test/',
    pos: 'n.',
    sentence: `Engineers often study ${target} in modern distributed architectures.`,
    url: 'https://docs.example.com/guide',
    title: 'Distributed Guide',
    seenAtMillis: NOW - 10_000,
    tapped: false,
    encounterCount: 1,
    ...overrides,
  };
}

const MEANING_POOL = [
  '延迟',
  '幂等的',
  '背压',
  '资源争用',
  '吞吐量',
  '权衡取舍',
  '可观测性',
  '韧性',
  '履约交付',
  '实证分析',
];

describe('reviewDeck (FSRS-5 webpage review deck & ReviewSessionFsm invariants)', () => {
  afterEach(() => {
    delete (globalThis as Record<string, unknown>).chrome;
  });

  it('prioritizes due cards, tapped words, and high-encounter words while respecting target size 3-5', () => {
    const encounters: WebEncounterRecord[] = [
      makeEncounter('w:future', 'future', '未来词', { encounterCount: 1, seenAtMillis: NOW - 1000 }),
      makeEncounter('w:plain', 'plain', '普通词', { encounterCount: 1, seenAtMillis: NOW - 2000 }),
      makeEncounter('w:frequent', 'frequent', '高频词', { encounterCount: 6, seenAtMillis: NOW - 3000 }),
      makeEncounter('w:tapped', 'tapped', '点击词', { tapped: true, encounterCount: 1, seenAtMillis: NOW - 4000 }),
      makeEncounter('w:due', 'overdue', '到期词', { encounterCount: 1, seenAtMillis: NOW - 5000 }),
      makeEncounter('w:extra', 'extra', '多余词', { encounterCount: 1, seenAtMillis: NOW - 6000 }),
    ];

    const dueCard = review(createInitialCardState(), FsrsRating.GOOD, NOW - 10 * DAY_MILLIS);
    const futureCard = review(createInitialCardState(), FsrsRating.EASY, NOW - 1000);
    const cards: Record<string, FsrsCardState> = {
      'w:due': dueCard,
      'w:future': futureCard,
    };

    const deck = buildReviewDeck(encounters, cards, MEANING_POOL, {
      targetSize: 4,
      nowMillis: NOW,
    });

    expect(deck.items).toHaveLength(4);
    expect(deck.items[0]!.wordId).toBe('w:due');
    expect(deck.items[1]!.wordId).toBe('w:tapped');
    expect(deck.items[2]!.wordId).toBe('w:frequent');
    expect(deck.skipped).toBe(false);
    expect(deck.completed).toBe(false);

    // Every item has 4 distinct options with exactly one correct choice
    for (const item of deck.items) {
      expect(item.options).toHaveLength(4);
      const uniqueMeanings = new Set(item.options.map((o) => o.meaning));
      expect(uniqueMeanings.size).toBe(4);
      const correctOpts = item.options.filter((o) => o.isCorrect);
      expect(correctOpts).toHaveLength(1);
      expect(correctOpts[0]!.meaning).toBe(item.meaning);
    }

    // Target size clamps into [3, 5]
    const clampedLarge = buildReviewDeck(encounters, cards, MEANING_POOL, {
      targetSize: 99,
      nowMillis: NOW,
    });
    expect(clampedLarge.items).toHaveLength(5);

    const clampedSmall = buildReviewDeck(encounters, cards, MEANING_POOL, {
      targetSize: 1,
      nowMillis: NOW,
    });
    expect(clampedSmall.items).toHaveLength(3);

    // Graceful handling when meaning pool has fewer than 4 distinct meanings
    const tinyDeck = buildReviewDeck(encounters.slice(0, 2), {}, [], { targetSize: 3, nowMillis: NOW });
    expect(tinyDeck.items).toHaveLength(2);
    expect(tinyDeck.items[0]!.options).toHaveLength(2);
    expect(new Set(tinyDeck.items[0]!.options.map((o) => o.meaning)).size).toBe(2);
  });

  it('creates <= 90-char snippets with exact bold-ready highlight spans', () => {
    const longSentence =
      'In large-scale cloud native microservices, carefully designed backpressure propagation mechanisms prevent cascading memory exhaustion across upstream producers and downstream consumers under sudden traffic spikes.';

    const snip = buildContextSnippet(longSentence, 'backpressure', '背压');
    expect(snip.snippet.length).toBeLessThanOrEqual(MAX_SNIPPET_LENGTH);
    expect(snip.highlightStart).toBeGreaterThanOrEqual(0);
    expect(snip.highlightEnd).toBeGreaterThan(snip.highlightStart);
    expect(snip.highlightEnd).toBeLessThanOrEqual(snip.snippet.length);
    expect(snip.snippet.slice(snip.highlightStart, snip.highlightEnd)).toBe('backpressure');

    // Also works when target appears at the very end of a long sentence
    const tailSentence = `${'A'.repeat(120)} causes severe contention`;
    const tailSnip = buildContextSnippet(tailSentence, 'contention', '争用');
    expect(tailSnip.snippet.length).toBeLessThanOrEqual(MAX_SNIPPET_LENGTH);
    expect(tailSnip.snippet.slice(tailSnip.highlightStart, tailSnip.highlightEnd)).toBe('contention');

    // Falls back to Chinese source when Mode A sentence preserves original Chinese
    const zhSentence = '系统通过合理的背压控制机制避免上游流量压垮下游节点。';
    const zhSnip = buildContextSnippet(zhSentence, 'backpressure', '背压');
    expect(zhSnip.snippet.length).toBeLessThanOrEqual(MAX_SNIPPET_LENGTH);
    expect(zhSnip.snippet.slice(zhSnip.highlightStart, zhSnip.highlightEnd)).toBe('背压');
  });

  it('enforces bounded +1 reinforcement queue (<= 2 * initialSize) and FSRS-5 invariance on reinforcement', () => {
    const encounters = [
      makeEncounter('w:1', 'latency', '延迟'),
      makeEncounter('w:2', 'idempotent', '幂等的'),
      makeEncounter('w:3', 'backpressure', '背压'),
    ];
    let cards: Record<string, FsrsCardState> = {};
    let deck = buildReviewDeck(encounters, cards, MEANING_POOL, {
      targetSize: 3,
      nowMillis: NOW,
    });
    const initialSize = deck.items.length;
    expect(initialSize).toBe(3);

    // Miss card 1 (primary) -> mutates FSRS card (lapses = 1) AND appends +1 reinforcement at tail
    const item0 = deck.items[0]!;
    const step1 = gradeReviewCard(deck, cards, item0.attemptId, item0.wordId, false, false, NOW);
    deck = step1.deck;
    cards = step1.cards;

    expect(deck.items).toHaveLength(initialSize + 1);
    expect(deck.reinforcedWordIds).toEqual([item0.wordId]);
    const reinfItem = deck.items[deck.items.length - 1]!;
    expect(reinfItem.wordId).toBe(item0.wordId);
    expect(reinfItem.isReinforcement).toBe(true);
    const cardAfterPrimaryMiss = structuredClone(cards[item0.wordId]!);
    expect(cardAfterPrimaryMiss.lapses).toBe(1);
    expect(cardAfterPrimaryMiss.reps).toBe(1);

    // Hit card 2 & card 3 (primary)
    const item1 = deck.items[1]!;
    const step2 = gradeReviewCard(deck, cards, item1.attemptId, item1.wordId, true, false, NOW + 1000);
    deck = step2.deck;
    cards = step2.cards;

    const item2 = deck.items[2]!;
    const step3 = gradeReviewCard(deck, cards, item2.attemptId, item2.wordId, true, false, NOW + 2000);
    deck = step3.deck;
    cards = step3.cards;
    expect(deck.completed).toBe(false);
    expect(deck.currentIndex).toBe(3);

    // Miss the reinforcement item -> MUST NOT append another item AND MUST NOT alter FSRS card!
    const step4 = gradeReviewCard(
      deck,
      cards,
      reinfItem.attemptId,
      reinfItem.wordId,
      false,
      true,
      NOW + 3000,
    );
    expect(step4.deck.items).toHaveLength(initialSize + 1);
    expect(step4.deck.items.length).toBeLessThanOrEqual(2 * initialSize);
    expect(step4.deck.completed).toBe(true);
    expect(step4.cards[item0.wordId]).toEqual(cardAfterPrimaryMiss);

    // Also verify reinforcement with `known: true` NEVER upgrades mastery either!
    const step4Known = gradeReviewCard(
      deck,
      cards,
      reinfItem.attemptId,
      reinfItem.wordId,
      true,
      true,
      NOW + 3000,
    );
    expect(step4Known.cards[item0.wordId]).toEqual(cardAfterPrimaryMiss);
  });

  it('enforces zero-penalty skip (skip_zero_penalty) leaving FSRS cards untouched', () => {
    const encounters = [
      makeEncounter('w:1', 'latency', '延迟'),
      makeEncounter('w:2', 'idempotent', '幂等的'),
      makeEncounter('w:3', 'backpressure', '背压'),
    ];
    const cards: Record<string, FsrsCardState> = {
      'w:1': review(createInitialCardState(), FsrsRating.GOOD, NOW - 2 * DAY_MILLIS),
    };
    const cardsSnapshot = structuredClone(cards);
    const deck = buildReviewDeck(encounters, cards, MEANING_POOL, {
      targetSize: 3,
      nowMillis: NOW,
    });

    const skipped = skipReviewDeck(deck);
    expect(skipped.skipped).toBe(true);
    expect(skipped.completed).toBe(false);
    expect(cards).toEqual(cardsSnapshot);
  });

  it('excludes unexpired DORMANT, FLOOR_EXCLUDED, and USER_SUPPRESSED words, and wakes expired DORMANT words', () => {
    const encounters = [
      makeEncounter('w:active', 'latency', '延迟'),
      makeEncounter('w:dormant-fresh', 'idempotent', '幂等的'),
      makeEncounter('w:dormant-expired', 'backpressure', '背压'),
      makeEncounter('w:floor', 'silence', '沉默'),
      makeEncounter('w:suppressed', 'whisper', '低语'),
    ];

    const freshDormant = deferAsTooEasy(createInitialCardState(), NOW - 5 * DAY_MILLIS);
    const expiredDormant = deferAsTooEasy(createInitialCardState(), NOW - 400 * DAY_MILLIS);
    const cards: Record<string, FsrsCardState> = {
      'w:dormant-fresh': freshDormant,
      'w:dormant-expired': expiredDormant,
      'w:floor': setVisibility(createInitialCardState(), 'FLOOR_EXCLUDED'),
      'w:suppressed': setVisibility(createInitialCardState(), 'USER_SUPPRESSED'),
    };

    const deck = buildReviewDeck(encounters, cards, MEANING_POOL, {
      targetSize: 5,
      nowMillis: NOW,
    });
    const ids = deck.items.map((i) => i.wordId);
    expect(ids).toContain('w:active');
    expect(ids).toContain('w:dormant-expired');
    expect(ids).not.toContain('w:dormant-fresh');
    expect(ids).not.toContain('w:floor');
    expect(ids).not.toContain('w:suppressed');
  });

  it('wires RECORD_ENCOUNTER (200 cap & dedup), GET_REVIEW_DECK, GRADE_REVIEW_CARD, and SKIP_REVIEW_DECK in background', async () => {
    const memStore: Record<string, unknown> = {};
    (globalThis as Record<string, unknown>).chrome = {
      storage: {
        local: {
          get: async (key?: string) => (key ? { [key]: memStore[key] } : { ...memStore }),
          set: async (items: Record<string, unknown>) => Object.assign(memStore, items),
        },
      },
    };

    // Record same word twice -> deduplicated, encounterCount increments, tapped OR-merged
    await handleRuntimeRequest({
      type: 'RECORD_ENCOUNTER',
      encounter: {
        wordId: 'tech:latency',
        target: 'latency',
        source: '延迟',
        meaning: '延迟',
        sentence: 'Tail latency matters.',
        url: 'https://a.dev',
        title: 'A',
        seenAtMillis: NOW - 5000,
        tapped: false,
      },
    });
    const secondRec = await handleRuntimeRequest({
      type: 'RECORD_ENCOUNTER',
      encounter: {
        wordId: 'tech:latency',
        target: 'latency',
        source: '延迟',
        meaning: '延迟',
        sentence: 'Tail latency matters in production.',
        url: 'https://a.dev',
        title: 'A',
        seenAtMillis: NOW - 1000,
        tapped: true,
      },
    });
    expect(secondRec.ok).toBe(true);
    const merged = secondRec.data as WebEncounterRecord;
    expect(merged.encounterCount).toBe(2);
    expect(merged.tapped).toBe(true);

    // Add 2 more encounters for a 3-card deck
    for (const [id, target, meaning] of [
      ['tech:idempotent', 'idempotent', '幂等的'],
      ['tech:backpressure', 'backpressure', '背压'],
    ] as const) {
      await handleRuntimeRequest({
        type: 'RECORD_ENCOUNTER',
        encounter: {
          wordId: id,
          target,
          source: meaning,
          meaning,
          sentence: `Using ${target} stabilizes traffic.`,
          url: 'https://a.dev',
          title: 'A',
          seenAtMillis: NOW,
        },
      });
    }

    const deckRes = await handleRuntimeRequest({ type: 'GET_REVIEW_DECK', targetSize: 3 });
    expect(deckRes.ok).toBe(true);
    const deck = deckRes.data as ReviewDeckState;
    expect(deck.items).toHaveLength(3);

    // Grade first card as missed -> creates +1 reinforcement & persists FSRS card
    const first = deck.items[0]!;
    const gradeRes = await handleRuntimeRequest({
      type: 'GRADE_REVIEW_CARD',
      attemptId: first.attemptId,
      wordId: first.wordId,
      known: false,
      isReinforcement: false,
    });
    expect(gradeRes.ok).toBe(true);
    const graded = gradeRes.data as { deck: ReviewDeckState; card: FsrsCardState };
    expect(graded.deck.items).toHaveLength(4);
    expect(graded.card.lapses).toBe(1);

    // Skip deck -> cards in storage remain strictly unchanged
    const cardsBeforeSkip = structuredClone(memStore[STORAGE_KEYS.CARDS]);
    const skipRes = await handleRuntimeRequest({ type: 'SKIP_REVIEW_DECK' });
    expect(skipRes.ok).toBe(true);
    expect((skipRes.data as ReviewDeckState).skipped).toBe(true);
    expect(memStore[STORAGE_KEYS.CARDS]).toEqual(cardsBeforeSkip);

    // Verify encounter list cap at MAX_ENCOUNTERS (200)
    for (let i = 0; i < 210; i++) {
      await handleRuntimeRequest({
        type: 'RECORD_ENCOUNTER',
        encounter: {
          wordId: `bulk:${i}`,
          target: `word${i}`,
          source: `词${i}`,
          meaning: `释义${i}`,
          sentence: `Sample word${i} sentence.`,
          url: 'https://a.dev',
          title: 'Bulk',
          seenAtMillis: NOW + i,
        },
      });
    }
    const encRes = await handleRuntimeRequest({ type: 'GET_ENCOUNTERS' });
    expect(encRes.ok).toBe(true);
    expect((encRes.data as WebEncounterRecord[]).length).toBe(MAX_ENCOUNTERS);
  });
});
