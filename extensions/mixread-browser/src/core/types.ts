export interface LanguagePair {
  readonly source: string;
  readonly target: string;
}

/**
 * Universal lexical difficulty tier (1 = foundational, 6 = specialized/advanced).
 */
export type LexicalTier = 1 | 2 | 3 | 4 | 5 | 6;

/**
 * Three-mode bidirectional reading architecture (mirrors Lean 4 `DualModeWeb.lean`):
 * - `modeA_ZhToTarget`: Chinese prose -> sparse inline English replacement + understated ruby
 * - `modeB_EnDocKeep`: English docs -> mark 3%-5% target terms with W3C `translate="no" class="notranslate"` + ruby
 * - `modeC_LightTranslateKeep`: English docs -> viewport-only PII-redacted translation keeping 3%-5% terms inline
 */
export type WebMode =
  | 'modeA_ZhToTarget'
  | 'modeB_EnDocKeep'
  | 'modeC_LightTranslateKeep';

export type PackId =
  | 'core-zh-en'
  | 'domain-tech'
  | 'domain-ecommerce'
  | 'domain-academic';

export type WordVisibilityStatus =
  | 'ACTIVE'
  | 'DORMANT'
  | 'FLOOR_EXCLUDED'
  | 'USER_SUPPRESSED';

export const FsrsRating = {
  AGAIN: 1,
  HARD: 2,
  GOOD: 3,
  EASY: 4,
} as const;

export type FsrsRatingValue = (typeof FsrsRating)[keyof typeof FsrsRating];

export interface WordEntry {
  readonly id: string;
  readonly packId: PackId;
  /** Primary Chinese match trigger for Mode A. */
  readonly source: string;
  /** Optional additional Chinese match aliases for Mode A. */
  readonly sourceAliases?: readonly string[];
  /** Target English term (canonical lemma / surface form). */
  readonly target: string;
  /** US IPA transcription. */
  readonly ipa: string;
  /** Concise part-of-speech tag (`n.`, `v.`, `adj.`, `adv.`, `phr.`). */
  readonly pos: string;
  /** Concise Chinese meaning rendered in understated ruby & hover card. */
  readonly zhMeaning: string;
  readonly tier: LexicalTier;
  readonly languagePair?: LanguagePair;
}

export interface FsrsCardState {
  readonly stabilityDays: number;
  readonly difficulty: number;
  readonly reps: number;
  readonly lapses: number;
  readonly lastReviewMillis: number;
  readonly dueMillis: number;
  readonly status: WordVisibilityStatus;
}

export type TranslationProviderId =
  | 'google-free'
  | 'chrome-builtin'
  | 'openai'
  | 'deepseek'
  | 'openrouter'
  | 'anthropic'
  | 'gemini'
  | 'ollama';

export type ByokLlmProvider = TranslationProviderId;

export type DomainFocus = 'general' | 'tech' | 'ecommerce' | 'academic';

export interface AiCustomPrompts {
  explainWord: string;
  analyzeSentence: string;
  sparseSelect: string;
}

export interface ByokLlmConfig {
  provider: TranslationProviderId;
  apiKey: string;
  baseUrl: string;
  model: string;
}

export interface TtsConfig {
  accent: 'en-US' | 'en-GB';
  rate: number;
  byokEndpoint: string;
  byokApiKey: string;
  byokVoice: string;
}

export interface ExtensionSettings {
  enabled: boolean;
  mode: WebMode;
  /** Sparse density level 1..5 (default 3 => ~3%-5% target term budget). */
  density: number;
  enabledPacks: PackId[];
  /** Subtle slight italic (`-6deg` / `font-style: italic`) editorial styling. */
  subtleItalic: boolean;
  /** Understated low-opacity `<ruby><rt>` annotation above target terms. */
  showRuby: boolean;
  accent: 'en-US' | 'en-GB';
  pausedHosts: string[];
  languagePair: LanguagePair;
  llm: ByokLlmConfig;
  tts: TtsConfig;
  /** Viewport-batched AI sparse vocabulary assist (default off; offline-first). */
  aiSparseAssist: boolean;
  /** Floating AI selection toolbar for sentence/paragraph analysis. */
  aiSelectionToolbar: boolean;
  /** Domain focus tailoring AI explanations and sparse term selection. */
  aiDomainFocus: DomainFocus;
  /** User-editable system instructions for AI deep dive, analysis, and sparse assist. */
  aiCustomPrompts: AiCustomPrompts;
}

