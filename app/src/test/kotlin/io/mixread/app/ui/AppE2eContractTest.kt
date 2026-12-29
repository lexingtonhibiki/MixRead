package io.mixread.app.ui

import io.mixread.app.data.prefs.MixReadPrefsState
import io.mixread.app.ui.reader.ReaderPaperPresets
import io.mixread.app.ui.reader.applyPresetToPrefs
import io.mixread.core.review.InvitationState
import io.mixread.core.review.MixReadReviewItem
import io.mixread.core.review.MixReadReviewMode
import io.mixread.core.review.MixReadReviewPolicy
import io.mixread.core.review.MixReadSessionTracker
import io.mixread.core.review.MixReadWordProgress
import io.mixread.core.review.StudyQuizCard
import io.mixread.core.review.StudyQuizOption
import io.mixread.core.review.StudySwipeAction
import io.mixread.core.review.StudySwipeQuizEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Automated E2E contract tests preventing regressions across screen insets,
 * removed ZIP backup flows, zero-toast bookmarking, and theme preset parity.
 */
class AppE2eContractTest {

    private fun appSourceFile(relative: String): File {
        val direct = File(relative)
        if (direct.isFile) return direct
        val fromAppModule = File("src/main/kotlin/$relative")
        if (fromAppModule.isFile) return fromAppModule
        val fromRoot = File("app/src/main/kotlin/$relative")
        if (fromRoot.isFile) return fromRoot
        error("Source file not found for $relative (cwd=${File(".").absolutePath})")
    }

    @Test
    fun standaloneScreensRespectStatusBarAndNavigationBarInsets() {
        val screens = listOf(
            "io/mixread/app/ui/search/BookSearchScreen.kt",
            "io/mixread/app/ui/sources/SourceAndRuleScreens.kt",
            "io/mixread/app/ui/packs/CustomPackManagerScreen.kt",
            "io/mixread/app/ui/onboarding/OnboardingScreen.kt",
            "io/mixread/app/ui/learn/StudySwipeQuizSheet.kt",
            "io/mixread/app/ui/main/MainScreen.kt",
        )
        for (rel in screens) {
            val content = appSourceFile(rel).readText(Charsets.UTF_8)
            assertTrue("$rel must apply statusBarsPadding()", content.contains("statusBarsPadding()"))
            assertTrue("$rel must apply navigationBarsPadding()", content.contains("navigationBarsPadding()"))
        }
    }

    @Test
    fun zipBackupAndRestoreAreCompletelyRemovedFromAppLayer() {
        val settings = appSourceFile("io/mixread/app/ui/settings/SettingsHubScreen.kt").readText(Charsets.UTF_8)
        assertFalse(settings.contains("导出全量备份 ZIP"))
        assertFalse(settings.contains("从备份 ZIP 恢复"))
        assertFalse(settings.contains("换机备份与恢复"))

        val container = appSourceFile("io/mixread/app/di/MixReadAppContainer.kt").readText(Charsets.UTF_8)
        assertFalse(container.contains("DeviceMigrationBackup"))
        assertFalse(container.contains("exportDeviceBackup"))
        assertFalse(container.contains("importDeviceBackup"))
    }

    @Test
    fun toggleBookmarkUsesPhysicalFeedbackWithZeroToastBubbles() {
        val reader = appSourceFile("io/mixread/app/ui/reader/ReaderActivity.kt").readText(Charsets.UTF_8)
        val start = reader.indexOf("private fun toggleBookmark()")
        assertTrue("toggleBookmark() must exist", start >= 0)
        val body = reader.substring(start, (start + 900).coerceAtMost(reader.length))
        assertFalse("toggleBookmark() must not emit Toast bubbles", body.contains("Toast.makeText"))
    }

    @Test
    fun selectingDarkPresetsAutomaticallyEnablesDarkModeAndLightPresetsDisableIt() {
        val day = MixReadPrefsState(themeId = "warm_white", isDark = false)
        val oled = applyPresetToPrefs(day, ReaderPaperPresets.find("oled_black"))
        assertTrue(oled.isDark)

        val slate = applyPresetToPrefs(day, ReaderPaperPresets.find("slate_night"))
        assertTrue(slate.isDark)

        val backToLight = applyPresetToPrefs(oled, ReaderPaperPresets.find("mixread"))
        assertFalse(backToLight.isDark)
    }

    @Test
    fun englishAccentRowIsGatedByChineseToEnglishLanguagePair() {
        val sheet = appSourceFile("io/mixread/app/ui/mixread/MixReadSettingsSheet.kt").readText(Charsets.UTF_8)
        assertTrue(sheet.contains("MixReadLocaleMapper.isChineseToEnglishPair(prefs.languagePair)"))
    }

    private fun sampleQuizCard(
        wordId: String = "moreover",
        source: String = "的",
        target: String = "moreover",
        novelSnippet: String = "又粗又笨的开裂",
        familiar: Boolean = false,
        isReinforcement: Boolean = false,
    ): StudyQuizCard = StudyQuizCard(
        attemptId = "swipe:1000:0:$wordId",
        wordId = wordId,
        target = target,
        source = source,
        reading = "/mɔːrˈoʊvər/",
        ipaUk = "/mɔːˈrəʊvər/",
        tier = 3,
        correctMeaning = "而且；此外",
        options = listOf(
            StudyQuizOption("$wordId:d:0", "或者", false),
            StudyQuizOption(wordId, "而且；此外", true),
            StudyQuizOption("$wordId:d:1", "因为", false),
            StudyQuizOption("$wordId:d:2", "虽然", false),
        ),
        novelSnippet = novelSnippet,
        maskedSnippet = StudySwipeQuizEngine.maskSourceInSnippet(novelSnippet, source, target),
        bookTitle = "故乡",
        chapterTitle = "故乡",
        fromEncounter = true,
        familiar = familiar,
        isReinforcement = isReinforcement,
    )

