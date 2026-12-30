import type { TtsPort } from '../core/ports.ts';
import type {
  AiSentenceAnalysis,
  AiWordDeepDive,
  CustomTermRecord,
  DomainFocus,
  ExtensionSettings,
  RuntimeResponse,
} from '../core/types.ts';

export interface SelectionToolbarCallbacks {
  getSettings(): ExtensionSettings;
  tts: TtsPort;
  onDeepDive(req: {
    word: string;
    source?: string;
    sentence: string;
    domainFocus?: DomainFocus;
  }): Promise<RuntimeResponse<AiWordDeepDive>>;
  onAnalyzeSentence(req: {
    selection: string;
    pageContext?: string;
    domainFocus?: DomainFocus;
  }): Promise<RuntimeResponse<AiSentenceAnalysis>>;
  onAddCustomTerm(entry: {
    source: string;
    target: string;
    meaning: string;
    pos?: string;
    reading?: string;
    domain?: DomainFocus;
  }): Promise<RuntimeResponse<CustomTermRecord>>;
  onOpenOptions?(): void;
}

export interface SelectionRect {
  left: number;
  top: number;
  bottom: number;
  width: number;
}

const MIN_SELECTION_CHARS = 4;
const MAX_SELECTION_CHARS = 600;

const DISALLOWED_TAGS = new Set([
  'INPUT',
  'TEXTAREA',
  'SELECT',
  'OPTION',
  'BUTTON',
  'CODE',
  'PRE',
  'KBD',
  'SAMP',
  'SCRIPT',
  'STYLE',
  'SVG',
  'MATH',
]);

