package io.mixread.core.review

import kotlin.math.roundToInt

/**
 * Generates warm, anti-anxiety, zero-red-dot reading receipts and optional
 * rolling 3-session adaptive upgrade suggestions.
 */
object MixReadReceiptGenerator {
    /** Terms strictly banned from all user-facing receipt copy to keep reading anxiety-free. */
    val forbiddenAnxietyTerms: List<String> = listOf(
        "断签",
        "落后",
        "未达标",
        "惩罚",
        "扣分",
        "失败",
        "拖延",
        "懒惰",
    )

    val completedEncouragementPool: List<String> = listOf(
        "顺手又记住 {reviewed} 个老朋友，这一章没白读。",
        "这 {minutes} 分钟读得真从容，顺手巩固了 {reviewed} 个词。",
        "把刚遇见的词轻轻温习了一遍，记忆又稳了一点。",
        "阅读本身就是最好的积累，{reviewed} 个词又更熟悉了。",
    )

    val skippedEncouragementPool: List<String> = listOf(
        "这 {minutes} 分钟你已经自然遇见了 {encounters} 次外文词，读得开心最重要。",
        "先安心看故事就好，刚才遇见的 {encounters} 次词已经在脑海里留了印象。",
        "不测验也完全没关系，沉浸读完这 {minutes} 分钟本身就很棒。",
        "跳过小回顾零负担，随时想看再点开学习记录就好。",
    )

    val nightQuietEncouragementPool: List<String> = listOf(
        "今晚安静读了 {minutes} 分钟，早点休息，晚安。",
        "暖灯下悄悄遇见了 {encounters} 次外文词，今夜辛苦了，好好睡一觉。",
        "不打扰你的睡前时光，这 {minutes} 分钟已替你轻轻收好。",
    )

    const val GENTLE_VOCAB_FLOOR_SUGGESTION =
        "最近这一阶你读得很顺，要把起点往上调一档吗？"

    const val GENTLE_DENSITY_SUGGESTION =
        "这一档已经读得很顺了，要试试稍微密一点吗？"

    fun generate(
        receiptId: String,
        endedAtMillis: Long,
        bookTitle: String,
        chapterTitle: String,
        effectiveSeconds: Double,
        hanziCount: Int,
        encounterCount: Int,
        newFamiliarCount: Int,
        reviewedCount: Int,
        skippedQuiz: Boolean,
        nightQuiet: Boolean,
        recentSessions: List<SessionSummarySnapshot> = emptyList(),
        encounteredWordIds: List<String> = emptyList(),
        suggestionTarget: UpgradeSuggestionTarget = UpgradeSuggestionTarget.VOCAB_FLOOR,
        minSessionSecondsForSuggestion: Double = MixReadReviewConstants.DEFAULT_UPGRADE_MIN_SESSION_SECONDS,
    ): MixReadReadingReceipt {
        val safeSeconds = if (effectiveSeconds.isFinite() && effectiveSeconds > 0.0) {
            effectiveSeconds.coerceAtMost(MixReadReviewConstants.MAX_EFFECTIVE_SECONDS)
        } else {
            0.0
        }
        val safeHanzi = hanziCount.coerceAtLeast(0)
        val safeEncounters = encounterCount.coerceAtLeast(0)
        val safeNewFamiliar = newFamiliarCount.coerceAtLeast(0)
        val safeReviewed = reviewedCount.coerceAtLeast(0)
        val cleanBook = bookTitle.trim()
        val cleanChapter = chapterTitle.trim()
        val minutesNumber = displayMinutes(safeSeconds)

        val headline = when {
            nightQuiet && cleanChapter.isNotBlank() -> "今夜阅读小结 · $cleanChapter"
            nightQuiet -> "今夜阅读小结"
            cleanChapter.isNotBlank() -> "阅读微收据 · $cleanChapter"
            cleanBook.isNotBlank() -> "阅读微收据 · 《$cleanBook》"
            else -> "阅读微收据"
        }

        val durationText = formatDurationZh(safeSeconds)
        val durationLine = if (safeHanzi > 0) {
            "刚才安静读了 $durationText（约 ${formatNumberWithCommas(safeHanzi)} 字）"
        } else {
            "刚才安静读了 $durationText"
        }

        val statsLine = "自然遇见 $safeEncounters 词次 · 新眼熟 $safeNewFamiliar · 巩固 $safeReviewed"

        val pool = when {
            nightQuiet -> nightQuietEncouragementPool
            skippedQuiz -> skippedEncouragementPool
            else -> completedEncouragementPool
        }
        val seed = (receiptId.hashCode() xor endedAtMillis.hashCode()).and(Int.MAX_VALUE)
        val template = pool[seed % pool.size]
        val encouragement = template
            .replace("{minutes}", minutesNumber.toString())
            .replace("{encounters}", safeEncounters.toString())
            .replace("{reviewed}", safeReviewed.toString())

        val suggestion = evaluateUpgradeSuggestion(
            recentSessions = recentSessions,
            target = suggestionTarget,
            minSessionSeconds = minSessionSecondsForSuggestion,
        )

        return MixReadReadingReceipt(
            receiptId = receiptId,
            endedAtMillis = endedAtMillis,
            bookTitle = cleanBook,
            chapterTitle = cleanChapter,
            effectiveSeconds = safeSeconds,
            hanziCount = safeHanzi,
            encounterCount = safeEncounters,
            newFamiliarCount = safeNewFamiliar,
            reviewedCount = safeReviewed,
            skippedQuiz = skippedQuiz,
            nightQuiet = nightQuiet,
            headline = headline,
            durationLine = durationLine,
            statsLine = statsLine,
            encouragement = encouragement,
            gentleUpgradeSuggestion = suggestion,
            encounteredWordIds = encounteredWordIds.distinct().take(MixReadReviewConstants.MAX_SESSION_ENCOUNTERS),
        )
    }

