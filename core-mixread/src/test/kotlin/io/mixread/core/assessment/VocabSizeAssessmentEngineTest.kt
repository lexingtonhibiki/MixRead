package io.mixread.core.assessment

import io.mixread.core.lexicon.MixReadLexicon
import io.mixread.core.model.VocabTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VocabSizeAssessmentEngineTest {

    private val lowercaseAsciiWord = Regex("^[a-z]+$")

    @Test
    fun bankContains180CalibratedRealWordsAcrossSixTiersWithValidMetadata() {
        val realItems = VocabAssessmentBank.realItems
        assertEquals(180, realItems.size)
        assertEquals("Duplicate real item IDs found", 180, realItems.map { it.id }.toSet().size)
        assertEquals("Duplicate real words found", 180, realItems.map { it.word }.toSet().size)

        for (tier in VocabTier.MIN..VocabTier.MAX) {
            val tierItems = realItems.filter { it.tier == tier }
            assertEquals("Expected 30 real items in tier G$tier", 30, tierItems.size)
        }

        for (item in realItems) {
            assertTrue("Expected isReal=true for ${item.id}", item.isReal)
            assertTrue("Expected tier 1..6 for ${item.id}", item.tier in VocabTier.MIN..VocabTier.MAX)
            assertTrue("Expected lowercase single word for ${item.id}: '${item.word}'", lowercaseAsciiWord.matches(item.word))
            assertTrue("Blank meaning for ${item.id}", item.meaning.isNotBlank())
            assertTrue("Blank pos for ${item.id}", item.pos.isNotBlank())
            assertTrue(
                "Invalid US IPA reading for ${item.id}: '${item.reading}'",
                item.reading.startsWith("/") && item.reading.endsWith("/") && item.reading.length >= 3,
            )
        }
    }

    @Test
    fun bankContains45UniquePseudowordsWithZeroCollisionAgainstRealBankAndLexicon() {
        val pseudowords = VocabAssessmentBank.pseudowords
        assertEquals(45, pseudowords.size)
        assertEquals("Duplicate pseudoword IDs found", 45, pseudowords.map { it.id }.toSet().size)
        assertEquals("Duplicate pseudowords found", 45, pseudowords.map { it.word }.toSet().size)

        val realWordSet = VocabAssessmentBank.realItems.mapTo(HashSet()) { it.word.lowercase(Locale.ROOT) }
        val realIdSet = VocabAssessmentBank.realItems.mapTo(HashSet()) { it.id }
        val lexiconTargets = MixReadLexicon.entries.mapTo(HashSet()) { it.target.trim().lowercase(Locale.ROOT) }
        val lexiconTokens = HashSet<String>(lexiconTargets.size * 2)
        for (target in lexiconTargets) {
            lexiconTokens.add(target)
            target.split(Regex("[^a-z]+")).filter { it.isNotEmpty() }.forEach { lexiconTokens.add(it) }
        }

        for (fake in pseudowords) {
            assertFalse("Expected isReal=false for ${fake.id}", fake.isReal)
            assertEquals("Expected tier=0 for ${fake.id}", 0, fake.tier)
            assertTrue("Expected lowercase single word for ${fake.id}: '${fake.word}'", lowercaseAsciiWord.matches(fake.word))
            assertFalse("Pseudoword ID collides with real ID: ${fake.id}", fake.id in realIdSet)
            assertFalse("Pseudoword collides with real bank word: ${fake.word}", fake.word in realWordSet)
            assertFalse("Pseudoword collides with MixReadLexicon target: ${fake.word}", fake.word in lexiconTargets)
            assertFalse("Pseudoword collides with MixReadLexicon token: ${fake.word}", fake.word in lexiconTokens)
        }
    }

    @Test
    fun buildSessionProducesExactSizesDeterministicOrderingAndNeverAdjacentPseudowords() {
        assertEquals(20_000, VocabSizeAssessmentEngine.BAND_WEIGHTS.sum())

        val quickA = VocabSizeAssessmentEngine.buildSession(VocabTestMode.QUICK, seed = 42L)
        val quickB = VocabSizeAssessmentEngine.buildSession(VocabTestMode.QUICK, seed = 42L)
        assertEquals(36, quickA.size)
        assertEquals(30, quickA.count { it.isReal })
        assertEquals(6, quickA.count { !it.isReal })
        assertEquals(36, quickA.map { it.id }.toSet().size)
        assertEquals("Same seed must yield identical QUICK session", quickA, quickB)
        for (tier in VocabTier.MIN..VocabTier.MAX) {
            assertEquals(5, quickA.count { it.isReal && it.tier == tier })
        }

        val stdA = VocabSizeAssessmentEngine.buildSession(VocabTestMode.STANDARD, seed = 1337L)
        val stdB = VocabSizeAssessmentEngine.buildSession(VocabTestMode.STANDARD, seed = 1337L)
        assertEquals(75, stdA.size)
        assertEquals(60, stdA.count { it.isReal })
        assertEquals(15, stdA.count { !it.isReal })
        assertEquals(75, stdA.map { it.id }.toSet().size)
        assertEquals("Same seed must yield identical STANDARD session", stdA, stdB)
        for (tier in VocabTier.MIN..VocabTier.MAX) {
            assertEquals(10, stdA.count { it.isReal && it.tier == tier })
        }

        for (seed in 1L..20L) {
            for (mode in VocabTestMode.entries) {
                val session = VocabSizeAssessmentEngine.buildSession(mode, seed = seed * 7919L)
                assertEquals(mode.totalCount, session.size)
                assertTrue("First item must be a real G1 word (mode=$mode, seed=$seed)", session.first().isReal && session.first().tier == 1)
                for (i in 0 until session.lastIndex) {
                    assertFalse(
                        "Back-to-back pseudowords at index $i/${i + 1} (mode=$mode, seed=$seed): ${session[i].word}, ${session[i + 1].word}",
                        !session[i].isReal && !session[i + 1].isReal,
                    )
                }
            }
        }
    }

    @Test
    fun evaluateHighFalseAlarmInvalidatesReliabilityAndReturnsSafeFullWindow() {
        val quick = VocabSizeAssessmentEngine.buildSession(VocabTestMode.QUICK, seed = 7L)
        val fakeIds = quick.filter { !it.isReal }.map { it.id }
        // 4/6 false alarms -> 4 * 2 = 8 > 6 -> unreliable
        val answers = quick.associate { item ->
            item.id to (item.isReal || item.id in fakeIds.take(4))
        }

        val result = VocabSizeAssessmentEngine.evaluate(VocabTestMode.QUICK, quick, answers)
        assertFalse(result.isReliable)
        assertEquals(4, result.falseAlarmCount)
        assertEquals(6, result.fakeTotalCount)
        assertEquals(4.0 / 6.0, result.falseAlarmRate, 1e-9)
        assertEquals(1, result.recommendedFloorTier)
        assertEquals(6, result.recommendedCeilingTier)
        assertTrue(result.reliabilityNote.contains("超过半数"))

        // Exact 50% boundary (3/6 -> 3 * 2 <= 6) remains reliable per VocabAssessment.lean
        val halfAnswers = quick.associate { item ->
            item.id to (item.isReal || item.id in fakeIds.take(3))
        }
        val halfResult = VocabSizeAssessmentEngine.evaluate(VocabTestMode.QUICK, quick, halfAnswers)
        assertTrue(halfResult.isReliable)
        assertEquals(3, halfResult.falseAlarmCount)
        assertTrue(halfResult.reliabilityNote.contains("猜词校正"))
    }

    @Test
    fun evaluateAllFalseReturnsZeroA1AndFloor1To3() {
        val session = VocabSizeAssessmentEngine.buildSession(VocabTestMode.QUICK, seed = 11L)
        val answers = session.associate { it.id to false }

        val result = VocabSizeAssessmentEngine.evaluate(VocabTestMode.QUICK, session, answers)
        assertTrue(result.isReliable)
        assertEquals(0, result.estimatedVocabSize)
        assertEquals(900, result.marginOfError)
        assertEquals(CefrGrade.A1, result.cefrGrade)
        assertEquals(0, result.falseAlarmCount)
        assertEquals(0.0, result.falseAlarmRate, 1e-9)
        assertEquals(0, result.frontierTier)
        assertEquals(1, result.recommendedFloorTier)
        assertEquals(3, result.recommendedCeilingTier)
        assertEquals(30, result.unknownRealWords.size)
        assertEquals(6, result.tierStats.size)
        assertTrue(result.tierStats.all { it.knownCount == 0 && it.correctedRate == 0.0 })
        assertTrue(result.reliabilityNote.contains("零误选"))
    }

    @Test
    fun evaluateMasteredG1AndG2OnlyRecommendsG3ToG5Window() {
        val session = VocabSizeAssessmentEngine.buildSession(VocabTestMode.STANDARD, seed = 23L)
        val answers = session.associate { item ->
            item.id to (item.isReal && item.tier <= VocabTier.G2_JUNIOR)
        }

        val result = VocabSizeAssessmentEngine.evaluate(VocabTestMode.STANDARD, session, answers)
        assertTrue(result.isReliable)
        assertEquals(2_500, result.estimatedVocabSize) // 1000 + 1500
        assertEquals(500, result.marginOfError)
        assertEquals(CefrGrade.A2, result.cefrGrade)
        assertEquals(2, result.frontierTier)
        assertEquals(3, result.recommendedFloorTier)
        assertEquals(5, result.recommendedCeilingTier)
        assertEquals(40, result.unknownRealWords.size)
        // unknownRealWords must be sorted by tier asc, then word asc
        val sortedExpected = result.unknownRealWords.sortedWith(compareBy<VocabAssessmentItem> { it.tier }.thenBy { it.word })
        assertEquals(sortedExpected, result.unknownRealWords)
    }

    @Test
    fun evaluateAllRealTrueAndZeroFalseAlarmsReturns20000C2AndFloor5To6() {
        val session = VocabSizeAssessmentEngine.buildSession(VocabTestMode.STANDARD, seed = 99L)
        val answers = session.associate { item -> item.id to item.isReal }

        val result = VocabSizeAssessmentEngine.evaluate(VocabTestMode.STANDARD, session, answers)
        assertTrue(result.isReliable)
        assertEquals(20_000, result.estimatedVocabSize)
        assertEquals(500, result.marginOfError)
        assertEquals(CefrGrade.C2, result.cefrGrade)
        assertEquals(0, result.falseAlarmCount)
        assertEquals(6, result.frontierTier)
        assertEquals(5, result.recommendedFloorTier)
        assertEquals(6, result.recommendedCeilingTier)
        assertTrue(result.unknownRealWords.isEmpty())
    }

    @Test
    fun evaluateMidProfileWithSingleFalseAlarmAppliesHighThresholdGuessCorrectionAccurately() {
        val session = VocabSizeAssessmentEngine.buildSession(VocabTestMode.STANDARD, seed = 2026L)
        val fakeIds = session.filter { !it.isReal }.map { it.id }

        // Known counts per tier out of 10: G1=10, G2=10, G3=8, G4=5, G5=1, G6=0, plus 1/15 fake hit.
        val knownQuotaByTier = mapOf(1 to 10, 2 to 10, 3 to 8, 4 to 5, 5 to 1, 6 to 0)
        val seenPerTier = mutableMapOf<Int, Int>()
        val answers = linkedMapOf<String, Boolean>()
        for (item in session) {
            if (!item.isReal) {
                answers[item.id] = (item.id == fakeIds.first())
            } else {
                val count = seenPerTier.getOrDefault(item.tier, 0)
                seenPerTier[item.tier] = count + 1
                answers[item.id] = count < knownQuotaByTier.getValue(item.tier)
            }
        }

        val result = VocabSizeAssessmentEngine.evaluate(VocabTestMode.STANDARD, session, answers)
        assertTrue(result.isReliable)
        assertEquals(1, result.falseAlarmCount)
        assertEquals(15, result.fakeTotalCount)
        val f = 1.0 / 15.0
        assertEquals(f, result.falseAlarmRate, 1e-9)

        val expectedCorrected = listOf(
            1.0,                                    // G1: (1.0 - 1/15) / (14/15) = 1.0
            1.0,                                    // G2: 1.0
            (0.8 - f) / (1.0 - f),                  // G3: 11/14 ≈ 0.7857
            (0.5 - f) / (1.0 - f),                  // G4: 13/28 ≈ 0.4643
            (0.1 - f) / (1.0 - f),                  // G5: 1/28 ≈ 0.0357
            0.0,                                    // G6: raw 0.0 <= f -> 0.0
        )
        for (i in 0..5) {
            assertEquals("Mismatch at G${i + 1}", expectedCorrected[i], result.tierStats[i].correctedRate, 1e-9)
        }

        // Exact weighted sum = 1000 + 1500 + 2000*(11/14) + 3000*(13/28) + 5000*(1/28) = 5642.857 -> 5643
        assertEquals(5_643, result.estimatedVocabSize)
        assertEquals(CefrGrade.B2, result.cefrGrade)
        // G3 corrected is 11/14 ≈ 0.7857 (< 0.80 mastery, >= 0.50 frontier), G4 is 0.4643 (< 0.50)
        assertEquals(3, result.frontierTier)
        assertEquals(3, result.recommendedFloorTier)
        assertEquals(5, result.recommendedCeilingTier)
        assertTrue("Margin should widen slightly on false alarms", result.marginOfError > 500)
        assertEquals(26, result.unknownRealWords.size) // 0+0+2+5+9+10
    }

    @Test
    fun evaluateHandlesAllTrueFalseAlarmsAndAllLeanWindowAndCefrBoundaries() {
        val quick = VocabSizeAssessmentEngine.buildSession(VocabTestMode.QUICK, seed = 55L)
        val allTrue = quick.associate { it.id to true }
        val result = VocabSizeAssessmentEngine.evaluate(VocabTestMode.QUICK, quick, allTrue)
        assertFalse(result.isReliable)
        assertEquals(1.0, result.falseAlarmRate, 1e-9)
        assertEquals(0, result.estimatedVocabSize)
        assertEquals(1, result.recommendedFloorTier)
        assertEquals(6, result.recommendedCeilingTier)
        assertTrue(result.tierStats.all { it.correctedRate == 0.0 })

        // Verify recommendWindow matches VocabAssessment.lean for all consecutiveMastered 0..6
        assertEquals(1 to 6, VocabSizeAssessmentEngine.recommendWindow(isReliable = false, consecutiveMastered = 4))
        assertEquals(1 to 3, VocabSizeAssessmentEngine.recommendWindow(isReliable = true, consecutiveMastered = 0))
        assertEquals(2 to 4, VocabSizeAssessmentEngine.recommendWindow(isReliable = true, consecutiveMastered = 1))
        assertEquals(3 to 5, VocabSizeAssessmentEngine.recommendWindow(isReliable = true, consecutiveMastered = 2))
        assertEquals(4 to 6, VocabSizeAssessmentEngine.recommendWindow(isReliable = true, consecutiveMastered = 3))
        assertEquals(5 to 6, VocabSizeAssessmentEngine.recommendWindow(isReliable = true, consecutiveMastered = 4))
        assertEquals(5 to 6, VocabSizeAssessmentEngine.recommendWindow(isReliable = true, consecutiveMastered = 5))
        assertEquals(5 to 6, VocabSizeAssessmentEngine.recommendWindow(isReliable = true, consecutiveMastered = 6))

        // Verify CEFR boundary cutoffs
        assertEquals(CefrGrade.A1, VocabSizeAssessmentEngine.cefrGradeFor(0))
        assertEquals(CefrGrade.A1, VocabSizeAssessmentEngine.cefrGradeFor(1_499))
        assertEquals(CefrGrade.A2, VocabSizeAssessmentEngine.cefrGradeFor(1_500))
        assertEquals(CefrGrade.A2, VocabSizeAssessmentEngine.cefrGradeFor(2_999))
        assertEquals(CefrGrade.B1, VocabSizeAssessmentEngine.cefrGradeFor(3_000))
        assertEquals(CefrGrade.B1, VocabSizeAssessmentEngine.cefrGradeFor(4_999))
        assertEquals(CefrGrade.B2, VocabSizeAssessmentEngine.cefrGradeFor(5_000))
        assertEquals(CefrGrade.B2, VocabSizeAssessmentEngine.cefrGradeFor(8_499))
        assertEquals(CefrGrade.C1, VocabSizeAssessmentEngine.cefrGradeFor(8_500))
        assertEquals(CefrGrade.C1, VocabSizeAssessmentEngine.cefrGradeFor(13_499))
        assertEquals(CefrGrade.C2, VocabSizeAssessmentEngine.cefrGradeFor(13_500))
        assertEquals(CefrGrade.C2, VocabSizeAssessmentEngine.cefrGradeFor(20_000))
    }
}