const SHADOW_STYLES = `
:host {
  all: initial;
  position: absolute;
  top: 0;
  left: 0;
  z-index: 2147483647;
  pointer-events: none;
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif;
}

* {
  box-sizing: border-box;
}

.mr-sel-toolbar {
  position: absolute;
  pointer-events: auto;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 4px 6px;
  border-radius: 9px;
  background: #fcfbf8;
  color: #1f242c;
  border: 1px solid rgba(31, 36, 44, 0.14);
  box-shadow: 0 8px 24px rgba(15, 20, 28, 0.14);
  font-size: 12px;
  line-height: 1.3;
  white-space: nowrap;
}

.mr-sel-toolbar[hidden],
.mr-sel-popover[hidden] {
  display: none !important;
}

.mr-sel-btn {
  appearance: none;
  border: none;
  background: transparent;
  color: inherit;
  padding: 4px 8px;
  border-radius: 6px;
  font: inherit;
  font-weight: 500;
  cursor: pointer;
  transition: background 120ms ease;
}

.mr-sel-btn:hover {
  background: rgba(61, 79, 99, 0.1);
}

.mr-sel-sep {
  width: 1px;
  height: 12px;
  background: rgba(31, 36, 44, 0.14);
  margin: 0 1px;
}

.mr-sel-popover {
  position: absolute;
  pointer-events: auto;
  width: 332px;
  max-width: calc(100vw - 24px);
  padding: 12px 14px;
  border-radius: 10px;
  background: #fcfbf8;
  color: #1f242c;
  border: 1px solid rgba(31, 36, 44, 0.14);
  box-shadow: 0 14px 34px rgba(15, 20, 28, 0.18);
  font-size: 12.5px;
  line-height: 1.5;
  text-align: left;
}

.mr-pop-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-bottom: 8px;
  border-bottom: 1px solid rgba(31, 36, 44, 0.1);
}

.mr-pop-title-wrap {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex-wrap: wrap;
}

.mr-pop-title {
  font-size: 13px;
  font-weight: 600;
}

.mr-pop-badges {
  display: inline-flex;
  gap: 4px;
  flex-wrap: wrap;
}

.mr-pop-badge {
  font-size: 10.5px;
  padding: 1px 6px;
  border-radius: 999px;
  border: 1px solid rgba(31, 36, 44, 0.2);
  opacity: 0.72;
}

.mr-pop-controls {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.mr-pop-icon-btn {
  appearance: none;
  border: 1px solid rgba(31, 36, 44, 0.18);
  background: transparent;
  color: inherit;
  border-radius: 6px;
  padding: 2px 7px;
  font-size: 11px;
  cursor: pointer;
}

.mr-pop-icon-btn:hover {
  background: rgba(61, 79, 99, 0.1);
}

.mr-pop-body {
  margin-top: 9px;
  max-height: 300px;
  overflow-y: auto;
}

.mr-pop-row {
  margin-bottom: 7px;
}

.mr-pop-row:last-child {
  margin-bottom: 0;
}

.mr-pop-label {
  font-weight: 600;
  opacity: 0.72;
  margin-right: 4px;
}

.mr-pop-term-list {
  display: flex;
  flex-direction: column;
  gap: 5px;
  margin-top: 4px;
}

.mr-pop-term-item {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  padding: 5px 8px;
  border-radius: 6px;
  background: rgba(31, 36, 44, 0.045);
}

.mr-pop-term-main {
  font-weight: 600;
  font-style: italic;
}

.mr-pop-term-meaning {
  opacity: 0.85;
  margin-left: 4px;
}

.mr-pop-term-note {
  display: block;
  font-size: 11.5px;
  opacity: 0.68;
}

.mr-pop-form {
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.mr-pop-field {
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-size: 11.5px;
}

.mr-pop-field span {
  opacity: 0.72;
}

.mr-pop-field input {
  width: 100%;
  padding: 5px 8px;
  border: 1px solid rgba(31, 36, 44, 0.2);
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 12px;
}

.mr-pop-form-actions {
  display: flex;
  gap: 6px;
  margin-top: 2px;
}

.mr-pop-primary {
  appearance: none;
  border: 1px solid #314357;
  background: #314357;
  color: #fcfbf8;
  border-radius: 6px;
  padding: 4px 11px;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}

.mr-pop-secondary {
  appearance: none;
  border: 1px solid rgba(31, 36, 44, 0.2);
  background: transparent;
  color: inherit;
  border-radius: 6px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}

.mr-pop-muted {
  opacity: 0.72;
}

.mr-pop-link {
  margin-top: 6px;
  appearance: none;
  border: none;
  background: transparent;
  color: inherit;
  text-decoration: underline;
  text-underline-offset: 2px;
  padding: 0;
  font-size: 12px;
  cursor: pointer;
}

@media (prefers-color-scheme: dark) {
  .mr-sel-toolbar,
  .mr-sel-popover {
    background: #1c2026;
    color: #e9ecf1;
    border-color: rgba(233, 236, 241, 0.16);
    box-shadow: 0 12px 32px rgba(0, 0, 0, 0.48);
  }

  .mr-sel-sep {
    background: rgba(233, 236, 241, 0.16);
  }

  .mr-pop-header {
    border-bottom-color: rgba(233, 236, 241, 0.12);
  }

  .mr-pop-badge,
  .mr-pop-icon-btn,
  .mr-pop-field input,
  .mr-pop-secondary {
    border-color: rgba(233, 236, 241, 0.22);
  }

  .mr-pop-term-item {
    background: rgba(233, 236, 241, 0.06);
  }

  .mr-pop-primary {
    border-color: #9fb7cf;
    background: #9fb7cf;
    color: #14171c;
  }
}
`;

function clearEl(el: Element): void {
  while (el.firstChild) {
    el.removeChild(el.firstChild);
  }
}

function hasCjk(text: string): boolean {
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c >= 0x4e00 && c <= 0x9fff) return true;
  }
  return false;
}

function isDisallowedNode(node: Node | null): boolean {
  if (!node) return false;
  let cur: Element | null = node.nodeType === 1 ? (node as Element) : node.parentElement;
  while (cur) {
    if (DISALLOWED_TAGS.has(cur.tagName.toUpperCase())) return true;
    const ce = cur.getAttribute('contenteditable');
    if (ce === 'true' || ce === '' || cur.getAttribute('role') === 'textbox') return true;
    if (typeof (cur as HTMLElement).isContentEditable === 'boolean' && (cur as HTMLElement).isContentEditable) {
      return true;
    }
    const mrKind = cur.getAttribute('data-mixread');
    if (mrKind === 'hover-card' || mrKind === 'selection-toolbar-host') return true;
    cur = cur.parentElement;
  }
  return false;
}

