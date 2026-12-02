package io.legado.app.feature.mixread

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.domain.mixread.MixReadSettings
import io.legado.app.domain.mixread.MixReadSettingsGateway
import io.legado.app.domain.mixread.MixReadReviewItem
import io.legado.app.domain.mixread.MixReadReviewProgress
import io.legado.app.domain.mixread.MixReadReviewState
import io.legado.app.domain.mixread.MixReadVocabulary
import io.legado.app.mixread.MixReadLexicon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class MixReadViewModel(private val settingsGateway: MixReadSettingsGateway) : ViewModel() {
    private val mutableState = MutableStateFlow(
        MixReadUiState(
            draft = MixReadSettingsDraft.from(settingsGateway.currentSettings),
            persistedEnabled = settingsGateway.currentSettings.enabled,
        ),
    )
    val uiState = mutableState.asStateFlow()
    private val mutableEffects = MutableSharedFlow<MixReadEffect>(extraBufferCapacity = 16)
    val effects = mutableEffects.asSharedFlow()
    private var lastSettings = settingsGateway.currentSettings
    private val reviewMutex = Mutex()

    init {
        viewModelScope.launch {
            settingsGateway.settings.collect { settings ->
                if (settings != lastSettings) {
                    val renderingChanged = settings.copy(
                        // Only speech/review preferences are layout-neutral;
                        // hint size and spacing must rebuild the visible page.
                        autoSpeak = lastSettings.autoSpeak,
                        reviewEnabled = lastSettings.reviewEnabled,
                        reviewVoice = lastSettings.reviewVoice,
                        reviewMinutes = lastSettings.reviewMinutes,
                    ) != lastSettings
                    lastSettings = settings
                    mutableState.update { state ->
                        state.copy(
                            draft = if (state.settingsVisible) state.draft else MixReadSettingsDraft.from(settings),
                            persistedEnabled = settings.enabled,
                            relayoutRevision = state.relayoutRevision + if (renderingChanged) 1 else 0,
                            word = null,
                            reviewVoice = settings.reviewVoice,
                            reviewAllowed = settings.enabled && settings.reviewEnabled,
                            reviewVisible = state.reviewVisible && settings.enabled && settings.reviewEnabled,
                        )
                    }
                    if (renderingChanged || !settings.enabled || !settings.reviewEnabled || !settings.reviewVoice) {
                        mutableEffects.tryEmit(MixReadEffect.StopSpeech)
                    }
                }
            }
        }
        viewModelScope.launch {
            settingsGateway.reviewState.collect { review -> publishReviewState(review) }
        }
    }

    fun onIntent(intent: MixReadIntent) {
        when (intent) {
            MixReadIntent.OpenSettings -> {
                mutableEffects.tryEmit(MixReadEffect.StopSpeech)
                mutableState.update { it.copy(
                    settingsVisible = true,
                    draft = MixReadSettingsDraft.from(settingsGateway.currentSettings),
                    word = null,
                    notice = null,
                    reviewVisible = false,
                ) }
            }
            MixReadIntent.DismissSettings -> if (!mutableState.value.saving) {
                mutableState.update { it.copy(
                    settingsVisible = false,
                    draft = MixReadSettingsDraft.from(settingsGateway.currentSettings),
                    notice = null,
                ) }
            }
            is MixReadIntent.EditDraft -> if (!mutableState.value.saving) {
                mutableState.update { it.copy(draft = intent.draft, notice = null) }
            }
            MixReadIntent.ResetHintAppearance -> if (!mutableState.value.saving) {
                mutableState.update { it.copy(
                    draft = it.draft.copy(
                        hintScale = MixReadSettings.DEFAULT_HINT_SCALE,
                        hintSpacingEm = MixReadSettings.DEFAULT_HINT_SPACING_EM,
                    ),
                    notice = null,
                ) }
            }
            MixReadIntent.SaveSettings -> saveSettings()
            MixReadIntent.EnableAndApply -> saveSettings(enable = true)
            is MixReadIntent.OpenWord -> {
                val word = MixReadLexicon.byId[intent.id] ?: return
                val settings = settingsGateway.currentSettings
                if (!settings.enabled || !MixReadLexicon.includes(MixReadVocabulary.resolve(settings.domain), word)) return
                if (mutableState.value.reviewVisible) mutableEffects.tryEmit(MixReadEffect.StopSpeech)
                mutableState.update { it.copy(
                    word = MixReadWordUiState(word.id, word.en, word.meaning, word.pos, word.phonetic,
                        mixReadContext(intent.context, word.zh, word.en, intent.contextOffset)),
                    notice = null,
                    reviewVisible = false,
                ) }
                // Triggered by a new tap only, never by composition or state collection.
                if (settingsGateway.currentSettings.autoSpeak) {
                    mutableEffects.tryEmit(MixReadEffect.Speak(word.en))
                }
            }
            MixReadIntent.DismissWord -> {
                mutableState.update { it.copy(word = null, notice = null) }
                mutableEffects.tryEmit(MixReadEffect.StopSpeech)
            }
            MixReadIntent.SpeakWord -> mutableState.value.word?.let {
                mutableEffects.tryEmit(MixReadEffect.Speak(it.english))
            }
            is MixReadIntent.SpeechFailed -> mutableState.update { it.copy(
                notice = if (intent.unavailable) MixReadNotice.VOICE_UNAVAILABLE else MixReadNotice.SPEECH_FAILED,
            ) }
            is MixReadIntent.RelayoutApplied -> mutableState.update { it.copy(
                appliedRelayoutRevision = maxOf(it.appliedRelayoutRevision, minOf(intent.revision, it.relayoutRevision)),
            ) }
            MixReadIntent.ClearNotice -> mutableState.update { it.copy(notice = null) }
            is MixReadIntent.RecordPageReading -> reviewTask(showBusy = false) { recordPageReading(intent) }
            MixReadIntent.ResumeReview -> reviewTask { resumeReview() }
            MixReadIntent.SkipReview -> reviewTask { skipReview() }
            is MixReadIntent.AnswerReview -> if (!mutableState.value.reviewBusy) reviewTask { answerReview(intent.optionId) }
            MixReadIntent.ContinueReview -> if (!mutableState.value.reviewBusy) reviewTask { continueReview() }
            MixReadIntent.SpeakReview -> mutableState.value.review?.let {
                mutableEffects.tryEmit(MixReadEffect.Speak(it.english))
            }
            is MixReadIntent.SetReviewVoice -> reviewTask {
                settingsGateway.update { it.copy(reviewVoice = intent.enabled) }
                if (intent.enabled) speakReviewIfEnabled() else mutableEffects.tryEmit(MixReadEffect.StopSpeech)
            }
        }
    }

    private fun saveSettings(enable: Boolean = false) {
        val state = mutableState.value
        if (state.saving || !state.settingsVisible) return
        mutableState.update { it.copy(saving = true, notice = null) }
        viewModelScope.launch {
            try {
                val saved = state.draft.toSettings()
                settingsGateway.update { current -> current.copy(
                    enabled = enable || saved.enabled, level = saved.level, hints = saved.hints,
                    autoSpeak = saved.autoSpeak, protectedWords = saved.protectedWords, domain = saved.domain,
                    reviewEnabled = saved.reviewEnabled, reviewVoice = saved.reviewVoice, reviewMinutes = saved.reviewMinutes,
                    hintScale = saved.hintScale, hintSpacingEm = saved.hintSpacingEm,
                ) }
                mutableState.update { it.copy(
                    settingsVisible = false,
                    draft = MixReadSettingsDraft.from(settingsGateway.currentSettings),
                    saving = false,
                ) }
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(saving = false) }
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(saving = false, notice = MixReadNotice.SAVE_FAILED) }
            }
        }
    }

    private fun publishReviewState(review: MixReadReviewState) {
        val card = review.current?.let(MixReadReviewPolicy::card)
        mutableState.update { it.copy(
            review = card,
            reviewPending = card != null || review.queue.any { it.wordId in MixReadLexicon.byId },
            reviewVisible = it.reviewVisible && card != null && settingsGateway.currentSettings.reviewEnabled,
            reviewVoice = settingsGateway.currentSettings.reviewVoice,
            reviewAllowed = settingsGateway.currentSettings.enabled && settingsGateway.currentSettings.reviewEnabled,
            reviewCompleted = review.completed,
            reviewTotal = review.total,
        ) }
    }

    /** All persistence is serialized; transient feedback remains best-effort. */
    private fun reviewTask(showBusy: Boolean = true, action: suspend () -> Unit) {
        if (showBusy) mutableState.update { it.copy(reviewBusy = true, notice = null) }
        viewModelScope.launch {
            try {
                reviewMutex.withLock { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(notice = MixReadNotice.REVIEW_SAVE_FAILED) }
            } finally {
                if (showBusy) mutableState.update { it.copy(reviewBusy = false) }
            }
        }
    }

    private suspend fun recordPageReading(reading: MixReadIntent.RecordPageReading) {
        val settings = settingsGateway.currentSettings
        val vocabulary = MixReadVocabulary.resolve(settings.domain)
        if (!settings.enabled || reading.pageKey.isBlank() ||
            !MixReadReviewPolicy.qualifiedPage(reading.originalChineseChars, reading.foregroundSeconds)) return
        var review = settingsGateway.reviewState.value
        if (reading.pageKey in review.creditedPageKeys) return
        val visible = reading.visibleWords.distinctBy { it.wordId }.filter { entry ->
            entry.visibleSeconds.isFinite() && entry.visibleSeconds >= MixReadReviewPolicy.MIN_WORD_VISIBLE_SECONDS &&
                entry.visibleSeconds <= reading.foregroundSeconds &&
                MixReadLexicon.byId[entry.wordId]?.let {
                    MixReadLexicon.includes(vocabulary, it) && it.level <= settings.level
                } == true
        }
        val pending = review.pendingWords.toMutableMap()
        for (entry in visible) {
            settingsGateway.updateWordState(entry.wordId) { current ->
                if (current.lastExposurePageKey == reading.pageKey) current else current.copy(
                    exposures = if (current.exposures < Int.MAX_VALUE) current.exposures + 1 else current.exposures,
                    dueMillis = if (current.exposures == 0) reading.nowMillis else current.dueMillis,
                    lastExposurePageKey = reading.pageKey,
                )
            }
            val word = MixReadLexicon.byId.getValue(entry.wordId)
            pending[entry.wordId] = mixReadContext(entry.context, word.zh, word.en, entry.contextOffset)
        }
        settingsGateway.updateReviewState { it.copy(
            pendingWords = pending.filterKeys(MixReadLexicon.byId::containsKey),
            effectiveSeconds = (it.effectiveSeconds + reading.foregroundSeconds.coerceAtMost(600.0)).coerceAtMost(3600.0),
            creditedPageKeys = (it.creditedPageKeys + reading.pageKey).takeLast(MixReadReviewPolicy.MAX_PAGE_KEYS),
        ) }
        review = settingsGateway.reviewState.value
        if (!reading.allowReviewPrompt || !settings.reviewEnabled || mutableState.value.word != null ||
            mutableState.value.settingsVisible || reading.nowMillis < review.promptCooldownUntilMillis ||
            review.effectiveSeconds < settings.reviewMinutes.coerceIn(1, 30) * 60) return
        if (review.current != null || review.queue.isNotEmpty()) {
            resumeReview()
            return
        }
        val eligible = review.pendingWords.keys.filter { id ->
            val word = MixReadLexicon.byId[id]
            val state = settingsGateway.wordStates.value[id]
            word != null && MixReadLexicon.includes(vocabulary, word) &&
                state != null && state.exposures > 0 && state.dueMillis <= reading.nowMillis
        }.sortedWith(compareBy<String> { settingsGateway.wordStates.value[it]?.dueMillis }.thenBy { it })
        if (eligible.size < MixReadReviewPolicy.GROUP_SIZE) return
        val sessionId = UUID.randomUUID().toString()
        val queue = eligible.take(MixReadReviewPolicy.GROUP_SIZE).map { id ->
            MixReadReviewItem("$sessionId:$id", id, review.pendingWords[id].orEmpty())
        }
        settingsGateway.updateReviewState { it.copy(
            current = MixReadReviewProgress(queue.first()), queue = queue.drop(1),
            effectiveSeconds = 0.0, lastPromptAtMillis = reading.nowMillis,
            completed = 0, total = queue.size,
        ) }
        publishReviewState(settingsGateway.reviewState.value)
        showReview()
    }

    private suspend fun resumeReview() {
        if (!settingsGateway.currentSettings.enabled || !settingsGateway.currentSettings.reviewEnabled) return
        val state = settingsGateway.reviewState.value
        val review = retainAvailableCards(state)
        if (review != state || (review.current == null && review.queue.isNotEmpty())) {
            settingsGateway.updateReviewState { saved ->
                val available = retainAvailableCards(saved)
                if (available.current == null && available.queue.isNotEmpty()) {
                    available.copy(
                        current = MixReadReviewProgress(available.queue.first()),
                        queue = available.queue.drop(1),
                    )
                } else available
            }
        }
        publishReviewState(settingsGateway.reviewState.value)
        showReview()
    }

    // A no-longer-installed word can't be graded. Keep its learning history in wordStates.
    private fun retainAvailableCards(state: MixReadReviewState): MixReadReviewState {
        val current = state.current?.takeIf { it.item.wordId in MixReadLexicon.byId }
        val queue = state.queue.filter { it.wordId in MixReadLexicon.byId }
        if (current == state.current && queue.size == state.queue.size) return state
        return state.copy(current = current, queue = queue, total = state.completed + queue.size + (if (current == null) 0 else 1))
    }

    private fun showReview() {
        if (mutableState.value.review == null || mutableState.value.settingsVisible || mutableState.value.word != null) return
        mutableState.update { it.copy(reviewVisible = true, notice = null) }
        speakReviewIfEnabled()
    }

    private fun speakReviewIfEnabled() {
        if (settingsGateway.currentSettings.reviewVoice && mutableState.value.reviewVisible) {
            mutableState.value.review?.let { mutableEffects.tryEmit(MixReadEffect.Speak(it.english)) }
        }
    }

    private suspend fun skipReview() {
        // Hide immediately; the exact card, correction phase and queue stay on disk.
        mutableState.update { it.copy(reviewVisible = false) }
        mutableEffects.tryEmit(MixReadEffect.StopSpeech)
        val now = System.currentTimeMillis()
        settingsGateway.updateReviewState { current ->
            val skipCount = (current.skipCount + 1).coerceAtMost(4)
            current.copy(skipCount = skipCount, promptCooldownUntilMillis = now + skipCount * 600_000L)
        }
    }

    private suspend fun answerReview(optionId: String?) {
        if (!mutableState.value.reviewVisible) return
        val progress = settingsGateway.reviewState.value.current ?: return
        val card = MixReadReviewPolicy.card(progress) ?: return
        if (optionId != null && card.options.none { it.wordId == optionId }) return
        val known = optionId == progress.item.wordId
        if (progress.phase == "correction") {
            if (known) advanceReview()
            else {
                settingsGateway.updateReviewState { it.copy(current = progress.copy(phase = "revealed")) }
                publishReviewState(settingsGateway.reviewState.value)
                speakReviewIfEnabled()
            }
            return
        }
        if (progress.phase != "question") return
        settingsGateway.updateWordState(progress.item.wordId) { current ->
            MixReadReviewPolicy.grade(current, known, progress.item.attemptId, System.currentTimeMillis(), progress.item.remedial)
        }
        val persistedAnswer = settingsGateway.wordStates.value[progress.item.wordId]?.lastReviewAttemptCorrect ?: known
        settingsGateway.updateReviewState { it.copy(current = progress.copy(phase = "revealed", answeredCorrect = persistedAnswer)) }
        publishReviewState(settingsGateway.reviewState.value)
        // A failed answer reveals the Chinese and replays only the English.
        if (!persistedAnswer) speakReviewIfEnabled()
    }

    private suspend fun continueReview() {
        val progress = settingsGateway.reviewState.value.current ?: return
        if (!mutableState.value.reviewVisible || progress.phase != "revealed") return
        if (progress.answeredCorrect == true) advanceReview() else {
            settingsGateway.updateReviewState { it.copy(current = progress.copy(phase = "correction")) }
            publishReviewState(settingsGateway.reviewState.value)
            speakReviewIfEnabled()
        }
    }

    private suspend fun advanceReview() {
        val review = retainAvailableCards(settingsGateway.reviewState.value)
        val progress = review.current ?: return
        val queue = review.queue.toMutableList()
        if (progress.answeredCorrect == false && !progress.item.remedial) {
            val remedial = progress.item.copy(attemptId = progress.item.attemptId + ":remedial", remedial = true)
            if (queue.none { it.attemptId == remedial.attemptId }) queue.add(remedial)
        }
        settingsGateway.updateReviewState { it.copy(
            current = queue.firstOrNull()?.let(::MixReadReviewProgress), queue = queue.drop(1),
            completed = it.completed + 1,
            total = if (progress.answeredCorrect == false && !progress.item.remedial) review.total + 1 else review.total,
            skipCount = if (queue.isEmpty()) 0 else it.skipCount,
            promptCooldownUntilMillis = if (queue.isEmpty()) System.currentTimeMillis() + 60_000L else it.promptCooldownUntilMillis,
        ) }
        publishReviewState(settingsGateway.reviewState.value)
        if (queue.isEmpty()) {
            mutableEffects.tryEmit(MixReadEffect.StopSpeech)
        } else speakReviewIfEnabled()
    }
}
