import Foundation

/// Supported Yes/No + Pseudoword vocabulary assessment lengths.
public enum VocabTestMode: String, CaseIterable, Identifiable, Codable, Sendable {
    case quick
    case standard

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .quick: return "快速定级"
        case .standard: return "精准测算"
        }
    }

    public var realPerTier: Int {
        switch self {
        case .quick: return 5
        case .standard: return 10
        }
    }

    public var fakeCount: Int {
        switch self {
        case .quick: return 6
        case .standard: return 15
        }
    }

    public var estimatedMinutesText: String {
        switch self {
        case .quick: return "约 1 分钟"
        case .standard: return "约 2.5 分钟"
        }
    }

    public var totalCount: Int {
        realPerTier * 6 + fakeCount
    }
}

/// CEFR proficiency grades mapped from estimated vocabulary size.
public enum CefrGrade: String, CaseIterable, Identifiable, Codable, Sendable {
    case a1 = "A1"
    case a2 = "A2"
    case b1 = "B1"
    case b2 = "B2"
    case c1 = "C1"
    case c2 = "C2"

    public var id: String { rawValue }
    public var code: String { rawValue }

    public var zhLabel: String {
        switch self {
        case .a1: return "入门基础"
        case .a2: return "日常初级"
        case .b1: return "独立进阶"
        case .b2: return "流利中高级"
        case .c1: return "高阶熟练"
        case .c2: return "母语级精通"
        }
    }

    public var summary: String {
        switch self {
        case .a1: return "掌握最高频生活基础词，建议从 G1 起步稳步积累。"
        case .a2: return "能识别常见日常与基础叙事词汇，适合衔接初中至高中核心词。"
        case .b1: return "具备基本阅读与日常表达词汇，可向高中与四级高频词拓展。"
        case .b2: return "接近四六级核心词汇水平，可顺畅阅读大众读物与新闻文章。"
        case .c1: return "覆盖六级/考研及雅思核心词汇，适合深入原版非虚构与学术文本。"
        case .c2: return "掌握大量高阶学术与文学词汇，可无障碍驾驭复杂深度阅读。"
        }
    }
}

/// Single item presented during a vocabulary size assessment session.
public struct VocabAssessmentItem: Identifiable, Equatable, Hashable, Codable, Sendable {
    public let id: String
    public let word: String
    public let isReal: Bool
    public let tier: Int
    public let meaning: String
    public let reading: String
    public let pos: String

    public init(
        id: String,
        word: String,
        isReal: Bool,
        tier: Int,
        meaning: String = "",
        reading: String = "",
        pos: String = ""
    ) {
        self.id = id
        self.word = word
        self.isReal = isReal
        self.tier = isReal ? min(6, max(1, tier)) : 0
        self.meaning = meaning
        self.reading = reading
        self.pos = pos
    }
}

/// Per-tier mastery breakdown before and after High-Threshold guess correction.
public struct TierMasteryStat: Identifiable, Equatable, Hashable, Codable, Sendable {
    public var id: Int { tier }
    public let tier: Int
    public let tierLabel: String
    public let rawHitRate: Double
    public let correctedRate: Double
    public let knownCount: Int
    public let totalCount: Int

    public init(
        tier: Int,
        tierLabel: String,
        rawHitRate: Double,
        correctedRate: Double,
        knownCount: Int,
        totalCount: Int
    ) {
        self.tier = tier
        self.tierLabel = tierLabel
        self.rawHitRate = rawHitRate
        self.correctedRate = correctedRate
        self.knownCount = knownCount
        self.totalCount = totalCount
    }
}

/// Complete scored output of a Yes/No + Pseudoword vocabulary size assessment.
public struct VocabAssessmentResult: Equatable, Hashable, Codable, Sendable {
    public let mode: VocabTestMode
    public let estimatedVocabSize: Int
    public let marginOfError: Int
    public let cefrGrade: CefrGrade
    public let isReliable: Bool
    public let falseAlarmCount: Int
    public let fakeTotalCount: Int
    public let falseAlarmRate: Double
    public let frontierTier: Int
    public let tierStats: [TierMasteryStat]
    public let recommendedFloorTier: Int
    public let recommendedCeilingTier: Int
    public let unknownRealWords: [VocabAssessmentItem]
    public let reliabilityNote: String

