package io.mixread.app.ui.learn

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.data.db.DailyStatEntity
import io.mixread.app.data.db.ReadingReceiptEntity
import io.mixread.app.data.db.WordStateEntity
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.mixread.SelectablePillButton
import io.mixread.app.ui.theme.MixReadTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val DAY_MILLIS: Long = 86_400_000L

@Immutable
data class FootprintWordUi(
    val wordId: String,
    val target: String,
    val reading: String,
    val meaning: String,
    val stage: Int,
    val exposures: Int,
    val familiar: Boolean,
    val muted: Boolean,
    val firstBookTitle: String,
    val firstChapterTitle: String,
    val firstSnippet: String,
    val dueMillis: Long = Long.MAX_VALUE,
)

private enum class LearnSectionTab(val label: String) {
    TIMELINE("时间轴"),
    WORDBOOK("词汇足迹"),
}

private enum class WordFilter(val label: String) {
    ALL("全部"),
    LEARNING("眼熟中"),
    FAMILIAR("已掌握"),
    MUTED("已暂缓"),
}

/**
 * Unified MixRead v2 Learning Hub tab:
 * - Aggregate reading time, hanzi read, words encountered, and words consolidated
 * - Micro-receipt timeline (no stressful streak pressure or punishment)
 * - Vocabulary footprint wordbook with search, stage filter, speak, and FSRS-5 dormancy toggle
 * - Entry point to custom multilingual wordpack import
 */
