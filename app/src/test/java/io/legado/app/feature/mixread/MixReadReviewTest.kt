package io.legado.app.feature.mixread

import androidx.lifecycle.ViewModelStore
import io.legado.app.platform.mixread.allocateMixReadDwell
import io.legado.app.mixread.MixReadLexicon
import io.legado.app.domain.mixread.MixReadReviewItem
import io.legado.app.domain.mixread.MixReadReviewProgress
import io.legado.app.domain.mixread.MixReadSettings
import io.legado.app.domain.mixread.MixReadSettingsGateway
import io.legado.app.domain.mixread.MixReadWordState
import io.legado.app.domain.mixread.MixReadReviewState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MixReadReviewTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { store.clear(); Dispatchers.resetMain() }
    private fun create(gateway: FakeGateway) = MixReadViewModel(gateway).also { store.put("review", it) }
    private fun reading(key: String = "book:0:0:today", prompt: Boolean = true) = MixReadIntent.RecordPageReading(
        key, 50, 60.0,
        listOf(MixReadVisibleWord("dust", "灰尘落在地上。", 60.0),
            MixReadVisibleWord("clue", "这是一个线索。", 60.0),
            MixReadVisibleWord("trace", "门上留着痕迹。", 60.0)),
        nowMillis = 1_000_000L, allowReviewPrompt = prompt,
    )

    @Test fun unequalPagesShareObservedTimeByReadingCost() {
        val weights = listOf(399 / 15.0, 333 / 15.0)
        val slow = allocateMixReadDwell(weights, 50.0)
        assertEquals(50.0, slow.sum(), 0.000001)
        assertTrue(MixReadReviewPolicy.qualifiedPage(399, slow[0]))
        assertTrue(MixReadReviewPolicy.qualifiedPage(333, slow[1]))
        val skim = allocateMixReadDwell(weights, 20.0)
        assertFalse(MixReadReviewPolicy.qualifiedPage(399, skim[0]))
        assertFalse(MixReadReviewPolicy.qualifiedPage(333, skim[1]))
    }

    @Test fun curatedReviewOptionsAreDistinctAndStable() {
        for (id in listOf("gradually", "bitter-cold", "bleak", "cabin", "dust")) {
            val progress = MixReadReviewProgress(MixReadReviewItem("attempt:$id", id, ""))
            val card = MixReadReviewPolicy.card(progress)!!
            assertEquals(4, card.options.map { it.meaning }.distinct().size)
            assertEquals(1, card.options.count { it.wordId == id })
            assertEquals(card, MixReadReviewPolicy.card(progress))
        }
        val gradual = MixReadReviewPolicy.card(MixReadReviewProgress(MixReadReviewItem("a", "gradually", "")))!!
        assertEquals("渐渐地；逐步地", gradual.correctMeaning)
        assertTrue(gradual.options.any { it.meaning == "立刻" })
    }

    @Test fun everyWordKeepsAStableAnswerAndFourUniqueOptions() {
        for (word in MixReadLexicon.entries) {
            val item = MixReadReviewItem("persisted:${word.id}", word.id, "正文：${word.zh}")
            val question = MixReadReviewPolicy.card(MixReadReviewProgress(item))
            assertNotNull("Missing card for ${word.id} (${word.domain}/${word.pos})", question)
            val card = question!!
            assertEquals(word.en, card.english)
            assertEquals(4, card.options.size)
            assertEquals(4, card.options.map { it.meaning }.distinct().size)
            assertEquals(4, card.options.map { it.wordId }.distinct().size)
            assertEquals(card.correctMeaning, card.options.single { it.wordId == word.id }.meaning)
            assertEquals(card, MixReadReviewPolicy.card(MixReadReviewProgress(item)))
            val correction = MixReadReviewPolicy.card(MixReadReviewProgress(item, "correction", false))!!
            assertEquals(card.options, correction.options)
            assertEquals(card.correctMeaning, correction.correctMeaning)
        }
    }

    @Test fun observedNarrativeOptionsKeepTheirContextualSense() {
        for ((id, expected) in listOf("wrinkles" to "皱纹", "blurry" to "模糊的")) {
            val card = MixReadReviewPolicy.card(MixReadReviewProgress(MixReadReviewItem("old:$id", id)))!!
            assertEquals(expected, card.correctMeaning)
        }
    }

    @Test fun removedPackDoesNotBlockReviewOrDeletePriorLearning() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val removed = "uninstalled-pack:missing"
        val history = MixReadWordState(exposures = 3)
        gateway.updateWordState(removed) { history }
        gateway.updateReviewState {
            it.copy(
                current = MixReadReviewProgress(MixReadReviewItem("old", removed)),
                queue = listOf(MixReadReviewItem("available", "dust")),
                total = 2,
            )
        }
        val vm = create(gateway)
        vm.onIntent(MixReadIntent.ResumeReview)
        runCurrent()

        assertEquals("dust", vm.uiState.value.review?.wordId)
        assertEquals(1, gateway.reviewState.value.total)
        assertEquals(history, gateway.wordStates.value[removed])
    }

    @Test fun fastBrowsingAndShortWordVisibilityNeverBecomeExposures() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading().copy(originalChineseChars = 650, foregroundSeconds = 4.0))
        runCurrent()
        assertTrue(gateway.wordStates.value.isEmpty())
        assertEquals(0.0, gateway.reviewState.value.effectiveSeconds, 0.0)
        vm.onIntent(reading().copy(visibleWords = listOf(MixReadVisibleWord("dust", "灰尘", 1.9))))
        runCurrent()
        assertTrue(gateway.wordStates.value.isEmpty())
        assertFalse(vm.uiState.value.reviewVisible)
    }

    @Test fun eachPageIsCreditedOnceAndDoesNotChangeManualLevel() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading(prompt = false))
        vm.onIntent(reading(prompt = false))
        runCurrent()
        assertEquals(1, gateway.wordStates.value["dust"]?.exposures)
        assertEquals(60.0, gateway.reviewState.value.effectiveSeconds, 0.0)
        assertEquals(1, gateway.reviewState.value.creditedPageKeys.size)
        assertEquals(1, gateway.currentSettings.level)
        assertFalse(vm.uiState.value.reviewVisible)
    }

    @Test fun threeDueWordsAppearOnlyAtANewQualifiedPageBoundaryWithFourChineseOptions() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading(prompt = false)); runCurrent()
        assertFalse(vm.uiState.value.reviewVisible)
        vm.onIntent(reading("book:0:60:today")); runCurrent()
        val card = vm.uiState.value.review!!
        assertTrue(vm.uiState.value.reviewVisible)
        assertEquals(3, gateway.reviewState.value.total)
        assertEquals(4, card.options.size)
        assertEquals(4, card.options.map { it.meaning }.distinct().size)
        assertEquals(1, card.options.count { it.wordId == card.wordId })
        assertEquals("question", card.phase)
    }

    @Test fun initialCorrectAnswerGradesOnceAndSchedulesAnotherDay() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading()); runCurrent()
        val id = vm.uiState.value.review!!.wordId
        vm.onIntent(MixReadIntent.AnswerReview(id))
        vm.onIntent(MixReadIntent.AnswerReview(id)); runCurrent()
        val graded = gateway.wordStates.value[id]!!
        assertEquals(1, graded.correct)
        assertEquals(1, graded.streak)
        assertFalse(graded.familiar)
        assertEquals(MixReadReviewPolicy.DAY, graded.intervalMillis)
        assertEquals("revealed", vm.uiState.value.review!!.phase)
        vm.onIntent(MixReadIntent.AnswerReview(id)); runCurrent()
        assertEquals(graded, gateway.wordStates.value[id])
    }

    @Test fun wrongAnswerMustBeCorrectedAndCorrectionNeverUpgradesMastery() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading()); runCurrent()
        val card = vm.uiState.value.review!!
        vm.onIntent(MixReadIntent.AnswerReview(card.options.first { it.wordId != card.wordId }.wordId)); runCurrent()
        val failed = gateway.wordStates.value[card.wordId]!!
        assertEquals(0, failed.correct)
        assertEquals(600_000L, failed.intervalMillis)
        assertEquals(false, vm.uiState.value.review!!.answeredCorrect)
        vm.onIntent(MixReadIntent.ContinueReview); runCurrent()
        assertEquals("correction", vm.uiState.value.review!!.phase)
        vm.onIntent(MixReadIntent.AnswerReview(card.wordId)); runCurrent()
        assertEquals(failed, gateway.wordStates.value[card.wordId])
        assertEquals(1, gateway.reviewState.value.queue.count { it.wordId == card.wordId && it.remedial })
        assertEquals(4, gateway.reviewState.value.total)
    }

    @Test fun incorrectCorrectionRevealsAgainWithoutSchedulingOrBypassingTheCard() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading()); runCurrent()
        val card = vm.uiState.value.review!!
        vm.onIntent(MixReadIntent.AnswerReview(null)); runCurrent()
        vm.onIntent(MixReadIntent.ContinueReview); runCurrent()
        val failed = gateway.wordStates.value[card.wordId]
        vm.onIntent(MixReadIntent.AnswerReview(card.options.first { it.wordId != card.wordId }.wordId)); runCurrent()
        assertEquals("revealed", vm.uiState.value.review!!.phase)
        assertEquals(card.attemptId, vm.uiState.value.review!!.attemptId)
        assertEquals(failed, gateway.wordStates.value[card.wordId])
        vm.onIntent(MixReadIntent.ContinueReview); runCurrent()
        assertEquals("correction", vm.uiState.value.review!!.phase)
    }

    @Test fun skipAndProcessRecreationPreserveQuestionCorrectionAndQueue() = runTest(dispatcher) {
        val gateway = FakeGateway()
        var vm = create(gateway)
        vm.onIntent(reading()); runCurrent()
        vm.onIntent(MixReadIntent.AnswerReview(null)); runCurrent()
        vm.onIntent(MixReadIntent.ContinueReview); runCurrent()
        val progress = gateway.reviewState.value.current
        val queue = gateway.reviewState.value.queue
        vm.onIntent(MixReadIntent.SkipReview); runCurrent()
        assertFalse(vm.uiState.value.reviewVisible)
        assertEquals(progress, gateway.reviewState.value.current)
        assertEquals(queue, gateway.reviewState.value.queue)
        assertTrue(gateway.reviewState.value.promptCooldownUntilMillis > 0)
        vm = create(gateway); runCurrent()
        assertFalse(vm.uiState.value.reviewVisible)
        assertTrue(vm.uiState.value.reviewPending)
        vm.onIntent(MixReadIntent.ResumeReview); runCurrent()
        assertTrue(vm.uiState.value.reviewVisible)
        assertEquals("correction", vm.uiState.value.review!!.phase)
        assertEquals(progress!!.item.attemptId, vm.uiState.value.review!!.attemptId)
    }

    @Test fun remedialAttemptsAreFiniteAndCannotInstantlyReverseFailedMastery() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading()); runCurrent()
        var answered = 0
        while (vm.uiState.value.review != null && answered < 10) {
            val card = vm.uiState.value.review!!
            vm.onIntent(MixReadIntent.AnswerReview(null)); runCurrent()
            vm.onIntent(MixReadIntent.ContinueReview); runCurrent()
            vm.onIntent(MixReadIntent.AnswerReview(card.wordId)); runCurrent()
            answered++
        }
        assertEquals(6, answered)
        assertNull(gateway.reviewState.value.current)
        assertTrue(gateway.reviewState.value.queue.isEmpty())
        assertFalse(vm.uiState.value.reviewVisible)
        assertTrue(gateway.wordStates.value.values.all { it.correct == 0 && !it.familiar })
    }

    @Test fun firstPersistedGradeSurvivesAReviewProgressSaveFailure() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading()); runCurrent()
        val card = vm.uiState.value.review!!
        gateway.failReview = true
        vm.onIntent(MixReadIntent.AnswerReview(null)); runCurrent()
        assertEquals(MixReadNotice.REVIEW_SAVE_FAILED, vm.uiState.value.notice)
        assertEquals("question", vm.uiState.value.review!!.phase)
        val failed = gateway.wordStates.value[card.wordId]
        gateway.failReview = false
        vm.onIntent(MixReadIntent.AnswerReview(card.wordId)); runCurrent()
        assertEquals(failed, gateway.wordStates.value[card.wordId])
        assertEquals(false, vm.uiState.value.review!!.answeredCorrect)
    }

    @Test fun reviewVoiceDefaultsOnCanBeDisabledAndManualPlaybackRemainsAvailable() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        val effects = mutableListOf<MixReadEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }
        vm.onIntent(reading()); runCurrent()
        assertTrue(effects.any { it is MixReadEffect.Speak })
        vm.onIntent(MixReadIntent.SetReviewVoice(false)); runCurrent()
        assertFalse(gateway.currentSettings.reviewVoice)
        assertFalse(vm.uiState.value.reviewVoice)
        effects.clear()
        vm.onIntent(MixReadIntent.SkipReview); runCurrent(); effects.clear()
        vm.onIntent(MixReadIntent.ResumeReview); runCurrent()
        assertFalse(effects.any { it is MixReadEffect.Speak })
        vm.onIntent(MixReadIntent.SpeakReview)
        assertTrue(effects.any { it is MixReadEffect.Speak })
        assertEquals(0L, vm.uiState.value.relayoutRevision)
    }

    @Test fun disabledReviewRetainsDataWithoutShowingCardsOrChangingDensity() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        vm.onIntent(reading()); runCurrent()
        val progress = gateway.reviewState.value.current
        gateway.update { it.copy(reviewEnabled = false) }; runCurrent()
        vm.onIntent(MixReadIntent.ResumeReview); runCurrent()
        assertFalse(vm.uiState.value.reviewVisible)
        assertFalse(vm.uiState.value.reviewAllowed)
        assertEquals(progress, gateway.reviewState.value.current)
        assertEquals(1, gateway.currentSettings.level)
        assertEquals(0L, vm.uiState.value.relayoutRevision)
    }

    @Test fun pageLedgerAndPendingContextsStayBounded() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        repeat(300) { vm.onIntent(reading("page:$it", prompt = false)) }
        runCurrent()
        assertEquals(MixReadReviewPolicy.MAX_PAGE_KEYS, gateway.reviewState.value.creditedPageKeys.size)
        assertTrue(gateway.reviewState.value.pendingWords.size <= 39)
        assertEquals(300, gateway.wordStates.value["dust"]?.exposures)
        assertTrue(gateway.reviewState.value.effectiveSeconds <= 3600.0)
    }

    @Test fun gradingIsIdempotentAndTwoIndependentSuccessfulRecallsCanBecomeFamiliar() {
        val one = MixReadReviewPolicy.grade(MixReadWordState(exposures = 3), true, "attempt-1", 100)
        assertEquals(one, MixReadReviewPolicy.grade(one, false, "attempt-1", 200))
        val two = MixReadReviewPolicy.grade(one, true, "attempt-2", 200)
        assertTrue(two.familiar)
        assertEquals(2, two.correct)
        val failed = MixReadReviewPolicy.grade(two, false, "attempt-3", 300)
        assertFalse(failed.familiar)
        assertEquals(0, failed.streak)
        val remedial = MixReadReviewPolicy.grade(failed, true, "attempt-3:remedial", 400, remedial = true)
        assertFalse(remedial.familiar)
        assertEquals(failed.correct, remedial.correct)
    }

    @Test fun exposureContextUsesTheVisibleOccurrenceInsteadOfAnEarlierSameWord() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        val body = "窗边的灰尘没有动。门锁上积着薄薄的灰尘，他伸手拂去。"
        vm.onIntent(reading(prompt = false).copy(visibleWords = listOf(
            MixReadVisibleWord("dust", body, 60.0, body.lastIndexOf("灰尘")),
        )))
        runCurrent()
        assertEquals("门锁上积着薄薄的灰尘，他伸手拂去。", gateway.reviewState.value.pendingWords["dust"])
        assertEquals(1, gateway.wordStates.value["dust"]?.exposures)
    }

    @Test fun exposureContextOffsetCanDisambiguateATitleFromTheSameBodyWord() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        val context = "第一章 门上的灰尘。雨停了。门锁上积着薄薄的灰尘，他伸手拂去。"
        vm.onIntent(reading(prompt = false).copy(visibleWords = listOf(
            MixReadVisibleWord("dust", context, 60.0, context.lastIndexOf("灰尘")),
        )))
        runCurrent()
        assertEquals("门锁上积着薄薄的灰尘，他伸手拂去。", gateway.reviewState.value.pendingWords["dust"])
    }

    @Test fun quickEnableAppliesVocabularyAndKeepsReadingPreferences() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val previous = MixReadSettings(enabled = false, level = 2, protectedWords = setOf("方宁"))
        gateway.settings.value = previous
        val vm = create(gateway)
        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.EditDraft(vm.uiState.value.draft.copy(domain = "novel-daily")))
        vm.onIntent(MixReadIntent.EnableAndApply)
        runCurrent()

        assertEquals(previous.copy(enabled = true, domain = "novel-daily"), gateway.currentSettings)
        assertFalse(vm.uiState.value.settingsVisible)
        assertTrue(vm.uiState.value.persistedEnabled)
        assertEquals(1L, vm.uiState.value.relayoutRevision)
    }

    @Test fun failedQuickEnableKeepsTheSheetAvailableForRetry() = runTest(dispatcher) {
        val gateway = FakeGateway()
        gateway.settings.value = MixReadSettings(enabled = false)
        gateway.failSettings = true
        val vm = create(gateway)
        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.EnableAndApply)
        runCurrent()

        assertTrue(vm.uiState.value.settingsVisible)
        assertFalse(vm.uiState.value.persistedEnabled)
        assertFalse(vm.uiState.value.saving)
        assertEquals(MixReadNotice.SAVE_FAILED, vm.uiState.value.notice)
        assertEquals(0L, vm.uiState.value.relayoutRevision)

        gateway.failSettings = false
        vm.onIntent(MixReadIntent.EnableAndApply)
        runCurrent()
        assertTrue(gateway.currentSettings.enabled)
        assertEquals(1L, vm.uiState.value.relayoutRevision)
    }

    private class FakeGateway : MixReadSettingsGateway {
        override val settings = MutableStateFlow(MixReadSettings(reviewMinutes = 1))
        override val currentSettings get() = settings.value
        override val wordStates = MutableStateFlow<Map<String, MixReadWordState>>(emptyMap())
        override val reviewState = MutableStateFlow(MixReadReviewState())
        var failReview = false
        var failSettings = false
        override suspend fun update(transform: (MixReadSettings) -> MixReadSettings) {
            if (failSettings) error("storage unavailable")
            settings.update(transform)
        }
        override suspend fun updateWordState(wordId: String, transform: (MixReadWordState) -> MixReadWordState) {
            wordStates.update { it + (wordId to transform(it[wordId] ?: MixReadWordState())) }
        }
        override suspend fun updateReviewState(transform: (MixReadReviewState) -> MixReadReviewState) {
            if (failReview) error("storage unavailable")
            reviewState.update(transform)
        }
    }
}
