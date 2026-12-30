package io.mixread.app.ui.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.model.VocabTier

@Immutable
private data class OnboardingDemoWord(
    val id: String,
    val english: String,
    val phonetic: String,
    val chineseHint: String,
    val meaning: String,
)

@Immutable
private data class VocabStartOption(
    val floorTier: Int,
    val label: String,
    val subtitle: String,
)

private val VocabStartOptions = listOf(
    VocabStartOption(floorTier = 1, label = "从基础开始", subtitle = "显示 G1–G6"),
    VocabStartOption(floorTier = 3, label = "高中已稳", subtitle = "静音小学/初中"),
    VocabStartOption(floorTier = 4, label = "四级已稳", subtitle = "从四级开始替换"),
    VocabStartOption(floorTier = 5, label = "六级已稳", subtitle = "专注高阶与考研"),
)

private val DemoWords = listOf(
    OnboardingDemoWord(
        id = "bitter_cold",
        english = "bitter cold",
        phonetic = "/ˈbɪtər koʊld/",
        chineseHint = "严寒",
        meaning = "严寒；刺骨的寒冷",
    ),
    OnboardingDemoWord(
        id = "hometown",
        english = "hometown",
        phonetic = "/ˈhoʊmtaʊn/",
        chineseHint = "故乡",
        meaning = "n. 故乡；家乡",
    ),
)

@Composable
fun OnboardingScreen(
    initialFloorTier: Int = 1,
    onTryGuxiang: (floorTier: Int) -> Unit,
    onEnterBookshelf: (floorTier: Int) -> Unit,
    onStartVocabTest: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val extended = MixReadTheme.colors
    var selectedFloorTier by remember(initialFloorTier) {
        mutableIntStateOf(initialFloorTier.coerceIn(1, 6))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Brand header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MixReadIcons.Bookshelf,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Text(
                    text = "MixRead",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "沉浸读小说，顺手记单词",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "只在合适的语境里自然替换少量英文，不打断故事节奏。每读完 30 分钟，可选 1 分钟轻回看。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Interactive reading preview card — fixes FlowRow itemVerticalAlignment bug!
            OnboardingMixReadDemoCard(modifier = Modifier.fillMaxWidth())

            // One-step starting vocabulary floor selector
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "我的词汇起点",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "（屏蔽已稳基础词，名额留给新词）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        VocabStartChip(
                            option = VocabStartOptions[0],
                            selected = selectedFloorTier == VocabStartOptions[0].floorTier,
                            onClick = { selectedFloorTier = VocabStartOptions[0].floorTier },
                            modifier = Modifier.weight(1f),
                        )
                        VocabStartChip(
                            option = VocabStartOptions[1],
                            selected = selectedFloorTier == VocabStartOptions[1].floorTier,
                            onClick = { selectedFloorTier = VocabStartOptions[1].floorTier },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        VocabStartChip(
                            option = VocabStartOptions[2],
                            selected = selectedFloorTier == VocabStartOptions[2].floorTier,
                            onClick = { selectedFloorTier = VocabStartOptions[2].floorTier },
                            modifier = Modifier.weight(1f),
                        )
                        VocabStartChip(
                            option = VocabStartOptions[3],
                            selected = selectedFloorTier == VocabStartOptions[3].floorTier,
                            onClick = { selectedFloorTier = VocabStartOptions[3].floorTier },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (VocabStartOptions.none { it.floorTier == selectedFloorTier }) {
                        Text(
                            text = "已按词汇量测试校准起点：${VocabTier.shortLabelZh(selectedFloorTier)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (onStartVocabTest != null) {
                        TextButton(
                            onClick = onStartVocabTest,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "不确定起点？1 分钟测词汇量 →",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            // Quiet local-first note
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = extended.quietBadgeBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = MixReadIcons.Sparkle,
                        contentDescription = null,
                        tint = extended.quietBadgeText,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "内置 4 本离线公版名著 · 零广告 · 书源与学习记录全留在本机",
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.quietBadgeText,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Primary actions
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { onTryGuxiang(selectedFloorTier) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Icon(
                    imageVector = MixReadIcons.Book,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "直接试读《故乡》",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            OutlinedButton(
                onClick = { onEnterBookshelf(selectedFloorTier) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, extended.cardBorder),
            ) {
                Text(
                    text = "进入书架",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingMixReadDemoCard(
    modifier: Modifier = Modifier,
) {
    val extended = MixReadTheme.colors
    var selectedWord by remember { mutableStateOf<OnboardingDemoWord?>(DemoWords.last()) }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.75.dp, extended.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "轻点英文词查看释义",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "《故乡》试读片段",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Root fix for the red-box alignment bug:
            // itemVerticalAlignment = Alignment.Bottom keeps Chinese runs flush with
            // the bottom baseline of the two-line word chips (hint on top, English below).
            val plainRunStyle = MaterialTheme.typography.titleMedium.copy(
                fontSize = 17.sp,
                lineHeight = 22.sp,
            )
            // Chip has vertical = 3.dp bottom padding inside it; matching 3.dp aligns baselines.
            val plainRunModifier = Modifier.padding(bottom = 3.dp)

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = "我冒了",
                    style = plainRunStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = plainRunModifier,
                )
                OnboardingDemoWordChip(
                    word = DemoWords[0],
                    selected = selectedWord?.id == DemoWords[0].id,
                    onClick = {
                        selectedWord = if (selectedWord?.id == DemoWords[0].id) null else DemoWords[0]
                    },
                )
                Text(
                    text = "，回到别了二十年的",
                    style = plainRunStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = plainRunModifier,
                )
                OnboardingDemoWordChip(
                    word = DemoWords[1],
                    selected = selectedWord?.id == DemoWords[1].id,
                    onClick = {
                        selectedWord = if (selectedWord?.id == DemoWords[1].id) null else DemoWords[1]
                    },
                )
                Text(
                    text = "去。",
                    style = plainRunStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = plainRunModifier,
                )
            }

            AnimatedVisibility(visible = selectedWord != null) {
                selectedWord?.let { word ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = word.english,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Text(
                                    text = word.phonetic,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                                )
                            }
                            Text(
                                text = word.meaning,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingDemoWordChip(
    word: OnboardingDemoWord,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    val bgColor = if (selected) extended.chipSelectedBg else extended.chipBg
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    } else {
        extended.cardBorder.copy(alpha = 0.7f)
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bgColor,
        border = BorderStroke(0.75.dp, borderColor),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = word.chineseHint,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                ),
                color = extended.hintText,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            Text(
                text = word.english,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    textDecoration = TextDecoration.Underline,
                ),
                color = extended.chipText,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun VocabStartChip(
    option: VocabStartOption,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = MixReadTheme.colors
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(13.dp),
        color = if (selected) extended.chipSelectedBg else MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = if (selected) 1.25.dp else 0.75.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else extended.cardBorder,
        ),
    ) {
        Column(
            modifier = Modifier.padding(PaddingValues(horizontal = 12.dp, vertical = 10.dp)),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) extended.chipText else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (selected) {
                    Icon(
                        imageVector = MixReadIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            Text(
                text = option.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) extended.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
