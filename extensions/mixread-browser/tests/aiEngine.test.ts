import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  aiAnalyzeSentence,
  AiFallbackError,
  aiSelectSparseWords,
  aiWordDeepDive,
  clearAiCache,
  extractJsonObject,
  getAiCacheSize,
  isAiConfigured,
  MAX_AI_CACHE_ENTRIES,
} from '../src/core/aiEngine.ts';
import {
  buildBatchCacheKey,
  MAX_BATCH_PARAGRAPHS,
  MAX_WORDS_PER_PARAGRAPH,
  sanitizeAiSparseCandidates,
  ViewportAiSparseQueue,
} from '../src/core/aiSparseSelector.ts';
import { handleRuntimeRequest } from '../src/background/index.ts';
import type { FetchLike } from '../src/core/ports.ts';
import {
  DEFAULT_SETTINGS,
  mergeSettings,
  STORAGE_KEYS,
  type AiSentenceAnalysis,
  type AiWordDeepDive,
  type CustomTermRecord,
  type ExtensionSettings,
} from '../src/core/types.ts';

function mockJsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeAiSettings(
  llmOverrides: Partial<ExtensionSettings['llm']> = {},
  extra: Partial<ExtensionSettings> = {},
): ExtensionSettings {
  return {
    ...structuredClone(DEFAULT_SETTINGS),
    ...extra,
    llm: {
      provider: 'openai',
      apiKey: 'sk-user-configured-key-1234567890',
      baseUrl: '',
      model: '',
      ...llmOverrides,
    },
  };
}

