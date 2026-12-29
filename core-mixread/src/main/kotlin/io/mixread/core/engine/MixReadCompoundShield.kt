package io.mixread.core.engine

import io.mixread.core.model.MixReadRule
import io.mixread.core.model.MixReadRuleOrigin

/**
 * Lightweight O(N) Chinese fixed-expression / idiom shield.
 *
 * Uses a single lazily compiled flat CSR [MixReadCompiledMatcher] to find high-frequency
 * 3-4 character Chinese idioms and verb-complement expressions (e.g. `说不出口`, `小心翼翼`).
 *
 * Core invariant: callers MUST only suppress matches strictly shorter than an enclosing
 * shield span (`shieldStart <= start && end <= shieldEnd && (end - start) < (shieldEnd - shieldStart)`),
 * so explicit user rules targeting the whole expression (e.g. `说不出口 -> hard to say`) keep matching.
 */
object MixReadCompoundShield {
    private val PHRASES: Array<String> = arrayOf(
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
    )

    private val matcher: MixReadCompiledMatcher by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val rules = Array(PHRASES.size) { i ->
            val phrase = PHRASES[i]
            MixReadRule(
                id = "shield:$i",
                source = phrase,
                target = phrase,
                origin = MixReadRuleOrigin.BUILTIN,
                level = 1,
                tier = 1,
                unconstrained = true,
            )
        }
        MixReadCompiledMatcher(rules)
    }

    /**
     * Scans [normalizedText] once in O(N + Z) and returns packed `(start shl 32) or (end and 0xFFFFFFFFL)`
     * spans to avoid allocating `IntRange` objects.
     */
    fun findShieldSpans(normalizedText: String): LongArray {
        if (normalizedText.length < 3) return EMPTY_SPANS
        val compiled = matcher
        var buffer: LongArray? = null
        var count = 0
        compiled.scan(
            rawText = normalizedText,
            normalizedText = normalizedText,
            rangeStart = 0,
            rangeEnd = normalizedText.length,
            blocked = BooleanArray(normalizedText.length),
        ) { start, end, _ ->
            val packed = (start.toLong() shl 32) or (end.toLong() and 0xFFFFFFFFL)
            var arr = buffer
            if (arr == null) {
                arr = LongArray(8)
                buffer = arr
            } else if (count == arr.size) {
                arr = arr.copyOf(arr.size * 2)
                buffer = arr
            }
            arr[count++] = packed
        }
        val result = buffer ?: return EMPTY_SPANS
        return if (count == result.size) result else result.copyOf(count)
    }

    /**
     * Returns `true` iff `[start, end)` is strictly shorter than an enclosing shield span.
     */
    fun isStrictlyInsideShield(spans: LongArray, start: Int, end: Int): Boolean {
        val matchLen = end - start
        for (i in spans.indices) {
            val packed = spans[i]
            val sStart = (packed ushr 32).toInt()
            val sEnd = packed.toInt()
            if (sStart <= start && end <= sEnd && matchLen < (sEnd - sStart)) {
                return true
            }
        }
        return false
    }

    private val EMPTY_SPANS = LongArray(0)
}
