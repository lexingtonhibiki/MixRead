package io.mixread.core.review

import io.mixread.core.lexicon.MixReadLocaleMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudySwipeQuizEngineTest {

    private val entries = listOf(
        ReviewWordEntry("w1", "严寒", "bitter cold", "严寒；刺骨的寒冷", "n.", "general", "/ˈbɪtər koʊld/", null, tier = 3),
        ReviewWordEntry("w2", "圆脸", "round face", "圆脸", "n.", "general", "/raʊnd feɪs/", null, tier = 3),
        ReviewWordEntry("w3", "灰尘", "dust", "灰尘", "n.", "general", "/dʌst/", null, tier = 2),
        ReviewWordEntry("w4", "痕迹", "trace", "痕迹；踪迹", "n.", "general", "/treɪs/", null, tier = 4),
        ReviewWordEntry("w5", "熟悉", "familiar", "熟悉的", "adj.", "general", "/fəˈmɪliər/", null, tier = 3),
        ReviewWordEntry("w6", "耐心", "patient", "耐心；忍耐力", "n.", "general", "/ˈpeɪʃənt/", null, tier = 4),
    )

    @Test
    fun maskSourceInSnippetReplacesChineseWordClosestToCenter() {
        val snippet = "他正在厨房里，紫色的圆脸，头戴一顶小毡帽"
        val masked = StudySwipeQuizEngine.maskSourceInSnippet(snippet, "圆脸", "round face")
        assertEquals("他正在厨房里，紫色的 round face，头戴一顶小毡帽", masked)
        assertTrue(masked.contains("round face"))
        assertFalse(masked.contains("圆脸"))
    }

    @Test
    fun maskSourceInSnippetUsesSmartCjkAndAsciiSpacing() {
        assertEquals(
            "又粗又笨 moreover 开裂",
            StudySwipeQuizEngine.maskSourceInSnippet("又粗又笨的开裂", "的", "moreover"),
        )
        assertEquals(
            "A round face B",
            StudySwipeQuizEngine.maskSourceInSnippet("A圆脸B", "圆脸", "round face"),
        )
        assertEquals(
            "1 round face 2",
            StudySwipeQuizEngine.maskSourceInSnippet("1圆脸2", "圆脸", "round face"),
        )
        // CJK punctuation neighbors never get extra spaces.
        assertEquals(
            "（round face）",
            StudySwipeQuizEngine.maskSourceInSnippet("（圆脸）", "圆脸", "round face"),
        )
        assertEquals(
            "「round face」",
            StudySwipeQuizEngine.maskSourceInSnippet("「圆脸」", "圆脸", "round face"),
        )
        assertEquals(
            "【round face】",
            StudySwipeQuizEngine.maskSourceInSnippet("【圆脸】", "圆脸", "round face"),
        )
        assertEquals(
            "《round face》",
            StudySwipeQuizEngine.maskSourceInSnippet("《圆脸》", "圆脸", "round face"),
        )
        assertEquals(
            "『round face』",
            StudySwipeQuizEngine.maskSourceInSnippet("『圆脸』", "圆脸", "round face"),
        )
        assertEquals(
            "他问：round face！",
            StudySwipeQuizEngine.maskSourceInSnippet("他问：圆脸！", "圆脸", "round face"),
        )
        assertEquals(
            "他停下、round face；继续？",
            StudySwipeQuizEngine.maskSourceInSnippet("他停下、圆脸；继续？", "圆脸", "round face"),
        )
        // Existing whitespace is never doubled.
        assertEquals(
            "紫色的 round face 开裂",
            StudySwipeQuizEngine.maskSourceInSnippet("紫色的 圆脸 开裂", "圆脸", "round face"),
        )
    }

    @Test
    fun clipSingleSentenceKeepsTerminalPunctuationAndCapsLengthAtNinety() {
        val multiSentence = "第一句无关的话。第二句包含严寒，让人打冷战！\n第三句也无关。"
        assertEquals(
            "第二句包含严寒，让人打冷战！",
            StudySwipeQuizEngine.clipSingleSentence(multiSentence, "严寒"),
        )

        val withSemicolon = "前句；他冒着严寒出门；后句。"
        assertEquals(
            "他冒着严寒出门；",
            StudySwipeQuizEngine.clipSingleSentence(withSemicolon, "严寒"),
        )

        val longSentence = "甲".repeat(60) + "严寒" + "乙".repeat(60) + "。"
        val clipped = StudySwipeQuizEngine.clipSingleSentence(longSentence, "严寒")
        assertTrue(clipped.length <= StudySwipeQuizEngine.MAX_SNIPPET_CHARS)
        assertEquals(90, StudySwipeQuizEngine.MAX_SNIPPET_CHARS)
        assertTrue(clipped.contains("严寒"))

        val fallback = StudySwipeQuizEngine.clipSingleSentence("  前一句很短。\n第二句忽略。", "不存在")
        assertEquals("前一句很短。", fallback)
    }

    @Test
    fun buildDeckClipsSnippetAndSetsFamiliarAndDefaultShowContext() {
        val index = MixReadReviewPolicy.buildDistractorIndex(entries, revision = 2)
        val longSnippet = "无关前句。" + "风".repeat(55) + "圆脸" + "雪".repeat(55) + "。无关后句。"
        val deck = StudySwipeQuizEngine.buildDeck(
            candidates = listOf(
                StudyQuizWordCandidate(
                    entry = entries[1],
                    exposures = 3,
                    familiar = false,
                    muted = false,
                    dueMillis = 100L,
                    lastSeenMillis = 500L,
                    snippet = StudyQuizSnippet(longSnippet, "故乡", "第一章"),
                ),
                StudyQuizWordCandidate(
                    entry = entries[0],
                    exposures = 4,
                    familiar = true,
                    muted = false,
                    dueMillis = 200L,
                    lastSeenMillis = 600L,
                    snippet = StudyQuizSnippet("我冒了严寒，回到故乡去。", "故乡", "第一章"),
                ),
                StudyQuizWordCandidate(
                    entry = entries[2],
                    exposures = 0,
                    familiar = false,
                    muted = false,
                    dueMillis = 0L,
                    lastSeenMillis = 0L,
                    snippet = null,
                ),
            ),
            distractorIndex = index,
            deckSize = 5,
            nowMillis = 1_000L,
        )
        assertEquals(3, deck.size)

        val unfamiliarCard = deck[0]
        assertEquals("w2", unfamiliarCard.wordId)
        assertFalse(unfamiliarCard.familiar)
        assertFalse(unfamiliarCard.isReinforcement)
        assertTrue(unfamiliarCard.novelSnippet.length <= StudySwipeQuizEngine.MAX_SNIPPET_CHARS)
        assertTrue(unfamiliarCard.maskedSnippet.contains("round face"))
        assertFalse(unfamiliarCard.maskedSnippet.contains("圆脸"))
        assertTrue(unfamiliarCard.defaultShowContext)

        val familiarCard = deck[1]
        assertEquals("w1", familiarCard.wordId)
        assertTrue(familiarCard.familiar)
        assertFalse(familiarCard.isReinforcement)
        assertTrue(familiarCard.novelSnippet.isNotBlank())
        assertFalse(familiarCard.defaultShowContext)

        val noSnippetCard = deck[2]
        assertEquals("w3", noSnippetCard.wordId)
        assertFalse(noSnippetCard.familiar)
        assertFalse(noSnippetCard.defaultShowContext)
    }

    @Test
    fun createReinforcementCardCapsAtOncePerWordAndRotatesOptions() {
        val index = MixReadReviewPolicy.buildDistractorIndex(entries, revision = 3)
        val deck = StudySwipeQuizEngine.buildDeck(
            candidates = listOf(
                StudyQuizWordCandidate(
                    entry = entries[0],
                    exposures = 2,
                    familiar = true,
                    muted = false,
                    dueMillis = 100L,
                    lastSeenMillis = 200L,
                    snippet = StudyQuizSnippet("我冒了严寒。", "故乡", "第一章"),
                ),
            ),
            distractorIndex = index,
            deckSize = 1,
            nowMillis = 1_000L,
        )
        val original = deck.single()
        val recheck = StudySwipeQuizEngine.createReinforcementCard(original, emptySet())
        assertNotNull(recheck)
        recheck!!
        assertEquals("${original.attemptId}:recheck", recheck.attemptId)
        assertTrue(recheck.isReinforcement)
        assertFalse(recheck.familiar)
        assertTrue(recheck.defaultShowContext)
        assertEquals(original.options.toSet(), recheck.options.toSet())
        assertNotEquals(original.options.map { it.optionId }, recheck.options.map { it.optionId })

        // Already reinforced in this round -> null (at most 1 per word).
        assertNull(StudySwipeQuizEngine.createReinforcementCard(original, setOf(original.wordId)))
        // Missing a reinforcement card itself -> null (zero infinite loop).
        assertNull(StudySwipeQuizEngine.createReinforcementCard(recheck, emptySet()))
    }

    @Test
    fun applyDecisionWithReinforcementNeverUpgradesFirstAttemptMissButAllowsTooEasyMute() {
        val missedFirst = MixReadReviewPolicy.grade(
            current = MixReadWordProgress(exposures = 3, correct = 2, streak = 2, familiar = true, intervalMillis = 2 * MixReadReviewPolicy.DAY),
            known = false,
            attemptId = "first-miss",
            nowMillis = 5_000L,
        )
        assertEquals(0, missedFirst.streak)
        assertFalse(missedFirst.familiar)
        assertEquals(MixReadReviewConstants.RETRY_DELAY_MILLIS, missedFirst.intervalMillis)

        for (action in listOf(
            StudySwipeAction.CHOICE_CORRECT,
            StudySwipeAction.SWIPE_LEFT_UNFAMILIAR,
            StudySwipeAction.CHOICE_WRONG,
        )) {
            val (updated, shouldMute) = StudySwipeQuizEngine.applyDecision(
                current = missedFirst,
                action = action,
                attemptId = "first-miss:recheck",
                nowMillis = 6_000L,
                isReinforcement = true,
            )
            assertFalse(shouldMute)
            assertEquals(missedFirst, updated)
        }

        val (easyProg, easyMute) = StudySwipeQuizEngine.applyDecision(
            current = missedFirst,
            action = StudySwipeAction.SWIPE_RIGHT_TOO_EASY,
            attemptId = "first-miss:recheck",
            nowMillis = 7_000L,
            isReinforcement = true,
        )
        assertTrue(easyMute)
        assertTrue(easyProg.familiar)
        assertTrue(easyProg.streak >= MixReadScaffoldingPolicy.STAGE_2_MIN_STREAK)
        assertEquals(7_000L, easyProg.masteredAtMillis)
    }

    @Test
    fun buildDeckPrioritizesEncounteredUnfamiliarWordsWithFourUniqueOptions() {
        val index = MixReadReviewPolicy.buildDistractorIndex(entries, revision = 1)
        val candidates = listOf(
            StudyQuizWordCandidate(
                entry = entries[0],
                exposures = 0,
                familiar = false,
                muted = false,
                dueMillis = 0L,
                lastSeenMillis = 0L,
                snippet = null,
            ),
            StudyQuizWordCandidate(
                entry = entries[1],
                exposures = 3,
                familiar = false,
                muted = false,
                dueMillis = 100L,
                lastSeenMillis = 500L,
                snippet = StudyQuizSnippet("他正在厨房里，紫色的圆脸", "故乡", "故乡"),
            ),
            StudyQuizWordCandidate(
                entry = entries[2],
                exposures = 5,
                familiar = false,
                muted = true,
                dueMillis = 50L,
                lastSeenMillis = 900L,
                snippet = null,
            ),
        )
        val deck = StudySwipeQuizEngine.buildDeck(
            candidates = candidates,
            distractorIndex = index,
            deckSize = 5,
            nowMillis = 1_000L,
            fallbackSnippetProvider = { src ->
                if (src == "严寒") StudyQuizSnippet("我冒了严寒，回到故乡去。", "故乡", "故乡") else null
            },
        )
        assertEquals(2, deck.size) // muted entry excluded
        assertEquals("w2", deck[0].wordId)
        assertTrue(deck[0].fromEncounter)
        assertTrue(deck[0].maskedSnippet.contains("round face"))
        assertFalse(deck[0].maskedSnippet.contains("圆脸"))
        assertEquals(4, deck[0].options.size)
        assertEquals(4, deck[0].options.map { it.label }.toSet().size)
        assertEquals(1, deck[0].options.count { it.isCorrect })

        assertEquals("w1", deck[1].wordId)
        assertFalse(deck[1].fromEncounter)
        assertTrue(deck[1].maskedSnippet.contains("bitter cold"))
        assertEquals("故乡", deck[1].bookTitle)
    }

    @Test
    fun applyDecisionHandlesSwipeRightTooEasyAndLeftUnfamiliarAndChoices() {
        val base = MixReadWordProgress(exposures = 2, streak = 1, familiar = false)

        val (easyProg, easyMute) = StudySwipeQuizEngine.applyDecision(
            current = base,
            action = StudySwipeAction.SWIPE_RIGHT_TOO_EASY,
            attemptId = "a1",
            nowMillis = 10_000L,
        )
        assertTrue(easyMute)
        assertTrue(easyProg.familiar)
        assertTrue(easyProg.streak >= MixReadScaffoldingPolicy.STAGE_2_MIN_STREAK)

        val (leftProg, leftMute) = StudySwipeQuizEngine.applyDecision(
            current = base,
            action = StudySwipeAction.SWIPE_LEFT_UNFAMILIAR,
            attemptId = "a2",
            nowMillis = 20_000L,
        )
        assertFalse(leftMute)
        assertFalse(leftProg.familiar)
        assertEquals(0, leftProg.streak)

        val (okProg, okMute) = StudySwipeQuizEngine.applyDecision(
            current = base,
            action = StudySwipeAction.CHOICE_CORRECT,
            attemptId = "a3",
            nowMillis = 30_000L,
        )
        assertFalse(okMute)
        assertEquals(2, okProg.streak)

        val (wrongProg, wrongMute) = StudySwipeQuizEngine.applyDecision(
            current = base,
            action = StudySwipeAction.CHOICE_WRONG,
            attemptId = "a4",
            nowMillis = 40_000L,
        )
        assertFalse(wrongMute)
        assertEquals(0, wrongProg.streak)
    }

    @Test
    fun localeMapperIdentifiesChineseToEnglishOnly() {
        assertTrue(MixReadLocaleMapper.isChineseToEnglishPair("zh-en"))
        assertTrue(MixReadLocaleMapper.isChineseToEnglishPair("zh-CN-en-US"))
        assertTrue(MixReadLocaleMapper.isChineseToEnglishPair(""))
        assertFalse(MixReadLocaleMapper.isChineseToEnglishPair("zh-ja"))
        assertFalse(MixReadLocaleMapper.isChineseToEnglishPair("zh-ko"))
        assertFalse(MixReadLocaleMapper.isChineseToEnglishPair("zh-fr"))
    }
}