    /**
     * Evaluates whether the last 3 consecutive qualifying sessions all had low active lookup
     * rate (`< 5%`) and high recognition rate (`>= 85%`). Never modifies settings automatically.
     */
    fun evaluateUpgradeSuggestion(
        recentSessions: List<SessionSummarySnapshot>,
        target: UpgradeSuggestionTarget = UpgradeSuggestionTarget.VOCAB_FLOOR,
        minSessionSeconds: Double = MixReadReviewConstants.DEFAULT_UPGRADE_MIN_SESSION_SECONDS,
    ): String? {
        if (recentSessions.size < MixReadReviewConstants.UPGRADE_WINDOW_SIZE) return null
        val window = recentSessions.takeLast(MixReadReviewConstants.UPGRADE_WINDOW_SIZE)
        val allSmooth = window.all { session ->
            session.effectiveSeconds >= minSessionSeconds &&
                session.encounterCount > 0 &&
                session.reviewedCount > 0 &&
                session.lookupRate < MixReadReviewConstants.UPGRADE_MAX_LOOKUP_RATE &&
                session.recognitionRate >= MixReadReviewConstants.UPGRADE_MIN_RECOGNITION_RATE
        }
        if (!allSmooth) return null
        return when (target) {
            UpgradeSuggestionTarget.VOCAB_FLOOR -> GENTLE_VOCAB_FLOOR_SUGGESTION
            UpgradeSuggestionTarget.DENSITY -> GENTLE_DENSITY_SUGGESTION
        }
    }

    fun formatDurationZh(seconds: Double): String {
        val safe = if (seconds.isFinite() && seconds > 0.0) seconds else 0.0
        return if (safe < 60.0) {
            val secs = safe.roundToInt().coerceAtLeast(0)
            if (secs == 0) "不到 1 分钟" else "$secs 秒"
        } else {
            "${(safe / 60.0).roundToInt().coerceAtLeast(1)} 分钟"
        }
    }

    fun displayMinutes(seconds: Double): Int {
        val safe = if (seconds.isFinite() && seconds > 0.0) seconds else 0.0
        return (safe / 60.0).roundToInt().coerceAtLeast(1)
    }

    fun formatNumberWithCommas(value: Int): String {
        val digits = value.toString()
        if (digits.length <= 3) return digits
        val negative = digits.startsWith('-')
        val absDigits = if (negative) digits.substring(1) else digits
        val sb = StringBuilder(absDigits.length + absDigits.length / 3 + 1)
        if (negative) sb.append('-')
        val len = absDigits.length
        for (i in 0 until len) {
            if (i > 0 && (len - i) % 3 == 0) sb.append(',')
            sb.append(absDigits[i])
        }
        return sb.toString()
    }
}
