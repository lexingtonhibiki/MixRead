import { isCardDueForExposure } from '../core/fsrs5.ts';
import {
  getWebExtApi,
  mergeSettings,
  STORAGE_KEYS,
  type DomainFocus,
  type ExtensionSettings,
  type FsrsCardState,
  type PackId,
  type WebEncounterRecord,
  type WebMode,
} from '../core/types.ts';

const DENSITY_LABELS: Record<number, string> = {
  1: '1 档 · ~2%',
  2: '2 档 · ~3%',
  3: '3 档 · ~4%',
  4: '4 档 · ~6%',
  5: '5 档 · ~8%',
};

let settings: ExtensionSettings = mergeSettings(undefined);
let activeHost = '';
let pendingReviewCount = 0;

async function saveSettings(): Promise<void> {
  const ext = getWebExtApi();
  if (!ext?.storage?.local) return;
  await ext.storage.local.set({ [STORAGE_KEYS.SETTINGS]: settings });
}

function countDueEncounters(
  encounters: readonly WebEncounterRecord[],
  cards: Readonly<Record<string, FsrsCardState>>,
  nowMillis: number,
): number {
  const seen = new Set<string>();
  let count = 0;
  for (const enc of encounters) {
    if (!enc?.wordId || seen.has(enc.wordId)) continue;
    seen.add(enc.wordId);
    if (isCardDueForExposure(cards[enc.wordId], nowMillis)) {
      count++;
    }
  }
  return count;
}

function openOptionsAtHash(hash: string): void {
  const g = globalThis as unknown as {
    browser?: {
      runtime?: { getURL?: (p: string) => string; openOptionsPage?: () => Promise<void> | void };
      tabs?: { create?: (opts: { url: string }) => Promise<unknown> | void };
    };
    chrome?: {
      runtime?: { getURL?: (p: string) => string; openOptionsPage?: () => Promise<void> | void };
      tabs?: { create?: (opts: { url: string }) => Promise<unknown> | void };
    };
  };
  const rawExt = g.browser ?? g.chrome;
  if (rawExt?.runtime?.getURL && rawExt?.tabs?.create) {
    void rawExt.tabs.create({ url: rawExt.runtime.getURL(`options.html${hash}`) });
    return;
  }
  const ext = getWebExtApi();
  void ext?.runtime?.openOptionsPage();
}

function render(): void {
  const enabledInput = document.getElementById('toggle-enabled') as HTMLInputElement | null;
  const enabledLabel = document.getElementById('enabled-label');
  if (enabledInput) enabledInput.checked = settings.enabled;
  if (enabledLabel) enabledLabel.textContent = settings.enabled ? '已开启' : '已关闭';

  const siteHostEl = document.getElementById('site-host');
  const pauseBtn = document.getElementById('btn-pause-site') as HTMLButtonElement | null;
  const isPaused = Boolean(
    activeHost && settings.pausedHosts.some((h) => h.toLowerCase() === activeHost.toLowerCase()),
  );
  if (siteHostEl) {
    siteHostEl.textContent = activeHost || '当前标签页（非网页）';
  }
  if (pauseBtn) {
    pauseBtn.disabled = !activeHost;
    pauseBtn.textContent = isPaused ? '恢复此站点' : '暂停此站点';
    pauseBtn.classList.toggle('is-paused', isPaused);
  }

  const reviewBtn = document.getElementById('btn-light-review') as HTMLButtonElement | null;
  if (reviewBtn) {
    reviewBtn.textContent = `轻复习（${pendingReviewCount} 词待巩固）`;
  }

  const modeRadios = document.querySelectorAll<HTMLInputElement>('input[name="mode"]');
  for (const radio of Array.from(modeRadios)) {
    radio.checked = radio.value === settings.mode;
  }

  const densitySlider = document.getElementById('slider-density') as HTMLInputElement | null;
  const densityLabel = document.getElementById('density-label');
  if (densitySlider) densitySlider.value = String(settings.density);
  if (densityLabel) {
    densityLabel.textContent = DENSITY_LABELS[settings.density] ?? `${settings.density} 档`;
  }

  const packInputs = document.querySelectorAll<HTMLInputElement>('#pack-list input[type="checkbox"]');
  for (const cb of Array.from(packInputs)) {
    cb.checked = settings.enabledPacks.includes(cb.value as PackId);
  }

  const aiSparseInput = document.getElementById('toggle-ai-sparse') as HTMLInputElement | null;
  const aiToolbarInput = document.getElementById('toggle-ai-toolbar') as HTMLInputElement | null;
  const domainSelect = document.getElementById('select-domain-focus') as HTMLSelectElement | null;
  if (aiSparseInput) aiSparseInput.checked = settings.aiSparseAssist;
  if (aiToolbarInput) aiToolbarInput.checked = settings.aiSelectionToolbar;
  if (domainSelect) domainSelect.value = settings.aiDomainFocus;

  const italicInput = document.getElementById('toggle-italic') as HTMLInputElement | null;
  const rubyInput = document.getElementById('toggle-ruby') as HTMLInputElement | null;
  if (italicInput) italicInput.checked = settings.subtleItalic;
  if (rubyInput) rubyInput.checked = settings.showRuby;

  const accentBtns = document.querySelectorAll<HTMLButtonElement>('.seg-btn[data-accent]');
  for (const btn of Array.from(accentBtns)) {
    btn.classList.toggle('active', btn.dataset.accent === settings.accent);
  }
}

