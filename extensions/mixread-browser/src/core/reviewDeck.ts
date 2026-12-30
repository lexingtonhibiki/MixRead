import {
  createInitialCardState,
  DAY_MILLIS,
  isCardDueForExposure,
  retrievability,
  review,
} from './fsrs5.ts';
import {
  FsrsRating,
  type FsrsCardState,
  type ReviewDeckItem,
  type ReviewDeckState,
  type WebEncounterRecord,
} from './types.ts';

export const MIN_DECK_SIZE = 3;
export const MAX_DECK_SIZE = 5;
export const MAX_SNIPPET_LENGTH = 90;

export interface BuildReviewDeckOptions {
  targetSize?: number;
  nowMillis?: number;
  maxSnippetLength?: number;
}

export interface GradeReviewCardResult {
  deck: ReviewDeckState;
  cards: Record<string, FsrsCardState>;
}

function hashSeed(seed: string): number {
  let h = 0x811c9dc5;
  for (let i = 0; i < seed.length; i++) {
    h = Math.imul(h ^ seed.charCodeAt(i), 0x01000193) >>> 0;
  }
  return h;
}

function isAsciiWord(code: number): boolean {
  return (
    (code >= 65 && code <= 90) ||
    (code >= 97 && code <= 122) ||
    (code >= 48 && code <= 57) ||
    code === 95
  );
}

function findSpan(text: string, token: string): readonly [number, number] | null {
  const needle = token.trim();
  if (!needle) return null;
  const lt = text.toLowerCase();
  const ln = needle.toLowerCase();
  if (/^[a-z0-9 -]+$/i.test(needle)) {
    let from = 0;
    while (from <= lt.length - ln.length) {
      const idx = lt.indexOf(ln, from);
      if (idx === -1) break;
      const end = idx + ln.length;
      if (
        (idx === 0 || !isAsciiWord(text.charCodeAt(idx - 1))) &&
        (end === text.length || !isAsciiWord(text.charCodeAt(end)))
      ) {
        return [idx, end];
      }
      from = idx + 1;
    }
  }
  const idx = lt.indexOf(ln);
  return idx === -1 ? null : [idx, idx + ln.length];
}

/**
 * Builds a `<= maxLength` (default 90) char snippet with bold-ready `[highlightStart, highlightEnd)`.
 */
export function buildContextSnippet(
  sentence: string,
  target: string,
  source = '',
  maxLength = MAX_SNIPPET_LENGTH,
): { snippet: string; highlightStart: number; highlightEnd: number } {
  const cap = Math.max(10, Math.floor(maxLength));
  const norm = sentence.trim().replace(/\s+/g, ' ');
  if (!norm) {
    const w = (target.trim() || source.trim()).slice(0, cap);
    return { snippet: w, highlightStart: 0, highlightEnd: w.length };
  }

  const span = findSpan(norm, target) ?? findSpan(norm, source);
  if (norm.length <= cap) {
    return { snippet: norm, highlightStart: span ? span[0] : 0, highlightEnd: span ? span[1] : 0 };
  }
  if (!span) {
    return { snippet: `${norm.slice(0, cap - 1).trimEnd()}…`, highlightStart: 0, highlightEnd: 0 };
  }

  const [mStart, mEnd] = span;
  const mLen = mEnd - mStart;
  if (mLen >= cap) {
    return { snippet: norm.slice(mStart, mStart + cap), highlightStart: 0, highlightEnd: cap };
  }

  const mid = (mStart + mEnd) >> 1;
  let winStart = Math.max(0, mid - (cap >> 1));
  let winEnd = Math.min(norm.length, winStart + cap);
  if (winEnd - winStart < cap) winStart = Math.max(0, winEnd - cap);
  if (mStart < winStart) {
    winStart = mStart;
    winEnd = Math.min(norm.length, winStart + cap);
  }
  if (mEnd > winEnd) {
    winEnd = mEnd;
    winStart = Math.max(0, winEnd - cap);
  }

  const hasPrefix = () => winStart > 0;
  const hasSuffix = () => winEnd < norm.length;
  const maxBody = cap - (hasPrefix() ? 1 : 0) - (hasSuffix() ? 1 : 0);
  if (winEnd - winStart > maxBody) {
    const excess = winEnd - winStart - maxBody;
    const leftSlack = mStart - winStart;
    const rightSlack = winEnd - mEnd;
    let trimL = Math.min(leftSlack, excess >> 1);
    let trimR = Math.min(rightSlack, excess - trimL);
    const rem = excess - trimL - trimR;
    if (rem > 0) {
      const extraL = Math.min(leftSlack - trimL, rem);
      trimL += extraL;
      trimR += Math.min(rightSlack - trimR, rem - extraL);
    }
    winStart += trimL;
    winEnd -= trimR;
  }

  const prefix = hasPrefix() ? '…' : '';
  const suffix = hasSuffix() ? '…' : '';
  const snippet = `${prefix}${norm.slice(winStart, winEnd)}${suffix}`;
  const highlightStart = prefix.length + (mStart - winStart);
  return {
    snippet,
    highlightStart,
    highlightEnd: Math.min(snippet.length, highlightStart + mLen),
  };
}

