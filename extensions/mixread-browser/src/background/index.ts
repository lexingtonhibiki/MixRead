import {
  aiAnalyzeSentence,
  AiFallbackError,
  aiSelectSparseWords,
  aiWordDeepDive,
  createAiTranslationGateway,
} from '../core/aiEngine.ts';
import {
  createInitialCardState,
  deferAsTooEasy,
  review,
  setVisibility,
} from '../core/fsrs5.ts';
import { explainWordInContext, type FetchLike } from '../core/ports.ts';
import { buildReviewDeck, gradeReviewCard, skipReviewDeck } from '../core/reviewDeck.ts';
import {
  DEFAULT_SETTINGS,
  getWebExtApi,
  mergeSettings,
  STORAGE_KEYS,
  type CustomTermRecord,
  type DomainFocus,
  type ExtensionSettings,
  type FsrsCardState,
  type ReviewDeckState,
  type RuntimeRequest,
  type RuntimeResponse,
  type WebEncounterRecord,
} from '../core/types.ts';

export const MAX_ENCOUNTERS = 200;
const MAX_CUSTOM_TERMS = 500;
const FALLBACK_DISTRACTORS: readonly string[] = ['延迟', '幂等', '吞吐量', '背压', '权衡', '韧性'];

async function readStore<T>(key: string, fallback: T): Promise<T> {
  const ext = getWebExtApi();
  if (!ext?.storage?.local) return fallback;
  const raw = await ext.storage.local.get(key);
  const val = raw[key];
  return val === undefined || val === null ? fallback : (val as T);
}

async function writeStore(key: string, value: unknown): Promise<void> {
  const ext = getWebExtApi();
  if (ext?.storage?.local) await ext.storage.local.set({ [key]: value });
}

async function readSettings(): Promise<ExtensionSettings> {
  return mergeSettings(await readStore<unknown>(STORAGE_KEYS.SETTINGS, undefined));
}

function mergeEncounter(
  existing: readonly WebEncounterRecord[],
  incoming: Omit<WebEncounterRecord, 'encounterCount'>,
): { list: WebEncounterRecord[]; merged: WebEncounterRecord } {
  const now = incoming.seenAtMillis || Date.now();
  const list = [...existing];
  const idx = list.findIndex((e) => e.wordId === incoming.wordId);
  const prev = idx >= 0 ? list.splice(idx, 1)[0] : undefined;

  const merged: WebEncounterRecord = {
    wordId: prev?.wordId ?? incoming.wordId.trim(),
    target: incoming.target.trim() || prev?.target || '',
    source: incoming.source.trim() || prev?.source || '',
    meaning: incoming.meaning.trim() || prev?.meaning || '',
    reading: incoming.reading?.trim() || prev?.reading,
    pos: incoming.pos?.trim() || prev?.pos,
    sentence: incoming.sentence.trim() || prev?.sentence || '',
    url: incoming.url.trim() || prev?.url || '',
    title: incoming.title.trim() || prev?.title || '',
    seenAtMillis: prev ? Math.max(prev.seenAtMillis, now) : now,
    tapped: Boolean(prev?.tapped || incoming.tapped),
    encounterCount: (prev?.encounterCount ?? 0) + 1,
  };
  list.push(merged);
  list.sort((a, b) => b.seenAtMillis - a.seenAtMillis);
  return { list: list.slice(0, MAX_ENCOUNTERS), merged };
}

function customTermId(source: string, target: string): string {
  const slug = (target || source).toLowerCase().replace(/[^a-z0-9\u4e00-\u9fff]+/g, '-').replace(/^-+|-+$/g, '');
  let h = 0x811c9dc5;
  const seed = `${source}|${target}`.toLowerCase();
  for (let i = 0; i < seed.length; i++) h = Math.imul(h ^ seed.charCodeAt(i), 0x01000193) >>> 0;
  return `custom:${slug || 'term'}-${h.toString(36)}`;
}