function extractSelectionPageContext(node: Node | null, fallback: string): string {
  const el = node ? (node.nodeType === 1 ? (node as Element) : node.parentElement) : null;
  const block = el?.closest('p, li, blockquote, article, section, td, dd, div') ?? el;
  const raw = (block?.textContent ?? fallback).replace(/\s+/g, ' ').trim();
  return raw.slice(0, 320);
}

/**
 * Shadow-DOM isolated floating selection toolbar & calm editorial result popover.
 *
 * - Strictly ZERO `innerHTML` usage (100% DOM APIs + `textContent`).
 * - Guards against inputs, textareas, contenteditable regions, and code blocks.
 * - Actions: 语境精讲 · 长难句拆解 · 术语入词库 · 朗读.
 */
export class SelectionToolbarController {
  private readonly doc: Document;
  private readonly host: HTMLDivElement;
  private readonly shadow: ShadowRoot;
  private readonly toolbar: HTMLDivElement;
  private readonly popover: HTMLDivElement;
  private readonly popTitle: HTMLSpanElement;
  private readonly popBadges: HTMLSpanElement;
  private readonly popCopyBtn: HTMLButtonElement;
  private readonly popBody: HTMLDivElement;

  private attached = false;
  private activeSelection = '';
  private activeContext = '';
  private activeRect: SelectionRect | null = null;
  private lastCopyText = '';

  private readonly boundMouseUp: (e: Event) => void;
  private readonly boundKeyUp: (e: Event) => void;
  private readonly boundMouseDown: (e: Event) => void;
  private readonly boundKeyDown: (e: Event) => void;

