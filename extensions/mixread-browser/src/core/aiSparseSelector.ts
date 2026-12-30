import type { AiSparseCandidate, DomainFocus, ProtectedSpan } from './types.ts';

/** Max viewport paragraphs dispatched per AI sparse batch. */
export const MAX_BATCH_PARAGRAPHS = 3;
/** Max AI sparse candidate words allowed per paragraph. */
export const MAX_WORDS_PER_PARAGRAPH = 3;
/** Bounded LRU cache capacity (`AiGatewaySafety.lean` `bounded_lru_cache_invariant`). */
export const MAX_SPARSE_CACHE_ENTRIES = 200;

const PROTECTED_RES: ReadonlyArray<readonly [RegExp, ProtectedSpan['reason']]> = [
  [/\b(?:https?:\/\/|www\.)[^\s<>()"'，。；：、]+/gi, 'url'],
  [/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, 'email'],
  [
    /\b(?:[a-z][a-z0-9]*[A-Z][A-Za-z0-9]*|[A-Z][a-z0-9]+[A-Z][A-Za-z0-9]*|[A-Za-z0-9]+_[A-Za-z0-9_]+|[A-Za-z_][A-Za-z0-9_]*\.[A-Za-z_][A-Za-z0-9_().]*|0x[0-9a-fA-F]+|v?\d+\.\d+(?:\.\d+)*)\b/g,
    'code-identifier',
  ],
];

const CODE_KEYWORDS = new Set(
  'const,let,var,function,return,import,export,default,async,await,class,interface,type,enum,null,undefined,true,false,void,http,https,html,css,json,xml,div,span,script,style,href,src,utf8,localhost'.split(
    ',',
  ),
);

/**
 * Pure bounded LRU cache guaranteeing `size <= maxEntries` on every insertion.
 */
export class BoundedLruCache<V> {
  private readonly store = new Map<string, V>();
  readonly maxEntries: number;

  constructor(maxEntries: number) {
    this.maxEntries = Math.max(0, Math.floor(maxEntries));
  }

  get size(): number {
    return this.store.size;
  }

  get(key: string): V | undefined {
    if (!this.store.has(key)) return undefined;
    const val = this.store.get(key) as V;
    this.store.delete(key);
    this.store.set(key, val);
    return val;
  }

  set(key: string, value: V): void {
    if (this.maxEntries <= 0) {
      this.store.clear();
      return;
    }
    this.store.delete(key);
    this.store.set(key, value);
    while (this.store.size > this.maxEntries) {
      const oldest = this.store.keys().next().value;
      if (oldest === undefined) break;
      this.store.delete(oldest);
    }
  }

  has(key: string): boolean {
    return this.store.has(key);
  }

  clear(): void {
    this.store.clear();
  }
}

function hash32(text: string, seed: number): string {
  let h = seed >>> 0;
  for (let i = 0; i < text.length; i++) {
    h = Math.imul(h ^ text.charCodeAt(i), 0x01000193) >>> 0;
  }
  return h.toString(36);
}

/**
 * Builds a deterministic cache key for a paragraph + domain focus + language tuple.
 */
export function buildBatchCacheKey(
  paragraph: string,
  domainFocus: DomainFocus,
  lang: string,
): string {
  const norm = paragraph.trim().replace(/\s+/g, ' ');
  return `${(lang || 'zh').trim().toLowerCase()}|${domainFocus}|${norm.length}|${hash32(norm, 0x811c9dc5)}_${hash32(norm, 0x9e3779b9)}`;
}

function hasCjk(text: string): boolean {
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c >= 0x4e00 && c <= 0x9fff) return true;
  }
  return false;
}

function isAsciiWord(code: number): boolean {
  return (
    (code >= 65 && code <= 90) ||
    (code >= 97 && code <= 122) ||
    (code >= 48 && code <= 57) ||
    code === 95
  );
}

function findBasicProtected(text: string): ProtectedSpan[] {
  const spans: ProtectedSpan[] = [];
  for (const [re, reason] of PROTECTED_RES) {
    re.lastIndex = 0;
    let m: RegExpExecArray | null;
    while ((m = re.exec(text)) !== null) {
      if (!m[0].length) {
        re.lastIndex++;
        continue;
      }
      spans.push({ start: m.index, end: m.index + m[0].length, reason, strictEnclosing: false });
    }
  }
  return spans;
}

function hitsProtected(start: number, end: number, spans: readonly ProtectedSpan[]): boolean {
  const len = end - start;
  for (const s of spans) {
    if (s.strictEnclosing) {
      if (s.start <= start && end <= s.end && len < s.end - s.start) return true;
    } else if (start < s.end && s.start < end) {
      return true;
    }
  }
  return false;
}

