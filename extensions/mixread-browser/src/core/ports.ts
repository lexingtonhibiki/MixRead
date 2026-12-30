import type { ByokLlmConfig, TtsConfig } from './types.ts';
import { SafeRemoteTranslationGateway, defaultPiiRedactor } from './piiRedactor.ts';

export interface TranslationRequest {
  readonly text: string;
  readonly sourceLang: string;
  readonly targetLang: string;
  /** Optional inline placeholder tokens or terms to keep verbatim. */
  readonly preserveTerms?: readonly string[];
}

export interface TranslationResult {
  readonly translatedText: string;
  readonly providerId: string;
  readonly fromCache?: boolean;
  readonly redactedCount?: number;
}

export interface TranslationPort {
  readonly providerId: string;
  readonly isLocal: boolean;
  translate(request: TranslationRequest): Promise<TranslationResult>;
}

export interface TtsPort {
  readonly providerId: string;
  readonly isLocal: boolean;
  speak(text: string, locale: 'en-US' | 'en-GB', rate?: number): Promise<void>;
  stop(): void;
}

export type FetchLike = (input: string, init?: RequestInit) => Promise<Response>;

/**
 * Strictly validates that a URL targets local loopback only (`127.0.0.1`, `localhost`, `[::1]`).
 * Prevents non-local endpoints from ever bypassing `SafeRemoteTranslationGateway` redaction.
 */
export function isLoopbackUrl(urlStr: string): boolean {
  try {
    const parsed = new URL(urlStr);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return false;
    const host = parsed.hostname.toLowerCase();
    return host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1';
  } catch {
    return false;
  }
}

/**
 * Adapter 1: Google Free public translate endpoint (zero API key required, remote -> PII-redacted).
 */
export class GoogleFreeTranslationAdapter implements TranslationPort {
  readonly providerId = 'google-free';
  readonly isLocal = false;

  constructor(private readonly fetchImpl: FetchLike = globalThis.fetch.bind(globalThis)) {}

  async translate(request: TranslationRequest): Promise<TranslationResult> {
    const params = new URLSearchParams({
      client: 'gtx',
      sl: request.sourceLang || 'auto',
      tl: request.targetLang || 'zh-CN',
      dt: 't',
      q: request.text,
    });
    const url = `https://translate.googleapis.com/translate_a/single?${params.toString()}`;
    const res = await this.fetchImpl(url, { method: 'GET' });
    if (!res.ok) {
      throw new Error(`Google Free translate failed: HTTP ${res.status}`);
    }
    const payload = (await res.json()) as unknown;
    const translatedText = parseGoogleFreeResponse(payload);
    return { translatedText, providerId: this.providerId };
  }
}

function parseGoogleFreeResponse(payload: unknown): string {
  if (!Array.isArray(payload) || !Array.isArray(payload[0])) {
    return '';
  }
  const segments: string[] = [];
  for (const item of payload[0] as unknown[]) {
    if (Array.isArray(item) && typeof item[0] === 'string') {
      segments.push(item[0]);
    }
  }
  return segments.join('');
}

interface ChromeTranslatorInstance {
  translate(input: string): Promise<string>;
  destroy?: () => void;
}

interface ChromeBuiltInTranslationGlobal {
  translation?: {
    canTranslate?: (opts: { sourceLanguage: string; targetLanguage: string }) => Promise<string>;
    createTranslator?: (opts: {
      sourceLanguage: string;
      targetLanguage: string;
    }) => Promise<ChromeTranslatorInstance>;
  };
  ai?: {
    translator?: {
      create?: (opts: {
        sourceLanguage: string;
        targetLanguage: string;
      }) => Promise<ChromeTranslatorInstance>;
    };
  };
}

/**
 * Adapter 2: Chrome Built-in AI (`window.translation` / `window.ai.translator`), strictly local.
 */
export class ChromeBuiltInTranslationAdapter implements TranslationPort {
  readonly providerId = 'chrome-builtin';
  readonly isLocal = true;

