import { deferAsTooEasy, createInitialCardState } from '../core/fsrs5.ts';
import { findEntryById, getActiveEntries } from '../core/lexicon.ts';
import { SafeRemoteTranslationGateway, defaultPiiRedactor } from '../core/piiRedactor.ts';
import {
  ChromeBuiltInTranslationAdapter,
  createTtsPort,
  type TranslationPort,
  type TranslationRequest,
  type TranslationResult,
} from '../core/ports.ts';
import {
  getWebExtApi,
  mergeSettings,
  STORAGE_KEYS,
  type ExtensionSettings,
  type FsrsCardState,
  type RuntimeRequest,
  type RuntimeResponse,
} from '../core/types.ts';
import { HoverCardController } from './hoverCard.ts';
import { ImmersiveTranslateBridge, MixReadDomProcessor } from './processor.ts';

/**
 * Proxies translation requests to the MV3 background service worker so content scripts
 * never run into webpage CORS restrictions, while STILL enforcing local PII redaction
 * before crossing the messaging boundary via `SafeRemoteTranslationGateway`.
 */
class BackgroundRelayTranslationPort implements TranslationPort {
  readonly providerId: string;
  readonly isLocal = false;

  constructor(providerId: string) {
    this.providerId = providerId;
  }

  async translate(request: TranslationRequest): Promise<TranslationResult> {
    const ext = getWebExtApi();
    if (!ext?.runtime) {
      throw new Error('Extension runtime unavailable');
    }
    const msg: RuntimeRequest = {
      type: 'TRANSLATE',
      text: request.text,
      sourceLang: request.sourceLang,
      targetLang: request.targetLang,
      preserveTerms: request.preserveTerms ? [...request.preserveTerms] : undefined,
    };
    const res = await ext.runtime.sendMessage<RuntimeResponse<TranslationResult>>(msg);
    if (!res?.ok || !res.data) {
      throw new Error(res?.error || 'Translation request failed');
    }
    return res.data;
  }
}

function buildContentGateway(settings: ExtensionSettings): SafeRemoteTranslationGateway {
  if (settings.llm.provider === 'chrome-builtin') {
    return new SafeRemoteTranslationGateway(
      new ChromeBuiltInTranslationAdapter(),
      defaultPiiRedactor,
    );
  }
  return new SafeRemoteTranslationGateway(
    new BackgroundRelayTranslationPort(settings.llm.provider),
    defaultPiiRedactor,
  );
}

class MixReadContentRuntime {
  private settings: ExtensionSettings = mergeSettings(undefined);
  private cards: Record<string, FsrsCardState> = {};
  private processor: MixReadDomProcessor | null = null;
  private bridge: ImmersiveTranslateBridge | null = null;
  private hoverCard: HoverCardController | null = null;

  async start(): Promise<void> {
    if (!document.body) return;
    await this.loadState();
    this.initControllers();
    this.runActivePass();
    this.watchStorageChanges();
  }

  private async loadState(): Promise<void> {
    const ext = getWebExtApi();
    if (!ext?.storage?.local) return;
    const raw = await ext.storage.local.get([STORAGE_KEYS.SETTINGS, STORAGE_KEYS.CARDS]);
    this.settings = mergeSettings(raw[STORAGE_KEYS.SETTINGS]);
    const savedCards = raw[STORAGE_KEYS.CARDS];
    this.cards =
      savedCards && typeof savedCards === 'object'
        ? (savedCards as Record<string, FsrsCardState>)
        : {};
  }

  private isPausedOnCurrentHost(): boolean {
    const host = window.location.hostname.toLowerCase();
    return this.settings.pausedHosts.some((h) => h.toLowerCase() === host);
  }

  private initControllers(): void {
    const entries = getActiveEntries(this.settings.enabledPacks, this.cards, Date.now());
    const gateway = buildContentGateway(this.settings);
    const tts = createTtsPort(this.settings.tts);

    this.processor = new MixReadDomProcessor({
      settings: this.settings,
      entries,
      gateway,
      doc: document,
    });
    this.bridge = new ImmersiveTranslateBridge(this.processor);
    this.hoverCard = new HoverCardController(
      {
        getEntry: (id) => findEntryById(id),
        getCardState: (id) => this.cards[id],
        getSettings: () => this.settings,
        tts,
        onDeferEasy: async (entry) => {
          const ext = getWebExtApi();
          let updated: FsrsCardState;
          if (ext?.runtime) {
            const res = await ext.runtime.sendMessage<RuntimeResponse<FsrsCardState>>({
              type: 'DEFER_EASY',
              wordId: entry.id,
            } satisfies RuntimeRequest);
            if (res?.ok && res.data) {
              updated = res.data;
            } else {
              updated = deferAsTooEasy(
                this.cards[entry.id] ?? createInitialCardState(),
                Date.now(),
              );
            }
          } else {
            updated = deferAsTooEasy(
              this.cards[entry.id] ?? createInitialCardState(),
              Date.now(),
            );
          }
          this.cards[entry.id] = updated;
          this.processor?.unwrapWordId(document.body, entry.id);
          return updated;
        },
        onExplainContext: async (entry, sentence) => {
          const ext = getWebExtApi();
          if (!ext?.runtime) {
            throw new Error('Runtime unavailable');
          }
          // Locally redact PII from surrounding sentence before sending to background
          const redacted = defaultPiiRedactor.redact(sentence);
          const res = await ext.runtime.sendMessage<RuntimeResponse<string>>({
            type: 'EXPLAIN_CONTEXT',
            word: entry.target,
            sentence: redacted.masked,
          } satisfies RuntimeRequest);
          if (!res?.ok || typeof res.data !== 'string') {
            throw new Error(res?.error || 'Context note failed');
          }
          return defaultPiiRedactor.restore(res.data, redacted.tokens);
        },
      },
      document,
    );
  }

  private runActivePass(): void {
    if (!this.processor || !this.bridge || !this.hoverCard || !document.body) return;
    this.bridge.stop();
    this.processor.disconnectModeCObserver();

    if (!this.settings.enabled || this.isPausedOnCurrentHost()) {
      this.processor.restore(document.body);
      this.hoverCard.detach();
      return;
    }

    const entries = getActiveEntries(this.settings.enabledPacks, this.cards, Date.now());
    this.processor.updateConfig(this.settings, entries, buildContentGateway(this.settings));
    this.hoverCard.attach();
    this.processor.apply(document.body);

    if (this.settings.mode === 'modeB_EnDocKeep') {
      this.bridge.start(document.body);
    }
  }

  private watchStorageChanges(): void {
    const ext = getWebExtApi();
    ext?.storage?.onChanged?.addListener((changes, areaName) => {
      if (areaName !== 'local') return;
      let shouldReapply = false;

      if (STORAGE_KEYS.SETTINGS in changes) {
        this.settings = mergeSettings(changes[STORAGE_KEYS.SETTINGS]?.newValue);
        shouldReapply = true;
      }
      if (STORAGE_KEYS.CARDS in changes) {
        const nextCards = changes[STORAGE_KEYS.CARDS]?.newValue;
        this.cards =
          nextCards && typeof nextCards === 'object'
            ? (nextCards as Record<string, FsrsCardState>)
            : {};
        shouldReapply = true;
      }

      if (shouldReapply && this.processor && document.body) {
        this.processor.restore(document.body);
        this.runActivePass();
      }
    });
  }
}

const runtime = new MixReadContentRuntime();
void runtime.start();
