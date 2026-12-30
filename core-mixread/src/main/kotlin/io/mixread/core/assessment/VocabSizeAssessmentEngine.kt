package io.mixread.core.assessment

import io.mixread.core.model.VocabTier
import kotlin.math.roundToInt
import kotlin.random.Random

/** Supported Yes/No + Pseudoword vocabulary assessment lengths. */
enum class VocabTestMode(
    val label: String,
    val realPerTier: Int,
    val fakeCount: Int,
    val estimatedMinutesText: String,
) {
    QUICK(
        label = "快速定级",
        realPerTier = 5,
        fakeCount = 6,
        estimatedMinutesText = "约 1 分钟",
    ),
    STANDARD(
        label = "精准测算",
        realPerTier = 10,
        fakeCount = 15,
        estimatedMinutesText = "约 2.5 分钟",
    );

    val totalCount: Int
        get() = realPerTier * VocabTier.MAX + fakeCount
}

/** CEFR proficiency grades mapped from estimated vocabulary size. */
enum class CefrGrade(
    val code: String,
    val zhLabel: String,
    val summary: String,
) {
    A1("A1", "入门基础", "掌握最高频生活基础词，建议从 G1 起步稳步积累。"),
    A2("A2", "日常初级", "能识别常见日常与基础叙事词汇，适合衔接初中至高中核心词。"),
    B1("B1", "独立进阶", "具备基本阅读与日常表达词汇，可向高中与四级高频词拓展。"),
    B2("B2", "流利中高级", "接近四六级核心词汇水平，可顺畅阅读大众读物与新闻文章。"),
    C1("C1", "高阶熟练", "覆盖六级/考研及雅思核心词汇，适合深入原版非虚构与学术文本。"),
    C2("C2", "母语级精通", "掌握大量高阶学术与文学词汇，可无障碍驾驭复杂深度阅读。"),
}

/** Single item presented during a vocabulary size assessment session. */
data class VocabAssessmentItem(
    val id: String,
    val word: String,
    val isReal: Boolean,
    val tier: Int,
    val meaning: String = "",
    val reading: String = "",
    val pos: String = "",
) {
    init {
        require(id.isNotBlank()) { "VocabAssessmentItem id must not be blank" }
        require(word.isNotBlank()) { "VocabAssessmentItem word must not be blank" }
        require(tier in 0..VocabTier.MAX) {
            "VocabAssessmentItem tier must be in 0..${VocabTier.MAX} (got $tier for $id)"
        }
        require(!isReal || tier in VocabTier.MIN..VocabTier.MAX) {
            "Real VocabAssessmentItem tier must be in ${VocabTier.MIN}..${VocabTier.MAX} (got $tier for $id)"
        }
    }
}

/** Per-tier mastery breakdown before and after High-Threshold guess correction. */
data class TierMasteryStat(
    val tier: Int,
    val tierLabel: String,
    val rawHitRate: Double,
    val correctedRate: Double,
    val knownCount: Int,
    val totalCount: Int,
)

/** Complete scored output of a Yes/No + Pseudoword vocabulary size assessment. */
data class VocabAssessmentResult(
    val mode: VocabTestMode,
    val estimatedVocabSize: Int,
    val marginOfError: Int,
    val cefrGrade: CefrGrade,
    val isReliable: Boolean,
    val falseAlarmCount: Int,
    val fakeTotalCount: Int,
    val falseAlarmRate: Double,
    val frontierTier: Int,
    val tierStats: List<TierMasteryStat>,
    val recommendedFloorTier: Int,
    val recommendedCeilingTier: Int,
    val unknownRealWords: List<VocabAssessmentItem>,
    val reliabilityNote: String,
)

/**
 * Psychometric Yes/No + Pseudoword Guess-Correction vocabulary size assessment engine.
 *
 * Scoring formulas, corpus band weights, reliability cutoff, and adaptive reading
 * window bounds match the machine-checked specification in
 * `formal/MixReadSpec/MixReadSpec/VocabAssessment.lean` 1:1.
 */
object VocabSizeAssessmentEngine {

    /** Canonical 6-band frequency weights (`G1..G6`, sum = `20_000`). */
    val BAND_WEIGHTS: IntArray = intArrayOf(1_000, 1_500, 2_000, 3_000, 5_000, 7_500)

    const val MAX_ESTIMATED_VOCAB_SIZE: Int = 20_000
    const val MASTERY_THRESHOLD: Double = 0.80
    const val FRONTIER_THRESHOLD: Double = 0.50

    private val realItemsByTier: Map<Int, List<VocabAssessmentItem>> by lazy {
        VocabAssessmentBank.realItems.groupBy { it.tier }
    }

    private data class KeyedItem(
        val originalIndex: Int,
        val sortKey: Double,
        val item: VocabAssessmentItem,
    )