  async translate(request: TranslationRequest): Promise<TranslationResult> {
    const g = globalThis as unknown as ChromeBuiltInTranslationGlobal;
    const opts = {
      sourceLanguage: request.sourceLang.split('-')[0] || 'en',
      targetLanguage: request.targetLang.split('-')[0] || 'zh',
    };

    let translator: ChromeTranslatorInstance | undefined;
    if (g.translation?.createTranslator) {
      translator = await g.translation.createTranslator(opts);
    } else if (g.ai?.translator?.create) {
      translator = await g.ai.translator.create(opts);
    } else {
      throw new Error('Chrome Built-in AI window.translation API is not available in this browser');
    }

    try {
      const translatedText = await translator.translate(request.text);
      return { translatedText, providerId: this.providerId };
    } finally {
      translator.destroy?.();
    }
  }
}

function buildTranslationSystemPrompt(request: TranslationRequest): string {
  return [
    `Translate the user's text from ${request.sourceLang} to natural, concise ${request.targetLang}.`,
    'Preserve any placeholder tokens like [[MR_KEEP_0]] or [[MIXREAD_PII_0]] verbatim without altering brackets or numbers.',
    'Output ONLY the translated text with no commentary or quotes.',
  ].join(' ');
}

/**
 * Adapter 3: OpenAI-compatible BYOK adapter (OpenAI / DeepSeek / local Ollama loopback).
 */
export class OpenAiCompatibleTranslationAdapter implements TranslationPort {
  readonly providerId: string;
  readonly isLocal: boolean;
  private readonly endpointUrl: string;
  private readonly model: string;

  constructor(
    private readonly config: ByokLlmConfig,
    private readonly fetchImpl: FetchLike = globalThis.fetch.bind(globalThis),
  ) {
    this.providerId = config.provider;
    const defaultBase =
      config.provider === 'deepseek'
        ? 'https://api.deepseek.com/v1'
        : config.provider === 'ollama'
          ? 'http://127.0.0.1:11434/v1'
          : 'https://api.openai.com/v1';
    const base = (config.baseUrl.trim() || defaultBase).replace(/\/+$/, '');
    this.endpointUrl = base.endsWith('/chat/completions') ? base : `${base}/chat/completions`;
    this.isLocal = config.provider === 'ollama' && isLoopbackUrl(this.endpointUrl);
    this.model =
      config.model.trim() ||
      (config.provider === 'deepseek'
        ? 'deepseek-chat'
        : config.provider === 'ollama'
          ? 'qwen2.5:7b'
          : 'gpt-4o-mini');
  }

  async translate(request: TranslationRequest): Promise<TranslationResult> {
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
    };
    if (this.config.apiKey.trim()) {
      headers.Authorization = `Bearer ${this.config.apiKey.trim()}`;
    }

    const res = await this.fetchImpl(this.endpointUrl, {
      method: 'POST',
      headers,
      body: JSON.stringify({
        model: this.model,
        temperature: 0.2,
        messages: [
          { role: 'system', content: buildTranslationSystemPrompt(request) },
          { role: 'user', content: request.text },
        ],
      }),
    });

    if (!res.ok) {
      throw new Error(`${this.providerId} translate failed: HTTP ${res.status}`);
    }
    const data = (await res.json()) as {
      choices?: Array<{ message?: { content?: string } }>;
    };
    const translatedText = data.choices?.[0]?.message?.content?.trim() ?? '';
    return { translatedText, providerId: this.providerId };
  }
}

/**
 * Adapter 4: Anthropic BYOK adapter (`/v1/messages`, remote -> PII-redacted).
 */
export class AnthropicTranslationAdapter implements TranslationPort {
  readonly providerId = 'anthropic';
  readonly isLocal = false;

  constructor(
    private readonly config: ByokLlmConfig,
    private readonly fetchImpl: FetchLike = globalThis.fetch.bind(globalThis),
  ) {}

