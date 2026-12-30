import {
  MAX_BATCH_PARAGRAPHS,
  MAX_SPARSE_CACHE_ENTRIES,
  MAX_WORDS_PER_PARAGRAPH,
  ViewportAiSparseQueue,
  type SparseQueueItem,
} from '../core/aiSparseSelector.ts';
import {
  findTextProtectedSpans,
  isProtectedElement,
  SparseMatcher,
} from '../core/matcher.ts';
import type { SafeRemoteTranslationGateway } from '../core/piiRedactor.ts';
import type {
  AiSparseCandidate,
  DomainFocus,
  ExtensionSettings,
  MatchHit,
  PackId,
  WordEntry,
} from '../core/types.ts';

const BLOCK_SELECTOR = 'p, li, blockquote, h1, h2, h3, h4, dd, td, figcaption';
const INLINE_PROTECTED_TAGS = new Set([
  'CODE',
  'PRE',
  'KBD',
  'SAMP',
  'VAR',
  'SVG',
  'MATH',
  'INPUT',
  'TEXTAREA',
  'BUTTON',
  'SELECT',
]);

const IMMERSIVE_TARGET_SELECTOR =
  '.immersive-translate-target-inner, .immersive-translate-target-wrapper, [data-immersive-translate-walked]';

const KEEP_TOKEN_RE = /(?:\[\s*\[|【\s*【)\s*MR_KEEP_(\d+)\s*(?:\]\s*\]|】\s*】)/g;
const ANY_PLACEHOLDER_RE = /(?:\[\s*\[|【\s*【)\s*MR_(KEEP|EL)_(\d+)\s*(?:\]\s*\]|】\s*】)/g;

export interface RenderedTokenRecord {
  readonly element: HTMLElement;
  readonly entry: WordEntry;
}

export interface ProcessorOptions {
  settings: ExtensionSettings;
  entries: readonly WordEntry[];
  gateway?: SafeRemoteTranslationGateway;
  doc?: Document;
  fetchAiSparseCandidates?: (item: SparseQueueItem) => Promise<readonly AiSparseCandidate[]>;
  onTokensRendered?: (tokens: readonly RenderedTokenRecord[]) => void;
}

function domainToPackId(domain: DomainFocus): PackId {
  switch (domain) {
    case 'tech':
      return 'domain-tech';
    case 'ecommerce':
      return 'domain-ecommerce';
    case 'academic':
      return 'domain-academic';
    case 'general':
    default:
      return 'core-zh-en';
  }
}

function aiCandidateId(source: string, target: string): string {
  const slug = target
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '');
  let h = 0x811c9dc5;
  const seed = `${source}|${target}`.toLowerCase();
  for (let i = 0; i < seed.length; i++) {
    h = Math.imul(h ^ seed.charCodeAt(i), 0x01000193) >>> 0;
  }
  return `ai:${slug || 'term'}-${h.toString(36)}`;
}

function getEnclosingBlock(node: Node, scopeRoot: Node): Element | null {
  let cur: Element | null = node.parentElement;
  let lastInside: Element | null = null;
  while (cur) {
    lastInside = cur;
    const tag = cur.tagName.toUpperCase();
    if (
      cur === scopeRoot ||
      cur.classList.contains('immersive-translate-target-inner') ||
      cur.classList.contains('immersive-translate-target-wrapper') ||
      tag === 'P' ||
      tag === 'LI' ||
      tag === 'BLOCKQUOTE' ||
      tag === 'DIV' ||
      tag === 'SECTION' ||
      tag === 'ARTICLE' ||
      tag === 'TD' ||
      tag === 'DD' ||
      tag === 'H1' ||
      tag === 'H2' ||
      tag === 'H3' ||
      tag === 'H4'
    ) {
      return cur;
    }
    cur = cur.parentElement;
  }
  return lastInside;
}

function hasScannedAncestorWithin(
  el: Element | null,
  scopeRoot: Node,
  mode: ExtensionSettings['mode'],
): boolean {
  let cur: Element | null = el;
  while (cur) {
    if (cur.getAttribute('data-mixread-scanned') === mode) {
      return true;
    }
    if (cur === scopeRoot) break;
    cur = cur.parentElement;
  }
  return false;
}

function hasCjkChars(text: string): boolean {
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c >= 0x4e00 && c <= 0x9fff) return true;
  }
  return false;
}

function englishProseRatio(text: string): { latinCount: number; cjkCount: number } {
  let latinCount = 0;
  let cjkCount = 0;
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if ((c >= 65 && c <= 90) || (c >= 97 && c <= 122)) {
      latinCount++;
    } else if (c >= 0x4e00 && c <= 0x9fff) {
      cjkCount++;
    }
  }
  return { latinCount, cjkCount };
}

/**
 * Constructs a calm editorial MixRead token element using strictly `createElement` + `textContent`
 * (ZERO `innerHTML` anywhere to guarantee XSS immunity).
 */