export const STORAGE_KEYS = {
  SETTINGS: 'mixread_v3_settings',
  CARDS: 'mixread_v3_fsrs_cards',
  ENCOUNTERS: 'mixread_encounters',
  CUSTOM_TERMS: 'mixread_custom_terms',
  REVIEW_DECK: 'mixread_review_deck',
} as const;

export const DEFAULT_LANGUAGE_PAIR: LanguagePair = {
  source: 'zh',
  target: 'en',
};

export const DEFAULT_AI_CUSTOM_PROMPTS: AiCustomPrompts = {
  explainWord: 'Explain contextual meaning, nuance, etymology, and a domain tip in concise Chinese.',
  analyzeSentence: 'Summarize meaning, break down structure, and list 2-4 key terms in concise Chinese.',
  sparseSelect: 'Select up to 3 high-value domain words from the paragraph; avoid code, URLs, and filler.',
};

export const DEFAULT_SETTINGS: ExtensionSettings = {
  enabled: true,
  mode: 'modeB_EnDocKeep',
  density: 3,
  enabledPacks: ['core-zh-en', 'domain-tech'],
  subtleItalic: true,
  showRuby: true,
  accent: 'en-US',
  pausedHosts: [],
  languagePair: DEFAULT_LANGUAGE_PAIR,
  llm: {
    provider: 'google-free',
    apiKey: '',
    baseUrl: '',
    model: '',
  },
  tts: {
    accent: 'en-US',
    rate: 0.96,
    byokEndpoint: '',
    byokApiKey: '',
    byokVoice: 'alloy',
  },
  aiSparseAssist: false,
  aiSelectionToolbar: true,
  aiDomainFocus: 'general',
  aiCustomPrompts: { ...DEFAULT_AI_CUSTOM_PROMPTS },
};

export interface AiWordDeepDive {
  contextMeaning: string;
  nuance: string;
  etymology: string;
  domainTip: string;
  fromCache: boolean;
  redactedCount: number;
  providerId: string;
}

export interface AiSentenceAnalysis {
  summary: string;
  structure: string;
  keyTerms: Array<{ term: string; meaning: string; note?: string }>;
  fromCache: boolean;
  redactedCount: number;
  providerId: string;
}

export interface AiSparseCandidate {
  source: string;
  target: string;
  meaning: string;
  pos: string;
  reading: string;
  reason: string;
}

export interface WebEncounterRecord {
  wordId: string;
  target: string;
  source: string;
  meaning: string;
  reading?: string;
  pos?: string;
  sentence: string;
  url: string;
  title: string;
  seenAtMillis: number;
  tapped?: boolean;
  encounterCount?: number;
}

export interface ReviewDeckItem {
  attemptId: string;
  wordId: string;
  target: string;
  source: string;
  meaning: string;
  reading?: string;
  snippet: string;
  highlightStart: number;
  highlightEnd: number;
  url: string;
  title: string;
  isReinforcement: boolean;
  familiar: boolean;
  options: Array<{ id: string; meaning: string; isCorrect: boolean }>;
}

export interface ReviewDeckState {
  items: ReviewDeckItem[];
  currentIndex: number;
  reinforcedWordIds: string[];
  answeredCount: number;
  correctCount: number;
  skipped: boolean;
  completed: boolean;
  createdAtMillis: number;
}

export interface CustomTermRecord {
  id: string;
  source: string;
  target: string;
  meaning: string;
  pos: string;
  reading: string;
  domain: DomainFocus;
  createdAtMillis: number;
}

export type ProtectedReason =
  | 'url'
  | 'email'
  | 'code-identifier'
  | 'compound-shield'
  | 'courtesy-name';

export interface ProtectedSpan {
  readonly start: number;
  readonly end: number;
  readonly reason: ProtectedReason;
  /**
   * When true, only matches strictly shorter than `[start, end)` are suppressed
   * (e.g. `水` inside `水平`, `长生` inside `字长生`), matching Lean 4 & Kotlin semantics.
   */
  readonly strictEnclosing: boolean;
}

export interface MatchHit {
  readonly start: number;
  readonly end: number;
  readonly matchedText: string;
  readonly entry: WordEntry;
}

export type WordSortKey = 'tier' | 'length' | 'alpha' | 'dormant';

