import {
  createInitialCardState,
  deferAsTooEasy,
  dormancyDaysRemaining,
  restoreActive,
  setVisibility,
} from '../core/fsrs5.ts';
import { getAllEntries, PACK_METADATA, sortEntries } from '../core/lexicon.ts';
import { createTtsPort } from '../core/ports.ts';
import { buildReviewDeck, gradeReviewCard, skipReviewDeck } from '../core/reviewDeck.ts';
import {
  DEFAULT_AI_CUSTOM_PROMPTS,
  getWebExtApi,
  mergeSettings,
  STORAGE_KEYS,
  type CustomTermRecord,
  type DomainFocus,
  type ExtensionSettings,
  type FsrsCardState,
  type PackId,
  type ReviewDeckItem,
  type ReviewDeckState,
  type RuntimeRequest,
  type RuntimeResponse,
  type TranslationProviderId,
  type WebEncounterRecord,
  type WordSortKey,
} from '../core/types.ts';

type OptionsTab = 'settings' | 'review' | 'custom' | 'lexicon';

let settings: ExtensionSettings = mergeSettings(undefined);
let cards: Record<string, FsrsCardState> = {};
let customTerms: CustomTermRecord[] = [];
let activeDeck: ReviewDeckState | null = null;
let lastFeedback: {
  attemptId: string;
  known: boolean;
  chosenOptionId?: string;
  correctMeaning: string;
  reinforced: boolean;
} | null = null;
let revealedAttemptId: string | null = null;

const PACK_LABEL_MAP = new Map<PackId, string>(
  PACK_METADATA.map((p) => [p.id, p.shortName]),
);

const DOMAIN_LABELS: Record<DomainFocus, string> = {
  general: '通用',
  tech: '程序员',
  ecommerce: '跨境电商',
  academic: '学术',
};

function clearEl(el: Element): void {
  while (el.firstChild) {
    el.removeChild(el.firstChild);
  }
}

function showToast(message: string): void {
  const el = document.getElementById('save-toast');
  if (!el) return;
  el.textContent = message;
  el.hidden = false;
  setTimeout(() => {
    el.hidden = true;
  }, 1800);
}

async function sendRuntime<T>(msg: RuntimeRequest): Promise<RuntimeResponse<T> | null> {
  const ext = getWebExtApi();
  if (!ext?.runtime) return null;
  try {
    return await ext.runtime.sendMessage<RuntimeResponse<T>>(msg);
  } catch {
    return null;
  }
}

async function persistSettings(): Promise<void> {
  const ext = getWebExtApi();
  if (ext?.storage?.local) {
    await ext.storage.local.set({ [STORAGE_KEYS.SETTINGS]: settings });
  }
  showToast('已保存到本地 chrome.storage.local');
}

async function persistCards(): Promise<void> {
  const ext = getWebExtApi();
  if (ext?.storage?.local) {
    await ext.storage.local.set({ [STORAGE_KEYS.CARDS]: cards });
  }
}