export async function handleRuntimeRequest(
  message: RuntimeRequest,
  fetchImpl?: FetchLike,
): Promise<RuntimeResponse> {
  try {
    switch (message.type) {
      case 'TRANSLATE': {
        const settings = await readSettings();
        const gateway = createAiTranslationGateway(settings.llm, fetchImpl);
        const result = await gateway.translate({
          text: message.text,
          sourceLang: message.sourceLang,
          targetLang: message.targetLang,
          preserveTerms: message.preserveTerms,
        });
        return { ok: true, data: result };
      }

      case 'EXPLAIN_CONTEXT': {
        const settings = await readSettings();
        if (settings.llm.provider === 'openrouter') {
          const gateway = createAiTranslationGateway(settings.llm, fetchImpl);
          const res = await gateway.translate({
            text: `Explain "${message.word}" in this sentence in concise Chinese (<= 40 chars): ${message.sentence}`,
            sourceLang: 'en',
            targetLang: 'zh-CN',
          });
          return { ok: true, data: res.translatedText };
        }
        return { ok: true, data: await explainWordInContext(message.word, message.sentence, settings.llm, fetchImpl) };
      }

      case 'DEFER_EASY':
      case 'RECORD_REVIEW':
      case 'SET_VISIBILITY': {
        const cards = await readStore<Record<string, FsrsCardState>>(STORAGE_KEYS.CARDS, {});
        const cur = cards[message.wordId] ?? createInitialCardState();
        const updated =
          message.type === 'DEFER_EASY'
            ? deferAsTooEasy(cur, Date.now())
            : message.type === 'SET_VISIBILITY'
              ? setVisibility(cur, message.status)
              : review(cur, message.rating, Date.now(), Boolean(message.isReinforcement));
        cards[message.wordId] = updated;
        await writeStore(STORAGE_KEYS.CARDS, cards);
        return { ok: true, data: updated };
      }

      case 'AI_WORD_DEEP_DIVE':
        return { ok: true, data: await aiWordDeepDive(message, await readSettings(), fetchImpl) };

      case 'AI_ANALYZE_SENTENCE':
        return { ok: true, data: await aiAnalyzeSentence(message, await readSettings(), fetchImpl) };

      case 'AI_SPARSE_SELECT': {
        const res = await aiSelectSparseWords(message, await readSettings(), fetchImpl);
        return {
          ok: true,
          data: { candidates: res.candidates, fromCache: res.fromCache, redactedCount: res.redactedCount },
          offlineFallback: res.offlineFallback,
        };
      }

      case 'RECORD_ENCOUNTER': {
        if (!message.encounter?.wordId?.trim() || !message.encounter.target?.trim()) {
          return { ok: false, error: 'Invalid encounter payload' };
        }
        const existing = await readStore<WebEncounterRecord[]>(STORAGE_KEYS.ENCOUNTERS, []);
        const { list, merged } = mergeEncounter(Array.isArray(existing) ? existing : [], message.encounter);
        await writeStore(STORAGE_KEYS.ENCOUNTERS, list);
        return { ok: true, data: merged };
      }

      case 'GET_ENCOUNTERS': {
        const list = await readStore<WebEncounterRecord[]>(STORAGE_KEYS.ENCOUNTERS, []);
        return { ok: true, data: Array.isArray(list) ? list : [] };
      }

      case 'GET_REVIEW_DECK': {
        const saved = await readStore<ReviewDeckState | null>(STORAGE_KEYS.REVIEW_DECK, null);
        if (!message.forceNew && saved && Array.isArray(saved.items) && !saved.completed && !saved.skipped && saved.items.length) {
          return { ok: true, data: saved };
        }
        const [encounters, cards, customTerms] = await Promise.all([
          readStore<WebEncounterRecord[]>(STORAGE_KEYS.ENCOUNTERS, []),
          readStore<Record<string, FsrsCardState>>(STORAGE_KEYS.CARDS, {}),
          readStore<CustomTermRecord[]>(STORAGE_KEYS.CUSTOM_TERMS, []),
        ]);
        const encList = Array.isArray(encounters) ? encounters : [];
        const termList = Array.isArray(customTerms) ? customTerms : [];
        const deck = buildReviewDeck(
          encList,
          cards,
          [...encList.map((e) => e.meaning), ...termList.map((t) => t.meaning), ...FALLBACK_DISTRACTORS],
          { targetSize: message.targetSize, nowMillis: Date.now() },
        );
        await writeStore(STORAGE_KEYS.REVIEW_DECK, deck);
        return { ok: true, data: deck };
      }

      case 'GRADE_REVIEW_CARD': {
        const [deck, cards] = await Promise.all([
          readStore<ReviewDeckState | null>(STORAGE_KEYS.REVIEW_DECK, null),
          readStore<Record<string, FsrsCardState>>(STORAGE_KEYS.CARDS, {}),
        ]);
        if (!deck || !Array.isArray(deck.items)) return { ok: false, error: 'No active review deck' };
        const res = gradeReviewCard(deck, cards, message.attemptId, message.wordId, message.known, message.isReinforcement, Date.now());
        await Promise.all([writeStore(STORAGE_KEYS.REVIEW_DECK, res.deck), writeStore(STORAGE_KEYS.CARDS, res.cards)]);
        return { ok: true, data: { deck: res.deck, card: res.cards[message.wordId] ?? null } };
      }

      case 'SKIP_REVIEW_DECK': {
        const saved = await readStore<ReviewDeckState | null>(STORAGE_KEYS.REVIEW_DECK, null);
        const skipped = skipReviewDeck(
          saved && Array.isArray(saved.items)
            ? saved
            : { items: [], currentIndex: 0, reinforcedWordIds: [], answeredCount: 0, correctCount: 0, skipped: false, completed: false, createdAtMillis: Date.now() },
        );
        await writeStore(STORAGE_KEYS.REVIEW_DECK, skipped);
        return { ok: true, data: skipped };
      }

      case 'ADD_CUSTOM_TERM': {
        const source = message.entry?.source?.trim() ?? '';
        const target = message.entry?.target?.trim() ?? '';
        const meaning = message.entry?.meaning?.trim() ?? '';
        if ((!source && !target) || !meaning) return { ok: false, error: 'Invalid custom term' };
        const terms = await readStore<CustomTermRecord[]>(STORAGE_KEYS.CUSTOM_TERMS, []);
        const id = customTermId(source, target);
        const dom = message.entry.domain;
        const domain: DomainFocus =
          dom === 'tech' || dom === 'ecommerce' || dom === 'academic' || dom === 'general' ? dom : 'general';
        const record: CustomTermRecord = {
          id,
          source: source || target,
          target: target || source,
          meaning,
          pos: message.entry.pos?.trim() || 'n.',
          reading: message.entry.reading?.trim() || '',
          domain,
          createdAtMillis: Date.now(),
        };
        const next = [record, ...(Array.isArray(terms) ? terms : []).filter((t) => t.id !== id)].slice(0, MAX_CUSTOM_TERMS);
        await writeStore(STORAGE_KEYS.CUSTOM_TERMS, next);
        return { ok: true, data: record };
      }

      case 'GET_CUSTOM_TERMS': {
        const terms = await readStore<CustomTermRecord[]>(STORAGE_KEYS.CUSTOM_TERMS, []);
        return { ok: true, data: Array.isArray(terms) ? terms : [] };
      }

      case 'REMOVE_CUSTOM_TERM': {
        const terms = await readStore<CustomTermRecord[]>(STORAGE_KEYS.CUSTOM_TERMS, []);
        const list = Array.isArray(terms) ? terms : [];
        const next = list.filter((t) => t.id !== message.id);
        const removed = next.length !== list.length;
        if (removed) await writeStore(STORAGE_KEYS.CUSTOM_TERMS, next);
        return { ok: true, data: { removed, terms: next } };
      }

      default:
        return { ok: false, error: 'Unknown runtime message type' };
    }
  } catch (err) {
    if (err instanceof AiFallbackError) {
      return { ok: false, error: err.message, offlineFallback: true };
    }
    return { ok: false, error: err instanceof Error ? err.message : String(err) };
  }
}

function registerBackgroundListeners(): void {
  const ext = getWebExtApi();
  if (!ext?.runtime) return;

  ext.runtime.onInstalled?.addListener(() => {
    void (async () => {
      if (!ext.storage?.local) return;
      const existing = await ext.storage.local.get(STORAGE_KEYS.SETTINGS);
      if (!existing[STORAGE_KEYS.SETTINGS]) {
        await ext.storage.local.set({ [STORAGE_KEYS.SETTINGS]: DEFAULT_SETTINGS });
      }
    })();
  });

  ext.runtime.onMessage?.addListener((rawMessage, _sender, sendResponse) => {
    if (!rawMessage || typeof rawMessage !== 'object' || !('type' in rawMessage)) return false;
    void handleRuntimeRequest(rawMessage as RuntimeRequest).then(sendResponse);
    return true;
  });
}

registerBackgroundListeners();
