package io.mixread.app.ui.mixread

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.lexicon.MixReadLexicon
import io.mixread.core.model.MixReadRule
import io.mixread.core.model.MixReadRuleOrigin
import io.mixread.core.model.VocabTier
import java.util.Locale

enum class PackPreviewSortMode(val label: String) {
    DEFAULT("默认"),
    BY_TIER("按分级"),
    BY_LENGTH("按词长"),
    ALPHABETICAL("按字母 A–Z"),
    DEFERRED("已暂缓"),
}

/**
 * Pure JVM-testable filter & sorter for [MixReadPackPreviewSheet].
 * Matches [query] case-insensitively against source, target, and gloss, optionally restricts
 * by tier or deferred status, and orders results according to [sortMode].
 */
internal fun filterPackPreviewRules(
    rules: List<MixReadRule>,
    query: String,
    tierFilter: Int?,
    sortMode: PackPreviewSortMode = PackPreviewSortMode.DEFAULT,
    mutedWordIds: Set<String> = emptySet(),
): List<MixReadRule> {
    val trimmed = query.trim()
    val hasQuery = trimmed.isNotEmpty()
    val filtered = if (!hasQuery && tierFilter == null && sortMode != PackPreviewSortMode.DEFERRED) {
        rules
    } else {
        rules.filter { rule ->
            if (sortMode == PackPreviewSortMode.DEFERRED && rule.id !in mutedWordIds) return@filter false
            if (tierFilter != null && rule.tier != tierFilter) return@filter false
            if (!hasQuery) return@filter true
            rule.source.contains(trimmed, ignoreCase = true) ||
                rule.target.contains(trimmed, ignoreCase = true) ||
                rule.gloss.orEmpty().contains(trimmed, ignoreCase = true)
        }
    }
    return when (sortMode) {
        PackPreviewSortMode.DEFAULT -> filtered
        PackPreviewSortMode.BY_TIER -> filtered.sortedWith(
            compareBy<MixReadRule> { it.tier }
                .thenBy { it.target.trim().lowercase(Locale.ROOT) },
        )
        PackPreviewSortMode.BY_LENGTH -> filtered.sortedWith(
            compareBy<MixReadRule> { it.target.trim().length }
                .thenBy { it.tier }
                .thenBy { it.target.trim().lowercase(Locale.ROOT) },
        )
        PackPreviewSortMode.ALPHABETICAL -> filtered.sortedWith(
            compareBy<MixReadRule> { it.target.trim().lowercase(Locale.ROOT) }
                .thenBy { it.source },
        )
        PackPreviewSortMode.DEFERRED -> filtered.sortedWith(
            compareBy<MixReadRule> { it.tier }
                .thenBy { it.target.trim().lowercase(Locale.ROOT) },
        )
    }
}

