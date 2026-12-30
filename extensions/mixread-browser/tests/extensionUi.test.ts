// @vitest-environment happy-dom
import { describe, expect, it, vi } from 'vitest';
import { HoverCardController } from '../src/content/hoverCard.ts';
import { MixReadDomProcessor } from '../src/content/processor.ts';
import { SelectionToolbarController } from '../src/content/selectionToolbar.ts';
import { createInitialCardState, deferAsTooEasy } from '../src/core/fsrs5.ts';
import {
  BUILTIN_PACKS,
  findEntryById,
  getActiveEntries,
  getAllEntries,
  mergeCustomTerms,
} from '../src/core/lexicon.ts';
import type { TtsPort } from '../src/core/ports.ts';
import {
  DEFAULT_SETTINGS,
  type CustomTermRecord,
  type ExtensionSettings,
  type WordEntry,
} from '../src/core/types.ts';

function importNodeBuiltin<T>(specifier: string): Promise<T> {
  return import(/* @vite-ignore */ specifier) as Promise<T>;
}

function makeSettings(overrides: Partial<ExtensionSettings> = {}): ExtensionSettings {
  return {
    ...structuredClone(DEFAULT_SETTINGS),
    enabledPacks: ['core-zh-en', 'domain-tech', 'domain-ecommerce', 'domain-academic'],
    ...overrides,
  };
}

function makeMockTts() {
  const speak = vi.fn().mockResolvedValue(undefined);
  const stop = vi.fn();
  const tts: TtsPort = {
    providerId: 'mock-tts',
    isLocal: true,
    speak,
    stop,
  };
  return { tts, speak, stop };
}

describe('Enriched vertical lexicon packs & CustomTermRecord merging', () => {
  it('syncs >= 260 tech, >= 220 ecommerce, >= 220 academic entries with zero duplicate IDs and legacy IDs intact', () => {
    expect(BUILTIN_PACKS['core-zh-en'].length).toBe(50);
    expect(BUILTIN_PACKS['domain-tech'].length).toBeGreaterThanOrEqual(260);
    expect(BUILTIN_PACKS['domain-ecommerce'].length).toBeGreaterThanOrEqual(220);
    expect(BUILTIN_PACKS['domain-academic'].length).toBeGreaterThanOrEqual(220);

    const all = getAllEntries();
    const ids = new Set(all.map((e) => e.id));
    expect(ids.size).toBe(all.length);

    // Core starter & legacy test IDs stay 100% intact
    for (const legacyId of [
      'core:hesitate',
      'core:clarity',
      'tech:idempotent',
      'tech:cache',
      'tech:throttle',
      'tech:backpressure',
      'ecom:ergonomic',
      'ecom:fulfillment',
      'ecom:slip-resistant',
      'acad:mitigate',
      'acad:corroborate',
    ]) {
      expect(findEntryById(legacyId)).toBeDefined();
    }

    // Quality invariants on every single synced entry
    for (const e of all) {
      expect(e.source.trim().length).toBeGreaterThan(0);
      expect(e.target.trim().length).toBeGreaterThan(0);
      expect(e.zhMeaning.trim().length).toBeGreaterThan(0);
      expect(e.pos.trim().length).toBeGreaterThan(0);
      expect(e.ipa.startsWith('/') && e.ipa.endsWith('/')).toBe(true);
      expect(e.tier).toBeGreaterThanOrEqual(1);
      expect(e.tier).toBeLessThanOrEqual(6);
    }
  });

  it('merges CustomTermRecord[] cleanly into active lookup and respects FSRS-5 dormancy', () => {
    const now = 1_760_000_000_000;
    const customTerms: CustomTermRecord[] = [
      {
        id: 'custom:quantum-qec',
        source: '量子纠错',
        target: 'quantum-qec',
        meaning: '量子纠错编码',
        pos: 'n.',
        reading: '/ˈkwɑːntəm/',
        domain: 'tech',
        createdAtMillis: now,
      },
      {
        id: 'custom:deferred-term',
        source: '冷启动',
        target: 'cold-start',
        meaning: '冷启动延迟',
        pos: 'n.',
        reading: '',
        domain: 'tech',
        createdAtMillis: now,
      },
    ];

    const cards = {
      'custom:deferred-term': deferAsTooEasy(createInitialCardState(), now),
    };

    const merged = mergeCustomTerms(BUILTIN_PACKS['core-zh-en'], customTerms, cards, now);
    expect(merged[0]!.id).toBe('custom:quantum-qec');
    expect(merged.some((e) => e.id === 'custom:deferred-term')).toBe(false);

    const active = getActiveEntries(['domain-tech'], cards, now, customTerms);
    expect(active.some((e) => e.id === 'custom:quantum-qec')).toBe(true);
    expect(findEntryById('custom:quantum-qec', customTerms)?.target).toBe('quantum-qec');

    // Custom term works directly in Mode A replacement even when absent from builtin packs
    const root = document.createElement('p');
    root.textContent = '新一代处理器通过量子纠错显著提升比特相干时间。';
    const processor = new MixReadDomProcessor({
      settings: makeSettings({ mode: 'modeA_ZhToTarget', density: 4 }),
      entries: active,
      doc: document,
    });
    const replaced = processor.apply(root);
    expect(replaced).toBeGreaterThanOrEqual(1);
    expect(root.querySelector('[data-mixread-id="custom:quantum-qec"]')).not.toBeNull();
  });
});