function resolveTabFromHash(): OptionsTab {
  const h = window.location.hash.replace(/^#/, '').toLowerCase();
  if (h === 'review' || h === 'custom' || h === 'lexicon' || h === 'settings') {
    return h;
  }
  return 'settings';
}

function activateTab(tab: OptionsTab, updateHash = false): void {
  const tabs: OptionsTab[] = ['settings', 'review', 'custom', 'lexicon'];
  for (const t of tabs) {
    const panel = document.getElementById(`tab-panel-${t}`);
    if (panel) panel.hidden = t !== tab;
  }
  const btns = document.querySelectorAll<HTMLButtonElement>('.tab-btn[data-tab]');
  for (const btn of Array.from(btns)) {
    const isActive = btn.dataset.tab === tab;
    btn.classList.toggle('active', isActive);
    btn.setAttribute('aria-selected', String(isActive));
  }
  if (updateHash && window.location.hash !== `#${tab}`) {
    window.history.replaceState(null, '', `#${tab}`);
  }
  if (tab === 'review') {
    void loadReviewDeck(false);
  } else if (tab === 'custom') {
    void loadCustomTerms();
  }
}

function hydrateForm(): void {
  const providerEl = document.getElementById('llm-provider') as HTMLSelectElement | null;
  const keyEl = document.getElementById('llm-key') as HTMLInputElement | null;
  const baseUrlEl = document.getElementById('llm-base-url') as HTMLInputElement | null;
  const modelEl = document.getElementById('llm-model') as HTMLInputElement | null;
  const domainEl = document.getElementById('ai-domain-focus') as HTMLSelectElement | null;
  const sparseEl = document.getElementById('opt-ai-sparse') as HTMLInputElement | null;
  const toolbarEl = document.getElementById('opt-ai-toolbar') as HTMLInputElement | null;

  if (providerEl) providerEl.value = settings.llm.provider;
  if (keyEl) keyEl.value = settings.llm.apiKey;
  if (baseUrlEl) baseUrlEl.value = settings.llm.baseUrl;
  if (modelEl) modelEl.value = settings.llm.model;
  if (domainEl) domainEl.value = settings.aiDomainFocus;
  if (sparseEl) sparseEl.checked = settings.aiSparseAssist;
  if (toolbarEl) toolbarEl.checked = settings.aiSelectionToolbar;

  const pExplain = document.getElementById('prompt-explain-word') as HTMLTextAreaElement | null;
  const pAnalyze = document.getElementById('prompt-analyze-sentence') as HTMLTextAreaElement | null;
  const pSparse = document.getElementById('prompt-sparse-select') as HTMLTextAreaElement | null;
  if (pExplain) pExplain.value = settings.aiCustomPrompts.explainWord;
  if (pAnalyze) pAnalyze.value = settings.aiCustomPrompts.analyzeSentence;
  if (pSparse) pSparse.value = settings.aiCustomPrompts.sparseSelect;

  const accentEl = document.getElementById('tts-accent') as HTMLSelectElement | null;
  const rateEl = document.getElementById('tts-rate') as HTMLInputElement | null;
  const rateLabel = document.getElementById('tts-rate-label');
  const ttsEndpointEl = document.getElementById('tts-endpoint') as HTMLInputElement | null;
  const ttsKeyEl = document.getElementById('tts-key') as HTMLInputElement | null;

  if (accentEl) accentEl.value = settings.tts.accent;
  if (rateEl) rateEl.value = String(settings.tts.rate);
  if (rateLabel) rateLabel.textContent = `${settings.tts.rate.toFixed(2)}x`;
  if (ttsEndpointEl) ttsEndpointEl.value = settings.tts.byokEndpoint;
  if (ttsKeyEl) ttsKeyEl.value = settings.tts.byokApiKey;
}

function readFormIntoSettings(): void {
  const providerEl = document.getElementById('llm-provider') as HTMLSelectElement | null;
  const keyEl = document.getElementById('llm-key') as HTMLInputElement | null;
  const baseUrlEl = document.getElementById('llm-base-url') as HTMLInputElement | null;
  const modelEl = document.getElementById('llm-model') as HTMLInputElement | null;
  const domainEl = document.getElementById('ai-domain-focus') as HTMLSelectElement | null;
  const sparseEl = document.getElementById('opt-ai-sparse') as HTMLInputElement | null;
  const toolbarEl = document.getElementById('opt-ai-toolbar') as HTMLInputElement | null;
  const pExplain = document.getElementById('prompt-explain-word') as HTMLTextAreaElement | null;
  const pAnalyze = document.getElementById('prompt-analyze-sentence') as HTMLTextAreaElement | null;
  const pSparse = document.getElementById('prompt-sparse-select') as HTMLTextAreaElement | null;
  const accentEl = document.getElementById('tts-accent') as HTMLSelectElement | null;
  const rateEl = document.getElementById('tts-rate') as HTMLInputElement | null;
  const ttsEndpointEl = document.getElementById('tts-endpoint') as HTMLInputElement | null;
  const ttsKeyEl = document.getElementById('tts-key') as HTMLInputElement | null;

  if (providerEl) settings.llm.provider = providerEl.value as TranslationProviderId;
  if (keyEl) settings.llm.apiKey = keyEl.value.trim();
  if (baseUrlEl) settings.llm.baseUrl = baseUrlEl.value.trim();
  if (modelEl) settings.llm.model = modelEl.value.trim();
  if (domainEl) settings.aiDomainFocus = domainEl.value as DomainFocus;
  if (sparseEl) settings.aiSparseAssist = sparseEl.checked;
  if (toolbarEl) settings.aiSelectionToolbar = toolbarEl.checked;

  settings.aiCustomPrompts = {
    explainWord: pExplain?.value.trim() || DEFAULT_AI_CUSTOM_PROMPTS.explainWord,
    analyzeSentence: pAnalyze?.value.trim() || DEFAULT_AI_CUSTOM_PROMPTS.analyzeSentence,
    sparseSelect: pSparse?.value.trim() || DEFAULT_AI_CUSTOM_PROMPTS.sparseSelect,
  };

  const accent = accentEl?.value === 'en-GB' ? 'en-GB' : 'en-US';
  settings.accent = accent;
  settings.tts.accent = accent;
  if (rateEl) settings.tts.rate = Number(rateEl.value) || 0.96;
  if (ttsEndpointEl) settings.tts.byokEndpoint = ttsEndpointEl.value.trim();
  if (ttsKeyEl) settings.tts.byokApiKey = ttsKeyEl.value.trim();
}

/* ========================= FSRS-5 Review Deck Panel ========================= */

async function loadReviewDeck(forceNew = false): Promise<void> {
  lastFeedback = null;
  revealedAttemptId = null;

  const res = await sendRuntime<ReviewDeckState>({
    type: 'GET_REVIEW_DECK',
    targetSize: 5,
    forceNew,
  });

  if (res?.ok && res.data) {
    activeDeck = res.data;
  } else {
    const ext = getWebExtApi();
    const raw = ext?.storage?.local
      ? await ext.storage.local.get([STORAGE_KEYS.ENCOUNTERS, STORAGE_KEYS.CARDS])
      : {};
    const encounters = Array.isArray(raw[STORAGE_KEYS.ENCOUNTERS])
      ? (raw[STORAGE_KEYS.ENCOUNTERS] as WebEncounterRecord[])
      : [];
    const savedCards =
      raw[STORAGE_KEYS.CARDS] && typeof raw[STORAGE_KEYS.CARDS] === 'object'
        ? (raw[STORAGE_KEYS.CARDS] as Record<string, FsrsCardState>)
        : cards;
    activeDeck = buildReviewDeck(
      encounters,
      savedCards,
      getAllEntries().map((e) => e.zhMeaning),
      { targetSize: 5, nowMillis: Date.now() },
    );
  }

  renderReviewStage();
}

async function handleGradeItem(
  item: ReviewDeckItem,
  known: boolean,
  chosenOptionId?: string,
): Promise<void> {
  if (!activeDeck) return;
  const prevReinfCount = activeDeck.reinforcedWordIds.length;

  const res = await sendRuntime<{ deck: ReviewDeckState; card: FsrsCardState | null }>({
    type: 'GRADE_REVIEW_CARD',
    attemptId: item.attemptId,
    wordId: item.wordId,
    known,
    isReinforcement: item.isReinforcement,
  });

  if (res?.ok && res.data) {
    activeDeck = res.data.deck;
    if (res.data.card) {
      cards[item.wordId] = res.data.card;
    }
  } else {
    const graded = gradeReviewCard(
      activeDeck,
      cards,
      item.attemptId,
      item.wordId,
      known,
      item.isReinforcement,
      Date.now(),
    );
    activeDeck = graded.deck;
    cards = graded.cards;
    await persistCards();
  }

  const reinforced = activeDeck.reinforcedWordIds.length > prevReinfCount;
  lastFeedback = {
    attemptId: item.attemptId,
    known,
    chosenOptionId,
    correctMeaning: item.meaning,
    reinforced,
  };
  revealedAttemptId = null;
  renderReviewStage();
}

async function handleSkipDeck(): Promise<void> {
  const res = await sendRuntime<ReviewDeckState>({ type: 'SKIP_REVIEW_DECK' });
  if (res?.ok && res.data) {
    activeDeck = res.data;
  } else if (activeDeck) {
    activeDeck = skipReviewDeck(activeDeck);
  }
  lastFeedback = null;
  revealedAttemptId = null;
  showToast('已跳过本组，零进度惩罚');
  renderReviewStage();
}

function appendBoldSnippet(container: HTMLElement, item: ReviewDeckItem): void {
  const text = item.snippet;
  const start = Math.max(0, Math.min(item.highlightStart, text.length));
  const end = Math.max(start, Math.min(item.highlightEnd, text.length));

  if (start > 0) {
    container.appendChild(document.createTextNode(text.slice(0, start)));
  }
  if (end > start) {
    const strong = document.createElement('strong');
    strong.className = 'review-highlight';
    strong.textContent = text.slice(start, end);
    container.appendChild(strong);
  }
  if (end < text.length) {
    container.appendChild(document.createTextNode(text.slice(end)));
  }
}

function renderReviewStage(): void {
  const stage = document.getElementById('review-stage');
  const skipBtn = document.getElementById('btn-review-skip') as HTMLButtonElement | null;
  if (!stage) return;
  clearEl(stage);

  if (!activeDeck || activeDeck.items.length === 0) {
    if (skipBtn) skipBtn.disabled = true;
    const empty = document.createElement('div');
    empty.className = 'review-empty';
    const title = document.createElement('p');
    title.className = 'review-empty-title';
    title.textContent = '当前暂无待巩固的网页词汇';
    const desc = document.createElement('p');
    desc.className = 'hint';
    desc.textContent = '日常浏览中英文网页时，MixRead 会自动记录您在视口中遇见的词汇与原句，并按 FSRS-5 记忆曲线排期。';
    empty.appendChild(title);
    empty.appendChild(desc);
    stage.appendChild(empty);
    return;
  }

  if (activeDeck.skipped) {
    if (skipBtn) skipBtn.disabled = true;
    const box = document.createElement('div');
    box.className = 'review-summary';
    const h = document.createElement('h3');
    h.textContent = '已跳过本组轻复习';
    const p = document.createElement('p');
    p.className = 'hint';
    p.textContent = '零惩罚机制已生效：所有 FSRS-5 记忆稳定度与复习进度均保持不变。';
    const restartBtn = document.createElement('button');
    restartBtn.type = 'button';
    restartBtn.className = 'btn-primary';
    restartBtn.textContent = '开启新一轮复习';
    restartBtn.addEventListener('click', () => void loadReviewDeck(true));
    box.appendChild(h);
    box.appendChild(p);
    box.appendChild(restartBtn);
    stage.appendChild(box);
    return;
  }

  if (activeDeck.completed && !lastFeedback) {
    if (skipBtn) skipBtn.disabled = true;
    const box = document.createElement('div');
    box.className = 'review-summary';
    const h = document.createElement('h3');
    h.textContent = '本组网页词卡已完成';
    const stats = document.createElement('p');
    stats.className = 'review-stats';
    const reinfCount = activeDeck.reinforcedWordIds.length;
    stats.textContent =
      `已巩固 ${activeDeck.answeredCount} 次 · 准确 ${activeDeck.correctCount} 次` +
      (reinfCount > 0 ? ` · 本轮末尾 +1 巩固 ${reinfCount} 词` : '');
    const restartBtn = document.createElement('button');
    restartBtn.type = 'button';
    restartBtn.className = 'btn-primary';
    restartBtn.textContent = '再来一组轻复习';
    restartBtn.addEventListener('click', () => void loadReviewDeck(true));
    box.appendChild(h);
    box.appendChild(stats);
    box.appendChild(restartBtn);
    stage.appendChild(box);
    return;
  }

  if (skipBtn) skipBtn.disabled = activeDeck.completed;

  // If showing feedback for just-graded card, render feedback banner + next action
  if (lastFeedback) {
    const fb = lastFeedback;
    const fbBox = document.createElement('div');
    fbBox.className = `review-feedback ${fb.known ? 'is-correct' : 'is-missed'}`;

    const fbTitle = document.createElement('div');
    fbTitle.className = 'review-feedback-title';
    fbTitle.textContent = fb.known
      ? '✓ 记得准确 · FSRS-5 稳定度已更新'
      : fb.reinforced
        ? '已记下 · 已加入本轮末尾 +1 巩固（不重复叠加）'
        : '已巩固 · 继续保持自然阅读暴露';

    const fbMeaning = document.createElement('div');
    fbMeaning.className = 'review-feedback-meaning';
    fbMeaning.textContent = `释义：${fb.correctMeaning}`;

    const nextBtn = document.createElement('button');
    nextBtn.type = 'button';
    nextBtn.className = 'btn-primary';
    nextBtn.textContent = activeDeck.completed ? '查看本组总结' : '下一词 →';
    nextBtn.addEventListener('click', () => {
      lastFeedback = null;
      renderReviewStage();
    });

    fbBox.appendChild(fbTitle);
    fbBox.appendChild(fbMeaning);
    fbBox.appendChild(nextBtn);
    stage.appendChild(fbBox);
    return;
  }

  const item = activeDeck.items[activeDeck.currentIndex];
  if (!item) return;

  const cardEl = document.createElement('div');
  cardEl.className = 'review-card';

  // Top progress & badges
  const metaRow = document.createElement('div');
  metaRow.className = 'review-meta-row';

  const progEl = document.createElement('span');
  progEl.className = 'review-progress';
  progEl.textContent = `第 ${activeDeck.currentIndex + 1} / ${activeDeck.items.length} 词`;
  metaRow.appendChild(progEl);

  const badgeWrap = document.createElement('div');
  badgeWrap.className = 'review-badges';
  if (item.isReinforcement) {
    const b = document.createElement('span');
    b.className = 'review-badge is-reinf';
    b.textContent = '+1 本轮巩固';
    badgeWrap.appendChild(b);
  }
  if (item.familiar) {
    const b = document.createElement('span');
    b.className = 'review-badge';
    b.textContent = '熟悉词抽检';
    badgeWrap.appendChild(b);
  }
  metaRow.appendChild(badgeWrap);
  cardEl.appendChild(metaRow);

  // Target word + reading + TTS
  const wordRow = document.createElement('div');
  wordRow.className = 'review-word-row';

  const wordWrap = document.createElement('div');
  const targetEl = document.createElement('span');
  targetEl.className = 'review-target';
  targetEl.textContent = item.target;
  wordWrap.appendChild(targetEl);
  if (item.reading) {
    const ipaEl = document.createElement('span');
    ipaEl.className = 'review-ipa';
    ipaEl.textContent = item.reading;
    wordWrap.appendChild(ipaEl);
  }

  const speakBtn = document.createElement('button');
  speakBtn.type = 'button';
  speakBtn.className = 'btn-mini';
  speakBtn.textContent = '朗读';
  speakBtn.addEventListener('click', () => {
    const tts = createTtsPort(settings.tts);
    void tts.speak(item.target, settings.tts.accent, settings.tts.rate);
  });

  wordRow.appendChild(wordWrap);
  wordRow.appendChild(speakBtn);
  cardEl.appendChild(wordRow);

  // Original webpage sentence snippet (<= 90 chars) with bold reveal
  const snippetBox = document.createElement('blockquote');
  snippetBox.className = 'review-snippet';
  appendBoldSnippet(snippetBox, item);
  cardEl.appendChild(snippetBox);

  if (item.title || item.url) {
    const sourceLine = document.createElement('div');
    sourceLine.className = 'review-source';
    let host = '';
    try {
      host = item.url ? new URL(item.url).hostname : '';
    } catch {
      host = '';
    }
    sourceLine.textContent = [item.title, host].filter(Boolean).join(' · ');
    cardEl.appendChild(sourceLine);
  }

  // 4-choice quiz or reveal mode
  const isRevealed = revealedAttemptId === item.attemptId;
  if (isRevealed) {
    const revealBox = document.createElement('div');
    revealBox.className = 'review-reveal-box';

    const mText = document.createElement('div');
    mText.className = 'review-reveal-meaning';
    mText.textContent = `${item.meaning}${item.source && item.source !== item.meaning ? `（${item.source}）` : ''}`;

    const gradeBar = document.createElement('div');
    gradeBar.className = 'actions-bar';

    const knowBtn = document.createElement('button');
    knowBtn.type = 'button';
    knowBtn.className = 'btn-primary';
    knowBtn.textContent = '记得';
    knowBtn.addEventListener('click', () => void handleGradeItem(item, true));

    const forgetBtn = document.createElement('button');
    forgetBtn.type = 'button';
    forgetBtn.className = 'btn-secondary';
    forgetBtn.textContent = '没印象（末尾 +1 巩固）';
    forgetBtn.addEventListener('click', () => void handleGradeItem(item, false));

    gradeBar.appendChild(knowBtn);
    gradeBar.appendChild(forgetBtn);
    revealBox.appendChild(mText);
    revealBox.appendChild(gradeBar);
    cardEl.appendChild(revealBox);
  } else {
    const optGrid = document.createElement('div');
    optGrid.className = 'review-options';
    for (const opt of item.options) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'review-option-btn';
      btn.textContent = opt.meaning;
      btn.addEventListener('click', () => void handleGradeItem(item, opt.isCorrect, opt.id));
      optGrid.appendChild(btn);
    }
    cardEl.appendChild(optGrid);

    const revealRow = document.createElement('div');
    revealRow.className = 'review-reveal-trigger';
    const revealBtn = document.createElement('button');
    revealBtn.type = 'button';
    revealBtn.className = 'btn-mini';
    revealBtn.textContent = '直接显示释义 / 自评';
    revealBtn.addEventListener('click', () => {
      revealedAttemptId = item.attemptId;
      renderReviewStage();
    });
    revealRow.appendChild(revealBtn);
    cardEl.appendChild(revealRow);
  }

  stage.appendChild(cardEl);
}