    /**
     * Builds a deterministic assessment session for [mode] using [seed].
     *
     * - Samples [VocabTestMode.realPerTier] distinct real headwords per tier `G1..G6`
     *   plus [VocabTestMode.fakeCount] distinct pseudowords.
     * - Gently progresses from easier tiers toward harder tiers with bounded
     *   adjacent-tier mixing so no word jumps two tiers ahead or behind.
     * - Distributes pseudowords evenly across equal session segments while guaranteeing
     *   index `0` is always a real `G1` word and no two pseudowords ever appear
     *   back-to-back.
     */
    fun buildSession(
        mode: VocabTestMode,
        seed: Long = System.currentTimeMillis(),
    ): List<VocabAssessmentItem> {
        val rng = Random(seed)

        val realSequence = ArrayList<VocabAssessmentItem>(mode.realPerTier * VocabTier.MAX)
        for (tier in VocabTier.MIN..VocabTier.MAX) {
            val pool = realItemsByTier[tier].orEmpty()
            require(pool.size >= mode.realPerTier) {
                "Insufficient bank items for tier G$tier: need ${mode.realPerTier}, have ${pool.size}"
            }
            realSequence.addAll(pool.shuffled(rng).take(mode.realPerTier))
        }

        // Light adjacent-tier shuffle: jitter span < realPerTier guarantees item 0 stays G1
        // and tier t only mixes with adjacent tiers t-1 / t+1.
        val jitterSpan = mode.realPerTier * 0.75
        val orderedReal = realSequence
            .mapIndexed { idx, item ->
                KeyedItem(
                    originalIndex = idx,
                    sortKey = idx.toDouble() + rng.nextDouble() * jitterSpan,
                    item = item,
                )
            }
            .sortedWith(compareBy<KeyedItem> { it.sortKey }.thenBy { it.originalIndex })
            .map { it.item }

        val fakePool = VocabAssessmentBank.pseudowords
        require(fakePool.size >= mode.fakeCount) {
            "Insufficient pseudowords in bank: need ${mode.fakeCount}, have ${fakePool.size}"
        }
        val selectedFakes = fakePool.shuffled(rng).take(mode.fakeCount)
        if (selectedFakes.isEmpty()) return orderedReal

        val totalReal = orderedReal.size
        val fakeCount = selectedFakes.size
        val baseRealPerBlock = totalReal / fakeCount
        val extraRealBlocks = totalReal % fakeCount

        val session = ArrayList<VocabAssessmentItem>(totalReal + fakeCount)
        var realCursor = 0
        for (block in 0 until fakeCount) {
            val blockRealCount = baseRealPerBlock + if (block < extraRealBlocks) 1 else 0
            val blockSlice = orderedReal.subList(realCursor, realCursor + blockRealCount)
            realCursor += blockRealCount

            // Choosing insertPos in 1..blockRealCount guarantees index 0 of every block is
            // a real word, which makes back-to-back pseudowords structurally impossible.
            val insertPos = if (blockRealCount >= 1) rng.nextInt(1, blockRealCount + 1) else 0
            for (i in 0 until insertPos) {
                session.add(blockSlice[i])
            }
            session.add(selectedFakes[block])
            for (i in insertPos until blockRealCount) {
                session.add(blockSlice[i])
            }
        }
        while (realCursor < totalReal) {
            session.add(orderedReal[realCursor++])
        }
        return session
    }