describe('SelectionToolbarController (Shadow DOM, guards, actions, dismiss)', () => {
  it('mounts Shadow DOM toolbar on valid selection, guards inputs/editable/length, and dismisses on Escape or outside click', async () => {
    const { tts, speak } = makeMockTts();
    const onDeepDive = vi.fn().mockResolvedValue({
      ok: true,
      data: {
        contextMeaning: '背压控制 <img src=x onerror=alert(1)>',
        nuance: '上下游流速协调',
        etymology: 'back + pressure',
        domainTip: '流式管道核心护栏',
        fromCache: true,
        redactedCount: 2,
        providerId: 'openai',
      },
    });
    const onAnalyzeSentence = vi.fn().mockResolvedValue({
      ok: true,
      data: {
        summary: '通过限流保障系统稳定',
        structure: '介词短语作状语 + 主谓宾',
        keyTerms: [{ term: 'backpressure', meaning: '背压', note: '流量控制' }],
        fromCache: false,
        redactedCount: 1,
        providerId: 'openrouter',
      },
    });
    const onAddCustomTerm = vi.fn().mockResolvedValue({
      ok: true,
      data: {
        id: 'custom:backpressure-1',
        source: '背压',
        target: 'backpressure',
        meaning: '背压控制',
        pos: 'n.',
        reading: '',
        domain: 'tech',
        createdAtMillis: Date.now(),
      },
    });

    const settings = makeSettings({ aiSelectionToolbar: true, aiDomainFocus: 'tech' });
    const ctrl = new SelectionToolbarController(
      {
        getSettings: () => settings,
        tts,
        onDeepDive,
        onAnalyzeSentence,
        onAddCustomTerm,
      },
      document,
    );

    ctrl.attach();
    const host = ctrl.getHostElement();
    const shadow = ctrl.getShadowRoot();
    expect(host.shadowRoot).toBe(shadow);
    expect(host.parentNode).toBe(document.body);

    // Guard: too short (< 4 chars) or too long (> 600 chars) refuses to show
    expect(ctrl.showForSelection('abc', { left: 10, top: 20, bottom: 40, width: 80 })).toBe(false);
    expect(ctrl.isVisible()).toBe(false);
    expect(
      ctrl.showForSelection('a'.repeat(601), { left: 10, top: 20, bottom: 40, width: 80 }),
    ).toBe(false);
    expect(ctrl.isVisible()).toBe(false);

    // Guard: non-input / non-editable check via activeElement
    const inputEl = document.createElement('input');
    inputEl.value = 'backpressure mechanism';
    document.body.appendChild(inputEl);
    inputEl.focus();
    expect(ctrl.handleSelectionCheck()).toBe(false);
    expect(ctrl.isVisible()).toBe(false);
    inputEl.remove();

    const editableEl = document.createElement('div');
    editableEl.setAttribute('contenteditable', 'true');
    editableEl.textContent = 'backpressure mechanism';
    document.body.appendChild(editableEl);
    editableEl.focus();
    expect(ctrl.handleSelectionCheck()).toBe(false);
    editableEl.remove();

    // Valid webpage selection opens Shadow DOM toolbar with all 4 editorial buttons
    expect(
      ctrl.showForSelection(
        'backpressure',
        { left: 60, top: 80, bottom: 100, width: 110 },
        'Services use backpressure to protect downstream queues.',
      ),
    ).toBe(true);
    expect(ctrl.isVisible()).toBe(true);

    const buttons = Array.from(shadow.querySelectorAll('.mr-sel-btn')).map((b) => b.textContent);
    expect(buttons).toEqual(['语境精讲', '长难句拆解', '术语入词库', '朗读']);

    // Action 1: 语境精讲 -> renders structured XSS-safe popover with badges
    (shadow.querySelector('[data-action="deep-dive"]') as HTMLButtonElement).click();
    await vi.waitFor(() => expect(onDeepDive).toHaveBeenCalledOnce());
    expect(ctrl.isPopoverVisible()).toBe(true);
    const popBody = shadow.querySelector('.mr-pop-body')!;
    expect(popBody.querySelector('img')).toBeNull(); // ZERO innerHTML XSS!
    expect(popBody.textContent).toContain('背压控制 <img src=x onerror=alert(1)>');
    expect(shadow.querySelector('.mr-pop-badges')?.textContent).toContain('缓存');
    expect(shadow.querySelector('.mr-pop-badges')?.textContent).toContain('已脱敏 2 处');

    // Action 2: 长难句拆解
    (shadow.querySelector('[data-action="analyze-sentence"]') as HTMLButtonElement).click();
    await vi.waitFor(() => expect(onAnalyzeSentence).toHaveBeenCalledOnce());
    expect(popBody.textContent).toContain('通过限流保障系统稳定');
    expect(popBody.textContent).toContain('backpressure');

    // Action 3: 术语入词库 (inline form submit)
    (shadow.querySelector('[data-action="add-term"]') as HTMLButtonElement).click();
    const form = shadow.querySelector('.mr-pop-form') as HTMLFormElement;
    expect(form).not.toBeNull();
    const meaningInput = form.querySelector('input[name="meaning"]') as HTMLInputElement;
    meaningInput.value = '背压控制';
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    await vi.waitFor(() => expect(onAddCustomTerm).toHaveBeenCalledOnce());

    // Action 4: 朗读
    (shadow.querySelector('[data-action="speak"]') as HTMLButtonElement).click();
    expect(speak).toHaveBeenCalledWith('backpressure', 'en-US', 0.96);

    // Dismiss on Escape
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    expect(ctrl.isVisible()).toBe(false);
    expect(ctrl.isPopoverVisible()).toBe(false);

    // Re-open and dismiss on click-outside
    ctrl.showForSelection('backpressure', { left: 60, top: 80, bottom: 100, width: 110 });
    expect(ctrl.isVisible()).toBe(true);
    const outside = document.createElement('p');
    document.body.appendChild(outside);
    outside.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    expect(ctrl.isVisible()).toBe(false);
    outside.remove();

    // Guard: disabled when settings.aiSelectionToolbar === false
    settings.aiSelectionToolbar = false;
    expect(ctrl.showForSelection('backpressure', { left: 10, top: 10, bottom: 30, width: 80 })).toBe(
      false,
    );

    ctrl.detach();
    expect(host.parentNode).toBeNull();
  });
});

