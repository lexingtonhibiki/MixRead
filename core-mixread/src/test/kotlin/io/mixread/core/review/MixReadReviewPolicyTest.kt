package io.mixread.core.review

import io.mixread.core.fsrs.Fsrs5Scheduler
import io.mixread.core.fsrs.FsrsCardState
import io.mixread.core.fsrs.FsrsRating
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadReviewPolicyTest {
    @After
    fun tearDown() {
        MixReadReviewPolicy.clearDistractorCache()
    }

    private val sampleLexicon = listOf(
        ReviewWordEntry("dust", "灰尘", "dust", "灰尘", pos = "n.", domain = "general", reading = "/dʌst/"),
        ReviewWordEntry("clue", "线索", "clue", "线索；提示", pos = "n.", domain = "general", reading = "/kluː/"),
        ReviewWordEntry("trace", "痕迹", "trace", "痕迹；踪迹", pos = "n.", domain = "general", reading = "/treɪs/"),
        ReviewWordEntry("shadow", "影子", "shadow", "影子；阴影", pos = "n.", domain = "general", reading = "/ˈʃædoʊ/"),
        ReviewWordEntry("echo", "回声", "echo", "回声", pos = "n.", domain = "general", reading = "/ˈɛkoʊ/"),
        ReviewWordEntry("cache", "缓存", "cache", "缓存；临时数据", pos = "n.", domain = "technical", reading = "/kæʃ/"),
        ReviewWordEntry("gradually", "渐渐", "gradually", "渐渐地", pos = "adv.", domain = "general", reading = "/ˈɡrædʒuəli/"),
    )

    @Test
    fun selectsThreeToFiveWordsWithPriorityAndSupportsOneWordTappedRecap() {
        val encounters = listOf(
            SessionEncounter("n1", "b", isNew = true, seenAtMillis = 1),
            SessionEncounter("f1", "b", encounterCount = 4, seenAtMillis = 2),
            SessionEncounter("d1", "b", isDue = true, seenAtMillis = 3),
            SessionEncounter("t1", "b", tapped = true, seenAtMillis = 4),
            SessionEncounter("n2", "b", isNew = true, seenAtMillis = 5),
            SessionEncounter("n3", "b", isNew = true, seenAtMillis = 6),
        )
        val pickedDefault = MixReadReviewPolicy.selectSessionReviewItems(encounters, targetSize = 4)
        assertEquals(listOf("t1", "d1", "f1", "n3"), pickedDefault.map { it.wordId })

        assertEquals(3, MixReadReviewPolicy.selectSessionReviewItems(encounters, targetSize = 1).size)
        assertEquals(5, MixReadReviewPolicy.selectSessionReviewItems(encounters, targetSize = 10).size)

        val muted = MixReadReviewPolicy.selectSessionReviewItems(encounters, targetSize = 4, mutedWordIds = setOf("t1"))
        assertFalse(muted.any { it.wordId == "t1" })

        // Fewer than 3 words: allowed when actively tapped, skipped when untapped.
        val singleTapped = MixReadReviewPolicy.selectSessionReviewItems(
            listOf(SessionEncounter("lookup", "b", tapped = true, snippet = "他查了这个词。")),
        )
        assertEquals(listOf("lookup"), singleTapped.map { it.wordId })

        val twoUntapped = MixReadReviewPolicy.selectSessionReviewItems(
            listOf(SessionEncounter("u1", "b"), SessionEncounter("u2", "b")),
        )
        assertTrue(twoUntapped.isEmpty())
    }

    @Test
    fun cachesDistractorIndexPerRevisionAndGuaranteesFourUniqueOptions() {
        val first = MixReadReviewPolicy.distractorIndex(sampleLexicon, revision = 1)
        val second = MixReadReviewPolicy.distractorIndex(sampleLexicon, revision = 1)
        val rebuilt = MixReadReviewPolicy.distractorIndex(sampleLexicon, revision = 2)
        assertSame(first, second)
        assertTrue(first !== rebuilt)

        // Curated override preserved with 4 unique options.
        val gradualItem = MixReadReviewItem("att-1", "gradually", "雾气渐渐散开了。", mode = MixReadReviewMode.QUIZ_4)
        val gradualCard = MixReadReviewPolicy.buildCard(gradualItem, sampleLexicon.last(), first)
        assertEquals("渐渐地；逐步地", gradualCard.correctMeaning)
        assertEquals(4, gradualCard.options.size)
        assertEquals(4, gradualCard.options.map { it.meaning }.distinct().size)
        assertEquals(1, gradualCard.options.count { it.isCorrect && it.optionId == "gradually" })

        // Even a 1-entry lexicon guarantees 3 fallback distractors (4 unique options).
        val tinyIndex = MixReadReviewPolicy.buildDistractorIndex(listOf(sampleLexicon.first()), revision = 99)
        val dustItem = MixReadReviewItem("att-2", "dust", "门锁上积着灰尘，他轻轻拭去。", mode = MixReadReviewMode.CONTEXT_REPLAY)
        val dustCard = MixReadReviewPolicy.buildCard(dustItem, sampleLexicon.first(), tinyIndex)
        assertEquals(4, dustCard.options.size)
        assertEquals(4, dustCard.options.map { it.meaning }.distinct().size)
        assertTrue(dustCard.highlightStart >= 0 && dustCard.highlightEnd > dustCard.highlightStart)
    }

    @Test
    fun supportsFlashcardListeningQuietAudioAndContextHighlight() {
        val index = MixReadReviewPolicy.buildDistractorIndex(sampleLexicon)
        val word = sampleLexicon.first()

        val flashcard = MixReadReviewPolicy.buildCard(
            item = MixReadReviewItem("a1", "dust", "前一句。门锁上积着薄薄的灰尘。后一句。", mode = MixReadReviewMode.FLASHCARD),
            word = word,
            index = index,
            reviewVoiceEnabled = true,
            nightQuiet = true,
        )
        assertTrue(flashcard.options.isEmpty())
        assertFalse(flashcard.audioEnabled)
        assertEquals("门锁上积着薄薄的灰尘。", flashcard.contextSnippet)
        assertEquals("灰尘", flashcard.contextSnippet.substring(flashcard.highlightStart, flashcard.highlightEnd))

        val listening = MixReadReviewPolicy.buildCard(
            item = MixReadReviewItem("a2", "dust", "The dust floated in sunlight.", mode = MixReadReviewMode.LISTENING),
            word = word,
            index = index,
            reviewVoiceEnabled = true,
            nightQuiet = false,
        )
        assertTrue(listening.audioEnabled)
        assertEquals(4, listening.options.size)
        assertEquals("dust", listening.contextSnippet.substring(listening.highlightStart, listening.highlightEnd))
    }

    @Test
    fun gradingIsIdempotentAndWrongAnswerUsesNonBlockingReveal() {
        val index = MixReadReviewPolicy.buildDistractorIndex(sampleLexicon)
        val card = MixReadReviewPolicy.buildCard(
            item = MixReadReviewItem("a1", "clue", "这是一个线索。", mode = MixReadReviewMode.QUIZ_4),
            word = sampleLexicon[1],
            index = index,
        )
        val missed = MixReadReviewPolicy.revealCard(card, known = false)
        assertEquals(MixReadReviewConstants.PHASE_REVEALED, missed.phase)
        assertEquals(false, missed.answeredCorrect)
        assertEquals(MixReadReviewPolicy.GENTLE_MISS_NOTE, missed.encouragementNote)

        val hit1 = MixReadReviewPolicy.grade(MixReadWordProgress(), known = true, attemptId = "g1", nowMillis = 1_000L)
        val expectedFsrs1 = Fsrs5Scheduler.review(FsrsCardState(), FsrsRating.GOOD, nowMillis = 1_000L)
        assertEquals(1, hit1.streak)
        assertEquals(1, hit1.correct)
        assertFalse(hit1.familiar)
        assertFalse(hit1.muted)
        assertTrue(hit1.intervalMillis >= MixReadReviewPolicy.DAY)
        assertEquals(
            (expectedFsrs1.dueMillis - 1_000L).coerceAtLeast(MixReadReviewPolicy.DAY),
            hit1.intervalMillis,
        )
        assertEquals(1_000L + hit1.intervalMillis, hit1.dueMillis)

        // Duplicate attemptId is strictly idempotent.
        val dup = MixReadReviewPolicy.grade(hit1, known = false, attemptId = "g1", nowMillis = 2_000L)
        assertEquals(hit1, dup)

        // Immediate (same-day) FSRS-5 short-term recall grows strictly beyond hit1.
        val hit2 = MixReadReviewPolicy.grade(hit1, known = true, attemptId = "g2", nowMillis = 3_000L)
        assertEquals(2, hit2.streak)
        assertTrue(hit2.familiar)
        assertFalse(hit2.muted)
        assertEquals(3_000L, hit2.masteredAtMillis)
        assertTrue(
            "Expected FSRS-5 growth: hit2=${hit2.intervalMillis} > hit1=${hit1.intervalMillis}",
            hit2.intervalMillis > hit1.intervalMillis,
        )
        assertEquals(3_000L + hit2.intervalMillis, hit2.dueMillis)

        // Scheduled on-due recall grows even more than same-day review.
        val hit2OnDue = MixReadReviewPolicy.grade(hit1, known = true, attemptId = "g2-due", nowMillis = hit1.dueMillis)
        assertTrue(hit2OnDue.intervalMillis > hit2.intervalMillis)

        val miss = MixReadReviewPolicy.grade(hit2, known = false, attemptId = "g3", nowMillis = 4_000L)
        assertEquals(0, miss.streak)
        assertFalse(miss.familiar)
        assertFalse(miss.muted)
        assertEquals(0L, miss.masteredAtMillis)
        assertEquals(MixReadReviewConstants.RETRY_DELAY_MILLIS, miss.intervalMillis)
        assertEquals(4_000L + MixReadReviewConstants.RETRY_DELAY_MILLIS, miss.dueMillis)
    }

    @Test
    fun gradingWokenDormantWordClearsMutedFlagAndFollowsFsrs5() {
        val day = MixReadReviewPolicy.DAY
        val t0 = 1_700_000_000_000L
        val deferred = Fsrs5Scheduler.deferAsTooEasy(
            FsrsCardState(stabilityDays = 10.0, reps = 2, lastReviewMillis = t0 - 10L * day),
            nowMillis = t0,
        )
        val dormancyInterval = deferred.dueMillis - t0
        val wokenDormant = MixReadWordProgress(
            exposures = 4,
            correct = 3,
            familiar = true,
            dueMillis = deferred.dueMillis,
            streak = 2,
            intervalMillis = dormancyInterval,
            firstSeenMillis = t0 - 20L * day,
            lastReviewedMillis = t0,
            masteredAtMillis = t0 - 10L * day,
            muted = true,
        )

        val onKnown = MixReadReviewPolicy.grade(
            current = wokenDormant,
            known = true,
            attemptId = "wake-hit",
            nowMillis = deferred.dueMillis,
        )
        assertFalse("Graded woken dormant word must clear muted flag", onKnown.muted)
        assertEquals(3, onKnown.streak)
        assertTrue(onKnown.familiar)
        assertTrue(
            "Recall after dormancy expiry must grow stability past dormancy interval",
            onKnown.intervalMillis > dormancyInterval,
        )
        assertEquals(deferred.dueMillis + onKnown.intervalMillis, onKnown.dueMillis)

        val onMiss = MixReadReviewPolicy.grade(
            current = wokenDormant,
            known = false,
            attemptId = "wake-miss",
            nowMillis = deferred.dueMillis,
        )
        assertFalse("Missed woken dormant word must clear muted flag for relearning", onMiss.muted)
        assertEquals(0, onMiss.streak)
        assertFalse(onMiss.familiar)
        assertEquals(0L, onMiss.masteredAtMillis)
        assertEquals(MixReadReviewConstants.RETRY_DELAY_MILLIS, onMiss.intervalMillis)
        assertEquals(deferred.dueMillis + MixReadReviewConstants.RETRY_DELAY_MILLIS, onMiss.dueMillis)
    }

    @Test
    fun qualificationSecondsEnforcesFourSecondFloorAndSpeedLimit() {
        assertEquals(4.0, MixReadReviewPolicy.qualificationSeconds(0), 0.0)
        assertEquals(4.0, MixReadReviewPolicy.qualificationSeconds(30), 0.0)
        assertEquals(10.0, MixReadReviewPolicy.qualificationSeconds(150), 0.0)
        assertFalse(MixReadReviewPolicy.qualifiedPage(0, 10.0))
        assertFalse(MixReadReviewPolicy.qualifiedPage(150, 9.9))
        assertTrue(MixReadReviewPolicy.qualifiedPage(150, 10.0))
    }

    @Test
    fun buildCardCarriesFamiliarAndReinforcementAndDefaultsSnippetCapToNinety() {
        val index = MixReadReviewPolicy.buildDistractorIndex(sampleLexicon)
        val eightyCharSentence = "前".repeat(39) + "灰尘" + "后".repeat(38) + "。"
        assertEquals(80, eightyCharSentence.length)

        val item = MixReadReviewItem("att-f", "dust", eightyCharSentence, mode = MixReadReviewMode.CONTEXT_REPLAY)
        val familiarCard = MixReadReviewPolicy.buildCard(item, sampleLexicon.first(), index, familiar = true)
        assertTrue(familiarCard.familiar)
        assertFalse(familiarCard.isReinforcement)
        assertEquals(80, familiarCard.contextSnippet.length)

        val overLimit = "前".repeat(60) + "灰尘" + "后".repeat(60) + "。"
        val (clipped, start, end) = MixReadReviewPolicy.extractContextHighlight(overLimit, "灰尘", "dust")
        assertTrue(clipped.length <= 90)
        assertEquals("灰尘", clipped.substring(start, end))
    }

    @Test
    fun createReinforcementItemCapsAtOnePerWordAndPreventsLoops() {
        val base = MixReadReviewItem(
            attemptId = "session:100:0:dust",
            wordId = "dust",
            context = "门锁上积着灰尘。",
            bookTitle = "故乡",
            chapterTitle = "第一章",
            mode = MixReadReviewMode.CONTEXT_REPLAY,
            tapped = true,
            familiar = true,
        )
        val recheck = MixReadReviewPolicy.createReinforcementItem(base, emptySet())
        assertNotNull(recheck)
        recheck!!
        assertEquals("${base.attemptId}:recheck", recheck.attemptId)
        assertTrue(recheck.isReinforcement)
        assertFalse(recheck.familiar)
        assertEquals(base.wordId, recheck.wordId)
        assertEquals(base.context, recheck.context)

        val index = MixReadReviewPolicy.buildDistractorIndex(sampleLexicon)
        val recheckCard = MixReadReviewPolicy.buildCard(recheck, sampleLexicon.first(), index)
        assertTrue(recheckCard.isReinforcement)
        assertFalse(recheckCard.familiar)

        // Second miss for same word or miss on reinforcement card itself returns null.
        assertNull(MixReadReviewPolicy.createReinforcementItem(base, setOf("dust")))
        assertNull(MixReadReviewPolicy.createReinforcementItem(recheck, emptySet()))
    }

    @Test
    fun gradeReinforcementSafeLeavesProgressUnchangedOnReinforcementAttempts() {
        val missedFirst = MixReadReviewPolicy.gradeReinforcementSafe(
            current = MixReadWordProgress(exposures = 2, correct = 2, streak = 2, familiar = true, intervalMillis = 2 * MixReadReviewPolicy.DAY),
            known = false,
            attemptId = "r1",
            nowMillis = 10_000L,
            isReinforcement = false,
        )
        assertEquals(0, missedFirst.streak)
        assertFalse(missedFirst.familiar)
        assertEquals(MixReadReviewConstants.RETRY_DELAY_MILLIS, missedFirst.intervalMillis)
        assertEquals(false, missedFirst.lastReviewAttemptCorrect)

        val afterHit = MixReadReviewPolicy.gradeReinforcementSafe(
            current = missedFirst,
            known = true,
            attemptId = "r1:recheck",
            nowMillis = 11_000L,
            isReinforcement = true,
        )
        assertEquals(missedFirst, afterHit)

        val afterMiss = MixReadReviewPolicy.gradeReinforcementSafe(
            current = missedFirst,
            known = false,
            attemptId = "r1:recheck",
            nowMillis = 12_000L,
            isReinforcement = true,
        )
        assertEquals(missedFirst, afterMiss)

        val normalHit = MixReadReviewPolicy.gradeReinforcementSafe(
            current = missedFirst,
            known = true,
            attemptId = "r2",
            nowMillis = 13_000L,
            isReinforcement = false,
        )
        assertEquals(1, normalHit.streak)
        assertEquals(3, normalHit.correct)
        assertFalse(normalHit.muted)
        assertTrue(normalHit.intervalMillis >= MixReadReviewPolicy.DAY)
        assertEquals(13_000L + normalHit.intervalMillis, normalHit.dueMillis)
    }
}
