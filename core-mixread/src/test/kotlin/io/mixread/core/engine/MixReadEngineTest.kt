package io.mixread.core.engine

import io.mixread.core.model.MixReadRule
import io.mixread.core.model.MixReadRuleOrigin
import io.mixread.core.model.QuotePolicy
import io.mixread.core.model.VocabTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadEngineTest {

    @Test
    fun densityLadderMatchesR16Calibration() {
        assertEquals(2, MixReadDensityPolicy.capFor(1))
        assertEquals(6, MixReadDensityPolicy.capFor(2))
        assertEquals(13, MixReadDensityPolicy.capFor(3))
        assertEquals(30, MixReadDensityPolicy.capFor(4))

        assertEquals(18, MixReadDensityPolicy.minSpacingFor(1))
        assertEquals(12, MixReadDensityPolicy.minSpacingFor(2))
        assertEquals(8, MixReadDensityPolicy.minSpacingFor(3))
        assertEquals(4, MixReadDensityPolicy.minSpacingFor(4))

        assertEquals(900, MixReadDensityPolicy.cooldownCharsFor(1))
        assertEquals(450, MixReadDensityPolicy.cooldownCharsFor(2))
        assertEquals(240, MixReadDensityPolicy.cooldownCharsFor(3))
        assertEquals(60, MixReadDensityPolicy.cooldownCharsFor(4))

        assertEquals(QuotePolicy.BLOCK_ALL, MixReadDensityPolicy.defaultQuotePolicyFor(1))
        assertEquals(QuotePolicy.TITLE_AND_SHORT_6, MixReadDensityPolicy.defaultQuotePolicyFor(2))
        assertEquals(QuotePolicy.TITLE_AND_SHORT_6, MixReadDensityPolicy.defaultQuotePolicyFor(3))
        assertEquals(QuotePolicy.TITLE_AND_SHORT_6, MixReadDensityPolicy.defaultQuotePolicyFor(4))

        assertFalse(MixReadDensityPolicy.allowRepeatInUnit(3))
        assertTrue(MixReadDensityPolicy.allowRepeatInUnit(4))
    }

    @Test
    fun vocabTierFloorSilencesElementaryNoiseWhileKeepingCustomRules() {
        val rules = listOf(
            MixReadRule("b:boy", "男孩", "boy", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN, packId = "core-novel"),
            MixReadRule("b:water", "水", "water", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN, packId = "core-novel"),
            MixReadRule("b:hesitate", "犹豫", "hesitate", level = 2, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN, packId = "core-novel"),
            MixReadRule("b:resilient", "坚韧", "resilient", level = 3, tier = VocabTier.G5_CET6_KAOYAN, origin = MixReadRuleOrigin.BUILTIN, packId = "core-novel"),
            MixReadRule("u:ja-wind", "清风", "そよかぜ", reading = "soyokaze", lang = "ja", tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.USER_PACK, packId = "ja-pack"),
        )
        val text = "男孩喝了口水，微微犹豫，仍显得十分坚韧，窗外吹过清风。"
        val hits = MixReadChapterPlanner.planWithRules(
            content = text,
            rules = rules,
            densityLevel = 4,
            difficultyMax = 4,
            vocabFloorTier = VocabTier.FLOOR_HIGH_SCHOOL_READY, // G3
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val ids = hits.map { it.tokenId }.toSet()
        assertFalse("G1 boy must be muted at floor=G3", "b:boy" in ids)
        assertFalse("G1 water must be muted at floor=G3", "b:water" in ids)
        assertTrue("G3 hesitate must remain", "b:hesitate" in ids)
        assertTrue("G5 resilient must remain", "b:resilient" in ids)
        assertTrue("User pack rule must bypass built-in tier floor", "u:ja-wind" in ids)
    }

    @Test
    fun mutedWordsArePermanentlySilenced() {
        val rules = listOf(
            MixReadRule("b:dust", "灰尘", "dust", level = 1, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:clue", "线索", "clue", level = 1, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN),
        )
        val text = "角落落满灰尘，旁边却留下一条线索。"
        val bySet = MixReadChapterPlanner.planWithRules(
            content = text,
            rules = rules,
            densityLevel = 4,
            mutedWordIds = setOf("b:dust"),
            nowMillis = 0L,
        )
        assertEquals(listOf("b:clue"), bySet.map { it.tokenId })

        val byState = MixReadChapterPlanner.planWithRules(
            content = text,
            rules = rules,
            densityLevel = 4,
            states = mapOf("b:clue" to WordMatchState(muted = true)),
            nowMillis = 0L,
        )
        assertEquals(listOf("b:dust"), byState.map { it.tokenId })
    }

    @Test
    fun quotePolicyUnlocksLongDialogueOnlyAtDensityTwoPlusAndProtectsTitlesAndShortQuotes() {
        val rules = listOf(
            MixReadRule("b:evidence", "证据", "evidence", level = 1, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:secret", "秘密", "secret", level = 1, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:truth", "真相", "truth", level = 1, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN),
        )
        // Book title 《证据》 and short quote “秘密” (4 chars incl quotes) stay protected; long dialogue unlocks at d>=2.
        val chapter = "他合上《证据》，低声说“秘密”，接着道：“我们必须找到隐藏在时间尽头的最终真相。”"

        val d1 = MixReadChapterPlanner.planWithRules(chapter, rules, densityLevel = 1, nowMillis = 0L)
        assertTrue("d=1 BLOCK_ALL must suppress quoted speech and titles", d1.isEmpty())

        val d2 = MixReadChapterPlanner.planWithRules(chapter, rules, densityLevel = 2, nowMillis = 0L)
        assertEquals(listOf("b:truth"), d2.map { it.tokenId })
    }

    @Test
    fun unclosedNonAsciiQuoteStopsAtCapInsteadOfSwallowingChapter() {
        val chapter = "「未闭合的古文长对话\n" + "乙".repeat(300) + "他终于看见了灰尘。"
        val ranges = MixReadQuoteScanner.quotedRanges(chapter, QuotePolicy.BLOCK_ALL)
        assertTrue(ranges.all { it.second - it.first <= MixReadQuoteScanner.MAX_UNCLOSED_QUOTE_CHARS })

        val rule = MixReadRule("b:dust", "灰尘", "dust", level = 1, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN)
        val hits = MixReadChapterPlanner.planWithRules(chapter, listOf(rule), densityLevel = 1, nowMillis = 0L)
        assertEquals(1, hits.size)
        assertEquals("灰尘", chapter.substring(hits.single().originalStart, hits.single().originalEnd))
    }

    @Test
    fun fourStageScaffoldingUpdatesHintUnderlineCooldownAndPriority() {
        val day = 86_400_000L
        val now = 10L * day
        val r0 = MixReadRule("w:0", "灰尘", "dust", level = 1, tier = VocabTier.G3_SENIOR)
        val r1 = MixReadRule("w:1", "线索", "clue", level = 1, tier = VocabTier.G3_SENIOR)
        val r2 = MixReadRule("w:2", "窗口", "window", level = 1, tier = VocabTier.G3_SENIOR)
        val r3 = MixReadRule("w:3", "门框", "doorframe", level = 1, tier = VocabTier.G3_SENIOR)

        val states = mapOf(
            "w:0" to WordMatchState(exposures = 0),
            "w:1" to WordMatchState(exposures = 2, streak = 1),
            "w:2" to WordMatchState(exposures = 3, streak = 2, familiar = true),
            "w:3" to WordMatchState(exposures = 6, streak = 4, familiar = true, firstSeenMillis = now - 9L * day, masteredAtMillis = now - 8L * day),
        )
        val text = "角落有灰尘，桌上有线索，远处是窗口，身旁是门框。"
        val hits = MixReadChapterPlanner.planWithRules(
            content = text,
            rules = listOf(r0, r1, r2, r3),
            densityLevel = 4,
            states = states,
            nowMillis = now,
        ).associateBy { it.tokenId }

        assertEquals(0, hits.getValue("w:0").stage)
        assertTrue(hits.getValue("w:0").showHint)
        assertTrue(hits.getValue("w:0").showUnderline)
        assertEquals(1.0f, hits.getValue("w:0").hintOpacity, 0.001f)

        assertEquals(1, hits.getValue("w:1").stage)
        assertTrue(hits.getValue("w:1").showHint)
        assertTrue(hits.getValue("w:1").showUnderline)
        assertEquals(0.55f, hits.getValue("w:1").hintOpacity, 0.001f)

        assertEquals(2, hits.getValue("w:2").stage)
        assertFalse(hits.getValue("w:2").showHint)
        assertFalse(hits.getValue("w:2").showUnderline)
        assertEquals(0f, hits.getValue("w:2").hintOpacity, 0.001f)

        assertEquals(3, hits.getValue("w:3").stage)
        assertFalse(hits.getValue("w:3").showHint)
        assertFalse(hits.getValue("w:3").showUnderline)

        // Stage 3 yields quota when density cap=1.
        val singleSlot = MixReadChapterPlanner.planWithRules(
            content = "身旁是门框。远处是窗口。角落有灰尘。",
            rules = listOf(r0, r2, r3),
            densityLevel = 1,
            states = states,
            nowMillis = now,
        )
        assertTrue("Stage 0 must outrank Stage 2/3 when cap is tight", singleSlot.any { it.tokenId == "w:0" })
        assertFalse("Stage 3 must yield quota", singleSlot.any { it.tokenId == "w:3" })

        // Stage 2 doubles cooldown: at d=2 (base cooldown 450), gap 600 < 900 suppresses repeat.
        val repeated = "远处是窗口。" + "甲".repeat(595) + "又看见窗口。"
        val bareHits = MixReadChapterPlanner.planWithRules(
            content = repeated,
            rules = listOf(r2),
            densityLevel = 2,
            states = mapOf("w:2" to states.getValue("w:2")),
            nowMillis = now,
        )
        assertEquals("Stage 2 doubled cooldown (900) must suppress repeat at gap ~600", 1, bareHits.size)
    }

    @Test
    fun precedenceOrdersPriorityLengthOriginAndDoesNotDropShortOnCooldown() {
        val longBuiltIn = MixReadRule("b:long", "大门外", "outside the gate", level = 1, origin = MixReadRuleOrigin.BUILTIN, priority = 0)
        val shortBuiltIn = MixReadRule("b:short", "大门", "gate", level = 1, origin = MixReadRuleOrigin.BUILTIN, priority = 0)
        val userPackShort = MixReadRule("u:pack", "大门", "ドア", lang = "ja", level = 1, origin = MixReadRuleOrigin.USER_PACK, priority = 0)
        val userRuleHigh = MixReadRule("u:prio", "大门", "もん", lang = "ja", level = 1, origin = MixReadRuleOrigin.USER_RULE, priority = 100)

        assertEquals("b:long", MixReadChapterPlanner.planWithRules("他站在大门外。", listOf(longBuiltIn, userPackShort), densityLevel = 4, nowMillis = 0L).single().tokenId)
        assertEquals("u:pack", MixReadChapterPlanner.planWithRules("他推开大门。", listOf(shortBuiltIn, userPackShort), densityLevel = 4, nowMillis = 0L).single().tokenId)
        assertEquals("u:prio", MixReadChapterPlanner.planWithRules("他站在大门外。", listOf(longBuiltIn, userRuleHigh), densityLevel = 4, nowMillis = 0L).single().tokenId)
    }

    @Test
    fun traditionalMixedScriptMatchesSimplifiedRulesAndKeepsOffsets() {
        val rules = listOf(
            MixReadRule("b:doorbell", "门铃", "doorbell", level = 1, tier = VocabTier.G2_JUNIOR),
            MixReadRule("b:then", "随后", "then", level = 1, tier = VocabTier.G3_SENIOR),
        )
        val text = "😀她按下門鈴，停了片刻，隨後來到安靜的走廊。"
        val hits = MixReadChapterPlanner.planWithRules(text, rules, densityLevel = 4, nowMillis = 0L)
        assertEquals(2, hits.size)
        assertEquals("門鈴", text.substring(hits[0].originalStart, hits[0].originalEnd))
        assertEquals("隨後", text.substring(hits[1].originalStart, hits[1].originalEnd))
    }

    @Test(timeout = 2000L)
    fun regexSafetyBlocksAllNestedReDoSAndBoundsMatches() {
        val dangerous = listOf(
            "(a+)+$",
            "((a)+)+$",
            "(a+(b)?)+$",
            "((a|b)+)+$",
            "((a|b)?)+$",
            "(a|aa)+$",
            "(.*)*b",
            "([a-zA-Z]+)*$",
            "(a+?)+",
            "(a?){25}a{25}",
            "((a){2})+",
            "(a+){2}",
            "a++",
            "a*+",
            "a{1,2}{2,3}",
            "a+??",
            "(\\w+)\\1",
            "(?=foo)bar",
            "(?i)abc",
            "a*",
            "a".repeat(MixReadRegexSafety.MAX_REGEX_LENGTH + 1),
        )
        for (p in dangerous) {
            assertNotNull("Expected rejection for $p", MixReadRegexSafety.validate(p))
            assertNull(MixReadRegexSafety.compileSafe(p))
        }
        val safe = listOf("抬头看了?", "第[一二三四五六七八九十]+层", "(先生|小姐)", "(老|小)?张", "非常[好快慢]+?")
        for (p in safe) {
            assertNull("Expected acceptance for $p", MixReadRegexSafety.validate(p))
            assertNotNull(MixReadRegexSafety.compileSafe(p))
        }
    }

    @Test
    fun benchmarkTenThousandCharChapterWith6000Rules() {
        val rules = ArrayList<MixReadRule>(6000)
        for (i in 0 until 6000) {
            val c1 = (0x4E00 + (i / 80)).toChar()
            val c2 = (0x4E00 + 250 + (i % 80)).toChar()
            rules += MixReadRule(
                id = "bench:$i",
                source = "$c1$c2",
                target = "w$i",
                reading = "/w$i/",
                gloss = "$c1$c2",
                tier = (i % 6) + 1,
                level = (i % 4) + 1,
                origin = MixReadRuleOrigin.BUILTIN,
            )
        }
        val tBuild = System.nanoTime()
        val bundle = MixReadChapterPlanner.compileBundle(rules) { null }
        val buildMs = (System.nanoTime() - tBuild) / 1_000_000.0

        val sb = StringBuilder(10_500)
        var i = 0
        while (sb.length < 10_000) {
            val r = rules[i % rules.size]
            sb.append("她在街角看见了").append(r.source).append("，随后继续往前走。")
            i += 11
        }
        val chapter = sb.toString()

        // Warmup + 5 timed runs
        MixReadChapterPlanner.planWithRules(chapter, rules.take(200), densityLevel = 3, nowMillis = 0L)
        val tMatch = System.nanoTime()
        val hits = MixReadChapterPlanner.planWithRules(chapter, rules, densityLevel = 4, vocabFloorTier = 1, nowMillis = 0L)
        val matchMs = (System.nanoTime() - tMatch) / 1_000_000.0
        assertTrue(hits.isNotEmpty())
        println("MixRead v2 AC bench: rules=6000 nodes=${bundle.matcher.nodeCount} edges=${bundle.matcher.totalEdges} buildMs=${"%.2f".format(buildMs)} matchMs=${"%.2f".format(matchMs)}")
        assertTrue("Expected build < 500ms, got ${buildMs}ms", buildMs < 500.0)
        assertTrue("Expected 10k match+compile < 500ms, got ${matchMs}ms", matchMs < 500.0)
    }

    @Test
    fun compoundShieldBlocksSubMatchesInsideFixedExpressionsWithoutBlockingUserRules() {
        val rules = listOf(
            MixReadRule(
                id = "b:exit",
                source = "出口",
                target = "exit",
                level = 1,
                tier = VocabTier.G1_FOUNDATION,
                origin = MixReadRuleOrigin.BUILTIN,
                blockBefore = listOf("不出", "难", "顺", "随", "脱", "破", "矢", "借", "信", "满", "糊", "进"),
                blockAfter = listOf("成章", "伤人", "成脏", "贸易", "退税", "额", "商", "量", "总值", "税"),
            ),
            MixReadRule(
                id = "b:careful",
                source = "小心",
                target = "careful",
                level = 1,
                tier = VocabTier.G1_FOUNDATION,
                origin = MixReadRuleOrigin.BUILTIN,
            ),
            MixReadRule(
                id = "b:corridor",
                source = "走廊",
                target = "corridor",
                level = 1,
                tier = VocabTier.G2_JUNIOR,
                origin = MixReadRuleOrigin.BUILTIN,
            ),
        )
        assertTrue(MixReadChapterPlanner.planWithRules("这句话，他说不出口。", rules, densityLevel = 4, nowMillis = 0L).isEmpty())
        val exitHit = MixReadChapterPlanner.planWithRules("他顺着灯光找到了地下室的出口。", rules, densityLevel = 4, nowMillis = 0L)
        assertEquals(listOf("b:exit"), exitHit.map { it.tokenId })

        val idiomHits = MixReadChapterPlanner.planWithRules("他小心翼翼地走过走廊。", rules, densityLevel = 4, nowMillis = 0L)
        assertEquals(listOf("b:corridor"), idiomHits.map { it.tokenId })

        val userWholePhrase = MixReadRule(
            id = "u:hard-to-say",
            source = "说不出口",
            target = "hard to say",
            level = 1,
            tier = VocabTier.G3_SENIOR,
            origin = MixReadRuleOrigin.USER_RULE,
        )
        val userHits = MixReadChapterPlanner.planWithRules(
            "这句话，他说不出口。",
            rules + userWholePhrase,
            densityLevel = 4,
            nowMillis = 0L,
        )
        assertEquals(listOf("u:hard-to-say"), userHits.map { it.tokenId })
    }
}
