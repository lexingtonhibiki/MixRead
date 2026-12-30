import { createInitialCardState, deferAsTooEasy } from '../core/fsrs5.ts';
import { findEntryById, getActiveEntries } from '../core/lexicon.ts';
import { defaultPiiRedactor, SafeRemoteTranslationGateway } from '../core/piiRedactor.ts';
import {
  ChromeBuiltInTranslationAdapter,
  createTtsPort,
  type TranslationPort,
  type TranslationRequest,
  type TranslationResult,
  type TtsPort,
} from '../core/ports.ts';
import {
  getWebExtApi,
  mergeSettings,
  STORAGE_KEYS,
  type AiSentenceAnalysis,
  type AiSparseCandidate,
  type AiWordDeepDive,
  type CustomTermRecord,
  type ExtensionSettings,
  type FsrsCardState,
  type RuntimeRequest,
  type RuntimeResponse,
  type WebEncounterRecord,
  type WordEntry,
} from '../core/types.ts';
import { extractContextSentence, HoverCardController } from './hoverCard.ts';
import {
  ImmersiveTranslateBridge,
  MixReadDomProcessor,
  type RenderedTokenRecord,
} from './processor.ts';
import { SelectionToolbarController } from './selectionToolbar.ts';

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

class DynamicTtsProxy implements TtsPort {
  readonly providerId = 'mixread-dynamic-tts';
  readonly isLocal = true;
  private inner: TtsPort;

  constructor(settings: ExtensionSettings) {
    this.inner = createTtsPort(settings.tts);
  }

  update(settings: ExtensionSettings): void {
    this.inner.stop();
    this.inner = createTtsPort(settings.tts);
  }

  speak(text: string, locale: 'en-US' | 'en-GB', rate?: number): Promise<void> {
    return this.inner.speak(text, locale, rate);
  }

  stop(): void {
    this.inner.stop();
  }
}

class MixReadContentRuntime {
  private settings: ExtensionSettings = mergeSettings(undefined);
  private cards: Record<string, FsrsCardState> = {};
  private customTerms: CustomTermRecord[] = [];
  private processor: MixReadDomProcessor | null = null;
  private bridge: ImmersiveTranslateBridge | null = null;
  private hoverCard: HoverCardController | null = null;
  private selectionToolbar: SelectionToolbarController | null = null;
  private ttsProxy: DynamicTtsProxy | null = null;

