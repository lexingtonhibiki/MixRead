import {
  createInitialCardState,
  deferAsTooEasy,
  dormancyDaysRemaining,
  restoreActive,
  setVisibility,
} from '../core/fsrs5.ts';
import { getAllEntries, PACK_METADATA, sortEntries } from '../core/lexicon.ts';
import { createTtsPort } from '../core/ports.ts';
import {
  getWebExtApi,
  mergeSettings,
  STORAGE_KEYS,
  type ExtensionSettings,
  type FsrsCardState,
  type PackId,
  type TranslationProviderId,
  type WordSortKey,
} from '../core/types.ts';

let settings: ExtensionSettings = mergeSettings(undefined);
let cards: Record<string, FsrsCardState> = {};

const PACK_LABEL_MAP = new Map<PackId, string>(
  PACK_METADATA.map((p) => [p.id, p.shortName]),
);

function showToast(message: string): void {
  const el = document.getElementById('save-toast');
  if (!el) return;
  el.textContent = message;
  el.hidden = false;
  setTimeout(() => {
    el.hidden = true;
  }, 1800);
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

function hydrateForm(): void {
  const providerEl = document.getElementById('llm-provider') as HTMLSelectElement | null;
  const keyEl = document.getElementById('llm-key') as HTMLInputElement | null;
  const baseUrlEl = document.getElementById('llm-base-url') as HTMLInputElement | null;
  const modelEl = document.getElementById('llm-model') as HTMLInputElement | null;

  if (providerEl) providerEl.value = settings.llm.provider;
  if (keyEl) keyEl.value = settings.llm.apiKey;
  if (baseUrlEl) baseUrlEl.value = settings.llm.baseUrl;
  if (modelEl) modelEl.value = settings.llm.model;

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
  const accentEl = document.getElementById('tts-accent') as HTMLSelectElement | null;
  const rateEl = document.getElementById('tts-rate') as HTMLInputElement | null;
  const ttsEndpointEl = document.getElementById('tts-endpoint') as HTMLInputElement | null;
  const ttsKeyEl = document.getElementById('tts-key') as HTMLInputElement | null;

  if (providerEl) settings.llm.provider = providerEl.value as TranslationProviderId;
  if (keyEl) settings.llm.apiKey = keyEl.value.trim();
  if (baseUrlEl) settings.llm.baseUrl = baseUrlEl.value.trim();
  if (modelEl) settings.llm.model = modelEl.value.trim();

  const accent = accentEl?.value === 'en-GB' ? 'en-GB' : 'en-US';
  settings.accent = accent;
  settings.tts.accent = accent;
  if (rateEl) settings.tts.rate = Number(rateEl.value) || 0.96;
  if (ttsEndpointEl) settings.tts.byokEndpoint = ttsEndpointEl.value.trim();
  if (ttsKeyEl) settings.tts.byokApiKey = ttsKeyEl.value.trim();
}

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

  // Strictly DOM-based rendering (ZERO innerHTML)
  while (tbody.firstChild) {
    tbody.removeChild(tbody.firstChild);
  }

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

async function init(): Promise<void> {
  const ext = getWebExtApi();
  if (ext?.storage?.local) {
    const raw = await ext.storage.local.get([STORAGE_KEYS.SETTINGS, STORAGE_KEYS.CARDS]);
    settings = mergeSettings(raw[STORAGE_KEYS.SETTINGS]);
    const savedCards = raw[STORAGE_KEYS.CARDS];
    cards =
      savedCards && typeof savedCards === 'object'
        ? (savedCards as Record<string, FsrsCardState>)
        : {};
  }

  hydrateForm();
  renderLexiconTable();

  document.getElementById('tts-rate')?.addEventListener('input', (ev) => {
    const val = Number((ev.target as HTMLInputElement).value);
    const label = document.getElementById('tts-rate-label');
    if (label) label.textContent = `${val.toFixed(2)}x`;
  });

  document.getElementById('btn-save-config')?.addEventListener('click', () => {
    readFormIntoSettings();
    void persistSettings();
  });

  document.getElementById('btn-test-tts')?.addEventListener('click', () => {
    readFormIntoSettings();
    const tts = createTtsPort(settings.tts);
    void tts.speak('idempotent', settings.tts.accent, settings.tts.rate);
  });

  document.getElementById('filter-pack')?.addEventListener('change', renderLexiconTable);
  document.getElementById('sort-by')?.addEventListener('change', renderLexiconTable);
  document.getElementById('search-word')?.addEventListener('input', renderLexiconTable);
}

void init();
