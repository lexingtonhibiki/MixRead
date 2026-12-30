package io.mixread.app.ui.feeds

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.data.feed.FeedStoreSnapshot
import io.mixread.app.data.feed.FeedSubscription
import io.mixread.app.data.feed.FeedSubscriptionStore
import io.mixread.app.data.feed.PinnedReadLink
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.mixread.SelectablePillButton
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.source.web.DiscoveredFeed
import io.mixread.source.web.FeedFormat
import io.mixread.source.web.FeedItemMetadata
import io.mixread.source.web.FeedSubscriptionEngine
import io.mixread.source.web.UpstreamDiscoveryResult
import io.mixread.source.web.UrlArticleExtractor
import kotlinx.coroutines.launch
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class FeedsPageTab(val label: String) {
    SUBSCRIPTIONS("上游订阅"),
    PINBOARD("常读文档"),
}

private enum class AddFeedDialogMode(val label: String) {
    DISCOVER_UPSTREAM("发现上游源"),
    PIN_LINK("存常读链接"),
}

@Immutable
data class FeedInitialDiscoveryPrompt(
    val url: String,
    val result: UpstreamDiscoveryResult,
)

private data class UnifiedFeedArticleRow(
    val subscriptionId: String,
    val subscriptionTitle: String,
    val item: FeedItemMetadata,
    val sortTimestampMs: Long,
    val isCached: Boolean,
)

private const val STARTER_RUANYIFENG_URL = "https://www.ruanyifeng.com/blog/atom.xml"
private const val STARTER_RUANYIFENG_LABEL = "阮一峰科技爱好者周刊 (Atom)"
private const val WECHAT_HONEST_GUIDANCE =
    "微信公众号无公开免登列表接口：可粘贴任意 WeWe-RSS / RSSHub 桥接链接实现自动更新；或把单篇/合集文章存入「常读文档」按需直读，不占空间。"

private val PIN_TAG_FILTERS = listOf("全部", "技术文档", "公众号", "专栏")
private val PIN_EDIT_TAGS = listOf("技术文档", "公众号", "专栏")
private val FEED_HTTP_URL_REGEX = Regex("""https?://[^\s<>"'\]）)]+""", RegexOption.IGNORE_CASE)
private val ISO_DATE_REGEX = Regex("""\d{4}-\d{2}-\d{2}""")