    public init(
        mode: VocabTestMode,
        estimatedVocabSize: Int,
        marginOfError: Int,
        cefrGrade: CefrGrade,
        isReliable: Bool,
        falseAlarmCount: Int,
        fakeTotalCount: Int,
        falseAlarmRate: Double,
        frontierTier: Int,
        tierStats: [TierMasteryStat],
        recommendedFloorTier: Int,
        recommendedCeilingTier: Int,
        unknownRealWords: [VocabAssessmentItem],
        reliabilityNote: String
    ) {
        self.mode = mode
        self.estimatedVocabSize = estimatedVocabSize
        self.marginOfError = marginOfError
        self.cefrGrade = cefrGrade
        self.isReliable = isReliable
        self.falseAlarmCount = falseAlarmCount
        self.fakeTotalCount = fakeTotalCount
        self.falseAlarmRate = falseAlarmRate
        self.frontierTier = frontierTier
        self.tierStats = tierStats
        self.recommendedFloorTier = recommendedFloorTier
        self.recommendedCeilingTier = recommendedCeilingTier
        self.unknownRealWords = unknownRealWords
        self.reliabilityNote = reliabilityNote
    }
}

/// Psychometric Yes/No + Pseudoword Guess-Correction vocabulary size assessment engine.
///
/// Mirrors `formal/MixReadSpec/MixReadSpec/VocabAssessment.lean` and
/// `core-mixread/.../VocabSizeAssessmentEngine.kt`:
/// 1. `guess_corrected_rate_bounded`: `correctedRate = max(0, (h - fa) / (1 - fa))` clamped to `[0, 1]`.
/// 2. `high_false_alarm_invalidates`: false-alarm rate `>= 0.40` (including `> 0.50`) strictly
///    invalidates reliability and falls back to the full `[1...6]` window.
/// 3. `estimate_bounded_by_corpus`: total estimated vocabulary size is strictly bounded in `0...20_000`.
/// 4. `recommended_window_valid`: recommended `[floorTier...ceilingTier]` strictly satisfies
///    `1 <= floorTier <= ceilingTier <= 6`.
public enum VocabSizeAssessmentEngine {
    /// Canonical 6-band frequency weights (`G1...G6`, sum = `20_000`).
    public static let bandWeights: [Int] = [1_000, 1_500, 2_000, 3_000, 5_000, 7_500]
    public static let maxEstimatedVocabSize: Int = 20_000
    public static let masteryThreshold: Double = 0.80
    public static let frontierThreshold: Double = 0.50
    /// False-alarm cutoff: `fa >= 0.40` invalidates reliability (strictly stronger than `fa > 0.50`).
    public static let maxReliableFalseAlarmRate: Double = 0.40

    private static let realItemsByTier: [Int: [VocabAssessmentItem]] = {
        Dictionary(grouping: VocabAssessmentBank.realItems, by: \.tier)
    }()

    private struct SeededRandomGenerator: RandomNumberGenerator {
        private var state: UInt64

        init(seed: UInt64) {
            self.state = seed == 0 ? 0x9E37_79B9_7F4A_7C15 : seed
        }

        mutating func next() -> UInt64 {
            state &+= 0x9E37_79B9_7F4A_7C15
            var z = state
            z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
            z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
            return z ^ (z >> 31)
        }
    }

    private struct KeyedItem {
        let originalIndex: Int
        let sortKey: Double
        let item: VocabAssessmentItem
    }

    /// Builds a deterministic assessment session for `mode` using `seed`.
    ///
    /// - Samples `mode.realPerTier` distinct real headwords per tier `G1...G6`
    ///   plus `mode.fakeCount` distinct pseudowords.
    /// - Gently progresses from easier tiers toward harder tiers with bounded adjacent-tier mixing.
    /// - Guarantees index `0` is always a real `G1` word and no two pseudowords appear back-to-back.
    public static func buildSession(
        mode: VocabTestMode,
        seed: UInt64 = UInt64(max(Int64(0), Int64(Date().timeIntervalSince1970 * 1000.0)))
    ) -> [VocabAssessmentItem] {
        var rng = SeededRandomGenerator(seed: seed)

        var realSequence: [VocabAssessmentItem] = []
        realSequence.reserveCapacity(mode.realPerTier * 6)
        for tier in 1...6 {
            let pool = realItemsByTier[tier] ?? []
            let picked = Array(pool.shuffled(using: &rng).prefix(mode.realPerTier))
            realSequence.append(contentsOf: picked)
        }

        let jitterSpan = Double(mode.realPerTier) * 0.75
        let keyed: [KeyedItem] = realSequence.enumerated().map { idx, item in
            let jitter = Double.random(in: 0.0..<1.0, using: &rng) * jitterSpan
            return KeyedItem(
                originalIndex: idx,
                sortKey: Double(idx) + jitter,
                item: item
            )
        }
        let orderedReal = keyed
            .sorted { lhs, rhs in
                if lhs.sortKey != rhs.sortKey { return lhs.sortKey < rhs.sortKey }
                return lhs.originalIndex < rhs.originalIndex
            }
            .map(\.item)

        let selectedFakes = Array(VocabAssessmentBank.pseudowords.shuffled(using: &rng).prefix(mode.fakeCount))
        guard !selectedFakes.isEmpty else { return orderedReal }

        let totalReal = orderedReal.count
        let fakeCount = selectedFakes.count
        let baseRealPerBlock = totalReal / fakeCount
        let extraRealBlocks = totalReal % fakeCount

        var session: [VocabAssessmentItem] = []
        session.reserveCapacity(totalReal + fakeCount)
        var realCursor = 0
        for block in 0..<fakeCount {
            let blockRealCount = baseRealPerBlock + (block < extraRealBlocks ? 1 : 0)
            let blockEnd = min(totalReal, realCursor + blockRealCount)
            let blockSlice = Array(orderedReal[realCursor..<blockEnd])
            realCursor = blockEnd

            // Choosing insertPos in 1...blockSlice.count ensures index 0 of every block is real,
            // making back-to-back pseudowords structurally impossible.
            let insertPos = blockSlice.isEmpty ? 0 : Int.random(in: 1...blockSlice.count, using: &rng)
            if insertPos > 0 {
                session.append(contentsOf: blockSlice[0..<insertPos])
            }
            session.append(selectedFakes[block])
            if insertPos < blockSlice.count {
                session.append(contentsOf: blockSlice[insertPos..<blockSlice.count])
            }
        }
        if realCursor < totalReal {
            session.append(contentsOf: orderedReal[realCursor..<totalReal])
        }
        return session
    }