  private encounterObserver: IntersectionObserver | null = null;
  private readonly observedTokenEntries = new WeakMap<Element, WordEntry>();
  private readonly reportedViewportWordIds = new Set<string>();
  private readonly pendingEncounters = new Map<string, Omit<WebEncounterRecord, 'encounterCount'>>();
  private encounterFlushTimer: ReturnType<typeof setTimeout> | null = null;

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
    const raw = await ext.storage.local.get([
      STORAGE_KEYS.SETTINGS,
      STORAGE_KEYS.CARDS,
      STORAGE_KEYS.CUSTOM_TERMS,
    ]);
    this.settings = mergeSettings(raw[STORAGE_KEYS.SETTINGS]);
    const savedCards = raw[STORAGE_KEYS.CARDS];
    this.cards =
      savedCards && typeof savedCards === 'object'
        ? (savedCards as Record<string, FsrsCardState>)
        : {};
    const savedTerms = raw[STORAGE_KEYS.CUSTOM_TERMS];
    this.customTerms = Array.isArray(savedTerms) ? (savedTerms as CustomTermRecord[]) : [];
  }

  private isPausedOnCurrentHost(): boolean {
    const host = window.location.hostname.toLowerCase();
    return this.settings.pausedHosts.some((h) => h.toLowerCase() === host);
  }

  private async sendRuntime<T>(msg: RuntimeRequest): Promise<RuntimeResponse<T>> {
    const ext = getWebExtApi();
    if (!ext?.runtime) {
      return { ok: false, error: 'Extension runtime unavailable', offlineFallback: true };
    }
    try {
      const res = await ext.runtime.sendMessage<RuntimeResponse<T>>(msg);
      return res ?? { ok: false, error: 'Empty runtime response', offlineFallback: true };
    } catch (err) {
      return {
        ok: false,
        error: err instanceof Error ? err.message : String(err),
        offlineFallback: true,
      };
    }
  }

  private openOptionsPage(): void {
    const ext = getWebExtApi();
    void ext?.runtime?.openOptionsPage?.();
  }

  private enqueueEncounter(entry: WordEntry, sentence: string, tapped: boolean): void {
    if (!tapped && this.reportedViewportWordIds.has(entry.id)) {
      return;
    }
    if (!tapped) {
      this.reportedViewportWordIds.add(entry.id);
    }

    const existing = this.pendingEncounters.get(entry.id);
    this.pendingEncounters.set(entry.id, {
      wordId: entry.id,
      target: entry.target,
      source: entry.source,
      meaning: entry.zhMeaning,
      reading: entry.ipa || undefined,
      pos: entry.pos,
      sentence: sentence.slice(0, 220),
      url: window.location.href,
      title: document.title || window.location.hostname,
      seenAtMillis: Date.now(),
      tapped: Boolean(existing?.tapped || tapped),
    });

    if (this.encounterFlushTimer === null) {
      this.encounterFlushTimer = setTimeout(() => {
        this.encounterFlushTimer = null;
        void this.flushPendingEncounters();
      }, 650);
    }
  }

  private async flushPendingEncounters(): Promise<void> {
    if (this.pendingEncounters.size === 0) return;
    const batch = Array.from(this.pendingEncounters.values()).slice(0, 6);
    for (const item of batch) {
      this.pendingEncounters.delete(item.wordId);
      void this.sendRuntime({
        type: 'RECORD_ENCOUNTER',
        encounter: item,
      });
    }
    if (this.pendingEncounters.size > 0 && this.encounterFlushTimer === null) {
      this.encounterFlushTimer = setTimeout(() => {
        this.encounterFlushTimer = null;
        void this.flushPendingEncounters();
      }, 800);
    }
  }

  private observeRenderedTokens(tokens: readonly RenderedTokenRecord[]): void {
    if (tokens.length === 0) return;

    if (typeof IntersectionObserver === 'undefined') {
      for (const { element, entry } of tokens.slice(0, 6)) {
        this.enqueueEncounter(entry, extractContextSentence(element), false);
      }
      return;
    }

    if (!this.encounterObserver) {
      this.encounterObserver = new IntersectionObserver(
        (entries) => {
          for (const ioEntry of entries) {
            if (!ioEntry.isIntersecting) continue;
            const el = ioEntry.target;
            this.encounterObserver?.unobserve(el);
            const wordEntry = this.observedTokenEntries.get(el);
            if (wordEntry) {
              this.enqueueEncounter(wordEntry, extractContextSentence(el), false);
            }
          }
        },
        { threshold: 0.1 },
      );
    }

    for (const { element, entry } of tokens) {
      if (this.reportedViewportWordIds.has(entry.id)) continue;
      this.observedTokenEntries.set(element, entry);
      this.encounterObserver.observe(element);
    }
  }

  private disconnectEncounterObserver(): void {
    if (this.encounterObserver) {
      this.encounterObserver.disconnect();
      this.encounterObserver = null;
    }
    if (this.encounterFlushTimer !== null) {
      clearTimeout(this.encounterFlushTimer);
      this.encounterFlushTimer = null;
    }
  }

  private initControllers(): void {
    const entries = getActiveEntries(
      this.settings.enabledPacks,
      this.cards,
      Date.now(),
      this.customTerms,
    );
    const gateway = buildContentGateway(this.settings);
    this.ttsProxy = new DynamicTtsProxy(this.settings);

    this.processor = new MixReadDomProcessor({
      settings: this.settings,
      entries,
      gateway,
      doc: document,
      fetchAiSparseCandidates: async (item) => {
        const res = await this.sendRuntime<{
          candidates: AiSparseCandidate[];
          fromCache: boolean;
          redactedCount: number;
        }>({
          type: 'AI_SPARSE_SELECT',
          paragraph: item.paragraph,
          lang: item.lang,
          maxCount: item.maxCount,
          domainFocus: item.domainFocus,
          existingTargets: item.existingTargets ? [...item.existingTargets] : undefined,
        });
        return res.ok && res.data?.candidates ? res.data.candidates : [];
      },
      onTokensRendered: (tokens) => this.observeRenderedTokens(tokens),
    });

    this.bridge = new ImmersiveTranslateBridge(this.processor);

    this.hoverCard = new HoverCardController(
      {
        getEntry: (id) =>
          findEntryById(id, this.customTerms) ?? this.processor?.getDynamicEntry(id),
        getCardState: (id) => this.cards[id],
        getSettings: () => this.settings,
        tts: this.ttsProxy,
        onDeferEasy: async (entry) => {
          const res = await this.sendRuntime<FsrsCardState>({
            type: 'DEFER_EASY',
            wordId: entry.id,
          });
          const updated =
            res.ok && res.data
              ? res.data
              : deferAsTooEasy(this.cards[entry.id] ?? createInitialCardState(), Date.now());
          this.cards[entry.id] = updated;
          this.processor?.unwrapWordId(document.body, entry.id);
          return updated;
        },
        onDeepDive: async (entry, sentence) =>
          this.sendRuntime<AiWordDeepDive>({
            type: 'AI_WORD_DEEP_DIVE',
            word: entry.target,
            source: entry.source,
            sentence,
            domainFocus: this.settings.aiDomainFocus,
          }),
        onExplainContext: async (entry, sentence) => {
          const redacted = defaultPiiRedactor.redact(sentence);
          const res = await this.sendRuntime<string>({
            type: 'EXPLAIN_CONTEXT',
            word: entry.target,
            sentence: redacted.masked,
          });
          if (!res.ok || typeof res.data !== 'string') {
            throw new Error(res.error || 'Context note failed');
          }
          return defaultPiiRedactor.restore(res.data, redacted.tokens);
        },
        onOpenOptions: () => this.openOptionsPage(),
        onRecordEncounter: (entry, sentence, tapped) =>
          this.enqueueEncounter(entry, sentence, tapped),
      },
      document,
    );

    this.selectionToolbar = new SelectionToolbarController(
      {
        getSettings: () => this.settings,
        tts: this.ttsProxy,
        onDeepDive: (req) =>
          this.sendRuntime<AiWordDeepDive>({
            type: 'AI_WORD_DEEP_DIVE',
            word: req.word,
            source: req.source,
            sentence: req.sentence,
            domainFocus: req.domainFocus,
          }),
        onAnalyzeSentence: (req) =>
          this.sendRuntime<AiSentenceAnalysis>({
            type: 'AI_ANALYZE_SENTENCE',
            selection: req.selection,
            pageContext: req.pageContext,
            domainFocus: req.domainFocus,
          }),
        onAddCustomTerm: (entry) =>
          this.sendRuntime<CustomTermRecord>({
            type: 'ADD_CUSTOM_TERM',
            entry,
          }),
        onOpenOptions: () => this.openOptionsPage(),
      },
      document,
    );
  }

  private runActivePass(): void {
    if (!this.processor || !this.bridge || !this.hoverCard || !this.selectionToolbar || !document.body) {
      return;
    }
    this.bridge.stop();
    this.processor.disconnectModeCObserver();
    this.processor.disconnectAiSparseObserver();
    this.disconnectEncounterObserver();
    this.ttsProxy?.update(this.settings);

    if (!this.settings.enabled || this.isPausedOnCurrentHost()) {
      this.processor.restore(document.body);
      this.hoverCard.detach();
      this.selectionToolbar.detach();
      return;
    }

    const entries = getActiveEntries(
      this.settings.enabledPacks,
      this.cards,
      Date.now(),
      this.customTerms,
    );
    this.processor.updateConfig(this.settings, entries, buildContentGateway(this.settings));
    this.hoverCard.attach();
    if (this.settings.aiSelectionToolbar) {
      this.selectionToolbar.attach();
    } else {
      this.selectionToolbar.detach();
    }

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
      if (STORAGE_KEYS.CUSTOM_TERMS in changes) {
        const nextTerms = changes[STORAGE_KEYS.CUSTOM_TERMS]?.newValue;
        this.customTerms = Array.isArray(nextTerms) ? (nextTerms as CustomTermRecord[]) : [];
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