  constructor(
    private readonly callbacks: SelectionToolbarCallbacks,
    doc: Document = document,
  ) {
    this.doc = doc;
    this.host = doc.createElement('div');
    this.host.setAttribute('data-mixread', 'selection-toolbar-host');
    this.host.setAttribute('translate', 'no');
    this.shadow = this.host.attachShadow({ mode: 'open' });

    const styleEl = doc.createElement('style');
    styleEl.textContent = SHADOW_STYLES;
    this.shadow.appendChild(styleEl);

    // Floating editorial toolbar
    this.toolbar = doc.createElement('div');
    this.toolbar.className = 'mr-sel-toolbar';
    this.toolbar.setAttribute('role', 'toolbar');
    this.toolbar.setAttribute('aria-label', 'MixRead 划词 AI 工具条');
    this.toolbar.hidden = true;

    const actions: ReadonlyArray<readonly [action: string, label: string, handler: () => void]> = [
      ['deep-dive', '语境精讲', () => void this.runDeepDive()],
      ['analyze-sentence', '长难句拆解', () => void this.runAnalyzeSentence()],
      ['add-term', '术语入词库', () => this.openAddTermForm()],
      ['speak', '朗读', () => this.runSpeak()],
    ];

    actions.forEach(([action, label, handler], idx) => {
      if (idx > 0) {
        const sep = doc.createElement('span');
        sep.className = 'mr-sel-sep';
        sep.setAttribute('aria-hidden', 'true');
        this.toolbar.appendChild(sep);
      }
      const btn = doc.createElement('button');
      btn.type = 'button';
      btn.className = 'mr-sel-btn';
      btn.setAttribute('data-action', action);
      btn.textContent = label;
      btn.addEventListener('mousedown', (ev) => ev.preventDefault());
      btn.addEventListener('click', (ev) => {
        ev.stopPropagation();
        handler();
      });
      this.toolbar.appendChild(btn);
    });
    this.shadow.appendChild(this.toolbar);

    // Adjacent editorial popover
    this.popover = doc.createElement('div');
    this.popover.className = 'mr-sel-popover';
    this.popover.setAttribute('role', 'dialog');
    this.popover.setAttribute('aria-label', 'MixRead AI 解析面板');
    this.popover.hidden = true;

    const popHeader = doc.createElement('div');
    popHeader.className = 'mr-pop-header';

    const titleWrap = doc.createElement('div');
    titleWrap.className = 'mr-pop-title-wrap';

    this.popTitle = doc.createElement('span');
    this.popTitle.className = 'mr-pop-title';
    this.popBadges = doc.createElement('span');
    this.popBadges.className = 'mr-pop-badges';
    titleWrap.appendChild(this.popTitle);
    titleWrap.appendChild(this.popBadges);

    const controls = doc.createElement('div');
    controls.className = 'mr-pop-controls';

    this.popCopyBtn = doc.createElement('button');
    this.popCopyBtn.type = 'button';
    this.popCopyBtn.className = 'mr-pop-icon-btn';
    this.popCopyBtn.setAttribute('data-action', 'copy');
    this.popCopyBtn.textContent = '复制';
    this.popCopyBtn.addEventListener('click', (ev) => {
      ev.stopPropagation();
      void this.copyPopoverText();
    });

    const closeBtn = doc.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'mr-pop-icon-btn';
    closeBtn.setAttribute('data-action', 'close');
    closeBtn.setAttribute('aria-label', '关闭');
    closeBtn.textContent = '×';
    closeBtn.addEventListener('click', (ev) => {
      ev.stopPropagation();
      this.hide();
    });

    controls.appendChild(this.popCopyBtn);
    controls.appendChild(closeBtn);
    popHeader.appendChild(titleWrap);
    popHeader.appendChild(controls);

    this.popBody = doc.createElement('div');
    this.popBody.className = 'mr-pop-body';

    this.popover.appendChild(popHeader);
    this.popover.appendChild(this.popBody);
    this.shadow.appendChild(this.popover);

    this.boundMouseUp = (e) => {
      if (this.isEventInsideHost(e)) return;
      this.handleSelectionCheck();
    };
    this.boundKeyUp = (e) => {
      const ke = e as KeyboardEvent;
      if (ke.key === 'Escape') return;
      if (this.isEventInsideHost(e)) return;
      this.handleSelectionCheck();
    };
    this.boundMouseDown = (e) => {
      if (this.isEventInsideHost(e)) return;
      this.hide();
    };
    this.boundKeyDown = (e) => {
      if ((e as KeyboardEvent).key === 'Escape') {
        this.hide();
      }
    };
  }

  attach(): void {
    if (this.attached) return;
    this.attached = true;
    if (this.doc.body && !this.host.parentNode) {
      this.doc.body.appendChild(this.host);
    }
    this.doc.addEventListener('mouseup', this.boundMouseUp, true);
    this.doc.addEventListener('keyup', this.boundKeyUp, true);
    this.doc.addEventListener('mousedown', this.boundMouseDown, true);
    this.doc.addEventListener('keydown', this.boundKeyDown, true);
  }

  detach(): void {
    if (!this.attached) return;
    this.attached = false;
    this.hide();
    this.doc.removeEventListener('mouseup', this.boundMouseUp, true);
    this.doc.removeEventListener('keyup', this.boundKeyUp, true);
    this.doc.removeEventListener('mousedown', this.boundMouseDown, true);
    this.doc.removeEventListener('keydown', this.boundKeyDown, true);
    this.host.remove();
  }

  /**
   * Inspects the current document selection and opens or hides the toolbar
   * obeying settings, non-input/non-editable guards, and 4..600 char bounds.
   */
  handleSelectionCheck(): boolean {
    const settings = this.callbacks.getSettings();
    if (!settings.enabled || !settings.aiSelectionToolbar) {
      this.hide();
      return false;
    }

    if (isDisallowedNode(this.doc.activeElement)) {
      this.hide();
      return false;
    }

    const sel = this.doc.defaultView?.getSelection?.() ?? this.doc.getSelection?.();
    if (!sel || sel.isCollapsed || sel.rangeCount === 0) {
      return false;
    }

    const range = sel.getRangeAt(0);
    if (
      isDisallowedNode(sel.anchorNode) ||
      isDisallowedNode(sel.focusNode) ||
      isDisallowedNode(range.commonAncestorContainer)
    ) {
      this.hide();
      return false;
    }

    const trimmed = sel.toString().replace(/\s+/g, ' ').trim();
    if (trimmed.length < MIN_SELECTION_CHARS || trimmed.length > MAX_SELECTION_CHARS) {
      this.hide();
      return false;
    }

    const rawRect = range.getBoundingClientRect();
    const rect: SelectionRect = {
      left: rawRect.left || 40,
      top: rawRect.top || 40,
      bottom: rawRect.bottom || 60,
      width: rawRect.width || 120,
    };
    const context = extractSelectionPageContext(range.commonAncestorContainer, trimmed);
    return this.showForSelection(trimmed, rect, context);
  }

