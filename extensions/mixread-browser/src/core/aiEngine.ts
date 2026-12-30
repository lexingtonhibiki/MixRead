import { defaultPiiRedactor, SafeRemoteTranslationGateway } from './piiRedactor.ts';
import {
  createTranslationGateway,
  createTranslationPort,
  isLoopbackUrl,
  OpenAiCompatibleTranslationAdapter,
  type FetchLike,
  type TranslationPort,
  type TranslationRequest,
  type TranslationResult,
} from './ports.ts';
import {
  BoundedLruCache,
  MAX_WORDS_PER_PARAGRAPH,
  sanitizeAiSparseCandidates,
} from './aiSparseSelector.ts';
import {
  DEFAULT_AI_CUSTOM_PROMPTS,
  type AiSentenceAnalysis,
  type AiSparseCandidate,
  type AiWordDeepDive,
  type ByokLlmConfig,
  type DomainFocus,
  type ExtensionSettings,
} from './types.ts';

/** Bounded LRU cache cap (`AiGatewaySafety.lean` `bounded_lru_cache_invariant`). */
export const MAX_AI_CACHE_ENTRIES = 200;

export type AiFallbackErrorCode = 'UNCONFIGURED' | 'HTTP_ERROR' | 'NETWORK_ERROR' | 'UNAVAILABLE';

/**
 * Typed offline-fallback error so background handlers return
 * `{ ok: false, error, offlineFallback: true }` cleanly without blocking reading.
 */
export class AiFallbackError extends Error {
  readonly offlineFallback = true as const;
  readonly code: AiFallbackErrorCode;
  readonly providerId: string;
  readonly status?: number;

  constructor(
    message: string,
    options: { code: AiFallbackErrorCode; providerId: string; status?: number },
  ) {
    super(message);
    this.name = 'AiFallbackError';
    this.code = options.code;
    this.providerId = options.providerId;
    this.status = options.status;
  }
}

export interface AiWordDeepDiveRequest {
  word: string;
  source?: string;
  sentence: string;
  domainFocus?: DomainFocus;
}

export interface AiAnalyzeSentenceRequest {
  selection: string;
  pageContext?: string;
  domainFocus?: DomainFocus;
}

export interface AiSparseSelectRequest {
  paragraph: string;
  lang: string;
  maxCount?: number;
  domainFocus?: DomainFocus;
  existingTargets?: readonly string[];
}

export interface AiSparseSelectResult {
  candidates: AiSparseCandidate[];
  fromCache: boolean;
  redactedCount: number;
  offlineFallback?: boolean;
}

const DOMAIN_HINTS: Record<DomainFocus, string> = {
  general: 'general reading (通用)',
  tech: 'software engineering & technical docs (程序员/技术文档)',
  ecommerce: 'cross-border e-commerce & conversion (跨境电商)',
  academic: 'academic writing & research papers (学术写作)',
};

const OPENAI_DEFAULTS: Record<string, readonly [base: string, model: string]> = {
  openai: ['https://api.openai.com/v1', 'gpt-4o-mini'],
  deepseek: ['https://api.deepseek.com/v1', 'deepseek-chat'],
  openrouter: ['https://openrouter.ai/api/v1', 'openai/gpt-4o-mini'],
  ollama: ['http://127.0.0.1:11434/v1', 'qwen2.5:7b'],
};

const aiCache = new BoundedLruCache<unknown>(MAX_AI_CACHE_ENTRIES);

export function clearAiCache(): void {
  aiCache.clear();
}

export function getAiCacheSize(): number {
  return aiCache.size;
}

interface ChromePromptSession {
  prompt(input: string): Promise<string>;
  destroy?: () => void;
}

interface ChromeAiGlobal {
  LanguageModel?: { create?: (opts?: { systemPrompt?: string }) => Promise<ChromePromptSession> };
  ai?: {
    languageModel?: { create?: (opts?: { systemPrompt?: string }) => Promise<ChromePromptSession> };
    translator?: { create?: (opts: { sourceLanguage: string; targetLanguage: string }) => Promise<unknown> };
  };
  translation?: {
    createTranslator?: (opts: { sourceLanguage: string; targetLanguage: string }) => Promise<unknown>;
  };
}

export function isChromeBuiltinAiAvailable(): boolean {
  const g = globalThis as unknown as ChromeAiGlobal;
  return Boolean(
    g.LanguageModel?.create ||
      g.ai?.languageModel?.create ||
      g.translation?.createTranslator ||
      g.ai?.translator?.create,
  );
}