/* ========================= Custom Terms Manager ========================= */

async function loadCustomTerms(): Promise<void> {
  const res = await sendRuntime<CustomTermRecord[]>({ type: 'GET_CUSTOM_TERMS' });
  if (res?.ok && Array.isArray(res.data)) {
    customTerms = res.data;
  } else {
    const ext = getWebExtApi();
    if (ext?.storage?.local) {
      const raw = await ext.storage.local.get(STORAGE_KEYS.CUSTOM_TERMS);
      customTerms = Array.isArray(raw[STORAGE_KEYS.CUSTOM_TERMS])
        ? (raw[STORAGE_KEYS.CUSTOM_TERMS] as CustomTermRecord[])
        : [];
    }
  }
  renderCustomTermsTable();
}

function renderCustomTermsTable(): void {
  const tbody = document.getElementById('custom-terms-tbody');
  const summary = document.getElementById('custom-terms-summary');
  if (!tbody) return;
  clearEl(tbody);

  if (summary) {
    summary.textContent = `共 ${customTerms.length} 条自定义术语（与内置离线词包实时合并匹配）`;
  }

  if (customTerms.length === 0) {
    const tr = document.createElement('tr');
    const td = document.createElement('td');
    td.colSpan = 5;
    td.className = 'hint';
    td.textContent = '暂无自定义术语。可在网页划词后点击「术语入词库」，或在上方直接添加。';
    tr.appendChild(td);
    tbody.appendChild(tr);
    return;
  }

  const frag = document.createDocumentFragment();
  for (const term of customTerms) {
    const tr = document.createElement('tr');

    const tdTarget = document.createElement('td');
    const sp = document.createElement('span');
    sp.className = 'word-main';
    sp.textContent = term.target;
    tdTarget.appendChild(sp);

    const tdSource = document.createElement('td');
    tdSource.textContent = term.source;

    const tdMeaning = document.createElement('td');
    tdMeaning.textContent = term.meaning;

    const tdMeta = document.createElement('td');
    tdMeta.textContent = `${term.pos || 'n.'} · ${DOMAIN_LABELS[term.domain] ?? term.domain}`;

    const tdActions = document.createElement('td');
    const rmBtn = document.createElement('button');
    rmBtn.type = 'button';
    rmBtn.className = 'btn-mini';
    rmBtn.textContent = '删除';
    rmBtn.addEventListener('click', async () => {
      const res = await sendRuntime<{ removed: boolean; terms: CustomTermRecord[] }>({
        type: 'REMOVE_CUSTOM_TERM',
        id: term.id,
      });
      if (res?.ok && res.data) {
        customTerms = res.data.terms;
      } else {
        customTerms = customTerms.filter((t) => t.id !== term.id);
        const ext = getWebExtApi();
        if (ext?.storage?.local) {
          await ext.storage.local.set({ [STORAGE_KEYS.CUSTOM_TERMS]: customTerms });
        }
      }
      showToast('已删除自定义术语');
      renderCustomTermsTable();
    });
    tdActions.appendChild(rmBtn);

    tr.appendChild(tdTarget);
    tr.appendChild(tdSource);
    tr.appendChild(tdMeaning);
    tr.appendChild(tdMeta);
    tr.appendChild(tdActions);
    frag.appendChild(tr);
  }
  tbody.appendChild(frag);
}