export function createTokenElement(
  doc: Document,
  entry: WordEntry,
  displayWord: string,
  originalText: string,
  mode: 'replace' | 'keep',
  modeClass: 'mixread-mode-a' | 'mixread-mode-b' | 'mixread-mode-c',
  settings: Pick<ExtensionSettings, 'subtleItalic' | 'showRuby'>,
): HTMLSpanElement {
  const wrapper = doc.createElement('span');
  wrapper.setAttribute('translate', 'no');
  wrapper.setAttribute('data-mixread', mode);
  wrapper.setAttribute('data-mixread-id', entry.id);
  wrapper.setAttribute('data-mixread-original', originalText);
  wrapper.setAttribute('tabindex', '0');

  const classes = ['notranslate', 'mixread-token', modeClass];
  if (settings.subtleItalic) {
    classes.push('mixread-italic');
  }
  if (displayWord.includes(' ') || displayWord.includes('-')) {
    classes.push('mixread-multiword');
  }
  wrapper.className = classes.join(' ');

  if (settings.showRuby) {
    const ruby = doc.createElement('ruby');
    ruby.className = 'mixread-ruby';

    const wordSpan = doc.createElement('span');
    wordSpan.className = 'mixread-word';
    wordSpan.textContent = displayWord;

    const rpOpen = doc.createElement('rp');
    rpOpen.textContent = '(';

    const rt = doc.createElement('rt');
    rt.className = 'mixread-rt';
    rt.textContent = entry.zhMeaning;

    const rpClose = doc.createElement('rp');
    rpClose.textContent = ')';

    ruby.appendChild(wordSpan);
    ruby.appendChild(rpOpen);
    ruby.appendChild(rt);
    ruby.appendChild(rpClose);
    wrapper.appendChild(ruby);
  } else {
    const wordSpan = doc.createElement('span');
    wordSpan.className = 'mixread-word';
    wordSpan.textContent = displayWord;
    wrapper.appendChild(wordSpan);
  }

  return wrapper;
}

/**
 * Pure DOM processor implementing MixRead v3 Modes A, B, and C plus optional
 * viewport-batched AI sparse vocabulary assist (`ViewportAiSparseQueue`).
 *
 * Formal invariants mirrored from Lean 4 `DualModeWeb.lean`:
 * - `code_nodes_invariant`: CODE/PRE/KBD/SAMP/TEXTAREA/INPUT/SVG/MATH/contenteditable untouched
 * - `notranslate_wrap_idempotent`: `apply(apply(node)) == apply(node)` (zero double-wrapping)
 */
export class MixReadDomProcessor {
  private readonly doc: Document;
  private settings: ExtensionSettings;
  private matcher: SparseMatcher;
  private gateway?: SafeRemoteTranslationGateway;
  private fetchAiSparseCandidates?: (item: SparseQueueItem) => Promise<readonly AiSparseCandidate[]>;
  private readonly onTokensRendered?: (tokens: readonly RenderedTokenRecord[]) => void;

  private readonly processedTextNodes = new WeakSet<Text>();
  private readonly originalModeCNodes = new WeakMap<Element, Node[]>();
  private readonly dynamicEntries = new Map<string, WordEntry>();
  private intersectionObserver: IntersectionObserver | null = null;
  private aiSparseObserver: IntersectionObserver | null = null;
  private aiSparseQueue: ViewportAiSparseQueue | null = null;

  constructor(options: ProcessorOptions) {
    this.doc = options.doc ?? document;
    this.settings = options.settings;
    this.matcher = new SparseMatcher(options.entries);
    this.gateway = options.gateway;
    this.fetchAiSparseCandidates = options.fetchAiSparseCandidates;
    this.onTokensRendered = options.onTokensRendered;
  }

  updateConfig(
    settings: ExtensionSettings,
    entries: readonly WordEntry[],
    gateway?: SafeRemoteTranslationGateway,
    fetchAiSparseCandidates?: (item: SparseQueueItem) => Promise<readonly AiSparseCandidate[]>,
  ): void {
    this.settings = settings;
    this.matcher = new SparseMatcher(entries);
    if (gateway !== undefined) {
      this.gateway = gateway;
    }
    if (fetchAiSparseCandidates !== undefined) {
      this.fetchAiSparseCandidates = fetchAiSparseCandidates;
      this.aiSparseQueue?.clear();
      this.aiSparseQueue = null;
    }
  }

  getDynamicEntry(wordId: string): WordEntry | undefined {
    return this.dynamicEntries.get(wordId);
  }

  /**
   * Entry point honoring the active `WebMode`.
   * Mode A & B execute synchronously in < 3 ms; optional AI sparse assist and Mode C
   * observe viewport paragraphs lazily without ever stalling the DOM.
   */
  apply(root: Node): number {
    if (!this.settings.enabled) return 0;
    if (this.settings.mode === 'modeA_ZhToTarget') {
      const count = this.applyModeA(root);
      if (this.settings.aiSparseAssist && this.fetchAiSparseCandidates) {
        this.observeAiSparse(root);
      }
      return count;
    }
    if (this.settings.mode === 'modeB_EnDocKeep') {
      return this.applyModeB(root);
    }
    return this.observeModeC(root);
  }