async function init(): Promise<void> {
  const ext = getWebExtApi();
  if (ext?.storage?.local) {
    const raw = await ext.storage.local.get([
      STORAGE_KEYS.SETTINGS,
      STORAGE_KEYS.ENCOUNTERS,
      STORAGE_KEYS.CARDS,
    ]);
    settings = mergeSettings(raw[STORAGE_KEYS.SETTINGS]);
    const encounters = Array.isArray(raw[STORAGE_KEYS.ENCOUNTERS])
      ? (raw[STORAGE_KEYS.ENCOUNTERS] as WebEncounterRecord[])
      : [];
    const cards =
      raw[STORAGE_KEYS.CARDS] && typeof raw[STORAGE_KEYS.CARDS] === 'object'
        ? (raw[STORAGE_KEYS.CARDS] as Record<string, FsrsCardState>)
        : {};
    pendingReviewCount = countDueEncounters(encounters, cards, Date.now());
  }
  if (ext?.tabs) {
    try {
      const tabs = await ext.tabs.query({ active: true, currentWindow: true });
      const url = tabs[0]?.url;
      if (url && /^https?:\/\//i.test(url)) {
        activeHost = new URL(url).hostname;
      }
    } catch {
      activeHost = '';
    }
  }

  render();

  document.getElementById('toggle-enabled')?.addEventListener('change', (ev) => {
    settings.enabled = (ev.target as HTMLInputElement).checked;
    render();
    void saveSettings();
  });

  document.getElementById('btn-pause-site')?.addEventListener('click', () => {
    if (!activeHost) return;
    const lower = activeHost.toLowerCase();
    const exists = settings.pausedHosts.some((h) => h.toLowerCase() === lower);
    settings.pausedHosts = exists
      ? settings.pausedHosts.filter((h) => h.toLowerCase() !== lower)
      : [...settings.pausedHosts, activeHost];
    render();
    void saveSettings();
  });

  document.getElementById('btn-light-review')?.addEventListener('click', () => {
    openOptionsAtHash('#review');
  });

  const modeRadios = document.querySelectorAll<HTMLInputElement>('input[name="mode"]');
  for (const radio of Array.from(modeRadios)) {
    radio.addEventListener('change', () => {
      if (!radio.checked) return;
      settings.mode = radio.value as WebMode;
      render();
      void saveSettings();
    });
  }

  document.getElementById('slider-density')?.addEventListener('input', (ev) => {
    settings.density = Number((ev.target as HTMLInputElement).value);
    render();
    void saveSettings();
  });

  const packInputs = document.querySelectorAll<HTMLInputElement>('#pack-list input[type="checkbox"]');
  for (const cb of Array.from(packInputs)) {
    cb.addEventListener('change', () => {
      const packId = cb.value as PackId;
      if (cb.checked) {
        if (!settings.enabledPacks.includes(packId)) {
          settings.enabledPacks = [...settings.enabledPacks, packId];
        }
      } else {
        settings.enabledPacks = settings.enabledPacks.filter((p) => p !== packId);
      }
      void saveSettings();
    });
  }

  document.getElementById('toggle-ai-sparse')?.addEventListener('change', (ev) => {
    settings.aiSparseAssist = (ev.target as HTMLInputElement).checked;
    void saveSettings();
  });

  document.getElementById('toggle-ai-toolbar')?.addEventListener('change', (ev) => {
    settings.aiSelectionToolbar = (ev.target as HTMLInputElement).checked;
    void saveSettings();
  });

  document.getElementById('select-domain-focus')?.addEventListener('change', (ev) => {
    const val = (ev.target as HTMLSelectElement).value as DomainFocus;
    settings.aiDomainFocus = val;
    void saveSettings();
  });

  document.getElementById('toggle-italic')?.addEventListener('change', (ev) => {
    settings.subtleItalic = (ev.target as HTMLInputElement).checked;
    void saveSettings();
  });

  document.getElementById('toggle-ruby')?.addEventListener('change', (ev) => {
    settings.showRuby = (ev.target as HTMLInputElement).checked;
    void saveSettings();
  });

  const accentBtns = document.querySelectorAll<HTMLButtonElement>('.seg-btn[data-accent]');
  for (const btn of Array.from(accentBtns)) {
    btn.addEventListener('click', () => {
      const accent = btn.dataset.accent === 'en-GB' ? 'en-GB' : 'en-US';
      settings.accent = accent;
      settings.tts.accent = accent;
      render();
      void saveSettings();
    });
  }

  document.getElementById('btn-open-options')?.addEventListener('click', () => {
    openOptionsAtHash('#settings');
  });
}

void init();
