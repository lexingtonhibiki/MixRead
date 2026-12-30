import Foundation

// MARK: - Formal TextSpan & Greedy Selector (MatcherSafety.lean)

/// Half-open character-offset span `[start, stop)` with invariant `start < stop`.
/// Mirrors `formal/MixReadSpec/MixReadSpec/MatcherSafety.lean`'s `TextSpan`.
public struct TextSpan: Equatable, Hashable, Codable, Sendable {
    public let start: Int
    public let stop: Int

    public init?(start: Int, stop: Int) {
        guard start >= 0, start < stop else { return nil }
        self.start = start
        self.stop = stop
    }

    /// Unchecked initializer for internal sites where `0 <= start < stop` is already guaranteed.
    internal init(uncheckedStart: Int, stop: Int) {
        self.start = uncheckedStart
        self.stop = stop
    }

    public var length: Int { stop - start }

    /// Exact formal overlap predicate: `a.start < b.stop && b.start < a.stop`.
    public func overlaps(_ other: TextSpan) -> Bool {
        start < other.stop && other.start < stop
    }

    /// Returns `true` iff `self` is strictly shorter than and enclosed by `outer`.
    public func isStrictlyInside(_ outer: TextSpan) -> Bool {
        outer.start <= start && stop <= outer.stop && length < outer.length
    }
}

/// Reason a span is shielded from inline word replacement.
public enum ProtectedSpanReason: String, Codable, Sendable {
    case codeOrMarkup
    case urlOrEmail
    case identifier
    case chineseCompound
    case courtesyName
    case custom
}

/// A protected range in source text.
/// - Hard spans (`strictSubmatchOnly == false`): forbid ANY overlapping replacement.
/// - Compound spans (`strictSubmatchOnly == true`): forbid strictly shorter sub-matches inside the compound
///   (e.g. `水` inside `水平` or `口` inside `说不出口`), while allowing an explicit whole-phrase rule.
public struct ProtectedSpan: Equatable, Hashable, Sendable {
    public let span: TextSpan
    public let reason: ProtectedSpanReason
    public let strictSubmatchOnly: Bool

    public init(span: TextSpan, reason: ProtectedSpanReason, strictSubmatchOnly: Bool = false) {
        self.span = span
        self.reason = reason
        self.strictSubmatchOnly = strictSubmatchOnly
    }

    public func blocks(_ candidate: TextSpan) -> Bool {
        if strictSubmatchOnly {
            return candidate.isStrictlyInside(span)
        }
        return candidate.overlaps(span)
    }
}

// MARK: - Lexicon Rule & Match Output

/// Normalized lexicon entry consumed by `SparseMatcher` and the SwiftUI views.
public struct LexiconRule: Identifiable, Equatable, Hashable, Codable, Sendable {
    public let id: String
    public let source: String
    public let target: String
    public let ipaUs: String
    public let ipaUk: String?
    public let meaning: String
    public let pos: String
    public let tier: LexicalTier
    public let packId: String
    public let sampleSentence: String

    public init(
        id: String,
        source: String,
        target: String,
        ipaUs: String,
        ipaUk: String? = nil,
        meaning: String,
        pos: String = "n.",
        tier: LexicalTier = .tier2,
        packId: String = "core-zh-en",
        sampleSentence: String = ""
    ) {
        self.id = id
        self.source = source
        self.target = target
        self.ipaUs = ipaUs
        self.ipaUk = ipaUk
        self.meaning = meaning
        self.pos = pos
        self.tier = tier
        self.packId = packId
        self.sampleSentence = sampleSentence
    }
}

/// Selected, verified non-overlapping replacement span produced by `SparseMatcher`.
public struct SparseMatch: Identifiable, Equatable, Hashable, Sendable {
    public var id: String { "\(rule.id)@\(span.start)-\(span.stop)" }
    public let span: TextSpan
    public let rule: LexiconRule

    public init(span: TextSpan, rule: LexiconRule) {
        self.span = span
        self.rule = rule
    }
}