/**
 * True when configured for local Chrome Built-in AI (when available), Ollama, or
 * a remote BYOK LLM provider with a non-empty `apiKey`.
 */
export function isAiConfigured(config: ByokLlmConfig): boolean {
  if (config.provider === 'chrome-builtin') return isChromeBuiltinAiAvailable();
  if (config.provider === 'ollama') return true;
  if (config.provider === 'google-free') return false;
  return config.apiKey.trim().length > 0;
}

/**
 * Translation gateway extending `createTranslationGateway` with OpenRouter support
 * while keeping `SafeRemoteTranslationGateway` + `defaultPiiRedactor` mandatory.
 */
export function createAiTranslationGateway(
  config: ByokLlmConfig,
  fetchImpl?: FetchLike,
): SafeRemoteTranslationGateway {
  if (config.provider === 'openrouter') {
    const [defBase, defModel] = OPENAI_DEFAULTS.openrouter!;
    return new SafeRemoteTranslationGateway(
      new OpenAiCompatibleTranslationAdapter(
        {
          ...config,
          baseUrl: config.baseUrl.trim() || defBase,
          model: config.model.trim() || defModel,
        },
        fetchImpl,
      ),
      defaultPiiRedactor,
    );
  }
  return createTranslationGateway(config, fetchImpl);
}

function resolveOpenAi(config: ByokLlmConfig): { url: string; model: string; isLocal: boolean } {
  const [defBase, defModel] = OPENAI_DEFAULTS[config.provider] ?? OPENAI_DEFAULTS.openai!;
  const base = (config.baseUrl.trim() || defBase).replace(/\/+$/, '');
  const url = base.endsWith('/chat/completions') ? base : `${base}/chat/completions`;
  return {
    url,
    model: config.model.trim() || defModel,
    isLocal: config.provider === 'ollama' && isLoopbackUrl(url),
  };
}

class AiStructuredPromptPort implements TranslationPort {
  readonly providerId: string;
  readonly isLocal: boolean;
  private readonly systemPrompt: string;

  constructor(
    private readonly config: ByokLlmConfig,
    systemPrompt: string,
    private readonly fetchImpl: FetchLike = globalThis.fetch.bind(globalThis),
  ) {
    this.providerId = config.provider;
    this.isLocal =
      config.provider === 'chrome-builtin' ||
      (config.provider === 'ollama' && resolveOpenAi(config).isLocal);
    this.systemPrompt = this.isLocal
      ? systemPrompt
      : defaultPiiRedactor.redact(systemPrompt).masked;
  }

  async translate(request: TranslationRequest): Promise<TranslationResult> {
    const { provider } = this.config;
    if (provider === 'chrome-builtin') return this.callChromeBuiltin(request);
    if (provider === 'anthropic') return this.callAnthropic(request);
    if (provider === 'gemini') return this.callGemini(request);
    if (provider in OPENAI_DEFAULTS) return this.callOpenAi(request);
    throw new AiFallbackError('AI provider not configured', { code: 'UNCONFIGURED', providerId: provider });
  }

  private async callChromeBuiltin(request: TranslationRequest): Promise<TranslationResult> {
    const g = globalThis as unknown as ChromeAiGlobal;
    const factory = g.LanguageModel?.create ?? g.ai?.languageModel?.create;
    if (factory) {
      const session = await factory({ systemPrompt: this.systemPrompt });
      try {
        return { translatedText: (await session.prompt(request.text)).trim(), providerId: this.providerId };
      } finally {
        session.destroy?.();
      }
    }
    if (g.translation?.createTranslator || g.ai?.translator?.create) {
      return createTranslationPort(this.config, this.fetchImpl).translate(request);
    }
    throw new AiFallbackError('Chrome Built-in AI unavailable', {
      code: 'UNAVAILABLE',
      providerId: this.providerId,
    });
  }

  private async callOpenAi(request: TranslationRequest): Promise<TranslationResult> {
    const { url, model } = resolveOpenAi(this.config);
    const headers: Record<string, string> = { 'Content-Type': 'application/json' };
    const key = this.config.apiKey.trim();
    if (key) headers.Authorization = `Bearer ${key}`;
    if (this.config.provider === 'openrouter') {
      headers['HTTP-Referer'] = 'https://mixread.app';
      headers['X-Title'] = 'MixRead';
    }
    const res = await this.safeFetch(url, headers, {
      model,
      temperature: 0.2,
      messages: [
        { role: 'system', content: this.systemPrompt },
        { role: 'user', content: request.text },
      ],
    });
    const data = (await res.json()) as { choices?: Array<{ message?: { content?: string } }> };
    return { translatedText: data.choices?.[0]?.message?.content?.trim() ?? '', providerId: this.providerId };
  }

