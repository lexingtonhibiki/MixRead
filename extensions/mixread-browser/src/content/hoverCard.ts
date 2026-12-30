import {
  DAY_MILLIS,
  dormancyDaysRemaining,
  retrievability,
} from '../core/fsrs5.ts';
import type { TtsPort } from '../core/ports.ts';
import type {
  AiWordDeepDive,
  ExtensionSettings,
  FsrsCardState,
  RuntimeResponse,
  WordEntry,
} from '../core/types.ts';

export interface HoverCardCallbacks {
  getEntry(wordId: string): WordEntry | undefined;
  getCardState(wordId: string): FsrsCardState | undefined;
  getSettings(): ExtensionSettings;
  tts: TtsPort;
  onDeferEasy(entry: WordEntry): Promise<FsrsCardState>;
  onExplainContext?(entry: WordEntry, sentence: string): Promise<string>;
  onDeepDive?(entry: WordEntry, sentence: string): Promise<RuntimeResponse<AiWordDeepDive>>;
  onOpenOptions?(): void;
  onRecordEncounter?(entry: WordEntry, sentence: string, tapped: boolean): void;
}

const ENCOUNTER_THROTTLE_MS = 10_000;

export function extractContextSentence(tokenEl: Element): string {
  const block = tokenEl.closest('p, li, blockquote, td, dd, div') ?? tokenEl.parentElement;
  const raw = (block?.textContent ?? tokenEl.textContent ?? '').replace(/\s+/g, ' ').trim();
  return raw.slice(0, 220);
}

function clearElement(el: Element): void {
  while (el.firstChild) {
    el.removeChild(el.firstChild);
  }
}

/**
 * Eye-first floating hover detail card.
 *
 * - Completely dormant during normal reading (zero visual clutter until hover/focus/click).
 * - Strictly ZERO `innerHTML` usage (100% `createElement` + `textContent` -> XSS-proof).
 */
export class HoverCardController {
  private readonly doc: Document;
  private readonly card: HTMLDivElement;
  private activeToken: HTMLElement | null = null;
  private showTimer: ReturnType<typeof setTimeout> | null = null;
  private hideTimer: ReturnType<typeof setTimeout> | null = null;
  private attached = false;
  private readonly lastEncounterAt = new Map<string, number>();

  private readonly boundMouseOver: (e: Event) => void;
  private readonly boundMouseOut: (e: Event) => void;
  private readonly boundFocusIn: (e: Event) => void;
  private readonly boundClick: (e: Event) => void;
  private readonly boundKeyDown: (e: Event) => void;

  constructor(
    private readonly callbacks: HoverCardCallbacks,
    doc: Document = document,
  ) {
    this.doc = doc;
    this.card = doc.createElement('div');
    this.card.className = 'mixread-hover-card';
    this.card.setAttribute('role', 'dialog');
    this.card.setAttribute('aria-label', 'MixRead 词汇卡片');
    this.card.setAttribute('data-mixread', 'hover-card');
    this.card.setAttribute('translate', 'no');
    this.card.hidden = true;

    this.card.addEventListener('mouseenter', () => this.cancelHide());
    this.card.addEventListener('mouseleave', () => this.scheduleHide());

    this.boundMouseOver = (e) => this.handlePointerEnter(e);
    this.boundMouseOut = (e) => this.handlePointerLeave(e);
    this.boundFocusIn = (e) => this.handleFocusIn(e);
    this.boundClick = (e) => this.handleTokenClick(e);
    this.boundKeyDown = (e) => {
      if ((e as KeyboardEvent).key === 'Escape') {
        this.hide();
      }
    };
  }

  attach(): void {
    if (this.attached) return;
    this.attached = true;
    if (this.doc.body && !this.card.parentNode) {
      this.doc.body.appendChild(this.card);
    }
    this.doc.addEventListener('mouseover', this.boundMouseOver, true);
    this.doc.addEventListener('mouseout', this.boundMouseOut, true);
    this.doc.addEventListener('focusin', this.boundFocusIn, true);
    this.doc.addEventListener('click', this.boundClick, true);
    this.doc.addEventListener('keydown', this.boundKeyDown, true);
  }

  detach(): void {
    if (!this.attached) return;
    this.attached = false;
    this.hide();
    this.doc.removeEventListener('mouseover', this.boundMouseOver, true);
    this.doc.removeEventListener('mouseout', this.boundMouseOut, true);
    this.doc.removeEventListener('focusin', this.boundFocusIn, true);
    this.doc.removeEventListener('click', this.boundClick, true);
    this.doc.removeEventListener('keydown', this.boundKeyDown, true);
    this.card.remove();
  }