  /**
   * Opens the floating toolbar for a validated text selection (also directly testable).
   */
  showForSelection(text: string, rect: SelectionRect, pageContext?: string): boolean {
    const settings = this.callbacks.getSettings();
    if (!settings.enabled || !settings.aiSelectionToolbar) {
      this.hide();
      return false;
    }

    const clean = text.replace(/\s+/g, ' ').trim();
    if (clean.length < MIN_SELECTION_CHARS || clean.length > MAX_SELECTION_CHARS) {
      this.hide();
      return false;
    }

    if (this.doc.body && !this.host.parentNode) {
      this.doc.body.appendChild(this.host);
    }

    this.activeSelection = clean;
    this.activeContext = (pageContext ?? clean).replace(/\s+/g, ' ').trim().slice(0, 320);
    this.activeRect = rect;
    this.popover.hidden = true;
    this.toolbar.hidden = false;
    this.positionElements(rect);
    return true;
  }

  hide(): void {
    this.toolbar.hidden = true;
    this.popover.hidden = true;
    this.activeSelection = '';
    this.activeContext = '';
    this.activeRect = null;
    this.lastCopyText = '';
  }

  isVisible(): boolean {
    return !this.toolbar.hidden;
  }

  isPopoverVisible(): boolean {
    return !this.popover.hidden;
  }

  getHostElement(): HTMLDivElement {
    return this.host;
  }

  getShadowRoot(): ShadowRoot {
    return this.shadow;
  }

  private isEventInsideHost(e: Event): boolean {
    const path = typeof e.composedPath === 'function' ? e.composedPath() : [];
    if (path.includes(this.host) || path.includes(this.shadow)) return true;
    const target = e.target;
    return target instanceof Node ? this.host.contains(target) : false;
  }

  private positionElements(rect: SelectionRect): void {
    const scrollX = this.doc.defaultView?.scrollX ?? 0;
    const scrollY = this.doc.defaultView?.scrollY ?? 0;
    const viewW = this.doc.defaultView?.innerWidth ?? 1024;
    const viewH = this.doc.defaultView?.innerHeight ?? 768;

    const toolbarW = 296;
    const toolbarH = 34;
    let tbLeft = rect.left + scrollX + Math.max(0, (rect.width - toolbarW) / 2);
    tbLeft = Math.max(12 + scrollX, Math.min(tbLeft, scrollX + viewW - toolbarW - 12));

    let tbTop = rect.top + scrollY - toolbarH - 8;
    if (rect.top < toolbarH + 14) {
      tbTop = rect.bottom + scrollY + 8;
    }

    this.toolbar.style.left = `${Math.round(tbLeft)}px`;
    this.toolbar.style.top = `${Math.round(tbTop)}px`;

    const popW = 332;
    let popLeft = rect.left + scrollX;
    if (rect.left + popW > viewW - 12) {
      popLeft = Math.max(12 + scrollX, scrollX + viewW - popW - 12);
    }
    let popTop = rect.bottom + scrollY + 10;
    if (rect.bottom + 240 > viewH && rect.top > 250) {
      popTop = Math.max(12 + scrollY, tbTop - 220);
    }

    this.popover.style.left = `${Math.round(popLeft)}px`;
    this.popover.style.top = `${Math.round(popTop)}px`;
  }

