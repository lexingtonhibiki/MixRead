import type { MatchHit, ProtectedSpan, WordEntry } from './types.ts';

/**
 * Tag names whose descendants are strictly invariant under all MixRead modes
 * (mirrors Lean 4 `DualModeWeb.lean` `code_nodes_invariant`).
 */
export const PROTECTED_TAG_NAMES: ReadonlySet<string> = new Set([
  'SCRIPT',
  'STYLE',
  'NOSCRIPT',
  'CODE',
  'PRE',
  'KBD',
  'SAMP',
  'VAR',
  'TEXTAREA',
  'INPUT',
  'SELECT',
  'OPTION',
  'BUTTON',
  'SVG',
  'MATH',
  'CANVAS',
  'IFRAME',
  'AUDIO',
  'VIDEO',
  'RUBY',
  'RT',
  'RP',
  'HEAD',
  'TITLE',
  'META',
  'LINK',
]);

/**
 * Everyday Chinese compounds & idioms whose inner characters must never be split-matched
 * (e.g. `水` inside `水平`, `出` inside `出口`, `长生` inside `长生不老`).
 * Mirrors `MixReadCompoundShield.kt` using an O(N) Aho-Corasick automaton.
 */
export const CHINESE_COMPOUND_SHIELDS: readonly string[] = [
  '水平', '出口', '出手', '出面', '长生不老', '天长地久', '山水', '风雨',
  '说不出口', '讲不出口', '吐不出口', '开不了口', '难以出口', '脱口而出', '破口大骂',
  '口是心非', '哑口无言', '说不出话', '听不进去', '看不下去', '想不明白', '说不清楚',
  '搞不清楚', '分不清楚', '拿不定主意', '不由自主', '不可思议', '迫不及待', '情不自禁',
  '理所当然', '不知所措', '毫不在意', '毫不犹豫', '实事求是', '大惊小怪', '半信半疑',
  '一模一样', '千奇百怪', '小心翼翼', '格格不入', '一干二净', '无影无踪', '不知不觉',
  '莫名其妙', '理直气壮', '不以为然', '自言自语', '全神贯注', '目不转睛', '哭笑不得',
  '一举一动', '一举两得', '大吃一惊', '不约而同', '不由分说', '顺理成章', '名副其实',
  '一清二楚', '无济于事', '无动于衷', '无可奈何', '天翻地覆', '惊天动地', '恍然大悟',
  '不计其数', '应有尽有', '显而易见', '前所未有', '微不足道', '一目了然', '不甘示弱',
  '一如既往', '意想不到', '出乎意料', '出人意料', '千钧一发', '势不可挡', '不屈不挠',
  '同归于尽', '斩钉截铁', '心灰意冷', '欣喜若狂', '提心吊胆', '忐忑不安', '瞠目结舌',
  '面面相觑', '手足无措', '无能为力', '雪中送炭', '落井下石', '半途而废', '事半功倍',
  '水落石出', '真相大白', '一网打尽', '卷土重来', '东山再起', '孤注一掷', '破釜沉舟',
  '背水一战', '声东击西', '防不胜防', '一筹莫展', '走投无路', '绝处逢生', '死里逃生',
  '化险为夷', '转危为安', '九死一生', '千辛万苦', '日夜兼程', '马不停蹄', '全力以赴',
  '筋疲力尽', '精疲力竭', '喜出望外', '眉开眼笑', '兴高采烈', '得意洋洋', '受宠若惊',
  '垂头丧气', '魂不守舍', '心不在焉', '坐立不安', '刻不容缓', '迫在眉睫', '燃眉之急',
  '当务之急', '十万火急', '无话可说', '一言难尽', '一本正经', '画蛇添足', '实话实说',
  '不言而喻', '言外之意', '心神不宁', '无精打采', '灰心丧气', '出手大方', '出面协调',
  '水平线', '高水平', '低水平', '进出口', '出海口', '风口浪尖', '人口众多',
];

/**
 * Common non-courtesy words starting with `字` or `名` so ordinary prose
 * like `字体`, `字符`, `名字`, `名称`, `著名` is NEVER falsely blocked.
 */
const NON_COURTESY_ZI_FOLLOW = new Set([
  '母', '节', '符', '典', '体', '迹', '面', '段', '样', '幕', '数', '句',
  '号', '眼', '形', '义', '画', '帖', '谜', '据', '条', '纸', '串', '库',
  '根', '音', '调', '辈', '里', '行', '斟', '句', '词', '汇', '表', '集',
  '的', '了', '是', '在', '和', '与', '不', '也', '都', '很', '太', '更',
]);