describe('HoverCardController structured AI_WORD_DEEP_DIVE & encounter tracking', () => {
  it('renders structured AI_WORD_DEEP_DIVE fields + badges via textContent (zero innerHTML) and triggers throttled tapped encounter', async () => {
    const { tts } = makeMockTts();
    const entry: WordEntry = {
      id: 'tech:idempotent',
      packId: 'domain-tech',
      source: '幂等',
      target: 'idempotent',
      ipa: '/ˌaɪdəmˈpoʊtənt/',
      pos: 'adj.',
      zhMeaning: '幂等的',
      tier: 5,
    };

    const onRecordEncounter = vi.fn();
    const onDeepDive = vi.fn().mockResolvedValue({
      ok: true,
      data: {
        contextMeaning: '重复调用结果一致 <script>alert(1)</script>',
        nuance: '强调状态无副作用 <b>bold</b>',
        etymology: '拉丁语 idem + potens',
        domainTip: 'HTTP PUT / DELETE 与支付重试必备',
        fromCache: true,
        redactedCount: 1,
        providerId: 'openai',
      },
    });

    const ctrl = new HoverCardController(
      {
        getEntry: (id) => (id === entry.id ? entry : undefined),
        getCardState: () => createInitialCardState(),
        getSettings: () => makeSettings(),
        tts,
        onDeferEasy: async () => deferAsTooEasy(createInitialCardState(), Date.now()),
        onDeepDive,
        onRecordEncounter,
      },
      document,
    );

    const p = document.createElement('p');
    p.textContent = 'Payment retries must be ';
    const anchor = document.createElement('span');
    anchor.className = 'mixread-token';
    anchor.setAttribute('data-mixread-id', entry.id);
    anchor.textContent = 'idempotent';
    p.appendChild(anchor);
    document.body.appendChild(p);

    ctrl.attach();
    ctrl.showForToken(anchor, entry);

    // Throttled tapped encounter fired once; immediate re-show does not spam
    expect(onRecordEncounter).toHaveBeenCalledTimes(1);
    expect(onRecordEncounter).toHaveBeenCalledWith(
      entry,
      expect.stringContaining('Payment retries'),
      true,
    );
    ctrl.showForToken(anchor, entry);
    expect(onRecordEncounter).toHaveBeenCalledTimes(1);

    const card = ctrl.getCardElement();
    const aiBtn = card.querySelector('.mixread-card-btn-ai') as HTMLButtonElement;
    expect(aiBtn).not.toBeNull();
    expect(aiBtn.textContent).toBe('AI 语境精讲');

    aiBtn.click();
    await vi.waitFor(() => expect(onDeepDive).toHaveBeenCalledOnce());

    expect(card.querySelector('script')).toBeNull();
    expect(card.querySelector('b')).toBeNull();
    expect(card.textContent).toContain('重复调用结果一致 <script>alert(1)</script>');
    expect(card.textContent).toContain('强调状态无副作用 <b>bold</b>');
    expect(card.textContent).toContain('拉丁语 idem + potens');
    expect(card.textContent).toContain('HTTP PUT / DELETE');
    expect(card.textContent).toContain('缓存');
    expect(card.textContent).toContain('已脱敏 1 处');

    ctrl.detach();
    p.remove();
  });

  it('shows gentle fallback prompt when AI provider is unconfigured', async () => {
    const { tts } = makeMockTts();
    const entry = findEntryById('tech:latency')!;
    const onOpenOptions = vi.fn();

    const ctrl = new HoverCardController(
      {
        getEntry: () => entry,
        getCardState: () => undefined,
        getSettings: () => makeSettings(),
        tts,
        onDeferEasy: async () => deferAsTooEasy(createInitialCardState(), Date.now()),
        onDeepDive: async () => ({
          ok: false,
          error: 'AI provider "google-free" is not configured',
          offlineFallback: true,
        }),
        onOpenOptions,
      },
      document,
    );

    const anchor = document.createElement('span');
    document.body.appendChild(anchor);
    ctrl.attach();
    ctrl.showForToken(anchor, entry);

    const card = ctrl.getCardElement();
    (card.querySelector('.mixread-card-btn-ai') as HTMLButtonElement).click();

    await vi.waitFor(() =>
      expect(card.textContent).toContain('前往选项配置 AI 密钥或本地 Ollama'),
    );

    const optBtn = card.querySelector('.mixread-card-link-btn') as HTMLButtonElement;
    optBtn.click();
    expect(onOpenOptions).toHaveBeenCalledOnce();

    ctrl.detach();
    anchor.remove();
  });
});

