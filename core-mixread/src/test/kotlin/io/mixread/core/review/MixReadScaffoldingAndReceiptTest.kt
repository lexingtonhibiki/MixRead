package io.mixread.core.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadScaffoldingAndReceiptTest {
    @Test
    fun fourStageScaffoldingAttenuationFollowsThresholdsAndDirectDarkAlphas() {
        val day = MixReadReviewConstants.DAY_MILLIS

        // Stage 0: unseen or exposures == 1
        val stage0 = MixReadScaffoldingPolicy.evaluate(null, nowMillis = 1_000L)
        assertEquals(ScaffoldingStage.STAGE_0_NEW, stage0.stage)
        assertTrue(stage0.showHint)
        assertTrue(stage0.showUnderline)
        assertEquals(0.62f, stage0.resolvedHintAlpha(isDark = false), 0.0001f)
        assertEquals(0.76f, stage0.resolvedHintAlpha(isDark = true), 0.0001f)
        assertEquals(0.30f, stage0.resolvedUnderlineAlpha(isDark = false), 0.0001f)
        assertEquals(0.42f, stage0.resolvedUnderlineAlpha(isDark = true), 0.0001f)
        assertEquals(1.0, stage0.cooldownMultiplier, 0.0)

        // Just tapped resets back to Stage 0 even for previously mastered word.
        val mastered = MixReadWordProgress(
            exposures = 10,
            streak = 5,
            familiar = true,
            firstSeenMillis = 1_000L,
            masteredAtMillis = 2_000L,
        )
        assertEquals(ScaffoldingStage.STAGE_0_NEW, MixReadScaffoldingPolicy.evaluate(mastered, nowMillis = 10 * day, justTapped = true).stage)

        // Stage 1: exposures >= 2 or streak == 1; dark alpha is DIRECT 0.55f (NOT 0.76 * 0.55).
        val stage1ByExposure = MixReadScaffoldingPolicy.evaluate(MixReadWordProgress(exposures = 2), nowMillis = day)
        val stage1ByStreak = MixReadScaffoldingPolicy.evaluate(MixReadWordProgress(exposures = 1, streak = 1), nowMillis = day)
        assertEquals(ScaffoldingStage.STAGE_1_FAMILIAR, stage1ByExposure.stage)
        assertEquals(ScaffoldingStage.STAGE_1_FAMILIAR, stage1ByStreak.stage)
        assertEquals(0.42f, stage1ByExposure.resolvedHintAlpha(isDark = false), 0.0001f)
        assertEquals(0.55f, stage1ByExposure.resolvedHintAlpha(isDark = true), 0.0001f)
        assertFalse(stage1ByExposure.suppressReplacement)

        // Stage 2: streak >= 2 (or familiar) before 7 days -> bare reading, hint = null, cooldown x2.
        val stage2 = MixReadScaffoldingPolicy.evaluate(
            MixReadWordProgress(exposures = 4, streak = 4, familiar = true, masteredAtMillis = day),
            nowMillis = 6 * day,
        )
        assertEquals(ScaffoldingStage.STAGE_2_BARE, stage2.stage)
        assertFalse(stage2.showHint)
        assertFalse(stage2.showUnderline)
        assertEquals(0f, stage2.resolvedHintAlpha(isDark = true), 0.0f)
        assertEquals(2.0, stage2.cooldownMultiplier, 0.0)
        assertEquals(120, MixReadScaffoldingPolicy.adjustedCooldownChars(60, stage2))
        assertFalse(stage2.suppressReplacement)

        // Stage 3: streak >= 4 AND >= 7 days span -> yields quota, eligible for rare recheck after 14 days.
        val stage3 = MixReadScaffoldingPolicy.evaluate(mastered, nowMillis = 2_000L + 7 * day)
        assertEquals(ScaffoldingStage.STAGE_3_RETIRED, stage3.stage)
        assertFalse(stage3.showHint)
        assertFalse(stage3.showUnderline)
        assertTrue(stage3.suppressReplacement)
        assertTrue(stage3.allowRareRecheck)
        assertFalse(MixReadScaffoldingPolicy.isEligibleForRareRecheck(mastered, nowMillis = 2_000L + 10 * day))
        assertTrue(MixReadScaffoldingPolicy.isEligibleForRareRecheck(mastered, nowMillis = 2_000L + 15 * day))

        // Primitive overload agrees identically.
        val primitiveStage3 = MixReadScaffoldingPolicy.evaluate(
            exposures = mastered.exposures,
            streak = mastered.streak,
            familiar = mastered.familiar,
            masteredAtMillis = mastered.masteredAtMillis,
            firstSeenMillis = mastered.firstSeenMillis,
            nowMillis = 2_000L + 7 * day,
        )
        assertEquals(stage3, primitiveStage3)

        // Muted words are permanently suppressed and never rechecked.
        val mutedDecision = MixReadScaffoldingPolicy.evaluate(mastered.copy(muted = true), nowMillis = 30 * day)
        assertTrue(mutedDecision.suppressReplacement)
        assertFalse(mutedDecision.allowRareRecheck)
        assertTrue(mutedDecision.isMuted)
        assertFalse(MixReadScaffoldingPolicy.isEligibleForRareRecheck(mastered.copy(muted = true), nowMillis = 30 * day))
    }

    @Test
    fun wordFootprintRecordsFirstEncounterOnlyAndFormatsCleanly() {
        val first = SessionEncounter(
            wordId = "dust",
            bookKey = "b1",
            bookTitle = "面壁者，但元婴期",
            chapterTitle = "第 575 章",
            snippet = "门锁上积着灰尘。",
            seenAtMillis = 1_000L,
        )
        val second = SessionEncounter(
            wordId = "dust",
            bookKey = "b2",
            bookTitle = "故乡",
            chapterTitle = "第 1 章",
            snippet = "另一本书的句子。",
            seenAtMillis = 9_000L,
        )
        val merged = MixReadWordFootprint.mergeInto(emptyMap(), listOf(first, second))
        val fp = merged.getValue("dust")
        assertEquals("面壁者，但元婴期", fp.firstBookTitle)
        assertEquals("第 575 章", fp.firstChapterTitle)
        assertEquals("门锁上积着灰尘。", fp.firstSnippet)
        assertEquals("初见于《面壁者，但元婴期》· 第 575 章", fp.formatLabelZh())
        assertEquals("初见于《故乡》", MixReadWordFootprint("故乡", "", "").formatLabelZh())
        assertEquals("初见于 第一章", MixReadWordFootprint("", "第一章", "").formatLabelZh())
        assertEquals("", MixReadWordFootprint("", "", "").formatLabelZh())
    }

    @Test
    fun receiptPoolsAreWarmAndContainZeroAnxietyTerms() {
        val allTemplates = MixReadReceiptGenerator.completedEncouragementPool +
            MixReadReceiptGenerator.skippedEncouragementPool +
            MixReadReceiptGenerator.nightQuietEncouragementPool +
            listOf(
                MixReadReceiptGenerator.GENTLE_VOCAB_FLOOR_SUGGESTION,
                MixReadReceiptGenerator.GENTLE_DENSITY_SUGGESTION,
            )
        for (line in allTemplates) {
            for (banned in MixReadReceiptGenerator.forbiddenAnxietyTerms) {
                assertFalse("Forbidden anxiety term '$banned' in '$line'", line.contains(banned))
            }
        }

        val completed = MixReadReceiptGenerator.generate(
            receiptId = "r1",
            endedAtMillis = 1000L,
            bookTitle = "面壁者，但元婴期",
            chapterTitle = "第 575 章",
            effectiveSeconds = 1860.0,
            hanziCount = 4166,
            encounterCount = 48,
            newFamiliarCount = 6,
            reviewedCount = 3,
            skippedQuiz = false,
            nightQuiet = false,
        )
        assertEquals("阅读微收据 · 第 575 章", completed.headline)
        assertEquals("刚才安静读了 31 分钟（约 4,166 字）", completed.durationLine)
        assertEquals("自然遇见 48 词次 · 新眼熟 6 · 巩固 3", completed.statsLine)
        assertTrue(completed.encouragement.isNotBlank())

        val skipped = MixReadReceiptGenerator.generate(
            receiptId = "r2",
            endedAtMillis = 2000L,
            bookTitle = "故乡",
            chapterTitle = "",
            effectiveSeconds = 1800.0,
            hanziCount = 2400,
            encounterCount = 42,
            newFamiliarCount = 2,
            reviewedCount = 0,
            skippedQuiz = true,
            nightQuiet = false,
        )
        assertTrue(skipped.skippedQuiz)
        assertTrue(skipped.encouragement.isNotBlank())

        val night = MixReadReceiptGenerator.generate(
            receiptId = "r3",
            endedAtMillis = 3000L,
            bookTitle = "红楼梦",
            chapterTitle = "第一回",
            effectiveSeconds = 1800.0,
            hanziCount = 3000,
            encounterCount = 30,
            newFamiliarCount = 1,
            reviewedCount = 0,
            skippedQuiz = true,
            nightQuiet = true,
        )
        assertEquals("今夜阅读小结 · 第一回", night.headline)
        assertTrue(night.nightQuiet)
        assertEquals("不到 1 分钟", MixReadReceiptGenerator.formatDurationZh(0.0))
        assertEquals("45 秒", MixReadReceiptGenerator.formatDurationZh(45.0))
    }

    @Test
    fun upgradeSuggestionRequiresThreeConsecutiveSmoothSessions() {
        val smooth1 = SessionSummarySnapshot(1, 1800.0, encounterCount = 100, lookupCount = 4, reviewedCount = 20, recognizedCount = 17) // 4%, 85%
        val smooth2 = SessionSummarySnapshot(2, 1800.0, encounterCount = 100, lookupCount = 0, reviewedCount = 10, recognizedCount = 9)  // 0%, 90%
        val smooth3 = SessionSummarySnapshot(3, 1800.0, encounterCount = 80, lookupCount = 3, reviewedCount = 20, recognizedCount = 18)  // 3.75%, 90%
        val borderlineLookup = SessionSummarySnapshot(4, 1800.0, encounterCount = 100, lookupCount = 5, reviewedCount = 20, recognizedCount = 20) // 5% fails
        val lowRecognition = SessionSummarySnapshot(5, 1800.0, encounterCount = 100, lookupCount = 1, reviewedCount = 20, recognizedCount = 16) // 80% fails
        val tooShort = SessionSummarySnapshot(6, 120.0, encounterCount = 100, lookupCount = 0, reviewedCount = 20, recognizedCount = 20)

        assertNull(MixReadReceiptGenerator.evaluateUpgradeSuggestion(listOf(smooth1, smooth2)))
        assertEquals(
            MixReadReceiptGenerator.GENTLE_VOCAB_FLOOR_SUGGESTION,
            MixReadReceiptGenerator.evaluateUpgradeSuggestion(listOf(smooth1, smooth2, smooth3)),
        )
        assertEquals(
            MixReadReceiptGenerator.GENTLE_DENSITY_SUGGESTION,
            MixReadReceiptGenerator.evaluateUpgradeSuggestion(
                listOf(smooth1, smooth2, smooth3),
                target = UpgradeSuggestionTarget.DENSITY,
            ),
        )
        assertNull(MixReadReceiptGenerator.evaluateUpgradeSuggestion(listOf(smooth1, smooth2, borderlineLookup)))
        assertNull(MixReadReceiptGenerator.evaluateUpgradeSuggestion(listOf(smooth1, smooth2, lowRecognition)))
        assertNull(MixReadReceiptGenerator.evaluateUpgradeSuggestion(listOf(smooth1, smooth2, tooShort)))
        // Earlier bad session outside the last-3 window does not block the suggestion.
        assertNotNull(MixReadReceiptGenerator.evaluateUpgradeSuggestion(listOf(lowRecognition, smooth1, smooth2, smooth3)))
    }
}