const NON_COURTESY_MING_FOLLOW = new Set([
  '字', '称', '单', '额', '誉', '声', '气', '义', '言', '著', '作', '家',
  '师', '人', '医', '将', '士', '流', '门', '望', '利', '分', '目', '录',
  '册', '片', '牌', '品', '贵', '胜', '山', '城', '校', '企', '列', '次',
  '副', '存', '不', '正', '落', '垂', '扬', '满', '噪', '为', '叫', '曰',
  '的', '了', '是', '在', '和', '与', '也', '都', '很', '太', '更', '号',
]);

const NON_COURTESY_PRECEDING_ZI = new Set([
  '文', '汉', '生', '错', '别', '打', '写', '识', '认', '签', '题', '刻',
  '印', '数', '拼', '单', '双', '首', '末', '关', '键', '保', '留', '空',
  '符', '名', '咬', '逐', '一', '二', '三', '四', '五', '六', '七', '八',
  '九', '十', '多', '几', '每', '全', '半', '大', '小', '粗', '细', '斜',
  '正', '繁', '简', '古', '今', '黑', '宋', '楷', '草', '隶', '篆', '金',
  '甲', '骨', '数', '字',
]);

const NON_COURTESY_PRECEDING_MING = new Set([
  '著', '闻', '出', '成', '报', '签', '点', '提', '更', '改', '匿', '实',
  '姓', '人', '地', '书', '片', '曲', '网', '艺', '笔', '化', '别', '原',
  '曾', '学', '俗', '乳', '小', '大', '排', '知', '命', '定', '取', '起',
  '冒', '借', '以', '无', '有', '好', '恶', '美', '盛', '威', '声', '功',
  '虚', '实', '真', '假', '一', '二', '三', '几', '多', '每', '各', '同',
]);

const COURTESY_BOUNDARY_AFTER = new Set([
  '，', '。', '、', '；', '：', '）', ')', '》', '」', '”', ' ', '\t', '\n', '\r',
  '号', '生', '卒', '人', '氏', '也', '者', '乃', '为', '系', '曾', '历', '官', '任',
  '于', '在', '与', '和', '自', '幼', '少', '早', '晚', '居', '仕', '封', '谥',
]);

function isCjkChar(ch: string): boolean {
  if (!ch) return false;
  const code = ch.charCodeAt(0);
  return code >= 0x4e00 && code <= 0x9fff;
}

/**
 * Linear-time O(N) Aho-Corasick automaton.
 * Handles both Chinese term matching (Mode A) and Chinese compound shields.
 */
interface AcNode<T> {
  next: Map<string, number>;
  fail: number;
  outputs: Array<{ len: number; value: T }>;
}

export class AhoCorasickAutomaton<T> {
  private readonly nodes: AcNode<T>[] = [{ next: new Map(), fail: 0, outputs: [] }];
  private compiled = false;

  addPattern(pattern: string, value: T): void {
    if (!pattern) return;
    let state = 0;
    for (let i = 0; i < pattern.length; i++) {
      const ch = pattern[i]!;
      let nextState = this.nodes[state]!.next.get(ch);
      if (nextState === undefined) {
        nextState = this.nodes.length;
        this.nodes.push({ next: new Map(), fail: 0, outputs: [] });
        this.nodes[state]!.next.set(ch, nextState);
      }
      state = nextState;
    }
    this.nodes[state]!.outputs.push({ len: pattern.length, value });
    this.compiled = false;
  }

  compile(): void {
    if (this.compiled) return;
    const queue: number[] = [];
    for (const nextState of this.nodes[0]!.next.values()) {
      this.nodes[nextState]!.fail = 0;
      queue.push(nextState);
    }

    let head = 0;
    while (head < queue.length) {
      const current = queue[head++]!;
      const curNode = this.nodes[current]!;
      for (const [ch, child] of curNode.next.entries()) {
        queue.push(child);
        let fallback = curNode.fail;
        while (fallback !== 0 && !this.nodes[fallback]!.next.has(ch)) {
          fallback = this.nodes[fallback]!.fail;
        }
        const failTarget = this.nodes[fallback]!.next.get(ch) ?? 0;
        const childNode = this.nodes[child]!;
        childNode.fail = failTarget;
        if (this.nodes[failTarget]!.outputs.length > 0) {
          childNode.outputs.push(...this.nodes[failTarget]!.outputs);
        }
      }
    }
    this.compiled = true;
  }