  private async callAnthropic(request: TranslationRequest): Promise<TranslationResult> {
    const base = (this.config.baseUrl.trim() || 'https://api.anthropic.com/v1').replace(/\/+$/, '');
    const url = base.endsWith('/messages') ? base : `${base}/messages`;
    const res = await this.safeFetch(
      url,
      {
        'Content-Type': 'application/json',
        'x-api-key': this.config.apiKey.trim(),
        'anthropic-version': '2023-06-01',
      },
      {
        model: this.config.model.trim() || 'claude-3-5-haiku-latest',
        max_tokens: 1024,
        system: this.systemPrompt,
        messages: [{ role: 'user', content: request.text }],
      },
    );
    const data = (await res.json()) as { content?: Array<{ type?: string; text?: string }> };
    const text = data.content?.find((c) => c.type === 'text')?.text?.trim() ?? '';
    return { translatedText: text, providerId: this.providerId };
  }

  private async callGemini(request: TranslationRequest): Promise<TranslationResult> {
    const model = this.config.model.trim() || 'gemini-2.0-flash-lite';
    const base = (
      this.config.baseUrl.trim() || 'https://generativelanguage.googleapis.com/v1beta'
    ).replace(/\/+$/, '');
    const url = `${base}/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(this.config.apiKey.trim())}`;
    const res = await this.safeFetch(url, { 'Content-Type': 'application/json' }, {
      systemInstruction: { parts: [{ text: this.systemPrompt }] },
      contents: [{ role: 'user', parts: [{ text: request.text }] }],
      generationConfig: { temperature: 0.2 },
    });
    const data = (await res.json()) as {
      candidates?: Array<{ content?: { parts?: Array<{ text?: string }> } }>;
    };
    return {
      translatedText: data.candidates?.[0]?.content?.parts?.[0]?.text?.trim() ?? '',
      providerId: this.providerId,
    };
  }

  private async safeFetch(url: string, headers: Record<string, string>, body: unknown): Promise<Response> {
    let res: Response;
    try {
      res = await this.fetchImpl(url, { method: 'POST', headers, body: JSON.stringify(body) });
    } catch (err) {
      throw new AiFallbackError(
        `${this.providerId} network error: ${err instanceof Error ? err.message : String(err)}`,
        { code: 'NETWORK_ERROR', providerId: this.providerId },
      );
    }
    if (!res.ok) {
      throw new AiFallbackError(`${this.providerId} request failed: HTTP ${res.status}`, {
        code: 'HTTP_ERROR',
        providerId: this.providerId,
        status: res.status,
      });
    }
    return res;
  }
}

async function runGatewayPrompt(
  config: ByokLlmConfig,
  systemPrompt: string,
  userPrompt: string,
  fetchImpl?: FetchLike,
): Promise<TranslationResult> {
  if (!isAiConfigured(config)) {
    throw new AiFallbackError(`AI provider "${config.provider}" is not configured`, {
      code: 'UNCONFIGURED',
      providerId: config.provider,
    });
  }
  const gateway = new SafeRemoteTranslationGateway(
    new AiStructuredPromptPort(config, systemPrompt, fetchImpl),
    defaultPiiRedactor,
  );
  try {
    return await gateway.translate({ text: userPrompt, sourceLang: 'auto', targetLang: 'zh-CN' });
  } catch (err) {
    if (err instanceof AiFallbackError) throw err;
    throw new AiFallbackError(err instanceof Error ? err.message : String(err), {
      code: 'NETWORK_ERROR',
      providerId: config.provider,
    });
  }
}

/**
 * Extracts a JSON object/array from raw or fenced ```` ```json ```` text without throwing.
 */