export type RuntimeRequest =
  | {
      type: 'TRANSLATE';
      text: string;
      sourceLang: string;
      targetLang: string;
      preserveTerms?: string[];
    }
  | {
      type: 'EXPLAIN_CONTEXT';
      word: string;
      sentence: string;
    }
  | {
      type: 'DEFER_EASY';
      wordId: string;
    }
  | {
      type: 'RECORD_REVIEW';
      wordId: string;
      rating: FsrsRatingValue;
      isReinforcement?: boolean;
    }
  | {
      type: 'SET_VISIBILITY';
      wordId: string;
      status: WordVisibilityStatus;
    }
  | {
      type: 'AI_WORD_DEEP_DIVE';
      word: string;
      source?: string;
      sentence: string;
      domainFocus?: DomainFocus;
    }
  | {
      type: 'AI_ANALYZE_SENTENCE';
      selection: string;
      pageContext?: string;
      domainFocus?: DomainFocus;
    }
  | {
      type: 'AI_SPARSE_SELECT';
      paragraph: string;
      lang: string;
      maxCount?: number;
      domainFocus?: DomainFocus;
      existingTargets?: string[];
    }
  | {
      type: 'RECORD_ENCOUNTER';
      encounter: Omit<WebEncounterRecord, 'encounterCount'>;
    }
  | {
      type: 'GET_ENCOUNTERS';
    }
  | {
      type: 'GET_REVIEW_DECK';
      targetSize?: number;
      forceNew?: boolean;
    }
  | {
      type: 'GRADE_REVIEW_CARD';
      attemptId: string;
      wordId: string;
      known: boolean;
      isReinforcement: boolean;
    }
  | {
      type: 'SKIP_REVIEW_DECK';
    }
  | {
      type: 'ADD_CUSTOM_TERM';
      entry: {
        source: string;
        target: string;
        meaning: string;
        pos?: string;
        reading?: string;
        domain?: DomainFocus;
      };
    }
  | {
      type: 'GET_CUSTOM_TERMS';
    }
  | {
      type: 'REMOVE_CUSTOM_TERM';
      id: string;
    };

export interface RuntimeResponse<T = unknown> {
  ok: boolean;
  data?: T;
  error?: string;
  offlineFallback?: boolean;
}

/**
 * Minimal cross-browser MV3 WebExtension API surface (Chrome / Edge / Firefox)
 * avoiding heavy external `@types/chrome` dependencies.
 */
export interface WebExtStorageArea {
  get(keys?: string | string[] | Record<string, unknown> | null): Promise<Record<string, unknown>>;
  set(items: Record<string, unknown>): Promise<void>;
}

export interface WebExtRuntime {
  sendMessage<T = unknown>(message: unknown): Promise<T>;
  openOptionsPage(): Promise<void> | void;
  onInstalled?: {
    addListener(cb: () => void): void;
  };
  onMessage?: {
    addListener(
      cb: (
        message: unknown,
        sender: unknown,
        sendResponse: (response?: unknown) => void,
      ) => boolean | void,
    ): void;
  };
}

export interface WebExtTabs {
  query(queryInfo: { active?: boolean; currentWindow?: boolean }): Promise<Array<{ id?: number; url?: string }>>;
}

export interface WebExtApi {
  storage?: {
    local: WebExtStorageArea;
    onChanged?: {
      addListener(cb: (changes: Record<string, { oldValue?: unknown; newValue?: unknown }>, areaName: string) => void): void;
    };
  };
  runtime?: WebExtRuntime;
  tabs?: WebExtTabs;
}

export function getWebExtApi(): WebExtApi | undefined {
  const g = globalThis as unknown as { browser?: WebExtApi; chrome?: WebExtApi };
  return g.browser ?? g.chrome;
}