  /**
   * Renders the detail card for `entry` anchored to `anchorEl`.
   * Exposed publicly so unit tests can verify XSS-safe DOM rendering directly.
   */
  showForToken(anchorEl: HTMLElement, entry: WordEntry): void {
    this.cancelHide();
    this.activeToken = anchorEl;
    if (this.doc.body && !this.card.parentNode) {
      this.doc.body.appendChild(this.card);
    }

    this.recordTappedEncounter(anchorEl, entry);

    // Clear previous card content strictly via DOM removal (never innerHTML)
    clearElement(this.card);

    const settings = this.callbacks.getSettings();
    const cardState = this.callbacks.getCardState(entry.id);
    const now = Date.now();

    // Header row: word + POS + Tier + speaker button
    const header = this.doc.createElement('div');
    header.className = 'mixread-card-header';

    const titleGroup = this.doc.createElement('div');
    titleGroup.className = 'mixread-card-title-group';

    const wordEl = this.doc.createElement('span');
    wordEl.className = 'mixread-card-word';
    wordEl.textContent = entry.target;

    const posEl = this.doc.createElement('span');
    posEl.className = 'mixread-card-pos';
    posEl.textContent = entry.pos;

    const tierEl = this.doc.createElement('span');
    tierEl.className = 'mixread-card-tier';
    tierEl.textContent = `T${entry.tier}`;

    titleGroup.appendChild(wordEl);
    titleGroup.appendChild(posEl);
    titleGroup.appendChild(tierEl);

    const speakBtn = this.doc.createElement('button');
    speakBtn.type = 'button';
    speakBtn.className = 'mixread-card-speak';
    speakBtn.setAttribute('aria-label', `朗读 ${entry.target}`);
    speakBtn.textContent = `${settings.accent === 'en-GB' ? 'UK' : 'US'} 朗读`;
    speakBtn.addEventListener('click', (ev) => {
      ev.stopPropagation();
      void this.callbacks.tts.speak(entry.target, settings.accent, settings.tts.rate);
    });

    header.appendChild(titleGroup);
    header.appendChild(speakBtn);
    this.card.appendChild(header);

    // IPA row
    if (entry.ipa) {
      const ipaRow = this.doc.createElement('div');
      ipaRow.className = 'mixread-card-ipa';
      ipaRow.textContent = entry.ipa;
      this.card.appendChild(ipaRow);
    }

    // Chinese meaning row
    const meaningRow = this.doc.createElement('div');
    meaningRow.className = 'mixread-card-meaning';
    meaningRow.textContent = entry.zhMeaning;
    this.card.appendChild(meaningRow);

    // FSRS-5 memory stability line
    const fsrsRow = this.doc.createElement('div');
    fsrsRow.className = 'mixread-card-fsrs';
    if (cardState && cardState.stabilityDays > 0) {
      const elapsedDays =
        cardState.lastReviewMillis > 0
          ? Math.max(0, (now - cardState.lastReviewMillis) / DAY_MILLIS)
          : 0;
      const rPct = Math.round(retrievability(cardState.stabilityDays, elapsedDays) * 100);
      const dormantDays = dormancyDaysRemaining(cardState, now);
      fsrsRow.textContent =
        dormantDays > 0
          ? `FSRS-5 已暂缓 · 剩余 ${dormantDays} 天后抽检`
          : `FSRS-5 稳定度 ${cardState.stabilityDays.toFixed(1)} 天 · 记忆留存 ${rPct}%`;
    } else {
      fsrsRow.textContent = 'FSRS-5 初次相遇 · 自然阅读积累中';
    }
    this.card.appendChild(fsrsRow);

    // Structured AI deep dive / context note area (strictly DOM-built, zero innerHTML)
    const deepDiveArea = this.doc.createElement('div');
    deepDiveArea.className = 'mixread-card-note';
    deepDiveArea.hidden = true;
    this.card.appendChild(deepDiveArea);

    // Action row
    const actions = this.doc.createElement('div');
    actions.className = 'mixread-card-actions';

    const easyBtn = this.doc.createElement('button');
    easyBtn.type = 'button';
    easyBtn.className = 'mixread-card-btn mixread-card-btn-easy';
    easyBtn.textContent = '太简单 · 暂缓复现';
    easyBtn.addEventListener('click', async (ev) => {
      ev.stopPropagation();
      easyBtn.disabled = true;
      try {
        const updated = await this.callbacks.onDeferEasy(entry);
        const days = dormancyDaysRemaining(updated, Date.now());
        easyBtn.textContent = `已暂缓 ${days} 天`;
        fsrsRow.textContent = `FSRS-5 已暂缓 · ${days} 天后低频抽检`;
        setTimeout(() => this.hide(), 750);
      } catch {
        easyBtn.disabled = false;
      }
    });
    actions.appendChild(easyBtn);

    const deepDiveBtn = this.doc.createElement('button');
    deepDiveBtn.type = 'button';
    deepDiveBtn.className = 'mixread-card-btn mixread-card-btn-ai';
    deepDiveBtn.textContent = 'AI 语境精讲';
    deepDiveBtn.addEventListener('click', async (ev) => {
      ev.stopPropagation();
      deepDiveBtn.disabled = true;
      deepDiveArea.hidden = false;
      clearElement(deepDiveArea);
      const loadingEl = this.doc.createElement('div');
      loadingEl.className = 'mixread-card-ai-loading';
      loadingEl.textContent = '正在本地脱敏并请求 AI 语境精讲…';
      deepDiveArea.appendChild(loadingEl);

      const sentence = extractContextSentence(anchorEl);

      try {
        if (this.callbacks.onDeepDive) {
          const res = await this.callbacks.onDeepDive(entry, sentence);
          if (res.ok && res.data) {
            this.renderDeepDiveResult(deepDiveArea, res.data);
          } else {
            this.renderAiFallback(deepDiveArea, res.error, Boolean(res.offlineFallback));
          }
        } else if (this.callbacks.onExplainContext) {
          const note = await this.callbacks.onExplainContext(entry, sentence);
          clearElement(deepDiveArea);
          const p = this.doc.createElement('div');
          p.textContent = note || '暂无补充说明';
          deepDiveArea.appendChild(p);
        } else {
          this.renderAiFallback(deepDiveArea, undefined, true);
        }
      } catch (err) {
        const msg = err instanceof Error ? err.message : undefined;
        this.renderAiFallback(deepDiveArea, msg, true);
      } finally {
        deepDiveBtn.disabled = false;
        if (this.activeToken && !this.card.hidden) {
          this.positionCard(this.activeToken);
        }
      }
    });
    actions.appendChild(deepDiveBtn);

    this.card.appendChild(actions);
    this.card.hidden = false;
    this.positionCard(anchorEl);
  }