  /**
   * Mode A (`modeA_ZhToTarget`): sparse Chinese -> English inline replacement
   * with subtle italic + understated `<ruby>` annotation. Strictly idempotent.
   */
  applyModeA(root: Node): number {
    const textNodes = this.collectEligibleTextNodes(root, 'modeA_ZhToTarget');
    if (textNodes.length === 0) return 0;

    const blockSeenWords = new WeakMap<Element, Set<string>>();
    const touchedBlocks = new Set<Element>();
    const renderedTokens: RenderedTokenRecord[] = [];
    let replacedCount = 0;

    for (const textNode of textNodes) {
      const value = textNode.nodeValue ?? '';
      this.processedTextNodes.add(textNode);
      if (value.length < 2 || !hasCjkChars(value)) continue;

      const block = getEnclosingBlock(textNode, root);
      let seenWords: Set<string> | undefined;
      if (block) {
        if (block.getAttribute('data-mixread-scanned') === 'modeA_ZhToTarget') {
          continue;
        }
        seenWords = blockSeenWords.get(block);
        if (!seenWords) {
          seenWords = new Set<string>();
          blockSeenWords.set(block, seenWords);
        }
        touchedBlocks.add(block);
      }

      const hits = this.matcher.matchChinese(value, {
        density: this.settings.density,
        seenWordIds: seenWords,
      });
      if (hits.length === 0) continue;

      replacedCount += this.replaceTextNodeWithHits(
        textNode,
        value,
        hits,
        'replace',
        'mixread-mode-a',
        renderedTokens,
      );
    }

    for (const block of touchedBlocks) {
      block.setAttribute('data-mixread-scanned', 'modeA_ZhToTarget');
    }
    if (renderedTokens.length > 0) {
      this.onTokensRendered?.(renderedTokens);
    }
    return replacedCount;
  }

  /**
   * Mode B (`modeB_EnDocKeep`): marks 3%-5% target English terms with
   * W3C `<span translate="no" class="notranslate" data-mixread="keep">` + subtle `<rt>`.
   * Strictly idempotent (`applyModeB(applyModeB(root)) === applyModeB(root)`).
   */
  applyModeB(root: Node): number {
    const textNodes = this.collectEligibleTextNodes(root, 'modeB_EnDocKeep');
    if (textNodes.length === 0) return 0;

    const blockSeenWords = new WeakMap<Element, Set<string>>();
    const touchedBlocks = new Set<Element>();
    const renderedTokens: RenderedTokenRecord[] = [];
    let wrappedCount = 0;

    for (const textNode of textNodes) {
      const value = textNode.nodeValue ?? '';
      this.processedTextNodes.add(textNode);
      if (value.length < 3) continue;

      const block = getEnclosingBlock(textNode, root);
      let seenWords: Set<string> | undefined;
      if (block) {
        if (block.getAttribute('data-mixread-scanned') === 'modeB_EnDocKeep') {
          continue;
        }
        seenWords = blockSeenWords.get(block);
        if (!seenWords) {
          seenWords = new Set<string>();
          blockSeenWords.set(block, seenWords);
        }
        touchedBlocks.add(block);
      }

      const hits = this.matcher.matchEnglish(value, {
        density: this.settings.density,
        seenWordIds: seenWords,
      });
      if (hits.length === 0) continue;

      wrappedCount += this.replaceTextNodeWithHits(
        textNode,
        value,
        hits,
        'keep',
        'mixread-mode-b',
        renderedTokens,
      );
    }

    for (const block of touchedBlocks) {
      block.setAttribute('data-mixread-scanned', 'modeB_EnDocKeep');
    }
    if (renderedTokens.length > 0) {
      this.onTokensRendered?.(renderedTokens);
    }
    return wrappedCount;
  }

  /**
   * Viewport-only AI sparse vocabulary assist (`ViewportAiSparseQueue`: max 3 paragraphs/batch,
   * bounded LRU cache, silent offline fallback, never touches code/links/inputs).
   */
  observeAiSparse(root: Node): number {
    this.disconnectAiSparseObserver();
    if (!this.settings.aiSparseAssist || !this.fetchAiSparseCandidates) return 0;

    const blocks = this.collectAiSparseBlocks(root);
    if (blocks.length === 0) return 0;

    if (typeof IntersectionObserver !== 'undefined') {
      this.aiSparseObserver = new IntersectionObserver(
        (entries) => {
          for (const entry of entries) {
            if (entry.isIntersecting) {
              const target = entry.target;
              this.aiSparseObserver?.unobserve(target);
              void this.applyAiSparseBlock(target);
            }
          }
        },
        { rootMargin: '150px 0px', threshold: 0.05 },
      );
      for (const el of blocks) {
        this.aiSparseObserver.observe(el);
      }
      return blocks.length;
    }

    // Fallback when IntersectionObserver is unavailable: queue first batch lazily
    for (const el of blocks.slice(0, MAX_BATCH_PARAGRAPHS)) {
      void this.applyAiSparseBlock(el);
    }
    return blocks.length;
  }

