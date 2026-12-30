// @vitest-environment happy-dom
import { describe, expect, it, vi } from 'vitest';
import {
  ImmersiveTranslateBridge,
  MixReadDomProcessor,
} from '../src/content/processor.ts';
import { HoverCardController } from '../src/content/hoverCard.ts';
import { createInitialCardState, deferAsTooEasy } from '../src/core/fsrs5.ts';
import { getAllEntries } from '../src/core/lexicon.ts';
import { SafeRemoteTranslationGateway } from '../src/core/piiRedactor.ts';
import type { TranslationPort, TranslationRequest, TtsPort } from '../src/core/ports.ts';
import { DEFAULT_SETTINGS, type ExtensionSettings, type WordEntry } from '../src/core/types.ts';

function makeSettings(overrides: Partial<ExtensionSettings> = {}): ExtensionSettings {
  return {
    ...structuredClone(DEFAULT_SETTINGS),
    enabledPacks: ['core-zh-en', 'domain-tech', 'domain-ecommerce', 'domain-academic'],
    ...overrides,
  };
}

describe('MixReadDomProcessor (Mode A / B / C), ImmersiveTranslateBridge & HoverCard', () => {
  const entries = getAllEntries();

  it('enforces code_nodes_invariant across CODE, PRE, KBD, SAMP, TEXTAREA, INPUT, SVG, MATH, and contenteditable', () => {
    const container = document.createElement('div');
    container.innerHTML = `
      <code>idempotent latency 延迟 幂等</code>
      <pre>backpressure contention 背压 竞争</pre>
      <kbd>mitigate 缓解</kbd>
      <samp>throughput 吞吐量</samp>
      <textarea>latency 延迟</textarea>
      <input value="latency 延迟" />
      <svg><text>latency 延迟</text></svg>
      <math><mi>latency</mi></math>
      <div contenteditable="true">latency idempotent 延迟 幂等</div>
    `;
    const beforeHtml = container.innerHTML;

    const procA = new MixReadDomProcessor({
      settings: makeSettings({ mode: 'modeA_ZhToTarget', density: 5 }),
      entries,
      doc: document,
    });
    expect(procA.apply(container)).toBe(0);
    expect(container.innerHTML).toBe(beforeHtml);

    const procB = new MixReadDomProcessor({
      settings: makeSettings({ mode: 'modeB_EnDocKeep', density: 5 }),
      entries,
      doc: document,
    });
    expect(procB.apply(container)).toBe(0);
    expect(container.innerHTML).toBe(beforeHtml);
  });

  it('Mode A applies sparse subtle-italic ruby replacements idempotently and restores cleanly', () => {
    const root = document.createElement('article');
    const p = document.createElement('p');
    p.textContent = '团队通过幂等设计与缓存机制来缓解系统延迟，并避免高水平负载下的瓶颈。';
    root.appendChild(p);

    const processor = new MixReadDomProcessor({
      settings: makeSettings({ mode: 'modeA_ZhToTarget', density: 3, subtleItalic: true, showRuby: true }),
      entries,
      doc: document,
    });

    const firstCount = processor.apply(root);
    expect(firstCount).toBeGreaterThan(0);

    const tokens = root.querySelectorAll('.mixread-token.mixread-mode-a');
    expect(tokens.length).toBe(firstCount);
    expect(tokens[0]!.classList.contains('mixread-italic')).toBe(true);
    expect(tokens[0]!.querySelector('ruby rt.mixread-rt')?.textContent).toBeTruthy();

    // Strict idempotency: apply(apply(root)) === apply(root)
    const afterFirstHtml = root.innerHTML;
    expect(processor.apply(root)).toBe(0);
    expect(root.innerHTML).toBe(afterFirstHtml);

    // Even a fresh processor instance MUST be strictly idempotent
    const secondProcessor = new MixReadDomProcessor({
      settings: makeSettings({ mode: 'modeA_ZhToTarget', density: 3, subtleItalic: true, showRuby: true }),
      entries,
      doc: document,
    });
    expect(secondProcessor.apply(root)).toBe(0);
    expect(root.innerHTML).toBe(afterFirstHtml);

    // Clean restore recovers exact original text
    processor.restore(root);
    expect(root.querySelectorAll('[data-mixread]').length).toBe(0);
    expect(p.textContent).toBe('团队通过幂等设计与缓存机制来缓解系统延迟，并避免高水平负载下的瓶颈。');
  });

  it('Mode B marks 3%-5% target English terms with W3C notranslate + ruby and is strictly idempotent', () => {
    const root = document.createElement('article');
    const p = document.createElement('p');
    p.textContent =
      'Modern distributed services cache idempotent requests to mitigate latency spikes and avoid contention under heavy backpressure during peak fulfillment workloads.';
    root.appendChild(p);

    const processor = new MixReadDomProcessor({
      settings: makeSettings({ mode: 'modeB_EnDocKeep', density: 3 }),
      entries,
      doc: document,
    });

    const count = processor.apply(root);
    expect(count).toBeGreaterThanOrEqual(1);
    expect(count).toBeLessThanOrEqual(3); // sparse ~3%-5% budget on ~21-word paragraph

    const kept = root.querySelectorAll('span[translate="no"].notranslate[data-mixread="keep"]');
    expect(kept.length).toBe(count);
    expect(kept[0]!.querySelector('ruby rt.mixread-rt')?.textContent).toBeTruthy();
    // Zero double-wrapping
    expect(root.querySelectorAll('[data-mixread] [data-mixread]').length).toBe(0);

    // Idempotency check
    const htmlOnce = root.innerHTML;
    expect(processor.apply(root)).toBe(0);
    expect(root.innerHTML).toBe(htmlOnce);
  });

  it('ImmersiveTranslateBridge protects .immersive-translate-target-inner & [data-immersive-translate-walked] idempotently with zero double-wrapping', () => {
    const root = document.createElement('div');
    const walkedP = document.createElement('p');
    walkedP.setAttribute('data-immersive-translate-walked', '1');
    walkedP.textContent = 'Services mitigate latency by caching idempotent requests.';

    const targetWrapper = document.createElement('span');
    targetWrapper.className = 'immersive-translate-target-inner';
    targetWrapper.textContent = '系统通过缓存 idempotent 请求来缓解 latency 峰值。';

    root.appendChild(walkedP);
    root.appendChild(targetWrapper);

    const processor = new MixReadDomProcessor({
      settings: makeSettings({ mode: 'modeB_EnDocKeep', density: 4 }),
      entries,
      doc: document,
    });
    const bridge = new ImmersiveTranslateBridge(processor);

    const pass1 = bridge.processNow(root);
    expect(pass1).toBeGreaterThanOrEqual(2);
    expect(root.querySelectorAll('[data-mixread] [data-mixread]').length).toBe(0);

    // Running bridge again MUST be a strict no-op (zero double-wrapping)
    const snapshot = root.innerHTML;
    const pass2 = bridge.processNow(root);
    expect(pass2).toBe(0);
    expect(root.innerHTML).toBe(snapshot);

    // Also test live MutationObserver adding a translated node INSIDE an already-scanned <p>
    bridge.start(root);
    const dynamicTarget = document.createElement('span');
    dynamicTarget.className = 'immersive-translate-target-inner';
    dynamicTarget.textContent = '新的架构降低了 contention 并提升 throughput。';
    walkedP.appendChild(dynamicTarget);

    // Flush deterministically and verify zero double-wrapping
    const dynamicCount = bridge.processNow(root);
    expect(dynamicCount).toBeGreaterThanOrEqual(1);
    expect(root.querySelectorAll('[data-mixread] [data-mixread]').length).toBe(0);
    expect(bridge.processNow(root)).toBe(0);
    bridge.stop();
  });

  it('Mode C translates via PII-redacted SafeRemoteTranslationGateway, preserves kept terms + inline <code>, and is strictly idempotent', async () => {
    const wireRequests: TranslationRequest[] = [];
    const mockPort: TranslationPort = {
      providerId: 'mock-remote',
      isLocal: false,
      async translate(req: TranslationRequest) {
        wireRequests.push(req);
        // Simulate English -> Chinese translation keeping placeholders intact
        const translated = req.text
          .replace('Contact ', '请联系 ')
          .replace(' to mitigate ', ' 以缓解 ')
          .replace(' using ', '，使用 ')
          .replace(' handlers.', ' 处理器。');
        return { translatedText: translated, providerId: 'mock-remote' };
      },
    };
    const gateway = new SafeRemoteTranslationGateway(mockPort);

    const root = document.createElement('article');
    const p = document.createElement('p');
    p.appendChild(document.createTextNode('Contact ops@example.com to mitigate latency using '));
    const codeEl = document.createElement('code');
    codeEl.textContent = 'retryWithBackoff()';
    p.appendChild(codeEl);
    p.appendChild(document.createTextNode(' handlers.'));
    root.appendChild(p);

    const processor = new MixReadDomProcessor({
      settings: makeSettings({ mode: 'modeC_LightTranslateKeep', density: 4 }),
      entries,
      gateway,
      doc: document,
    });

    const first = await processor.applyModeCNow(root);
    expect(first).toBe(1);
    expect(wireRequests).toHaveLength(1);
    // Raw email NEVER touched remote wire!
    expect(wireRequests[0]!.text).not.toContain('ops@example.com');
    expect(wireRequests[0]!.text).toContain('[[MIXREAD_PII_0]]');

    // Final single stream restored email, kept inline <code> untouched, and wrapped kept target word(s)
    expect(p.textContent).toContain('ops@example.com');
    expect(p.querySelector('code')?.textContent).toBe('retryWithBackoff()');
    const keptTokens = p.querySelectorAll('span[translate="no"].notranslate[data-mixread="keep"]');
    expect(keptTokens.length).toBeGreaterThanOrEqual(1);

    // Idempotency: second call does ZERO extra network calls and leaves DOM byte-identical
    const afterHtml = root.innerHTML;
    const second = await processor.applyModeCNow(root);
    expect(second).toBe(0);
    expect(wireRequests).toHaveLength(1);
    expect(root.innerHTML).toBe(afterHtml);

    // Restore brings back exact original English text + <code>
    processor.restore(root);
    expect(p.textContent).toContain('Contact ops@example.com');
    expect(p.querySelector('code')?.textContent).toBe('retryWithBackoff()');
  });

  it('HoverCard renders strictly via textContent (zero XSS) and wires FSRS-5 deferAsTooEasy', async () => {
    const xssEntry: WordEntry = {
      id: 'xss:test',
      packId: 'domain-tech',
      source: '测试',
      target: '<img src=x onerror=alert(1)>',
      ipa: '<script>evil()</script>',
      pos: 'n.',
      zhMeaning: '<b>恶意注入</b>',
      tier: 4,
    };

    const speakMock = vi.fn().mockResolvedValue(undefined);
    const mockTts: TtsPort = {
      providerId: 'mock-tts',
      isLocal: true,
      speak: speakMock,
      stop: vi.fn(),
    };

    let deferredState = createInitialCardState();
    const controller = new HoverCardController(
      {
        getEntry: (id) => (id === xssEntry.id ? xssEntry : undefined),
        getCardState: () => deferredState,
        getSettings: () => makeSettings(),
        tts: mockTts,
        onDeferEasy: async () => {
          deferredState = deferAsTooEasy(deferredState, Date.now());
          return deferredState;
        },
      },
      document,
    );

    const anchor = document.createElement('span');
    document.body.appendChild(anchor);
    controller.attach();
    controller.showForToken(anchor, xssEntry);

    const card = controller.getCardElement();
    // Strictly ZERO injected HTML elements from adversarial fields
    expect(card.querySelector('img')).toBeNull();
    expect(card.querySelector('script')).toBeNull();
    expect(card.querySelector('b')).toBeNull();
    expect(card.textContent).toContain('<img src=x onerror=alert(1)>');
    expect(card.textContent).toContain('<b>恶意注入</b>');

    // Speaker button works
    const speakBtn = card.querySelector('.mixread-card-speak') as HTMLButtonElement;
    speakBtn.click();
    expect(speakMock).toHaveBeenCalledWith(xssEntry.target, 'en-US', 0.96);

    // "太简单 · 暂缓复现" transitions card into finite DORMANT state
    const easyBtn = card.querySelector('.mixread-card-btn-easy') as HTMLButtonElement;
    expect(easyBtn.textContent).toBe('太简单 · 暂缓复现');
    easyBtn.click();
    await Promise.resolve();
    expect(deferredState.status).toBe('DORMANT');

    controller.detach();
    anchor.remove();
  });
});