describe('MixReadDomProcessor AI sparse assist & build.mjs dist output', () => {
  it('wraps AI-selected Chinese spans with subtle italic ruby while never touching code/links/inputs', async () => {
    const root = document.createElement('article');
    const p = document.createElement('p');
    p.appendChild(document.createTextNode('现代架构需要良好的弹性伸缩设计来应对突发流量，查看 '));
    const link = document.createElement('a');
    link.href = 'https://example.com';
    link.textContent = '弹性伸缩文档';
    p.appendChild(link);
    p.appendChild(document.createTextNode(' 或运行 '));
    const code = document.createElement('code');
    code.textContent = '弹性伸缩()';
    p.appendChild(code);
    root.appendChild(p);
    document.body.appendChild(root);

    const processor = new MixReadDomProcessor({
      settings: makeSettings({
        mode: 'modeA_ZhToTarget',
        aiSparseAssist: true,
        subtleItalic: true,
        showRuby: true,
        aiDomainFocus: 'tech',
      }),
      entries: [],
      doc: document,
      fetchAiSparseCandidates: async () => [
        {
          source: '弹性伸缩',
          target: 'auto-scaling',
          meaning: '弹性伸缩',
          pos: 'n.',
          reading: '/ˈɔːtoʊ ˈskeɪlɪŋ/',
          reason: 'cloud term',
        },
      ],
    });

    const wrapped = await processor.applyAiSparseBlock(p);
    expect(wrapped).toBe(1);

    const aiToken = p.querySelector('.mixread-token.mixread-mode-a[data-mixread-ai="1"]');
    expect(aiToken).not.toBeNull();
    expect(aiToken!.classList.contains('mixread-italic')).toBe(true);
    expect(aiToken!.querySelector('ruby rt.mixread-rt')?.textContent).toBe('弹性伸缩');
    // Links and code MUST remain strictly untouched
    expect(link.querySelector('[data-mixread]')).toBeNull();
    expect(link.textContent).toBe('弹性伸缩文档');
    expect(code.querySelector('[data-mixread]')).toBeNull();
    expect(code.textContent).toBe('弹性伸缩()');

    // Dynamic entry is resolvable for HoverCard
    const aiId = aiToken!.getAttribute('data-mixread-id')!;
    expect(processor.getDynamicEntry(aiId)?.target).toBe('auto-scaling');

    // Restore cleanly unwraps AI tokens too
    processor.restore(root);
    expect(p.querySelectorAll('[data-mixread]').length).toBe(0);
    expect(p.textContent).toContain('弹性伸缩设计');
    root.remove();
  });

  it('builds dist/ cleanly via scripts/build.mjs without legacy 150 KB error and verifies zero innerHTML in UI modules', async () => {
    const cp = await importNodeBuiltin<{
      execFileSync: (file: string, args: string[], opts: { cwd: string; encoding: string }) => string;
    }>('node:child_process');
    const fs = await importNodeBuiltin<{
      existsSync: (p: string) => boolean;
      readFileSync: (p: string, enc: string) => string;
      statSync: (p: string) => { size: number };
    }>('node:fs');
    const path = await importNodeBuiltin<{
      resolve: (...parts: string[]) => string;
    }>('node:path');
    const proc = await importNodeBuiltin<{ execPath: string; cwd: () => string }>('node:process');

    const rootDir = path.resolve(proc.cwd());
    const stdout = cp.execFileSync(proc.execPath, [path.resolve(rootDir, 'scripts/build.mjs')], {
      cwd: rootDir,
      encoding: 'utf8',
    });

    expect(stdout).toContain('MixRead v3 Extension Build Output (dist/):');
    expect(stdout).toContain('Category Breakdown:');
    expect(stdout).toContain('JS (lexicon data)');

    for (const rel of [
      'dist/manifest.json',
      'dist/content.js',
      'dist/content.css',
      'dist/background.js',
      'dist/popup.html',
      'dist/popup.js',
      'dist/popup.css',
      'dist/options.html',
      'dist/options.js',
      'dist/options.css',
      'dist/icons/icon16.png',
      'dist/icons/icon48.png',
      'dist/icons/icon128.png',
    ]) {
      const full = path.resolve(rootDir, rel);
      expect(fs.existsSync(full)).toBe(true);
      expect(fs.statSync(full).size).toBeGreaterThan(0);
    }

    // Security audit: ZERO innerHTML / outerHTML / insertAdjacentHTML sinks in extension UI sources
    for (const srcRel of [
      'src/content/hoverCard.ts',
      'src/content/selectionToolbar.ts',
      'src/content/processor.ts',
      'src/content/index.ts',
      'src/popup/popup.ts',
      'src/options/options.ts',
    ]) {
      const code = fs.readFileSync(path.resolve(rootDir, srcRel), 'utf8');
      expect(code).not.toMatch(/\.innerHTML\s*=/);
      expect(code).not.toMatch(/\.outerHTML\s*=/);
      expect(code).not.toMatch(/insertAdjacentHTML\s*\(/);
    }
  });
});
