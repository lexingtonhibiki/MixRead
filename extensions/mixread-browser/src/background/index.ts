import {
  createInitialCardState,
  deferAsTooEasy,
  review,
  setVisibility,
} from '../core/fsrs5.ts';
import {
  createTranslationGateway,
  explainWordInContext,
} from '../core/ports.ts';
import {
  DEFAULT_SETTINGS,
  getWebExtApi,
  mergeSettings,
  STORAGE_KEYS,
  type ExtensionSettings,
  type FsrsCardState,
  type RuntimeRequest,
  type RuntimeResponse,
} from '../core/types.ts';

async function readSettings(): Promise<ExtensionSettings> {
  const ext = getWebExtApi();
  if (!ext?.storage?.local) return mergeSettings(undefined);
  const raw = await ext.storage.local.get(STORAGE_KEYS.SETTINGS);
  return mergeSettings(raw[STORAGE_KEYS.SETTINGS]);
}

async function readCards(): Promise<Record<string, FsrsCardState>> {
  const ext = getWebExtApi();
  if (!ext?.storage?.local) return {};
  const raw = await ext.storage.local.get(STORAGE_KEYS.CARDS);
  const saved = raw[STORAGE_KEYS.CARDS];
  return saved && typeof saved === 'object'
    ? (saved as Record<string, FsrsCardState>)
    : {};
}

async function writeCards(cards: Record<string, FsrsCardState>): Promise<void> {
  const ext = getWebExtApi();
  if (!ext?.storage?.local) return;
  await ext.storage.local.set({ [STORAGE_KEYS.CARDS]: cards });
}

export async function handleRuntimeRequest(
  message: RuntimeRequest,
): Promise<RuntimeResponse> {
  try {
    if (message.type === 'TRANSLATE') {
      const settings = await readSettings();
      const gateway = createTranslationGateway(settings.llm);
      const result = await gateway.translate({
        text: message.text,
        sourceLang: message.sourceLang,
        targetLang: message.targetLang,
        preserveTerms: message.preserveTerms,
      });
      return { ok: true, data: result };
    }

    if (message.type === 'EXPLAIN_CONTEXT') {
      const settings = await readSettings();
      const note = await explainWordInContext(
        message.word,
        message.sentence,
        settings.llm,
      );
      return { ok: true, data: note };
    }

    if (message.type === 'DEFER_EASY') {
      const cards = await readCards();
      const current = cards[message.wordId] ?? createInitialCardState();
      const updated = deferAsTooEasy(current, Date.now());
      cards[message.wordId] = updated;
      await writeCards(cards);
      return { ok: true, data: updated };
    }

    if (message.type === 'RECORD_REVIEW') {
      const cards = await readCards();
      const current = cards[message.wordId] ?? createInitialCardState();
      const updated = review(
        current,
        message.rating,
        Date.now(),
        Boolean(message.isReinforcement),
      );
      cards[message.wordId] = updated;
      await writeCards(cards);
      return { ok: true, data: updated };
    }

    if (message.type === 'SET_VISIBILITY') {
      const cards = await readCards();
      const current = cards[message.wordId] ?? createInitialCardState();
      const updated = setVisibility(current, message.status);
      cards[message.wordId] = updated;
      await writeCards(cards);
      return { ok: true, data: updated };
    }

    return { ok: false, error: 'Unknown runtime message type' };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : String(err),
    };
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
    if (!rawMessage || typeof rawMessage !== 'object' || !('type' in rawMessage)) {
      return false;
    }
    void handleRuntimeRequest(rawMessage as RuntimeRequest).then(sendResponse);
    return true;
  });
}

registerBackgroundListeners();
