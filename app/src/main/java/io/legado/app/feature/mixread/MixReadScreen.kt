package io.legado.app.feature.mixread

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.legado.app.R
import io.legado.app.domain.mixread.MixReadVocabulary
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.AppSlider
import io.legado.app.ui.widget.components.button.series.MediumPlainButton
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.button.series.SmallOutlinedButton
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.text.AppText
import kotlin.math.roundToInt

/** Local reading overlay: no persistence, services or automatic speech during composition. */
@Composable
fun MixReadOverlays(state: MixReadUiState, onIntent: (MixReadIntent) -> Unit) {
    MixReadSettingsSheet(state, onIntent)
    if (!state.settingsVisible && state.word == null) MixReadReviewOverlay(state, onIntent)
    state.word?.let { word ->
        val density = LocalDensity.current
        val window = LocalWindowInfo.current
        val maximumHeight = with(density) {
            (window.containerSize.height.toDp() * 0.32f).coerceIn(152.dp, 224.dp)
        }
        Popup(
            alignment = Alignment.BottomCenter,
            offset = IntOffset(0, with(density) { (-32).dp.roundToPx() }),
            onDismissRequest = { onIntent(MixReadIntent.DismissWord) },
            // A separate small window consumes outside taps before dismissing,
            // keeping the underlying reader from interpreting that tap as a turn.
            properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
        ) {
            Surface(
                modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 440.dp).fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = LegadoTheme.colorScheme.surfaceContainer,
                contentColor = LegadoTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, LegadoTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
                shadowElevation = 3.dp,
            ) {
                Column(
                    Modifier.heightIn(max = maximumHeight).verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            AppText(
                                word.english, style = LegadoTheme.typography.titleLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (word.phonetic.isNotEmpty()) AppText(
                                word.phonetic, style = LegadoTheme.typography.bodySmall,
                                color = LegadoTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        SmallPlainButton(
                            modifier = Modifier.size(48.dp),
                            onClick = { onIntent(MixReadIntent.SpeakWord) },
                            icon = Icons.Default.VolumeUp,
                            contentDescription = stringResource(R.string.mixread_pronounce),
                        )
                        SmallPlainButton(
                            modifier = Modifier.size(48.dp),
                            onClick = { onIntent(MixReadIntent.DismissWord) },
                            icon = Icons.Default.Close,
                            contentDescription = stringResource(R.string.mixread_close),
                        )
                    }
                    AppText(
                        "${word.pos} ${word.chinese}".trim(), style = LegadoTheme.typography.bodyLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (word.context.isNotEmpty()) AppText(
                        word.context, color = LegadoTheme.colorScheme.onSurfaceVariant,
                        style = LegadoTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    state.notice?.let { MixReadNoticeText(it) }
                }
            }
        }
    }
}

@Composable
internal fun MixReadSettingsSheet(state: MixReadUiState, onIntent: (MixReadIntent) -> Unit) {
    val draft = state.draft
    AppModalBottomSheet(
        show = state.settingsVisible,
        onDismissRequest = { onIntent(MixReadIntent.DismissSettings) },
        title = stringResource(R.string.mixread_settings_title),
        animateContentSize = false,
        sheetGesturesEnabled = false,
    ) {
        val density = LocalDensity.current
        val window = LocalWindowInfo.current
        val maximumHeight = with(density) {
            (window.containerSize.height.toDp() * 0.8f - 80.dp).coerceIn(96.dp, 620.dp)
        }
        val scroll = rememberScrollState()
        var editingProtectedWords by remember(state.settingsVisible) { mutableStateOf(false) }
        var sampleRevealed by remember(state.settingsVisible) { mutableStateOf(false) }
        val editorFocus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val inputModeManager = LocalInputModeManager.current
        LaunchedEffect(state.settingsVisible) {
            if (state.settingsVisible) {
                scroll.scrollTo(0)
            }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = maximumHeight).imePadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SwitchSettingItem(
                    title = stringResource(R.string.mixread_enabled),
                    description = stringResource(R.string.mixread_enabled_description),
                    checked = draft.enabled, enabled = !state.saving,
                    onCheckedChange = { onIntent(MixReadIntent.EditDraft(draft.copy(enabled = it))) },
                )
                val sampleBefore = stringResource(R.string.mixread_sample_before)
                val sampleAfter = stringResource(R.string.mixread_sample_after)
                val sampleAccent = LegadoTheme.colorScheme.primary
                Surface(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    onClick = { sampleRevealed = !sampleRevealed },
                    shape = RoundedCornerShape(12.dp),
                    color = LegadoTheme.colorScheme.surfaceContainer,
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        AppText(
                            text = buildAnnotatedString {
                                append(sampleBefore)
                                withStyle(SpanStyle(color = sampleAccent, textDecoration = TextDecoration.Underline)) {
                                    append("bitter cold")
                                }
                                append(sampleAfter)
                            },
                            style = LegadoTheme.typography.bodyMedium,
                        )
                        if (sampleRevealed) AppText(
                            stringResource(R.string.mixread_sample_meaning),
                            modifier = Modifier.padding(top = 4.dp),
                            style = LegadoTheme.typography.bodyMedium,
                        )
                    }
                }
                AppText(stringResource(R.string.mixread_density), style = LegadoTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (level in 1..4) {
                        SmallOutlinedButton(
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            onClick = { onIntent(MixReadIntent.EditDraft(draft.copy(level = level))) },
                            enabled = !state.saving, selected = level == draft.level,
                            text = stringResource(R.string.mixread_level, level),
                        )
                    }
                }
                AppText(stringResource(R.string.mixread_domain), style = LegadoTheme.typography.titleSmall)
                for (pair in MixReadVocabulary.entries.chunked(2)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (vocabulary in pair) {
                            SmallOutlinedButton(
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                onClick = { onIntent(MixReadIntent.EditDraft(draft.copy(domain = vocabulary.id))) },
                                enabled = !state.saving,
                                selected = draft.domain == vocabulary.id,
                                text = stringResource(when (vocabulary) {
                                    MixReadVocabulary.NOVEL -> R.string.mixread_domain_general
                                    MixReadVocabulary.NOVEL_DAILY -> R.string.mixread_domain_daily
                                    MixReadVocabulary.EXAM_PRACTICE -> R.string.mixread_domain_exam
                                    MixReadVocabulary.TECHNICAL -> R.string.mixread_domain_technical
                                }),
                            )
                        }
                    }
                }
                if (draft.domain == MixReadVocabulary.EXAM_PRACTICE.id) AppText(
                    stringResource(R.string.mixread_domain_exam_description),
                    style = LegadoTheme.typography.bodySmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
                SwitchSettingItem(
                    title = stringResource(R.string.mixread_hints),
                    description = stringResource(R.string.mixread_hints_description),
                    checked = draft.hints, enabled = !state.saving,
                    onCheckedChange = { onIntent(MixReadIntent.EditDraft(draft.copy(hints = it))) },
                )
                val hintScaleLabel = stringResource(R.string.feature_mixread_hint_scale)
                val hintScaleValue = stringResource(R.string.feature_mixread_hint_scale_value, (draft.hintScale * 100).roundToInt())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AppText(hintScaleLabel, style = LegadoTheme.typography.titleSmall)
                    AppText(hintScaleValue, color = LegadoTheme.colorScheme.onSurfaceVariant)
                }
                AppSlider(
                    // Match ordinary controls: a touch-opened modal must not
                    // autofocus this slider and scroll the settings on entry.
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .focusProperties { canFocus = inputModeManager.inputMode != InputMode.Touch },
                    value = (draft.hintScale * 100).roundToInt().toFloat(),
                    onValueChange = { onIntent(MixReadIntent.EditDraft(draft.copy(hintScale = it.roundToInt() / 100f))) },
                    enabled = !state.saving && draft.hints,
                    valueRange = 30f..60f, steps = 5,
                    accessibilityLabel = hintScaleLabel, accessibilityValue = hintScaleValue,
                )
                val hintSpacingLabel = stringResource(R.string.feature_mixread_hint_spacing)
                val hintSpacingValue = stringResource(R.string.feature_mixread_hint_spacing_value, (draft.hintSpacingEm * 100).roundToInt())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AppText(hintSpacingLabel, style = LegadoTheme.typography.titleSmall)
                    AppText(hintSpacingValue, color = LegadoTheme.colorScheme.onSurfaceVariant)
                }
                AppSlider(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .focusProperties { canFocus = inputModeManager.inputMode != InputMode.Touch },
                    value = (draft.hintSpacingEm * 100).roundToInt().toFloat(),
                    onValueChange = { onIntent(MixReadIntent.EditDraft(draft.copy(hintSpacingEm = it.roundToInt() / 100f))) },
                    enabled = !state.saving && draft.hints,
                    valueRange = 0f..25f, steps = 24,
                    accessibilityLabel = hintSpacingLabel, accessibilityValue = hintSpacingValue,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SmallPlainButton(
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = { onIntent(MixReadIntent.ResetHintAppearance) },
                        enabled = !state.saving,
                        text = stringResource(R.string.feature_mixread_hint_defaults),
                    )
                }
                SwitchSettingItem(
                    title = stringResource(R.string.mixread_auto_speak),
                    description = stringResource(R.string.mixread_auto_speak_description),
                    checked = draft.autoSpeak, enabled = !state.saving,
                    onCheckedChange = { onIntent(MixReadIntent.EditDraft(draft.copy(autoSpeak = it))) },
                )
                SwitchSettingItem(
                    title = stringResource(R.string.mixread_review_enabled),
                    checked = draft.reviewEnabled, enabled = !state.saving,
                    onCheckedChange = { onIntent(MixReadIntent.EditDraft(draft.copy(reviewEnabled = it))) },
                )
                if (state.reviewPending && draft.enabled && draft.reviewEnabled) {
                    SmallOutlinedButton(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        onClick = {
                            onIntent(MixReadIntent.DismissSettings)
                            onIntent(MixReadIntent.ResumeReview)
                        },
                        enabled = !state.saving && !state.reviewBusy,
                        text = stringResource(R.string.mixread_review_resume),
                    )
                }
                SwitchSettingItem(
                    title = stringResource(R.string.mixread_review_voice),
                    checked = draft.reviewVoice, enabled = !state.saving,
                    onCheckedChange = { onIntent(MixReadIntent.EditDraft(draft.copy(reviewVoice = it))) },
                )
                val reviewIntervalLabel = stringResource(R.string.mixread_review_minutes)
                val reviewIntervalValue = stringResource(R.string.mixread_review_minute_option, draft.reviewMinutes)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AppText(reviewIntervalLabel, style = LegadoTheme.typography.titleSmall)
                    AppText(reviewIntervalValue, color = LegadoTheme.colorScheme.onSurfaceVariant)
                }
                AppSlider(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .focusProperties { canFocus = inputModeManager.inputMode != InputMode.Touch },
                    value = draft.reviewMinutes.coerceIn(1, 30).toFloat(),
                    onValueChange = { onIntent(MixReadIntent.EditDraft(draft.copy(reviewMinutes = it.roundToInt()))) },
                    enabled = !state.saving && draft.enabled && draft.reviewEnabled,
                    valueRange = 1f..30f, steps = 28,
                    accessibilityLabel = reviewIntervalLabel, accessibilityValue = reviewIntervalValue,
                )
                if (editingProtectedWords) {
                    AppTextField(
                        value = draft.protectedWords,
                        onValueChange = { onIntent(MixReadIntent.EditDraft(draft.copy(protectedWords = it))) },
                        modifier = Modifier.fillMaxWidth().focusRequester(editorFocus),
                        enabled = !state.saving,
                        label = stringResource(R.string.mixread_protected_words),
                        minLines = 2, maxLines = 4,
                        supportingText = { AppText(stringResource(R.string.mixread_protected_description)) },
                    )
                    LaunchedEffect(Unit) {
                        editorFocus.requestFocus()
                        keyboard?.show()
                    }
                } else {
                    // A modal may focus an off-screen TextField on entry. Do not
                    // create the input connection until the reader chooses to edit.
                    Surface(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        onClick = { editingProtectedWords = true },
                        enabled = !state.saving,
                        shape = RoundedCornerShape(12.dp),
                        color = LegadoTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, LegadoTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                AppText(stringResource(R.string.mixread_protected_words), style = LegadoTheme.typography.titleSmall)
                                AppText(
                                    draft.protectedWords.ifBlank { stringResource(R.string.feature_mixread_protected_empty) },
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            AppIcon(
                                imageVector = Icons.Default.Edit, contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = LegadoTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                AppText(
                    stringResource(R.string.feature_mixread_reader_settings_note),
                    style = LegadoTheme.typography.bodySmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
                AppText(
                    stringResource(R.string.mixread_offline_note),
                    style = LegadoTheme.typography.bodySmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Feedback and actions remain outside the content's scroll viewport.
            state.notice?.let { MixReadNoticeText(it) }
            val quickEnable = !state.persistedEnabled && !draft.enabled
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MediumPlainButton(
                    onClick = { onIntent(MixReadIntent.DismissSettings) }, enabled = !state.saving,
                    text = stringResource(R.string.mixread_cancel),
                )
                MediumTonalButton(
                    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 64.dp),
                    onClick = { onIntent(if (quickEnable) MixReadIntent.EnableAndApply else MixReadIntent.SaveSettings) },
                    enabled = !state.saving,
                    text = stringResource(when {
                        state.saving -> R.string.mixread_saving
                        quickEnable -> R.string.mixread_enable_and_apply
                        else -> R.string.mixread_save
                    }),
                )
            }
        }
    }
}

@Composable
private fun MixReadNoticeText(notice: MixReadNotice) {
    val message = when (notice) {
        MixReadNotice.SAVE_FAILED -> R.string.mixread_save_failed
        MixReadNotice.VOICE_UNAVAILABLE -> R.string.mixread_voice_unavailable
        MixReadNotice.SPEECH_FAILED -> R.string.mixread_speech_failed
        MixReadNotice.REVIEW_SAVE_FAILED -> R.string.mixread_review_save_failed
    }
    AppText(stringResource(message), color = LegadoTheme.colorScheme.error)
}

/** A quiet reading companion; outside the card the page remains interactive. */
@Composable
private fun MixReadReviewOverlay(state: MixReadUiState, onIntent: (MixReadIntent) -> Unit) {
    if (!state.reviewPending || !state.reviewAllowed) return
    val density = LocalDensity.current
    val window = LocalWindowInfo.current
    val maximumHeight = with(density) {
        (window.containerSize.height.toDp() - 48.dp).coerceIn(160.dp, 300.dp)
    }
    Popup(
        alignment = Alignment.BottomCenter,
        offset = IntOffset(0, with(density) { (-32).dp.roundToPx() }),
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
    ) {
        if (state.reviewVisible && state.review != null) {
            val card = state.review
            val contentScroll = key(card.attemptId, card.phase) { rememberScrollState() }
            Surface(
                modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 440.dp).fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = LegadoTheme.colorScheme.surfaceContainer,
                contentColor = LegadoTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, LegadoTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
                shadowElevation = 3.dp,
            ) {
                Column(
                    Modifier.heightIn(max = maximumHeight).verticalScroll(contentScroll).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AppText(
                                    stringResource(R.string.mixread_review_title),
                                    style = LegadoTheme.typography.labelSmall,
                                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                                )
                                AppText(
                                    stringResource(R.string.mixread_review_progress, state.reviewCompleted + 1, state.reviewTotal),
                                    style = LegadoTheme.typography.labelSmall,
                                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            AppText(
                                card.english, style = LegadoTheme.typography.titleLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        SmallPlainButton(
                            modifier = Modifier.size(48.dp),
                            onClick = { onIntent(MixReadIntent.SpeakReview) },
                            icon = Icons.Default.VolumeUp,
                            contentDescription = stringResource(R.string.mixread_pronounce),
                        )
                        SmallPlainButton(
                            modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp),
                            onClick = { onIntent(MixReadIntent.SkipReview) },
                            text = stringResource(R.string.mixread_review_skip), enabled = !state.reviewBusy,
                        )
                    }
                    if (card.phase == "revealed") {
                        AppText(card.correctMeaning, style = LegadoTheme.typography.bodyLarge)
                        AppText(
                            stringResource(if (card.answeredCorrect == true) R.string.mixread_review_correct else R.string.mixread_review_wrong),
                            style = LegadoTheme.typography.bodyMedium,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                        )
                        if (card.context.isNotEmpty()) AppText(
                            card.context, color = LegadoTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    } else if (card.phase == "correction") {
                        AppText(
                            stringResource(R.string.mixread_review_correction),
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    state.notice?.let { MixReadNoticeText(it) }
                    if (card.phase != "revealed") {
                        for (pair in card.options.chunked(2)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (option in pair) {
                                    Surface(
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        onClick = { onIntent(MixReadIntent.AnswerReview(option.wordId)) },
                                        enabled = !state.reviewBusy,
                                        shape = RoundedCornerShape(10.dp),
                                        color = LegadoTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, LegadoTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                                    ) {
                                        Box(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                                            AppText(
                                                option.meaning, style = LegadoTheme.typography.bodyMedium,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        if (card.phase == "question") {
                            SmallPlainButton(
                                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp),
                                onClick = { onIntent(MixReadIntent.AnswerReview(null)) },
                                enabled = !state.reviewBusy, text = stringResource(R.string.mixread_review_unknown),
                            )
                        } else if (card.phase == "revealed") {
                            SmallPlainButton(
                                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp),
                                onClick = { onIntent(MixReadIntent.ContinueReview) }, enabled = !state.reviewBusy,
                                text = stringResource(R.string.mixread_review_continue),
                            )
                        }
                    }
                }
            }
        }
    }
}
