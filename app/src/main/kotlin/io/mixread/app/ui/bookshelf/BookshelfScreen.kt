package io.mixread.app.ui.bookshelf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.source.classics.WikisourceClassics
import io.mixread.source.web.UrlArticleExtractor
import kotlinx.coroutines.launch

@Immutable
data class BookshelfBookItem(
    val bookUrl: String,
    val name: String,
    val author: String,
    val originName: String,
    val currentChapterTitle: String,
    val currentChapterIndex: Int,
    val totalChapters: Int,
    val lastReadTimeMillis: Long,
    val pinned: Boolean,
    val isLocal: Boolean,
    val isSample: Boolean,
) {
    val progressLabel: String
        get() = when {
            currentChapterTitle.isNotBlank() && totalChapters > 0 ->
                "$currentChapterTitle · ${currentChapterIndex + 1}/$totalChapters"
            currentChapterTitle.isNotBlank() -> currentChapterTitle
            totalChapters > 0 -> "第 ${currentChapterIndex + 1}/$totalChapters 章"
            else -> "尚未开读"
        }

    val typeBadge: String
        get() = when {
            isSample -> "名著"
            isLocal -> "本地"
            else -> "网络"
        }
}

@Immutable
data class ClassicBookItem(
    val id: String,
    val bookUrl: String,
    val title: String,
    val author: String,
    val chapterCount: Int,
    val subtitle: String,
)