@Composable
fun LearningHubScreen(
    dailyStats: List<DailyStatEntity>,
    receipts: List<ReadingReceiptEntity>,
    wordStates: List<WordStateEntity>,
    wordDisplayResolver: (WordStateEntity) -> FootprintWordUi,
    onOpenMixReadSettings: () -> Unit,
    onOpenManagePacks: () -> Unit,
    onStartSwipeQuiz: (() -> Unit)? = null,
    onSpeakWord: (wordId: String, target: String) -> Unit = { _, _ -> },
    onToggleMute: (wordId: String, muted: Boolean) -> Unit = { _, _ -> },
    lastVocabEstimate: Int = 0,
    lastVocabCefr: String = "",
    onStartVocabTest: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var activeSection by remember { mutableStateOf(LearnSectionTab.TIMELINE) }
    var searchQuery by remember { mutableStateOf("") }
    var wordFilter by remember { mutableStateOf(WordFilter.ALL) }

    val totalSeconds = remember(dailyStats) { dailyStats.sumOf { it.readingSeconds } }
    val totalMinutes = (totalSeconds / 60L).toInt()
    val totalHanzi = remember(dailyStats) { dailyStats.sumOf { it.hanziRead } }
    val encounteredCount = remember(wordStates) { wordStates.count { it.exposures > 0 } }
    val consolidatedCount = remember(wordStates) { wordStates.count { it.familiar && !it.muted } }

    val resolvedWords = remember(wordStates, wordDisplayResolver) {
        wordStates
            .filter { it.exposures > 0 || it.muted }
            .sortedByDescending { it.firstSeenMillis }
            .map(wordDisplayResolver)
    }

    val filteredWords = remember(resolvedWords, searchQuery, wordFilter) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        resolvedWords.filter { word ->
            val passFilter = when (wordFilter) {
                WordFilter.ALL -> true
                WordFilter.LEARNING -> !word.familiar && !word.muted
                WordFilter.FAMILIAR -> word.familiar && !word.muted
                WordFilter.MUTED -> word.muted
            }
            val passQuery = q.isEmpty() ||
                word.target.lowercase(Locale.ROOT).contains(q) ||
                word.meaning.lowercase(Locale.ROOT).contains(q) ||
                word.firstBookTitle.lowercase(Locale.ROOT).contains(q)
            passFilter && passQuery
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "学习",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenManagePacks) {
                    Text("自定义词库")
                }
                IconButton(onClick = onOpenMixReadSettings) {
                    Icon(MixReadIcons.Tune, contentDescription = "混合阅读设置")
                }
            }
        }

        // Summary Card
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SummaryStat("累计静读", "${totalMinutes} 分")
                    SummaryStat("阅读字数", formatCompactCount(totalHanzi))
                    SummaryStat("累计偶遇", "$encounteredCount 词")
                    SummaryStat("已眼熟", "$consolidatedCount 词")
                }
                if (onStartVocabTest != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MixReadTheme.colors.paperCanvas,
                        border = BorderStroke(0.9.dp, MixReadTheme.colors.cardBorder),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = MixReadIcons.Sparkle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = "词汇量测试",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Text(
                                    text = if (lastVocabEstimate > 0) {
                                        buildString {
                                            append("上次评估：约 ")
                                            append(String.format(Locale.US, "%,d", lastVocabEstimate))
                                            append(" 词")
                                            if (lastVocabCefr.isNotBlank()) {
                                                append(" · CEFR ")
                                                append(lastVocabCefr)
                                            }
                                        }
                                    } else {
                                        "约 1–2.5 分钟 · 校准你的阅读起点"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = onStartVocabTest,
                                shape = RoundedCornerShape(11.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = "开始测词汇量",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                if (onStartSwipeQuiz != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(
                            onClick = onStartSwipeQuiz,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("刷词卡片测试（随时可停）")
                        }
                        Text(
                            text = if (encounteredCount > 0) {
                                "优先抽选已读小说中的 $encounteredCount 个词 · 左滑还不熟 / 右滑太简单 · 附原句片段"
                            } else {
                                "从当前词汇起点随机摸底 · 左滑还不熟 / 右滑太简单 · 附内置名著片段"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Section switch
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (tab in LearnSectionTab.entries) {
                SelectablePillButton(
                    text = tab.label,
                    selected = activeSection == tab,
                    modifier = Modifier.weight(1f),
                    onClick = { activeSection = tab },
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        when (activeSection) {
            LearnSectionTab.TIMELINE -> {
                if (receipts.isEmpty() && dailyStats.isEmpty()) {
                    EmptyLearnCard(
                        title = "还没有阅读微收据",
                        subtitle = "安静地读几章小说，每次满 30 分钟都会留下一张温和的小结卡片。",
                        actionLabel = "管理或导入词库",
                        onAction = onOpenManagePacks,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(receipts, key = { it.receiptId }) { receipt ->
                            ReceiptTimelineCard(receipt)
                        }
                        if (receipts.isEmpty()) {
                            items(dailyStats, key = { it.dateIso }) { stat ->
                                DailyStatFallbackCard(stat)
                            }
                        }
                        item { Spacer(Modifier.height(80.dp)) }
                    }
                }
            }

            LearnSectionTab.WORDBOOK -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("搜索外文、释义或初遇书名") },
                        leadingIcon = { Icon(MixReadIcons.Search, contentDescription = null) },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (filter in WordFilter.entries) {
                            SelectablePillButton(
                                text = filter.label,
                                selected = wordFilter == filter,
                                modifier = Modifier.weight(1f),
                                onClick = { wordFilter = filter },
                            )
                        }
                    }
                    Text(
                        text = "「暂缓」按 FSRS-5 休眠 30–365 天，遗忘前再裸读轻检；批量屏蔽基础词请用上方「词汇量测试」。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (filteredWords.isEmpty()) {
                    EmptyLearnCard(
                        title = "暂无匹配的词汇足迹",
                        subtitle = "开启混合阅读后，你在小说里遇见的词都会记住初次相遇的书名和章节。",
                        actionLabel = "导入自定义词库",
                        onAction = onOpenManagePacks,
                    )
                } else {
                    val nowMillis = remember(wordStates, activeSection, wordFilter) {
                        System.currentTimeMillis()
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filteredWords, key = { it.wordId }) { item ->
                            FootprintWordRow(
                                word = item,
                                nowMillis = nowMillis,
                                onSpeak = { onSpeakWord(item.wordId, item.target) },
                                onToggleMute = { onToggleMute(item.wordId, !item.muted) },
                            )
                        }
                        item { Spacer(Modifier.height(80.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ReceiptTimelineCard(receipt: ReadingReceiptEntity) {
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    val timeLabel = remember(receipt.endedAtMillis) { formatter.format(Date(receipt.endedAtMillis)) }
    val minutes = (receipt.effectiveSeconds / 60.0).toInt().coerceAtLeast(1)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MixReadTheme.colors.paperCanvas,
        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = if (receipt.bookTitle.isNotBlank()) "《${receipt.bookTitle}》" else "阅读小结",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MixReadTheme.colors.hintText,
                )
            }
            Text(
                text = "静读 ${minutes} 分钟 · 偶遇 ${receipt.encounterCount} 词 · 巩固 ${receipt.newFamiliarCount + receipt.reviewedCount} 词",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (receipt.message.isNotBlank()) {
                Text(
                    text = receipt.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun DailyStatFallbackCard(stat: DailyStatEntity) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
    ) {
        Row(
            modifier = Modifier.padding(14.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stat.dateIso, style = MaterialTheme.typography.titleSmall)
            Text(
                text = "${stat.readingSeconds / 60} 分钟 · 新词 +${stat.newWords} · 巩固 ${stat.consolidatedWords}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FootprintWordRow(
    word: FootprintWordUi,
    nowMillis: Long,
    onSpeak: () -> Unit,
    onToggleMute: () -> Unit,
) {
    val dormancyBadge = remember(word.muted, word.dueMillis, nowMillis) {
        formatDormancyBadgeLabel(word.muted, word.dueMillis, nowMillis)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = word.target,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (word.reading.isNotBlank()) {
                            Text(
                                text = word.reading,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (dormancyBadge != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MixReadTheme.colors.quietBadgeBg,
                            ) {
                                Text(
                                    text = dormancyBadge,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MixReadTheme.colors.quietBadgeText,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    Text(
                        text = word.meaning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onSpeak, modifier = Modifier.size(36.dp)) {
                    Icon(MixReadIcons.VolumeUp, contentDescription = "朗读", tint = MaterialTheme.colorScheme.primary)
                }
                TextButton(onClick = onToggleMute) {
                    Text(if (word.muted) "恢复" else "暂缓")
                }
            }
            if (word.firstBookTitle.isNotBlank()) {
                HorizontalDivider(color = MixReadTheme.colors.subtleDivider)
                Text(
                    text = "初遇于《${word.firstBookTitle}》${if (word.firstChapterTitle.isNotBlank()) " · ${word.firstChapterTitle}" else ""} · 见 ${word.exposures} 次",
                    style = MaterialTheme.typography.labelSmall,
                    color = MixReadTheme.colors.hintText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal fun formatDormancyBadgeLabel(
    muted: Boolean,
    dueMillis: Long,
    nowMillis: Long,
): String? {
    if (!muted) return null
    if (dueMillis in 1L until Long.MAX_VALUE && dueMillis > nowMillis) {
        val diffMillis = dueMillis - nowMillis
        val days = (diffMillis.toDouble() / DAY_MILLIS.toDouble()).roundToInt().coerceAtLeast(1)
        return "暂缓 $days 天"
    }
    return "已暂缓"
}

@Composable
private fun EmptyLearnCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

private fun formatCompactCount(count: Long): String = when {
    count >= 10_000L -> String.format(Locale.ROOT, "%.1f万", count / 10_000.0)
    else -> count.toString()
}
