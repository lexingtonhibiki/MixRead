package io.mixread.app.ui.learn

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.mixread.findSnippetHighlightRange
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.model.VocabTier
import io.mixread.core.review.StudyQuizCard
import io.mixread.core.review.StudySwipeAction
import io.mixread.core.review.StudySwipeQuizEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-screen voluntary Baicizhan-light swipe-card quiz inside the Learn tab.
 *
 * Uses a dedicated full-screen Surface (NOT a ModalBottomSheet) so left/right card dragging
 * never competes with sheet dismissal gestures.
 * - Drag right (`太简单 · 以后不现`) marks familiar and auto-mutes inside novels.
 * - Drag left (`没想起 · 看答案`) reveals the answer & bolded original snippet inline and
 *   queues at most 1 light reinforcement card at the end of the round.
 * - 4-choice quiz reveals the original Chinese word bolded inside the novel snippet.
 * - Familiar words hide the novel snippet until tapped so recall stays crisp.
 */
@Composable
fun StudySwipeQuizScreen(
    cards: List<StudyQuizCard>,
    loading: Boolean,
    onSpeakWord: (wordId: String, target: String, userInitiated: Boolean) -> Unit,
    onDecision: (card: StudyQuizCard, action: StudySwipeAction) -> Unit,
    onStartAnotherRound: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    voiceEnabled: Boolean = true,
    onToggleVoice: () -> Unit = {},
) {
    val extended = MixReadTheme.colors
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val commitThresholdPx = with(density) { 108.dp.toPx() }
    val flyOutDistancePx = with(density) { 520.dp.toPx() }

    val currentVoiceEnabled by rememberUpdatedState(voiceEnabled)
    val currentOnSpeakWord by rememberUpdatedState(onSpeakWord)
    val currentOnDecision by rememberUpdatedState(onDecision)

    val deck = remember(cards) { cards.toMutableStateList() }
    val reinforcedWordIds = remember(cards) { mutableSetOf<String>() }

    var currentIndex by remember(cards) { mutableIntStateOf(0) }
    var correctCount by remember(cards) { mutableIntStateOf(0) }
    var tooEasyCount by remember(cards) { mutableIntStateOf(0) }
    var unfamiliarCount by remember(cards) { mutableIntStateOf(0) }

    var selectedOptionId by remember(cards, currentIndex) { mutableStateOf<String?>(null) }
    var revealed by remember(cards, currentIndex) { mutableStateOf(false) }
    var queuedReinforcementForCurrent by remember(cards, currentIndex) { mutableStateOf(false) }
    var showContextOverride by remember(cards, currentIndex) { mutableStateOf(false) }
    var isAnimatingOut by remember(cards, currentIndex) { mutableStateOf(false) }

    val dragX = remember(cards, currentIndex) { Animatable(0f) }

    val currentCard = deck.getOrNull(currentIndex)
    val nextCard = deck.getOrNull(currentIndex + 1)

    fun springBackToCenter() {
        scope.launch {
            dragX.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
        }
    }

    fun commitTooEasy(card: StudyQuizCard) {
        if (isAnimatingOut) return
        isAnimatingOut = true
        tooEasyCount++
        currentOnDecision(card, StudySwipeAction.SWIPE_RIGHT_TOO_EASY)
        scope.launch {
            dragX.animateTo(
                targetValue = flyOutDistancePx,
                animationSpec = tween(durationMillis = 200),
            )
            currentIndex++
        }
    }

    fun revealMiss(card: StudyQuizCard, action: StudySwipeAction, optionId: String?) {
        if (revealed || isAnimatingOut) return
        selectedOptionId = optionId
        revealed = true
        if (!card.isReinforcement) {
            unfamiliarCount++
        }
        currentOnDecision(card, action)
        val recheck = StudySwipeQuizEngine.createReinforcementCard(card, reinforcedWordIds)
        if (recheck != null) {
            reinforcedWordIds.add(card.wordId)
            deck.add(recheck)
            queuedReinforcementForCurrent = true
        }
        if (currentVoiceEnabled) {
            currentOnSpeakWord(card.wordId, card.target, false)
        }
        springBackToCenter()
    }

    fun advanceFromReveal(directionSign: Float = -1f) {
        if (isAnimatingOut) return
        isAnimatingOut = true
        scope.launch {
            dragX.animateTo(directionSign * flyOutDistancePx * 0.65f, tween(durationMillis = 150))
            currentIndex++
        }
    }

    // Local offline pronunciation when a card appears or when voice is toggled back on.
    LaunchedEffect(currentCard?.attemptId, voiceEnabled) {
        val card = currentCard ?: return@LaunchedEffect
        if (voiceEnabled) {
            currentOnSpeakWord(card.wordId, card.target, false)
        }
    }

    // Gentle auto-advance on a correct 4-choice answer so flow feels effortless.
    LaunchedEffect(revealed, selectedOptionId, currentIndex) {
        val card = currentCard ?: return@LaunchedEffect
        val pickedId = selectedOptionId ?: return@LaunchedEffect
        if (revealed && card.options.any { it.optionId == pickedId && it.isCorrect }) {
            delay(650L)
            if (currentCard.attemptId == card.attemptId && !isAnimatingOut) {
                advanceFromReveal()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        // Top header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onExit) {
                    Icon(MixReadIcons.Back, contentDescription = "退出")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (currentCard != null) {
                            "刷词卡片测试 · ${currentIndex + 1}/${deck.size}"
                        } else {
                            "刷词卡片测试"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "答对 $correctCount · 太简单 $tooEasyCount · 没想起 $unfamiliarCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = onToggleVoice,
                    shape = RoundedCornerShape(10.dp),
                    color = if (voiceEnabled) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = if (voiceEnabled) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                        } else {
                            extended.subtleDivider
                        },
                    ),
                ) {
                    Text(
                        text = if (voiceEnabled) "发音开" else "静音",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (voiceEnabled) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                TextButton(
                    onClick = onExit,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("随时退出", maxLines = 1, softWrap = false)
                }
            }
        }

        if (deck.isNotEmpty() && currentCard != null) {
            LinearProgressIndicator(
                progress = { (currentIndex.toFloat() / deck.size.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .height(3.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = extended.subtleDivider,
            )
        }

        Spacer(Modifier.height(10.dp))

        when {
            loading -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp))
                        Text(
                            text = "正在挑选词卡与小说原句…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            deck.isEmpty() -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = extended.paperCanvas,
                        border = BorderStroke(1.dp, extended.cardBorder),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("当前词汇范围已全部静音或为空", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "可先去阅读几章或调低「我的词汇起点」后再来轻测。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Button(onClick = onExit) { Text("回到学习页") }
                        }
                    }
                }
            }

            currentCard == null -> {
                // Round complete summary
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        color = extended.paperCanvas,
                        border = BorderStroke(1.dp, extended.cardBorder),
                        shadowElevation = 2.dp,
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(
                                imageVector = MixReadIcons.Sparkle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = "本轮轻测完成",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                QuizSummaryMetric("答对", "$correctCount", MaterialTheme.colorScheme.primary)
                                QuizSummaryMetric("太简单", "$tooEasyCount", extended.accentText)
                                QuizSummaryMetric("稍后再见", "$unfamiliarCount", MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                text = "标记为「太简单」的词已在小说中静音，名额留给更值得眼熟的新表达。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = onExit,
                                    modifier = Modifier.weight(1f).height(46.dp),
                                ) {
                                    Text("回到学习页")
                                }
                                Button(
                                    onClick = onStartAnotherRound,
                                    modifier = Modifier.weight(1f).height(46.dp),
                                ) {
                                    Text("再来一组")
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                // Swipe card deck area
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    // Subtle next card peeking underneath
                    if (nextCard != null) {
                        val peekProgress = (abs(dragX.value) / commitThresholdPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .scale(0.95f + 0.05f * peekProgress)
                                .offset { IntOffset(0, ((1f - peekProgress) * 14f).roundToInt()) }
                                .alpha(0.55f + 0.35f * peekProgress),
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, extended.subtleDivider),
                        ) {
                            Spacer(modifier = Modifier.height(340.dp))
                        }
                    }

                    // Active draggable foreground card
                    val rotationDeg = (dragX.value / 32f).coerceIn(-10f, 10f)
                    val stampDenominator = (commitThresholdPx - 36f).coerceAtLeast(1f)
                    val rightAlpha = ((dragX.value - 36f) / stampDenominator).coerceIn(0f, 1f)
                    val leftAlpha = ((-dragX.value - 36f) / stampDenominator).coerceIn(0f, 1f)
                    val revealAdvanceAlpha = maxOf(rightAlpha, leftAlpha)

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                translationX = dragX.value
                                rotationZ = rotationDeg
                            }
                            .pointerInput(currentCard.attemptId, isAnimatingOut, revealed) {
                                if (isAnimatingOut) return@pointerInput
                                var crossedRight = false
                                var crossedLeft = false
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        val finalX = dragX.value
                                        if (revealed) {
                                            when {
                                                finalX >= commitThresholdPx -> advanceFromReveal(directionSign = 1f)
                                                finalX <= -commitThresholdPx -> advanceFromReveal(directionSign = -1f)
                                                else -> springBackToCenter()
                                            }
                                        } else {
                                            when {
                                                finalX >= commitThresholdPx -> commitTooEasy(currentCard)
                                                finalX <= -commitThresholdPx -> revealMiss(
                                                    card = currentCard,
                                                    action = StudySwipeAction.SWIPE_LEFT_UNFAMILIAR,
                                                    optionId = null,
                                                )
                                                else -> springBackToCenter()
                                            }
                                        }
                                    },
                                    onDragCancel = { springBackToCenter() },
                                    onHorizontalDrag = { _, dragAmount ->
                                        scope.launch {
                                            val nextX = dragX.value + dragAmount
                                            dragX.snapTo(nextX)
                                            if (nextX >= commitThresholdPx && !crossedRight) {
                                                crossedRight = true
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            } else if (nextX < commitThresholdPx) {
                                                crossedRight = false
                                            }
                                            if (nextX <= -commitThresholdPx && !crossedLeft) {
                                                crossedLeft = true
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            } else if (nextX > -commitThresholdPx) {
                                                crossedLeft = false
                                            }
                                        }
                                    },
                                )
                            },
                        shape = RoundedCornerShape(22.dp),
                        color = extended.paperCanvas,
                        border = BorderStroke(1.dp, extended.cardBorder),
                        shadowElevation = 4.dp,
                    ) {
                        Box {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                // Top word & audio row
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
                                                text = currentCard.target,
                                                modifier = Modifier.weight(1f, fill = false),
                                                style = MaterialTheme.typography.headlineSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = extended.quietBadgeBg,
                                            ) {
                                                Text(
                                                    text = VocabTier.shortLabelZh(currentCard.tier),
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = extended.quietBadgeText,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                )
                                            }
                                            if (currentCard.isReinforcement) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                                ) {
                                                    Text(
                                                        text = "组末补练",
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                    )
                                                }
                                            }
                                        }
                                        if (currentCard.reading.isNotBlank()) {
                                            Text(
                                                text = currentCard.reading,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    Surface(
                                        onClick = { onSpeakWord(currentCard.wordId, currentCard.target, true) },
                                        modifier = Modifier.size(50.dp),
                                        shape = RoundedCornerShape(15.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = MixReadIcons.VolumeUp,
                                                contentDescription = "朗读",
                                                modifier = Modifier.size(26.dp),
                                            )
                                        }
                                    }
                                }

                                // Progressive context fading:
                                // - revealed: always show bolded original sentence
                                // - !revealed && (defaultShowContext || showContextOverride): show masked sentence
                                // - !revealed && familiar && !showContextOverride: collapse behind on-demand pill
                                if (currentCard.novelSnippet.isNotBlank()) {
                                    if (revealed || currentCard.defaultShowContext || showContextOverride) {
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(0.6.dp, extended.subtleDivider),
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                val snippetText = if (revealed) {
                                                    buildBoldOriginalSnippet(currentCard.novelSnippet, currentCard.source)
                                                } else {
                                                    AnnotatedString(currentCard.maskedSnippet)
                                                }
                                                Text(
                                                    text = snippetText,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 3,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (currentCard.bookTitle.isNotBlank()) {
                                                    Text(
                                                        text = buildString {
                                                            append(if (currentCard.fromEncounter) "读过 · " else "例句 · ")
                                                            append("《").append(currentCard.bookTitle).append('》')
                                                            if (currentCard.chapterTitle.isNotBlank()) {
                                                                append(" · ").append(currentCard.chapterTitle)
                                                            }
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = extended.hintText,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        Surface(
                                            onClick = { showContextOverride = true },
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            border = BorderStroke(0.8.dp, extended.subtleDivider),
                                        ) {
                                            Text(
                                                text = "熟悉词 · 点击查看原句",
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider(color = extended.subtleDivider)

                                Text(
                                    text = if (revealed) {
                                        "左右滑动或点下方按钮继续"
                                    } else {
                                        "选出最贴近的释义，或直接左右滑动卡片"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                // 2x2 light choice grid
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (pair in currentCard.options.chunked(2)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            for (opt in pair) {
                                                val isPicked = selectedOptionId == opt.optionId
                                                val bg = when {
                                                    revealed && opt.isCorrect -> extended.chipSelectedBg
                                                    revealed && isPicked && !opt.isCorrect -> MaterialTheme.colorScheme.errorContainer
                                                    else -> MaterialTheme.colorScheme.surface
                                                }
                                                val border = when {
                                                    revealed && opt.isCorrect -> MaterialTheme.colorScheme.primary
                                                    revealed && isPicked && !opt.isCorrect -> MaterialTheme.colorScheme.error
                                                    else -> extended.cardBorder
                                                }
                                                val fg = when {
                                                    revealed && opt.isCorrect -> extended.chipText
                                                    revealed && isPicked && !opt.isCorrect -> MaterialTheme.colorScheme.onErrorContainer
                                                    else -> MaterialTheme.colorScheme.onSurface
                                                }
                                                Surface(
                                                    onClick = {
                                                        if (revealed || isAnimatingOut) return@Surface
                                                        if (opt.isCorrect) {
                                                            selectedOptionId = opt.optionId
                                                            revealed = true
                                                            if (!currentCard.isReinforcement) {
                                                                correctCount++
                                                            }
                                                            currentOnDecision(currentCard, StudySwipeAction.CHOICE_CORRECT)
                                                        } else {
                                                            revealMiss(
                                                                card = currentCard,
                                                                action = StudySwipeAction.CHOICE_WRONG,
                                                                optionId = opt.optionId,
                                                            )
                                                        }
                                                    },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .heightIn(min = 52.dp),
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = bg,
                                                    border = BorderStroke(if (revealed && (opt.isCorrect || isPicked)) 1.3.dp else 0.9.dp, border),
                                                ) {
                                                    Box(
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Text(
                                                            text = opt.label,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            color = fg,
                                                            fontWeight = if (revealed && opt.isCorrect) FontWeight.SemiBold else FontWeight.Normal,
                                                            textAlign = TextAlign.Center,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (revealed) {
                                    val pickedCorrect = currentCard.options.any { it.optionId == selectedOptionId && it.isCorrect }
                                    val noteText = when {
                                        queuedReinforcementForCurrent -> "没关系，看眼原句并记住，本组末尾再轻练 1 次"
                                        currentCard.isReinforcement && pickedCorrect -> "补练答对了，印象更稳了"
                                        currentCard.isReinforcement && !pickedCorrect -> "看眼原句加深印象，稍后阅读再自然遇见"
                                        pickedCorrect -> "答对了，印象加深"
                                        else -> "没关系，看眼原句就记住了"
                                    }
                                    Text(
                                        text = noteText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (pickedCorrect) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }

                            // Swipe decision stamps
                            if (revealed) {
                                if (revealAdvanceAlpha > 0.02f) {
                                    Surface(
                                        modifier = Modifier
                                            .align(if (dragX.value >= 0f) Alignment.TopStart else Alignment.TopEnd)
                                            .padding(14.dp)
                                            .alpha(revealAdvanceAlpha),
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary),
                                    ) {
                                        Text(
                                            text = "下一张 →",
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            } else {
                                if (rightAlpha > 0.02f) {
                                    Surface(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(14.dp)
                                            .alpha(rightAlpha),
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary),
                                    ) {
                                        Text(
                                            text = "太简单 · 以后不现",
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                if (leftAlpha > 0.02f) {
                                    Surface(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(14.dp)
                                            .alpha(leftAlpha),
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                                    ) {
                                        Text(
                                            text = "没想起 · 看答案",
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Bottom action row: reveal-miss / too-easy before reveal, clean single next button after reveal
                if (revealed) {
                    Button(
                        onClick = { advanceFromReveal() },
                        enabled = !isAnimatingOut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(
                            text = if (currentIndex + 1 >= deck.size) "看结果" else "下一张 →",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                revealMiss(
                                    card = currentCard,
                                    action = StudySwipeAction.SWIPE_LEFT_UNFAMILIAR,
                                    optionId = null,
                                )
                            },
                            enabled = !isAnimatingOut,
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, extended.cardBorder),
                        ) {
                            Text("← 没想起")
                        }
                        Button(
                            onClick = { commitTooEasy(currentCard) },
                            enabled = !isAnimatingOut,
                            modifier = Modifier.weight(1.25f).height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        ) {
                            Text("太简单 · 以后不现 →", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuizSummaryMetric(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun buildBoldOriginalSnippet(snippet: String, originalWord: String): AnnotatedString {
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
