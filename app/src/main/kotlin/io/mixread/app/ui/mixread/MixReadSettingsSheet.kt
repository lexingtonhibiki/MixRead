package io.mixread.app.ui.mixread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.data.prefs.MixReadPrefs
import io.mixread.app.data.prefs.MixReadPrefsState
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.engine.MixReadDensityPolicy
import io.mixread.core.lexicon.MixReadLocaleMapper
import io.mixread.core.model.VocabTier
import kotlin.math.roundToInt

/**
 * MixRead v2 learning control sheet:
 * - Instant master switch
 * - 4-choice "我的词汇起点" floor selector silencing G1–G6 noise + collapsible dual-range filter
 * - Density 1–4 (`极轻 / 适中 / 较密 / 密集`)
 * - English accent selector (`美式 (US)` / `英式 (UK)`) + instant preview ("schedule")
 * - Multi-select wordpacks + target language switcher + Manage Custom Packs button
 * - Hints, auto-speak, review interval (10–60 min, default 30), protected words
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MixReadSettingsSheet(
    show: Boolean,
    prefs: MixReadPrefsState,
    availablePacks: List<MixReadPackChip>,
    availableLanguagePairs: List<String> = listOf("zh-en"),
    onDismiss: () -> Unit,
    onUpdatePrefs: ((MixReadPrefsState) -> MixReadPrefsState) -> Unit,
    onPreviewAccent: (accent: String, sampleWord: String) -> Unit,
    onOpenManagePacks: () -> Unit,
    onOpenLearningStats: (() -> Unit)? = null,
    mutedWordIds: Set<String> = emptySet(),
    onSpeakWord: ((wordId: String, text: String) -> Unit)? = null,
) {
    if (!show) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var advancedTierExpanded by remember(show) { mutableStateOf(false) }
    var advancedMoreExpanded by remember(show) { mutableStateOf(false) }
    var previewPack by remember(show) { mutableStateOf<MixReadPackChip?>(null) }
    var protectedBuffer by remember(show) {
        mutableStateOf(prefs.protectedWords.sorted().joinToString("，"))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "MixRead 混合阅读",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                if (onOpenLearningStats != null) {
                    TextButton(onClick = {
                        onDismiss()
                        onOpenLearningStats()
                    }) {
                        Text("学习统计")
                    }
                }
            }

            // 1. Master switch
            SettingSwitchRow(
                title = "开启混合阅读",
                subtitle = if (prefs.mixreadEnabled) {
                    "当前密度：${MixReadDensityPolicy.shortLabelZh(prefs.densityLevel)} · 起点：${VocabTier.floorPresetLabelZh(prefs.vocabFloorTier)}"
                } else {
                    "已关闭，保持纯中文排版"
                },
                checked = prefs.mixreadEnabled,
                onCheckedChange = { enabled -> onUpdatePrefs { it.copy(mixreadEnabled = enabled) } },
            )

            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

            // 2. 4-choice "我的词汇起点" floor selector (silences G1–G6 noise)
            Text(
                text = "我的词汇起点",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val floorPresets = listOf(
                VocabTier.FLOOR_FROM_BASIC to "从基础开始",
                VocabTier.FLOOR_HIGH_SCHOOL_READY to "高中已稳",
                VocabTier.FLOOR_CET4_READY to "四级已稳",
                VocabTier.FLOOR_CET6_READY to "六级已稳",
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((floorTier, label) in floorPresets) {
                    val selected = prefs.vocabFloorTier == floorTier ||
                        (floorTier == VocabTier.FLOOR_FROM_BASIC && prefs.vocabFloorTier <= 2)
                    SelectablePillButton(
                        text = label,
                        selected = selected,
                        enabled = prefs.mixreadEnabled,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onUpdatePrefs { current ->
                                current.copy(
                                    vocabFloorTier = floorTier,
                                    vocabCeilingTier = maxOf(floorTier, current.vocabCeilingTier),
                                )
                            }
                        },
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { advancedTierExpanded = !advancedTierExpanded }
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "高级难度区间：${VocabTier.shortLabelZh(prefs.vocabFloorTier)} ~ ${VocabTier.shortLabelZh(prefs.vocabCeilingTier)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = if (advancedTierExpanded) "收起" else "自定义",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            AnimatedVisibility(visible = advancedTierExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "下限静音（跳过已掌握阶层）：${VocabTier.shortLabelZh(prefs.vocabFloorTier)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = prefs.vocabFloorTier.toFloat(),
                        onValueChange = { raw ->
                            val f = raw.roundToInt().coerceIn(1, 6)
                            onUpdatePrefs { cur ->
                                cur.copy(vocabFloorTier = f, vocabCeilingTier = maxOf(f, cur.vocabCeilingTier))
                            }
                        },
                        valueRange = 1f..6f,
                        steps = 4,
                        enabled = prefs.mixreadEnabled,
                    )
                    Text(
                        text = "上限封顶：${VocabTier.shortLabelZh(prefs.vocabCeilingTier)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = prefs.vocabCeilingTier.toFloat(),
                        onValueChange = { raw ->
                            val c = raw.roundToInt().coerceIn(1, 6)
                            onUpdatePrefs { cur ->
                                cur.copy(vocabFloorTier = minOf(cur.vocabFloorTier, c), vocabCeilingTier = c)
                            }
                        },
                        valueRange = 1f..6f,
                        steps = 4,
                        enabled = prefs.mixreadEnabled,
                    )
                }
            }

            // 3. Density 1–4 (R16 calibrated: 极轻 / 适中 / 较密 / 密集)
            Text(
                text = "替换密度",
                style = MaterialTheme.typography.titleSmall,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (level in 1..4) {
                    SelectablePillButton(
                        text = MixReadDensityPolicy.shortLabelZh(level),
                        selected = prefs.densityLevel == level,
                        enabled = prefs.mixreadEnabled,
                        modifier = Modifier.weight(1f),
                        onClick = { onUpdatePrefs { it.copy(densityLevel = level) } },
                    )
                }
            }

            // 4. Language pair switcher (shown when custom multilingual packs exist)
            if (availableLanguagePairs.size > 1) {
                Text(text = "目标语言", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (pair in availableLanguagePairs) {
                        SelectablePillButton(
                            text = MixReadLocaleMapper.displayLabelForPair(pair),
                            selected = prefs.languagePair == pair,
                            enabled = prefs.mixreadEnabled,
                            onClick = {
                                onUpdatePrefs { cur ->
                                    val matching = availablePacks.filter { it.languagePair == pair }.map { it.id }.toSet()
                                    val retained = cur.enabledPacks.intersect(matching)
                                    val nextPacks = retained.ifEmpty { matching.ifEmpty { cur.enabledPacks } }
                                    cur.copy(languagePair = pair, enabledPacks = nextPacks)
                                }
                            },
                        )
                    }
                }
            }

            // 5. English Accent (US / UK) — shown ONLY when target language is zh -> en
            if (MixReadLocaleMapper.isChineseToEnglishPair(prefs.languagePair)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "英语口音",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    SelectablePillButton(
                        text = "美式 (US)",
                        selected = prefs.englishAccent == MixReadPrefs.ACCENT_US,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        onClick = { onUpdatePrefs { it.copy(englishAccent = MixReadPrefs.ACCENT_US) } },
                    )
                    SelectablePillButton(
                        text = "英式 (UK)",
                        selected = prefs.englishAccent == MixReadPrefs.ACCENT_UK,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        onClick = { onUpdatePrefs { it.copy(englishAccent = MixReadPrefs.ACCENT_UK) } },
                    )
                    IconButton(
                        onClick = { onPreviewAccent(prefs.englishAccent, "schedule") },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = MixReadIcons.VolumeUp,
                            contentDescription = "试听口音",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // 6. Multi-select Wordpacks + Manage Custom Packs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "启用词包", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = onOpenManagePacks) {
                    Text("管理词库 / 导入")
                }
            }
            Text(
                text = "多选自动取并集，实际生效受上方「词汇起点」过滤；点右侧「看词」预览词表",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val filteredPacks = remember(availablePacks, prefs.languagePair) {
                availablePacks.filter { it.languagePair == prefs.languagePair }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (pack in filteredPacks) {
                    val selected = pack.id in prefs.enabledPacks
                    val bg = if (selected) MixReadTheme.colors.chipSelectedBg else MaterialTheme.colorScheme.surface
                    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MixReadTheme.colors.cardBorder
                    val textColor = if (selected) MixReadTheme.colors.chipText else MaterialTheme.colorScheme.onSurface
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = if (prefs.mixreadEnabled) bg else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            width = if (selected) 1.3.dp else 1.dp,
                            color = if (prefs.mixreadEnabled) borderColor else MixReadTheme.colors.subtleDivider,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(enabled = prefs.mixreadEnabled) {
                                        onUpdatePrefs { cur ->
                                            val next = cur.enabledPacks.toMutableSet()
                                            if (pack.id in next) {
                                                if (next.size > 1) next.remove(pack.id)
                                            } else {
                                                next.add(pack.id)
                                            }
                                            cur.copy(enabledPacks = next)
                                        }
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${if (selected) "✓ " else ""}${pack.displayName} · ${pack.wordCount}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (prefs.mixreadEnabled) textColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(onClick = { previewPack = pack }) {
                                Text("看词")
                            }
                        }
                    }
                }
            }

            // 7. Inline hints & Review cycle (default 30 min, 10–60 adjustable)
            SettingSwitchRow(
                title = "显示极小字注译",
                subtitle = "初见轻微提醒，眼熟后自动淡出",
                checked = prefs.hintsEnabled,
                enabled = prefs.mixreadEnabled,
                onCheckedChange = { checked -> onUpdatePrefs { it.copy(hintsEnabled = checked) } },
            )
            SettingSwitchRow(
                title = "定时轻复习邀请",
                subtitle = "每 ${prefs.reviewMinutes} 分钟在章末或翻页间隙轻柔提醒，绝不打断阅读",
                checked = prefs.reviewEnabled,
                enabled = prefs.mixreadEnabled,
                onCheckedChange = { checked -> onUpdatePrefs { it.copy(reviewEnabled = checked) } },
            )
            if (prefs.reviewEnabled) {
                val quickMins = listOf(15, 30, 45, 60)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in quickMins) {
                        SelectablePillButton(
                            text = "${m}分钟",
                            selected = prefs.reviewMinutes == m,
                            enabled = prefs.mixreadEnabled,
                            modifier = Modifier.weight(1f),
                            onClick = { onUpdatePrefs { it.copy(reviewMinutes = m) } },
                        )
                    }
                }
                Slider(
                    value = prefs.reviewMinutes.toFloat(),
                    onValueChange = { raw ->
                        onUpdatePrefs { it.copy(reviewMinutes = raw.roundToInt().coerceIn(10, 60)) }
                    },
                    valueRange = 10f..60f,
                    steps = 9,
                    enabled = prefs.mixreadEnabled,
                )
            }

            // 8. Collapsible More Options (autoSpeak, reviewVoice, protectedWords)
            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { advancedMoreExpanded = !advancedMoreExpanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "更多设置（发音 / 保护词）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = MixReadIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = advancedMoreExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingSwitchRow(
                        title = "点词查义时自动发音",
                        subtitle = "仅主动轻点时发声；深夜护眼 ≤3500K 自动保持安静",
                        checked = prefs.autoSpeak,
                        onCheckedChange = { checked -> onUpdatePrefs { it.copy(autoSpeak = checked) } },
                    )
                    SettingSwitchRow(
                        title = "轻复习卡片提示音",
                        checked = prefs.reviewVoice,
                        onCheckedChange = { checked -> onUpdatePrefs { it.copy(reviewVoice = checked) } },
                    )
                    OutlinedTextField(
                        value = protectedBuffer,
                        onValueChange = { raw ->
                            protectedBuffer = raw
                            val words = raw.split(',', '，', '\n', '\r')
                                .map(String::trim)
                                .filter(String::isNotEmpty)
                                .toSet()
                            onUpdatePrefs { it.copy(protectedWords = words) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("保护词（逗号分隔，不替换）") },
                        minLines = 2,
                        maxLines = 4,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = onDismiss) {
                    Text("完成")
                }
            }
        }
    }

    previewPack?.let { pack ->
        MixReadPackPreviewSheet(
            packId = pack.id,
            displayName = pack.displayName,
            isBuiltIn = pack.isBuiltIn,
            vocabFloorTier = prefs.vocabFloorTier,
            vocabCeilingTier = prefs.vocabCeilingTier,
            englishAccent = prefs.englishAccent,
            mutedWordIds = mutedWordIds,
            onSpeakWord = { wordId, text ->
                if (onSpeakWord != null) {
                    onSpeakWord(wordId, text)
                } else {
                    onPreviewAccent(prefs.englishAccent, text)
                }
            },
            onDismiss = { previewPack = null },
        )
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
internal fun SelectablePillButton(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = if (selected) MixReadTheme.colors.chipSelectedBg else MaterialTheme.colorScheme.surface
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MixReadTheme.colors.cardBorder
    val textColor = if (selected) MixReadTheme.colors.chipText else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 38.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (enabled) bg else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(if (selected) 1.3.dp else 1.dp, if (enabled) borderColor else MixReadTheme.colors.subtleDivider),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) textColor else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