/* ========================= Built-in Lexicon Table ========================= */

function describeCardStatus(state: FsrsCardState | undefined, now: number): string {
  if (!state) return '活跃（未遇）';
  if (state.status === 'FLOOR_EXCLUDED') return '基础词已屏蔽（可恢复）';
  if (state.status === 'USER_SUPPRESSED') return '手动隐藏';
  if (state.status === 'DORMANT') {
    const days = dormancyDaysRemaining(state, now);
    return days > 0 ? `已暂缓 · 剩 ${days} 天` : '休眠期满 · 待抽检';
  }
  return state.stabilityDays > 0
    ? `活跃 · S=${state.stabilityDays.toFixed(1)}d`
    : '活跃';
}

function renderLexiconTable(): void {
  const tbody = document.getElementById('word-tbody');
  const summaryEl = document.getElementById('lexicon-summary');
  if (!tbody) return;

  const packFilter =
    (document.getElementById('filter-pack') as HTMLSelectElement | null)?.value ?? 'all';
  const sortBy =
    ((document.getElementById('sort-by') as HTMLSelectElement | null)?.value as WordSortKey) ??
    'tier';
  const query =
    (document.getElementById('search-word') as HTMLInputElement | null)?.value
      .trim()
      .toLowerCase() ?? '';

  const now = Date.now();
  const all = getAllEntries();
  const filtered = all.filter((entry) => {
    if (packFilter !== 'all' && entry.packId !== packFilter) return false;
    if (!query) return true;
    return (
      entry.target.toLowerCase().includes(query) ||
      entry.zhMeaning.toLowerCase().includes(query) ||
      entry.source.toLowerCase().includes(query)
    );
  });

  const sorted = sortEntries(filtered, cards, sortBy, now);
  const dormantCount = all.filter((e) => {
    const c = cards[e.id];
    return c && dormancyDaysRemaining(c, now) > 0;
  }).length;

  if (summaryEl) {
    summaryEl.textContent = `共 ${all.length} 条内置词条（当前显示 ${sorted.length} 条 · 已暂缓休眠 ${dormantCount} 条）`;
  }

  clearEl(tbody);

  const tts = createTtsPort(settings.tts);
  const frag = document.createDocumentFragment();

  for (const entry of sorted) {
    const state = cards[entry.id];
    const tr = document.createElement('tr');

    const tdWord = document.createElement('td');
    const wordSpan = document.createElement('span');
    wordSpan.className = 'word-main';
    wordSpan.textContent = entry.target;
    tdWord.appendChild(wordSpan);

    const tdIpa = document.createElement('td');
    tdIpa.className = 'mono';
    tdIpa.textContent = `${entry.ipa}  ${entry.pos}`;

    const tdMeaning = document.createElement('td');
    tdMeaning.textContent = `${entry.zhMeaning}（${entry.source}）`;

    const tdMeta = document.createElement('td');
    tdMeta.textContent = `T${entry.tier} · ${PACK_LABEL_MAP.get(entry.packId) ?? entry.packId}`;

    const tdStatus = document.createElement('td');
    tdStatus.textContent = describeCardStatus(state, now);

    const tdActions = document.createElement('td');
    const actionWrap = document.createElement('div');
    actionWrap.className = 'action-cell';

    const speakBtn = document.createElement('button');
    speakBtn.type = 'button';
    speakBtn.className = 'btn-mini';
    speakBtn.textContent = '试听';
    speakBtn.addEventListener('click', () => {
      void tts.speak(entry.target, settings.tts.accent, settings.tts.rate);
    });
    actionWrap.appendChild(speakBtn);

    const isInactive =
      state &&
      (state.status === 'FLOOR_EXCLUDED' ||
        state.status === 'USER_SUPPRESSED' ||
        dormancyDaysRemaining(state, now) > 0);

    if (isInactive) {
      const restoreBtn = document.createElement('button');
      restoreBtn.type = 'button';
      restoreBtn.className = 'btn-mini';
      restoreBtn.textContent = '恢复活跃';
      restoreBtn.addEventListener('click', async () => {
        cards[entry.id] = restoreActive(cards[entry.id] ?? createInitialCardState());
        await persistCards();
        renderLexiconTable();
      });
      actionWrap.appendChild(restoreBtn);
    } else {
      const deferBtn = document.createElement('button');
      deferBtn.type = 'button';
      deferBtn.className = 'btn-mini';
      deferBtn.textContent = '暂缓复现';
      deferBtn.addEventListener('click', async () => {
        cards[entry.id] = deferAsTooEasy(cards[entry.id] ?? createInitialCardState(), Date.now());
        await persistCards();
        renderLexiconTable();
      });
      actionWrap.appendChild(deferBtn);

      const excludeBtn = document.createElement('button');
      excludeBtn.type = 'button';
      excludeBtn.className = 'btn-mini';
      excludeBtn.textContent = '屏蔽基础词';
      excludeBtn.addEventListener('click', async () => {
        cards[entry.id] = setVisibility(
          cards[entry.id] ?? createInitialCardState(),
          'FLOOR_EXCLUDED',
        );
        await persistCards();
        renderLexiconTable();
      });
      actionWrap.appendChild(excludeBtn);
    }

    tdActions.appendChild(actionWrap);
    tr.appendChild(tdWord);
    tr.appendChild(tdIpa);
    tr.appendChild(tdMeaning);
    tr.appendChild(tdMeta);
    tr.appendChild(tdStatus);
    tr.appendChild(tdActions);
    frag.appendChild(tr);
  }

  tbody.appendChild(frag);
}

