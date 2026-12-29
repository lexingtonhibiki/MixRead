package io.mixread.source.purify

import io.mixread.source.model.BookSourceJsonCodec
import io.mixread.source.model.PurifyRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests literal and ReDoS-safe regex purification along with per-book scoping isolation.
 */
class ContentPurifierTest {

    @Test
    fun literalReplacementTreatsRegexMetacharactersAsPlainText() {
        val rule = PurifyRule(
            id = 1,
            name = "字面清理",
            pattern = "[广告](www.example.com)+?*.",
            replacement = "",
            isRegex = false,
            isEnabled = true,
        )
        assertTrue(ContentPurifier.validateRule(rule).isValid)

        val input = "正文开始[广告](www.example.com)+?*.正文结束"
        assertEquals("正文开始正文结束", ContentPurifier.purifyContent(input, listOf(rule), bookName = "测试书"))
    }

    @Test
    fun safeRegexSupportsBackreferencesAndEscapesInvalidDollarTokens() {
        val groupRule = PurifyRule(
            id = 1,
            name = "保留对话",
            pattern = """\[NOTE:([^\]]+)\]""",
            replacement = "($1)",
            isRegex = true,
        )
        assertEquals(
            "他说(低声)你好",
            ContentPurifier.purifyContent("他说[NOTE:低声]你好", listOf(groupRule)),
        )

        val dollarRule = PurifyRule(
            id = 2,
            name = "非法分组兜底",
            pattern = "PRICE",
            replacement = "$9 & $",
            isRegex = true,
        )
        assertEquals(
            "价值 \$9 & \$",
            ContentPurifier.purifyContent("价值 PRICE", listOf(dollarRule)),
        )
    }

    @Test
    fun rejectsUnsafeRedosPatternsAndLeavesInputUntouched() {
        val unsafePatterns = listOf(
            "(a+)+",
            "(a*)*",
            "(a|aa)+",
            "(.+){2,}",
            "a{100000}",
            "trailing|",
            "",
            "x".repeat(600),
            "[unclosed",
        )
        for (pattern in unsafePatterns) {
            val validation = ContentPurifier.validateRegex(pattern)
            assertFalse("应拒绝不安全正则: $pattern", validation.isValid)
        }

        val badRule = PurifyRule(id = 10, name = "恶意正则", pattern = "(a+)+$", replacement = "", isRegex = true)
        val input = "a".repeat(40) + "!"
        assertEquals(input, ContentPurifier.purifyContent(input, listOf(badRule)))
    }

    @Test
    fun perBookScopeAndExcludeScopeIsolateRulesStrictly() {
        val scopedByBook = PurifyRule(
            id = 1,
            name = "仅目标书",
            pattern = "广告甲",
            replacement = "",
            scope = "面壁者,三体",
            excludeScope = "番外",
            isRegex = false,
        )
        val scopedByOrigin = PurifyRule(
            id = 2,
            name = "仅天域来源",
            pattern = "天域水印",
            replacement = "",
            scope = "zmccx.com;tycqzw.com",
            isRegex = false,
        )
        val disabled = PurifyRule(
            id = 3,
            name = "已禁用",
            pattern = "保留词",
            replacement = "",
            isEnabled = false,
            isRegex = false,
        )

        val rules = listOf(scopedByBook, scopedByOrigin, disabled)
        val sample = "广告甲 天域水印 保留词"

        assertEquals(
            "  保留词",
            ContentPurifier.purifyContent(sample, rules, bookName = "面壁者，但元婴期", origin = "https://www.zmccx.com"),
        )
        // Excluded book name must ignore scopedByBook even though scope matched.
        assertEquals(
            "广告甲  保留词",
            ContentPurifier.purifyContent(sample, rules, bookName = "面壁者番外", origin = "https://www.zmccx.com"),
        )
        // Unrelated book and origin must remain untouched.
        assertEquals(
            sample,
            ContentPurifier.purifyContent(sample, rules, bookName = "故乡", origin = "https://zh.wikisource.org/#mixread-classics"),
        )
    }

    @Test
    fun titleContentSeparationAndRuleOrderingAreDeterministic() {
        val titleOnly = PurifyRule(
            id = 1,
            pattern = "（求月票）",
            replacement = "",
            scopeTitle = true,
            scopeContent = false,
            isRegex = false,
        )
        val step1 = PurifyRule(id = 20, pattern = "ABC", replacement = "XYZ", isRegex = false, order = 1)
        val step2 = PurifyRule(id = 10, pattern = "XYZ", replacement = "DONE", isRegex = false, order = 2)

        assertEquals("第1章", ContentPurifier.purifyTitle("第1章（求月票）", listOf(titleOnly)))
        assertEquals("正文（求月票）", ContentPurifier.purifyContent("正文（求月票）", listOf(titleOnly)))
        assertEquals("DONE", ContentPurifier.purifyContent("ABC", listOf(step2, step1)))

        val encoded = BookSourceJsonCodec.encodePurifyRules(listOf(titleOnly, step1))
        assertTrue(encoded.contains("求月票"))
    }
}
