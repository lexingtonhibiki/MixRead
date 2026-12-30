package io.mixread.app.data.feed

import android.content.Context
import io.mixread.source.web.BoundedBodyCacheOrder
import io.mixread.source.web.FeedItemMetadata
import io.mixread.source.web.FeedSubscriptionEngine
import io.mixread.source.web.ParsedFeed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class FeedSubscription(
    val id: String,
    val title: String,
    val feedUrl: String,
    val siteUrl: String = "",
    val category: String = "订阅",
    val lastRefreshedMs: Long = 0L,
    val items: List<FeedItemMetadata> = emptyList(),
)

@Serializable
data class PinnedReadLink(
    val id: String,
    val title: String,
    val url: String,
    val tag: String = "技术文档",
    val savedAtMs: Long = 0L,
    val lastOpenedMs: Long = 0L,
)

@Serializable
data class CachedFeedArticleBody(
    val url: String,
    val title: String,
    val author: String = "",
    val paragraphs: List<String>,
    val cachedAtMs: Long,
)

@Serializable
data class FeedStoreSnapshot(
    val schemaVersion: Int = 1,
    val subscriptions: List<FeedSubscription> = emptyList(),
    val pinnedLinks: List<PinnedReadLink> = emptyList(),
    val cachedBodyOrder: List<String> = emptyList(),
)

/**
 * Lightweight atomic JSON store for upstream RSS/Atom/JSON Feed subscriptions,
 * metadata-only pinned reading links (`< 200 B` each), and a strictly bounded
 * LRU article-body disk cache (`<= 15` files, backed by [BoundedBodyCacheOrder]).
 *
 * Requires zero Room database schema migration.
 */