  hide(): void {
    this.cancelShow();
    this.cancelHide();
    this.activeToken = null;
    this.card.hidden = true;
  }

  getCardElement(): HTMLDivElement {
    return this.card;
  }

  private renderDeepDiveResult(container: HTMLElement, data: AiWordDeepDive): void {
    clearElement(container);

    if (data.fromCache || data.redactedCount > 0) {
      const badgeRow = this.doc.createElement('div');
      badgeRow.className = 'mixread-card-badges';
      if (data.fromCache) {
        const cacheBadge = this.doc.createElement('span');
        cacheBadge.className = 'mixread-card-badge';
        cacheBadge.textContent = '缓存';
        badgeRow.appendChild(cacheBadge);
      }
      if (data.redactedCount > 0) {
        const piiBadge = this.doc.createElement('span');
        piiBadge.className = 'mixread-card-badge';
        piiBadge.textContent = `已脱敏 ${data.redactedCount} 处`;
        badgeRow.appendChild(piiBadge);
      }
      container.appendChild(badgeRow);
    }

    const sections: ReadonlyArray<readonly [label: string, value: string]> = [
      ['语境释义', data.contextMeaning],
      ['细微辨析', data.nuance],
      ['词源拆解', data.etymology],
      ['领域贴士', data.domainTip],
    ];

    let rendered = 0;
    for (const [label, value] of sections) {
      const clean = value?.trim();
      if (!clean) continue;
      rendered++;
      const row = this.doc.createElement('div');
      row.className = 'mixread-card-ai-row';

      const labelEl = this.doc.createElement('span');
      labelEl.className = 'mixread-card-ai-label';
      labelEl.textContent = `${label}：`;

      const textEl = this.doc.createElement('span');
      textEl.className = 'mixread-card-ai-value';
      textEl.textContent = clean;

      row.appendChild(labelEl);
      row.appendChild(textEl);
      container.appendChild(row);
    }

    if (rendered === 0) {
      const empty = this.doc.createElement('div');
      empty.textContent = '暂无更多语境说明。';
      container.appendChild(empty);
    }
  }