    /// Psychometric reliability check: invalidates whenever `fakeTotalCount > 0` and
    /// `falseAlarmRate >= 0.40` (exact rational check `5 * falseAlarmCount < 2 * fakeTotalCount`),
    /// which strictly satisfies `VocabAssessment.lean`'s `high_false_alarm_invalidates`.
    public static func isReliable(falseAlarmCount: Int, fakeTotalCount: Int) -> Bool {
        guard fakeTotalCount > 0 else { return true }
        let safeFalseAlarms = max(0, falseAlarmCount)
        return safeFalseAlarms * 5 < fakeTotalCount * 2
    }

    /// High-Threshold (Abbott) guess-correction rate in `[0.0, 1.0]`:
    /// `correctedRate = max(0, (h - fa) / (1 - fa))`.
    public static func guessCorrectedRate(rawHitRate: Double, falseAlarmRate: Double) -> Double {
        guard rawHitRate.isFinite, falseAlarmRate.isFinite else { return 0.0 }
        let h = min(1.0, max(0.0, rawHitRate))
        let fa = min(1.0, max(0.0, falseAlarmRate))
        if h <= fa || fa >= 1.0 {
            return 0.0
        }
        return min(1.0, max(0.0, (h - fa) / (1.0 - fa)))
    }

    /// Exact integer-scaled permille counterpart matching `VocabAssessment.lean`'s `guessCorrectedRate`.
    public static func guessCorrectedRatePermille(hitRatePermille: Int, fakeRatePermille: Int) -> Int {
        let h = max(0, hitRatePermille)
        let f = max(0, fakeRatePermille)
        if h <= f || f >= 1000 {
            return 0
        }
        return min(1000, ((h - f) * 1000) / (1000 - f))
    }

    /// Exact integer-scaled corpus estimate matching `VocabAssessment.lean`'s `estimateVocab` (`<= 20_000`).
    public static func estimateVocabPermille(bandRatesPermille: [Int]) -> Int {
        var total = 0
        for (weight, rate) in zip(bandWeights, bandRatesPermille) {
            let clamped = min(1000, max(0, rate))
            total += (weight * clamped) / 1000
        }
        return min(maxEstimatedVocabSize, total)
    }

    /// Recommended reading window `(floorTier, ceilingTier)` strictly bounded in `1...6`,
    /// matching `VocabAssessment.lean`'s `recommendWindow` and `recommended_window_valid`.
    public static func recommendWindow(
        isReliable: Bool,
        consecutiveMastered: Int
    ) -> (floorTier: Int, ceilingTier: Int) {
        guard isReliable else {
            return (1, 6)
        }
        let floorTier = min(5, max(1, max(0, consecutiveMastered) + 1))
        let ceilingTier = min(6, floorTier + 2)
        return (floorTier, ceilingTier)
    }

    /// Maps an estimated vocabulary size to its canonical CEFR grade.
    public static func cefrGrade(for estimatedVocabSize: Int) -> CefrGrade {
        switch estimatedVocabSize {
        case ..<1_500: return .a1
        case ..<3_000: return .a2
        case ..<5_000: return .b1
        case ..<8_500: return .b2
        case ..<13_500: return .c1
        default: return .c2
        }
    }