val BuiltInClassicBooks = listOf(
    ClassicBookItem(
        id = "guxiang",
        bookUrl = WikisourceClassics.GUXIANG_URL,
        title = "故乡",
        author = "鲁迅",
        chapterCount = 1,
        subtitle = "短篇名作 · 即开即读",
    ),
    ClassicBookItem(
        id = "sanguo",
        bookUrl = WikisourceClassics.SANGUO_URL,
        title = "三国演义",
        author = "罗贯中",
        chapterCount = 120,
        subtitle = "120 回全本离线",
    ),
    ClassicBookItem(
        id = "xiyou",
        bookUrl = WikisourceClassics.XIYOU_URL,
        title = "西游记",
        author = "吴承恩",
        chapterCount = 100,
        subtitle = "100 回全本离线",
    ),
    ClassicBookItem(
        id = "honglou",
        bookUrl = WikisourceClassics.HONGLOU_URL,
        title = "红楼梦",
        author = "曹雪芹",
        chapterCount = 120,
        subtitle = "120 回全本离线",
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    books: List<BookshelfBookItem>,
    classics: List<ClassicBookItem> = BuiltInClassicBooks,
    isGridView: Boolean,
    nightSummaryBanner: (@Composable () -> Unit)? = null,
    onToggleViewMode: () -> Unit,
    onSearchClick: () -> Unit,
    onImportLocalClick: () -> Unit,
    onOpenBook: (BookshelfBookItem) -> Unit,
    onOpenClassic: (ClassicBookItem) -> Unit,
    onTogglePin: (BookshelfBookItem) -> Unit,
    onClearCache: (BookshelfBookItem) -> Unit,
    onDeleteBook: (BookshelfBookItem) -> Unit,
    onImportUrlClick: (url: String, asNovelSource: Boolean) -> Unit = { _, _ -> },
    onOpenFeedsClick: () -> Unit = {},
    onSubscribeUpstreamClick: (url: String) -> Unit = {},
    onPinReadLinkClick: (url: String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val extended = MixReadTheme.colors
    var actionBook by remember { mutableStateOf<BookshelfBookItem?>(null) }
    var showPasteUrlDialog by remember { mutableStateOf(false) }

    val continueBook = remember(books) {
        books.maxByOrNull { it.lastReadTimeMillis }
            ?.takeIf { it.lastReadTimeMillis > 0L }
            ?: books.firstOrNull()
    }
    val shelfBooks = remember(books) {
        books.sortedWith(
            compareByDescending<BookshelfBookItem> { it.pinned }
                .thenByDescending { it.lastReadTimeMillis },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Minimalist Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "书架",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (books.isNotEmpty()) {
                    Text(
                        text = "${books.size} 本在读 · 长按管理",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onSearchClick,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = MixReadIcons.Search,
                        contentDescription = "搜索书籍",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Surface(
                    onClick = onOpenFeedsClick,
                    shape = RoundedCornerShape(10.dp),
                    color = extended.chipBg,
                    modifier = Modifier.padding(horizontal = 2.dp),
                ) {
                    Text(
                        text = "订阅",
                        style = MaterialTheme.typography.labelMedium,
                        color = extended.chipText,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                }
                Surface(
                    onClick = { showPasteUrlDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    color = extended.chipBg,
                    modifier = Modifier.padding(horizontal = 2.dp),
                ) {
                    Text(
                        text = "粘贴网址",
                        style = MaterialTheme.typography.labelMedium,
                        color = extended.chipText,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                }
                IconButton(
                    onClick = onImportLocalClick,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = MixReadIcons.Import,
                        contentDescription = "导入本地 TXT / EPUB",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(21.dp),
                    )
                }
                IconButton(
                    onClick = onToggleViewMode,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = if (isGridView) MixReadIcons.ListView else MixReadIcons.GridView,
                        contentDescription = if (isGridView) "切换列表视图" else "切换网格视图",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Optional gentle "今夜阅读小结" slot when returning from <=3500K night session
            if (nightSummaryBanner != null) {
                item(key = "night_summary") {
                    nightSummaryBanner()
                }
            }

            // Pinned "继续阅读" hero card
            if (continueBook != null) {
                item(key = "continue_reading") {
                    ContinueReadingHeroCard(
                        book = continueBook,
                        onClick = { onOpenBook(continueBook) },
                    )
                }
            }

            // Shelf Header & Books
            if (shelfBooks.isEmpty()) {
                item(key = "empty_shelf") {
                    EmptyBookshelfCard(
                        onSearchClick = onSearchClick,
                        onImportLocalClick = onImportLocalClick,
                    )
                }
            } else {
                item(key = "shelf_label") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "全部书籍",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "长按置顶 / 清理 / 删除",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (isGridView) {
                    val rows = shelfBooks.chunked(3)
                    items(
                        items = rows,
                        key = { row -> "grid_" + row.joinToString("|") { it.bookUrl } },
                    ) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            for (book in row) {
                                BookshelfGridCard(
                                    book = book,
                                    onClick = { onOpenBook(book) },
                                    onLongClick = { actionBook = book },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(3 - row.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    items(
                        items = shelfBooks,
                        key = { it.bookUrl },
                    ) { book ->
                        BookshelfListRow(
                            book = book,
                            onClick = { onOpenBook(book) },
                            onLongClick = { actionBook = book },
                        )
                    }
                }
            }

            // Bottom "公版名著馆" offline entrance
            item(key = "classics_section") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HorizontalDivider(color = extended.subtleDivider, thickness = 0.75.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Icon(
                                imageVector = MixReadIcons.ClassicsLibrary,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "公版名著馆",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                        Text(
                            text = "离线内置 · 一键开读",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(classics, key = { it.id }) { classic ->
                            ClassicBookCard(
                                classic = classic,
                                onClick = { onOpenClassic(classic) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Long-press action sheet (pin / clear cache / delete — zero private-book lock!)
    actionBook?.let { selected ->
        ModalBottomSheet(
            onDismissRequest = { actionBook = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = selected.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        selected.author.takeIf { it.isNotBlank() },
                        selected.originName.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifEmpty { selected.typeBadge },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = extended.subtleDivider, thickness = 0.75.dp)

                SheetActionRow(
                    icon = MixReadIcons.Pin,
                    label = if (selected.pinned) "取消置顶" else "置顶到书架",
                    onClick = {
                        onTogglePin(selected)
                        actionBook = null
                    },
                )
                SheetActionRow(
                    icon = MixReadIcons.CleanCache,
                    label = "清理章节缓存",
                    onClick = {
                        onClearCache(selected)
                        actionBook = null
                    },
                )
                SheetActionRow(
                    icon = MixReadIcons.Delete,
                    label = "移出书架",
                    tint = MaterialTheme.colorScheme.error,
                    onClick = {
                        onDeleteBook(selected)
                        actionBook = null
                    },
                )
            }
        }
    }

    if (showPasteUrlDialog) {
        PasteUrlImportDialog(
            onDismiss = { showPasteUrlDialog = false },
            onConfirm = { url, asNovelSource ->
                showPasteUrlDialog = false
                onImportUrlClick(url, asNovelSource)
            },
            onSubscribeUpstream = { url ->
                showPasteUrlDialog = false
                onSubscribeUpstreamClick(url)
            },
            onPinReadLink = { url ->
                showPasteUrlDialog = false
                onPinReadLinkClick(url)
            },
        )
    }
}

@Composable
private fun PasteUrlImportDialog(
    onDismiss: () -> Unit,
    onConfirm: (url: String, asNovelSource: Boolean) -> Unit,
    onSubscribeUpstream: (url: String) -> Unit,
    onPinReadLink: (url: String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val extended = MixReadTheme.colors

    var urlInput by remember { mutableStateOf("") }
    var forceSingleArticle by remember { mutableStateOf(false) }

    val normalizedUrl = remember(urlInput) { extractNormalizedHttpUrl(urlInput) }
    val isWeChatUrl = remember(normalizedUrl) {
        normalizedUrl.isNotEmpty() && UrlArticleExtractor.isWeChatOfficialUrl(normalizedUrl)
    }
    val urlValid = normalizedUrl.startsWith("http://", ignoreCase = true) ||
        normalizedUrl.startsWith("https://", ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("粘贴网址阅读") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { raw ->
                        urlInput = raw
                        val candidate = extractNormalizedHttpUrl(raw)
                        if (candidate.isNotEmpty() && UrlArticleExtractor.isWeChatOfficialUrl(candidate)) {
                            forceSingleArticle = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                    maxLines = 3,
                    label = { Text("公众号 / 网页文章 / 小说站链接") },
                    placeholder = { Text("https://mp.weixin.qq.com/s/...") },
                    trailingIcon = {
                        if (urlInput.isNotEmpty()) {
                            IconButton(onClick = { urlInput = "" }) {
                                Icon(MixReadIcons.Close, contentDescription = "清空", modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isWeChatUrl) "已识别微信公众号，默认直读" else "选择打开方式",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isWeChatUrl) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            scope.launch {
                                val clip = clipboard.getClipEntry()?.clipData
                                    ?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)
                                    ?.coerceToText(context)
                                    ?.toString()
                                    .orEmpty()
                                    .trim()
                                if (clip.isNotEmpty()) {
                                    urlInput = clip
                                    val candidate = extractNormalizedHttpUrl(clip)
                                    if (candidate.isNotEmpty() && UrlArticleExtractor.isWeChatOfficialUrl(candidate)) {
                                        forceSingleArticle = true
                                    }
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("粘贴剪贴板")
                    }
                }

                UrlModeOptionCard(
                    title = "智能识别并直接阅读（推荐）",
                    subtitle = if (isWeChatUrl) {
                        "已识别公众号，自动提取正文与作者并离线直读"
                    } else {
                        "小说目录/章节页→整本加入书架多章连读；网页→离线全文直读"
                    },
                    selected = !forceSingleArticle,
                    cardBorderColor = extended.cardBorder,
                    selectedBg = extended.chipSelectedBg,
                    onClick = { forceSingleArticle = false },
                )

                UrlModeOptionCard(
                    title = "仅保存为单篇离线文章",
                    subtitle = "强制仅抓取当前页正文，存为单章离线阅读",
                    selected = forceSingleArticle,
                    cardBorderColor = extended.cardBorder,
                    selectedBg = extended.chipSelectedBg,
                    onClick = { forceSingleArticle = true },
                )

                HorizontalDivider(color = extended.subtleDivider, thickness = 0.75.dp)

                Text(
                    text = "轻量追踪（不占书架）：订阅上游源 / 仅存常读链接",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        enabled = urlValid,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        onClick = { onSubscribeUpstream(normalizedUrl) },
                    ) {
                        Text(
                            text = "订阅上游",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                    OutlinedButton(
                        enabled = urlValid,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        onClick = { onPinReadLink(normalizedUrl) },
                    ) {
                        Text(
                            text = "存常读",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = urlValid,
                onClick = { onConfirm(normalizedUrl, !forceSingleArticle) },
            ) {
                Text(if (forceSingleArticle) "提取单篇阅读" else "智能识别并阅读")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun UrlModeOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    cardBorderColor: Color,
    selectedBg: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) selectedBg else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (selected) 1.4.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else cardBorderColor,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (selected) "✓ $title" else title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val HTTP_URL_REGEX = Regex("""https?://[^\s<>"'\]）)]+""", RegexOption.IGNORE_CASE)

private fun extractNormalizedHttpUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    HTTP_URL_REGEX.find(trimmed)?.value?.let { return it }
    if (!trimmed.contains(' ') && !trimmed.contains('\n') && trimmed.contains('.')) {
        return "https://$trimmed"
    }
    return trimmed
}

@Composable
private fun ContinueReadingHeroCard(
    book: BookshelfBookItem,
    onClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.75.dp, extended.cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MinimalBookCover(
                title = book.name,
                author = book.author,
                badge = if (book.pinned) "置顶" else null,
                modifier = Modifier
                    .width(64.dp)
                    .height(88.dp),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "继续阅读",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = extended.quietBadgeBg,
                    ) {
                        Text(
                            text = book.typeBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = extended.quietBadgeText,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }

                Text(
                    text = book.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Text(
                    text = book.progressLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (book.originName.isNotBlank()) {
                    Text(
                        text = book.originName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primary,
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MixReadIcons.Play,
                        contentDescription = "打开阅读",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookshelfGridCard(
    book: BookshelfBookItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MinimalBookCover(
            title = book.name,
            author = book.author,
            badge = if (book.pinned) "顶" else null,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f),
        )
        Text(
            text = book.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 17.sp,
        )
        Text(
            text = if (book.totalChapters > 0) {
                "${book.currentChapterIndex + 1}/${book.totalChapters}"
            } else {
                book.typeBadge
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookshelfListRow(
    book: BookshelfBookItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.5.dp, extended.subtleDivider),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MinimalBookCover(
                title = book.name,
                author = "",
                badge = if (book.pinned) "顶" else null,
                compact = true,
                modifier = Modifier
                    .width(42.dp)
                    .height(58.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = book.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (book.pinned) {
                        Icon(
                            imageVector = MixReadIcons.Pin,
                            contentDescription = "已置顶",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                Text(
                    text = book.progressLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        book.author.takeIf { it.isNotBlank() },
                        book.originName.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifEmpty { book.typeBadge },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = MixReadIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ClassicBookCard(
    classic: ClassicBookItem,
    onClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        modifier = Modifier
            .width(136.dp)
            .clip(RoundedCornerShape(15.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.75.dp, extended.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MinimalBookCover(
                title = classic.title,
                author = classic.author,
                badge = if (classic.chapterCount > 1) "${classic.chapterCount}回" else "短篇",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = classic.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${classic.author} · ${classic.subtitle}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EmptyBookshelfCard(
    onSearchClick: () -> Unit,
    onImportLocalClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.75.dp, extended.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = MixReadIcons.Bookshelf,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = "书架还空着",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "搜索网文、导入本地 TXT/EPUB，或直接试读下方公版名著。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Button(
                    onClick = onSearchClick,
                    shape = RoundedCornerShape(11.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Icon(MixReadIcons.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("搜索书籍", style = MaterialTheme.typography.labelLarge)
                }
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = extended.chipBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(11.dp))
                        .clickable(onClick = onImportLocalClick),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            MixReadIcons.Import,
                            contentDescription = null,
                            tint = extended.chipText,
                            modifier = Modifier.size(16.dp),
                        )
                        Text("导入本地", style = MaterialTheme.typography.labelLarge, color = extended.chipText)
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
        )
    }
}

/**
 * Deterministic muted paper-toned typographic book cover — zero Glide/Coil dependency!
 */
@Composable
fun MinimalBookCover(
    title: String,
    author: String,
    badge: String? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = remember(title) { CoverPalette.forTitle(title) }
    val displayTitle = remember(title, compact) { formatCoverTitle(title, compact) }
    val displayAuthor = remember(author, compact) {
        if (compact) "" else formatCoverAuthor(author)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(palette.top, palette.bottom),
                ),
            ),
    ) {
        // Subtle spine line on left edge
        Box(
            modifier = Modifier
                .width(if (compact) 3.dp else 4.dp)
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.14f)),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (compact) 7.dp else 10.dp,
                    end = if (compact) 5.dp else 8.dp,
                    top = if (compact) 6.dp else 9.dp,
                    bottom = if (compact) 5.dp else 8.dp,
                ),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            if (!badge.isNullOrBlank() && !compact) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color.White.copy(alpha = 0.18f),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = palette.ink,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        maxLines = 1,
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(1.dp))
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = displayTitle,
                    style = if (compact) {
                        MaterialTheme.typography.labelMedium
                    } else {
                        MaterialTheme.typography.titleSmall.copy(lineHeight = 16.sp)
                    },
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                    maxLines = if (compact) 2 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (displayAuthor.isNotBlank() && !compact) {
                    Text(
                        text = displayAuthor,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = palette.ink.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val COVER_WHITESPACE_REGEX = Regex("""\s+""")
private val COVER_AUTHOR_PREFIX_REGEX = Regex("""^(?:作者|author)\s*[:：]\s*""", RegexOption.IGNORE_CASE)
private val COVER_TRAILING_PUNCT = setOf(
    '（', '(', '【', '[', '「', '『', '《',
    '：', ':', '｜', '|', '—', '–', '-', '、', '，', ',', '；', ';', '·',
)

internal fun formatCoverTitle(rawTitle: String, compact: Boolean): String {
    val normalized = rawTitle.trim().replace(COVER_WHITESPACE_REGEX, " ")
    if (normalized.isEmpty()) return ""
    val maxChars = if (compact) 2 else 8
    val capped = normalized.take(maxChars)
    val cleaned = capped.trimEnd { it.isWhitespace() || it in COVER_TRAILING_PUNCT }
    return cleaned.ifBlank { capped }
}

internal fun formatCoverAuthor(rawAuthor: String): String {
    val stripped = rawAuthor
        .trim()
        .replace(COVER_WHITESPACE_REGEX, " ")
        .replace(COVER_AUTHOR_PREFIX_REGEX, "")
        .trim()
    if (stripped.isEmpty()) return ""
    val capped = stripped.take(8)
    val cleaned = capped.trimEnd { it.isWhitespace() || it in COVER_TRAILING_PUNCT }
    return cleaned.ifBlank { capped }
}

private data class CoverPalette(
    val top: Color,
    val bottom: Color,
    val ink: Color,
) {
    companion object {
        private val presets = listOf(
            CoverPalette(Color(0xFF476A58), Color(0xFF2D473A), Color(0xFFF3F6F1)),
            CoverPalette(Color(0xFF4F5D6B), Color(0xFF333E4A), Color(0xFFF2F4F6)),
            CoverPalette(Color(0xFF7D6548), Color(0xFF56442F), Color(0xFFFAF5ED)),
            CoverPalette(Color(0xFF6B5358), Color(0xFF49363A), Color(0xFFF8F2F3)),
            CoverPalette(Color(0xFF4E6B6B), Color(0xFF314747), Color(0xFFF1F6F6)),
            CoverPalette(Color(0xFF5E5C73), Color(0xFF3E3C4E), Color(0xFFF4F3F8)),
        )

        fun forTitle(title: String): CoverPalette {
            val hash = title.fold(0) { acc, ch -> acc * 31 + ch.code }
            val index = (hash and Int.MAX_VALUE) % presets.size
            return presets[index]
        }
    }
}
