package io.mixread.source.web

import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FeedSubscriptionEngineTest {

    @Test
    fun isSafeFeedUrlAcceptsStrictlyHttpAndHttpsWithNonBlankHost() {
        assertTrue(FeedSubscriptionEngine.isSafeFeedUrl("https://www.ruanyifeng.com/blog/atom.xml"))
        assertTrue(FeedSubscriptionEngine.isSafeFeedUrl("http://blog.example.test/rss.xml"))
        assertTrue(FeedSubscriptionEngine.isSafeFeedUrl("  HTTPS://Sub.Example.Test:8443/feed?page=1  "))
        assertTrue(FeedSubscriptionEngine.isSafeFeedUrl("http://127.0.0.1:8080/feed.json"))

        val unsafeUrls = listOf(
            "",
            "   ",
            "javascript:alert(1)",
            "JAVASCRIPT:void(0)",
            "file:///etc/passwd",
            "data:application/rss+xml,<rss/>",
            "ftp://example.test/rss.xml",
            "mailto:editor@example.test",
            "/relative/atom.xml",
            "example.test/no-scheme.xml",
            "https://",
            "http:///missing-host",
            "https://example.test/bad\nline",
        )
        for (url in unsafeUrls) {
            assertFalse("Expected unsafe URL to be rejected: '$url'", FeedSubscriptionEngine.isSafeFeedUrl(url))
        }
    }

    @Test
    fun canonicalizeItemUrlStripsTrackingParamsFragmentsAndNormalizesTrailingSlash() {
        assertEquals(
            "https://blog.example.test/posts/kotlin-feed?id=42&page=2",
            FeedSubscriptionEngine.canonicalizeItemUrl(
                "  HTTPS://Blog.Example.Test:443/posts/kotlin-feed/?utm_source=rss&id=42&spm=a1.b2&from=timeline&isappinstalled=0&chksm=abc123&scene=21&utm_campaign=weekly&page=2#comments  ",
            ),
        )
        assertEquals(
            "https://example.test/",
            FeedSubscriptionEngine.canonicalizeItemUrl("https://example.test"),
        )
        assertEquals(
            "https://example.test/",
            FeedSubscriptionEngine.canonicalizeItemUrl("https://example.test/#top"),
        )
        assertEquals(
            "https://example.test/docs/guide",
            FeedSubscriptionEngine.canonicalizeItemUrl("https://example.test/docs/guide///"),
        )
        assertEquals(
            "https://mp.weixin.qq.com/s?__biz=MzA1&mid=100&idx=1&sn=deadbeef",
            FeedSubscriptionEngine.canonicalizeItemUrl(
                "https://mp.weixin.qq.com/s?__biz=MzA1&mid=100&idx=1&sn=deadbeef&chksm=999&scene=27&from=singlemessage&isappinstalled=0#rd",
            ),
        )
    }

    @Test
    fun itemIdForUrlIsDeterministic16CharHexPrefix() {
        val canonical = "https://www.ruanyifeng.com/blog/2026/03/weekly-issue-340.html"
        val id1 = FeedSubscriptionEngine.itemIdForUrl(canonical)
        val id2 = FeedSubscriptionEngine.itemIdForUrl(canonical)
        val other = FeedSubscriptionEngine.itemIdForUrl("https://www.ruanyifeng.com/blog/2026/03/weekly-issue-341.html")

        assertEquals(16, id1.length)
        assertTrue(id1.matches(Regex("^[0-9a-f]{16}$")))
        assertEquals(id1, id2)
        assertFalse(id1 == other)
    }

    @Test
    fun parseFeedParsesRss2WithHtmlSummaryStrippingTrackingStripAndDedup() {
        val longProse = "Kotlin 协程与结构化并发让移动端阅读器在低端设备上也能保持流畅滚动与稳定内存占用，本篇深入剖析调度器、背压控制、缓存淘汰策略以及真实线上性能剖析数据与工程实践经验总结。" +
            "这里追加更多正文确保摘要长度明确超过一百四十个字符上限，用于严格验证 HTML 标签清洗、空白折叠与省略号截断边界处理是否完全符合设计规范与单元测试断言。"
        val rssXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:atom="http://www.w3.org/2005/Atom" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <atom:link href="https://tech.example.test/rss.xml" rel="self" type="application/rss+xml" />
                <title>极客工程周报</title>
                <link>https://tech.example.test/</link>
                <description><![CDATA[<p>专注 <b>Android</b> 与系统工程。</p>]]></description>
                <item>
                  <title>深入理解结构化并发</title>
                  <link>https://tech.example.test/posts/coroutines/?utm_source=rss&amp;spm=1001&amp;id=7#section-1</link>
                  <pubDate>Fri, 20 Mar 2026 08:00:00 GMT</pubDate>
                  <description><![CDATA[<script>alert(1)</script><p>$longProse</p>]]></description>
                </item>
                <item>
                  <title>重复条目应去重</title>
                  <link>https://tech.example.test/posts/coroutines?id=7&amp;utm_medium=social</link>
                  <pubDate>Fri, 20 Mar 2026 09:00:00 GMT</pubDate>
                  <description>Duplicate entry</description>
                </item>
                <item>
                  <title>相对路径与 content:encoded 回退</title>
                  <link>/posts/relative-guide/</link>
                  <dc:date>2026-03-19T12:00:00Z</dc:date>
                  <description></description>
                  <content:encoded><![CDATA[<div><p>第一段正文。</p><p>第二段 <em>重点说明</em>。</p></div>]]></content:encoded>
                </item>
                <item>
                  <title>不安全链接必须过滤</title>
                  <link>javascript:alert('xss')</link>
                  <description>Should be ignored</description>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val parsed = FeedSubscriptionEngine.parseFeed(
            feedUrl = "https://tech.example.test/rss.xml",
            body = rssXml,
            nowMs = 1700000000000L,
        )

        assertNotNull(parsed)
        parsed!!
        assertEquals(FeedFormat.RSS2, parsed.format)
        assertEquals("https://tech.example.test/rss.xml", parsed.feedUrl)
        assertEquals("https://tech.example.test/", parsed.siteUrl)
        assertEquals("极客工程周报", parsed.title)
        assertEquals("专注 Android 与系统工程。", parsed.description)
        assertEquals(2, parsed.items.size)

        val first = parsed.items[0]
        assertEquals("深入理解结构化并发", first.title)
        assertEquals("https://tech.example.test/posts/coroutines?id=7", first.url)
        assertEquals(FeedSubscriptionEngine.itemIdForUrl(first.url), first.id)
        assertEquals("Fri, 20 Mar 2026 08:00:00 GMT", first.publishedAt)
        assertEquals(1700000000000L, first.fetchedAtMs)
        assertFalse(first.isRead)
        assertFalse(first.summary.contains("<p>"))
        assertFalse(first.summary.contains("alert(1)"))
        assertTrue(first.summary.length <= FeedSubscriptionEngine.MAX_SUMMARY_CHARS)
        assertTrue(first.summary.endsWith("…"))

        val second = parsed.items[1]
        assertEquals("相对路径与 content:encoded 回退", second.title)
        assertEquals("https://tech.example.test/posts/relative-guide", second.url)
        assertEquals("2026-03-19T12:00:00Z", second.publishedAt)
        assertEquals("第一段正文。 第二段 重点说明。", second.summary)
    }

    @Test
    fun parseFeedParsesRuanyifengStyleAtom10WithAlternateLinks() {
        val atomXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>阮一峰的网络日志</title>
              <subtitle>科技爱好者周刊，每周五发布</subtitle>
              <link rel="self" type="application/atom+xml" href="https://www.ruanyifeng.com/blog/atom.xml" />
              <link rel="alternate" type="text/html" href="https://www.ruanyifeng.com/blog/" />
              <id>tag:www.ruanyifeng.com,2003:/blog//1</id>
              <updated>2026-03-20T00:00:00Z</updated>
              <entry>
                <title>科技爱好者周刊（第 340 期）：轻量化阅读器的设计原则</title>
                <link rel="enclosure" type="image/png" href="https://www.ruanyifeng.com/blog/images/cover.png" />
                <link rel="alternate" type="text/html" href="https://www.ruanyifeng.com/blog/2026/03/weekly-issue-340.html?utm_source=atom" />
                <id>tag:www.ruanyifeng.com,2026:/blog//1.340</id>
                <published>2026-03-20T00:00:00Z</published>
                <updated>2026-03-20T01:30:00Z</updated>
                <summary type="html">&lt;p&gt;这里记录每周值得分享的&lt;strong&gt;科技内容&lt;/strong&gt;，周五发布。&lt;/p&gt;</summary>
              </entry>
              <entry>
                <title>科技爱好者周刊（第 339 期）：相对路径测试</title>
                <link href="2026/03/weekly-issue-339.html" />
                <id>tag:www.ruanyifeng.com,2026:/blog//1.339</id>
                <published>2026-03-13T00:00:00Z</published>
                <content type="html">&lt;p&gt;当 summary 缺失时，自动回退到 &lt;a href="/a"&gt;content&lt;/a&gt; 摘要。&lt;/p&gt;</content>
              </entry>
              <entry>
                <title>恶意协议过滤</title>
                <link rel="alternate" href="file:///etc/hosts" />
                <updated>2026-03-12T00:00:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()

        val parsed = FeedSubscriptionEngine.parseFeed(
            feedUrl = "https://www.ruanyifeng.com/blog/atom.xml",
            body = atomXml,
            nowMs = 1710000000000L,
        )

        assertNotNull(parsed)
        parsed!!
        assertEquals(FeedFormat.ATOM, parsed.format)
        assertEquals("阮一峰的网络日志", parsed.title)
        assertEquals("科技爱好者周刊，每周五发布", parsed.description)
        assertEquals("https://www.ruanyifeng.com/blog/", parsed.siteUrl)
        assertEquals(2, parsed.items.size)

        val issue340 = parsed.items[0]
        assertEquals("科技爱好者周刊（第 340 期）：轻量化阅读器的设计原则", issue340.title)
        assertEquals("https://www.ruanyifeng.com/blog/2026/03/weekly-issue-340.html", issue340.url)
        assertEquals("2026-03-20T01:30:00Z", issue340.publishedAt)
        assertEquals("这里记录每周值得分享的科技内容，周五发布。", issue340.summary)

        val issue339 = parsed.items[1]
        assertEquals("https://www.ruanyifeng.com/blog/2026/03/weekly-issue-339.html", issue339.url)
        assertEquals("2026-03-13T00:00:00Z", issue339.publishedAt)
        assertEquals("当 summary 缺失时，自动回退到 content 摘要。", issue339.summary)
    }

    @Test
    fun parseFeedParsesJsonFeed11AndSupportsKotlinxSerializationRoundTrip() {
        val jsonFeedBody = """
            {
              "version": "https://jsonfeed.org/version/1.1",
              "title": "MixRead Engineering",
              "home_page_url": "https://mixread.example.test/",
              "feed_url": "https://mixread.example.test/feed.json",
              "description": "Formal methods and calm mobile reading.",
              "items": [
                {
                  "id": "post-1",
                  "url": "/posts/lean4-cache-proof/?utm_source=jsonfeed#proof",
                  "title": "Proving Bounded LRU Cache Invariants in Lean 4",
                  "summary": "Zero-sorry proof of 15-article body cache bounds.",
                  "date_published": "2026-03-21T10:00:00Z"
                },
                {
                  "id": "post-2",
                  "url": "https://mixread.example.test/posts/html-fallback",
                  "title": "HTML Content Fallback",
                  "content_html": "<p>Rendered from <code>content_html</code> cleanly.</p>",
                  "date_modified": "2026-03-20T09:00:00Z"
                },
                {
                  "id": "post-unsafe",
                  "url": "javascript:alert(1)",
                  "title": "Unsafe Item"
                }
              ]
            }
        """.trimIndent()

        val parsed = FeedSubscriptionEngine.parseFeed(
            feedUrl = "https://mixread.example.test/feed.json",
            body = jsonFeedBody,
            nowMs = 1720000000000L,
        )

        assertNotNull(parsed)
        parsed!!
        assertEquals(FeedFormat.JSON_FEED, parsed.format)
        assertEquals("MixRead Engineering", parsed.title)
        assertEquals("https://mixread.example.test/", parsed.siteUrl)
        assertEquals("Formal methods and calm mobile reading.", parsed.description)
        assertEquals(2, parsed.items.size)

        assertEquals("https://mixread.example.test/posts/lean4-cache-proof", parsed.items[0].url)
        assertEquals("Zero-sorry proof of 15-article body cache bounds.", parsed.items[0].summary)
        assertEquals("2026-03-21T10:00:00Z", parsed.items[0].publishedAt)

        assertEquals("https://mixread.example.test/posts/html-fallback", parsed.items[1].url)
        assertEquals("Rendered from content_html cleanly.", parsed.items[1].summary)
        assertEquals("2026-03-20T09:00:00Z", parsed.items[1].publishedAt)

        // Verify @Serializable contract round-trip.
        val encoded = Json.encodeToString(ParsedFeed.serializer(), parsed)
        val decoded = Json.decodeFromString(ParsedFeed.serializer(), encoded)
        assertEquals(parsed, decoded)
    }

    @Test
    fun parseFeedReturnsNullForPlainHtmlAndUnrelatedJson() {
        val html = "<!doctype html><html><head><title>Hello</title></head><body><p>Not a feed</p></body></html>"
        assertNull(FeedSubscriptionEngine.parseFeed("https://example.test/", html))
        assertNull(FeedSubscriptionEngine.parseFeed("https://example.test/api", """{"ok": true, "count": 3}"""))
        assertNull(FeedSubscriptionEngine.parseFeed("https://example.test/empty", "   "))
    }

    @Test
    fun discoverUpstreamFeedsFromHtmlResolvesRelativeUrlsFiltersUnsafeAndDeduplicates() {
        val pageUrl = "https://blog.example.test/2026/03/article.html"
        val html = """
            <!doctype html>
            <html>
              <head>
                <title>Example Blog</title>
                <link rel="stylesheet" href="/app.css" />
                <link rel="alternate" type="application/rss+xml; charset=utf-8" title="Main RSS" href="/rss.xml?utm_source=head" />
                <link rel="alternate" type="application/rss+xml" title="Duplicate RSS" href="https://blog.example.test/rss.xml#dup" />
                <link rel="alternate" type="application/atom+xml" title="Section Atom" href="atom.xml" />
                <link rel="alternate" type="application/feed+json" title="Official JSON Feed" href="../feed.json" />
                <link rel="alternate" type="application/json" title="JSON Feed Alias" href="/index.json" />
                <link rel="alternate" type="application/json" title="WordPress REST API" href="/wp-json/wp/v2/posts/1" />
                <link rel="alternate" type="application/rss+xml" title="XSS Feed" href="javascript:alert(1)" />
                <link rel="alternate" type="application/atom+xml" title="Local File Feed" href="file:///etc/passwd" />
                <link rel="alternate" type="application/feed+json" title="Data URI Feed" href="data:application/feed+json,{}" />
                <link rel="alternate" type="text/html" hreflang="en" href="/en/article.html" />
              </head>
              <body><p>Blog article body.</p></body>
            </html>
        """.trimIndent()

        val feeds = FeedSubscriptionEngine.discoverUpstreamFeedsFromHtml(pageUrl, html)

        assertEquals(
            listOf(
                DiscoveredFeed(
                    feedUrl = "https://blog.example.test/rss.xml",
                    title = "Main RSS",
                    format = FeedFormat.RSS2,
                ),
                DiscoveredFeed(
                    feedUrl = "https://blog.example.test/2026/03/atom.xml",
                    title = "Section Atom",
                    format = FeedFormat.ATOM,
                ),
                DiscoveredFeed(
                    feedUrl = "https://blog.example.test/2026/feed.json",
                    title = "Official JSON Feed",
                    format = FeedFormat.JSON_FEED,
                ),
                DiscoveredFeed(
                    feedUrl = "https://blog.example.test/index.json",
                    title = "JSON Feed Alias",
                    format = FeedFormat.JSON_FEED,
                ),
            ),
            feeds,
        )
        assertTrue(feeds.all { FeedSubscriptionEngine.isSafeFeedUrl(it.feedUrl) })
    }

    @Test
    fun discoverOrFetchUpstreamReturnsWeChatBridgeHintAndRejectsUnsafeSchemesOffline() {
        var networkInvoked = false
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkInvoked = true
                throw AssertionError("Network must not be called for URL: ${chain.request().url}")
            }
            .build()

        val wechatUrl = "https://mp.weixin.qq.com/s/MixReadOfficialArticle001"
        val wechatResult = FeedSubscriptionEngine.discoverOrFetchUpstream(wechatUrl, offlineClient)
        assertFalse(networkInvoked)
        assertEquals(UpstreamDiscoveryResult.WeChatBridgeHint(wechatUrl), wechatResult)

        val unsafeInputs = listOf(
            "javascript:alert(1)",
            "file:///data/local/tmp/feed.xml",
            "ftp://mp.weixin.qq.com/s/1",
            "",
        )
        for (bad in unsafeInputs) {
            try {
                FeedSubscriptionEngine.discoverOrFetchUpstream(bad, offlineClient)
                fail("Expected IllegalArgumentException for unsafe URL: '$bad'")
            } catch (_: IllegalArgumentException) {
                // Expected fail-fast rejection before any network call.
            }
        }
        assertFalse(networkInvoked)
    }

    @Test
    fun discoverOrFetchUpstreamAndFetchAndParseFeedWorkWithOfflineHttpInterceptor() {
        val atomBody = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Offline Atom</title>
              <entry>
                <title>Entry One</title>
                <link rel="alternate" href="https://offline.example.test/posts/1" />
                <updated>2026-03-21T00:00:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()

        val htmlWithFeed = """
            <!doctype html>
            <html>
              <head>
                <title>Offline Docs</title>
                <link rel="alternate" type="application/atom+xml" title="Docs Atom" href="/atom.xml" />
              </head>
              <body><p>Welcome</p></body>
            </html>
        """.trimIndent()

        val htmlWithoutFeed = """
            <!doctype html>
            <html>
              <head><title>Plain Page</title></head>
              <body><p>No feed links here.</p></body>
            </html>
        """.trimIndent()

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                val (contentType, payload) = when (path) {
                    "/atom.xml" -> "application/atom+xml; charset=utf-8" to atomBody
                    "/docs" -> "text/html; charset=utf-8" to htmlWithFeed
                    else -> "text/html; charset=utf-8" to htmlWithoutFeed
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody(contentType.toMediaType()))
                    .build()
            }
            .build()

        val direct = FeedSubscriptionEngine.discoverOrFetchUpstream("https://offline.example.test/atom.xml", mockClient)
        assertTrue(direct is UpstreamDiscoveryResult.DirectFeed)
        assertEquals("Offline Atom", (direct as UpstreamDiscoveryResult.DirectFeed).feed.title)

        val discovered = FeedSubscriptionEngine.discoverOrFetchUpstream("https://offline.example.test/docs", mockClient)
        assertTrue(discovered is UpstreamDiscoveryResult.Discovered)
        assertEquals(
            listOf(DiscoveredFeed("https://offline.example.test/atom.xml", "Docs Atom", FeedFormat.ATOM)),
            (discovered as UpstreamDiscoveryResult.Discovered).feeds,
        )

        val none = FeedSubscriptionEngine.discoverOrFetchUpstream("https://offline.example.test/plain", mockClient)
        assertEquals(UpstreamDiscoveryResult.NoFeedFound("https://offline.example.test/plain"), none)

        val fetchedFeed = FeedSubscriptionEngine.fetchAndParseFeed("https://offline.example.test/atom.xml", mockClient)
        assertEquals(1, fetchedFeed.items.size)
        assertEquals("Entry One", fetchedFeed.items.first().title)
    }

    @Test
    fun mergeFeedItemsDeduplicatesPreservesIsReadAndCapsAtMaxItems() {
        val existing = listOf(
            FeedItemMetadata(
                id = FeedSubscriptionEngine.itemIdForUrl("https://blog.example.test/p2"),
                title = "Post 2",
                url = "https://blog.example.test/p2",
                summary = "Old summary 2",
                publishedAt = "2026-03-19",
                fetchedAtMs = 100L,
                isRead = true,
            ),
            FeedItemMetadata(
                id = FeedSubscriptionEngine.itemIdForUrl("https://blog.example.test/p1"),
                title = "Post 1",
                url = "https://blog.example.test/p1",
                summary = "Old summary 1",
                publishedAt = "2026-03-18",
                fetchedAtMs = 90L,
                isRead = false,
            ),
        )

        val incoming = listOf(
            FeedItemMetadata(
                id = "temp-4",
                title = "Post 4 (Newest)",
                url = "https://blog.example.test/p4/?utm_source=rss",
                summary = "New 4",
                publishedAt = "2026-03-21",
                fetchedAtMs = 200L,
                isRead = false,
            ),
            FeedItemMetadata(
                id = "temp-3",
                title = "Post 3",
                url = "https://blog.example.test/p3",
                summary = "New 3",
                publishedAt = "2026-03-20",
                fetchedAtMs = 200L,
                isRead = false,
            ),
            // Duplicate of Post 3 inside the same incoming batch.
            FeedItemMetadata(
                id = "temp-3-dup",
                title = "Post 3 Duplicate",
                url = "https://blog.example.test/p3/#section",
                summary = "Dup",
                publishedAt = "2026-03-20",
                fetchedAtMs = 200L,
                isRead = false,
            ),
            // Matches existing Post 2 via tracking-param canonicalization; incoming has isRead=false.
            FeedItemMetadata(
                id = "temp-2",
                title = "Post 2 Updated",
                url = "https://blog.example.test/p2/?spm=feed",
                summary = "Refreshed summary 2",
                publishedAt = "2026-03-19",
                fetchedAtMs = 200L,
                isRead = false,
            ),
        )

        val merged = FeedSubscriptionEngine.mergeFeedItems(existing, incoming, maxItems = 3)

        assertEquals(3, merged.size)
        assertEquals(
            listOf(
                "https://blog.example.test/p4",
                "https://blog.example.test/p3",
                "https://blog.example.test/p2",
            ),
            merged.map { it.url },
        )
        // Zero duplicate canonical URLs.
        assertEquals(merged.size, merged.map { FeedSubscriptionEngine.canonicalizeItemUrl(it.url) }.toSet().size)
        // Existing Post 2 preserved isRead = true despite incoming isRead = false.
        assertTrue(merged[2].isRead)
        assertEquals("Post 2 Updated", merged[2].title)
        assertEquals("Refreshed summary 2", merged[2].summary)
        // New unseen incoming items are unread and placed ahead of existing items.
        assertFalse(merged[0].isRead)
        assertFalse(merged[1].isRead)
    }

    @Test
    fun boundedBodyCacheOrderEnforcesMaxCapPromotesExistingAndReportsExactEvictions() {
        var order = emptyList<String>()
        val allEvicted = ArrayList<String>()

        // Insert 50 unique keys with maxCap = 15.
        for (i in 1..50) {
            val key = "article-$i"
            val result = BoundedBodyCacheOrder.put(order, key, maxCap = BoundedBodyCacheOrder.DEFAULT_MAX_CAP)
            order = result.nextOrder
            assertTrue("Cache size must never exceed 15", order.size <= 15)
            assertEquals("Newest key must always be at head", key, order.first())
            assertEquals("Cache must never contain duplicates", order.size, order.toSet().size)

            if (i <= 15) {
                assertTrue("No evictions before reaching cap", result.evictedKeys.isEmpty())
            } else {
                assertEquals(listOf("article-${i - 15}"), result.evictedKeys)
                allEvicted.addAll(result.evictedKeys)
            }
        }

        assertEquals(15, order.size)
        assertEquals((50 downTo 36).map { "article-$it" }, order)
        assertEquals((1..35).map { "article-$it" }, allEvicted)

        // Re-inserting an existing key promotes it to head without shrinking, duplicating, or evicting.
        val promoted = BoundedBodyCacheOrder.put(order, "article-40", maxCap = 15)
        assertEquals(15, promoted.nextOrder.size)
        assertEquals("article-40", promoted.nextOrder.first())
        assertEquals("article-36", promoted.nextOrder.last())
        assertEquals(15, promoted.nextOrder.toSet().size)
        assertTrue(promoted.evictedKeys.isEmpty())

        // Inserting one more new key after promotion evicts the oldest remaining key ("article-36").
        val afterPromoteInsert = BoundedBodyCacheOrder.put(promoted.nextOrder, "article-51", maxCap = 15)
        assertEquals(15, afterPromoteInsert.nextOrder.size)
        assertEquals("article-51", afterPromoteInsert.nextOrder.first())
        assertEquals("article-40", afterPromoteInsert.nextOrder[1])
        assertEquals(listOf("article-36"), afterPromoteInsert.evictedKeys)
        assertFalse("article-36" in afterPromoteInsert.nextOrder)
    }
}