    /// Evaluates a completed (or partial) assessment session with High-Threshold guess correction.
    public static func evaluate(
        mode: VocabTestMode,
        items: [VocabAssessmentItem],
        answers: [String: Bool]
    ) -> VocabAssessmentResult {
        let fakeItems = items.filter { !$0.isReal }
        let fakeTotalCount = fakeItems.count
        let falseAlarmCount = fakeItems.filter { answers[$0.id] == true }.count
        let falseAlarmRate = fakeTotalCount == 0
            ? 0.0
            : Double(falseAlarmCount) / Double(fakeTotalCount)
        let reliable = isReliable(falseAlarmCount: falseAlarmCount, fakeTotalCount: fakeTotalCount)

        let tierStats: [TierMasteryStat] = (1...6).map { tier in
            let tierItems = items.filter { $0.isReal && $0.tier == tier }
            let totalCount = tierItems.count
            let knownCount = tierItems.filter { answers[$0.id] == true }.count
            let rawHitRate = totalCount == 0
                ? 0.0
                : Double(knownCount) / Double(totalCount)
            let correctedRate = guessCorrectedRate(rawHitRate: rawHitRate, falseAlarmRate: falseAlarmRate)
            return TierMasteryStat(
                tier: tier,
                tierLabel: tierShortLabel(tier),
                rawHitRate: rawHitRate,
                correctedRate: correctedRate,
                knownCount: knownCount,
                totalCount: totalCount
            )
        }

        let rawEstimate = zip(bandWeights, tierStats).reduce(0.0) { partial, pair in
            partial + Double(pair.0) * pair.1.correctedRate
        }
        let estimatedVocabSize = min(maxEstimatedVocabSize, max(0, Int(rawEstimate.rounded())))

        let baseMargin = (mode == .quick) ? 900 : 500
        let marginOfError: Int
        if falseAlarmCount == 0 || fakeTotalCount == 0 {
            marginOfError = baseMargin
        } else {
            marginOfError = baseMargin + Int((Double(baseMargin) * falseAlarmRate * 0.8).rounded())
        }

        let frontierTier = tierStats.last(where: { $0.correctedRate >= frontierThreshold })?.tier ?? 0
        let grade = cefrGrade(for: estimatedVocabSize)

        var consecutiveMastered = 0
        for stat in tierStats {
            if stat.correctedRate >= masteryThreshold {
                consecutiveMastered += 1
            } else {
                break
            }
        }
        let window = recommendWindow(isReliable: reliable, consecutiveMastered: consecutiveMastered)

        let unknownRealWords = items
            .filter { $0.isReal && answers[$0.id] != true }
            .sorted { lhs, rhs in
                if lhs.tier != rhs.tier { return lhs.tier < rhs.tier }
                return lhs.word < rhs.word
            }

        let reliabilityNote = buildReliabilityNote(
            isReliable: reliable,
            falseAlarmCount: falseAlarmCount,
            fakeTotalCount: fakeTotalCount,
            falseAlarmRate: falseAlarmRate
        )

        return VocabAssessmentResult(
            mode: mode,
            estimatedVocabSize: estimatedVocabSize,
            marginOfError: marginOfError,
            cefrGrade: grade,
            isReliable: reliable,
            falseAlarmCount: falseAlarmCount,
            fakeTotalCount: fakeTotalCount,
            falseAlarmRate: falseAlarmRate,
            frontierTier: frontierTier,
            tierStats: tierStats,
            recommendedFloorTier: window.floorTier,
            recommendedCeilingTier: window.ceilingTier,
            unknownRealWords: unknownRealWords,
            reliabilityNote: reliabilityNote
        )
    }

    private static func tierShortLabel(_ tier: Int) -> String {
        switch tier {
        case 1: return "G1 基础"
        case 2: return "G2 初中"
        case 3: return "G3 高中"
        case 4: return "G4 四级"
        case 5: return "G5 六级/考研"
        default: return "G6 进阶/专业"
        }
    }

    private static func buildReliabilityNote(
        isReliable: Bool,
        falseAlarmCount: Int,
        fakeTotalCount: Int,
        falseAlarmRate: Double
    ) -> String {
        if fakeTotalCount == 0 {
            return "未包含伪词校准题，结果按原始命中率估算。"
        }
        if falseAlarmCount == 0 {
            return "伪词零误选（0/\(fakeTotalCount)），作答严谨，评估结果可信度高。"
        }
        let percent = Int((falseAlarmRate * 100.0).rounded())
        if isReliable {
            return "伪词误选 \(falseAlarmCount)/\(fakeTotalCount)（\(percent)%），已自动应用猜词校正扣除高估偏差。"
        }
        return "伪词误选率达 \(percent)%（\(falseAlarmCount)/\(fakeTotalCount)，超过 40% 阈值），当前测算可信度不足；建议仅对确定认识的词选择「认识」后重测，阅读推荐已保持完整区间 G1–G6。"
    }
}