  private openPopover(title: string, showCopy = true): void {
    this.popTitle.textContent = title;
    clearEl(this.popBadges);
    clearEl(this.popBody);
    this.popCopyBtn.hidden = !showCopy;
    this.popCopyBtn.textContent = '复制';
    this.lastCopyText = '';
    this.popover.hidden = false;
    if (this.activeRect) {
      this.positionElements(this.activeRect);
    }
  }

  private setBadges(fromCache: boolean, redactedCount: number): void {
    clearEl(this.popBadges);
    if (fromCache) {
      const b = this.doc.createElement('span');
      b.className = 'mr-pop-badge';
      b.textContent = '缓存';
      this.popBadges.appendChild(b);
    }
    if (redactedCount > 0) {
      const b = this.doc.createElement('span');
      b.className = 'mr-pop-badge';
      b.textContent = `已脱敏 ${redactedCount} 处`;
      this.popBadges.appendChild(b);
    }
  }

  private renderFallback(error?: string, offlineFallback = true): void {
    clearEl(this.popBody);
    const msg = this.doc.createElement('div');
    msg.className = 'mr-pop-muted';
    const isUnconfigured =
      offlineFallback || !error || /not configured|unconfigured|unavailable/i.test(error);
    msg.textContent = isUnconfigured
      ? '前往选项配置 AI 密钥或本地 Ollama'
      : `AI 请求失败（${error}），可前往选项配置 AI 密钥或本地 Ollama`;
    this.popBody.appendChild(msg);

    if (this.callbacks.onOpenOptions) {
      const btn = this.doc.createElement('button');
      btn.type = 'button';
      btn.className = 'mr-pop-link';
      btn.textContent = '前往选项配置 →';
      btn.addEventListener('click', (ev) => {
        ev.stopPropagation();
        this.callbacks.onOpenOptions?.();
      });
      this.popBody.appendChild(btn);
    }
  }

  private async runDeepDive(): Promise<void> {
    if (!this.activeSelection) return;
    const settings = this.callbacks.getSettings();
    this.openPopover('AI 语境精讲', true);

    const loading = this.doc.createElement('div');
    loading.className = 'mr-pop-muted';
    loading.textContent = '正在本地脱敏并解析语境…';
    this.popBody.appendChild(loading);

    const selection = this.activeSelection;
    const isZh = hasCjk(selection);
    try {
      const res = await this.callbacks.onDeepDive({
        word: selection,
        source: isZh ? selection : undefined,
        sentence: this.activeContext || selection,
        domainFocus: settings.aiDomainFocus,
      });
      if (!res.ok || !res.data) {
        this.renderFallback(res.error, Boolean(res.offlineFallback));
        return;
      }
      this.setBadges(res.data.fromCache, res.data.redactedCount);
      clearEl(this.popBody);

      const rows: ReadonlyArray<readonly [string, string]> = [
        ['语境释义', res.data.contextMeaning],
        ['细微辨析', res.data.nuance],
        ['词源拆解', res.data.etymology],
        ['领域贴士', res.data.domainTip],
      ];
      const copyLines: string[] = [];
      for (const [label, value] of rows) {
        const clean = value?.trim();
        if (!clean) continue;
        copyLines.push(`${label}：${clean}`);
        const row = this.doc.createElement('div');
        row.className = 'mr-pop-row';
        const lEl = this.doc.createElement('span');
        lEl.className = 'mr-pop-label';
        lEl.textContent = `${label}：`;
        const vEl = this.doc.createElement('span');
        vEl.textContent = clean;
        row.appendChild(lEl);
        row.appendChild(vEl);
        this.popBody.appendChild(row);
      }
      this.lastCopyText = copyLines.join('\n');
    } catch (err) {
      this.renderFallback(err instanceof Error ? err.message : undefined, true);
    }
  }

