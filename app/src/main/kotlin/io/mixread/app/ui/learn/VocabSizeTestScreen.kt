package io.mixread.app.ui.learn

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.assessment.TierMasteryStat
import io.mixread.core.assessment.VocabAssessmentItem
import io.mixread.core.assessment.VocabAssessmentResult
import io.mixread.core.assessment.VocabSizeAssessmentEngine
import io.mixread.core.assessment.VocabTestMode
import io.mixread.core.model.VocabTier
import java.util.Locale
import kotlin.math.roundToInt

private enum class VocabTestPhase {
    INTRO,
    TESTING,
    RESULT,
}

private const val COLLAPSED_UNKNOWN_PREVIEW_COUNT = 5

/**
 * Built-in Read-Frog / LexTALE-style Yes/No + pseudoword guess-corrected vocabulary size assessment.
 *
 * - Intro view: concise method explanation, optional last-result badge, and Quick / Standard mode cards.
 * - Testing view: distraction-free paper card showing ONLY the English word (no IPA, no speaker, no tier,
 *   no Chinese meaning) to prevent real-vs-pseudoword leakage, with undo and fixed-position answer buttons.
 * - Result view: reliability guard, hero estimate + CEFR badge, 6-tier mastery chart with 50% frontier,
 *   one-tap recommended MixRead tier window application, and collapsible list of unknown real words.
 */