    /**
     * Evaluates a completed (or partial) assessment session with High-Threshold (Abbott)
     * guessing correction matching `VocabAssessment.lean`.
     */
    fun evaluate(
        mode: VocabTestMode,
        items: List<VocabAssessmentItem>,
        answers: Map<String, Boolean>,
    ): VocabAssessmentResult {
        val fakeItems = items.filter { !it.isReal }
        val fakeTotalCount = fakeItems.size
        val falseAlarmCount = fakeItems.count { answers[it.id] == true }
        val falseAlarmRate = if (fakeTotalCount == 0) {
            0.0
        } else {
            falseAlarmCount.toDouble() / fakeTotalCount.toDouble()
        }
        val isReliable = fakeTotalCount == 0 || falseAlarmCount * 2 <= fakeTotalCount

        val tierStats = (VocabTier.MIN..VocabTier.MAX).map { tier ->
            val tierItems = items.filter { it.isReal && it.tier == tier }
            val totalCount = tierItems.size
            val knownCount = tierItems.count { answers[it.id] == true }
            val rawHitRate = if (totalCount == 0) {
                0.0
            } else {
                knownCount.toDouble() / totalCount.toDouble()
            }
            val correctedRate = guessCorrectedRate(rawHitRate, falseAlarmRate)
            TierMasteryStat(
                tier = tier,
                tierLabel = VocabTier.shortLabelZh(tier),
                rawHitRate = rawHitRate,
                correctedRate = correctedRate,
                knownCount = knownCount,
                totalCount = totalCount,
            )
        }

        val estimatedVocabSize = tierStats.withIndex()
            .sumOf { (index, stat) -> BAND_WEIGHTS[index] * stat.correctedRate }
            .roundToInt()
            .coerceIn(0, MAX_ESTIMATED_VOCAB_SIZE)

        val baseMargin = when (mode) {
            VocabTestMode.QUICK -> 900
            VocabTestMode.STANDARD -> 500
        }
        val marginOfError = if (falseAlarmCount == 0 || fakeTotalCount == 0) {
            baseMargin
        } else {
            baseMargin + (baseMargin * falseAlarmRate * 0.8).roundToInt()
        }

        val frontierTier = tierStats.lastOrNull { it.correctedRate >= FRONTIER_THRESHOLD }?.tier ?: 0
        val cefrGrade = cefrGradeFor(estimatedVocabSize)

        var consecutiveMastered = 0
        for (stat in tierStats) {
            if (stat.correctedRate >= MASTERY_THRESHOLD) {
                consecutiveMastered++
            } else {
                break
            }
        }
        val (recommendedFloorTier, recommendedCeilingTier) = recommendWindow(
            isReliable = isReliable,
            consecutiveMastered = consecutiveMastered,
        )

        val unknownRealWords = items
            .filter { it.isReal && answers[it.id] != true }
            .sortedWith(compareBy<VocabAssessmentItem> { it.tier }.thenBy { it.word })

        val reliabilityNote = buildReliabilityNote(
            isReliable = isReliable,
            falseAlarmCount = falseAlarmCount,
            fakeTotalCount = fakeTotalCount,
            falseAlarmRate = falseAlarmRate,
        )

        return VocabAssessmentResult(
            mode = mode,
            estimatedVocabSize = estimatedVocabSize,
            marginOfError = marginOfError,
            cefrGrade = cefrGrade,
            isReliable = isReliable,
            falseAlarmCount = falseAlarmCount,
            fakeTotalCount = fakeTotalCount,
            falseAlarmRate = falseAlarmRate,
            frontierTier = frontierTier,
            tierStats = tierStats,
            recommendedFloorTier = recommendedFloorTier,
            recommendedCeilingTier = recommendedCeilingTier,
            unknownRealWords = unknownRealWords,
            reliabilityNote = reliabilityNote,
        )
    }

    /** High-Threshold (Abbott) guess-correction rate in `[0.0, 1.0]`. */
    fun guessCorrectedRate(rawHitRate: Double, falseAlarmRate: Double): Double =
        if (rawHitRate <= falseAlarmRate || falseAlarmRate >= 1.0) {
            0.0
        } else {
            ((rawHitRate - falseAlarmRate) / (1.0 - falseAlarmRate)).coerceIn(0.0, 1.0)
        }

    /** Recommended reading window `(floor, ceiling)` in `1..6`, matching `VocabAssessment.lean`. */
    fun recommendWindow(isReliable: Boolean, consecutiveMastered: Int): Pair<Int, Int> {
        if (!isReliable) return VocabTier.MIN to VocabTier.MAX
        val floor = (consecutiveMastered.coerceAtLeast(0) + 1).coerceIn(1, 5)
        val ceiling = (floor + 2).coerceAtMost(VocabTier.MAX)
        return floor to ceiling
    }

    /** Maps an estimated vocabulary size to its canonical CEFR grade. */
    fun cefrGradeFor(estimatedVocabSize: Int): CefrGrade = when {
        estimatedVocabSize < 1_500 -> CefrGrade.A1
        estimatedVocabSize < 3_000 -> CefrGrade.A2
        estimatedVocabSize < 5_000 -> CefrGrade.B1
        estimatedVocabSize < 8_500 -> CefrGrade.B2
        estimatedVocabSize < 13_500 -> CefrGrade.C1
        else -> CefrGrade.C2
    }

    private fun buildReliabilityNote(
        isReliable: Boolean,
        falseAlarmCount: Int,
        fakeTotalCount: Int,
        falseAlarmRate: Double,
    ): String = when {
        fakeTotalCount == 0 ->
            "未包含伪词校准题，结果按原始命中率估算。"
        falseAlarmCount == 0 ->
            "伪词零误选（0/$fakeTotalCount），作答严谨，评估结果可信度高。"
        isReliable ->
            "伪词误选 $falseAlarmCount/$fakeTotalCount（${(falseAlarmRate * 100).roundToInt()}%），已自动应用猜词校正扣除高估偏差。"
        else ->
            "伪词误选超过半数（$falseAlarmCount/$fakeTotalCount），当前测算可信度不足；建议仅对确定认识的词选择「认识」后重测，阅读推荐已保持完整区间 G1–G6。"
    }
}