function isForbiddenSource(source: string, cjkParagraph: boolean): boolean {
  if (!source || source.length > 48) return true;
  if (/https?:\/\/|www\.|@|[:/\\<>{}[\]()=;`~_*#$%^&+|]/.test(source) || /^\d+(?:[.,-]\d+)*$/.test(source)) {
    return true;
  }
  if (cjkParagraph) {
    return !hasCjk(source) || /[A-Za-z0-9]/.test(source);
  }
  return (
    source.length < 3 ||
    !/^[A-Za-z]+(?:[- ][A-Za-z]+)*$/.test(source) ||
    /[a-z][A-Z]/.test(source) ||
    /^[A-Z]{2,}$/.test(source) ||
    CODE_KEYWORDS.has(source.toLowerCase())
  );
}

function findAvailableSpan(
  paragraph: string,
  source: string,
  cjkParagraph: boolean,
  occupied: ReadonlyArray<readonly [number, number]>,
  protectedSpans: readonly ProtectedSpan[],
): readonly [number, number] | null {
  const asciiOnly = !cjkParagraph && /^[A-Za-z -]+$/.test(source);
  let from = 0;
  while (from <= paragraph.length - source.length) {
    const idx = paragraph.indexOf(source, from);
    if (idx === -1) return null;
    const end = idx + source.length;
    from = idx + 1;

    if (
      asciiOnly &&
      ((idx > 0 && isAsciiWord(paragraph.charCodeAt(idx - 1))) ||
        (end < paragraph.length && isAsciiWord(paragraph.charCodeAt(end))))
    ) {
      continue;
    }
    if (hitsProtected(idx, end, protectedSpans)) continue;
    if (occupied.some(([s, e]) => idx < e && s < end)) continue;
    return [idx, end];
  }
  return null;
}

/**
 * Validates raw AI sparse candidates:
 * - Verifies `source` literally appears in `paragraph`
 * - Zero overlapping spans
 * - Respects `maxCount <= MAX_WORDS_PER_PARAGRAPH` (3)
 * - Avoids `existingTargets`, duplicates, and ASCII/code/URL/email fragments
 */
export function sanitizeAiSparseCandidates(
  raw: readonly unknown[],
  paragraph: string,
  maxCount = MAX_WORDS_PER_PARAGRAPH,
  existingTargets: readonly string[] = [],
  extraProtectedSpans: readonly ProtectedSpan[] = [],
): AiSparseCandidate[] {
  const cap = Math.max(0, Math.min(MAX_WORDS_PER_PARAGRAPH, Math.floor(maxCount)));
  if (!Array.isArray(raw) || !paragraph?.trim() || cap === 0) return [];

  const cjkParagraph = hasCjk(paragraph);
  const protectedSpans = extraProtectedSpans.length
    ? [...findBasicProtected(paragraph), ...extraProtectedSpans]
    : findBasicProtected(paragraph);
  const blocked = new Set(existingTargets.map((t) => t.trim().toLowerCase()).filter(Boolean));
  const seenSources = new Set<string>();
  const occupied: Array<readonly [number, number]> = [];
  const selected: AiSparseCandidate[] = [];

  for (const item of raw) {
    if (selected.length >= cap) break;
    if (!item || typeof item !== 'object') continue;
    const o = item as Record<string, unknown>;
    const str = (k: string) => (typeof o[k] === 'string' ? (o[k] as string).trim() : '');
    const source = str('source');
    const target = str('target');
    const meaning = str('meaning');
    if (!source || !target || !meaning) continue;
    if (isForbiddenSource(source, cjkParagraph)) continue;
    if (target.length > 48 || /https?:\/\/|www\.|@|[<>{}[\]()=;`_\\]/.test(target)) continue;

    const nt = target.toLowerCase();
    const ns = source.toLowerCase();
    if (blocked.has(nt) || blocked.has(ns) || seenSources.has(ns)) continue;

    const span = findAvailableSpan(paragraph, source, cjkParagraph, occupied, protectedSpans);
    if (!span) continue;

    occupied.push(span);
    blocked.add(nt);
    seenSources.add(ns);
    selected.push({
      source,
      target,
      meaning,
      pos: str('pos') || 'n.',
      reading: str('reading'),
      reason: str('reason'),
    });
  }

  return selected;
}

export interface SparseQueueItem {
  paragraph: string;
  lang: string;
  domainFocus: DomainFocus;
  maxCount?: number;
  existingTargets?: readonly string[];
  protectedSpans?: readonly ProtectedSpan[];
}

export interface ViewportAiSparseQueueOptions {
  fetchCandidates: (item: SparseQueueItem) => Promise<readonly AiSparseCandidate[]>;
  maxBatchSize?: number;
  batchIntervalMs?: number;
  maxCacheEntries?: number;
}

