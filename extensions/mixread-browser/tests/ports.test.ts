import { describe, expect, it, vi, afterEach } from 'vitest';
import {
  AnthropicTranslationAdapter,
  ChromeBuiltInTranslationAdapter,
  createTranslationGateway,
  GeminiTranslationAdapter,
  GoogleFreeTranslationAdapter,
  OpenAiCompatibleTranslationAdapter,
  WebSpeechTtsAdapter,
  type FetchLike,
} from '../src/core/ports.ts';
import { handleRuntimeRequest } from '../src/background/index.ts';
import { FsrsRating, STORAGE_KEYS, type FsrsCardState } from '../src/core/types.ts';

function mockJsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('TranslationPort adapters, WebSpeechTtsAdapter & background handler', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    const g = globalThis as Record<string, unknown>;
    delete g.translation;
    delete g.speechSynthesis;
    delete g.SpeechSynthesisUtterance;
    delete g.chrome;
  });

  it('GoogleFreeTranslationAdapter parses segmented translate_a response and redacts PII through gateway', async () => {
    let seenUrl = '';
    const mockFetch: FetchLike = async (url) => {
      seenUrl = url;
      return mockJsonResponse([[['请联系 [[MIXREAD_PII_0]] 获取详情。', 'Contact [[MIXREAD_PII_0]] for details.']]]);
    };

    const gateway = createTranslationGateway(
      { provider: 'google-free', apiKey: '', baseUrl: '', model: '' },
      mockFetch,
    );
    const res = await gateway.translate({
      text: 'Contact sec@company.io for details.',
      sourceLang: 'en',
      targetLang: 'zh-CN',
    });

    expect(seenUrl).toContain('translate.googleapis.com');
    expect(seenUrl).not.toContain('sec@company.io');
    expect(res.translatedText).toBe('请联系 sec@company.io 获取详情。');
    expect(res.redactedCount).toBe(1);
  });

  it('ChromeBuiltInTranslationAdapter uses local window.translation API', async () => {
    const destroy = vi.fn();
    (globalThis as Record<string, unknown>).translation = {
      createTranslator: vi.fn().mockResolvedValue({
        translate: vi.fn().mockResolvedValue('本地译文'),
        destroy,
      }),
    };

    const adapter = new ChromeBuiltInTranslationAdapter();
    expect(adapter.isLocal).toBe(true);
    const res = await adapter.translate({
      text: 'Hello local world',
      sourceLang: 'en',
      targetLang: 'zh-CN',
    });
    expect(res.translatedText).toBe('本地译文');
    expect(destroy).toHaveBeenCalledOnce();
  });

  it('supports BYOK OpenAI/DeepSeek/Ollama, Anthropic, and Gemini endpoints', async () => {
    const oaFetch: FetchLike = async () =>
      mockJsonResponse({ choices: [{ message: { content: 'DeepSeek 译文' } }] });
    const deepseek = new OpenAiCompatibleTranslationAdapter(
      { provider: 'deepseek', apiKey: 'sk-test-key', baseUrl: '', model: '' },
      oaFetch,
    );
    expect(deepseek.isLocal).toBe(false);
    expect((await deepseek.translate({ text: 'hi', sourceLang: 'en', targetLang: 'zh-CN' })).translatedText).toBe(
      'DeepSeek 译文',
    );

    const anthropicFetch: FetchLike = async () =>
      mockJsonResponse({ content: [{ type: 'text', text: 'Claude 译文' }] });
    const anthropic = new AnthropicTranslationAdapter(
      { provider: 'anthropic', apiKey: 'sk-ant-key', baseUrl: '', model: '' },
      anthropicFetch,
    );
    expect((await anthropic.translate({ text: 'hi', sourceLang: 'en', targetLang: 'zh-CN' })).translatedText).toBe(
      'Claude 译文',
    );

    const geminiFetch: FetchLike = async () =>
      mockJsonResponse({
        candidates: [{ content: { parts: [{ text: 'Gemini 译文' }] } }],
      });
    const gemini = new GeminiTranslationAdapter(
      { provider: 'gemini', apiKey: 'AIza-key', baseUrl: '', model: '' },
      geminiFetch,
    );
    expect((await gemini.translate({ text: 'hi', sourceLang: 'en', targetLang: 'zh-CN' })).translatedText).toBe(
      'Gemini 译文',
    );
  });

  it('WebSpeechTtsAdapter strictly selects exact en-US vs en-GB local voices', async () => {
    const spoken: Array<{ text: string; lang: string; voice?: { name: string; lang: string } }> = [];
    const usVoice = { name: 'US Local', lang: 'en-US', localService: true };
    const gbVoice = { name: 'UK Local', lang: 'en-GB', localService: true };

    class FakeUtterance {
      text: string;
      lang = '';
      rate = 1;
      voice: { name: string; lang: string } | undefined;
      constructor(text: string) {
        this.text = text;
      }
    }

    (globalThis as Record<string, unknown>).SpeechSynthesisUtterance = FakeUtterance;
    (globalThis as Record<string, unknown>).speechSynthesis = {
      getVoices: () => [usVoice, gbVoice],
      cancel: vi.fn(),
      speak: (u: FakeUtterance) => {
        spoken.push({ text: u.text, lang: u.lang, voice: u.voice });
      },
    };

    const tts = new WebSpeechTtsAdapter();
    await tts.speak('latency', 'en-GB', 0.95);
    await tts.speak('idempotent', 'en-US', 1.0);

    expect(spoken[0]?.lang).toBe('en-GB');
    expect(spoken[0]?.voice?.name).toBe('UK Local');
    expect(spoken[1]?.lang).toBe('en-US');
    expect(spoken[1]?.voice?.name).toBe('US Local');
  });

  it('background handleRuntimeRequest persists DEFER_EASY and enforces isReinforcement invariance', async () => {
    const memStore: Record<string, unknown> = {};
    (globalThis as Record<string, unknown>).chrome = {
      storage: {
        local: {
          get: async (key?: string | string[]) => {
            if (typeof key === 'string') return { [key]: memStore[key] };
            return { ...memStore };
          },
          set: async (items: Record<string, unknown>) => {
            Object.assign(memStore, items);
          },
        },
      },
    };

    const revRes = await handleRuntimeRequest({
      type: 'RECORD_REVIEW',
      wordId: 'tech:latency',
      rating: FsrsRating.AGAIN,
      isReinforcement: false,
    });
    expect(revRes.ok).toBe(true);
    const afterAgain = revRes.data as FsrsCardState;
    expect(afterAgain.lapses).toBe(1);

    // Reinforcement review MUST NOT change mastery
    const reinfRes = await handleRuntimeRequest({
      type: 'RECORD_REVIEW',
      wordId: 'tech:latency',
      rating: FsrsRating.EASY,
      isReinforcement: true,
    });
    expect(reinfRes.ok).toBe(true);
    expect(reinfRes.data).toEqual(afterAgain);

    // DEFER_EASY puts word into finite DORMANT state in local storage
    const deferRes = await handleRuntimeRequest({
      type: 'DEFER_EASY',
      wordId: 'tech:latency',
    });
    expect(deferRes.ok).toBe(true);
    const deferred = deferRes.data as FsrsCardState;
    expect(deferred.status).toBe('DORMANT');

    const storedCards = memStore[STORAGE_KEYS.CARDS] as Record<string, FsrsCardState>;
    expect(storedCards['tech:latency']?.status).toBe('DORMANT');
  });

  it('GoogleFreeTranslationAdapter throws cleanly on HTTP failure', async () => {
    const adapter = new GoogleFreeTranslationAdapter(async () => new Response('err', { status: 429 }));
    await expect(
      adapter.translate({ text: 'hello', sourceLang: 'en', targetLang: 'zh-CN' }),
    ).rejects.toThrow('HTTP 429');
  });
});