export function extractJsonObject<T = Record<string, unknown>>(raw: string): T | null {
  const s = raw.trim();
  if (!s) return null;
  const parse = (txt: string): T | null => {
    try {
      const v = JSON.parse(txt) as unknown;
      return v !== null && typeof v === 'object' ? (v as T) : null;
    } catch {
      return null;
    }
  };
  if (s[0] === '{' || s[0] === '[') {
    const direct = parse(s);
    if (direct !== null) return direct;
  }
  const fence = s.match(/```(?:json)?\s*([\s\S]*?)```/i);
  if (fence?.[1]) {
    const hit = parse(fence[1].trim());
    if (hit !== null) return hit;
  }
  const fb = s.indexOf('{');
  const fk = s.indexOf('[');
  const start = fb !== -1 && (fk === -1 || fb < fk) ? fb : fk;
  if (start === -1) return null;
  const open = s[start]!;
  const close = open === '{' ? '}' : ']';

  let depth = 0;
  let inStr = false;
  let esc = false;
  for (let i = start; i < s.length; i++) {
    const ch = s[i]!;
    if (esc) {
      esc = false;
      continue;
    }
    if (ch === '\\' && inStr) {
      esc = true;
      continue;
    }
    if (ch === '"') {
      inStr = !inStr;
      continue;
    }
    if (inStr) continue;
    if (ch === open) depth++;
    else if (ch === close && --depth === 0) return parse(s.slice(start, i + 1));
  }
  return null;
}

function plainFallback(raw: string, maxLen = 280): string {
  const t = raw.replace(/```(?:json)?|```/gi, '').replace(/\s+/g, ' ').trim();
  return t.length <= maxLen ? t : `${t.slice(0, maxLen - 1)}…`;
}

function strField(obj: Record<string, unknown>, key: string): string {
  return typeof obj[key] === 'string' ? (obj[key] as string).trim() : '';
}

function cacheHead(kind: string, settings: ExtensionSettings, domain: DomainFocus, prompt: string): string {
  return `${kind}|${settings.llm.provider}|${settings.llm.model}|${domain}|${prompt}`;
}

export async function aiWordDeepDive(
  req: AiWordDeepDiveRequest,
  settings: ExtensionSettings,
  fetchImpl?: FetchLike,
): Promise<AiWordDeepDive> {
  const domain = req.domainFocus ?? settings.aiDomainFocus ?? 'general';
  const prompt = settings.aiCustomPrompts?.explainWord?.trim() || DEFAULT_AI_CUSTOM_PROMPTS.explainWord;
  const word = req.word.trim();
  const source = (req.source ?? '').trim();
  const sentence = req.sentence.trim();
  const key = `${cacheHead('w', settings, domain, prompt)}|${word.toLowerCase()}|${source}|${sentence}`;

  const cached = aiCache.get(key) as AiWordDeepDive | undefined;
  if (cached) return { ...cached, fromCache: true };

  const system = `MixRead bilingual assistant. Domain: ${DOMAIN_HINTS[domain]}. ${prompt} Keep [[MIXREAD_PII_i]] verbatim. Output ONLY JSON: {"contextMeaning":"","nuance":"","etymology":"","domainTip":""}`;
  const user = `Word: ${word}${source ? `\nSource: ${source}` : ''}\nSentence: ${sentence}`;
  const res = await runGatewayPrompt(settings.llm, system, user, fetchImpl);
  const parsed = extractJsonObject<Record<string, unknown>>(res.translatedText);

  const result: AiWordDeepDive =
    parsed && !Array.isArray(parsed)
      ? {
          contextMeaning:
            strField(parsed, 'contextMeaning') ||
            strField(parsed, 'meaning') ||
            plainFallback(res.translatedText),
          nuance: strField(parsed, 'nuance'),
          etymology: strField(parsed, 'etymology'),
          domainTip: strField(parsed, 'domainTip'),
          fromCache: false,
          redactedCount: res.redactedCount ?? 0,
          providerId: res.providerId,
        }
      : {
          contextMeaning: plainFallback(res.translatedText) || word,
          nuance: '',
          etymology: '',
          domainTip: '',
          fromCache: false,
          redactedCount: res.redactedCount ?? 0,
          providerId: res.providerId,
        };

  aiCache.set(key, result);
  return result;
}