  /**
   * Runs AI sparse selection for a single Chinese prose block via `ViewportAiSparseQueue`,
   * wrapping accepted spans cleanly with subtle `-6deg` italic `<ruby>` matching Mode A aesthetics.
   */
  async applyAiSparseBlock(block: Element): Promise<number> {
    if (!this.settings.aiSparseAssist || !this.fetchAiSparseCandidates) return 0;
    if (isProtectedElement(block) || block.closest('a')) return 0;
    if (
      block.getAttribute('data-mixread-ai-done') === '1' ||
      block.getAttribute('data-mixread-ai-queued') === '1'
    ) {
      return 0;
    }

    const eligibleNodes = this.collectAiEligibleTextNodes(block);
    if (eligibleNodes.length === 0) return 0;

    const paragraphText = eligibleNodes
      .map((n) => n.nodeValue ?? '')
      .join('')
      .replace(/\s+/g, ' ')
      .trim();
    if (paragraphText.length < 12 || !hasCjkChars(paragraphText)) return 0;

    block.setAttribute('data-mixread-ai-queued', '1');

    const existingTargets = Array.from(block.querySelectorAll('.mixread-token .mixread-word'))
      .map((el) => el.textContent?.trim() ?? '')
      .filter(Boolean);

    const remainingBudget = Math.max(0, MAX_WORDS_PER_PARAGRAPH - Math.min(2, existingTargets.length));
    if (remainingBudget === 0) {
      block.setAttribute('data-mixread-ai-done', '1');
      block.removeAttribute('data-mixread-ai-queued');
      return 0;
    }

    const queue = this.ensureAiSparseQueue();
    let candidates: AiSparseCandidate[];
    try {
      candidates = await queue.enqueue({
        paragraph: paragraphText,
        lang: 'zh',
        domainFocus: this.settings.aiDomainFocus,
        maxCount: remainingBudget,
        existingTargets,
        protectedSpans: findTextProtectedSpans(paragraphText),
      });
    } catch {
      candidates = [];
    }

    block.removeAttribute('data-mixread-ai-queued');
    if (!block.isConnected || !this.settings.enabled || candidates.length === 0) {
      block.setAttribute('data-mixread-ai-done', '1');
      return 0;
    }

    const renderedTokens: RenderedTokenRecord[] = [];
    const usedSources = new Set<string>();
    let wrapped = 0;

    for (const cand of candidates) {
      if (usedSources.has(cand.source)) continue;
      const freshNodes = this.collectAiEligibleTextNodes(block);
      for (const textNode of freshNodes) {
        const val = textNode.nodeValue ?? '';
        const idx = val.indexOf(cand.source);
        if (idx === -1) continue;

        const parent = textNode.parentNode;
        if (!parent) continue;

        const entry: WordEntry = {
          id: aiCandidateId(cand.source, cand.target),
          packId: domainToPackId(this.settings.aiDomainFocus),
          source: cand.source,
          target: cand.target,
          ipa: cand.reading || '',
          pos: cand.pos || 'n.',
          zhMeaning: cand.meaning || cand.source,
          tier: 4,
        };
        this.dynamicEntries.set(entry.id, entry);

        const frag = this.doc.createDocumentFragment();
        if (idx > 0) {
          const before = this.doc.createTextNode(val.slice(0, idx));
          this.processedTextNodes.add(before);
          frag.appendChild(before);
        }

        const tokenEl = createTokenElement(
          this.doc,
          entry,
          entry.target,
          cand.source,
          'replace',
          'mixread-mode-a',
          this.settings,
        );
        tokenEl.setAttribute('data-mixread-ai', '1');
        frag.appendChild(tokenEl);

        const afterIdx = idx + cand.source.length;
        if (afterIdx < val.length) {
          const after = this.doc.createTextNode(val.slice(afterIdx));
          this.processedTextNodes.add(after);
          frag.appendChild(after);
        }

        parent.replaceChild(frag, textNode);
        renderedTokens.push({ element: tokenEl, entry });
        usedSources.add(cand.source);
        wrapped++;
        break;
      }
    }

    block.setAttribute('data-mixread-ai-done', '1');
    if (renderedTokens.length > 0) {
      this.onTokensRendered?.(renderedTokens);
    }
    return wrapped;
  }

  /**
   * Mode C (`modeC_LightTranslateKeep`): viewport-only `IntersectionObserver` setup
   * so only paragraphs near the user's screen invoke `SafeRemoteTranslationGateway`.
   */
  observeModeC(root: Node): number {
    this.disconnectModeCObserver();
    const candidates = this.collectModeCBlocks(root);
    if (candidates.length === 0) return 0;

    if (typeof IntersectionObserver !== 'undefined') {
      this.intersectionObserver = new IntersectionObserver(
        (entries) => {
          for (const entry of entries) {
            if (entry.isIntersecting) {
              const target = entry.target;
              this.intersectionObserver?.unobserve(target);
              void this.processModeCBlock(target);
            }
          }
        },
        { rootMargin: '200px 0px', threshold: 0.01 },
      );
      for (const el of candidates) {
        this.intersectionObserver.observe(el);
      }
      return candidates.length;
    }

    // Fallback when IntersectionObserver is unavailable
    for (const el of candidates) {
      void this.processModeCBlock(el);
    }
    return candidates.length;
  }