interface PendingEntry {
  key: string;
  item: SparseQueueItem;
  waiters: Array<{ item: SparseQueueItem; resolve: (value: AiSparseCandidate[]) => void }>;
}

/**
 * Rate-limited viewport batch scheduler (`<= 3` paragraphs/batch, bounded LRU cache `<= 200`,
 * silent `[]` fallback on offline/error so reading never blocks).
 */
export class ViewportAiSparseQueue {
  private readonly fetchCandidates: ViewportAiSparseQueueOptions['fetchCandidates'];
  private readonly maxBatchSize: number;
  private readonly batchIntervalMs: number;
  private readonly cache: BoundedLruCache<AiSparseCandidate[]>;
  private readonly queue: PendingEntry[] = [];
  private readonly pendingByKey = new Map<string, PendingEntry>();
  private running = false;
  private timerId: ReturnType<typeof setTimeout> | null = null;

  constructor(options: ViewportAiSparseQueueOptions) {
    this.fetchCandidates = options.fetchCandidates;
    this.maxBatchSize = Math.max(
      1,
      Math.min(MAX_BATCH_PARAGRAPHS, Math.floor(options.maxBatchSize ?? MAX_BATCH_PARAGRAPHS)),
    );
    this.batchIntervalMs = Math.max(0, Math.floor(options.batchIntervalMs ?? 150));
    this.cache = new BoundedLruCache<AiSparseCandidate[]>(
      Math.min(MAX_SPARSE_CACHE_ENTRIES, Math.max(0, Math.floor(options.maxCacheEntries ?? MAX_SPARSE_CACHE_ENTRIES))),
    );
  }

  enqueue(item: SparseQueueItem): Promise<AiSparseCandidate[]> {
    if (!item.paragraph?.trim()) return Promise.resolve([]);
    const key = buildBatchCacheKey(item.paragraph, item.domainFocus, item.lang);
    const cached = this.cache.get(key);
    if (cached !== undefined) {
      return Promise.resolve(
        sanitizeAiSparseCandidates(
          cached,
          item.paragraph,
          item.maxCount ?? MAX_WORDS_PER_PARAGRAPH,
          item.existingTargets ?? [],
          item.protectedSpans ?? [],
        ),
      );
    }

    return new Promise<AiSparseCandidate[]>((resolve) => {
      const existing = this.pendingByKey.get(key);
      if (existing) {
        existing.waiters.push({ item, resolve });
        return;
      }
      const entry: PendingEntry = { key, item, waiters: [{ item, resolve }] };
      this.pendingByKey.set(key, entry);
      this.queue.push(entry);
      this.schedulePump(0);
    });
  }

  getCacheSize(): number {
    return this.cache.size;
  }

  getPendingCount(): number {
    return this.queue.length;
  }

  clear(): void {
    if (this.timerId !== null) {
      clearTimeout(this.timerId);
      this.timerId = null;
    }
    this.pendingByKey.clear();
    for (const entry of this.queue.splice(0)) {
      for (const w of entry.waiters) w.resolve([]);
    }
    this.cache.clear();
  }

  private schedulePump(delayMs: number): void {
    if (this.running || this.timerId !== null || !this.queue.length) return;
    if (delayMs <= 0) {
      void this.pumpBatch();
      return;
    }
    this.timerId = setTimeout(() => {
      this.timerId = null;
      void this.pumpBatch();
    }, delayMs);
  }

  private async pumpBatch(): Promise<void> {
    if (this.running || !this.queue.length) return;
    this.running = true;
    const batch = this.queue.splice(0, this.maxBatchSize);
    for (const e of batch) this.pendingByKey.delete(e.key);

    await Promise.all(
      batch.map(async (entry) => {
        try {
          const raw = await this.fetchCandidates(entry.item);
          const base = sanitizeAiSparseCandidates(
            raw,
            entry.item.paragraph,
            MAX_WORDS_PER_PARAGRAPH,
            [],
            entry.item.protectedSpans ?? [],
          );
          if (base.length) this.cache.set(entry.key, base);
          for (const w of entry.waiters) {
            w.resolve(
              sanitizeAiSparseCandidates(
                base,
                w.item.paragraph,
                w.item.maxCount ?? MAX_WORDS_PER_PARAGRAPH,
                w.item.existingTargets ?? [],
                w.item.protectedSpans ?? [],
              ),
            );
          }
        } catch {
          for (const w of entry.waiters) w.resolve([]);
        }
      }),
    );

    this.running = false;
    if (this.queue.length) this.schedulePump(this.batchIntervalMs);
  }
}
