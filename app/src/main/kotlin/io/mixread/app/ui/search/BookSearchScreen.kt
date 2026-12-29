package io.mixread.app.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.ui.bookshelf.MinimalBookCover
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.theme.MixReadTheme
import kotlinx.coroutines.delay

@Immutable
data class SearchResultItem(
    val id: String,
    val bookUrl: String,
    val name: String,
    val author: String,
    val latestChapterTitle: String,
    val intro: String,
    val sourceUrl: String,
    val sourceName: String,
    val respondTimeMs: Long,
    val kind: String = "",
    val wordCount: String = "",
)

@Immutable
data class SearchBookDetailState(
    val item: SearchResultItem,
    val loading: Boolean = false,
    val intro: String = item.intro,
    val chapters: List<String> = emptyList(),
    val errorMessage: String? = null,
)

@Immutable
data class BookSearchUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val enabledSourceCount: Int = 0,
    val searchedSourceCount: Int = 0,
    val results: List<SearchResultItem> = emptyList(),
    val errorMessage: String? = null,
    val selectedDetail: SearchBookDetailState? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookSearchScreen(
    state: BookSearchUiState,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onCancelSearch: () -> Unit,
    onBack: () -> Unit,
    onSelectResult: (SearchResultItem) -> Unit,
    onDismissDetail: () -> Unit,
    onAddToShelf: (SearchResultItem) -> Unit,
    onAddAndRead: (SearchResultItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = MixReadTheme.colors
    var localQuery by remember(state.query) { mutableStateOf(state.query) }

    // Debounce concurrent source search while typing; cancel on empty input
    LaunchedEffect(localQuery) {
        val trimmed = localQuery.trim()
        if (trimmed == state.query.trim()) return@LaunchedEffect
        onQueryChange(localQuery)
        if (trimmed.isEmpty()) {
            onCancelSearch()
            return@LaunchedEffect
        }
        delay(350L)
        onSubmitSearch(trimmed)
    }

    // Sort results by source response speed (fastest first)
    val sortedResults = remember(state.results) {
        state.results.sortedWith(
            compareBy<SearchResultItem> { it.respondTimeMs }
                .thenBy { it.name },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Search Bar Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = {
                onCancelSearch()
                onBack()
            }) {
                Icon(
                    imageVector = MixReadIcons.Back,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }

            OutlinedTextField(
                value = localQuery,
                onValueChange = { localQuery = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = {
                    Text(
                        text = if (state.enabledSourceCount > 0) {
                            "搜书名或作者（${state.enabledSourceCount} 个书源）"
                        } else {
                            "搜书名或作者"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = MixReadIcons.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                },
                trailingIcon = {
                    if (localQuery.isNotEmpty()) {
                        IconButton(onClick = {
                            localQuery = ""
                            onQueryChange("")
                            onCancelSearch()
                        }) {
                            Icon(
                                imageVector = MixReadIcons.Close,
                                contentDescription = "清除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = extended.cardBorder,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        val trimmed = localQuery.trim()
                        if (trimmed.isNotEmpty()) {
                            onSubmitSearch(trimmed)
                        }
                    },
                ),
            )
        }

        // Streaming progress status bar
        if (state.isSearching || state.searchedSourceCount > 0) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (state.isSearching && state.enabledSourceCount > 0) {
                    val progress = (state.searchedSourceCount.toFloat() / state.enabledSourceCount.toFloat())
                        .coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = extended.subtleDivider,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (state.isSearching) {
                            "并发检索 ${state.searchedSourceCount}/${state.enabledSourceCount} 源 · 已找到 ${sortedResults.size} 条（按响应速度排序）"
                        } else {
                            "已完成 ${state.searchedSourceCount}/${state.enabledSourceCount} 源 · 共 ${sortedResults.size} 条结果"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.isSearching) {
                        TextButton(
                            onClick = onCancelSearch,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("停止", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        if (sortedResults.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when {
                        state.isSearching -> {
                            CircularProgressIndicator(
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = "正在向已启用书源并发搜书…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        state.enabledSourceCount == 0 -> {
                            Icon(
                                imageVector = MixReadIcons.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = "暂无已启用的书源",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "可在「我的 → 书源与本地书」导入书源 JSON，或先阅读内置公版名著。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        localQuery.isBlank() -> {
                            Icon(
                                imageVector = MixReadIcons.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = "输入书名或作者，并发流式搜书",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        else -> {
                            Text(
                                text = "未找到匹配结果，可换个关键词重试",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(sortedResults, key = { it.id }) { item ->
                    SearchResultCard(
                        item = item,
                        onClick = { onSelectResult(item) },
                        onQuickRead = { onAddAndRead(item) },
                    )
                }
            }
        }
    }

    // Detail & TOC Preview Bottom Sheet
    state.selectedDetail?.let { detail ->
        ModalBottomSheet(
            onDismissRequest = onDismissDetail,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    MinimalBookCover(
                        title = detail.item.name,
                        author = detail.item.author,
                        modifier = Modifier
                            .width(64.dp)
                            .height(88.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = detail.item.name,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = listOfNotNull(
                                detail.item.author.takeIf { it.isNotBlank() },
                                detail.item.sourceName.takeIf { it.isNotBlank() },
                                "${detail.item.respondTimeMs} ms",
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (detail.item.latestChapterTitle.isNotBlank()) {
                            Text(
                                text = "最新：${detail.item.latestChapterTitle}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                val introText = detail.intro.trim()
                if (introText.isNotEmpty()) {
                    Text(
                        text = introText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                HorizontalDivider(color = extended.subtleDivider, thickness = 0.75.dp)

                // TOC Preview
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (detail.chapters.isNotEmpty()) {
                            "目录预览（共 ${detail.chapters.size} 章）"
                        } else {
                            "目录预览"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (detail.loading) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                when {
                    !detail.errorMessage.isNullOrBlank() -> {
                        Text(
                            text = detail.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    detail.chapters.isEmpty() && detail.loading -> {
                        Text(
                            text = "正在加载简介与目录…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    detail.chapters.isEmpty() -> {
                        Text(
                            text = "暂无目录预览，可直接加入书架并阅读。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(detail.chapters.take(60)) { chapterTitle ->
                                Text(
                                    text = chapterTitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { onAddToShelf(detail.item) },
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, extended.cardBorder),
                    ) {
                        Text("加入书架", color = MaterialTheme.colorScheme.onSurface)
                    }
                    Button(
                        onClick = { onAddAndRead(detail.item) },
                        modifier = Modifier
                            .weight(1.35f)
                            .height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text("加入书架并阅读", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    item: SearchResultItem,
    onClick: () -> Unit,
    onQuickRead: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.6.dp, extended.subtleDivider),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MinimalBookCover(
                title = item.name,
                author = "",
                compact = true,
                modifier = Modifier
                    .width(44.dp)
                    .height(60.dp),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        item.author.takeIf { it.isNotBlank() },
                        item.kind.takeIf { it.isNotBlank() },
                        item.wordCount.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifEmpty { "未知作者" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.latestChapterTitle.isNotBlank()) {
                    Text(
                        text = item.latestChapterTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = extended.quietBadgeBg,
                    ) {
                        Text(
                            text = item.sourceName.ifBlank { "书源" },
                            style = MaterialTheme.typography.labelSmall,
                            color = extended.quietBadgeText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        text = "${item.respondTimeMs} ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = extended.chipBg,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onQuickRead),
            ) {
                Text(
                    text = "开读",
                    style = MaterialTheme.typography.labelLarge,
                    color = extended.chipText,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                )
            }
        }
    }
}