  private renderAiFallback(container: HTMLElement, error?: string, offlineFallback = true): void {
    clearElement(container);

    const promptEl = this.doc.createElement('div');
    promptEl.className = 'mixread-card-ai-fallback';
    const isUnconfigured =
      offlineFallback ||
      !error ||
      /not configured|unconfigured|unavailable/i.test(error);

    promptEl.textContent = isUnconfigured
      ? '前往选项配置 AI 密钥或本地 Ollama'
      : `AI 暂不可用（${error}），可前往选项配置 AI 密钥或本地 Ollama`;
    container.appendChild(promptEl);

    if (this.callbacks.onOpenOptions) {
      const optBtn = this.doc.createElement('button');
      optBtn.type = 'button';
      optBtn.className = 'mixread-card-link-btn';
      optBtn.textContent = '打开选项配置 →';
      optBtn.addEventListener('click', (ev) => {
        ev.stopPropagation();
        this.callbacks.onOpenOptions?.();
      });
      container.appendChild(optBtn);
    }
  }

  private recordTappedEncounter(anchorEl: HTMLElement, entry: WordEntry): void {
    if (!this.callbacks.onRecordEncounter) return;
    const now = Date.now();
    const prev = this.lastEncounterAt.get(entry.id) ?? 0;
    if (now - prev < ENCOUNTER_THROTTLE_MS) return;
    this.lastEncounterAt.set(entry.id, now);
    this.callbacks.onRecordEncounter(entry, extractContextSentence(anchorEl), true);
  }

  private handlePointerEnter(e: Event): void {
    const target = e.target;
    if (!(target instanceof Element)) return;
    const token = target.closest('.mixread-token') as HTMLElement | null;
    if (!token) return;
    if (token === this.activeToken && !this.card.hidden) {
      this.cancelHide();
      return;
    }

    const wordId = token.getAttribute('data-mixread-id');
    if (!wordId) return;
    const entry = this.callbacks.getEntry(wordId);
    if (!entry) return;

    this.cancelShow();
    this.cancelHide();
    this.showTimer = setTimeout(() => {
      this.showForToken(token, entry);
    }, 160);
  }

  private handlePointerLeave(e: Event): void {
    const target = e.target;
    if (!(target instanceof Element)) return;
    if (!target.closest('.mixread-token')) return;
    this.cancelShow();
    this.scheduleHide();
  }

  private handleFocusIn(e: Event): void {
    const target = e.target;
    if (!(target instanceof Element)) return;
    const token = target.closest('.mixread-token') as HTMLElement | null;
    if (!token) return;
    const wordId = token.getAttribute('data-mixread-id');
    if (!wordId) return;
    const entry = this.callbacks.getEntry(wordId);
    if (!entry) return;
    this.showForToken(token, entry);
  }

  private handleTokenClick(e: Event): void {
    const target = e.target;
    if (!(target instanceof Element)) return;
    const token = target.closest('.mixread-token') as HTMLElement | null;
    if (!token) return;
    const wordId = token.getAttribute('data-mixread-id');
    if (!wordId) return;
    const entry = this.callbacks.getEntry(wordId);
    if (!entry) return;
    this.showForToken(token, entry);
  }

  private positionCard(anchorEl: HTMLElement): void {
    const rect = anchorEl.getBoundingClientRect();
    const scrollX = this.doc.defaultView?.scrollX ?? 0;
    const scrollY = this.doc.defaultView?.scrollY ?? 0;
    const viewW = this.doc.defaultView?.innerWidth ?? 1024;
    const viewH = this.doc.defaultView?.innerHeight ?? 768;

    const cardWidth = 304;
    const cardHeight = this.card.offsetHeight || 196;
    let left = rect.left + scrollX;
    if (rect.left + cardWidth > viewW - 12) {
      left = Math.max(12 + scrollX, viewW - cardWidth - 12 + scrollX);
    }

    let top = rect.bottom + scrollY + 8;
    if (rect.bottom + cardHeight + 16 > viewH) {
      top = Math.max(12 + scrollY, rect.top + scrollY - cardHeight - 8);
    }

    this.card.style.left = `${Math.round(left)}px`;
    this.card.style.top = `${Math.round(top)}px`;
  }

  private scheduleHide(): void {
    this.cancelHide();
    this.hideTimer = setTimeout(() => {
      this.hide();
    }, 240);
  }

  private cancelShow(): void {
    if (this.showTimer !== null) {
      clearTimeout(this.showTimer);
      this.showTimer = null;
    }
  }

  private cancelHide(): void {
    if (this.hideTimer !== null) {
      clearTimeout(this.hideTimer);
      this.hideTimer = null;
    }
  }
}
