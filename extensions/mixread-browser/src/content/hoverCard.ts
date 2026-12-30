import {
  DAY_MILLIS,
  dormancyDaysRemaining,
  retrievability,
} from '../core/fsrs5.ts';
import type { TtsPort } from '../core/ports.ts';
import type { ExtensionSettings, FsrsCardState, WordEntry } from '../core/types.ts';

export interface HoverCardCallbacks {
  getEntry(wordId: string): WordEntry | undefined;
  getCardState(wordId: string): FsrsCardState | undefined;
  getSettings(): ExtensionSettings;
  tts: TtsPort;
  onDeferEasy(entry: WordEntry): Promise<FsrsCardState>;
  onExplainContext?(entry: WordEntry, sentence: string): Promise<string>;
}

function extractContextSentence(tokenEl: Element): string {
  const block = tokenEl.closest('p, li, blockquote, td, dd, div') ?? tokenEl.parentElement;
  const raw = (block?.textContent ?? tokenEl.textContent ?? '').replace(/\s+/g, ' ').trim();
  return raw.slice(0, 220);
}

/**
 * Eye-first floating hover detail card.
 *
 * - Completely dormant during normal reading (zero visual clutter until hover/focus).
 * - Strictly ZERO `innerHTML` usage (100% `createElement` + `textContent` -> XSS-proof).
 */
export class HoverCardController {
  private readonly doc: Document;
  private readonly card: HTMLDivElement;
  private activeToken: HTMLElement | null = null;
  private showTimer: ReturnType<typeof setTimeout> | null = null;
  private hideTimer: ReturnType<typeof setTimeout> | null = null;
  private attached = false;

  private readonly boundMouseOver: (e: Event) => void;
  private readonly boundMouseOut: (e: Event) => void;
  private readonly boundFocusIn: (e: Event) => void;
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
    this.doc.addEventListener('keydown', this.boundKeyDown, true);
  }

  detach(): void {
    if (!this.attached) return;
    this.attached = false;
    this.hide();
    this.doc.removeEventListener('mouseover', this.boundMouseOver, true);
    this.doc.removeEventListener('mouseout', this.boundMouseOut, true);
    this.doc.removeEventListener('focusin', this.boundFocusIn, true);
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

    // Clear previous card content strictly via DOM removal (never innerHTML)
    while (this.card.firstChild) {
      this.card.removeChild(this.card.firstChild);
    }

    const settings = this.callbacks.getSettings();
    const cardState = this.callbacks.getCardState(entry.id);
    const now = Date.now();

    // Header row: word + POS + speaker button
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
    const ipaRow = this.doc.createElement('div');
    ipaRow.className = 'mixread-card-ipa';
    ipaRow.textContent = entry.ipa;
    this.card.appendChild(ipaRow);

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

    // Optional BYOK context note area
    const noteArea = this.doc.createElement('div');
    noteArea.className = 'mixread-card-note';
    noteArea.hidden = true;
    this.card.appendChild(noteArea);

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

    const hasByokLlm =
      settings.llm.provider !== 'google-free' &&
      settings.llm.provider !== 'chrome-builtin' &&
      (settings.llm.provider === 'ollama' || settings.llm.apiKey.trim().length > 0);

    if (hasByokLlm && this.callbacks.onExplainContext) {
      const noteBtn = this.doc.createElement('button');
      noteBtn.type = 'button';
      noteBtn.className = 'mixread-card-btn';
      noteBtn.textContent = '语境微注';
      noteBtn.addEventListener('click', async (ev) => {
        ev.stopPropagation();
        noteBtn.disabled = true;
        noteArea.hidden = false;
        noteArea.textContent = '正在脱敏请求语境微注…';
        try {
          const sentence = extractContextSentence(anchorEl);
          const note = await this.callbacks.onExplainContext!(entry, sentence);
          noteArea.textContent = note || '暂无补充说明';
        } catch {
          noteArea.textContent = 'BYOK 语境微注请求失败，请检查设置。';
        } finally {
          noteBtn.disabled = false;
        }
      });
      actions.appendChild(noteBtn);
    }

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

  private positionCard(anchorEl: HTMLElement): void {
    const rect = anchorEl.getBoundingClientRect();
    const scrollX = this.doc.defaultView?.scrollX ?? 0;
    const scrollY = this.doc.defaultView?.scrollY ?? 0;
    const viewW = this.doc.defaultView?.innerWidth ?? 1024;
    const viewH = this.doc.defaultView?.innerHeight ?? 768;

    const cardWidth = 280;
    const cardHeight = this.card.offsetHeight || 168;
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
    }, 220);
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
