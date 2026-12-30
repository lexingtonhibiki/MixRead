package io.mixread.app.data.feed

import io.mixread.source.web.FeedFormat
import io.mixread.source.web.FeedItemMetadata
import io.mixread.source.web.FeedSubscriptionEngine
import io.mixread.source.web.ParsedFeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FeedSubscriptionStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun atomicSaveAndReloadRoundTrip() {
        val baseDir = tempFolder.newFolder("feeds-roundtrip")
        val store = FeedSubscriptionStore(baseDir)

        val feed = ParsedFeed(
            feedUrl = "https://www.ruanyifeng.com/blog/atom.xml",
            siteUrl = "https://www.ruanyifeng.com/blog/",
            title = "阮一峰的网络日志",
            description = "科技爱好者周刊",
            format = FeedFormat.ATOM,
            items = listOf(
                FeedItemMetadata(
                    id = FeedSubscriptionEngine.itemIdForUrl("https://www.ruanyifeng.com/blog/2026/01/weekly-1.html"),
                    title = "科技爱好者周刊（第 1 期）",
                    url = "https://www.ruanyifeng.com/blog/2026/01/weekly-1.html",
                    summary = "本周精选技术文章",
                    publishedAt = "2026-01-10T08:00:00Z",
                    fetchedAtMs = 1_000L,
                ),
            ),
        )
        val savedSub = store.upsertSubscription(feed, nowMs = 1_500L)
        val savedPin = store.pinLink(
            title = "Kotlin Coroutines Guide",
            url = "https://kotlinlang.org/docs/coroutines-guide.html",
            tag = "技术文档",
            nowMs = 2_000L,
        )
        store.putCachedBody(
            CachedFeedArticleBody(
                url = "https://www.ruanyifeng.com/blog/2026/01/weekly-1.html",
                title = "科技爱好者周刊（第 1 期）",
                author = "阮一峰",
                paragraphs = listOf("第一段内容。", "第二段内容。"),
                cachedAtMs = 2_500L,
            ),
        )

        val snapshotFile = File(baseDir, FeedSubscriptionStore.SNAPSHOT_FILE_NAME)
        assertTrue(snapshotFile.isFile)
        assertTrue(baseDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") || it.name.endsWith(".bak") })

        // Reload fresh instance from disk and verify exact persistence.
        val reloaded = FeedSubscriptionStore(baseDir)
        val snap = reloaded.snapshot()
        assertEquals(1, snap.schemaVersion)
        assertEquals(1, snap.subscriptions.size)
        assertEquals(savedSub.id, snap.subscriptions.single().id)
        assertEquals("阮一峰的网络日志", snap.subscriptions.single().title)
        assertEquals(1, snap.pinnedLinks.size)
        assertEquals(savedPin.id, snap.pinnedLinks.single().id)
        assertEquals("技术文档", snap.pinnedLinks.single().tag)
        assertEquals(1, snap.cachedBodyOrder.size)

        val body = reloaded.readCachedBody("https://www.ruanyifeng.com/blog/2026/01/weekly-1.html")
        assertNotNull(body)
        assertEquals(listOf("第一段内容。", "第二段内容。"), body!!.paragraphs)
        val (count, bytes) = reloaded.cacheStats()
        assertEquals(1, count)
        assertTrue(bytes > 0L)
    }

    @Test
    fun boundedBodyCacheEvictsOldestFilesAtCap15() {
        val baseDir = tempFolder.newFolder("feeds-lru-15")
        val store = FeedSubscriptionStore(baseDir)
        val cacheDir = File(baseDir, FeedSubscriptionStore.BODY_CACHE_DIR_NAME)

        for (i in 1..20) {
            val url = "https://example.com/articles/$i"
            store.putCachedBody(
                CachedFeedArticleBody(
                    url = url,
                    title = "Article #$i",
                    author = "Author $i",
                    paragraphs = listOf("Paragraph 1 of article $i.", "Paragraph 2 of article $i."),
                    cachedAtMs = i * 1_000L,
                ),
            )
        }

        val snap = store.snapshot()
        assertEquals(FeedSubscriptionStore.MAX_CACHED_BODIES, snap.cachedBodyOrder.size)
        assertEquals(15, snap.cachedBodyOrder.size)

        val diskFiles = cacheDir.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty()
        assertEquals(15, diskFiles.size)
        val (statCount, statBytes) = store.cacheStats()
        assertEquals(15, statCount)
        assertTrue(statBytes > 0L)

        // Oldest 5 articles (1..5) must be evicted and deleted from disk.
        for (i in 1..5) {
            val url = "https://example.com/articles/$i"
            val key = FeedSubscriptionEngine.itemIdForUrl(FeedSubscriptionEngine.canonicalizeItemUrl(url))
            assertNull("Expected evicted article $i to return null", store.readCachedBody(url))
            assertFalse("Expected evicted file $key.json to be deleted", File(cacheDir, "$key.json").exists())
        }

        // Newest 15 articles (6..20) must all be readable.
        for (i in 6..20) {
            val url = "https://example.com/articles/$i"
            val body = store.readCachedBody(url)
            assertNotNull("Expected article $i to remain cached", body)
            assertEquals("Article #$i", body!!.title)
            assertEquals(2, body.paragraphs.size)
        }

        // Drop a stray orphan file and re-put article 6; orphan must be cleaned and cap preserved.
        val orphan = File(cacheDir, "orphan_leftover.json")
        orphan.writeText("{}", Charsets.UTF_8)
        assertTrue(orphan.isFile)

        store.putCachedBody(
            CachedFeedArticleBody(
                url = "https://example.com/articles/6",
                title = "Article #6 Updated",
                paragraphs = listOf("Promoted to MRU head."),
                cachedAtMs = 30_000L,
            ),
        )
        assertFalse("Orphan cache file must be purged", orphan.exists())
        assertEquals(15, store.snapshot().cachedBodyOrder.size)
        assertEquals(15, store.cacheStats().first)
        assertEquals("Article #6 Updated", store.readCachedBody("https://example.com/articles/6")!!.title)
    }

    @Test
    fun upsertSubscriptionDedupesAndPreservesIsReadAcrossRefreshes() {
        val baseDir = tempFolder.newFolder("feeds-merge")
        val store = FeedSubscriptionStore(baseDir)

        val item1Url = "https://blog.example.com/post-1"
        val item2Url = "https://blog.example.com/post-2"
        val item3Url = "https://blog.example.com/post-3"

        val initial = store.upsertSubscription(
            parsed = ParsedFeed(
                feedUrl = "https://blog.example.com/feed.xml",
                siteUrl = "https://blog.example.com/",
                title = "Example Blog",
                format = FeedFormat.RSS2,
                items = listOf(
                    FeedItemMetadata(
                        id = FeedSubscriptionEngine.itemIdForUrl(item1Url),
                        title = "Post 1",
                        url = item1Url,
                        publishedAt = "2026-02-01T10:00:00Z",
                        fetchedAtMs = 1_000L,
                    ),
                    FeedItemMetadata(
                        id = FeedSubscriptionEngine.itemIdForUrl(item2Url),
                        title = "Post 2",
                        url = item2Url,
                        publishedAt = "2026-02-02T10:00:00Z",
                        fetchedAtMs = 1_000L,
                    ),
                ),
            ),
            nowMs = 1_000L,
        )

        // Mark item 1 read using a URL with tracking query params to confirm canonical match.
        store.markItemRead(initial.id, "$item1Url?utm_source=rss&spm=123#section")
        val afterRead = store.snapshot().subscriptions.single()
        assertTrue(afterRead.items.first { it.url == item1Url }.isRead)
        assertFalse(afterRead.items.first { it.url == item2Url }.isRead)

        // Refresh the same subscription with tracking params on feedUrl and a new post-3.
        val refreshed = store.upsertSubscription(
            parsed = ParsedFeed(
                feedUrl = "https://blog.example.com/feed.xml?utm_medium=refresh",
                siteUrl = "https://blog.example.com/",
                title = "Example Blog (Updated)",
                format = FeedFormat.RSS2,
                items = listOf(
                    FeedItemMetadata(
                        id = FeedSubscriptionEngine.itemIdForUrl(item3Url),
                        title = "Post 3",
                        url = item3Url,
                        publishedAt = "2026-02-03T10:00:00Z",
                        fetchedAtMs = 2_000L,
                    ),
                    FeedItemMetadata(
                        id = FeedSubscriptionEngine.itemIdForUrl(item1Url),
                        title = "Post 1",
                        url = item1Url,
                        publishedAt = "2026-02-01T10:00:00Z",
                        fetchedAtMs = 2_000L,
                        isRead = false,
                    ),
                ),
            ),
            nowMs = 2_000L,
        )

        val subs = store.snapshot().subscriptions
        assertEquals(1, subs.size)
        assertEquals(initial.id, refreshed.id)
        assertEquals("Example Blog (Updated)", refreshed.title)
        assertEquals(3, refreshed.items.size)
        assertEquals(item3Url, refreshed.items.first().url)
        assertFalse(refreshed.items.first { it.url == item3Url }.isRead)
        assertTrue("isRead must be preserved across refreshes", refreshed.items.first { it.url == item1Url }.isRead)
        assertFalse(refreshed.items.first { it.url == item2Url }.isRead)

        store.removeSubscription(initial.id)
        assertTrue(store.snapshot().subscriptions.isEmpty())
        assertTrue(FeedSubscriptionStore(baseDir).snapshot().subscriptions.isEmpty())
    }

    @Test
    fun pinLinkDedupesCanonicalUrlsPreservesSavedAtAndRemovesCleanly() {
        val baseDir = tempFolder.newFolder("feeds-pin")
        val store = FeedSubscriptionStore(baseDir)

        val first = store.pinLink(
            title = "Android Compose Docs",
            url = "https://developer.android.com/develop/ui/compose?utm_source=share#overview",
            tag = "技术文档",
            nowMs = 1_000L,
        )
        assertEquals("https://developer.android.com/develop/ui/compose", first.url)
        assertEquals(1_000L, first.savedAtMs)

        // Re-pinning the canonical equivalent must dedup and preserve original savedAtMs.
        val second = store.pinLink(
            title = "Jetpack Compose 官方文档",
            url = "https://developer.android.com/develop/ui/compose/",
            tag = "专栏",
            nowMs = 5_000L,
        )
        assertEquals(first.id, second.id)
        assertEquals(1_000L, second.savedAtMs)
        assertEquals("Jetpack Compose 官方文档", second.title)
        assertEquals("专栏", second.tag)
        assertEquals(1, store.snapshot().pinnedLinks.size)

        store.markLinkOpened(first.id, nowMs = 9_000L)
        assertEquals(9_000L, store.snapshot().pinnedLinks.single().lastOpenedMs)

        store.removePinnedLink(first.id)
        assertTrue(store.snapshot().pinnedLinks.isEmpty())
        assertTrue(FeedSubscriptionStore(baseDir).snapshot().pinnedLinks.isEmpty())
    }
}