  /**
   * Deterministically translates all eligible Mode C blocks inside `root` (awaitable for tests).
   */
  async applyModeCNow(root: Node): Promise<number> {
    const blocks = this.collectModeCBlocks(root);
    let processed = 0;
    for (const block of blocks) {
      if (await this.processModeCBlock(block)) {
        processed++;
      }
    }
    return processed;
  }

  /**
   * Translates a single visible English prose block through `SafeRemoteTranslationGateway`
   * (PII-redacted!) while preserving 3%-5% target English terms inline and keeping any
   * nested `<code>`/`<kbd>`/`<samp>` elements 100% untouched. Strictly idempotent.
   */
  async processModeCBlock(block: Element): Promise<boolean> {
    if (!this.gateway) return false;
    if (isProtectedElement(block)) return false;
    if (
      block.getAttribute('data-mixread-translated') === '1' ||
      block.getAttribute('data-mixread-translating') === '1'
    ) {
      return false;
    }

    const rawText = block.textContent?.trim() ?? '';
    const { latinCount, cjkCount } = englishProseRatio(rawText);
    if (latinCount < 16 || cjkCount > latinCount * 0.35) {
      return false;
    }

    block.setAttribute('data-mixread-translating', '1');

    try {
      // Snapshot original children for clean restore() and extract inline protected nodes untouched
      const originalChildren = Array.from(block.childNodes);
      const protectedElements: Node[] = [];
      const keptHits: Array<{ matchedText: string; entry: WordEntry }> = [];
      const seenWordIds = new Set<string>();
      const promptParts: string[] = [];

      const serializeChild = (node: Node): void => {
        if (node.nodeType === 3) {
          const text = node.nodeValue ?? '';
          const hits = this.matcher.matchEnglish(text, {
            density: this.settings.density,
            seenWordIds,
          });
          if (hits.length === 0) {
            promptParts.push(text);
            return;
          }
          let cursor = 0;
          for (const hit of hits) {
            if (hit.start > cursor) {
              promptParts.push(text.slice(cursor, hit.start));
            }
            const idx = keptHits.length;
            keptHits.push({ matchedText: hit.matchedText, entry: hit.entry });
            promptParts.push(`[[MR_KEEP_${idx}]]`);
            cursor = hit.end;
          }
          if (cursor < text.length) {
            promptParts.push(text.slice(cursor));
          }
          return;
        }

        if (node.nodeType === 1) {
          const el = node as Element;
          if (INLINE_PROTECTED_TAGS.has(el.tagName.toUpperCase()) || isProtectedElement(el)) {
            const idx = protectedElements.length;
            protectedElements.push(el);
            promptParts.push(`[[MR_EL_${idx}]]`);
            return;
          }
          // Traverse non-protected inline formatting (em, strong, span)
          for (const child of Array.from(el.childNodes)) {
            serializeChild(child);
          }
        }
      };

      for (const child of originalChildren) {
        serializeChild(child);
      }

      const sourcePayload = promptParts.join('');
      const translation = await this.gateway.translate({
        text: sourcePayload,
        sourceLang: 'en',
        targetLang: 'zh-CN',
        preserveTerms: keptHits.map((h) => h.matchedText),
      });

      const translatedText = translation.translatedText.trim();
      if (!translatedText) {
        block.removeAttribute('data-mixread-translating');
        return false;
      }

      // Build calm single reading stream strictly via DOM nodes (zero innerHTML)
      const fragment = this.doc.createDocumentFragment();
      const renderedTokens: RenderedTokenRecord[] = [];
      let cursor = 0;
      ANY_PLACEHOLDER_RE.lastIndex = 0;
      const usedKeepIndices = new Set<number>();
      const usedElIndices = new Set<number>();
      let m: RegExpExecArray | null;

      while ((m = ANY_PLACEHOLDER_RE.exec(translatedText)) !== null) {
        if (m.index > cursor) {
          fragment.appendChild(this.doc.createTextNode(translatedText.slice(cursor, m.index)));
        }
        const kind = m[1];
        const idx = Number(m[2]);

        if (kind === 'KEEP' && idx < keptHits.length && !usedKeepIndices.has(idx)) {
          usedKeepIndices.add(idx);
          const item = keptHits[idx]!;
          const tokenEl = createTokenElement(
            this.doc,
            item.entry,
            item.matchedText,
            item.matchedText,
            'keep',
            'mixread-mode-c',
            this.settings,
          );
          renderedTokens.push({ element: tokenEl, entry: item.entry });
          fragment.appendChild(tokenEl);
        } else if (kind === 'EL' && idx < protectedElements.length && !usedElIndices.has(idx)) {
          usedElIndices.add(idx);
          fragment.appendChild(protectedElements[idx]!);
        }
        cursor = m.index + m[0].length;
      }

      if (cursor < translatedText.length) {
        fragment.appendChild(this.doc.createTextNode(translatedText.slice(cursor)));
      }

      // Re-attach any protected inline element that an external translator omitted
      for (let i = 0; i < protectedElements.length; i++) {
        if (!usedElIndices.has(i)) {
          fragment.appendChild(this.doc.createTextNode(' '));
          fragment.appendChild(protectedElements[i]!);
        }
      }

      // Save cloned backup for clean restore()
      this.originalModeCNodes.set(
        block,
        originalChildren.map((n) => n.cloneNode(true)),
      );

      while (block.firstChild) {
        block.removeChild(block.firstChild);
      }
      block.appendChild(fragment);
      block.setAttribute('data-mixread-translated', '1');
      block.setAttribute('data-mixread-scanned', 'modeC_LightTranslateKeep');
      block.removeAttribute('data-mixread-translating');
      if (renderedTokens.length > 0) {
        this.onTokensRendered?.(renderedTokens);
      }
      return true;
    } catch {
      block.removeAttribute('data-mixread-translating');
      return false;
    }
  }