class FeedSubscriptionStore(
    val baseDir: File,
) {
    constructor(context: Context) : this(File(context.filesDir, DEFAULT_BASE_SUBDIR))

    private val lock = Any()
    private val snapshotFile = File(baseDir, SNAPSHOT_FILE_NAME)
    private val bodyCacheDir = File(baseDir, BODY_CACHE_DIR_NAME)

    @Volatile
    private var loaded: Boolean = false
    private var currentSnapshot: FeedStoreSnapshot = FeedStoreSnapshot()

    private val mutableState = MutableStateFlow(FeedStoreSnapshot())
    val state: StateFlow<FeedStoreSnapshot> = mutableState.asStateFlow()

    fun snapshot(): FeedStoreSnapshot = synchronized(lock) {
        ensureLoadedLocked()
    }

    fun upsertSubscription(
        parsed: ParsedFeed,
        category: String = "订阅",
        nowMs: Long = System.currentTimeMillis(),
    ): FeedSubscription = synchronized(lock) {
        val current = ensureLoadedLocked()
        val canonicalFeedUrl = FeedSubscriptionEngine.canonicalizeItemUrl(parsed.feedUrl)
        require(FeedSubscriptionEngine.isSafeFeedUrl(canonicalFeedUrl)) {
            "仅支持有效的 http/https 订阅源地址"
        }
        val subId = FeedSubscriptionEngine.itemIdForUrl(canonicalFeedUrl)
        val existingIdx = current.subscriptions.indexOfFirst { sub ->
            sub.id == subId ||
                FeedSubscriptionEngine.canonicalizeItemUrl(sub.feedUrl) == canonicalFeedUrl
        }
        val existing = existingIdx.takeIf { it >= 0 }?.let { current.subscriptions[it] }

        val mergedItems = FeedSubscriptionEngine.mergeFeedItems(
            existing = existing?.items.orEmpty(),
            incoming = parsed.items,
            maxItems = FeedSubscriptionEngine.DEFAULT_MAX_ITEMS,
        )
        val resolvedTitle = parsed.title.trim()
            .ifBlank { existing?.title?.trim().orEmpty() }
            .ifBlank { canonicalFeedUrl }
        val resolvedSiteUrl = parsed.siteUrl.trim()
            .ifBlank { existing?.siteUrl?.trim().orEmpty() }
        val requestedCategory = category.trim()
        val resolvedCategory = when {
            requestedCategory.isNotEmpty() && requestedCategory != DEFAULT_CATEGORY -> requestedCategory
            existing != null && existing.category.isNotBlank() -> existing.category
            else -> DEFAULT_CATEGORY
        }

        val updated = FeedSubscription(
            id = subId,
            title = resolvedTitle,
            feedUrl = canonicalFeedUrl,
            siteUrl = resolvedSiteUrl,
            category = resolvedCategory,
            lastRefreshedMs = nowMs,
            items = mergedItems,
        )

        val nextSubs = current.subscriptions.toMutableList()
        if (existingIdx >= 0) {
            nextSubs[existingIdx] = updated
        } else {
            nextSubs.add(0, updated)
        }
        commitSnapshotLocked(current.copy(subscriptions = nextSubs))
        updated
    }

    fun removeSubscription(id: String) = synchronized(lock) {
        val current = ensureLoadedLocked()
        val nextSubs = current.subscriptions.filterNot { it.id == id }
        if (nextSubs.size != current.subscriptions.size) {
            commitSnapshotLocked(current.copy(subscriptions = nextSubs))
        }
    }

    fun markItemRead(subscriptionId: String, itemUrl: String) = synchronized(lock) {
        val current = ensureLoadedLocked()
        val targetCanonical = FeedSubscriptionEngine.canonicalizeItemUrl(itemUrl)
        var changed = false
        val nextSubs = current.subscriptions.map { sub ->
            if (sub.id != subscriptionId) {
                sub
            } else {
                var subChanged = false
                val nextItems = sub.items.map { item ->
                    val itemCanonical = FeedSubscriptionEngine.canonicalizeItemUrl(item.url)
                    val matches = itemCanonical == targetCanonical || item.url == itemUrl
                    if (matches && !item.isRead) {
                        subChanged = true
                        item.copy(isRead = true)
                    } else {
                        item
                    }
                }
                if (subChanged) {
                    changed = true
                    sub.copy(items = nextItems)
                } else {
                    sub
                }
            }
        }
        if (changed) {
            commitSnapshotLocked(current.copy(subscriptions = nextSubs))
        }
    }

    fun pinLink(
        title: String,
        url: String,
        tag: String = DEFAULT_PIN_TAG,
        nowMs: Long = System.currentTimeMillis(),
    ): PinnedReadLink = synchronized(lock) {
        val current = ensureLoadedLocked()
        val canonicalUrl = FeedSubscriptionEngine.canonicalizeItemUrl(url)
        require(FeedSubscriptionEngine.isSafeFeedUrl(canonicalUrl)) {
            "仅支持有效的 http/https 链接"
        }
        val id = FeedSubscriptionEngine.itemIdForUrl(canonicalUrl)
        val existingIdx = current.pinnedLinks.indexOfFirst { link ->
            link.id == id ||
                FeedSubscriptionEngine.canonicalizeItemUrl(link.url) == canonicalUrl
        }
        val existing = existingIdx.takeIf { it >= 0 }?.let { current.pinnedLinks[it] }

        val resolvedTitle = title.trim()
            .ifBlank { existing?.title?.trim().orEmpty() }
            .ifBlank { canonicalUrl }
        val resolvedTag = tag.trim()
            .ifBlank { existing?.tag?.trim().orEmpty() }
            .ifBlank { DEFAULT_PIN_TAG }
        val resolvedSavedAt = existing?.savedAtMs?.takeIf { it > 0L } ?: nowMs

        val updated = PinnedReadLink(
            id = id,
            title = resolvedTitle,
            url = canonicalUrl,
            tag = resolvedTag,
            savedAtMs = resolvedSavedAt,
            lastOpenedMs = existing?.lastOpenedMs ?: 0L,
        )

        val nextLinks = current.pinnedLinks.toMutableList()
        if (existingIdx >= 0) {
            nextLinks[existingIdx] = updated
        } else {
            nextLinks.add(0, updated)
        }
        commitSnapshotLocked(current.copy(pinnedLinks = nextLinks))
        updated
    }

    fun markLinkOpened(
        id: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = synchronized(lock) {
        val current = ensureLoadedLocked()
        var changed = false
        val nextLinks = current.pinnedLinks.map { link ->
            if (link.id == id) {
                changed = true
                link.copy(lastOpenedMs = nowMs)
            } else {
                link
            }
        }
        if (changed) {
            commitSnapshotLocked(current.copy(pinnedLinks = nextLinks))
        }
    }

    fun removePinnedLink(id: String) = synchronized(lock) {
        val current = ensureLoadedLocked()
        val nextLinks = current.pinnedLinks.filterNot { it.id == id }
        if (nextLinks.size != current.pinnedLinks.size) {
            commitSnapshotLocked(current.copy(pinnedLinks = nextLinks))
        }
    }

    fun putCachedBody(body: CachedFeedArticleBody) = synchronized(lock) {
        val current = ensureLoadedLocked()
        val canonicalUrl = FeedSubscriptionEngine.canonicalizeItemUrl(body.url)
        require(canonicalUrl.isNotBlank()) { "缓存文章链接不能为空" }
        val key = FeedSubscriptionEngine.itemIdForUrl(canonicalUrl)
        val normalizedBody = body.copy(url = canonicalUrl)

        val putResult = BoundedBodyCacheOrder.put(
            currentOrder = current.cachedBodyOrder,
            key = key,
            maxCap = MAX_CACHED_BODIES,
        )

        ensureDir(bodyCacheDir)
        val bodyBytes = jsonFormat
            .encodeToString(CachedFeedArticleBody.serializer(), normalizedBody)
            .toByteArray(Charsets.UTF_8)
        writeAtomic(bodyCacheDir, bodyCacheFile(key), bodyBytes)

        commitSnapshotLocked(current.copy(cachedBodyOrder = putResult.nextOrder))

        for (evictedKey in putResult.evictedKeys) {
            bodyCacheFile(evictedKey).delete()
        }
        purgeOrphanCacheFilesLocked(putResult.nextOrder)
    }

    fun readCachedBody(url: String): CachedFeedArticleBody? = synchronized(lock) {
        val current = ensureLoadedLocked()
        val canonicalUrl = FeedSubscriptionEngine.canonicalizeItemUrl(url)
        if (canonicalUrl.isBlank()) return@synchronized null
        val key = FeedSubscriptionEngine.itemIdForUrl(canonicalUrl)
        if (key !in current.cachedBodyOrder) return@synchronized null
        val file = bodyCacheFile(key)
        if (!file.isFile) return@synchronized null
        runCatching {
            val raw = file.readText(Charsets.UTF_8)
            jsonFormat.decodeFromString(CachedFeedArticleBody.serializer(), raw)
        }.getOrNull()
    }

    /**
     * Returns `(cachedFileCount, totalBytesOnDisk)` for the bounded body cache directory.
     */
    fun cacheStats(): Pair<Int, Long> = synchronized(lock) {
        ensureLoadedLocked()
        if (!bodyCacheDir.isDirectory) return@synchronized 0 to 0L
        val files = bodyCacheDir.listFiles { file ->
            file.isFile && file.extension.equals("json", ignoreCase = true)
        }.orEmpty()
        var totalBytes = 0L
        for (file in files) {
            totalBytes += file.length()
        }
        files.size to totalBytes
    }

    private fun ensureLoadedLocked(): FeedStoreSnapshot {
        if (loaded) return currentSnapshot
        val decoded = if (snapshotFile.isFile) {
            runCatching {
                val raw = snapshotFile.readText(Charsets.UTF_8)
                jsonFormat.decodeFromString(FeedStoreSnapshot.serializer(), raw)
            }.getOrElse { FeedStoreSnapshot() }
        } else {
            FeedStoreSnapshot()
        }
        currentSnapshot = decoded
        loaded = true
        mutableState.value = decoded
        return decoded
    }

    private fun commitSnapshotLocked(next: FeedStoreSnapshot) {
        ensureDir(baseDir)
        val bytes = jsonFormat
            .encodeToString(FeedStoreSnapshot.serializer(), next)
            .toByteArray(Charsets.UTF_8)
        writeAtomic(baseDir, snapshotFile, bytes)
        currentSnapshot = next
        loaded = true
        mutableState.value = next
    }

    private fun purgeOrphanCacheFilesLocked(activeOrder: List<String>) {
        if (!bodyCacheDir.isDirectory) return
        val keepNames = activeOrder
            .asSequence()
            .take(MAX_CACHED_BODIES)
            .map { "${sanitizeKey(it)}.json" }
            .toSet()
        val files = bodyCacheDir.listFiles() ?: return
        for (file in files) {
            if (!file.isFile) continue
            if (file.name !in keepNames) {
                file.delete()
            }
        }
    }

    private fun bodyCacheFile(key: String): File =
        File(bodyCacheDir, "${sanitizeKey(key)}.json")

    private fun sanitizeKey(key: String): String {
        val cleaned = key.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
        return cleaned.ifEmpty { "item" }
    }

    private fun ensureDir(dir: File) {
        if (!dir.exists()) {
            check(dir.mkdirs() || dir.isDirectory) { "无法创建订阅存储目录: ${dir.absolutePath}" }
        }
    }

    private fun writeAtomic(directory: File, target: File, bytes: ByteArray) {
        val temp = File(directory, "${target.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temp).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!temp.renameTo(target)) {
                try {
                    Files.move(
                        temp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(
                        temp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            }
        } finally {
            if (temp.exists()) {
                temp.delete()
            }
        }
    }

    companion object {
        const val MAX_CACHED_BODIES: Int = BoundedBodyCacheOrder.DEFAULT_MAX_CAP
        const val DEFAULT_BASE_SUBDIR: String = "mixread"
        const val SNAPSHOT_FILE_NAME: String = "feeds_v1.json"
        const val BODY_CACHE_DIR_NAME: String = "feed_body_cache"
        const val DEFAULT_CATEGORY: String = "订阅"
        const val DEFAULT_PIN_TAG: String = "技术文档"

        private val jsonFormat = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