  private async runAnalyzeSentence(): Promise<void> {
    if (!this.activeSelection) return;
    const settings = this.callbacks.getSettings();
    this.openPopover('长难句拆解', true);

    const loading = this.doc.createElement('div');
    loading.className = 'mr-pop-muted';
    loading.textContent = '正在本地脱敏并拆解句法结构…';
    this.popBody.appendChild(loading);

    try {
      const res = await this.callbacks.onAnalyzeSentence({
        selection: this.activeSelection,
        pageContext: this.activeContext,
        domainFocus: settings.aiDomainFocus,
      });
      if (!res.ok || !res.data) {
        this.renderFallback(res.error, Boolean(res.offlineFallback));
        return;
      }
      this.setBadges(res.data.fromCache, res.data.redactedCount);
      clearEl(this.popBody);

      const copyLines: string[] = [];
      if (res.data.summary?.trim()) {
        copyLines.push(`句意概括：${res.data.summary.trim()}`);
        const row = this.doc.createElement('div');
        row.className = 'mr-pop-row';
        const l = this.doc.createElement('span');
        l.className = 'mr-pop-label';
        l.textContent = '句意概括：';
        const v = this.doc.createElement('span');
        v.textContent = res.data.summary.trim();
        row.appendChild(l);
        row.appendChild(v);
        this.popBody.appendChild(row);
      }

      if (res.data.structure?.trim()) {
        copyLines.push(`句法结构：${res.data.structure.trim()}`);
        const row = this.doc.createElement('div');
        row.className = 'mr-pop-row';
        const l = this.doc.createElement('span');
        l.className = 'mr-pop-label';
        l.textContent = '句法结构：';
        const v = this.doc.createElement('span');
        v.textContent = res.data.structure.trim();
        row.appendChild(l);
        row.appendChild(v);
        this.popBody.appendChild(row);
      }

      if (res.data.keyTerms && res.data.keyTerms.length > 0) {
        const termsSection = this.doc.createElement('div');
        termsSection.className = 'mr-pop-row';

        const label = this.doc.createElement('div');
        label.className = 'mr-pop-label';
        label.textContent = '核心术语';
        termsSection.appendChild(label);

        const list = this.doc.createElement('div');
        list.className = 'mr-pop-term-list';

        for (const kt of res.data.keyTerms) {
          copyLines.push(`- ${kt.term}: ${kt.meaning}${kt.note ? ` (${kt.note})` : ''}`);
          const item = this.doc.createElement('div');
          item.className = 'mr-pop-term-item';

          const info = this.doc.createElement('div');
          const termSpan = this.doc.createElement('span');
          termSpan.className = 'mr-pop-term-main';
          termSpan.textContent = kt.term;
          const meanSpan = this.doc.createElement('span');
          meanSpan.className = 'mr-pop-term-meaning';
          meanSpan.textContent = kt.meaning;
          info.appendChild(termSpan);
          info.appendChild(meanSpan);
          if (kt.note?.trim()) {
            const noteSpan = this.doc.createElement('span');
            noteSpan.className = 'mr-pop-term-note';
            noteSpan.textContent = kt.note.trim();
            info.appendChild(noteSpan);
          }

          const addBtn = this.doc.createElement('button');
          addBtn.type = 'button';
          addBtn.className = 'mr-pop-icon-btn';
          addBtn.textContent = '+ 入词库';
          addBtn.addEventListener('click', async (ev) => {
            ev.stopPropagation();
            addBtn.disabled = true;
            const resAdd = await this.callbacks.onAddCustomTerm({
              source: kt.meaning,
              target: kt.term,
              meaning: kt.meaning,
              pos: 'n.',
              domain: settings.aiDomainFocus,
            });
            addBtn.textContent = resAdd.ok ? '已入库' : '重试';
            if (!resAdd.ok) addBtn.disabled = false;
          });

          item.appendChild(info);
          item.appendChild(addBtn);
          list.appendChild(item);
        }

        termsSection.appendChild(list);
        this.popBody.appendChild(termsSection);
      }

      this.lastCopyText = copyLines.join('\n');
    } catch (err) {
      this.renderFallback(err instanceof Error ? err.message : undefined, true);
    }
  }