  async translate(request: TranslationRequest): Promise<TranslationResult> {
    const base = (this.config.baseUrl.trim() || 'https://api.anthropic.com/v1').replace(/\/+$/, '');
    const url = base.endsWith('/messages') ? base : `${base}/messages`;
    const model = this.config.model.trim() || 'claude-3-5-haiku-latest';

    const res = await this.fetchImpl(url, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'x-api-key': this.config.apiKey.trim(),
        'anthropic-version': '2023-06-01',
      },
      body: JSON.stringify({
        model,
        max_tokens: 1024,
        system: buildTranslationSystemPrompt(request),
        messages: [{ role: 'user', content: request.text }],
      }),
    });
    if (!res.ok) {
      throw new Error(`Anthropic translate failed: HTTP ${res.status}`);
    }
    const data = (await res.json()) as {
      content?: Array<{ type?: string; text?: string }>;
    };
    const textPart = data.content?.find((c) => c.type === 'text');
    return {
      translatedText: textPart?.text?.trim() ?? '',
      providerId: this.providerId,
    };
  }
}

/**
 * Adapter 5: Google Gemini BYOK adapter (`generateContent`, remote -> PII-redacted).
 */
export class GeminiTranslationAdapter implements TranslationPort {
  readonly providerId = 'gemini';
  readonly isLocal = false;

  constructor(
    private readonly config: ByokLlmConfig,
    private readonly fetchImpl: FetchLike = globalThis.fetch.bind(globalThis),
  ) {}

  async translate(request: TranslationRequest): Promise<TranslationResult> {
    const model = this.config.model.trim() || 'gemini-2.0-flash-lite';
    const base = (
      this.config.baseUrl.trim() || 'https://generativelanguage.googleapis.com/v1beta'
    ).replace(/\/+$/, '');
    const url = `${base}/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(this.config.apiKey.trim())}`;

    const res = await this.fetchImpl(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        systemInstruction: {
          parts: [{ text: buildTranslationSystemPrompt(request) }],
        },
        contents: [{ role: 'user', parts: [{ text: request.text }] }],
      }),
    });
    if (!res.ok) {
      throw new Error(`Gemini translate failed: HTTP ${res.status}`);
    }
    const data = (await res.json()) as {
      candidates?: Array<{ content?: { parts?: Array<{ text?: string }> } }>;
    };
    const translatedText = data.candidates?.[0]?.content?.parts?.[0]?.text?.trim() ?? '';
    return { translatedText, providerId: this.providerId };
  }
}

export function createTranslationPort(
  config: ByokLlmConfig,
  fetchImpl?: FetchLike,
): TranslationPort {
  switch (config.provider) {
    case 'chrome-builtin':
      return new ChromeBuiltInTranslationAdapter();
    case 'openai':
    case 'deepseek':
    case 'ollama':
      return new OpenAiCompatibleTranslationAdapter(config, fetchImpl);
    case 'anthropic':
      return new AnthropicTranslationAdapter(config, fetchImpl);
    case 'gemini':
      return new GeminiTranslationAdapter(config, fetchImpl);
    case 'google-free':
    default:
      return new GoogleFreeTranslationAdapter(fetchImpl);
  }
}

/**
 * Always wraps the configured translation port in `SafeRemoteTranslationGateway`
 * so zero unredacted PII can ever leave the browser.
 */
export function createTranslationGateway(
  config: ByokLlmConfig,
  fetchImpl?: FetchLike,
): SafeRemoteTranslationGateway {
  return new SafeRemoteTranslationGateway(
    createTranslationPort(config, fetchImpl),
    defaultPiiRedactor,
  );
}

/**
 * Optional BYOK context note generator for the hover card, strictly routed through
 * `SafeRemoteTranslationGateway` so surrounding sentence PII is redacted locally.
 */
export async function explainWordInContext(
  word: string,
  sentence: string,
  config: ByokLlmConfig,
  fetchImpl?: FetchLike,
): Promise<string> {
  if (config.provider === 'google-free' || config.provider === 'chrome-builtin') {
    throw new Error('BYOK LLM provider required for contextual notes');
  }
  const gateway = createTranslationGateway(config, fetchImpl);
  const prompt = `Explain the meaning and nuance of "${word}" in this sentence in concise Chinese (<= 40 chars): ${sentence}`;
  const res = await gateway.translate({
    text: prompt,
    sourceLang: 'en',
    targetLang: 'zh-CN',
  });
  return res.translatedText;
}

/**
 * Strict Web Speech API TTS adapter selecting exact `en-US` or `en-GB` voices
 * (local offline voices prioritized over remote network voices).
 */