// MARK: - Chinese Compound, Courtesy-Name & Code Shield

/// O(N) shield combining:
/// 1. High-frequency Chinese compounds & idioms (`水平`, `出口`, `出手`, `出面`, `长生不老`, `说不出口`, etc.)
/// 2. Classical Chinese courtesy/personal name patterns (`字长生`, `字云长`, `字玄德`, `名羽`) without blocking
///    ordinary prose (`名字`, `字迹`, `著名`, etc.)
/// 3. Code blocks, inline backticks, URLs, emails, `camelCase`, and `snake_case` technical identifiers.
public enum CompoundAndCodeShield {
    /// Curated fixed-expression / compound list matching Android `MixReadCompoundShield` and Browser `matcher.ts`.
    public static let compoundPhrases: [String] = [
        // Everyday 2-char & 4-char compounds that cause split-word false positives
        "水平", "出口", "出手", "出面", "长生不老", "天长地久", "山水", "风雨",
        // Idioms and verb-complement expressions
        "说不出口", "讲不出口", "吐不出口", "开不了口", "难以出口", "脱口而出", "破口大骂",
        "口是心非", "哑口无言", "说不出话", "听不进去", "看不下去", "想不明白", "说不清楚",
        "搞不清楚", "分不清楚", "拿不定主意", "不由自主", "不可思议", "迫不及待", "情不自禁",
        "理所当然", "不知所措", "毫不在意", "毫不犹豫", "实事求是", "大惊小怪", "半信半疑",
        "一模一样", "千奇百怪", "小心翼翼", "格格不入", "一干二净", "无影无踪", "不知不觉",
        "莫名其妙", "理直气壮", "不以为然", "自言自语", "全神贯注", "目不转睛", "哭笑不得",
        "一举一动", "一举两得", "大吃一惊", "不约而同", "不由分说", "顺理成章", "名副其实",
        "一清二楚", "无济于事", "无动于衷", "无可奈何", "天翻地覆", "惊天动地", "恍然大悟",
        "不计其数", "应有尽有", "显而易见", "前所未有", "微不足道", "一目了然", "不甘示弱",
        "一如既往", "意想不到", "出乎意料", "出人意料", "千钧一发", "势不可挡", "不屈不挠",
        "同归于尽", "斩钉截铁", "心灰意冷", "欣喜若狂", "提心吊胆", "忐忑不安", "瞠目结舌",
        "面面相觑", "手足无措", "无能为力", "雪中送炭", "落井下石", "半途而废", "事半功倍",
        "水落石出", "真相大白", "一网打尽", "卷土重来", "东山再起", "孤注一掷", "破釜沉舟",
        "背水一战", "声东击西", "防不胜防", "一筹莫展", "走投无路", "绝处逢生", "死里逃生",
        "化险为夷", "转危为安", "九死一生", "千辛万苦", "日夜兼程", "马不停蹄", "全力以赴",
        "筋疲力尽", "精疲力竭", "气喘吁吁", "咬牙切齿", "怒火中烧", "暴跳如雷", "气急败坏",
        "痛不欲生", "悲痛欲绝", "泪流满面", "泣不成声", "喜出望外", "眉开眼笑", "兴高采烈",
        "得意洋洋", "受宠若惊", "垂头丧气", "魂不守舍", "心不在焉", "坐立不安", "心急如焚",
        "如坐针毡", "望眼欲穿", "拭目以待", "严阵以待", "一触即发", "刻不容缓", "迫在眉睫",
        "燃眉之急", "当务之急", "十万火急", "无话可说", "一言难尽", "一本正经", "画蛇添足",
        "实话实说", "心神不宁", "无精打采", "灰心丧气", "不言而喻", "言外之意",
    ]