    @Test
    fun studyQuizProgressiveContextAndSnippetSpacingContract() {
        assertFalse(sampleQuizCard(familiar = true, novelSnippet = "又粗又笨的开裂").defaultShowContext)
        assertTrue(sampleQuizCard(familiar = false, novelSnippet = "又粗又笨的开裂").defaultShowContext)
        assertFalse(sampleQuizCard(familiar = false, novelSnippet = "").defaultShowContext)

        assertEquals(
            "又粗又笨 moreover 开裂",
            StudySwipeQuizEngine.maskSourceInSnippet("又粗又笨的开裂", "的", "moreover"),
        )
        assertEquals(
            "紫色的 round face，头戴毡帽",
            StudySwipeQuizEngine.maskSourceInSnippet("紫色的圆脸，头戴毡帽", "圆脸", "round face"),
        )

        val longParagraph = "前面是很长很长的一句话，这里只是铺垫说明背景。${"漫长的冬夜里".repeat(12)}他突然抬头看见故乡的灯光仍在闪烁。后面还有另一句。"
        val clipped = StudySwipeQuizEngine.clipSingleSentence(longParagraph, "故乡")
        assertTrue(clipped.contains("故乡"))
        assertTrue(clipped.length <= StudySwipeQuizEngine.MAX_SNIPPET_CHARS)
        assertEquals(90, StudySwipeQuizEngine.MAX_SNIPPET_CHARS)
    }

    @Test
    fun studyQuizReinforcementIsCappedAndFirstAnswerOnlyGraded() {
        val card = sampleQuizCard()
        val reinforcement = StudySwipeQuizEngine.createReinforcementCard(card, emptySet())
        assertNotNull(reinforcement)
        assertTrue(reinforcement!!.isReinforcement)
        assertFalse(reinforcement.familiar)
        assertEquals("${card.attemptId}:recheck", reinforcement.attemptId)
        assertNull(StudySwipeQuizEngine.createReinforcementCard(card, setOf(card.wordId)))
        assertNull(StudySwipeQuizEngine.createReinforcementCard(reinforcement, emptySet()))

        val base = MixReadWordProgress(exposures = 3, correct = 1, streak = 0, familiar = false)
        for (action in listOf(
            StudySwipeAction.CHOICE_CORRECT,
            StudySwipeAction.CHOICE_WRONG,
            StudySwipeAction.SWIPE_LEFT_UNFAMILIAR,
        )) {
            val (updated, shouldMute) = StudySwipeQuizEngine.applyDecision(
                current = base,
                action = action,
                attemptId = "recheck:$action",
                nowMillis = 20_000L,
                isReinforcement = true,
            )
            assertEquals("Reinforcement action $action must not alter progress", base, updated)
            assertFalse(shouldMute)
        }

        val (mastered, muted) = StudySwipeQuizEngine.applyDecision(
            current = base,
            action = StudySwipeAction.SWIPE_RIGHT_TOO_EASY,
            attemptId = "recheck:easy",
            nowMillis = 30_000L,
            isReinforcement = true,
        )
        assertTrue(mastered.familiar)
        assertTrue(muted)
    }

    @Test
    fun reviewPolicyReinforcementCapAndSafeGradingContract() {
        val item = MixReadReviewItem(
            attemptId = "session:100:0:w1",
            wordId = "w1",
            context = "我冒了严寒回到故乡。",
            bookTitle = "故乡",
            chapterTitle = "故乡",
            mode = MixReadReviewMode.CONTEXT_REPLAY,
            tapped = true,
        )
        val reItem = MixReadReviewPolicy.createReinforcementItem(item, emptySet())
        assertNotNull(reItem)
        assertTrue(reItem!!.isReinforcement)
        assertFalse(reItem.familiar)
        assertEquals("${item.attemptId}:recheck", reItem.attemptId)
        assertNull(MixReadReviewPolicy.createReinforcementItem(item, setOf("w1")))
        assertNull(MixReadReviewPolicy.createReinforcementItem(reItem, emptySet()))

        val base = MixReadWordProgress(exposures = 2, correct = 0, streak = 0, familiar = false)
        assertEquals(
            base,
            MixReadReviewPolicy.gradeReinforcementSafe(
                current = base,
                known = true,
                attemptId = "re-hit",
                nowMillis = 10_000L,
                isReinforcement = true,
            ),
        )
        assertEquals(
            base,
            MixReadReviewPolicy.gradeReinforcementSafe(
                current = base,
                known = false,
                attemptId = "re-miss",
                nowMillis = 10_000L,
                isReinforcement = true,
            ),
        )
        assertEquals(
            MixReadReviewPolicy.grade(base, true, "first-hit", 10_000L),
            MixReadReviewPolicy.gradeReinforcementSafe(
                current = base,
                known = true,
                attemptId = "first-hit",
                nowMillis = 10_000L,
                isReinforcement = false,
            ),
        )
    }

    @Test
    fun sessionTrackerReceiptDismissCycleReturnsToReading() {
        val tracker = MixReadSessionTracker()
        val receipt = tracker.completeReview(
            reviewedCount = 4,
            newFamiliarCount = 2,
            recognizedCount = 3,
            nowMillis = 50_000L,
        )
        val state = tracker.currentState
        assertTrue(state is InvitationState.Receipt)
        assertEquals(receipt, (state as InvitationState.Receipt).receipt)

        val dismissed = tracker.dismissReceipt()
        assertEquals(InvitationState.Reading, dismissed)
        assertEquals(InvitationState.Reading, tracker.currentState)
    }
}
