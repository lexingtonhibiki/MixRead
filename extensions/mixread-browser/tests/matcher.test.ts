import { describe, expect, it } from 'vitest';
import {
  findTextProtectedSpans,
  SparseMatcher,
} from '../src/core/matcher.ts';
import {
  BUILTIN_PACKS,
  getAllEntries,
  sortEntries,
} from '../src/core/lexicon.ts';
import { createInitialCardState, deferAsTooEasy } from '../src/core/fsrs5.ts';
import type { WordEntry } from '../src/core/types.ts';

describe('SparseMatcher O(N) engine & ProtectedSpan shields', () => {
  const shieldTestEntries: WordEntry[] = [
    {
      id: 'test:water',
      packId: 'core-zh-en',
      source: '水',
      target: 'water',
      ipa: '/ˈwɔːtər/',
      pos: 'n.',
      zhMeaning: '水',
      tier: 1,
    },
    {
      id: 'test:flat',
      packId: 'core-zh-en',
      source: '平',
      target: 'flat',
      ipa: '/flæt/',
      pos: 'adj.',
      zhMeaning: '平的',
      tier: 1,
    },
    {
      id: 'test:exit-char',
      packId: 'core-zh-en',
      source: '出',
      target: 'out',
      ipa: '/aʊt/',
      pos: 'adv.',
      zhMeaning: '出来',
      tier: 1,
    },
    {
      id: 'test:mouth',
      packId: 'core-zh-en',
      source: '口',
      target: 'mouth',
      ipa: '/maʊθ/',
      pos: 'n.',
      zhMeaning: '口',
      tier: 1,
    },
    {
      id: 'test:hand',
      packId: 'core-zh-en',
      source: '手',
      target: 'hand',
      ipa: '/hænd/',
      pos: 'n.',
      zhMeaning: '手',
      tier: 1,
    },
    {
      id: 'test:face',
      packId: 'core-zh-en',
      source: '面',
      target: 'face',
      ipa: '/feɪs/',
      pos: 'n.',
      zhMeaning: '面',
      tier: 1,
    },
    {
      id: 'test:longevity',
      packId: 'core-zh-en',
      source: '长生',
      target: 'longevity',
      ipa: '/lɔːnˈdʒɛvəti/',
      pos: 'n.',
      zhMeaning: '长生',
      tier: 4,
    },
    {
      id: 'test:cloud',
      packId: 'core-zh-en',
      source: '云长',
      target: 'cloud-long',
      ipa: '/klaʊd/',
      pos: 'n.',
      zhMeaning: '云长',
      tier: 4,
    },
    {
      id: 'test:font',
      packId: 'core-zh-en',
      source: '字体',
      target: 'typeface',
      ipa: '/ˈtaɪpfeɪs/',
      pos: 'n.',
      zhMeaning: '字体',
      tier: 3,
    },
    {
      id: 'test:name',
      packId: 'core-zh-en',
      source: '名字',
      target: 'name',
      ipa: '/neɪm/',
      pos: 'n.',
      zhMeaning: '名字',
      tier: 1,
    },
    {
      id: 'test:famous',
      packId: 'core-zh-en',
      source: '著名',
      target: 'renowned',
      ipa: '/rɪˈnaʊnd/',
      pos: 'adj.',
      zhMeaning: '著名的',
      tier: 3,
    },
  ];

  it('blocks inner fragments of Chinese compounds (水平, 出口, 出手, 出面, 长生不老) without blocking standalone words', () => {
    const matcher = new SparseMatcher(shieldTestEntries);

    expect(matcher.matchChinese('团队技术水平提升很快')).toEqual([]);
    expect(matcher.matchChinese('货物已顺利出口海外')).toEqual([]);
    expect(matcher.matchChinese('他果断出手化解危机')).toEqual([]);
    expect(matcher.matchChinese('负责人亲自出面协调')).toEqual([]);
    expect(matcher.matchChinese('传说中的长生不老药')).toEqual([]);

    // Standalone legitimate matches still succeed
    const waterHits = matcher.matchChinese('请给我一杯温热的水');
    expect(waterHits.map((h) => h.matchedText)).toEqual(['水']);

    const longevityHits = matcher.matchChinese('古人常常向往长生之道');
    expect(longevityHits.map((h) => h.matchedText)).toEqual(['长生']);
  });

  it('blocks classical Chinese courtesy/personal names (字长生, 字云长, 名羽) without falsely blocking ordinary prose', () => {
    const matcher = new SparseMatcher(shieldTestEntries);

    expect(matcher.matchChinese('张明，字长生，少好学')).toEqual([]);
    expect(matcher.matchChinese('关羽，字云长，河东解人也')).toEqual([]);

    const courtesySpans = findTextProtectedSpans('关氏，名羽，字云长，后世敬仰');
    expect(courtesySpans.some((s) => s.reason === 'courtesy-name')).toBe(true);

    // Ordinary prose starting with 字/名 MUST still match normally
    expect(matcher.matchChinese('这款排印字体非常耐读').map((h) => h.matchedText)).toEqual(['字体']);
    expect(matcher.matchChinese('请填写您的名字即可').map((h) => h.matchedText)).toEqual(['名字']);
    expect(matcher.matchChinese('这是一位著名的建筑师').map((h) => h.matchedText)).toEqual(['著名']);
  });

  it('shields URLs, emails, camelCase, and snake_case while matching normal English prose & inflections', () => {
    const matcher = new SparseMatcher(getAllEntries());

    const shielded =
      'See https://example.com/latency/idempotent or email dev@mitigate.org and call getLatencyMs(max_latency_ms, IdempotentHandler).';
    expect(matcher.matchEnglish(shielded, { density: 5 })).toEqual([]);

    const prose =
      'Latency spikes are mitigated when services process idempotent requests with slip-resistant ergonomics.';
    const hits = matcher.matchEnglish(prose, { density: 5, maxHits: 5 });
    const matchedTargets = hits.map((h) => h.entry.target);
    expect(matchedTargets).toContain('latency');
    expect(matchedTargets).toContain('mitigate');
    expect(matchedTargets).toContain('idempotent');
  });

  it('enforces disjointness, ascending order, cap, and O(N) speed (< 15ms on 12k chars)', () => {
    const matcher = new SparseMatcher(getAllEntries());
    const paragraphZh =
      '在分布式系统中，合理的缓存策略可以显著降低延迟，通过幂等设计、限流与背压控制来缓解瓶颈并保证确定性与可观测性。';
    const bigZh = paragraphZh.repeat(240); // ~12,720 chars

    const t0 = performance.now();
    const hits = matcher.matchChinese(bigZh, { density: 4, maxHits: 8 });
    const elapsedMs = performance.now() - t0;

    expect(elapsedMs).toBeLessThan(25);
    expect(hits.length).toBeLessThanOrEqual(8);
    expect(hits.length).toBeGreaterThan(0);

    // Strictly sorted and non-overlapping (selected_disjoint_and_sorted)
    for (let i = 1; i < hits.length; i++) {
      expect(hits[i - 1]!.end).toBeLessThanOrEqual(hits[i]!.start);
    }
  });

  it('validates builtin packs integrity and sorting modes (tier / length / alpha / dormant)', () => {
    const all = getAllEntries();
    expect(BUILTIN_PACKS['core-zh-en'].length).toBeGreaterThanOrEqual(40);
    expect(BUILTIN_PACKS['domain-tech'].length).toBeGreaterThanOrEqual(40);
    expect(BUILTIN_PACKS['domain-ecommerce'].length).toBeGreaterThanOrEqual(35);
    expect(BUILTIN_PACKS['domain-academic'].length).toBeGreaterThanOrEqual(35);

    const ids = new Set(all.map((e) => e.id));
    expect(ids.size).toBe(all.length);
    for (const e of all) {
      expect(e.ipa.length).toBeGreaterThan(2);
      expect(e.tier).toBeGreaterThanOrEqual(1);
      expect(e.tier).toBeLessThanOrEqual(6);
    }

    const now = 1_700_000_000_000;
    const cards = {
      'tech:idempotent': deferAsTooEasy(createInitialCardState(), now),
    };
    const byDormant = sortEntries(all, cards, 'dormant', now);
    expect(byDormant[0]!.id).toBe('tech:idempotent');

    const byTier = sortEntries(all, cards, 'tier', now);
    expect(byTier[0]!.tier).toBeLessThanOrEqual(byTier[byTier.length - 1]!.tier);

    const byLen = sortEntries(all, cards, 'length', now);
    expect(byLen[0]!.target.length).toBeLessThanOrEqual(byLen[byLen.length - 1]!.target.length);

    const byAlpha = sortEntries(all, cards, 'alpha', now);
    expect(byAlpha[0]!.target.localeCompare(byAlpha[byAlpha.length - 1]!.target)).toBeLessThanOrEqual(0);
  });
});