  /**
   * Removes all highlights for a specific word ID (e.g. immediately after `"太简单 · 暂缓复现"`).
   */
  unwrapWordId(root: ParentNode, wordId: string): number {
    const tokens = Array.from(root.querySelectorAll('.mixread-token'));
    let removed = 0;
    for (const token of tokens) {
      if (token.getAttribute('data-mixread-id') !== wordId) continue;
      const original = token.getAttribute('data-mixread-original') ?? token.textContent ?? '';
      const textNode = this.doc.createTextNode(original);
      this.processedTextNodes.add(textNode);
      token.replaceWith(textNode);
      removed++;
    }
    return removed;
  }

  /**
   * Cleanly restores the DOM to its exact pre-MixRead state (when pausing or changing modes).
   */
  restore(root: ParentNode): void {
    this.disconnectModeCObserver();
    this.disconnectAiSparseObserver();
    this.aiSparseQueue?.clear();
    this.dynamicEntries.clear();

    // 1. Restore Mode C translated blocks
    const translatedBlocks = Array.from(root.querySelectorAll('[data-mixread-translated="1"]'));
    for (const block of translatedBlocks) {
      const saved = this.originalModeCNodes.get(block);
      if (saved) {
        while (block.firstChild) {
          block.removeChild(block.firstChild);
        }
        for (const node of saved) {
          block.appendChild(node.cloneNode(true));
        }
        this.originalModeCNodes.delete(block);
      }
      block.removeAttribute('data-mixread-translated');
      block.removeAttribute('data-mixread-translating');
    }

    // 2. Unwrap Mode A / Mode B / AI inline tokens
    const tokens = Array.from(root.querySelectorAll('.mixread-token[data-mixread]'));
    for (const token of tokens) {
      const original = token.getAttribute('data-mixread-original') ?? token.textContent ?? '';
      token.replaceWith(this.doc.createTextNode(original));
    }

    // 3. Clear idempotency & AI sparse stamps
    const stamped = Array.from(
      root.querySelectorAll(
        '[data-mixread-scanned], [data-mixread-bridged], [data-mixread-ai-queued], [data-mixread-ai-done]',
      ),
    );
    for (const el of stamped) {
      el.removeAttribute('data-mixread-scanned');
      el.removeAttribute('data-mixread-bridged');
      el.removeAttribute('data-mixread-ai-queued');
      el.removeAttribute('data-mixread-ai-done');
    }
    if (root instanceof Element) {
      root.removeAttribute('data-mixread-scanned');
      root.removeAttribute('data-mixread-bridged');
      root.removeAttribute('data-mixread-translated');
      root.removeAttribute('data-mixread-ai-queued');
      root.removeAttribute('data-mixread-ai-done');
    }
  }

  disconnectModeCObserver(): void {
    if (this.intersectionObserver) {
      this.intersectionObserver.disconnect();
      this.intersectionObserver = null;
    }
  }

  disconnectAiSparseObserver(): void {
    if (this.aiSparseObserver) {
      this.aiSparseObserver.disconnect();
      this.aiSparseObserver = null;
    }
  }

  private ensureAiSparseQueue(): ViewportAiSparseQueue {
    if (!this.aiSparseQueue) {
      this.aiSparseQueue = new ViewportAiSparseQueue({
        fetchCandidates: (item) =>
          this.fetchAiSparseCandidates ? this.fetchAiSparseCandidates(item) : Promise.resolve([]),
        maxBatchSize: MAX_BATCH_PARAGRAPHS,
        batchIntervalMs: 160,
        maxCacheEntries: MAX_SPARSE_CACHE_ENTRIES,
      });
    }
    return this.aiSparseQueue;
  }