  private openAddTermForm(): void {
    if (!this.activeSelection) return;
    const settings = this.callbacks.getSettings();
    const sel = this.activeSelection;
    const isZh = hasCjk(sel);

    this.openPopover('术语入词库', false);

    const form = this.doc.createElement('form');
    form.className = 'mr-pop-form';

    const makeField = (labelText: string, name: string, value: string, placeholder: string) => {
      const label = this.doc.createElement('label');
      label.className = 'mr-pop-field';
      const sp = this.doc.createElement('span');
      sp.textContent = labelText;
      const input = this.doc.createElement('input');
      input.type = 'text';
      input.name = name;
      input.value = value;
      input.placeholder = placeholder;
      label.appendChild(sp);
      label.appendChild(input);
      return { label, input };
    };

    const targetField = makeField(
      '目标外文术语 (Target)',
      'target',
      isZh ? '' : sel,
      '如 backpressure',
    );
    const sourceField = makeField(
      '中文匹配词 (Source)',
      'source',
      isZh ? sel : '',
      '如 背压（Mode A 替换触发）',
    );
    const meaningField = makeField(
      '中文释义 (Meaning)',
      'meaning',
      isZh ? sel : '',
      '简洁中文释义',
    );
    const posField = makeField('词性 (POS)', 'pos', 'n.', 'n. / v. / adj.');

    form.appendChild(targetField.label);
    form.appendChild(sourceField.label);
    form.appendChild(meaningField.label);
    form.appendChild(posField.label);

    const feedback = this.doc.createElement('div');
    feedback.className = 'mr-pop-muted';
    feedback.hidden = true;

    const actions = this.doc.createElement('div');
    actions.className = 'mr-pop-form-actions';

    const saveBtn = this.doc.createElement('button');
    saveBtn.type = 'submit';
    saveBtn.className = 'mr-pop-primary';
    saveBtn.textContent = '确认保存';

    const cancelBtn = this.doc.createElement('button');
    cancelBtn.type = 'button';
    cancelBtn.className = 'mr-pop-secondary';
    cancelBtn.textContent = '取消';
    cancelBtn.addEventListener('click', (ev) => {
      ev.stopPropagation();
      this.popover.hidden = true;
    });

    actions.appendChild(saveBtn);
    actions.appendChild(cancelBtn);
    form.appendChild(feedback);
    form.appendChild(actions);

    form.addEventListener('submit', async (ev) => {
      ev.preventDefault();
      ev.stopPropagation();
      const target = targetField.input.value.trim();
      const source = sourceField.input.value.trim();
      const meaning = meaningField.input.value.trim() || source || target;
      const pos = posField.input.value.trim() || 'n.';

      if (!target && !source) {
        feedback.hidden = false;
        feedback.textContent = '请至少填写目标术语或中文匹配词。';
        return;
      }

      saveBtn.disabled = true;
      feedback.hidden = false;
      feedback.textContent = '正在保存到本地术语词库…';

      try {
        const res = await this.callbacks.onAddCustomTerm({
          source: source || target,
          target: target || source,
          meaning,
          pos,
          domain: settings.aiDomainFocus,
        });
        if (res.ok) {
          feedback.textContent = '已保存到自定义术语词库，当前网页即刻生效。';
          setTimeout(() => {
            if (this.popover && !this.popover.hidden) {
              this.popover.hidden = true;
            }
          }, 900);
        } else {
          feedback.textContent = res.error || '保存失败，请检查输入。';
          saveBtn.disabled = false;
        }
      } catch {
        feedback.textContent = '保存失败，请重试。';
        saveBtn.disabled = false;
      }
    });

    this.popBody.appendChild(form);
  }

  private runSpeak(): void {
    if (!this.activeSelection) return;
    const settings = this.callbacks.getSettings();
    void this.callbacks.tts.speak(this.activeSelection, settings.accent, settings.tts.rate);
  }

  private async copyPopoverText(): Promise<void> {
    const text = this.lastCopyText || this.popBody.textContent?.trim() || '';
    if (!text) return;
    try {
      await navigator.clipboard?.writeText(text);
      this.popCopyBtn.textContent = '已复制';
      setTimeout(() => {
        this.popCopyBtn.textContent = '复制';
      }, 1200);
    } catch {
      this.popCopyBtn.textContent = '复制失败';
    }
  }
}