describe('aiEngine, aiSparseSelector & AI background handlers', () => {
  beforeEach(() => {
    clearAiCache();
  });

  afterEach(() => {
    clearAiCache();
    vi.restoreAllMocks();
    const g = globalThis as Record<string, unknown>;
    delete g.chrome;
    delete g.LanguageModel;
    delete g.ai;
    delete g.translation;
  });

  it('redacts emails, CN/US phones, credit cards, and API keys BEFORE remote fetch and restores locally', async () => {
    const email = 'ops.lead@acme-corp.io';
    const cnPhone = '13912345678';
    const usPhone = '+1-415-555-0188';
    const card = '4111-2222-3333-4444';
    const secretKey = 'sk-proj-AbCdEfGhIjKlMnOpQrStUvWxYz999999';

    const capturedBodies: string[] = [];
    const mockFetch: FetchLike = async (_url, init) => {
      const bodyStr = String(init?.body ?? '');
      capturedBodies.push(bodyStr);
      // Echo back placeholder in JSON so local restoration is verified end-to-end
      return mockJsonResponse({
        choices: [
          {
            message: {
              content: JSON.stringify({
                contextMeaning: '幂等处理，避免重复扣费',
                nuance: '联系 [[MIXREAD_PII_1]] 时确保同一请求只生效一次',
                etymology: 'idem (相同) + potent (力量)',
                domainTip: '支付与分布式重试接口必配 idempotency key',
              }),
            },
          },
        ],
      });
    };

    const settings = makeAiSettings({ provider: 'openai' }, { aiDomainFocus: 'tech' });
    const sentence = `Contact ${email}, call ${cnPhone} or ${usPhone}, card ${card}, key ${secretKey} for idempotent retries.`;

    const res = await aiWordDeepDive(
      { word: 'idempotent', source: '幂等', sentence },
      settings,
      mockFetch,
    );

    expect(capturedBodies).toHaveLength(1);
    const wire = capturedBodies[0]!;
    expect(wire).not.toContain(email);
    expect(wire).not.toContain(cnPhone);
    expect(wire).not.toContain(usPhone);
    expect(wire).not.toContain(card);
    expect(wire).not.toContain(secretKey);
    expect(wire).toContain('[[MIXREAD_PII_0]]');

    expect(res.redactedCount).toBe(5);
    expect(res.fromCache).toBe(false);
    expect(res.providerId).toBe('openai');
    expect(res.contextMeaning).toContain('幂等');
    // Placeholder restored locally!
    expect(res.nuance).toContain(email);
  });

  it('routes OpenRouter, OpenAI, Gemini, Anthropic, and loopback vs non-loopback Ollama accurately', async () => {
    const calls: Array<{ url: string; headers: Record<string, string>; body: string }> = [];
    const spyFetch: FetchLike = async (url, init) => {
      const headers = (init?.headers ?? {}) as Record<string, string>;
      const body = String(init?.body ?? '');
      calls.push({ url, headers, body });

      if (url.includes('generativelanguage.googleapis.com')) {
        return mockJsonResponse({
          candidates: [
            {
              content: {
                parts: [
                  {
                    text: '```json\n{"summary":"Gemini 句意","structure":"主谓宾","keyTerms":[{"term":"latency","meaning":"延迟"}]}\n```',
                  },
                ],
              },
            },
          ],
        });
      }
      if (url.includes('anthropic.com')) {
        return mockJsonResponse({
          content: [
            {
              type: 'text',
              text: '{"contextMeaning":"Claude 释义","nuance":"细腻","etymology":"词根","domainTip":"建议"}',
            },
          ],
        });
      }
      return mockJsonResponse({
        choices: [
          {
            message: {
              content:
                '{"contextMeaning":"路由成功","nuance":"语境准确","etymology":"拉丁词根","domainTip":"技术提示"}',
            },
          },
        ],
      });
    };

    // 1. OpenRouter -> default https://openrouter.ai/api/v1/chat/completions
    const orRes = await aiWordDeepDive(
      { word: 'backpressure', sentence: 'Apply backpressure to streams.' },
      makeAiSettings({ provider: 'openrouter', apiKey: 'sk-or-v1-test' }),
      spyFetch,
    );
    expect(orRes.providerId).toBe('openrouter');
    expect(calls[0]!.url).toBe('https://openrouter.ai/api/v1/chat/completions');
    expect(calls[0]!.headers['X-Title']).toBe('MixRead');

    // 2. Gemini -> generateContent endpoint + fenced ```json``` extraction
    const gemRes = await aiAnalyzeSentence(
      { selection: 'Reduce tail latency under peak traffic.', domainFocus: 'tech' },
      makeAiSettings({ provider: 'gemini', apiKey: 'AIzaTestKey1234567890' }),
      spyFetch,
    );
    expect(gemRes.providerId).toBe('gemini');
    expect(gemRes.summary).toBe('Gemini 句意');
    expect(gemRes.keyTerms).toEqual([{ term: 'latency', meaning: '延迟' }]);
    expect(calls[1]!.url).toContain('generativelanguage.googleapis.com/v1beta/models/');

    // 3. Anthropic -> /v1/messages
    const antRes = await aiWordDeepDive(
      { word: 'contention', sentence: 'Lock contention slows threads.' },
      makeAiSettings({ provider: 'anthropic', apiKey: 'sk-ant-test-key' }),
      spyFetch,
    );
    expect(antRes.providerId).toBe('anthropic');
    expect(antRes.contextMeaning).toBe('Claude 释义');
    expect(calls[2]!.url).toBe('https://api.anthropic.com/v1/messages');

    // 4. Local loopback Ollama -> isLocal = true, no API key needed, zero redaction
    const localOllamaSettings = makeAiSettings({
      provider: 'ollama',
      apiKey: '',
      baseUrl: 'http://127.0.0.1:11434/v1',
      model: 'qwen2.5:7b',
    });
    expect(isAiConfigured(localOllamaSettings.llm)).toBe(true);
    const localRes = await aiWordDeepDive(
      { word: 'resilient', sentence: 'Email local@dev.io about resilient nodes.' },
      localOllamaSettings,
      spyFetch,
    );
    expect(localRes.redactedCount).toBe(0);
    expect(calls[3]!.url).toBe('http://127.0.0.1:11434/v1/chat/completions');
    expect(calls[3]!.body).toContain('local@dev.io');

    // 5. Remote (non-loopback) Ollama -> MUST still redact PII!
    const remoteOllamaSettings = makeAiSettings({
      provider: 'ollama',
      apiKey: '',
      baseUrl: 'https://remote-ollama.example.com/v1',
      model: 'qwen2.5:7b',
    });
    const remoteRes = await aiWordDeepDive(
      { word: 'throughput', sentence: 'Email secret@corp.io about throughput.' },
      remoteOllamaSettings,
      spyFetch,
    );
    expect(remoteRes.redactedCount).toBe(1);
    expect(calls[4]!.body).not.toContain('secret@corp.io');
  });

  it('checks isAiConfigured across providers including Chrome Built-in AI local execution', async () => {
    expect(isAiConfigured({ provider: 'google-free', apiKey: '', baseUrl: '', model: '' })).toBe(false);
    expect(isAiConfigured({ provider: 'openai', apiKey: '', baseUrl: '', model: '' })).toBe(false);
    expect(isAiConfigured({ provider: 'openrouter', apiKey: 'sk-or-1', baseUrl: '', model: '' })).toBe(true);
    expect(isAiConfigured({ provider: 'ollama', apiKey: '', baseUrl: '', model: '' })).toBe(true);
    expect(isAiConfigured({ provider: 'chrome-builtin', apiKey: '', baseUrl: '', model: '' })).toBe(false);

    // Unconfigured remote provider throws AiFallbackError without invoking fetch
    const neverFetch = vi.fn();
    await expect(
      aiWordDeepDive(
        { word: 'latency', sentence: 'Low latency helps.' },
        makeAiSettings({ provider: 'openai', apiKey: '' }),
        neverFetch,
      ),
    ).rejects.toBeInstanceOf(AiFallbackError);
    expect(neverFetch).not.toHaveBeenCalled();

    // Chrome Built-in AI runs strictly locally (redactedCount = 0) and cleans up session
    const destroy = vi.fn();
    (globalThis as Record<string, unknown>).LanguageModel = {
      create: vi.fn().mockResolvedValue({
        prompt: vi
          .fn()
          .mockResolvedValue('{"contextMeaning":"本地解析","nuance":"简洁","etymology":"","domainTip":"离线可用"}'),
        destroy,
      }),
    };
    expect(isAiConfigured({ provider: 'chrome-builtin', apiKey: '', baseUrl: '', model: '' })).toBe(true);

    const localBuiltIn = await aiWordDeepDive(
      { word: 'latency', sentence: 'Email dev@local.io about latency.' },
      makeAiSettings({ provider: 'chrome-builtin', apiKey: '' }),
    );
    expect(localBuiltIn.providerId).toBe('chrome-builtin');
    expect(localBuiltIn.contextMeaning).toBe('本地解析');
    expect(localBuiltIn.redactedCount).toBe(0);
    expect(destroy).toHaveBeenCalledOnce();
  });

  it('enforces bounded LRU cache invariant (<= 200 entries) and respects custom prompts & domain focus', async () => {
    let fetchCalls = 0;
    let lastSystemContent = '';
    const mockFetch: FetchLike = async (_url, init) => {
      fetchCalls++;
      const parsedBody = JSON.parse(String(init?.body ?? '{}')) as {
        messages?: Array<{ role: string; content: string }>;
      };
      lastSystemContent = parsedBody.messages?.[0]?.content ?? '';
      return mockJsonResponse({
        choices: [
          {
            message: {
              content: JSON.stringify({
                contextMeaning: `含义-${fetchCalls}`,
                nuance: '细微差别',
                etymology: '词源',
                domainTip: '领域提示',
              }),
            },
          },
        ],
      });
    };

    const settings = makeAiSettings(
      { provider: 'openai' },
      {
        aiDomainFocus: 'ecommerce',
        aiCustomPrompts: {
          ...DEFAULT_SETTINGS.aiCustomPrompts,
          explainWord: '请突出亚马逊与独立站转化率表达',
        },
      },
    );

    // First call hits network and passes domainFocus + custom prompt
    const first = await aiWordDeepDive(
      { word: 'fulfillment', sentence: 'Fast fulfillment increases conversion.' },
      settings,
      mockFetch,
    );
    expect(first.fromCache).toBe(false);
    expect(fetchCalls).toBe(1);
    expect(lastSystemContent).toContain('跨境电商');
    expect(lastSystemContent).toContain('亚马逊与独立站转化率');

    // Second identical call serves directly from LRU cache
    const second = await aiWordDeepDive(
      { word: 'fulfillment', sentence: 'Fast fulfillment increases conversion.' },
      settings,
      mockFetch,
    );
    expect(second.fromCache).toBe(true);
    expect(second.contextMeaning).toBe(first.contextMeaning);
    expect(fetchCalls).toBe(1);

    // Insert 225 distinct entries -> cache size MUST stay strictly <= MAX_AI_CACHE_ENTRIES (200)
    for (let i = 0; i < 225; i++) {
      await aiWordDeepDive(
        { word: `term${i}`, sentence: `Sentence number ${i} for LRU test.` },
        settings,
        mockFetch,
      );
      expect(getAiCacheSize()).toBeLessThanOrEqual(MAX_AI_CACHE_ENTRIES);
    }
    expect(getAiCacheSize()).toBe(MAX_AI_CACHE_ENTRIES);
  });

  it('handles malformed JSON gracefully via plain-text fallback without throwing', async () => {
    const malformedFetch: FetchLike = async () =>
      mockJsonResponse({
        choices: [
          {
            message: {
              content: '这不是合法 JSON，{broken: true 仅提供纯文本语境说明：表示系统的吞吐能力。',
            },
          },
        ],
      });

    expect(extractJsonObject('{invalid json')).toBeNull();
    expect(extractJsonObject('Prefix ```json\n{"a": 1}\n``` suffix')).toEqual({ a: 1 });

    const settings = makeAiSettings({ provider: 'deepseek' });
    const deep = await aiWordDeepDive(
      { word: 'throughput', sentence: 'Higher throughput lowers cost.' },
      settings,
      malformedFetch,
    );
    expect(deep.contextMeaning).toContain('吞吐能力');
    expect(deep.fromCache).toBe(false);

    const analysis = await aiAnalyzeSentence(
      { selection: 'Higher throughput lowers cost.' },
      settings,
      malformedFetch,
    );
    expect(analysis.summary).toContain('吞吐能力');
    expect(analysis.keyTerms).toEqual([]);

    const sparse = await aiSelectSparseWords(
      { paragraph: '合理规划系统架构能够显著提升整体吞吐量。', lang: 'zh' },
      settings,
      malformedFetch,
    );
    expect(sparse.candidates).toEqual([]);
  });

  it('degrades cleanly on HTTP 500 and unconfigured offline state without blocking reading', async () => {
    const http500Fetch: FetchLike = async () => new Response('Internal Error', { status: 500 });
    const settings = makeAiSettings({ provider: 'openai' });

    // aiWordDeepDive throws typed AiFallbackError
    await expect(
      aiWordDeepDive({ word: 'mitigate', sentence: 'Mitigate risk early.' }, settings, http500Fetch),
    ).rejects.toBeInstanceOf(AiFallbackError);

    // aiSelectSparseWords NEVER throws on HTTP 500 (offline-first reading invariant)
    const sparse500 = await aiSelectSparseWords(
      { paragraph: '团队通过异步队列来缓解流量峰值压力。', lang: 'zh' },
      settings,
      http500Fetch,
    );
    expect(sparse500.candidates).toEqual([]);
    expect(sparse500.offlineFallback).toBe(true);

    // Background handler converts AiFallbackError into { ok: false, error, offlineFallback: true }
    const memStore: Record<string, unknown> = {
      [STORAGE_KEYS.SETTINGS]: settings,
    };
    (globalThis as Record<string, unknown>).chrome = {
      storage: {
        local: {
          get: async (key?: string) => (key ? { [key]: memStore[key] } : { ...memStore }),
          set: async (items: Record<string, unknown>) => Object.assign(memStore, items),
        },
      },
    };

    const bgDeepRes = await handleRuntimeRequest(
      { type: 'AI_WORD_DEEP_DIVE', word: 'mitigate', sentence: 'Mitigate risk early.' },
      http500Fetch,
    );
    expect(bgDeepRes.ok).toBe(false);
    expect(bgDeepRes.offlineFallback).toBe(true);
    expect(bgDeepRes.error).toContain('HTTP 500');

    const bgSparseRes = await handleRuntimeRequest(
      { type: 'AI_SPARSE_SELECT', paragraph: '通过背压控制保护下游服务。', lang: 'zh' },
      http500Fetch,
    );
    expect(bgSparseRes.ok).toBe(true);
    expect(bgSparseRes.offlineFallback).toBe(true);
    expect((bgSparseRes.data as { candidates: unknown[] }).candidates).toEqual([]);
  });

  it('sanitizeAiSparseCandidates enforces literal presence, zero overlap, cap <= 3, existingTargets, and code/URL/ASCII shields', () => {
    const zhParagraph =
      '团队使用 React 和 fetchData() 访问 https://docs.example.com 优化分布式系统的吞吐量、弹性扩展与可观测性，同时降低延迟。';

    const rawCandidates = [
      // Forbidden: ASCII / code / URL fragments inside Chinese paragraph
      { source: 'React', target: 'React', meaning: '前端库', pos: 'n.', reading: '', reason: 'framework' },
      { source: 'fetchData', target: 'fetchData', meaning: '拉取数据', pos: 'v.', reading: '', reason: 'code' },
      { source: 'https://docs.example.com', target: 'docs', meaning: '文档', pos: 'n.', reading: '', reason: 'url' },
      // Missing literally from paragraph
      { source: '不存在的词', target: 'missing', meaning: '缺失', pos: 'n.', reading: '', reason: 'hallucinated' },
      // Already in existingTargets -> must skip
      { source: '延迟', target: 'latency', meaning: '延迟', pos: 'n.', reading: '/ˈleɪtənsi/', reason: 'already matched' },
      // Valid #1
      { source: '吞吐量', target: 'throughput', meaning: '吞吐量', pos: 'n.', reading: '/ˈθruːpʊt/', reason: 'tech' },
      // Overlapping with #1 ('吞吐' overlaps '吞吐量') -> must skip!
      { source: '吞吐', target: 'thru', meaning: '吞吐', pos: 'n.', reading: '', reason: 'overlap' },
      // Valid #2
      { source: '弹性扩展', target: 'elastic scaling', meaning: '弹性扩展', pos: 'n.', reading: '', reason: 'tech' },
      // Valid #3
      { source: '可观测性', target: 'observability', meaning: '可观测性', pos: 'n.', reading: '', reason: 'tech' },
      // Valid #4 (exceeds MAX_WORDS_PER_PARAGRAPH = 3 -> must drop even when maxCount = 10)
      { source: '分布式', target: 'distributed', meaning: '分布式的', pos: 'adj.', reading: '', reason: 'tech' },
    ];

    const sanitized = sanitizeAiSparseCandidates(rawCandidates, zhParagraph, 10, ['Latency']);
    expect(sanitized).toHaveLength(MAX_WORDS_PER_PARAGRAPH);
    expect(sanitized.map((c) => c.source)).toEqual(['吞吐量', '弹性扩展', '可观测性']);

    // Also test English prose code/URL protection
    const enParagraph =
      'Call getLatencyMs(max_retry) at https://api.dev/v2 to improve resilience and throughput.';
    const enSanitized = sanitizeAiSparseCandidates(
      [
        { source: 'getLatencyMs', target: 'getLatencyMs', meaning: '函数', pos: 'n.', reading: '', reason: 'code' },
        { source: 'max_retry', target: 'max_retry', meaning: '重试', pos: 'n.', reading: '', reason: 'snake' },
        { source: 'https://api.dev/v2', target: 'api', meaning: '链接', pos: 'n.', reading: '', reason: 'url' },
        { source: 'resilience', target: 'resilience', meaning: '韧性', pos: 'n.', reading: '', reason: 'vocab' },
      ],
      enParagraph,
      3,
    );
    expect(enSanitized.map((c) => c.source)).toEqual(['resilience']);
  });

  it('ViewportAiSparseQueue batches <= 3 paragraphs, caches results (<= 200), and degrades to [] on error', async () => {
    let maxConcurrent = 0;
    let active = 0;
    let callCount = 0;

    const queue = new ViewportAiSparseQueue({
      maxBatchSize: 10, // clamped internally to MAX_BATCH_PARAGRAPHS (3)
      batchIntervalMs: 5,
      fetchCandidates: async (item) => {
        active++;
        maxConcurrent = Math.max(maxConcurrent, active);
        callCount++;
        await new Promise((r) => setTimeout(r, 10));
        active--;
        if (item.paragraph.includes('触发异常')) {
          throw new Error('simulated offline error');
        }
        return [
          {
            source: '系统',
            target: 'system',
            meaning: '系统',
            pos: 'n.',
            reading: '/ˈsɪstəm/',
            reason: 'core',
          },
        ];
      },
    });

    const key1 = buildBatchCacheKey('这是第一段关于系统的中文。', 'tech', 'zh');
    const key2 = buildBatchCacheKey('  这是第一段关于系统的中文。  ', 'tech', 'zh');
    expect(key1).toBe(key2);

    const paragraphs = [
      '这是第一段关于系统的中文。',
      '这是第二段关于系统的中文。',
      '这是第三段关于系统的中文。',
      '这是第四段关于系统的中文。',
      '这是第五段触发异常的中文。',
    ];

    const results = await Promise.all(
      paragraphs.map((p) => queue.enqueue({ paragraph: p, lang: 'zh', domainFocus: 'tech' })),
    );

    expect(maxConcurrent).toBeLessThanOrEqual(MAX_BATCH_PARAGRAPHS);
    expect(results[0]!.map((c) => c.source)).toEqual(['系统']);
    expect(results[3]!.map((c) => c.source)).toEqual(['系统']);
    // Error paragraph gracefully degrades to []
    expect(results[4]).toEqual([]);

    const callsBeforeHit = callCount;
    const cachedRes = await queue.enqueue({
      paragraph: '这是第一段关于系统的中文。',
      lang: 'zh',
      domainFocus: 'tech',
    });
    expect(cachedRes).toHaveLength(1);
    expect(callCount).toBe(callsBeforeHit);
    expect(queue.getCacheSize()).toBe(4);
    queue.clear();
  });

  it('keeps mergeSettings backward-compatible with v3.0 stored settings and persists custom terms in background', async () => {
    const legacy = mergeSettings({
      enabled: true,
      mode: 'modeA_ZhToTarget',
      density: 4,
      llm: { provider: 'openrouter', apiKey: 'sk-or-abc', baseUrl: '', model: '' },
    });
    expect(legacy.llm.provider).toBe('openrouter');
    expect(legacy.aiSparseAssist).toBe(false);
    expect(legacy.aiSelectionToolbar).toBe(true);
    expect(legacy.aiDomainFocus).toBe('general');
    expect(legacy.aiCustomPrompts.explainWord.length).toBeGreaterThan(5);

    const memStore: Record<string, unknown> = {};
    (globalThis as Record<string, unknown>).chrome = {
      storage: {
        local: {
          get: async (key?: string) => (key ? { [key]: memStore[key] } : { ...memStore }),
          set: async (items: Record<string, unknown>) => Object.assign(memStore, items),
        },
      },
    };

    const addRes = await handleRuntimeRequest({
      type: 'ADD_CUSTOM_TERM',
      entry: {
        source: '背压',
        target: 'backpressure',
        meaning: '背压控制',
        pos: 'n.',
        reading: '/ˈbækˌprɛʃər/',
        domain: 'tech',
      },
    });
    expect(addRes.ok).toBe(true);
    const added = addRes.data as CustomTermRecord;
    expect(added.id).toContain('custom:');

    const listRes = await handleRuntimeRequest({ type: 'GET_CUSTOM_TERMS' });
    expect(listRes.ok).toBe(true);
    expect((listRes.data as CustomTermRecord[]).length).toBe(1);

    const rmRes = await handleRuntimeRequest({ type: 'REMOVE_CUSTOM_TERM', id: added.id });
    expect(rmRes.ok).toBe(true);
    const listAfter = await handleRuntimeRequest({ type: 'GET_CUSTOM_TERMS' });
    expect((listAfter.data as CustomTermRecord[]).length).toBe(0);
  });

  it('supports background AI_WORD_DEEP_DIVE and AI_ANALYZE_SENTENCE end-to-end', async () => {
    const settings = makeAiSettings({ provider: 'openrouter', apiKey: 'sk-or-test' });
    const memStore: Record<string, unknown> = { [STORAGE_KEYS.SETTINGS]: settings };
    (globalThis as Record<string, unknown>).chrome = {
      storage: {
        local: {
          get: async (key?: string) => (key ? { [key]: memStore[key] } : { ...memStore }),
          set: async (items: Record<string, unknown>) => Object.assign(memStore, items),
        },
      },
    };

    const mockFetch: FetchLike = async () =>
      mockJsonResponse({
        choices: [
          {
            message: {
              content: JSON.stringify({
                contextMeaning: '降低风险',
                nuance: '主动缓解',
                etymology: 'mitis (温和)',
                domainTip: '架构评审高频词',
                summary: '尽早缓解系统风险',
                structure: '祈使句',
                keyTerms: [{ term: 'mitigate', meaning: '缓解' }],
              }),
            },
          },
        ],
      });

    const deepRes = await handleRuntimeRequest(
      { type: 'AI_WORD_DEEP_DIVE', word: 'mitigate', source: '缓解', sentence: 'Mitigate risk early.' },
      mockFetch,
    );
    expect(deepRes.ok).toBe(true);
    expect((deepRes.data as AiWordDeepDive).contextMeaning).toBe('降低风险');

    const sentRes = await handleRuntimeRequest(
      { type: 'AI_ANALYZE_SENTENCE', selection: 'Mitigate risk early.' },
      mockFetch,
    );
    expect(sentRes.ok).toBe(true);
    expect((sentRes.data as AiSentenceAnalysis).summary).toBe('尽早缓解系统风险');
  });
});