  private collectEligibleTextNodes(root: Node, mode: ExtensionSettings['mode']): Text[] {
    if (root.nodeType === 1 && isProtectedElement(root as Element)) {
      return [];
    }
    if (root.nodeType === 3) {
      const t = root as Text;
      if (this.processedTextNodes.has(t) || isProtectedElement(t.parentElement)) {
        return [];
      }
      return [t];
    }

    const walker = this.doc.createTreeWalker(root, 4 /* NodeFilter.SHOW_TEXT */);
    const out: Text[] = [];
    let current: Node | null;
    while ((current = walker.nextNode()) !== null) {
      const textNode = current as Text;
      if (this.processedTextNodes.has(textNode)) continue;
      const parent = textNode.parentElement;
      if (!parent || isProtectedElement(parent)) continue;
      if (hasScannedAncestorWithin(parent, root, mode)) continue;
      if (!textNode.nodeValue || !textNode.nodeValue.trim()) continue;
      out.push(textNode);
    }
    return out;
  }

  /**
   * Collects eligible text nodes inside a prose block for AI sparse assist,
   * strictly excluding code, inputs, links (`<a>`), and already-wrapped MixRead tokens.
   */
  private collectAiEligibleTextNodes(block: Element): Text[] {
    const walker = this.doc.createTreeWalker(block, 4 /* NodeFilter.SHOW_TEXT */);
    const out: Text[] = [];
    let current: Node | null;
    while ((current = walker.nextNode()) !== null) {
      const textNode = current as Text;
      const parent = textNode.parentElement;
      if (!parent || isProtectedElement(parent) || parent.closest('a')) continue;
      if (!textNode.nodeValue || !textNode.nodeValue.trim()) continue;
      out.push(textNode);
    }
    return out;
  }

  private collectAiSparseBlocks(root: Node): Element[] {
    const blocks: Element[] = [];
    const seen = new Set<Element>();

    const consider = (el: Element): void => {
      if (seen.has(el)) return;
      if (isProtectedElement(el) || el.closest('a')) return;
      if (
        el.getAttribute('data-mixread-ai-done') === '1' ||
        el.getAttribute('data-mixread-ai-queued') === '1'
      ) {
        return;
      }
      if (el.querySelector('p, blockquote, ul, ol, table')) return;
      const text = (el.textContent ?? '').replace(/\s+/g, ' ').trim();
      if (text.length < 16 || !hasCjkChars(text)) return;
      seen.add(el);
      blocks.push(el);
    };

    if (root.nodeType === 1) {
      const rootEl = root as Element;
      if (rootEl.matches(BLOCK_SELECTOR)) consider(rootEl);
      for (const el of Array.from(rootEl.querySelectorAll(BLOCK_SELECTOR))) consider(el);
    } else if ('querySelectorAll' in root) {
      for (const el of Array.from((root as ParentNode).querySelectorAll(BLOCK_SELECTOR))) {
        consider(el);
      }
    }
    return blocks;
  }

  private collectModeCBlocks(root: Node): Element[] {
    const blocks: Element[] = [];
    const seen = new Set<Element>();

    const consider = (el: Element): void => {
      if (seen.has(el)) return;
      if (isProtectedElement(el)) return;
      if (el.getAttribute('data-mixread-translated') === '1') return;
      // Only translate leaf-ish prose blocks (avoid translating outer wrapper + inner <p> twice)
      if (el.querySelector('p, blockquote, ul, ol, table')) return;
      const { latinCount, cjkCount } = englishProseRatio(el.textContent ?? '');
      if (latinCount < 16 || cjkCount > latinCount * 0.35) return;
      seen.add(el);
      blocks.push(el);
    };

    if (root.nodeType === 1) {
      const rootEl = root as Element;
      if (rootEl.matches(BLOCK_SELECTOR)) {
        consider(rootEl);
      }
      for (const el of Array.from(rootEl.querySelectorAll(BLOCK_SELECTOR))) {
        consider(el);
      }
    } else if ('querySelectorAll' in root) {
      for (const el of Array.from((root as ParentNode).querySelectorAll(BLOCK_SELECTOR))) {
        consider(el);
      }
    }
    return blocks;
  }

  private replaceTextNodeWithHits(
    textNode: Text,
    value: string,
    hits: readonly MatchHit[],
    tokenMode: 'replace' | 'keep',
    modeClass: 'mixread-mode-a' | 'mixread-mode-b',
    renderedOut?: RenderedTokenRecord[],
  ): number {
    const parent = textNode.parentNode;
    if (!parent) return 0;

    const fragment = this.doc.createDocumentFragment();
    let cursor = 0;

    for (const hit of hits) {
      if (hit.start > cursor) {
        const before = this.doc.createTextNode(value.slice(cursor, hit.start));
        this.processedTextNodes.add(before);
        fragment.appendChild(before);
      }

      const displayWord = tokenMode === 'replace' ? hit.entry.target : hit.matchedText;
      const tokenEl = createTokenElement(
        this.doc,
        hit.entry,
        displayWord,
        hit.matchedText,
        tokenMode,
        modeClass,
        this.settings,
      );
      renderedOut?.push({ element: tokenEl, entry: hit.entry });
      fragment.appendChild(tokenEl);
      cursor = hit.end;
    }

    if (cursor < value.length) {
      const after = this.doc.createTextNode(value.slice(cursor));
      this.processedTextNodes.add(after);
      fragment.appendChild(after);
    }

    parent.replaceChild(fragment, textNode);
    return hits.length;
  }
}