function buildOptions(
  enc: WebEncounterRecord,
  pool: readonly string[],
): Array<{ id: string; meaning: string; isCorrect: boolean }> {
  const correct = enc.meaning.trim();
  const seen = new Set([correct.toLowerCase()]);
  const distractors: string[] = [];
  for (const raw of pool) {
    const c = raw.trim();
    const lc = c.toLowerCase();
    if (!c || seen.has(lc)) continue;
    seen.add(lc);
    distractors.push(c);
  }
  distractors.sort((a, b) => hashSeed(`${enc.wordId}:d:${a}`) - hashSeed(`${enc.wordId}:d:${b}`));

  const choices = [
    { meaning: correct, isCorrect: true },
    ...distractors.slice(0, 3).map((meaning) => ({ meaning, isCorrect: false })),
  ];
  choices.sort((a, b) => hashSeed(`${enc.wordId}:p:${a.meaning}`) - hashSeed(`${enc.wordId}:p:${b.meaning}`));
  return choices.map((c, i) => ({ id: `opt-${i}`, ...c }));
}

function dedupeEncounters(encounters: readonly WebEncounterRecord[]): WebEncounterRecord[] {
  const map = new Map<string, WebEncounterRecord>();
  for (const enc of encounters) {
    if (!enc.wordId?.trim() || !enc.target?.trim() || !enc.meaning?.trim()) continue;
    const prev = map.get(enc.wordId);
    if (!prev) {
      map.set(enc.wordId, { ...enc, encounterCount: Math.max(1, enc.encounterCount ?? 1), tapped: Boolean(enc.tapped) });
      continue;
    }
    const newer = enc.seenAtMillis >= prev.seenAtMillis;
    const pick = newer ? enc : prev;
    const other = newer ? prev : enc;
    map.set(enc.wordId, {
      ...pick,
      sentence: pick.sentence.trim() || other.sentence,
      url: pick.url || other.url,
      title: pick.title || other.title,
      reading: pick.reading ?? other.reading,
      pos: pick.pos ?? other.pos,
      seenAtMillis: Math.max(prev.seenAtMillis, enc.seenAtMillis),
      tapped: Boolean(prev.tapped || enc.tapped),
      encounterCount: Math.max(prev.encounterCount ?? 1, enc.encounterCount ?? 1),
    });
  }
  return Array.from(map.values());
}

function priorityScore(enc: WebEncounterRecord, card: FsrsCardState | undefined, now: number): number {
  let score = 0;
  if (card) {
    if (card.dueMillis > 0 && card.dueMillis <= now) {
      const elapsed = card.lastReviewMillis > 0 ? Math.max(0, (now - card.lastReviewMillis) / DAY_MILLIS) : 0;
      score += 1000 + Math.round((1 - retrievability(card.stabilityDays, elapsed)) * 200);
    } else if (card.reps === 0) {
      score += 150;
    }
    score += Math.min(360, card.lapses * 120);
  } else {
    score += 150;
  }
  if (enc.tapped) score += 400;
  return score + Math.min(300, Math.max(1, enc.encounterCount ?? 1) * 40);
}

/**
 * Builds a 3-5 item webpage review deck prioritizing due, tapped, and frequent words,
 * excluding dormant/excluded words via `fsrs5.ts`.
 */