/* ========================= Bootstrap ========================= */

async function init(): Promise<void> {
  const ext = getWebExtApi();
  if (ext?.storage?.local) {
    const raw = await ext.storage.local.get([
      STORAGE_KEYS.SETTINGS,
      STORAGE_KEYS.CARDS,
      STORAGE_KEYS.CUSTOM_TERMS,
    ]);
    settings = mergeSettings(raw[STORAGE_KEYS.SETTINGS]);
    const savedCards = raw[STORAGE_KEYS.CARDS];
    cards =
      savedCards && typeof savedCards === 'object'
        ? (savedCards as Record<string, FsrsCardState>)
        : {};
    customTerms = Array.isArray(raw[STORAGE_KEYS.CUSTOM_TERMS])
      ? (raw[STORAGE_KEYS.CUSTOM_TERMS] as CustomTermRecord[])
      : [];
  }

  hydrateForm();
  renderLexiconTable();
  renderCustomTermsTable();

  const tabBtns = document.querySelectorAll<HTMLButtonElement>('.tab-btn[data-tab]');
  for (const btn of Array.from(tabBtns)) {
    btn.addEventListener('click', () => {
      const tab = btn.dataset.tab as OptionsTab;
      activateTab(tab, true);
    });
  }
  window.addEventListener('hashchange', () => {
    activateTab(resolveTabFromHash(), false);
  });
  activateTab(resolveTabFromHash(), false);

  document.getElementById('tts-rate')?.addEventListener('input', (ev) => {
    const val = Number((ev.target as HTMLInputElement).value);
    const label = document.getElementById('tts-rate-label');
    if (label) label.textContent = `${val.toFixed(2)}x`;
  });

  document.getElementById('btn-save-config')?.addEventListener('click', () => {
    readFormIntoSettings();
    void persistSettings();
  });

  document.getElementById('btn-reset-prompts')?.addEventListener('click', () => {
    settings.aiCustomPrompts = { ...DEFAULT_AI_CUSTOM_PROMPTS };
    hydrateForm();
    void persistSettings();
    showToast('已恢复默认 AI 提示词');
  });

  document.getElementById('btn-test-tts')?.addEventListener('click', () => {
    readFormIntoSettings();
    const tts = createTtsPort(settings.tts);
    void tts.speak('idempotent', settings.tts.accent, settings.tts.rate);
  });

  document.getElementById('btn-review-refresh')?.addEventListener('click', () => {
    void loadReviewDeck(true);
  });

  document.getElementById('btn-review-skip')?.addEventListener('click', () => {
    void handleSkipDeck();
  });

  document.getElementById('custom-term-form')?.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    const targetEl = document.getElementById('custom-target') as HTMLInputElement | null;
    const sourceEl = document.getElementById('custom-source') as HTMLInputElement | null;
    const meaningEl = document.getElementById('custom-meaning') as HTMLInputElement | null;
    const posEl = document.getElementById('custom-pos') as HTMLInputElement | null;
    const domainEl = document.getElementById('custom-domain') as HTMLSelectElement | null;

    const target = targetEl?.value.trim() ?? '';
    const source = sourceEl?.value.trim() ?? '';
    const meaning = meaningEl?.value.trim() || source || target;
    const pos = posEl?.value.trim() || 'n.';
    const domain = (domainEl?.value as DomainFocus) || 'general';
    if (!target && !source) return;

    const res = await sendRuntime<CustomTermRecord>({
      type: 'ADD_CUSTOM_TERM',
      entry: { source: source || target, target: target || source, meaning, pos, domain },
    });
    if (res?.ok) {
      await loadCustomTerms();
      showToast('已添加到自定义术语词库');
    } else {
      const record: CustomTermRecord = {
        id: `custom:${Date.now().toString(36)}`,
        source: source || target,
        target: target || source,
        meaning,
        pos,
        reading: '',
        domain,
        createdAtMillis: Date.now(),
      };
      customTerms = [record, ...customTerms];
      const ext = getWebExtApi();
      if (ext?.storage?.local) {
        await ext.storage.local.set({ [STORAGE_KEYS.CUSTOM_TERMS]: customTerms });
      }
      renderCustomTermsTable();
      showToast('已保存到本地术语词库');
    }

    if (targetEl) targetEl.value = '';
    if (sourceEl) sourceEl.value = '';
    if (meaningEl) meaningEl.value = '';
  });

  document.getElementById('filter-pack')?.addEventListener('change', renderLexiconTable);
  document.getElementById('sort-by')?.addEventListener('change', renderLexiconTable);
  document.getElementById('search-word')?.addEventListener('input', renderLexiconTable);
}

void init();
