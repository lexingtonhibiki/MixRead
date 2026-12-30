package io.mixread.app.ui.mixread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.data.ai.MixReadAiLookupUi
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.model.VocabTier

/**
 * Lightweight bottom lookup card showing target word, IPA/kana, meaning, context snippet,
 * first-encounter vocabulary footprint, pronunciation trigger, and "太简单 · 暂缓复现" FSRS-5 dormancy action.
 */
@Composable
fun MixReadWordLookupCard(
    word: MixReadWordLookupUi?,
    englishAccent: String,
    onSpeak: (MixReadWordLookupUi) -> Unit,
    onToggleMute: (wordId: String, muted: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    aiState: MixReadAiLookupUi? = null,
    onRequestAiExplain: (() -> Unit)? = null,
) {
    AnimatedVisibility(
        visible = word != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val current = word ?: return@AnimatedVisibility
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
            shadowElevation = 4.dp,
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = current.target,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MixReadTheme.colors.quietBadgeBg,
                            ) {
                                Text(
                                    text = VocabTier.shortLabelZh(current.tier),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MixReadTheme.colors.quietBadgeText,
                                )
                            }
                        }
                        val isEnglishEntry = current.languagePair
                            .substringAfter('-', missingDelimiterValue = "en")
                            .startsWith("en", ignoreCase = true)
                        val phonetic = if (isEnglishEntry && englishAccent == "en-GB" && !current.ipaUk.isNullOrBlank()) {
                            "${current.ipaUk}  (UK)"
                        } else if (current.reading.isNotBlank()) {
                            current.reading
                        } else {
                            ""
                        }
                        if (phonetic.isNotEmpty()) {
                            Text(
                                text = phonetic,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Surface(
                        onClick = { onSpeak(current) },
                        modifier = Modifier.size(54.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = MixReadIcons.VolumeUp,
                                contentDescription = "朗读",
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = MixReadIcons.Close,
                            contentDescription = "关闭",
                        )
                    }
                }

                Text(
                    text = listOf(current.pos, current.meaning.ifBlank { current.source })
                        .filter { it.isNotBlank() }
                        .joinToString(" "),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (current.snippet.isNotBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        Text(
                            text = buildHighlightedSnippet(current.snippet, current.source),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Vocabulary footprint
                if (current.firstBookTitle.isNotBlank()) {
                    Text(
                        text = buildString {
                            append("初遇于《").append(current.firstBookTitle).append('》')
                            if (current.firstChapterTitle.isNotBlank()) {
                                append(" · ").append(current.firstChapterTitle)
                            }
                            if (current.exposures > 0) {
                                append(" · 已见 ").append(current.exposures).append(" 次")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MixReadTheme.colors.hintText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Optional calm AI contextual explanation block
                val activeAiState = aiState
                if (activeAiState != null && activeAiState !is MixReadAiLookupUi.Idle) {
                    MixReadLookupAiSection(
                        aiState = activeAiState,
                        onRetry = onRequestAiExplain,
                    )
                } else if (onRequestAiExplain != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                    ) {
                        Surface(
                            onClick = onRequestAiExplain,
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = MixReadIcons.Sparkle,
                                    contentDescription = null,
                                    tint = MixReadTheme.colors.accentText,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "AI 语境精讲",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MixReadTheme.colors.accentText,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when (current.stage) {
                            0 -> "阶段：初见"
                            1 -> "阶段：眼熟"
                            2 -> "阶段：裸读"
                            else -> "阶段：已掌握"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = {
                        onToggleMute(current.wordId, !current.muted)
                        onDismiss()
                    }) {
                        Text(
                            text = if (current.muted) "恢复出现" else "太简单 · 暂缓复现",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MixReadLookupAiSection(
    aiState: MixReadAiLookupUi,
    onRetry: (() -> Unit)?,
) {
    when (aiState) {
        MixReadAiLookupUi.Idle -> Unit
        MixReadAiLookupUi.Loading -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MixReadTheme.colors.subtleDivider),
            ) {
                Text(
                    text = "正在结合上下文分析…",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        is MixReadAiLookupUi.Ready -> {
            val explain = aiState.explain
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MixReadTheme.colors.subtleDivider),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = MixReadIcons.Sparkle,
                                contentDescription = null,
                                tint = MixReadTheme.colors.accentText,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "AI 语境精讲",
                                style = MaterialTheme.typography.labelSmall,
                                color = MixReadTheme.colors.accentText,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (explain.fromCache || explain.redactedCount > 0) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (explain.fromCache) {
                                    QuietAiBadge("缓存")
                                }
                                if (explain.redactedCount > 0) {
                                    QuietAiBadge("已脱敏 ${explain.redactedCount} 处")
                                }
                            }
                        }
                    }
                    if (explain.contextMeaning.isNotBlank()) {
                        Text(
                            text = explain.contextMeaning,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (explain.nuance.isNotBlank()) {
                        Text(
                            text = "语气 / 细微差别：${explain.nuance}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (explain.etymology.isNotBlank()) {
                        Text(
                            text = "词源 / 记忆：${explain.etymology}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MixReadTheme.colors.hintText,
                        )
                    }
                }
            }
        }
        is MixReadAiLookupUi.Error -> {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .let { base -> if (onRetry != null) base.clickable(onClick = onRetry) else base },
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MixReadTheme.colors.subtleDivider),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = aiState.message,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (onRetry != null) {
                        Text(
                            text = "重试",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuietAiBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MixReadTheme.colors.quietBadgeBg,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MixReadTheme.colors.quietBadgeText,
        )
    }
}

/**
 * Compact 40dp bottom bookmark ribbon invitation for the 30-minute gentle review cycle.
 * Never blocks page turns, never covers body lines, zero penalty on ignore/dismiss.
 */
@Composable
fun MixReadBookmarkRibbonInvitation(
    invitation: MixReadInvitationUi?,
    onAcceptReview: () -> Unit,
    onDismissKeepReading: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = invitation != null,
        enter = fadeIn() + slideInVertically { it },
        exit = fadeOut() + slideOutVertically { it },
        modifier = modifier,
    ) {
        val current = invitation ?: return@AnimatedVisibility
        Surface(
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .widthIn(max = 460.dp)
                .heightIn(min = 40.dp, max = 42.dp),
            shape = RoundedCornerShape(21.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
            shadowElevation = 3.dp,
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = MixReadIcons.Bookmark,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "静读 ${current.effectiveMinutes} 分钟 · 遇见 ${current.encounterCount} 词",
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    onClick = onAcceptReview,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Text(
                        text = "回顾 1 分钟",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(onClick = onDismissKeepReading),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MixReadIcons.Close,
                        contentDescription = "继续阅读",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

/**
 * Light session-scoped review card (original-sentence replay + 4-choice / 1-second flashcard / listening).
 * Designed to finish inside 60 seconds and return cleanly to the exact reading line.
 */
@Composable
fun MixReadLightReviewCard(
    card: MixReadReviewCardUi?,
    onSpeak: (MixReadReviewCardUi) -> Unit,
    onSwitchMode: (MixReadReviewMode) -> Unit,
    onAnswer: (selectedWordId: String?) -> Unit,
    onRevealFlashcard: () -> Unit,
    onNext: () -> Unit,
    onSkipAndReturn: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleVoice: (() -> Unit)? = null,
) {
    AnimatedVisibility(
        visible = card != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val current = card ?: return@AnimatedVisibility
        var showContext by remember(current.attemptId) { mutableStateOf(false) }
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
            shadowElevation = 5.dp,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "本段轻复习 · ${current.index + 1}/${current.total.coerceAtLeast(1)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (current.isReinforcement) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MixReadTheme.colors.accentSoft,
                            ) {
                                Text(
                                    text = "组末补练",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MixReadTheme.colors.accentText,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (onToggleVoice != null) {
                            Surface(
                                onClick = onToggleVoice,
                                shape = RoundedCornerShape(10.dp),
                                color = if (current.voiceEnabled) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = if (current.voiceEnabled) {
                                    null
                                } else {
                                    BorderStroke(1.dp, MixReadTheme.colors.cardBorder)
                                },
                            ) {
                                Text(
                                    text = if (current.voiceEnabled) "发音开" else "静音",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (current.voiceEnabled) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        Surface(
                            onClick = { onSpeak(current) },
                            modifier = Modifier.size(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = MixReadIcons.VolumeUp,
                                    contentDescription = "发音",
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        TextButton(onClick = onSkipAndReturn) {
                            Text("先回去读")
                        }
                    }
                }

                // Mode tabs
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (mode in MixReadReviewMode.entries) {
                        SelectablePillButton(
                            text = mode.label,
                            selected = current.mode == mode,
                            modifier = Modifier.weight(1f),
                            onClick = { onSwitchMode(mode) },
                        )
                    }
                }

                // Word prompt (hidden until reveal in listening mode)
                if (current.mode == MixReadReviewMode.LISTENING && !current.revealed) {
                    Surface(
                        onClick = { onSpeak(current) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MixReadTheme.colors.accentSoft,
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 14.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(MixReadIcons.Play, contentDescription = null, tint = MixReadTheme.colors.accentText)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "轻点重听发音，猜猜刚才的词",
                                color = MixReadTheme.colors.accentText,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = current.target,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (current.reading.isNotBlank()) {
                            Text(
                                text = current.reading,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Original novel sentence snippet (progressively faded for familiar words until reveal or tap)
                if (current.sourceSnippet.isNotBlank()) {
                    val hideSnippet = current.familiar && !current.revealed && !showContext
                    if (hideSnippet) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Start,
                        ) {
                            Surface(
                                onClick = { showContext = true },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
                            ) {
                                Text(
                                    text = "查看原句",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    } else {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            val snippetText = if (current.revealed && current.source.isNotBlank()) {
                                buildHighlightedSnippet("「${current.sourceSnippet}」", current.source)
                            } else {
                                AnnotatedString("「${current.sourceSnippet}」")
                            }
                            Text(
                                text = snippetText,
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Answer area
                if (current.revealed) {
                    val feedback = when (current.answeredCorrect) {
                        true -> "印象很稳！"
                        false -> "没关系，又多眼熟了一次"
                        null -> "看一眼就加深印象"
                    }
                    Text(
                        text = current.correctMeaning,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (current.reinforcementQueued) {
                        Text(
                            text = "已安排组末补练 1 次",
                            style = MaterialTheme.typography.labelSmall,
                            color = MixReadTheme.colors.accentText,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(onClick = onNext) {
                            Text(if (current.index + 1 >= current.total) "查看小结" else "下一个")
                        }
                    }
                } else if (current.mode == MixReadReviewMode.FLASHCARD) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = onRevealFlashcard,
                        ) {
                            Text("看一眼释义")
                        }
                        Button(
                            modifier = Modifier.weight(1f),
                            onClick = { onAnswer(current.wordId) },
                        ) {
                            Text("已经眼熟")
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (pair in current.options.chunked(2)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (opt in pair) {
                                    Surface(
                                        onClick = { onAnswer(opt.wordId) },
                                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = opt.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                textAlign = TextAlign.Center,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { onAnswer(null) }) {
                                Text("没想起来，看看答案")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Paper-textured warm "阅读微收据" (Reading Micro-Receipt) & "今夜阅读小结" affirming reading time
 * and natural vocabulary exposure even when the reader skips the quiz.
 */
@Composable
fun MixReadReadingReceiptCard(
    receipt: MixReadReceiptUi?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = receipt != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val current = receipt ?: return@AnimatedVisibility
        Surface(
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(16.dp),
            color = MixReadTheme.colors.paperCanvas,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
            shadowElevation = 4.dp,
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = MixReadIcons.Sparkle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (current.isNightSummary) "今夜阅读小结" else "阅读微收据",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = if (current.nightQuiet) "静默护眼" else "MixRead",
                        style = MaterialTheme.typography.labelSmall,
                        color = MixReadTheme.colors.hintText,
                    )
                }

                if (current.bookTitle.isNotBlank()) {
                    Text(
                        text = buildString {
                            append("《").append(current.bookTitle).append('》')
                            if (current.chapterTitle.isNotBlank()) append(" · ").append(current.chapterTitle)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ReceiptMetric("静读时长", "${current.effectiveMinutes} 分钟")
                    ReceiptMetric("阅读字数", if (current.hanziCount > 0) "${current.hanziCount} 字" else "—")
                    ReceiptMetric("偶遇词次", "${current.encounterCount}")
                    ReceiptMetric("巩固/眼熟", "${current.newFamiliarCount + current.reviewedCount}")
                }

                HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

                Text(
                    text = current.message.ifBlank {
                        when {
                            current.skippedQuiz -> "没做回顾也没关系，你刚刚已经自然接触了 ${current.encounterCount} 次表达。"
                            current.newFamiliarCount > 0 -> "今天在故事里自然眼熟了 ${current.newFamiliarCount} 个新表达，稳稳当当。"
                            else -> "每一次轻松翻页，都在让外语悄悄变熟悉。"
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (!current.isNightSummary) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "轻点空白或翻页即可继续",
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelSmall,
                            color = MixReadTheme.colors.hintText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Button(onClick = onDismiss) {
                            Text("继续阅读")
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(onClick = onDismiss) {
                            Text("晚安")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun buildHighlightedSnippet(snippet: String, originalWord: String): AnnotatedString {
    val range = findSnippetHighlightRange(snippet, originalWord) ?: return AnnotatedString(snippet)
    val highlightColor = MaterialTheme.colorScheme.onSurface
    return buildAnnotatedString {
        append(snippet)
        addStyle(
            style = SpanStyle(
                fontWeight = FontWeight.Bold,
                color = highlightColor,
            ),
            start = range.first,
            end = range.last + 1,
        )
    }
}

/**
 * Finds the occurrence of [originalWord] inside [snippet] closest to the snippet center
 * (matching `MixReadSnippetExtractor`'s centered windowing).
 */
internal fun findSnippetHighlightRange(snippet: String, originalWord: String): IntRange? {
    if (snippet.isBlank() || originalWord.isBlank()) return null
    val center = snippet.length / 2.0
    var bestRange: IntRange? = null
    var bestDistance = Double.POSITIVE_INFINITY
    var searchFrom = 0
    while (searchFrom <= snippet.length - originalWord.length) {
        val idx = snippet.indexOf(originalWord, startIndex = searchFrom)
        if (idx < 0) break
        val endExclusive = idx + originalWord.length
        val occCenter = (idx + endExclusive) / 2.0
        val dist = kotlin.math.abs(occCenter - center)
        if (dist < bestDistance) {
            bestDistance = dist
            bestRange = idx until endExclusive
        }
        searchFrom = idx + 1
    }
    return bestRange
}

@Composable
private fun ReceiptMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