  scan(text: string, onMatch: (start: number, end: number, value: T) => void): void {
    if (!text) return;
    if (!this.compiled) this.compile();
    let state = 0;
    for (let i = 0; i < text.length; i++) {
      const ch = text[i]!;
      while (state !== 0 && !this.nodes[state]!.next.has(ch)) {
        state = this.nodes[state]!.fail;
      }
      state = this.nodes[state]!.next.get(ch) ?? 0;
      const outputs = this.nodes[state]!.outputs;
      if (outputs.length > 0) {
        const end = i + 1;
        for (let k = 0; k < outputs.length; k++) {
          const out = outputs[k]!;
          onMatch(end - out.len, end, out.value);
        }
      }
    }
  }
}

let compiledShieldAutomaton: AhoCorasickAutomaton<true> | null = null;

function getCompoundShieldAutomaton(): AhoCorasickAutomaton<true> {
  if (!compiledShieldAutomaton) {
    const ac = new AhoCorasickAutomaton<true>();
    for (const phrase of CHINESE_COMPOUND_SHIELDS) {
      ac.addPattern(phrase, true);
    }
    ac.compile();
    compiledShieldAutomaton = ac;
  }
  return compiledShieldAutomaton;
}

/**
 * Detects classical Chinese courtesy/personal name patterns (`字长生`, `字云长`, `字玄德`, `名羽`)
 * in linear O(N) time while avoiding ordinary prose (`字体`, `字符`, `名字`, `著名`).
 */
export function findCourtesyNameSpans(text: string): ProtectedSpan[] {
  const spans: ProtectedSpan[] = [];
  const len = text.length;

  for (let i = 0; i < len - 1; i++) {
    const ch = text[i]!;
    if (ch !== '字' && ch !== '名') continue;

    const prev = i > 0 ? text[i - 1]! : '';
    const next1 = text[i + 1]!;
    if (!isCjkChar(next1)) continue;

    if (ch === '字') {
      if (prev && NON_COURTESY_PRECEDING_ZI.has(prev)) continue;
      if (NON_COURTESY_ZI_FOLLOW.has(next1)) continue;

      const next2 = i + 2 < len ? text[i + 2]! : '';
      const after2 = i + 3 < len ? text[i + 3]! : '';
      const after1 = next2;

      if (isCjkChar(next2) && (!after2 || COURTESY_BOUNDARY_AFTER.has(after2))) {
        spans.push({
          start: i,
          end: i + 3,
          reason: 'courtesy-name',
          strictEnclosing: true,
        });
      } else if (!after1 || COURTESY_BOUNDARY_AFTER.has(after1)) {
        spans.push({
          start: i,
          end: i + 2,
          reason: 'courtesy-name',
          strictEnclosing: true,
        });
      }
    } else {
      // `名X` / `名XX`: require explicit biographical delimiter or punctuation before `名`
      // so ordinary phrases remain unaffected.
      if (prev && NON_COURTESY_PRECEDING_MING.has(prev)) continue;
      if (NON_COURTESY_MING_FOLLOW.has(next1)) continue;
      const validBefore =
        i === 0 ||
        prev === '，' ||
        prev === '、' ||
        prev === '（' ||
        prev === '(' ||
        prev === ' ' ||
        prev === '姓' ||
        prev === '本' ||
        prev === '原' ||
        prev === '初';
      if (!validBefore) continue;

      const next2 = i + 2 < len ? text[i + 2]! : '';
      const after2 = i + 3 < len ? text[i + 3]! : '';
      if (isCjkChar(next2) && (!after2 || COURTESY_BOUNDARY_AFTER.has(after2))) {
        spans.push({
          start: i,
          end: i + 3,
          reason: 'courtesy-name',
          strictEnclosing: true,
        });
      } else if (!next2 || COURTESY_BOUNDARY_AFTER.has(next2)) {
        spans.push({
          start: i,
          end: i + 2,
          reason: 'courtesy-name',
          strictEnclosing: true,
        });
      }
    }
  }

  return spans;
}