export function buildReviewDeck(
  encounters: readonly WebEncounterRecord[],
  cards: Readonly<Record<string, FsrsCardState>>,
  allMeanings: readonly string[],
  opts: BuildReviewDeckOptions = {},
): ReviewDeckState {
  const now = opts.nowMillis ?? Date.now();
  const maxSnippet = opts.maxSnippetLength ?? MAX_SNIPPET_LENGTH;
  const size = Math.max(MIN_DECK_SIZE, Math.min(MAX_DECK_SIZE, Math.round(opts.targetSize ?? MAX_DECK_SIZE)));

  const unique = dedupeEncounters(encounters);
  const ranked = unique
    .filter((e) => isCardDueForExposure(cards[e.wordId], now))
    .sort((a, b) => {
      const d = priorityScore(b, cards[b.wordId], now) - priorityScore(a, cards[a.wordId], now);
      return d || b.seenAtMillis - a.seenAtMillis || a.wordId.localeCompare(b.wordId);
    })
    .slice(0, size);

  const pool = [...allMeanings, ...unique.map((e) => e.meaning)];
  const items: ReviewDeckItem[] = ranked.map((enc, i) => {
    const c = cards[enc.wordId];
    return {
      attemptId: `${enc.wordId}:p:${i}`,
      wordId: enc.wordId,
      target: enc.target,
      source: enc.source,
      meaning: enc.meaning,
      reading: enc.reading,
      ...buildContextSnippet(enc.sentence, enc.target, enc.source, maxSnippet),
      url: enc.url,
      title: enc.title,
      isReinforcement: false,
      familiar: Boolean(c && c.reps >= 2 && c.stabilityDays >= 7 && c.lapses === 0),
      options: buildOptions(enc, pool),
    };
  });

  return {
    items,
    currentIndex: 0,
    reinforcedWordIds: [],
    answeredCount: 0,
    correctCount: 0,
    skipped: false,
    completed: items.length === 0,
    createdAtMillis: now,
  };
}

/**
 * Grades a card enforcing `reinforcement_queue_bounded` (`+1` cap/word) and
 * `reinforcement_never_upgrades_mastery` via `fsrs5.ts`.
 */
export function gradeReviewCard(
  deck: ReviewDeckState,
  cards: Readonly<Record<string, FsrsCardState>>,
  attemptId: string,
  wordId: string,
  known: boolean,
  isReinforcement: boolean,
  nowMillis = Date.now(),
): GradeReviewCardResult {
  const nextCards: Record<string, FsrsCardState> = { ...cards };
  if (deck.completed || deck.skipped || !deck.items.length) {
    return {
      deck: { ...deck, items: [...deck.items], reinforcedWordIds: [...deck.reinforcedWordIds] },
      cards: nextCards,
    };
  }

  let idx = deck.items.findIndex((it) => it.attemptId === attemptId);
  if (idx === -1 && deck.items[deck.currentIndex]?.wordId === wordId) idx = deck.currentIndex;

  const item = idx >= 0 ? deck.items[idx] : undefined;
  const effectiveId = item?.wordId ?? wordId;
  const effectiveReinf = Boolean(isReinforcement || item?.isReinforcement);
  const rating = known ? FsrsRating.GOOD : FsrsRating.AGAIN;

  const prevCard = cards[effectiveId];
  if (effectiveReinf) {
    if (prevCard) nextCards[effectiveId] = review(prevCard, rating, nowMillis, true);
  } else {
    nextCards[effectiveId] = review(prevCard ?? createInitialCardState(), rating, nowMillis, false);
  }

  const nextItems = [...deck.items];
  const nextReinfIds = [...deck.reinforcedWordIds];
  const primaryCount = deck.items.reduce((n, it) => n + (it.isReinforcement ? 0 : 1), 0);

  if (
    !known &&
    !effectiveReinf &&
    item &&
    !nextReinfIds.includes(effectiveId) &&
    nextReinfIds.length < primaryCount
  ) {
    nextItems.push({ ...item, attemptId: `${effectiveId}:reinf:${nextItems.length}`, isReinforcement: true });
    nextReinfIds.push(effectiveId);
  }

  const nextIndex = Math.min(idx >= 0 ? Math.max(deck.currentIndex + 1, idx + 1) : deck.currentIndex + 1, nextItems.length);
  return {
    deck: {
      ...deck,
      items: nextItems,
      currentIndex: nextIndex,
      reinforcedWordIds: nextReinfIds,
      answeredCount: deck.answeredCount + 1,
      correctCount: deck.correctCount + (known ? 1 : 0),
      completed: nextIndex >= nextItems.length,
    },
    cards: nextCards,
  };
}

/**
 * Zero-penalty skip (`ReviewSessionFsm.lean` `skip_zero_penalty`): leaves FSRS cards untouched.
 */
export function skipReviewDeck(deck: ReviewDeckState): ReviewDeckState {
  return {
    ...deck,
    items: [...deck.items],
    reinforcedWordIds: [...deck.reinforcedWordIds],
    skipped: true,
  };
}