export function mergeSettings(raw: unknown): ExtensionSettings {
  if (!raw || typeof raw !== 'object') {
    return structuredClone(DEFAULT_SETTINGS);
  }
  const obj = raw as Partial<ExtensionSettings>;
  const validPacks: PackId[] = ['core-zh-en', 'domain-tech', 'domain-ecommerce', 'domain-academic'];
  const enabledPacks = Array.isArray(obj.enabledPacks)
    ? obj.enabledPacks.filter((p): p is PackId => validPacks.includes(p as PackId))
    : [...DEFAULT_SETTINGS.enabledPacks];

  const density =
    typeof obj.density === 'number' && Number.isFinite(obj.density)
      ? Math.max(1, Math.min(5, Math.round(obj.density)))
      : DEFAULT_SETTINGS.density;

  const accent = obj.accent === 'en-GB' ? 'en-GB' : 'en-US';
  const mode: WebMode =
    obj.mode === 'modeA_ZhToTarget' ||
    obj.mode === 'modeB_EnDocKeep' ||
    obj.mode === 'modeC_LightTranslateKeep'
      ? obj.mode
      : DEFAULT_SETTINGS.mode;

  const validProviders: TranslationProviderId[] = [
    'google-free',
    'chrome-builtin',
    'openai',
    'deepseek',
    'openrouter',
    'anthropic',
    'gemini',
    'ollama',
  ];
  const llmProvider: TranslationProviderId =
    obj.llm?.provider && validProviders.includes(obj.llm.provider)
      ? obj.llm.provider
      : DEFAULT_SETTINGS.llm.provider;

  const validDomains: DomainFocus[] = ['general', 'tech', 'ecommerce', 'academic'];
  const aiDomainFocus: DomainFocus =
    obj.aiDomainFocus && validDomains.includes(obj.aiDomainFocus)
      ? obj.aiDomainFocus
      : DEFAULT_SETTINGS.aiDomainFocus;

  const rawPrompts = obj.aiCustomPrompts;
  const aiCustomPrompts: AiCustomPrompts = {
    explainWord:
      typeof rawPrompts?.explainWord === 'string'
        ? rawPrompts.explainWord
        : DEFAULT_AI_CUSTOM_PROMPTS.explainWord,
    analyzeSentence:
      typeof rawPrompts?.analyzeSentence === 'string'
        ? rawPrompts.analyzeSentence
        : DEFAULT_AI_CUSTOM_PROMPTS.analyzeSentence,
    sparseSelect:
      typeof rawPrompts?.sparseSelect === 'string'
        ? rawPrompts.sparseSelect
        : DEFAULT_AI_CUSTOM_PROMPTS.sparseSelect,
  };

  return {
    enabled: typeof obj.enabled === 'boolean' ? obj.enabled : DEFAULT_SETTINGS.enabled,
    mode,
    density,
    enabledPacks,
    subtleItalic:
      typeof obj.subtleItalic === 'boolean' ? obj.subtleItalic : DEFAULT_SETTINGS.subtleItalic,
    showRuby: typeof obj.showRuby === 'boolean' ? obj.showRuby : DEFAULT_SETTINGS.showRuby,
    accent,
    pausedHosts: Array.isArray(obj.pausedHosts)
      ? obj.pausedHosts.filter((h): h is string => typeof h === 'string' && h.length > 0)
      : [],
    languagePair:
      obj.languagePair &&
      typeof obj.languagePair.source === 'string' &&
      typeof obj.languagePair.target === 'string'
        ? { source: obj.languagePair.source, target: obj.languagePair.target }
        : { ...DEFAULT_LANGUAGE_PAIR },
    llm: {
      provider: llmProvider,
      apiKey: typeof obj.llm?.apiKey === 'string' ? obj.llm.apiKey : '',
      baseUrl: typeof obj.llm?.baseUrl === 'string' ? obj.llm.baseUrl : '',
      model: typeof obj.llm?.model === 'string' ? obj.llm.model : '',
    },
    tts: {
      accent: obj.tts?.accent === 'en-GB' ? 'en-GB' : accent,
      rate:
        typeof obj.tts?.rate === 'number' && Number.isFinite(obj.tts.rate)
          ? Math.max(0.6, Math.min(1.5, obj.tts.rate))
          : DEFAULT_SETTINGS.tts.rate,
      byokEndpoint: typeof obj.tts?.byokEndpoint === 'string' ? obj.tts.byokEndpoint : '',
      byokApiKey: typeof obj.tts?.byokApiKey === 'string' ? obj.tts.byokApiKey : '',
      byokVoice: typeof obj.tts?.byokVoice === 'string' && obj.tts.byokVoice ? obj.tts.byokVoice : 'alloy',
    },
    aiSparseAssist:
      typeof obj.aiSparseAssist === 'boolean'
        ? obj.aiSparseAssist
        : DEFAULT_SETTINGS.aiSparseAssist,
    aiSelectionToolbar:
      typeof obj.aiSelectionToolbar === 'boolean'
        ? obj.aiSelectionToolbar
        : DEFAULT_SETTINGS.aiSelectionToolbar,
    aiDomainFocus,
    aiCustomPrompts,
  };
}