@Composable
fun VocabSizeTestScreen(
    lastEstimate: Int,
    lastCefr: String,
    onApplyRecommendation: (floorTier: Int, ceilingTier: Int, result: VocabAssessmentResult) -> Unit,
    onSpeakWord: (word: String) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var phase by remember { mutableStateOf(VocabTestPhase.INTRO) }
    var selectedMode by remember { mutableStateOf(VocabTestMode.QUICK) }
    var session by remember { mutableStateOf<List<VocabAssessmentItem>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var answers by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var assessmentResult by remember { mutableStateOf<VocabAssessmentResult?>(null) }
    var unknownWordsExpanded by remember { mutableStateOf(false) }

    fun startSession(mode: VocabTestMode) {
        val nextSession = VocabSizeAssessmentEngine.buildSession(
            mode = mode,
            seed = System.currentTimeMillis(),
        )
        selectedMode = mode
        session = nextSession
        currentIndex = 0
        answers = emptyMap()
        assessmentResult = null
        unknownWordsExpanded = false
        phase = VocabTestPhase.TESTING
    }

    fun resetToIntro() {
        session = emptyList()
        currentIndex = 0
        answers = emptyMap()
        assessmentResult = null
        unknownWordsExpanded = false
        phase = VocabTestPhase.INTRO
    }

    fun recordAnswer(known: Boolean) {
        if (phase != VocabTestPhase.TESTING) return
        val item = session.getOrNull(currentIndex) ?: return
        val nextAnswers = answers + (item.id to known)
        answers = nextAnswers
        if (currentIndex + 1 >= session.size) {
            val evaluated = VocabSizeAssessmentEngine.evaluate(
                mode = selectedMode,
                items = session,
                answers = nextAnswers,
            )
            assessmentResult = evaluated
            unknownWordsExpanded = evaluated.unknownRealWords.size <= COLLAPSED_UNKNOWN_PREVIEW_COUNT
            phase = VocabTestPhase.RESULT
        } else {
            currentIndex += 1
        }
    }

    fun undoPrevious() {
        if (phase != VocabTestPhase.TESTING || currentIndex <= 0) return
        val prevIndex = currentIndex - 1
        val prevItem = session.getOrNull(prevIndex)
        if (prevItem != null) {
            answers = answers - prevItem.id
        }
        currentIndex = prevIndex
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        when (phase) {
            VocabTestPhase.INTRO -> VocabTestIntroView(
                lastEstimate = lastEstimate,
                lastCefr = lastCefr,
                onStartMode = ::startSession,
                onExit = onExit,
            )

            VocabTestPhase.TESTING -> VocabTestQuestionView(
                mode = selectedMode,
                session = session,
                currentIndex = currentIndex,
                onAnswer = ::recordAnswer,
                onUndo = ::undoPrevious,
                onExit = onExit,
            )

            VocabTestPhase.RESULT -> {
                val res = assessmentResult
                if (res == null) {
                    VocabTestIntroView(
                        lastEstimate = lastEstimate,
                        lastCefr = lastCefr,
                        onStartMode = ::startSession,
                        onExit = onExit,
                    )
                } else {
                    VocabTestResultView(
                        result = res,
                        unknownWordsExpanded = unknownWordsExpanded,
                        onToggleUnknownWordsExpanded = { unknownWordsExpanded = !unknownWordsExpanded },
                        onApplyRecommendation = {
                            onApplyRecommendation(
                                res.recommendedFloorTier,
                                res.recommendedCeilingTier,
                                res,
                            )
                        },
                        onSpeakWord = onSpeakWord,
                        onRetest = ::resetToIntro,
                        onExit = onExit,
                    )
                }
            }
        }
    }
}

@Composable
private fun VocabTestIntroView(
    lastEstimate: Int,
    lastCefr: String,
    onStartMode: (VocabTestMode) -> Unit,
    onExit: () -> Unit,
) {
    val extended = MixReadTheme.colors

    Column(modifier = Modifier.fillMaxSize()) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onExit) {
                Icon(MixReadIcons.Back, contentDescription = "返回")
            }
            Text(
                text = "词汇量测试",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
        // Editorial overview card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = extended.paperCanvas,
            border = BorderStroke(1.dp, extended.cardBorder),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = extended.quietBadgeBg,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = MixReadIcons.Sparkle,
                            contentDescription = null,
                            tint = extended.quietBadgeText,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "LexTALE 词频阶梯校准",
                            style = MaterialTheme.typography.labelMedium,
                            color = extended.quietBadgeText,
                        )
                    }
                }

                Text(
                    text = "校准你的真实词汇量",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Text(
                    text = "按词频阶梯判断是否认识，混入约 20% 伪词防猜校准；测完自动推荐 MixRead 替换区间",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (lastEstimate > 0) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = buildString {
                                    append("上次评估：约 ")
                                    append(formatVocabCount(lastEstimate))
                                    append(" 词")
                                    if (lastCefr.isNotBlank()) {
                                        append(" · CEFR ")
                                        append(lastCefr)
                                    }
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
        }

        Text(
            text = "选择测试模式",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )

        ModeOptionCard(
            mode = VocabTestMode.QUICK,
            badgeText = "快速摸底",
            description = "6 阶词频各抽 5 词 + 6 个校准伪词，适合首次设定阅读起点",
            emphasized = true,
            onClick = { onStartMode(VocabTestMode.QUICK) },
        )

        ModeOptionCard(
            mode = VocabTestMode.STANDARD,
            badgeText = "低误差",
            description = "6 阶词频各抽 10 词 + 15 个校准伪词，更精准刻画 50% 掌握边界",
            emphasized = false,
            onClick = { onStartMode(VocabTestMode.STANDARD) },
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.75.dp, extended.subtleDivider),
        ) {
            Text(
                text = "答题说明：测试过程仅呈现英文原词，不显示音标或释义；不确定是否认识时请选择「不认识」，防猜校准会给出更可信的评估。",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ModeOptionCard(
    mode: VocabTestMode,
    badgeText: String,
    description: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    val totalWords = mode.realPerTier * 6 + mode.fakeCount

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = if (emphasized) extended.paperCanvas else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (emphasized) 1.25.dp else 0.9.dp,
            color = if (emphasized) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else extended.cardBorder,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (emphasized) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            extended.quietBadgeBg
                        },
                    ) {
                        Text(
                            text = badgeText,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (emphasized) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                extended.quietBadgeText
                            },
                        )
                    }
                }

                Text(
                    text = "$totalWords 词 · ${mode.estimatedMinutesText}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )

                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Icon(
                imageVector = MixReadIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun VocabTestQuestionView(
    mode: VocabTestMode,
    session: List<VocabAssessmentItem>,
    currentIndex: Int,
    onAnswer: (known: Boolean) -> Unit,
    onUndo: () -> Unit,
    onExit: () -> Unit,
) {
    val extended = MixReadTheme.colors
    val currentItem = session.getOrNull(currentIndex)
    val totalCount = session.size.coerceAtLeast(1)
    val targetProgress = (currentIndex.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 180),
        label = "vocab_assessment_progress",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Top bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                IconButton(onClick = onExit) {
                    Icon(MixReadIcons.Back, contentDescription = "退出测试")
                }
                Text(
                    text = "第 ${(currentIndex + 1).coerceAtMost(totalCount)} / $totalCount 题",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = extended.quietBadgeBg,
            ) {
                Text(
                    text = mode.label,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = extended.quietBadgeText,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        LinearProgressIndicator(
            progress = { animatedProgress },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(999.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = extended.subtleDivider,
        )

        // Centered calm paper word card — strictly ONLY the English word (no IPA, no audio, no tier, no Chinese)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 220.dp),
                shape = RoundedCornerShape(24.dp),
                color = extended.paperCanvas,
                border = BorderStroke(1.dp, extended.cardBorder),
                shadowElevation = 2.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = currentItem?.word.orEmpty(),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 36.sp,
                            lineHeight = 44.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.2.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Fixed-height undo slot so bottom buttons never shift vertically across questions
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (currentIndex > 0) {
                TextButton(onClick = onUndo) {
                    Text(
                        text = "撤回上一题",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Bottom primary decision row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = { onAnswer(false) },
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.1.dp, extended.cardBorder),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Text(
                    text = "不认识",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
            }

            Button(
                onClick = { onAnswer(true) },
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text(
                    text = "认识",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun VocabTestResultView(
    result: VocabAssessmentResult,
    unknownWordsExpanded: Boolean,
    onToggleUnknownWordsExpanded: () -> Unit,
    onApplyRecommendation: () -> Unit,
    onSpeakWord: (word: String) -> Unit,
    onRetest: () -> Unit,
    onExit: () -> Unit,
) {
    val extended = MixReadTheme.colors

    Column(modifier = Modifier.fillMaxSize()) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onExit) {
                    Icon(MixReadIcons.Back, contentDescription = "返回")
                }
                Text(
                    text = "词汇量评估报告",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            TextButton(onClick = onExit) {
                Text("返回")
            }
        }

        if (!result.isReliable) {
            val amberBg = if (extended.isDark) Color(0xFF2B2112) else Color(0xFFFFF6E5)
            val amberBorder = if (extended.isDark) Color(0xFF7D5C24) else Color(0xFFD9A441)
            val amberTitle = if (extended.isDark) Color(0xFFF3C66F) else Color(0xFF7D4E07)
            val amberBody = if (extended.isDark) Color(0xFFF0DFC0) else Color(0xFF4D340B)
            val falseAlarmPct = (result.falseAlarmRate * 100.0).roundToInt()

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = amberBg,
                    border = BorderStroke(1.2.dp, amberBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "校准未通过 · 建议重新测试",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = amberTitle,
                        )
                        Text(
                            text = "伪词误选率 ${falseAlarmPct}%（${result.falseAlarmCount}/${result.fakeTotalCount}），本次结果可能偏高",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = amberBody,
                        )
                        if (result.reliabilityNote.isNotBlank()) {
                            Text(
                                text = result.reliabilityNote,
                                style = MaterialTheme.typography.bodyMedium,
                                color = amberBody.copy(alpha = 0.88f),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onExit,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, extended.cardBorder),
                    ) {
                        Text("返回")
                    }
                    Button(
                        onClick = onRetest,
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("重新测试", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            val visibleUnknownWords = remember(result.unknownRealWords, unknownWordsExpanded) {
                if (unknownWordsExpanded) {
                    result.unknownRealWords
                } else {
                    result.unknownRealWords.take(COLLAPSED_UNKNOWN_PREVIEW_COUNT)
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
        // 1. Hero estimate card
        item(key = "hero") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = extended.paperCanvas,
                border = BorderStroke(1.dp, extended.cardBorder),
                shadowElevation = 1.dp,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${result.mode.label} · 估算词汇量",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "CEFR ${result.cefrGrade.code} · ${result.cefrGrade.zhLabel}",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "约 ${formatVocabCount(result.estimatedVocabSize)} 词",
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontSize = 30.sp,
                                lineHeight = 36.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "±${formatVocabCount(result.marginOfError)}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    }

                    if (result.cefrGrade.summary.isNotBlank()) {
                        Text(
                            text = result.cefrGrade.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    if (result.reliabilityNote.isNotBlank()) {
                        HorizontalDivider(color = extended.subtleDivider)
                        Text(
                            text = result.reliabilityNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 2. 6-tier mastery distribution (G1–G6) with 50% frontier indicator
        item(key = "tier_distribution") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, extended.cardBorder),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "6 阶掌握度分布（G1–G6）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (result.frontierTier > 0) {
                                "50% 边界 · G${result.frontierTier}"
                            } else {
                                "50% 边界 · 起步"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    for (stat in result.tierStats) {
                        TierMasteryBarRow(
                            stat = stat,
                            isFrontier = stat.tier == result.frontierTier,
                        )
                    }
                }
            }
        }

        // 3. Recommended MixRead reading window card
        item(key = "recommendation") {
            val floor = result.recommendedFloorTier
            val ceil = result.recommendedCeilingTier
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = extended.paperCanvas,
                border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "推荐阅读替换区间",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "G$floor–G$ceil",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }

                    Text(
                        text = "${VocabTier.shortLabelZh(floor)} → ${VocabTier.shortLabelZh(ceil)} · 自动跳过已稳基础词，聚焦你的 i+1 新词区",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onRetest,
                            modifier = Modifier
                                .weight(0.85f)
                                .height(46.dp),
                            shape = RoundedCornerShape(13.dp),
                            border = BorderStroke(1.dp, extended.cardBorder),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "重新测试",
                                maxLines = 1,
                                softWrap = false,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        Button(
                            onClick = onApplyRecommendation,
                            modifier = Modifier
                                .weight(1.45f)
                                .height(46.dp),
                            shape = RoundedCornerShape(13.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "一键应用到阅读设置",
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }

        // 4. Unknown real words section header
        if (result.unknownRealWords.isNotEmpty()) {
            item(key = "unknown_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, start = 2.dp, end = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "本次未认识的真词（${result.unknownRealWords.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    if (result.unknownRealWords.size > COLLAPSED_UNKNOWN_PREVIEW_COUNT) {
                        TextButton(
                            onClick = onToggleUnknownWordsExpanded,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (unknownWordsExpanded) {
                                    "收起"
                                } else {
                                    "展开全部 (${result.unknownRealWords.size})"
                                },
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            items(visibleUnknownWords, key = { it.id }) { item ->
                UnknownWordItemCard(
                    item = item,
                    onSpeak = { onSpeakWord(item.word) },
                )
            }

            if (!unknownWordsExpanded && result.unknownRealWords.size > COLLAPSED_UNKNOWN_PREVIEW_COUNT) {
                item(key = "unknown_expand_footer") {
                    OutlinedButton(
                        onClick = onToggleUnknownWordsExpanded,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.9.dp, extended.cardBorder),
                    ) {
                        Text("查看其余 ${result.unknownRealWords.size - COLLAPSED_UNKNOWN_PREVIEW_COUNT} 个未认识词汇")
                    }
                }
            }
        } else {
            item(key = "all_known_note") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, extended.cardBorder),
                ) {
                    Text(
                        text = "本次抽测的所有真词你都认识，词汇掌握非常扎实。",
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

                item(key = "bottom_spacer") {
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}

@Composable
private fun TierMasteryBarRow(
    stat: TierMasteryStat,
    isFrontier: Boolean,
) {
    val extended = MixReadTheme.colors
    val rate = stat.correctedRate.toFloat().coerceIn(0f, 1f)
    val pct = (stat.correctedRate * 100.0).roundToInt().coerceIn(0, 100)
    val displayLabel = if (stat.tierLabel.startsWith("G", ignoreCase = true)) {
        stat.tierLabel
    } else {
        "G${stat.tier} ${stat.tierLabel}"
    }
    val barColor = when {
        isFrontier -> MaterialTheme.colorScheme.tertiary
        stat.correctedRate >= 0.80 -> MaterialTheme.colorScheme.primary
        stat.correctedRate >= 0.50 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isFrontier) extended.accentSoft.copy(alpha = 0.45f) else Color.Transparent)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = displayLabel,
            modifier = Modifier.width(86.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (isFrontier) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isFrontier) extended.accentText else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(extended.subtleDivider),
        ) {
            if (rate > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(rate)
                        .clip(RoundedCornerShape(999.dp))
                        .background(barColor),
                )
            }
            // 50% mastery frontier marker
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(1.5.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)),
            )
        }

        Text(
            text = "$pct%",
            modifier = Modifier.width(38.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (isFrontier) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isFrontier) extended.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

@Composable
private fun UnknownWordItemCard(
    item: VocabAssessmentItem,
    onSpeak: () -> Unit,
) {
    val extended = MixReadTheme.colors
    val gloss = buildString {
        if (item.pos.isNotBlank()) {
            append(item.pos.trim())
            if (item.meaning.isNotBlank()) append(' ')
        }
        append(item.meaning.trim())
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.8.dp, extended.cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = item.word,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (item.reading.isNotBlank()) {
                        Text(
                            text = item.reading,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = extended.quietBadgeBg,
                    ) {
                        Text(
                            text = "G${item.tier}",
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = extended.quietBadgeText,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (gloss.isNotBlank()) {
                    Text(
                        text = gloss,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            IconButton(
                onClick = onSpeak,
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    imageVector = MixReadIcons.VolumeUp,
                    contentDescription = "朗读 ${item.word}",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private fun formatVocabCount(count: Int): String = String.format(Locale.US, "%,d", count)