    /// Ordinary non-courtesy words starting with `字` that must NOT be treated as courtesy names.
    private static let nonCourtesyZiPrefixes: Set<String> = [
        "字迹", "字体", "字母", "字典", "字帖", "字画", "字条", "字据", "字眼", "字面",
        "字义", "字数", "字号", "字样", "字句", "字里", "字符", "字节", "字库", "字谜",
        "字斟", "字正", "字形", "字音", "字头", "字根", "字辈", "字纸", "字词",
        "字写", "字很", "字太", "字不", "字都", "字也", "字的", "字是", "字在", "字有",
    ]

    /// Characters preceding `字` that indicate an ordinary compound (e.g. `名字`, `文字`, `汉字`, `数字`).
    private static let nonCourtesyZiBefore: Set<Character> = [
        "名", "文", "汉", "数", "生", "错", "别", "大", "小", "签", "打", "写", "识",
        "认", "读", "念", "查", "拼", "单", "词", "句", "千", "万", "百", "十", "一",
        "二", "三", "四", "五", "六", "七", "八", "九", "几", "多", "少", "全", "半",
        "金", "银", "黑", "白", "红", "蓝", "正", "草", "楷", "行", "隶", "篆", "印",
        "刻", "题", "落", "改", "换", "拆", "猜", "填", "咬", "嚼", "逐", "按", "以",
        "无", "有", "没", "不", "这", "那", "个", "两", "每", "某",
    ]

    /// Ordinary non-name words starting with `名` that must NOT be treated as personal names.
    private static let nonPersonalMingPrefixes: Set<String> = [
        "名字", "名称", "名单", "名声", "名誉", "名利", "名气", "名副", "名义", "名额",
        "名次", "名片", "名言", "名著", "名胜", "名医", "名师", "名将", "名门", "名人",
        "名望", "名号", "名册", "名录", "名牌", "名贵", "名产", "名校", "名企", "名列",
        "名为", "名叫", "名曰", "名唤", "名作", "名画", "名曲", "名茶", "名酒", "名山",
        "名川", "名城", "名镇", "名园", "名花", "名马", "名剑", "名士", "名家", "名流",
        "名角", "名宿", "名分", "名堂", "名目", "名色", "名状", "名实", "名节", "名教",
        "名正", "名存", "名落", "名列", "名扬", "名震", "名垂", "名满", "名噪", "名不",
    ]

    /// Characters preceding `名` that indicate an ordinary phrase (e.g. `著名`, `知名`, `姓名`, `有名`).
    private static let nonPersonalMingBefore: Set<Character> = [
        "著", "知", "有", "无", "出", "闻", "大", "小", "姓", "地", "书", "人", "店",
        "校", "排", "点", "报", "签", "命", "提", "署", "匿", "假", "真", "实", "虚",
        "本", "原", "全", "别", "化", "笔", "网", "艺", "乳", "更", "改", "重", "同",
        "齐", "成", "扬", "盛", "久", "恶", "污", "罪", "莫", "第", "一", "二", "三",
        "几", "多", "数", "百", "千", "万", "该", "此", "其", "之", "为", "以", "借",
        "冒", "盗", "慕", "久", "芳", "英", "盛", "美", "威", "声", "功", "利", "科",
    ]

    private static let compoundTrie: CharacterTrie<String> = {
        let pairs = compoundPhrases.map { (Array($0), $0) }
        return CharacterTrie(entries: pairs)
    }()