export async function aiAnalyzeSentence(
  req: AiAnalyzeSentenceRequest,
  settings: ExtensionSettings,
  fetchImpl?: FetchLike,
): Promise<AiSentenceAnalysis> {
  const domain = req.domainFocus ?? settings.aiDomainFocus ?? 'general';
  const prompt = settings.aiCustomPrompts?.analyzeSentence?.trim() || DEFAULT_AI_CUSTOM_PROMPTS.analyzeSentence;
  const selection = req.selection.trim();
  const ctx = (req.pageContext ?? '').trim();
  const key = `${cacheHead('s', settings, domain, prompt)}|${selection}|${ctx.slice(0, 120)}`;

  const cached = aiCache.get(key) as AiSentenceAnalysis | undefined;
  if (cached) {
    return { ...cached, keyTerms: cached.keyTerms.map((t) => ({ ...t })), fromCache: true };
  }

  const system = `MixRead sentence analyzer. Domain: ${DOMAIN_HINTS[domain]}. ${prompt} Keep [[MIXREAD_PII_i]] verbatim. Output ONLY JSON: {"summary":"","structure":"","keyTerms":[{"term":"","meaning":"","note":""}]}`;
  const user = `Selection: ${selection}${ctx ? `\nContext: ${ctx}` : ''}`;
  const res = await runGatewayPrompt(settings.llm, system, user, fetchImpl);
  const parsed = extractJsonObject<Record<string, unknown>>(res.translatedText);

  let result: AiSentenceAnalysis;
  if (parsed && !Array.isArray(parsed)) {
    const keyTerms: Array<{ term: string; meaning: string; note?: string }> = [];
    if (Array.isArray(parsed.keyTerms)) {
      for (const item of parsed.keyTerms) {
        if (!item || typeof item !== 'object') continue;
        const o = item as Record<string, unknown>;
        const term = strField(o, 'term');
        const meaning = strField(o, 'meaning');
        const note = strField(o, 'note');
        if (term && meaning) keyTerms.push(note ? { term, meaning, note } : { term, meaning });
      }
    }
    result = {
      summary: strField(parsed, 'summary') || plainFallback(res.translatedText),
      structure: strField(parsed, 'structure'),
      keyTerms,
      fromCache: false,
      redactedCount: res.redactedCount ?? 0,
      providerId: res.providerId,
    };
  } else {
    result = {
      summary: plainFallback(res.translatedText),
      structure: '',
      keyTerms: [],
      fromCache: false,
      redactedCount: res.redactedCount ?? 0,
      providerId: res.providerId,
    };
  }

  aiCache.set(key, result);
  return result;
}

export async function aiSelectSparseWords(
  req: AiSparseSelectRequest,
  settings: ExtensionSettings,
  fetchImpl?: FetchLike,
): Promise<AiSparseSelectResult> {
  const paragraph = req.paragraph.trim();
  const maxCount = Math.max(0, Math.min(MAX_WORDS_PER_PARAGRAPH, Math.floor(req.maxCount ?? MAX_WORDS_PER_PARAGRAPH)));
  if (!paragraph || maxCount === 0) return { candidates: [], fromCache: false, redactedCount: 0 };

  const domain = req.domainFocus ?? settings.aiDomainFocus ?? 'general';
  const lang = (req.lang || 'zh').trim().toLowerCase();
  const existingTargets = req.existingTargets ?? [];
  const prompt = settings.aiCustomPrompts?.sparseSelect?.trim() || DEFAULT_AI_CUSTOM_PROMPTS.sparseSelect;
  const key = `${cacheHead('p', settings, domain, prompt)}|${lang}|${paragraph}`;

  const cached = aiCache.get(key) as { candidates: AiSparseCandidate[]; redactedCount: number } | undefined;
  if (cached) {
    return {
      candidates: sanitizeAiSparseCandidates(cached.candidates, paragraph, maxCount, existingTargets),
      fromCache: true,
      redactedCount: cached.redactedCount,
    };
  }

  if (!isAiConfigured(settings.llm)) {
    return { candidates: [], fromCache: false, redactedCount: 0, offlineFallback: true };
  }

  const system = `MixRead sparse word selector. Domain: ${DOMAIN_HINTS[domain]}. Lang: ${lang}, max ${maxCount}. ${prompt} Every source MUST appear verbatim in paragraph; avoid URLs/emails/code. Output ONLY JSON: {"candidates":[{"source":"","target":"","meaning":"","pos":"n.","reading":"","reason":""}]}`;
  const user = `${existingTargets.length ? `Avoid: ${existingTargets.join(', ')}\n` : ''}Paragraph:\n${paragraph}`;

  try {
    const res = await runGatewayPrompt(settings.llm, system, user, fetchImpl);
    const parsed = extractJsonObject<Record<string, unknown> | unknown[]>(res.translatedText);
    const rawList = Array.isArray(parsed)
      ? parsed
      : parsed && Array.isArray(parsed.candidates)
        ? parsed.candidates
        : [];
    const base = sanitizeAiSparseCandidates(rawList, paragraph, MAX_WORDS_PER_PARAGRAPH, []);
    const redactedCount = res.redactedCount ?? 0;
    if (base.length) aiCache.set(key, { candidates: base, redactedCount });
    return {
      candidates: sanitizeAiSparseCandidates(base, paragraph, maxCount, existingTargets),
      fromCache: false,
      redactedCount,
    };
  } catch {
    return { candidates: [], fromCache: false, redactedCount: 0, offlineFallback: true };
  }
}