export class WebSpeechTtsAdapter implements TtsPort {
  readonly providerId = 'web-speech';
  readonly isLocal = true;

  private selectVoice(locale: 'en-US' | 'en-GB'): SpeechSynthesisVoice | null {
    if (typeof speechSynthesis === 'undefined') return null;
    const voices = speechSynthesis.getVoices();
    if (!voices.length) return null;

    const targetNorm = locale.toLowerCase().replace('_', '-');
    const exactMatches = voices.filter(
      (v) => v.lang.toLowerCase().replace('_', '-') === targetNorm,
    );
    if (exactMatches.length > 0) {
      const localExact = exactMatches.find((v) => v.localService);
      return localExact ?? exactMatches[0] ?? null;
    }

    // Strictly avoid cross-picking US when GB is requested or vice versa if region tag matches prefix
    const prefixMatches = voices.filter((v) =>
      v.lang.toLowerCase().replace('_', '-').startsWith(targetNorm),
    );
    if (prefixMatches.length > 0) {
      return prefixMatches.find((v) => v.localService) ?? prefixMatches[0] ?? null;
    }

    return null;
  }

  async speak(text: string, locale: 'en-US' | 'en-GB', rate = 0.96): Promise<void> {
    if (typeof speechSynthesis === 'undefined' || typeof SpeechSynthesisUtterance === 'undefined') {
      return;
    }
    speechSynthesis.cancel();
    const utterance = new SpeechSynthesisUtterance(text);
    utterance.lang = locale;
    utterance.rate = Math.max(0.6, Math.min(1.5, rate));
    const voice = this.selectVoice(locale);
    if (voice) {
      utterance.voice = voice;
    }
    speechSynthesis.speak(utterance);
  }

  stop(): void {
    if (typeof speechSynthesis !== 'undefined') {
      speechSynthesis.cancel();
    }
  }
}

/**
 * Optional BYOK TTS adapter (OpenAI `/v1/audio/speech` compatible) with seamless
 * fallback to offline `WebSpeechTtsAdapter`.
 */
export class ByokTtsAdapter implements TtsPort {
  readonly providerId = 'byok-tts';
  readonly isLocal: boolean;
  private activeAudio: HTMLAudioElement | null = null;
  private readonly fallback = new WebSpeechTtsAdapter();

  constructor(
    private readonly config: TtsConfig,
    private readonly fetchImpl: FetchLike = globalThis.fetch.bind(globalThis),
  ) {
    this.isLocal = config.byokEndpoint ? isLoopbackUrl(config.byokEndpoint) : true;
  }

  async speak(text: string, locale: 'en-US' | 'en-GB', rate = this.config.rate): Promise<void> {
    const endpoint = this.config.byokEndpoint.trim();
    if (!endpoint) {
      return this.fallback.speak(text, locale, rate);
    }

    try {
      this.stop();
      const headers: Record<string, string> = { 'Content-Type': 'application/json' };
      if (this.config.byokApiKey.trim()) {
        headers.Authorization = `Bearer ${this.config.byokApiKey.trim()}`;
      }
      const res = await this.fetchImpl(endpoint, {
        method: 'POST',
        headers,
        body: JSON.stringify({
          model: 'tts-1',
          voice: this.config.byokVoice || 'alloy',
          input: text,
          speed: rate,
        }),
      });
      if (!res.ok) {
        throw new Error(`BYOK TTS HTTP ${res.status}`);
      }
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const audio = new Audio(url);
      this.activeAudio = audio;
      audio.onended = () => URL.revokeObjectURL(url);
      await audio.play();
    } catch {
      return this.fallback.speak(text, locale, rate);
    }
  }

  stop(): void {
    if (this.activeAudio) {
      this.activeAudio.pause();
      this.activeAudio = null;
    }
    this.fallback.stop();
  }
}

export function createTtsPort(config: TtsConfig, fetchImpl?: FetchLike): TtsPort {
  if (config.byokEndpoint.trim()) {
    return new ByokTtsAdapter(config, fetchImpl);
  }
  return new WebSpeechTtsAdapter();
}