/**
 * Low-CPU synergy bridge for Immersive Translate (沉浸式翻译) & browser page translators.
 *
 * Watches `.immersive-translate-target-inner` and `[data-immersive-translate-walked]`
 * via `MutationObserver` + `requestIdleCallback` debounce with strict idempotency guards
 * (`data-mixread-bridged="1"` and `[data-mixread]` skip) so ZERO double-wrapping ever occurs.
 */
export class ImmersiveTranslateBridge {
  private observer: MutationObserver | null = null;
  private readonly pending = new Set<Element>();
  private scheduledHandle: number | null = null;
  private scheduledKind: 'idle' | 'timeout' | null = null;

  constructor(private readonly processor: MixReadDomProcessor) {}

  start(root: Node): void {
    this.stop();
    // Initial pass for any already-present Immersive Translate nodes
    this.processNow(root);

    if (typeof MutationObserver === 'undefined') return;
    this.observer = new MutationObserver((mutations) => {
      for (const m of mutations) {
        if (m.type === 'attributes' && m.target.nodeType === 1) {
          this.enqueueCandidate(m.target as Element);
        } else if (m.type === 'childList') {
          for (const added of Array.from(m.addedNodes)) {
            if (added.nodeType !== 1) continue;
            const el = added as Element;
            if (el.hasAttribute('data-mixread') || el.closest('[data-mixread]')) continue;
            this.enqueueCandidate(el);
          }
        }
      }
      if (this.pending.size > 0) {
        this.scheduleFlush();
      }
    });

    this.observer.observe(root, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['data-immersive-translate-walked'],
    });
  }

  stop(): void {
    if (this.observer) {
      this.observer.disconnect();
      this.observer = null;
    }
    this.cancelScheduled();
    this.pending.clear();
  }

  /**
   * Synchronous deterministic pass (also used by tests to verify idempotency).
   */
  processNow(root: Node): number {
    let count = 0;
    if (root.nodeType === 1) {
      const rootEl = root as Element;
      if (rootEl.matches(IMMERSIVE_TARGET_SELECTOR)) {
        count += this.processBridgeElement(rootEl);
      }
      const targets = Array.from(rootEl.querySelectorAll(IMMERSIVE_TARGET_SELECTOR));
      for (const target of targets) {
        count += this.processBridgeElement(target);
      }
    } else if ('querySelectorAll' in root) {
      const targets = Array.from((root as ParentNode).querySelectorAll(IMMERSIVE_TARGET_SELECTOR));
      for (const target of targets) {
        count += this.processBridgeElement(target);
      }
    }
    return count;
  }

  flushPending(): number {
    this.cancelScheduled();
    const batch = Array.from(this.pending);
    this.pending.clear();
    let count = 0;
    for (const el of batch) {
      count += this.processBridgeElement(el);
    }
    return count;
  }

  private enqueueCandidate(el: Element): void {
    if (isProtectedElement(el)) return;
    if (el.matches(IMMERSIVE_TARGET_SELECTOR)) {
      if (el.getAttribute('data-mixread-bridged') !== '1') {
        this.pending.add(el);
      }
    }
    const nested = el.querySelectorAll(IMMERSIVE_TARGET_SELECTOR);
    for (const child of Array.from(nested)) {
      if (child.getAttribute('data-mixread-bridged') !== '1' && !isProtectedElement(child)) {
        this.pending.add(child);
      }
    }
  }

  private processBridgeElement(el: Element): number {
    if (isProtectedElement(el)) return 0;
    if (el.getAttribute('data-mixread-bridged') === '1') return 0;

    // Stamp BEFORE mutating so MutationObserver never re-enqueues self-mutations
    el.setAttribute('data-mixread-bridged', '1');
    return this.processor.applyModeB(el);
  }

  private scheduleFlush(): void {
    if (this.scheduledHandle !== null) return;
    const g = globalThis as unknown as {
      requestIdleCallback?: (cb: () => void, opts?: { timeout: number }) => number;
      cancelIdleCallback?: (handle: number) => void;
    };

    if (typeof g.requestIdleCallback === 'function') {
      this.scheduledKind = 'idle';
      this.scheduledHandle = g.requestIdleCallback(
        () => {
          this.scheduledHandle = null;
          this.scheduledKind = null;
          this.flushPending();
        },
        { timeout: 250 },
      );
    } else {
      this.scheduledKind = 'timeout';
      this.scheduledHandle = setTimeout(() => {
        this.scheduledHandle = null;
        this.scheduledKind = null;
        this.flushPending();
      }, 60) as unknown as number;
    }
  }

  private cancelScheduled(): void {
    if (this.scheduledHandle === null) return;
    const g = globalThis as unknown as {
      cancelIdleCallback?: (handle: number) => void;
    };
    if (this.scheduledKind === 'idle' && typeof g.cancelIdleCallback === 'function') {
      g.cancelIdleCallback(this.scheduledHandle);
    } else {
      clearTimeout(this.scheduledHandle);
    }
    this.scheduledHandle = null;
    this.scheduledKind = null;
  }
}

export { KEEP_TOKEN_RE };