// Precompiled linear-safe patterns for URLs, emails, and code identifiers
const URL_PATTERN = /\b(?:https?:\/\/|www\.)[^\s<>()"'，。；：、]+/gi;
const EMAIL_PATTERN = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g;
const CODE_IDENT_PATTERN =
  /\b(?:[a-z][a-z0-9]*[A-Z][A-Za-z0-9]*|[A-Z][a-z0-9]+[A-Z][A-Za-z0-9]*|[A-Za-z0-9]+_[A-Za-z0-9_]+|[A-Za-z_][A-Za-z0-9_]*\.[A-Za-z_][A-Za-z0-9_().]*|0x[0-9a-fA-F]+|v?\d+\.\d+(?:\.\d+)*)\b/g;

function collectRegexSpans(
  text: string,
  pattern: RegExp,
  reason: ProtectedSpan['reason'],
  out: ProtectedSpan[],
): void {
  pattern.lastIndex = 0;
  let m: RegExpExecArray | null;
  while ((m = pattern.exec(text)) !== null) {
    if (m[0].length === 0) {
      pattern.lastIndex++;
      continue;
    }
    out.push({
      start: m.index,
      end: m.index + m[0].length,
      reason,
      strictEnclosing: false,
    });
  }
}

/**
 * Computes all protected spans in `text` (URLs, emails, camelCase/snake_case identifiers,
 * Chinese compound shields, and classical courtesy names).
 */
export function findTextProtectedSpans(text: string): ProtectedSpan[] {
  const spans: ProtectedSpan[] = [];
  if (!text) return spans;

  collectRegexSpans(text, URL_PATTERN, 'url', spans);
  collectRegexSpans(text, EMAIL_PATTERN, 'email', spans);
  collectRegexSpans(text, CODE_IDENT_PATTERN, 'code-identifier', spans);

  if (text.length >= 2) {
    getCompoundShieldAutomaton().scan(text, (start, end) => {
      spans.push({
        start,
        end,
        reason: 'compound-shield',
        strictEnclosing: true,
      });
    });

    if (text.includes('字') || text.includes('名')) {
      spans.push(...findCourtesyNameSpans(text));
    }
  }

  return spans;
}

/**
 * Checks whether candidate span `[start, end)` is blocked by any protected span.
 * - Hard protected spans (`strictEnclosing === false`): any overlap blocks the candidate.
 * - Compound / courtesy spans (`strictEnclosing === true`): blocks candidates strictly
 *   shorter than and enclosed inside the shield span (so `水` inside `水平` and `长生` inside
 *   `字长生` are blocked, while explicit full-compound rules remain possible).
 */
export function isSpanProtected(
  start: number,
  end: number,
  protectedSpans: readonly ProtectedSpan[],
): boolean {
  const len = end - start;
  for (let i = 0; i < protectedSpans.length; i++) {
    const s = protectedSpans[i]!;
    if (s.strictEnclosing) {
      if (s.start <= start && end <= s.end && len < s.end - s.start) {
        return true;
      }
    } else {
      if (start < s.end && s.start < end) {
        return true;
      }
    }
  }
  return false;
}

/**
 * DOM element guard enforcing `code_nodes_invariant` & idempotency.
 */
export function isProtectedElement(el: Element | null): boolean {
  let cur: Element | null = el;
  while (cur) {
    if (PROTECTED_TAG_NAMES.has(cur.tagName.toUpperCase())) {
      return true;
    }
    if (
      cur.hasAttribute('data-mixread') ||
      cur.getAttribute('contenteditable') === 'true' ||
      cur.getAttribute('contenteditable') === '' ||
      cur.getAttribute('role') === 'textbox'
    ) {
      return true;
    }
    if (typeof (cur as HTMLElement).isContentEditable === 'boolean' && (cur as HTMLElement).isContentEditable) {
      return true;
    }
    cur = cur.parentElement;
  }
  return false;
}

export interface DensityPolicy {
  readonly maxHitsPerBlock: number;
  readonly minCharSpacing: number;
  /** Target ratio of words (used for English prose blocks in Mode B/C, 3%-5% at density 3). */
  readonly targetWordRatio: number;
}

export function getDensityPolicy(density: number): DensityPolicy {
  const clamped = Math.max(1, Math.min(5, Math.round(density)));
  const table: Record<number, DensityPolicy> = {
    1: { maxHitsPerBlock: 2, minCharSpacing: 28, targetWordRatio: 0.025 },
    2: { maxHitsPerBlock: 3, minCharSpacing: 20, targetWordRatio: 0.035 },
    3: { maxHitsPerBlock: 5, minCharSpacing: 14, targetWordRatio: 0.045 },
    4: { maxHitsPerBlock: 7, minCharSpacing: 10, targetWordRatio: 0.06 },
    5: { maxHitsPerBlock: 10, minCharSpacing: 6, targetWordRatio: 0.08 },
  };
  return table[clamped]!;
}

/**
 * Generates common English inflection forms for fast O(1) dictionary/trie lookup
 * without runtime stemming regex loops.
 */
function buildInflectionVariants(lemma: string): string[] {
  const lower = lemma.toLowerCase().trim();
  const variants = new Set<string>([lower]);
  if (lower.includes(' ') || lower.includes('-')) {
    // Allow plural on last word of hyphenated/compound phrases
    variants.add(`${lower}s`);
    return [...variants];
  }
  if (lower.length < 3) return [...variants];

  // Plural / 3rd-person singular
  if (/(?:s|x|z|ch|sh)$/.test(lower)) {
    variants.add(`${lower}es`);
  } else if (/[^aeiou]y$/.test(lower)) {
    variants.add(`${lower.slice(0, -1)}ies`);
  } else {
    variants.add(`${lower}s`);
  }

  // Past / participle & progressive
  if (lower.endsWith('e') && !lower.endsWith('ee')) {
    variants.add(`${lower}d`);
    variants.add(`${lower.slice(0, -1)}ing`);
  } else if (/[^aeiou]y$/.test(lower)) {
    variants.add(`${lower.slice(0, -1)}ied`);
    variants.add(`${lower}ing`);
  } else {
    variants.add(`${lower}ed`);
    variants.add(`${lower}ing`);
  }

  return [...variants];
}

function isAsciiWordChar(code: number): boolean {
  return (
    (code >= 65 && code <= 90) ||
    (code >= 97 && code <= 122) ||
    (code >= 48 && code <= 57) ||
    code === 95
  );
}

export interface ScanOptions {
  readonly density?: number;
  /** Override maximum hits for this text node / block. */
  readonly maxHits?: number;
  /** Optional set of word IDs already used in the current paragraph/page cooldown window. */
  readonly seenWordIds?: Set<string>;
}

/**
 * Dual-language O(N) sparse matcher for Mode A (Chinese -> Target) and Mode B/C (English Keep).
 *
 * Guarantees Lean 4 `MatcherSafety.lean` invariants:
 * - `selected_disjoint_and_sorted`: output hits are strictly non-overlapping & ascending
 * - `selected_never_intersects_protected`: zero intersections with protected/shielded spans
 * - `selected_respects_cap`: respects block cap, minimum spacing, and per-word dedup
 */
export class SparseMatcher {
  private readonly zhAutomaton = new AhoCorasickAutomaton<WordEntry>();
  private readonly enSingleMap = new Map<string, WordEntry>();
  private readonly enMultiTrie = new AhoCorasickAutomaton<WordEntry>();
  private hasMultiWordEn = false;

  constructor(entries: readonly WordEntry[]) {
    for (const entry of entries) {
      if (entry.source) {
        this.zhAutomaton.addPattern(entry.source, entry);
      }
      if (entry.sourceAliases) {
        for (const alias of entry.sourceAliases) {
          if (alias) this.zhAutomaton.addPattern(alias, entry);
        }
      }

      const target = entry.target.trim();
      if (target) {
        const variants = buildInflectionVariants(target);
        if (target.includes(' ') || target.includes('-')) {
          this.hasMultiWordEn = true;
          for (const v of variants) {
            this.enMultiTrie.addPattern(v, entry);
          }
        } else {
          for (const v of variants) {
            if (!this.enSingleMap.has(v)) {
              this.enSingleMap.set(v, entry);
            }
          }
        }
      }
    }
    this.zhAutomaton.compile();
    if (this.hasMultiWordEn) {
      this.enMultiTrie.compile();
    }
  }

  /**
   * Mode A: O(N) Chinese scan with compound/courtesy/URL/code shields + sparse selection.
   */
  matchChinese(text: string, options: ScanOptions = {}): MatchHit[] {
    if (!text || text.length < 2) return [];
    const protectedSpans = findTextProtectedSpans(text);
    const candidates: MatchHit[] = [];

    this.zhAutomaton.scan(text, (start, end, entry) => {
      if (isSpanProtected(start, end, protectedSpans)) return;
      candidates.push({
        start,
        end,
        matchedText: text.slice(start, end),
        entry,
      });
    });

    if (candidates.length === 0) return [];
    const policy = getDensityPolicy(options.density ?? 3);
    const cap = options.maxHits ?? policy.maxHitsPerBlock;
    return selectSparseHits(candidates, cap, policy.minCharSpacing, options.seenWordIds);
  }

  /**
   * Mode B / C: O(N) English word-boundary scan avoiding camelCase/snake_case/URLs,
   * preserving 3%-5% sparse target vocabulary.
   */
  matchEnglish(text: string, options: ScanOptions = {}): MatchHit[] {
    if (!text || text.length < 3) return [];
    const protectedSpans = findTextProtectedSpans(text);
    const candidates: MatchHit[] = [];

    // 1. O(N) single-word tokenizer & HashMap lookup
    let wordCount = 0;
    let i = 0;
    const len = text.length;
    while (i < len) {
      const code = text.charCodeAt(i);
      if (isAsciiWordChar(code)) {
        const start = i;
        while (i < len && isAsciiWordChar(text.charCodeAt(i))) {
          i++;
        }
        const end = i;
        wordCount++;
        // Ignore tokens directly attached to hyphens so multi-word trie handles them cleanly
        const prevCh = start > 0 ? text[start - 1] : '';
        const nextCh = end < len ? text[end] : '';
        if (prevCh === '-' || nextCh === '-') {
          continue;
        }
        if (isSpanProtected(start, end, protectedSpans)) continue;

        const raw = text.slice(start, end);
        const entry = this.enSingleMap.get(raw.toLowerCase());
        if (entry) {
          candidates.push({ start, end, matchedText: raw, entry });
        }
      } else {
        i++;
      }
    }

    // 2. O(N) multi-word / hyphenated phrase scan (e.g. `slip-resistant`, `lead-time`)
    if (this.hasMultiWordEn) {
      const lowerText = text.toLowerCase();
      this.enMultiTrie.scan(lowerText, (start, end, entry) => {
        const prevOk = start === 0 || !isAsciiWordChar(text.charCodeAt(start - 1));
        const nextOk = end === len || !isAsciiWordChar(text.charCodeAt(end));
        if (!prevOk || !nextOk) return;
        if (isSpanProtected(start, end, protectedSpans)) return;
        candidates.push({
          start,
          end,
          matchedText: text.slice(start, end),
          entry,
        });
      });
    }

    if (candidates.length === 0) return [];

    const policy = getDensityPolicy(options.density ?? 3);
    // Keep 3%-5% of words (minimum 1 if a matching target word exists in a short sentence)
    const ratioCap = Math.max(1, Math.round(wordCount * policy.targetWordRatio));
    const cap = options.maxHits ?? Math.min(policy.maxHitsPerBlock, ratioCap);

    return selectSparseHits(candidates, cap, policy.minCharSpacing, options.seenWordIds);
  }
}

/**
 * Deterministic greedy longest-first, non-overlapping, spacing-aware selector.
 * Output is guaranteed strictly sorted by `start` and disjoint (`prev.end <= next.start`).
 */
export function selectSparseHits(
  candidates: readonly MatchHit[],
  maxHits: number,
  minCharSpacing: number,
  seenWordIds?: Set<string>,
): MatchHit[] {
  if (candidates.length === 0 || maxHits <= 0) return [];

  // Prefer longer matches first, then higher lexical tier (more valuable vocabulary), then earliest offset
  const ordered = [...candidates].sort((a, b) => {
    const lenDiff = (b.end - b.start) - (a.end - a.start);
    if (lenDiff !== 0) return lenDiff;
    const tierDiff = b.entry.tier - a.entry.tier;
    if (tierDiff !== 0) return tierDiff;
    return a.start - b.start;
  });

  const selected: MatchHit[] = [];
  const localSeen = new Set<string>();

  for (const cand of ordered) {
    if (selected.length >= maxHits) break;
    if (localSeen.has(cand.entry.id)) continue;
    if (seenWordIds?.has(cand.entry.id)) continue;

    let conflicts = false;
    for (let i = 0; i < selected.length; i++) {
      const existing = selected[i]!;
      // Check overlap or violation of minimum character spacing
      if (
        cand.start < existing.end + minCharSpacing &&
        existing.start < cand.end + minCharSpacing
      ) {
        conflicts = true;
        break;
      }
    }
    if (conflicts) continue;

    selected.push(cand);
    localSeen.add(cand.entry.id);
    seenWordIds?.add(cand.entry.id);
  }

  selected.sort((a, b) => a.start - b.start);
  return selected;
}
