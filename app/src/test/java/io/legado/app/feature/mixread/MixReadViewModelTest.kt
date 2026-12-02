package io.legado.app.feature.mixread

import androidx.lifecycle.ViewModelStore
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MixReadViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { store.clear(); Dispatchers.resetMain() }

    private fun create(gateway: FakeGateway): MixReadViewModel = MixReadViewModel(gateway).also {
        store.put("mixread", it)
    }

    @Test fun defaultsAndManualPronunciationDoNotDependOnAutoSpeak() = runTest(dispatcher) {
        val vm = create(FakeGateway())
        val effects = mutableListOf<MixReadEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }
        runCurrent()
        assertFalse(vm.uiState.value.draft.autoSpeak)
        vm.onIntent(MixReadIntent.OpenWord("dust", "灰尘落在桌上。"))
        assertNotNull(vm.uiState.value.word)
        assertTrue(effects.isEmpty())
        vm.onIntent(MixReadIntent.SpeakWord)
        assertEquals(listOf(MixReadEffect.Speak("dust")), effects)
        vm.onIntent(MixReadIntent.DismissWord)
        assertNull(vm.uiState.value.word)
        assertEquals(MixReadEffect.StopSpeech, effects.last())
    }

    @Test fun autoSpeakIsEmittedOncePerTapAndNeverOnStateObservation() = runTest(dispatcher) {
        val vm = create(FakeGateway(MixReadSettings(autoSpeak = true)))
        val effects = mutableListOf<MixReadEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }
        runCurrent()
        vm.onIntent(MixReadIntent.OpenWord("patient", "他保持耐心，等在门外。"))
        runCurrent()
        repeat(5) { assertEquals("patience", vm.uiState.value.word?.english) }
        assertEquals(1, effects.filterIsInstance<MixReadEffect.Speak>().size)
        vm.onIntent(MixReadIntent.OpenWord("patient", "他保持耐心，等在门外。"))
        assertEquals(2, effects.filterIsInstance<MixReadEffect.Speak>().size)
    }

    @Test fun saveIsAtomicAndRelayoutIsDurableUntilAcknowledged() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        runCurrent()
        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.EditDraft(vm.uiState.value.draft.copy(
            level = 3, hints = false, domain = "technical", protectedWords = "沈砚，旧书楼\n沈砚, 水道",
        )))
        vm.onIntent(MixReadIntent.SaveSettings)
        vm.onIntent(MixReadIntent.SaveSettings)
        runCurrent()
        assertEquals(1, gateway.updateCalls)
        assertEquals(setOf("沈砚", "旧书楼", "水道"), gateway.currentSettings.protectedWords)
        assertEquals(3, gateway.currentSettings.level)
        assertFalse(gateway.currentSettings.hints)
        assertEquals("technical", gateway.currentSettings.domain)
        assertFalse(vm.uiState.value.settingsVisible)
        assertEquals(1L, vm.uiState.value.relayoutRevision)
        assertEquals(0L, vm.uiState.value.appliedRelayoutRevision)
        vm.onIntent(MixReadIntent.RelayoutApplied(1))
        assertEquals(1L, vm.uiState.value.appliedRelayoutRevision)
    }

    @Test fun autoSpeakSettingAloneDoesNotInvalidateReadingLayout() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        runCurrent()
        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.EditDraft(vm.uiState.value.draft.copy(autoSpeak = true)))
        vm.onIntent(MixReadIntent.SaveSettings)
        runCurrent()
        assertTrue(gateway.currentSettings.autoSpeak)
        assertEquals(0L, vm.uiState.value.relayoutRevision)
    }

    @Test fun hintAppearanceChangesSaveTogetherAndEachInvalidatesThePage() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = create(gateway)
        runCurrent()
        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.EditDraft(vm.uiState.value.draft.copy(hintScale = 0.55f)))
        vm.onIntent(MixReadIntent.SaveSettings)
        runCurrent()
        assertEquals(0.55f, gateway.currentSettings.hintScale, 0.0001f)
        assertEquals(0.02f, gateway.currentSettings.hintSpacingEm, 0.0001f)
        assertEquals(1L, vm.uiState.value.relayoutRevision)

        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.EditDraft(vm.uiState.value.draft.copy(hintSpacingEm = 0.18f)))
        vm.onIntent(MixReadIntent.SaveSettings)
        runCurrent()
        assertEquals(0.55f, gateway.currentSettings.hintScale, 0.0001f)
        assertEquals(0.18f, gateway.currentSettings.hintSpacingEm, 0.0001f)
        assertEquals(2L, vm.uiState.value.relayoutRevision)
        assertEquals(2, gateway.updateCalls)
    }

    @Test fun cancellingHintAppearanceAndItsResetNeverSaves() = runTest(dispatcher) {
        val initial = MixReadSettings(hintScale = 0.55f, hintSpacingEm = 0.18f)
        val gateway = FakeGateway(initial)
        val vm = create(gateway)
        runCurrent()
        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.EditDraft(vm.uiState.value.draft.copy(hintScale = 0.30f, hintSpacingEm = 0f)))
        vm.onIntent(MixReadIntent.DismissSettings)
        vm.onIntent(MixReadIntent.OpenSettings)
        assertEquals(MixReadSettingsDraft.from(initial), vm.uiState.value.draft)

        vm.onIntent(MixReadIntent.ResetHintAppearance)
        assertEquals(0.40f, vm.uiState.value.draft.hintScale, 0.0001f)
        assertEquals(0.02f, vm.uiState.value.draft.hintSpacingEm, 0.0001f)
        vm.onIntent(MixReadIntent.DismissSettings)
        vm.onIntent(MixReadIntent.OpenSettings)
        assertEquals(MixReadSettingsDraft.from(initial), vm.uiState.value.draft)
        assertEquals(initial, gateway.currentSettings)
        assertEquals(0, gateway.updateCalls)
        assertEquals(0L, vm.uiState.value.relayoutRevision)
    }

    @Test fun hintResetSavesOnlyHintAppearanceAndSurvivesReopening() = runTest(dispatcher) {
        val initial = MixReadSettings(
            level = 3, hints = false, autoSpeak = true, protectedWords = setOf("旧钟楼"),
            reviewMinutes = 12, hintScale = 0.60f, hintSpacingEm = 0.25f,
        )
        val gateway = FakeGateway(initial)
        val vm = create(gateway)
        runCurrent()
        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.ResetHintAppearance)
        val expected = initial.copy(hintScale = 0.40f, hintSpacingEm = 0.02f)
        assertEquals(MixReadSettingsDraft.from(expected), vm.uiState.value.draft)
        assertEquals(initial, gateway.currentSettings)
        vm.onIntent(MixReadIntent.SaveSettings)
        runCurrent()
        assertEquals(expected, gateway.currentSettings)
        assertEquals(1L, vm.uiState.value.relayoutRevision)
        vm.onIntent(MixReadIntent.OpenSettings)
        assertEquals(MixReadSettingsDraft.from(expected), vm.uiState.value.draft)
    }

    @Test fun hintAppearanceRejectsNonFiniteValuesAndBoundsUnsafeInputs() {
        val invalid = MixReadSettingsDraft(hintScale = Float.NaN, hintSpacingEm = Float.POSITIVE_INFINITY).toSettings()
        assertEquals(0.40f, invalid.hintScale, 0.0001f)
        assertEquals(0.02f, invalid.hintSpacingEm, 0.0001f)
        val bounded = MixReadSettingsDraft(hintScale = 8f, hintSpacingEm = -5f).toSettings()
        assertEquals(0.60f, bounded.hintScale, 0.0001f)
        assertEquals(0f, bounded.hintSpacingEm, 0.0001f)
    }

    @Test fun failedSaveRetainsDraftAndAllowsRetry() = runTest(dispatcher) {
        val gateway = FakeGateway().apply { fail = true }
        val vm = create(gateway)
        runCurrent()
        vm.onIntent(MixReadIntent.OpenSettings)
        vm.onIntent(MixReadIntent.EditDraft(vm.uiState.value.draft.copy(level = 4)))
        vm.onIntent(MixReadIntent.SaveSettings)
        runCurrent()
        assertTrue(vm.uiState.value.settingsVisible)
        assertFalse(vm.uiState.value.saving)
        assertEquals(4, vm.uiState.value.draft.level)
        assertEquals(MixReadNotice.SAVE_FAILED, vm.uiState.value.notice)
        assertEquals(1, gateway.currentSettings.level)
        gateway.fail = false
        vm.onIntent(MixReadIntent.SaveSettings)
        runCurrent()
        assertEquals(4, gateway.currentSettings.level)
        assertFalse(vm.uiState.value.settingsVisible)
    }

    @Test fun disabledOrUnknownTokensCannotOpenOrSpeak() = runTest(dispatcher) {
        val vm = create(FakeGateway(MixReadSettings(enabled = false, autoSpeak = true)))
        val effects = mutableListOf<MixReadEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }
        runCurrent()
        vm.onIntent(MixReadIntent.OpenWord("dust", "灰尘"))
        vm.onIntent(MixReadIntent.OpenWord("missing", "灰尘"))
        vm.onIntent(MixReadIntent.SpeakWord)
        assertNull(vm.uiState.value.word)
        assertTrue(effects.isEmpty())
    }

    @Test fun missingVoiceShowsAnExplicitNoticeAndKeepsDefinitionOpen() = runTest(dispatcher) {
        val vm = create(FakeGateway())
        runCurrent()
        vm.onIntent(MixReadIntent.OpenWord("dust", "灰尘"))
        vm.onIntent(MixReadIntent.SpeechFailed(unavailable = true))
        assertEquals(MixReadNotice.VOICE_UNAVAILABLE, vm.uiState.value.notice)
        assertEquals("dust", vm.uiState.value.word?.english)
    }

    @Test fun contextUsesOneShortSentenceAndKeepsTheTappedPhrase() {
        assertEquals("他拂去灰尘。", mixReadContext("门开了。他拂去灰尘。窗外雨停。", "灰尘", "dust"))
        val long = "😀".repeat(90) + "灰尘" + "长".repeat(100) + "。"
        val excerpt = mixReadContext(long, "灰尘", "dust")
        assertTrue(excerpt.length <= 90)
        assertTrue(excerpt.contains("灰尘"))
        assertFalse(excerpt.first().isLowSurrogate())
        assertFalse(excerpt.last().isHighSurrogate())
    }

    @Test fun contextUsesClickedOccurrenceWhenTheSameChineseWordAppearsEarlier() {
        val context = "  灰尘仍在门外。桌上的灰尘被拂去。"
        val clickedOffset = context.lastIndexOf("灰尘")
        assertEquals("桌上的灰尘被拂去。", mixReadContext(context, "灰尘", "dust", clickedOffset))
    }

    private class FakeGateway(initial: MixReadSettings = MixReadSettings()) : MixReadSettingsGateway {
        override val settings = MutableStateFlow(initial)
        override val currentSettings get() = settings.value
        override val wordStates = MutableStateFlow<Map<String, MixReadWordState>>(emptyMap())
        override val reviewState = MutableStateFlow(MixReadReviewState())
        var updateCalls = 0
        var fail = false
        override suspend fun update(transform: (MixReadSettings) -> MixReadSettings) {
            updateCalls++
            if (fail) error("storage unavailable")
            settings.update(transform)
        }
        override suspend fun updateWordState(wordId: String, transform: (MixReadWordState) -> MixReadWordState) {
            wordStates.update { it + (wordId to transform(it[wordId] ?: MixReadWordState())) }
        }
        override suspend fun updateReviewState(transform: (MixReadReviewState) -> MixReadReviewState) {
            reviewState.update(transform)
        }
    }
}