/**
 * Calm, zero-WebView Material 3 hub for lightweight RSS/Atom/JSON Feed upstream subscriptions
 * and `< 200 B` pinned reading links backed by a bounded 15-article LRU disk cache.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedSubscriptionsScreen(
    snapshot: FeedStoreSnapshot,
    cachedArticleCount: Int,
    cachedBytes: Long,
    initialTabIndex: Int = 0,
    initialDiscoveryPrompt: FeedInitialDiscoveryPrompt? = null,
    onConsumeInitialDiscoveryPrompt: () -> Unit = {},
    onBack: () -> Unit,
    onDiscoverUpstream: suspend (rawUrl: String) -> Result<UpstreamDiscoveryResult>,
    onSubscribeFeedUrl: suspend (feedUrl: String) -> Result<FeedSubscription>,
    onRefreshSubscription: suspend (FeedSubscription) -> Result<FeedSubscription>,
    onRefreshAll: suspend () -> Pair<Int, Int>,
    onRemoveSubscription: (subscriptionId: String) -> Unit,
    onOpenFeedArticle: (subscriptionId: String, item: FeedItemMetadata) -> Unit,
    onPinLink: suspend (title: String, url: String, tag: String) -> Result<PinnedReadLink>,
    onOpenPinnedLink: (link: PinnedReadLink, forceRefresh: Boolean) -> Unit,
    onRemovePinnedLink: (linkId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = MixReadTheme.colors
    val scope = rememberCoroutineScope()

    var activeTab by remember(initialTabIndex) {
        mutableStateOf(if (initialTabIndex == 1) FeedsPageTab.PINBOARD else FeedsPageTab.SUBSCRIPTIONS)
    }
    var selectedSubscriptionFilterId by remember { mutableStateOf<String?>(null) }
    var selectedPinTag by remember { mutableStateOf("全部") }
    var refreshingAll by remember { mutableStateOf(false) }
    var refreshingSubId by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var isErrorBanner by remember { mutableStateOf(false) }

    var showAddDialog by remember { mutableStateOf(false) }
    var dialogInitialMode by remember { mutableStateOf(AddFeedDialogMode.DISCOVER_UPSTREAM) }
    var dialogPrefillUrl by remember { mutableStateOf("") }
    var dialogPrefillResult by remember { mutableStateOf<UpstreamDiscoveryResult?>(null) }
    var pendingUnsubscribe by remember { mutableStateOf<FeedSubscription?>(null) }

    LaunchedEffect(initialDiscoveryPrompt) {
        if (initialDiscoveryPrompt != null) {
            dialogInitialMode = AddFeedDialogMode.DISCOVER_UPSTREAM
            dialogPrefillUrl = initialDiscoveryPrompt.url
            dialogPrefillResult = initialDiscoveryPrompt.result
            showAddDialog = true
            onConsumeInitialDiscoveryPrompt()
        }
    }

    fun showMessage(msg: String?, error: Boolean = false) {
        statusBanner = msg
        isErrorBanner = error
    }

    val cachedKeySet = remember(snapshot.cachedBodyOrder) {
        snapshot.cachedBodyOrder.toSet()
    }
    val kb = remember(cachedBytes) {
        if (cachedBytes <= 0L) 0L else ((cachedBytes + 512L) / 1024L).coerceAtLeast(1L)
    }
    val subCount = snapshot.subscriptions.size
    val pinCount = snapshot.pinnedLinks.size
    val displayCacheCount = cachedArticleCount.coerceIn(0, FeedSubscriptionStore.MAX_CACHED_BODIES)

    val unifiedArticles = remember(snapshot.subscriptions, selectedSubscriptionFilterId, cachedKeySet) {
        val subs = if (selectedSubscriptionFilterId == null) {
            snapshot.subscriptions
        } else {
            snapshot.subscriptions.filter { it.id == selectedSubscriptionFilterId }
        }
        subs.flatMap { sub ->
            sub.items.map { item ->
                val canonical = FeedSubscriptionEngine.canonicalizeItemUrl(item.url)
                val key = FeedSubscriptionEngine.itemIdForUrl(canonical)
                UnifiedFeedArticleRow(
                    subscriptionId = sub.id,
                    subscriptionTitle = sub.title,
                    item = item,
                    sortTimestampMs = parseFeedDateSortKey(item.publishedAt, item.fetchedAtMs),
                    isCached = key in cachedKeySet,
                )
            }
        }.sortedWith(
            compareByDescending<UnifiedFeedArticleRow> { it.sortTimestampMs }
                .thenBy { it.item.isRead },
        )
    }

    val filteredPins = remember(snapshot.pinnedLinks, selectedPinTag) {
        val base = if (selectedPinTag == "全部") {
            snapshot.pinnedLinks
        } else {
            snapshot.pinnedLinks.filter { it.tag == selectedPinTag }
        }
        base.sortedByDescending { maxOf(it.lastOpenedMs, it.savedAtMs) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = MixReadIcons.Back,
                    contentDescription = "返回书架",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Text(
                text = "订阅与常读",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = !refreshingAll && subCount > 0,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                onClick = {
                    scope.launch {
                        refreshingAll = true
                        showMessage("正在刷新全部订阅源…")
                        try {
                            val (ok, fail) = onRefreshAll()
                            if (fail == 0) {
                                showMessage("已刷新 $ok 个订阅源")
                            } else {
                                showMessage("已刷新 $ok 个源，$fail 个源暂不可达", error = ok == 0)
                            }
                        } finally {
                            refreshingAll = false
                        }
                    }
                },
            ) {
                Text(if (refreshingAll) "刷新中…" else "全部刷新")
            }
            Spacer(modifier = Modifier.width(4.dp))
            Surface(
                onClick = {
                    dialogInitialMode = if (activeTab == FeedsPageTab.PINBOARD) {
                        AddFeedDialogMode.PIN_LINK
                    } else {
                        AddFeedDialogMode.DISCOVER_UPSTREAM
                    }
                    dialogPrefillUrl = ""
                    dialogPrefillResult = null
                    showAddDialog = true
                },
                shape = RoundedCornerShape(10.dp),
                color = extended.chipSelectedBg,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = "+ 添加",
                    style = MaterialTheme.typography.labelLarge,
                    color = extended.chipText,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Quiet footprint subtitle bar
        Text(
            text = "已存 $subCount 源 · $pinCount 条常读 · 正文缓存 $displayCacheCount/${FeedSubscriptionStore.MAX_CACHED_BODIES} 篇（$kb KB）",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
        )

        // Two pill tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SelectablePillButton(
                text = "上游订阅 ($subCount)",
                selected = activeTab == FeedsPageTab.SUBSCRIPTIONS,
                modifier = Modifier.weight(1f),
                onClick = { activeTab = FeedsPageTab.SUBSCRIPTIONS },
            )
            SelectablePillButton(
                text = "常读文档 ($pinCount)",
                selected = activeTab == FeedsPageTab.PINBOARD,
                modifier = Modifier.weight(1f),
                onClick = { activeTab = FeedsPageTab.PINBOARD },
            )
        }

        statusBanner?.let { msg ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                color = if (isErrorBanner) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isErrorBanner) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { statusBanner = null },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = MixReadIcons.Close,
                            contentDescription = "关闭提示",
                            modifier = Modifier.size(16.dp),
                            tint = if (isErrorBanner) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                        )
                    }
                }
            }
        }

        when (activeTab) {
            FeedsPageTab.SUBSCRIPTIONS -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (snapshot.subscriptions.isEmpty()) {
                        item(key = "starter_preset") {
                            StarterPresetCard(
                                busy = refreshingAll,
                                onAddStarter = {
                                    scope.launch {
                                        refreshingAll = true
                                        showMessage("正在拉取「$STARTER_RUANYIFENG_LABEL」…")
                                        try {
                                            onSubscribeFeedUrl(STARTER_RUANYIFENG_URL)
                                                .onSuccess { sub ->
                                                    showMessage("已订阅「${sub.title}」（${sub.items.size} 篇）")
                                                }
                                                .onFailure { err ->
                                                    showMessage("拉取失败：${err.message ?: "请检查网络"}", error = true)
                                                }
                                        } finally {
                                            refreshingAll = false
                                        }
                                    }
                                },
                                onOpenAddDialog = {
                                    dialogInitialMode = AddFeedDialogMode.DISCOVER_UPSTREAM
                                    dialogPrefillUrl = ""
                                    dialogPrefillResult = null
                                    showAddDialog = true
                                },
                            )
                        }
                        item(key = "wechat_guidance_empty") {
                            WeChatHonestGuidanceCard(
                                onPinArticleClick = {
                                    dialogInitialMode = AddFeedDialogMode.PIN_LINK
                                    dialogPrefillUrl = ""
                                    dialogPrefillResult = null
                                    showAddDialog = true
                                },
                            )
                        }
                    } else {
                        item(key = "sources_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "已订阅上游源",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                if (selectedSubscriptionFilterId != null) {
                                    TextButton(
                                        onClick = { selectedSubscriptionFilterId = null },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) {
                                        Text("查看全部源")
                                    }
                                }
                            }
                        }

                        items(
                            items = snapshot.subscriptions,
                            key = { "sub:${it.id}" },
                        ) { sub ->
                            val unreadCount = remember(sub.items) { sub.items.count { !it.isRead } }
                            val isSelected = selectedSubscriptionFilterId == sub.id
                            SubscriptionSourceCard(
                                subscription = sub,
                                unreadCount = unreadCount,
                                selected = isSelected,
                                refreshing = refreshingSubId == sub.id,
                                onToggleFilter = {
                                    selectedSubscriptionFilterId = if (isSelected) null else sub.id
                                },
                                onRefresh = {
                                    scope.launch {
                                        refreshingSubId = sub.id
                                        try {
                                            onRefreshSubscription(sub)
                                                .onSuccess { updated ->
                                                    showMessage("已更新「${updated.title}」")
                                                }
                                                .onFailure { err ->
                                                    showMessage("刷新失败：${err.message ?: "请检查网络"}", error = true)
                                                }
                                        } finally {
                                            refreshingSubId = null
                                        }
                                    }
                                },
                                onRemove = { pendingUnsubscribe = sub },
                            )
                        }

                        item(key = "articles_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val filterTitle = snapshot.subscriptions
                                    .firstOrNull { it.id == selectedSubscriptionFilterId }
                                    ?.title
                                Text(
                                    text = if (filterTitle != null) "「$filterTitle」最新文章" else "最新文章",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${unifiedArticles.size} 篇 · 点按直读",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (unifiedArticles.isEmpty()) {
                            item(key = "no_articles") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, extended.cardBorder),
                                ) {
                                    Text(
                                        text = "暂无文章条目，点右上角「全部刷新」拉取最新目录。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                            }
                        } else {
                            items(
                                items = unifiedArticles,
                                key = { "art:${it.subscriptionId}:${it.item.id}:${it.item.url}" },
                            ) { row ->
                                FeedArticleRowCard(
                                    row = row,
                                    onClick = { onOpenFeedArticle(row.subscriptionId, row.item) },
                                )
                            }
                        }

                        item(key = "bottom_spacer_subs") {
                            Spacer(modifier = Modifier.height(24.dp))
                        }
                    }
                }
            }

            FeedsPageTab.PINBOARD -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (tag in PIN_TAG_FILTERS) {
                            SelectablePillButton(
                                text = tag,
                                selected = selectedPinTag == tag,
                                onClick = { selectedPinTag = tag },
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (filteredPins.isEmpty()) {
                            item(key = "empty_pins") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, extended.cardBorder),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = if (selectedPinTag == "全部") "常读文档为空" else "「$selectedPinTag」下暂无链接",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "每条常读仅保存标题与链接（< 200 B 元数据），点开时按需提取正文并在本地最多保留最近 15 篇缓存，不占书架与存储空间。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Button(
                                            onClick = {
                                                dialogInitialMode = AddFeedDialogMode.PIN_LINK
                                                dialogPrefillUrl = ""
                                                dialogPrefillResult = null
                                                showAddDialog = true
                                            },
                                        ) {
                                            Text("+ 添加常读链接")
                                        }
                                    }
                                }
                            }
                        } else {
                            items(
                                items = filteredPins,
                                key = { "pin:${it.id}" },
                            ) { link ->
                                val isCached = remember(link.url, cachedKeySet) {
                                    val key = FeedSubscriptionEngine.itemIdForUrl(
                                        FeedSubscriptionEngine.canonicalizeItemUrl(link.url),
                                    )
                                    key in cachedKeySet
                                }
                                PinnedReadLinkCard(
                                    link = link,
                                    isCached = isCached,
                                    onOpen = { onOpenPinnedLink(link, false) },
                                    onRefresh = { onOpenPinnedLink(link, true) },
                                    onRemove = { onRemovePinnedLink(link.id) },
                                )
                            }
                            item(key = "bottom_spacer_pins") {
                                Spacer(modifier = Modifier.height(24.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddFeedOrPinDialog(
            initialMode = dialogInitialMode,
            initialUrl = dialogPrefillUrl,
            initialDiscoveryResult = dialogPrefillResult,
            onDismiss = {
                showAddDialog = false
                dialogPrefillResult = null
            },
            onDiscoverUpstream = onDiscoverUpstream,
            onSubscribeFeedUrl = { feedUrl ->
                onSubscribeFeedUrl(feedUrl).onSuccess { sub ->
                    showAddDialog = false
                    dialogPrefillResult = null
                    activeTab = FeedsPageTab.SUBSCRIPTIONS
                    showMessage("已订阅「${sub.title}」（${sub.items.size} 篇）")
                }
            },
            onDirectFeedAdded = { title, count ->
                showAddDialog = false
                dialogPrefillResult = null
                activeTab = FeedsPageTab.SUBSCRIPTIONS
                showMessage("已订阅「$title」（$count 篇）")
            },
            onPinLink = { title, url, tag ->
                onPinLink(title, url, tag).onSuccess { saved ->
                    showAddDialog = false
                    dialogPrefillResult = null
                    activeTab = FeedsPageTab.PINBOARD
                    selectedPinTag = "全部"
                    showMessage("已存入常读文档「${saved.title}」")
                }
            },
        )
    }

    pendingUnsubscribe?.let { sub ->
        AlertDialog(
            onDismissRequest = { pendingUnsubscribe = null },
            title = { Text("取消订阅") },
            text = { Text("确定移除上游源「${sub.title}」？不会影响已有书架与生词记录。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (selectedSubscriptionFilterId == sub.id) {
                            selectedSubscriptionFilterId = null
                        }
                        onRemoveSubscription(sub.id)
                        pendingUnsubscribe = null
                        showMessage("已取消订阅「${sub.title}」")
                    },
                ) {
                    Text("移除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUnsubscribe = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun StarterPresetCard(
    busy: Boolean,
    onAddStarter: () -> Unit,
    onOpenAddDialog: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, extended.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "订阅上游源，直读不囤货",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "支持 RSS 2.0 / Atom 1.0 / JSON Feed，粘贴任意博客或技术文档首页也会自动探测上游订阅链接，点开文章直接用 MixRead 混合阅读。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                enabled = !busy,
                onClick = onAddStarter,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (busy) "正在订阅…" else "一键试订：$STARTER_RUANYIFENG_LABEL")
            }
            OutlinedButton(
                enabled = !busy,
                onClick = onOpenAddDialog,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("粘贴自定义订阅源 / 博客网址")
            }
        }
    }
}

@Composable
private fun WeChatHonestGuidanceCard(
    onPinArticleClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = extended.quietBadgeBg,
        border = BorderStroke(1.dp, extended.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "关于微信公众号订阅",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = extended.quietBadgeText,
            )
            Text(
                text = WECHAT_HONEST_GUIDANCE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = onPinArticleClick,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            ) {
                Text("去存单篇公众号到「常读文档」")
            }
        }
    }
}

@Composable
private fun SubscriptionSourceCard(
    subscription: FeedSubscription,
    unreadCount: Int,
    selected: Boolean,
    refreshing: Boolean,
    onToggleFilter: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        onClick = onToggleFilter,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) extended.chipSelectedBg else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.3.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else extended.cardBorder,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = subscription.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (unreadCount > 0) extended.accentSoft else extended.chipBg,
                    ) {
                        Text(
                            text = if (unreadCount > 0) "$unreadCount 未读" else "已读完",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (unreadCount > 0) extended.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = "${extractHostDisplay(subscription.feedUrl)} · ${subscription.items.size} 篇",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                enabled = !refreshing,
                onClick = onRefresh,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = MixReadIcons.Refresh,
                    contentDescription = "刷新订阅源",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = MixReadIcons.Delete,
                    contentDescription = "取消订阅",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun FeedArticleRowCard(
    row: UnifiedFeedArticleRow,
    onClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    val dateLabel = remember(row.item.publishedAt) {
        formatShortPublishedLabel(row.item.publishedAt)
    }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.cardBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!row.item.isRead) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Text(
                    text = row.item.title.ifBlank { row.item.url },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (row.item.isRead) FontWeight.Normal else FontWeight.SemiBold,
                    color = if (row.item.isRead) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            if (row.item.summary.isNotBlank()) {
                Text(
                    text = row.item.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = row.subscriptionTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = extended.accentText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (dateLabel.isNotBlank()) {
                    Text(
                        text = "· $dateLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (row.isCached) {
                    Text(
                        text = "· 已缓存",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PinnedReadLinkCard(
    link: PinnedReadLink,
    isCached: Boolean,
    onOpen: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    val extended = MixReadTheme.colors
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = extended.chipBg,
                    ) {
                        Text(
                            text = link.tag,
                            style = MaterialTheme.typography.labelSmall,
                            color = extended.chipText,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    if (isCached) {
                        Text(
                            text = "已缓存",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(
                    text = link.title.ifBlank { link.url },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = link.url,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = MixReadIcons.Refresh,
                    contentDescription = "重新抓取正文",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = MixReadIcons.Delete,
                    contentDescription = "移除常读链接",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddFeedOrPinDialog(
    initialMode: AddFeedDialogMode,
    initialUrl: String,
    initialDiscoveryResult: UpstreamDiscoveryResult?,
    onDismiss: () -> Unit,
    onDiscoverUpstream: suspend (rawUrl: String) -> Result<UpstreamDiscoveryResult>,
    onSubscribeFeedUrl: suspend (feedUrl: String) -> Result<FeedSubscription>,
    onDirectFeedAdded: (title: String, itemCount: Int) -> Unit,
    onPinLink: suspend (title: String, url: String, tag: String) -> Result<PinnedReadLink>,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val extended = MixReadTheme.colors

    var mode by remember(initialMode) { mutableStateOf(initialMode) }
    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl) }
    var titleInput by remember { mutableStateOf("") }
    var selectedTag by remember(initialUrl) {
        mutableStateOf(
            if (initialUrl.isNotBlank() && UrlArticleExtractor.isWeChatOfficialUrl(initialUrl)) "公众号" else "技术文档",
        )
    }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var discoveryResult by remember(initialDiscoveryResult) { mutableStateOf(initialDiscoveryResult) }

    val normalizedUrl = remember(urlInput) { extractFeedNormalizedUrl(urlInput) }
    val urlValid = remember(normalizedUrl) {
        normalizedUrl.isNotEmpty() && FeedSubscriptionEngine.isSafeFeedUrl(normalizedUrl)
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("添加订阅源或常读链接") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SelectablePillButton(
                        text = AddFeedDialogMode.DISCOVER_UPSTREAM.label,
                        selected = mode == AddFeedDialogMode.DISCOVER_UPSTREAM,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            mode = AddFeedDialogMode.DISCOVER_UPSTREAM
                            errorText = null
                        },
                    )
                    SelectablePillButton(
                        text = AddFeedDialogMode.PIN_LINK.label,
                        selected = mode == AddFeedDialogMode.PIN_LINK,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            mode = AddFeedDialogMode.PIN_LINK
                            errorText = null
                        },
                    )
                }

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { raw ->
                        urlInput = raw
                        errorText = null
                        discoveryResult = null
                        val candidate = extractFeedNormalizedUrl(raw)
                        if (candidate.isNotEmpty() && UrlArticleExtractor.isWeChatOfficialUrl(candidate)) {
                            selectedTag = "公众号"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                    maxLines = 3,
                    enabled = !busy,
                    label = {
                        Text(
                            if (mode == AddFeedDialogMode.DISCOVER_UPSTREAM) {
                                "订阅源 / 博客主页 / 文档站链接"
                            } else {
                                "文档 / 公众号 / 专栏链接"
                            },
                        )
                    },
                    placeholder = { Text("https://www.ruanyifeng.com/blog/atom.xml") },
                    trailingIcon = {
                        if (urlInput.isNotEmpty() && !busy) {
                            IconButton(onClick = {
                                urlInput = ""
                                discoveryResult = null
                                errorText = null
                            }) {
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
                        text = if (mode == AddFeedDialogMode.DISCOVER_UPSTREAM) {
                            "自动识别 RSS / Atom / JSON Feed"
                        } else {
                            "仅存轻量链接，点开按需直读"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        enabled = !busy,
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
                                    errorText = null
                                    discoveryResult = null
                                    val candidate = extractFeedNormalizedUrl(clip)
                                    if (candidate.isNotEmpty() && UrlArticleExtractor.isWeChatOfficialUrl(candidate)) {
                                        selectedTag = "公众号"
                                    }
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("粘贴剪贴板")
                    }
                }

                if (mode == AddFeedDialogMode.PIN_LINK) {
                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !busy,
                        label = { Text("自定义标题（可选）") },
                        placeholder = { Text("留空则自动使用域名/路径") },
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (tag in PIN_EDIT_TAGS) {
                            SelectablePillButton(
                                text = tag,
                                selected = selectedTag == tag,
                                enabled = !busy,
                                onClick = { selectedTag = tag },
                            )
                        }
                    }
                }

                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                // Discovery result handling (Discovered list / WeChatBridgeHint / NoFeedFound)
                when (val result = discoveryResult) {
                    is UpstreamDiscoveryResult.Discovered -> {
                        HorizontalDivider(color = extended.subtleDivider)
                        Text(
                            text = "发现 ${result.feeds.size} 个上游订阅源（点按订阅）：",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (feed in result.feeds) {
                                DiscoveredFeedOptionRow(
                                    feed = feed,
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            errorText = null
                                            try {
                                                onSubscribeFeedUrl(feed.feedUrl).onFailure { e ->
                                                    errorText = "订阅失败：${e.message ?: "请检查网络"}"
                                                }
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }

                    is UpstreamDiscoveryResult.WeChatBridgeHint -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = extended.quietBadgeBg,
                            border = BorderStroke(1.dp, extended.cardBorder),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = WECHAT_HONEST_GUIDANCE,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            errorText = null
                                            try {
                                                val fallbackTitle = titleInput.trim()
                                                    .ifBlank { deriveDefaultLinkTitle(result.articleUrl) }
                                                onPinLink(fallbackTitle, result.articleUrl, "公众号")
                                                    .onFailure { e -> errorText = e.message ?: "保存失败" }
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                ) {
                                    Text("存为常读链接")
                                }
                            }
                        }
                    }

                    is UpstreamDiscoveryResult.NoFeedFound -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, extended.cardBorder),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "该网页未声明公开的 RSS / Atom / JSON Feed 上游源。你可以直接把它存为常读链接，点开即直读。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            errorText = null
                                            try {
                                                val fallbackTitle = titleInput.trim()
                                                    .ifBlank { deriveDefaultLinkTitle(result.pageUrl) }
                                                val autoTag = if (UrlArticleExtractor.isWeChatOfficialUrl(result.pageUrl)) {
                                                    "公众号"
                                                } else {
                                                    selectedTag
                                                }
                                                onPinLink(fallbackTitle, result.pageUrl, autoTag)
                                                    .onFailure { e -> errorText = e.message ?: "保存失败" }
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                ) {
                                    Text("存为常读链接")
                                }
                            }
                        }
                    }

                    else -> Unit
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && urlValid,
                onClick = {
                    scope.launch {
                        busy = true
                        errorText = null
                        try {
                            if (mode == AddFeedDialogMode.PIN_LINK) {
                                val resolvedTitle = titleInput.trim()
                                    .ifBlank { deriveDefaultLinkTitle(normalizedUrl) }
                                onPinLink(resolvedTitle, normalizedUrl, selectedTag)
                                    .onFailure { e -> errorText = e.message ?: "保存失败" }
                            } else {
                                onDiscoverUpstream(normalizedUrl)
                                    .onSuccess { res ->
                                        when (res) {
                                            is UpstreamDiscoveryResult.DirectFeed -> {
                                                onDirectFeedAdded(res.feed.title, res.feed.items.size)
                                            }
                                            else -> {
                                                discoveryResult = res
                                            }
                                        }
                                    }
                                    .onFailure { e ->
                                        errorText = "探测失败：${e.message ?: "请检查网址或网络"}"
                                    }
                            }
                        } finally {
                            busy = false
                        }
                    }
                },
            ) {
                Text(
                    when {
                        busy -> "处理中…"
                        mode == AddFeedDialogMode.PIN_LINK -> "存入常读"
                        else -> "探测并订阅"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun DiscoveredFeedOptionRow(
    feed: DiscoveredFeed,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val extended = MixReadTheme.colors
    val formatLabel = when (feed.format) {
        FeedFormat.RSS2 -> "RSS"
        FeedFormat.ATOM -> "Atom"
        FeedFormat.JSON_FEED -> "JSON"
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = feed.title.ifBlank { extractHostDisplay(feed.feedUrl) },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$formatLabel · ${feed.feedUrl}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = MixReadIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

internal fun extractFeedNormalizedUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    FEED_HTTP_URL_REGEX.find(trimmed)?.value?.let { return it }
    if (!trimmed.contains(' ') && !trimmed.contains('\n') && trimmed.contains('.')) {
        return "https://$trimmed"
    }
    return trimmed
}

internal fun deriveDefaultLinkTitle(url: String): String {
    val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return url.trim()
    val host = parsed.host?.removePrefix("www.").orEmpty()
    val segment = parsed.path
        ?.split('/')
        ?.lastOrNull { it.isNotBlank() }
        ?.removeSuffix(".html")
        ?.removeSuffix(".htm")
        ?.take(36)
        .orEmpty()
    return when {
        host.isNotBlank() && segment.isNotBlank() -> "$host · $segment"
        host.isNotBlank() -> host
        else -> url.trim()
    }
}

private fun extractHostDisplay(url: String): String {
    val parsed = runCatching { URI(url.trim()) }.getOrNull()
    return parsed?.host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: url.trim()
}

private fun parseFeedDateSortKey(publishedAt: String, fetchedAtMs: Long): Long {
    val raw = publishedAt.trim()
    if (raw.isEmpty()) return fetchedAtMs
    runCatching { return Instant.parse(raw).toEpochMilli() }
    runCatching { return OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
    runCatching { return ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
    runCatching {
        val dateOnly = raw.take(10)
        return LocalDate.parse(dateOnly).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
    return fetchedAtMs
}

private fun formatShortPublishedLabel(publishedAt: String): String {
    val raw = publishedAt.trim()
    if (raw.isEmpty()) return ""
    val isoMatch = ISO_DATE_REGEX.find(raw)
    if (isoMatch != null) return isoMatch.value
    runCatching {
        val zdt = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME)
        return String.format(Locale.US, "%04d-%02d-%02d", zdt.year, zdt.monthValue, zdt.dayOfMonth)
    }
    return raw.take(16)
}