/**
 * Lightweight searchable preview sheet letting readers inspect every word/rule inside a pack,
 * filter by G1–G6 tier, see which words are muted or below the current starting floor, and play audio.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixReadPackPreviewSheet(
    packId: String,
    displayName: String,
    isBuiltIn: Boolean,
    vocabFloorTier: Int,
    vocabCeilingTier: Int,
    englishAccent: String,
    mutedWordIds: Set<String> = emptySet(),
    onSpeakWord: (wordId: String, text: String) -> Unit,
    onDismiss: () -> Unit,
    onToggleMute: ((wordId: String, muted: Boolean) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val externalRevision = MixReadLexicon.externalRevision.value
    val allRules = remember(packId, externalRevision) {
        MixReadLexicon.rulesForSinglePack(packId)
    }
    var searchQuery by remember(packId) { mutableStateOf("") }
    var selectedTier by remember(packId) { mutableStateOf<Int?>(null) }
    var selectedSort by remember(packId) { mutableStateOf(PackPreviewSortMode.DEFAULT) }

    val tierCounts = remember(allRules) {
        val counts = IntArray(VocabTier.MAX + 1)
        for (rule in allRules) {
            val t = rule.tier.coerceIn(VocabTier.MIN, VocabTier.MAX)
            counts[t]++
        }
        counts
    }
    val deferredInPackCount = remember(allRules, mutedWordIds) {
        allRules.count { it.id in mutedWordIds }
    }
    val effectiveCount = remember(allRules, isBuiltIn, vocabFloorTier, vocabCeilingTier, mutedWordIds) {
        if (!isBuiltIn) {
            allRules.count { it.enabled && it.id !in mutedWordIds }
        } else {
            allRules.count { rule ->
                rule.enabled &&
                    rule.id !in mutedWordIds &&
                    (rule.origin != MixReadRuleOrigin.BUILTIN || rule.tier in vocabFloorTier..vocabCeilingTier)
            }
        }
    }
    val filteredRules = remember(allRules, searchQuery, selectedTier, selectedSort, mutedWordIds) {
        filterPackPreviewRules(
            rules = allRules,
            query = searchQuery,
            tierFilter = selectedTier,
            sortMode = selectedSort,
            mutedWordIds = mutedWordIds,
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp)
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (isBuiltIn) {
                            "共 ${allRules.size} 词 · 当前起点生效 $effectiveCount 词"
                        } else {
                            "共 ${allRules.size} 条 · 自定义词包/规则不受内置起点过滤"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(MixReadIcons.Close, contentDescription = "关闭")
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("搜索中文、英文或释义") },
                leadingIcon = {
                    Icon(
                        imageVector = MixReadIcons.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(MixReadIcons.Close, contentDescription = "清空", modifier = Modifier.size(18.dp))
                        }
                    }
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (mode in PackPreviewSortMode.entries) {
                    val label = if (mode == PackPreviewSortMode.DEFERRED && deferredInPackCount > 0) {
                        "${mode.label} ($deferredInPackCount)"
                    } else {
                        mode.label
                    }
                    SelectablePillButton(
                        text = label,
                        selected = selectedSort == mode,
                        onClick = { selectedSort = mode },
                    )
                }
            }

            if (isBuiltIn) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SelectablePillButton(
                        text = "全部 (${allRules.size})",
                        selected = selectedTier == null,
                        onClick = { selectedTier = null },
                    )
                    for (tier in VocabTier.MIN..VocabTier.MAX) {
                        val count = tierCounts[tier]
                        if (count > 0) {
                            SelectablePillButton(
                                text = "${VocabTier.shortLabelZh(tier)} ($count)",
                                selected = selectedTier == tier,
                                onClick = { selectedTier = if (selectedTier == tier) null else tier },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

            if (filteredRules.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (selectedSort == PackPreviewSortMode.DEFERRED && deferredInPackCount == 0) {
                            "当前词包暂无已暂缓词条"
                        } else {
                            "没有匹配的词条"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items = filteredRules, key = { it.id }) { rule ->
                        val isMuted = rule.id in mutedWordIds
                        val isBelowFloor = isBuiltIn &&
                            rule.origin == MixReadRuleOrigin.BUILTIN &&
                            rule.tier !in vocabFloorTier..vocabCeilingTier
                        val isEnglish = rule.lang.startsWith("en", ignoreCase = true)
                        val phonetic = if (isEnglish && englishAccent == "en-GB" && !rule.ipaUk.isNullOrBlank()) {
                            "${rule.ipaUk} (UK)"
                        } else {
                            rule.reading.orEmpty()
                        }
                        PackPreviewWordRow(
                            rule = rule,
                            phonetic = phonetic,
                            isMuted = isMuted,
                            isBelowFloor = isBelowFloor,
                            onSpeak = { onSpeakWord(rule.id, rule.target) },
                            onToggleMute = onToggleMute?.let { toggle ->
                                { toggle(rule.id, !isMuted) }
                            },
                        )
                    }
                    item { Spacer(Modifier.height(4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun PackPreviewWordRow(
    rule: MixReadRule,
    phonetic: String,
    isMuted: Boolean,
    isBelowFloor: Boolean,
    onSpeak: () -> Unit,
    onToggleMute: (() -> Unit)? = null,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "${rule.source} → ${rule.target}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isMuted || isBelowFloor) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    PreviewTag(
                        label = if (rule.isRegex) "正则" else VocabTier.shortLabelZh(rule.tier),
                    )
                    if (isMuted) {
                        PreviewTag(label = "已暂缓")
                    } else if (isBelowFloor) {
                        PreviewTag(label = "低于起点")
                    }
                }
                val metaText = listOfNotNull(
                    phonetic.takeIf { it.isNotBlank() },
                    rule.gloss?.takeIf { it.isNotBlank() && it != rule.source },
                ).joinToString(" · ")
                if (metaText.isNotBlank()) {
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onToggleMute != null) {
                Surface(
                    onClick = onToggleMute,
                    shape = RoundedCornerShape(8.dp),
                    color = MixReadTheme.colors.quietBadgeBg,
                ) {
                    Text(
                        text = if (isMuted) "恢复" else "暂缓",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            IconButton(
                onClick = onSpeak,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = MixReadIcons.VolumeUp,
                    contentDescription = "试听",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun PreviewTag(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MixReadTheme.colors.quietBadgeBg,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MixReadTheme.colors.quietBadgeText,
            maxLines = 1,
        )
    }
}