    private static let technicalPatterns: [(ProtectedSpanReason, NSRegularExpression)] = {
        let specs: [(ProtectedSpanReason, String)] = [
            (.codeOrMarkup, #"```[\s\S]*?```|`[^`\n]+`"#),
            (.urlOrEmail, #"https?://[^\s\u3000，。！？；：）】」』]+|[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}"#),
            (.identifier, #"\b[a-z][a-z0-9]*[A-Z][A-Za-z0-9]*\b|\b[A-Za-z][A-Za-z0-9]*_[A-Za-z0-9_]+\b"#),
        ]
        return specs.compactMap { reason, pattern in
            guard let regex = try? NSRegularExpression(pattern: pattern, options: []) else {
                return nil
            }
            return (reason, regex)
        }
    }()

    /// Detects all protected spans (compounds, courtesy/personal names, code/URLs/identifiers)
    /// in a single linear pass over `chars`.
    public static func detectProtectedSpans(in text: String, chars: [Character]? = nil) -> [ProtectedSpan] {
        let characters = chars ?? Array(text)
        guard !characters.isEmpty else { return [] }

        var results: [ProtectedSpan] = []

        // 1. O(N) Trie scan for Chinese compounds & idioms (`strictSubmatchOnly = true`)
        compoundTrie.scan(characters) { start, stop, _ in
            results.append(
                ProtectedSpan(
                    span: TextSpan(uncheckedStart: start, stop: stop),
                    reason: .chineseCompound,
                    strictSubmatchOnly: true
                )
            )
        }

        // 2. O(N) scan for classical Chinese courtesy/personal names (`字XX`, `名X`)
        detectCourtesyNameSpans(in: characters, into: &results)

        // 3. Technical spans (code, URLs, emails, camelCase, snake_case) mapped to Character offsets
        detectTechnicalSpans(in: text, into: &results)

        return results
    }

    private static func detectCourtesyNameSpans(
        in chars: [Character],
        into results: inout [ProtectedSpan]
    ) {
        let count = chars.count
        var i = 0
        while i < count {
            let ch = chars[i]
            if ch == "字" {
                let prevOk = (i == 0) || !nonCourtesyZiBefore.contains(chars[i - 1])
                if prevOk, i + 2 < count, isHanzi(chars[i + 1]), isHanzi(chars[i + 2]) {
                    let prefix = String([chars[i], chars[i + 1]])
                    if !nonCourtesyZiPrefixes.contains(prefix) {
                        // Guard the courtesy name characters (`字XX` or its 2-char name payload `XX`)
                        // as hard protected span so `长生` inside `字长生` is never replaced.
                        results.append(
                            ProtectedSpan(
                                span: TextSpan(uncheckedStart: i, stop: i + 3),
                                reason: .courtesyName,
                                strictSubmatchOnly: false
                            )
                        )
                        i += 3
                        continue
                    }
                }
            } else if ch == "名" {
                let prevIsBoundary = (i == 0) || isBoundaryPunctuationOrSpace(chars[i - 1])
                let prevNotExcluded = (i == 0) || !nonPersonalMingBefore.contains(chars[i - 1])
                if prevIsBoundary && prevNotExcluded, i + 1 < count, isHanzi(chars[i + 1]) {
                    let twoChar = String([chars[i], chars[i + 1]])
                    if !nonPersonalMingPrefixes.contains(twoChar) {
                        let end = (i + 2 < count && isHanzi(chars[i + 2]) && !isCommonClauseVerb(chars[i + 2]))
                            ? (i + 3)
                            : (i + 2)
                        results.append(
                            ProtectedSpan(
                                span: TextSpan(uncheckedStart: i, stop: end),
                                reason: .courtesyName,
                                strictSubmatchOnly: false
                            )
                        )
                        i = end
                        continue
                    }
                }
            }
            i += 1
        }
    }

    private static func detectTechnicalSpans(
        in text: String,
        into results: inout [ProtectedSpan]
    ) {
        let nsText = text as NSString
        let fullRange = NSRange(location: 0, length: nsText.length)
        guard fullRange.length > 0 else { return }

        // Build UTF-16 offset -> Character offset lookup only if any regex matches.
        var utf16ToCharOffset: [Int]?

        for (reason, regex) in technicalPatterns {
            let matches = regex.matches(in: text, options: [], range: fullRange)
            guard !matches.isEmpty else { continue }

            if utf16ToCharOffset == nil {
                var mapping = Array(repeating: 0, count: fullRange.length + 1)
                var charIndex = 0
                var utf16Index = 0
                for ch in text {
                    let unitCount = ch.utf16.count
                    for step in 0..<unitCount {
                        if utf16Index + step < mapping.count {
                            mapping[utf16Index + step] = charIndex
                        }
                    }
                    utf16Index += unitCount
                    charIndex += 1
                }
                if utf16Index < mapping.count {
                    mapping[utf16Index] = charIndex
                }
                utf16ToCharOffset = mapping
            }

            guard let map = utf16ToCharOffset else { continue }
            for match in matches {
                let r = match.range
                guard r.location >= 0, r.location + r.length < map.count else { continue }
                let startChar = map[r.location]
                let stopChar = map[r.location + r.length]
                if let span = TextSpan(start: startChar, stop: stopChar) {
                    results.append(
                        ProtectedSpan(
                            span: span,
                            reason: reason,
                            strictSubmatchOnly: false
                        )
                    )
                }
            }
        }
    }

    private static func isHanzi(_ ch: Character) -> Bool {
        guard let scalar = ch.unicodeScalars.first, ch.unicodeScalars.count == 1 else { return false }
        let v = scalar.value
        return (0x4E00...0x9FFF).contains(v) || (0x3400...0x4DBF).contains(v)
    }

    private static func isBoundaryPunctuationOrSpace(_ ch: Character) -> Bool {
        ch.isWhitespace || "，。！？；：、（）《》「」『』“”\"',.!?;:".contains(ch)
    }

    private static func isCommonClauseVerb(_ ch: Character) -> Bool {
        "是叫为曰唤乃在有与和及".contains(ch)
    }
}

// MARK: - Internal O(N) Prefix Trie

internal final class CharacterTrie<Value: Sendable>: @unchecked Sendable {
    private final class Node {
        var children: [Character: Node] = [:]
        var value: Value?
    }

    private let root = Node()
    private let maxKeyLength: Int

    internal init(entries: [(key: [Character], value: Value)]) {
        var longest = 0
        for (key, value) in entries where !key.isEmpty {
            var node = root
            for ch in key {
                if let next = node.children[ch] {
                    node = next
                } else {
                    let created = Node()
                    node.children[ch] = created
                    node = created
                }
            }
            if node.value == nil {
                node.value = value
            }
            if key.count > longest {
                longest = key.count
            }
        }
        self.maxKeyLength = longest
    }

    /// Scans `chars` linearly (`O(N * maxKeyLength)` where `maxKeyLength` is bounded by short words)
    /// emitting matches from every starting index (longest match first at each start).
    internal func scan(
        _ chars: [Character],
        onMatch: (_ start: Int, _ stop: Int, _ value: Value) -> Void
    ) {
        guard maxKeyLength > 0, !chars.isEmpty else { return }
        let count = chars.count
        for start in 0..<count {
            var node = root
            var pos = start
            var matchedAtStart: [(stop: Int, value: Value)] = []
            while pos < count, let next = node.children[chars[pos]] {
                node = next
                pos += 1
                if let value = node.value {
                    matchedAtStart.append((pos, value))
                }
            }
            // Emit longest match first so greedy selector prefers multi-character compounds.
            for item in matchedAtStart.reversed() {
                onMatch(start, item.stop, item.value)
            }
        }
    }
}

// MARK: - SparseMatcher

/// Configuration controlling sparse immersion density and filtering.
public struct SparseMatcherConfig: Equatable, Sendable {
    /// Minimum character gap between consecutive replaced tokens.
    public let minGap: Int
    /// Maximum number of replacements allowed per scan slice/page.
    public let cap: Int
    /// Minimum lexical tier eligible for replacement (`tier < vocabFloorTier` is muted).
    public let vocabFloorTier: LexicalTier
    /// Enabled pack identifiers (empty set means all packs allowed).
    public let enabledPackIds: Set<String>
    /// Word IDs currently dormant or user-suppressed.
    public let excludedWordIds: Set<String>

    public init(
        minGap: Int = 8,
        cap: Int = 18,
        vocabFloorTier: LexicalTier = .tier1,
        enabledPackIds: Set<String> = [],
        excludedWordIds: Set<String> = []
    ) {
        self.minGap = max(0, minGap)
        self.cap = max(0, cap)
        self.vocabFloorTier = vocabFloorTier
        self.enabledPackIds = enabledPackIds
        self.excludedWordIds = excludedWordIds
    }
}

/// Deterministic O(N) Trie + Greedy Non-Overlapping Matcher aligned 1:1 with `MatcherSafety.lean`.
public final class SparseMatcher: Sendable {
    private let trie: CharacterTrie<LexiconRule>

    public init(rules: [LexiconRule]) {
        let entries = rules
            .filter { !$0.source.isEmpty && !$0.target.isEmpty }
            .map { (Array($0.source), $0) }
        self.trie = CharacterTrie(entries: entries)
    }

    /// Formal greedy non-overlapping span selector mirroring `MatcherSafety.lean`'s `selectSpans`.
    ///
    /// Guarantees:
    /// 1. `result.count <= cap` (`selected_respects_cap`)
    /// 2. `∀ s ∈ result, ∀ p ∈ protectedSpans, !s.overlaps(p)` (`selected_never_intersects_protected`)
    /// 3. `∀ i < j, result[i].stop + minGap <= result[j].start` (`selected_disjoint_and_sorted`)
    public static func selectSpans(
        protectedSpans: [TextSpan],
        minGap: Int,
        cap: Int,
        candidates: [TextSpan]
    ) -> [TextSpan] {
        guard cap > 0, !candidates.isEmpty else { return [] }
        let safeGap = max(0, minGap)

        // Sort deterministically by ascending start, then longer span first.
        let ordered = candidates.sorted { lhs, rhs in
            if lhs.start != rhs.start { return lhs.start < rhs.start }
            return lhs.stop > rhs.stop
        }

        var selected: [TextSpan] = []
        selected.reserveCapacity(min(cap, ordered.count))

        for candidate in ordered {
            if selected.count >= cap { break }
            if protectedSpans.contains(where: { candidate.overlaps($0) }) { continue }
            if let prev = selected.last, prev.stop + safeGap > candidate.start { continue }
            selected.append(candidate)
        }
        return selected
    }

    /// Scans `text` and returns strictly sorted, disjoint, shielded sparse replacements.
    public func match(
        in text: String,
        config: SparseMatcherConfig = SparseMatcherConfig(),
        extraProtectedSpans: [ProtectedSpan] = []
    ) -> [SparseMatch] {
        guard config.cap > 0, !text.isEmpty else { return [] }
        let chars = Array(text)
        let shields = CompoundAndCodeShield.detectProtectedSpans(in: text, chars: chars) + extraProtectedSpans

        var rawCandidates: [SparseMatch] = []
        trie.scan(chars) { start, stop, rule in
            guard rule.tier >= config.vocabFloorTier else { return }
            if !config.enabledPackIds.isEmpty, !config.enabledPackIds.contains(rule.packId) {
                return
            }
            if config.excludedWordIds.contains(rule.id) { return }

            let span = TextSpan(uncheckedStart: start, stop: stop)
            if shields.contains(where: { $0.blocks(span) }) { return }
            rawCandidates.append(SparseMatch(span: span, rule: rule))
        }

        guard !rawCandidates.isEmpty else { return [] }

        // Sort by ascending start, preferring longer matches at identical start offsets.
        rawCandidates.sort { lhs, rhs in
            if lhs.span.start != rhs.span.start { return lhs.span.start < rhs.span.start }
            if lhs.span.stop != rhs.span.stop { return lhs.span.stop > rhs.span.stop }
            return lhs.rule.id < rhs.rule.id
        }

        // Greedy selection preserving exact Lean 4 disjointness, minGap, and cap invariants.
        var selected: [SparseMatch] = []
        selected.reserveCapacity(min(config.cap, rawCandidates.count))
        for candidate in rawCandidates {
            if selected.count >= config.cap { break }
            if let prev = selected.last, prev.span.stop + config.minGap > candidate.span.start {
                continue
            }
            selected.append(candidate)
        }
        return selected
    }
}
