package io.mixread.source.web

import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.http.SourceEncodingDetect
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Locale

@Serializable
enum class FeedFormat { RSS2, ATOM, JSON_FEED }

@Serializable
data class FeedItemMetadata(
    val id: String,
    val title: String,
    val url: String,
    val summary: String = "",
    val publishedAt: String = "",
    val fetchedAtMs: Long = 0L,
    val isRead: Boolean = false,
)

@Serializable
data class ParsedFeed(
    val feedUrl: String,
    val siteUrl: String = "",
    val title: String,
    val description: String = "",
    val format: FeedFormat,
    val items: List<FeedItemMetadata>,
)

@Serializable
data class DiscoveredFeed(
    val feedUrl: String,
    val title: String,
    val format: FeedFormat,
)

sealed interface UpstreamDiscoveryResult {
    data class DirectFeed(val feed: ParsedFeed) : UpstreamDiscoveryResult
    data class Discovered(val feeds: List<DiscoveredFeed>) : UpstreamDiscoveryResult
    data class WeChatBridgeHint(val articleUrl: String) : UpstreamDiscoveryResult
    data class NoFeedFound(val pageUrl: String) : UpstreamDiscoveryResult
}

/**
 * Pure bounded-LRU ordering for cached feed article bodies, mirroring Lean
 * `MixReadSpec.FeedSubscriptionSafety.cachePut` (`bounded_body_cache_invariant` &
 * `bounded_body_cache_contains_latest`).
 */
object BoundedBodyCacheOrder {
    const val DEFAULT_MAX_CAP: Int = 15

    data class PutResult(
        val nextOrder: List<String>,
        val evictedKeys: List<String>,
    )

    fun put(
        currentOrder: List<String>,
        key: String,
        maxCap: Int = DEFAULT_MAX_CAP,
    ): PutResult {
        val cap = maxCap.coerceAtLeast(0)
        val dedupedCurrent = ArrayList<String>(currentOrder.size)
        val seenCurrent = HashSet<String>(currentOrder.size)
        for (existing in currentOrder) {
            if (seenCurrent.add(existing)) {
                dedupedCurrent.add(existing)
            }
        }

        if (cap == 0) {
            return PutResult(
                nextOrder = emptyList(),
                evictedKeys = dedupedCurrent,
            )
        }

        val promoted = ArrayList<String>(dedupedCurrent.size + 1)
        promoted.add(key)
        for (existing in dedupedCurrent) {
            if (existing != key) {
                promoted.add(existing)
            }
        }

        val nextOrder = promoted.take(cap)
        val retained = nextOrder.toHashSet()
        val evictedKeys = dedupedCurrent.filter { it !in retained }
        return PutResult(
            nextOrder = nextOrder,
            evictedKeys = evictedKeys,
        )
    }
}

/**
 * Lightweight RSS 2.0 / Atom 1.0 / JSON Feed 1.0-1.1 engine and `<link rel="alternate">`
 * upstream feed auto-discovery.
 *
 * Security & correctness invariants match `formal/MixReadSpec/MixReadSpec/FeedSubscriptionSafety.lean`:
 * - Strictly `http` / `https` URLs with non-blank hosts (`safe_feed_url_requires_http`).
 * - Deduplicated canonical-URL merge preserving `isRead` (`dedup_merge_preserves_nodup`).
 * - Safe-scheme-only HTML upstream feed discovery (`discover_returns_safe_feed_only`).
 * - Honest `WeChatBridgeHint` for `mp.weixin.qq.com` without pretending direct history scraping exists.
 */
object FeedSubscriptionEngine {

    const val DEFAULT_MAX_ITEMS: Int = 30
    const val MAX_SUMMARY_CHARS: Int = 140

    private const val ITEM_ID_HEX_LENGTH = 16
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    private const val HEX_CHARS = "0123456789abcdef"

    private const val ACCEPT_FEED_OR_HTML =
        "application/rss+xml, application/atom+xml, application/feed+json, application/xml, text/xml, text/html;q=0.9, */*;q=0.8"

    private val TRACKING_QUERY_PARAMS = setOf(
        "spm",
        "from",
        "isappinstalled",
        "chksm",
        "scene",
    )

    private val EXPLICIT_SCHEME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val JSON_FEED_HINT_REGEX = Regex("""(?i)(rss|feed|atom)""")
    private val XML_ENCODING_REGEX = Regex(
        """<\?xml\b[^>]*\bencoding\s*=\s*["']([A-Za-z0-9._-]+)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val feedJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Accepts strictly `http` and `https` URLs with a non-blank host
     * (mirrors Lean `safe_feed_url_requires_http`).
     */
    fun isSafeFeedUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || hasControlChars(trimmed)) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val uriScheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if ((uriScheme != "http" && uriScheme != "https") || uri.host.isNullOrBlank()) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        val scheme = parsed.scheme.lowercase(Locale.ROOT)
        return (scheme == "http" || scheme == "https") && parsed.host.isNotBlank()
    }

    /**
     * Canonicalizes an article or feed URL by trimming whitespace, dropping `#fragment`,
     * stripping common tracking parameters (`utm_*`, `spm`, `from`, `isappinstalled`,
     * `chksm`, `scene`), and normalizing trailing slashes (keeping `/` for the bare root).
     */
    fun canonicalizeItemUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = trimmed.toHttpUrlOrNull() ?: return canonicalizeFallbackUrl(trimmed)

        val builder = parsed.newBuilder()
            .fragment(null)
            .query(null)

        val trimmedPath = parsed.encodedPath.trimEnd('/')
        val normalizedPath = if (trimmedPath.isEmpty()) "/" else trimmedPath
        builder.encodedPath(normalizedPath)

        for (i in 0 until parsed.querySize) {
            val name = parsed.queryParameterName(i)
            if (isTrackingParam(name)) continue
            builder.addQueryParameter(name, parsed.queryParameterValue(i))
        }

        return builder.build().toString()
    }

    /**
     * Computes a deterministic 16-character lowercase SHA-256 hex prefix for a canonical URL.
     */
    fun itemIdForUrl(canonicalUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonicalUrl.trim().toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(ITEM_ID_HEX_LENGTH)
        val byteCount = ITEM_ID_HEX_LENGTH / 2
        for (i in 0 until byteCount) {
            val b = digest[i].toInt() and 0xFF
            sb.append(HEX_CHARS[b ushr 4])
            sb.append(HEX_CHARS[b and 0x0F])
        }
        return sb.toString()
    }

    /**
     * Parses a JSON Feed 1.0/1.1, Atom 1.0, or RSS 2.0 response body into a [ParsedFeed],
     * or returns `null` if [body] is not a recognized feed format.
     */
    fun parseFeed(
        feedUrl: String,
        body: String,
        maxItems: Int = DEFAULT_MAX_ITEMS,
        nowMs: Long = System.currentTimeMillis(),
    ): ParsedFeed? {
        val trimmedBody = body.removePrefix("\uFEFF").trim()
        if (trimmedBody.isEmpty()) return null

        val cap = maxItems.coerceAtLeast(0)
        val normalizedFeedUrl = if (isSafeFeedUrl(feedUrl)) {
            canonicalizeItemUrl(feedUrl)
        } else {
            feedUrl.trim()
        }

        if (trimmedBody.startsWith('{')) {
            return parseJsonFeed(normalizedFeedUrl, trimmedBody, cap, nowMs)
        }
        if (trimmedBody.startsWith('<')) {
            return parseXmlFeed(normalizedFeedUrl, trimmedBody, cap, nowMs)
        }
        return null
    }

    /**
     * Scans HTML `<link rel="alternate">` tags for RSS 2.0, Atom 1.0, or JSON Feed links,
     * resolving relative URLs against [pageUrl], filtering strictly through [isSafeFeedUrl]
     * (mirrors Lean `discover_returns_safe_feed_only`), and deduplicating by canonical URL.
     */
    fun discoverUpstreamFeedsFromHtml(pageUrl: String, html: String): List<DiscoveredFeed> {
        if (html.isBlank()) return emptyList()
        val trimmedPageUrl = pageUrl.trim()
        val doc = Jsoup.parse(html, trimmedPageUrl)

        val baseHref = doc.selectFirst("base[href]")?.attr("href")
        val effectiveBase = resolveSafeUrl(trimmedPageUrl, baseHref) ?: trimmedPageUrl
        val pageTitle = UrlArticleExtractor.cleanInlineText(doc.title())

        val discovered = ArrayList<DiscoveredFeed>()
        val seenUrls = HashSet<String>()

        for (link in doc.select("link[href]")) {
            val relTokens = link.attr("rel")
                .lowercase(Locale.ROOT)
                .split(WHITESPACE_REGEX)
            if ("alternate" !in relTokens) continue

            val rawHref = link.attr("href").trim()
            if (rawHref.isEmpty()) continue

            val linkTitle = UrlArticleExtractor.cleanInlineText(link.attr("title"))
            val format = classifyFeedLinkFormat(
                rawType = link.attr("type"),
                title = linkTitle,
                href = rawHref,
            ) ?: continue

            val resolvedUrl = resolveSafeUrl(effectiveBase, rawHref) ?: continue
            val canonicalUrl = canonicalizeItemUrl(resolvedUrl)
            if (!isSafeFeedUrl(canonicalUrl)) continue
            if (!seenUrls.add(canonicalUrl)) continue

            val resolvedTitle = linkTitle
                .ifBlank { pageTitle }
                .ifBlank { hostOf(canonicalUrl) }
                .ifBlank { defaultTitleForFormat(format) }

            discovered.add(
                DiscoveredFeed(
                    feedUrl = canonicalUrl,
                    title = resolvedTitle,
                    format = format,
                ),
            )
        }

        return discovered
    }

    /**
     * Merges newly fetched feed items with existing items:
     * - Deduplicates strictly by [canonicalizeItemUrl] (mirrors Lean `dedup_merge_preserves_nodup`).
     * - Preserves `isRead = true` on matching canonical URLs.
     * - Prepends newly unseen incoming items (in first-occurrence order) ahead of existing items.
     * - Caps the resulting list at [maxItems].
     */
    fun mergeFeedItems(
        existing: List<FeedItemMetadata>,
        incoming: List<FeedItemMetadata>,
        maxItems: Int = DEFAULT_MAX_ITEMS,
    ): List<FeedItemMetadata> {
        val cap = maxItems.coerceAtLeast(0)
        if (cap == 0) return emptyList()

        // First deduplicate incoming by canonical URL (preserving first-occurrence order & any isRead=true).
        val incomingByUrl = LinkedHashMap<String, FeedItemMetadata>(incoming.size)
        for (item in incoming) {
            val canonicalUrl = canonicalizeItemUrl(item.url)
            if (canonicalUrl.isEmpty()) continue
            val prior = incomingByUrl[canonicalUrl]
            if (prior == null) {
                incomingByUrl[canonicalUrl] = item.copy(
                    id = item.id.ifBlank { itemIdForUrl(canonicalUrl) },
                    url = canonicalUrl,
                )
            } else if (!prior.isRead && item.isRead) {
                incomingByUrl[canonicalUrl] = prior.copy(isRead = true)
            }
        }

        // Deduplicate existing by canonical URL, preserving existing order and isRead=true.
        val existingByUrl = LinkedHashMap<String, FeedItemMetadata>(existing.size)
        for (item in existing) {
            val canonicalUrl = canonicalizeItemUrl(item.url)
            if (canonicalUrl.isEmpty()) continue
            val prior = existingByUrl[canonicalUrl]
            if (prior == null) {
                existingByUrl[canonicalUrl] = item.copy(
                    id = item.id.ifBlank { itemIdForUrl(canonicalUrl) },
                    url = canonicalUrl,
                )
            } else if (!prior.isRead && item.isRead) {
                existingByUrl[canonicalUrl] = prior.copy(isRead = true)
            }
        }

        val merged = ArrayList<FeedItemMetadata>(existingByUrl.size + incomingByUrl.size)

        // 1. Prepend new unseen incoming items ahead of existing items.
        for ((canonicalUrl, incomingItem) in incomingByUrl) {
            if (canonicalUrl !in existingByUrl) {
                merged.add(incomingItem)
            }
        }

        // 2. Append existing items, refreshing blank/updated metadata while preserving isRead=true.
        for ((canonicalUrl, existingItem) in existingByUrl) {
            val incomingMatch = incomingByUrl[canonicalUrl]
            val finalItem = if (incomingMatch != null) {
                existingItem.copy(
                    id = existingItem.id.ifBlank { itemIdForUrl(canonicalUrl) },
                    title = incomingMatch.title.ifBlank { existingItem.title },
                    url = canonicalUrl,
                    summary = incomingMatch.summary.ifBlank { existingItem.summary },
                    publishedAt = incomingMatch.publishedAt.ifBlank { existingItem.publishedAt },
                    fetchedAtMs = if (existingItem.fetchedAtMs > 0L) existingItem.fetchedAtMs else incomingMatch.fetchedAtMs,
                    isRead = existingItem.isRead || incomingMatch.isRead,
                )
            } else {
                existingItem
            }
            merged.add(finalItem)
        }

        return merged.take(cap)
    }

    /**
     * Fetches and parses a feed URL over HTTP(S).
     *
     * @throws IllegalArgumentException if [feedUrl] is not a safe `http`/`https` URL.
     * @throws IOException if the network request fails, returns empty content, or cannot be parsed as a feed.
     */
    fun fetchAndParseFeed(
        feedUrl: String,
        httpClient: OkHttpClient,
        maxItems: Int = DEFAULT_MAX_ITEMS,
    ): ParsedFeed {
        val validated = validateSafeHttpUrl(feedUrl)
        val fetched = fetchUrlText(validated, httpClient)
        return parseFeed(fetched.finalUrl, fetched.body, maxItems = maxItems)
            ?: throw IOException("无法解析为有效的 RSS/Atom/JSON 订阅源: ${fetched.finalUrl}")
    }

    /**
     * Discovers or directly parses an upstream feed from any user-supplied HTTP(S) URL.
     * - Rejects unsafe URL schemes up front with [IllegalArgumentException].
     * - Returns [UpstreamDiscoveryResult.WeChatBridgeHint] immediately for `mp.weixin.qq.com`
     *   without making any network call.
     * - Otherwise fetches once: returns [UpstreamDiscoveryResult.DirectFeed] if the response is
     *   already a feed, [UpstreamDiscoveryResult.Discovered] if `<link rel="alternate">` feeds are
     *   found, or [UpstreamDiscoveryResult.NoFeedFound] otherwise.
     */
    fun discoverOrFetchUpstream(
        rawUrl: String,
        httpClient: OkHttpClient,
    ): UpstreamDiscoveryResult {
        val validated = validateSafeHttpUrl(rawUrl)
        val trimmedUrl = rawUrl.trim()
        if (UrlArticleExtractor.isWeChatOfficialUrl(trimmedUrl)) {
            return UpstreamDiscoveryResult.WeChatBridgeHint(trimmedUrl)
        }

        val fetched = fetchUrlText(validated, httpClient)
        parseFeed(fetched.finalUrl, fetched.body)?.let { parsed ->
            return UpstreamDiscoveryResult.DirectFeed(parsed)
        }

        val discovered = discoverUpstreamFeedsFromHtml(fetched.finalUrl, fetched.body)
        return if (discovered.isNotEmpty()) {
            UpstreamDiscoveryResult.Discovered(discovered)
        } else {
            UpstreamDiscoveryResult.NoFeedFound(fetched.finalUrl)
        }
    }

    // -------------------------------------------------------------------------
    // JSON Feed 1.0 / 1.1 parsing
    // -------------------------------------------------------------------------

    private fun parseJsonFeed(
        feedUrl: String,
        trimmedBody: String,
        maxItems: Int,
        nowMs: Long,
    ): ParsedFeed? {
        val root = runCatching { feedJson.parseToJsonElement(trimmedBody) }.getOrNull() as? JsonObject
            ?: return null

        val version = root.stringOrNull("version").orEmpty()
        val itemsArray = root["items"] as? JsonArray
        val hasJsonFeedVersion = version.startsWith("https://jsonfeed.org/version/", ignoreCase = true) ||
            version.startsWith("http://jsonfeed.org/version/", ignoreCase = true)
        if (!hasJsonFeedVersion && itemsArray == null) return null

        val rawHomePage = root.stringOrNull("home_page_url")
        val siteUrl = resolveSafeUrl(feedUrl, rawHomePage).orEmpty()
        val itemBaseUrl = siteUrl.ifBlank { feedUrl }

        val title = UrlArticleExtractor.cleanInlineText(root.stringOrNull("title"))
            .ifBlank { hostOf(itemBaseUrl) }
            .ifBlank { feedUrl }
        val description = stripHtmlToInlineText(root.stringOrNull("description"))

        val items = ArrayList<FeedItemMetadata>()
        val seenUrls = HashSet<String>()

        if (itemsArray != null && maxItems > 0) {
            for (element in itemsArray) {
                if (items.size >= maxItems) break
                val itemObj = element as? JsonObject ?: continue

                val candidateUrl = itemObj.stringOrNull("url")
                    ?: itemObj.stringOrNull("external_url")
                    ?: itemObj.stringOrNull("id")?.takeIf(::isSafeFeedUrl)
                val resolvedUrl = resolveSafeUrl(itemBaseUrl, candidateUrl) ?: continue
                val canonicalUrl = canonicalizeItemUrl(resolvedUrl)
                if (!isSafeFeedUrl(canonicalUrl) || !seenUrls.add(canonicalUrl)) continue

                val summary = firstNonBlankSummary(
                    itemObj.stringOrNull("summary")?.let(::stripHtmlToSummary),
                    itemObj.stringOrNull("content_text")?.let(::truncateSummary),
                    itemObj.stringOrNull("content_html")?.let(::stripHtmlToSummary),
                )

                val itemTitle = UrlArticleExtractor.cleanInlineText(itemObj.stringOrNull("title"))
                    .ifBlank { summary.take(60) }
                    .ifBlank { canonicalUrl }

                val publishedAt = UrlArticleExtractor.cleanInlineText(
                    itemObj.stringOrNull("date_published") ?: itemObj.stringOrNull("date_modified"),
                )

                items.add(
                    FeedItemMetadata(
                        id = itemIdForUrl(canonicalUrl),
                        title = itemTitle,
                        url = canonicalUrl,
                        summary = summary,
                        publishedAt = publishedAt,
                        fetchedAtMs = nowMs,
                        isRead = false,
                    ),
                )
            }
        }

        return ParsedFeed(
            feedUrl = feedUrl,
            siteUrl = siteUrl,
            title = title,
            description = description,
            format = FeedFormat.JSON_FEED,
            items = items,
        )
    }

    // -------------------------------------------------------------------------
    // XML Feed (Atom 1.0 / RSS 2.0) parsing via Jsoup Parser.xmlParser()
    // -------------------------------------------------------------------------

    private fun parseXmlFeed(
        feedUrl: String,
        trimmedBody: String,
        maxItems: Int,
        nowMs: Long,
    ): ParsedFeed? {
        val doc = runCatching {
            Jsoup.parse(trimmedBody, feedUrl, Parser.xmlParser())
        }.getOrNull() ?: return null

        val root = doc.children().firstOrNull() ?: return null
        return when (localTagName(root)) {
            "feed" -> parseAtomFeed(feedUrl, root, maxItems, nowMs)
            "rss", "channel", "rdf" -> parseRssFeed(feedUrl, root, maxItems, nowMs)
            else -> null
        }
    }

    private fun parseAtomFeed(
        feedUrl: String,
        feedEl: Element,
        maxItems: Int,
        nowMs: Long,
    ): ParsedFeed {
        val xmlBase = resolveSafeUrl(feedUrl, feedEl.attr("xml:base")) ?: feedUrl
        val siteUrl = extractAtomLink(feedEl, xmlBase).orEmpty()
        val itemBaseUrl = siteUrl.ifBlank { xmlBase }

        val title = extractAtomTextElement(directChild(feedEl, "title"))
            .ifBlank { hostOf(itemBaseUrl) }
            .ifBlank { feedUrl }
        val description = extractAtomTextElement(
            directChild(feedEl, "subtitle") ?: directChild(feedEl, "tagline"),
        )

        val items = ArrayList<FeedItemMetadata>()
        val seenUrls = HashSet<String>()

        if (maxItems > 0) {
            for (entryEl in directChildren(feedEl, "entry")) {
                if (items.size >= maxItems) break

                val entryBase = resolveSafeUrl(itemBaseUrl, entryEl.attr("xml:base")) ?: itemBaseUrl
                val resolvedUrl = extractAtomLink(entryEl, entryBase)
                    ?: directChild(entryEl, "id")?.text()?.trim()?.takeIf(::isSafeFeedUrl)
                    ?: continue
                val canonicalUrl = canonicalizeItemUrl(resolvedUrl)
                if (!isSafeFeedUrl(canonicalUrl) || !seenUrls.add(canonicalUrl)) continue

                val summary = firstNonBlankSummary(
                    directChild(entryEl, "summary")?.let(::extractAtomSummary),
                    directChild(entryEl, "content")?.let(::extractAtomSummary),
                )

                val itemTitle = extractAtomTextElement(directChild(entryEl, "title"))
                    .ifBlank { summary.take(60) }
                    .ifBlank { canonicalUrl }

                val publishedAt = UrlArticleExtractor.cleanInlineText(
                    directChild(entryEl, "updated")?.text()?.takeIf { it.isNotBlank() }
                        ?: directChild(entryEl, "published")?.text(),
                )

                items.add(
                    FeedItemMetadata(
                        id = itemIdForUrl(canonicalUrl),
                        title = itemTitle,
                        url = canonicalUrl,
                        summary = summary,
                        publishedAt = publishedAt,
                        fetchedAtMs = nowMs,
                        isRead = false,
                    ),
                )
            }
        }

        return ParsedFeed(
            feedUrl = feedUrl,
            siteUrl = siteUrl,
            title = title,
            description = description,
            format = FeedFormat.ATOM,
            items = items,
        )
    }

    private fun parseRssFeed(
        feedUrl: String,
        rootEl: Element,
        maxItems: Int,
        nowMs: Long,
    ): ParsedFeed? {
        val rootTag = localTagName(rootEl)
        val channelEl = when (rootTag) {
            "channel" -> rootEl
            else -> directChild(rootEl, "channel")
        } ?: return null

        val siteUrl = extractRssLink(channelEl, feedUrl).orEmpty()
        val itemBaseUrl = siteUrl.ifBlank { feedUrl }

        val title = UrlArticleExtractor.cleanInlineText(directChild(channelEl, "title")?.text())
            .ifBlank { hostOf(itemBaseUrl) }
            .ifBlank { feedUrl }
        val description = stripHtmlToInlineText(
            directChild(channelEl, "description")?.let(::xmlElementRawText),
        )

        val itemElements = directChildren(channelEl, "item").ifEmpty {
            if (rootTag == "rdf") directChildren(rootEl, "item") else emptyList()
        }

        val items = ArrayList<FeedItemMetadata>()
        val seenUrls = HashSet<String>()

        if (maxItems > 0) {
            for (itemEl in itemElements) {
                if (items.size >= maxItems) break

                val resolvedUrl = extractRssItemLink(itemEl, itemBaseUrl) ?: continue
                val canonicalUrl = canonicalizeItemUrl(resolvedUrl)
                if (!isSafeFeedUrl(canonicalUrl) || !seenUrls.add(canonicalUrl)) continue

                val summary = firstNonBlankSummary(
                    directChild(itemEl, "description")?.let(::xmlElementRawText)?.let(::stripHtmlToSummary),
                    directChild(itemEl, "encoded")?.let(::xmlElementRawText)?.let(::stripHtmlToSummary),
                    directChild(itemEl, "summary")?.let(::xmlElementRawText)?.let(::stripHtmlToSummary),
                    directChild(itemEl, "content")?.let(::xmlElementRawText)?.let(::stripHtmlToSummary),
                )

                val itemTitle = UrlArticleExtractor.cleanInlineText(directChild(itemEl, "title")?.text())
                    .ifBlank { summary.take(60) }
                    .ifBlank { canonicalUrl }

                val publishedAt = UrlArticleExtractor.cleanInlineText(
                    directChild(itemEl, "pubdate")?.text()?.takeIf { it.isNotBlank() }
                        ?: directChild(itemEl, "date")?.text()?.takeIf { it.isNotBlank() }
                        ?: directChild(itemEl, "published")?.text()?.takeIf { it.isNotBlank() }
                        ?: directChild(itemEl, "updated")?.text(),
                )

                items.add(
                    FeedItemMetadata(
                        id = itemIdForUrl(canonicalUrl),
                        title = itemTitle,
                        url = canonicalUrl,
                        summary = summary,
                        publishedAt = publishedAt,
                        fetchedAtMs = nowMs,
                        isRead = false,
                    ),
                )
            }
        }

        return ParsedFeed(
            feedUrl = feedUrl,
            siteUrl = siteUrl,
            title = title,
            description = description,
            format = FeedFormat.RSS2,
            items = items,
        )
    }

    // -------------------------------------------------------------------------
    // HTTP helpers
    // -------------------------------------------------------------------------

    private data class FetchedText(
        val finalUrl: String,
        val body: String,
    )

    private fun validateSafeHttpUrl(rawUrl: String): HttpUrl {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "网址不能为空" }
        require(isSafeFeedUrl(trimmed)) { "仅支持有效的 http/https 网址: $trimmed" }
        return trimmed.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("仅支持有效的 http/https 网址: $trimmed")
    }

    private fun fetchUrlText(url: HttpUrl, httpClient: OkHttpClient): FetchedText {
        val request = Request.Builder()
            .url(url)
            .header(MixReadHttpClient.HEADER_USER_AGENT, UrlArticleExtractor.BROWSER_USER_AGENT)
            .header("Accept", ACCEPT_FEED_OR_HTML)
            .header("Accept-Language", UrlArticleExtractor.ACCEPT_LANGUAGE)
            .build()

        httpClient.newCall(request).execute().use { response ->
            val finalUrl = response.request.url.toString()
            if (!response.isSuccessful) {
                throw IOException("请求失败 (HTTP ${response.code}): $finalUrl")
            }
            val body = response.body
            val rawBytes = body.byteStream().use { input ->
                readBoundedBytes(input, MAX_RESPONSE_BYTES)
            }
            val text = decodeResponseBytes(rawBytes, body.contentType()?.charset())
            if (text.isBlank()) {
                throw IOException("返回内容为空: $finalUrl")
            }
            return FetchedText(finalUrl = finalUrl, body = text)
        }
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = stream.read(buf, 0, minOf(buf.size, remaining))
            if (read <= 0) break
            out.write(buf, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    private fun decodeResponseBytes(rawBytes: ByteArray, headerCharset: Charset?): String {
        if (rawBytes.isEmpty()) return ""
        val bomCharset = SourceEncodingDetect.detectBom(rawBytes)
        if (bomCharset != null) {
            val cleaned = if (bomCharset == "UTF-8") {
                SourceEncodingDetect.removeUtf8Bom(rawBytes)
            } else {
                rawBytes
            }
            val cs = runCatching { Charset.forName(bomCharset) }.getOrDefault(Charsets.UTF_8)
            return String(cleaned, cs).removePrefix("\uFEFF")
        }

        if (headerCharset != null) {
            return String(rawBytes, headerCharset).removePrefix("\uFEFF")
        }

        val xmlPrologSample = String(rawBytes, 0, minOf(rawBytes.size, 256), Charsets.ISO_8859_1)
        val xmlEncoding = XML_ENCODING_REGEX.find(xmlPrologSample)?.groupValues?.getOrNull(1)
        if (!xmlEncoding.isNullOrBlank()) {
            val xmlCharset = runCatching { Charset.forName(xmlEncoding) }.getOrNull()
            if (xmlCharset != null) {
                return String(rawBytes, xmlCharset).removePrefix("\uFEFF")
            }
        }

        val detected = SourceEncodingDetect.getHtmlEncode(rawBytes)
        val charset = runCatching { Charset.forName(detected) }.getOrDefault(Charsets.UTF_8)
        return String(rawBytes, charset).removePrefix("\uFEFF")
    }

    // -------------------------------------------------------------------------
    // Link / text / URL utility helpers
    // -------------------------------------------------------------------------

    private fun extractAtomLink(container: Element, baseUrl: String): String? {
        val links = directChildren(container, "link")
        if (links.isEmpty()) return null

        links.firstNotNullOfOrNull { link ->
            val rel = link.attr("rel").trim().lowercase(Locale.ROOT)
            val type = link.attr("type").trim().lowercase(Locale.ROOT)
            if (rel == "alternate" && (type.isEmpty() || type.startsWith("text/html") || type.startsWith("application/xhtml+xml"))) {
                resolveSafeUrl(baseUrl, linkHrefOrText(link))
            } else {
                null
            }
        }?.let { return it }

        links.firstNotNullOfOrNull { link ->
            if (link.attr("rel").trim().equals("alternate", ignoreCase = true)) {
                resolveSafeUrl(baseUrl, linkHrefOrText(link))
            } else {
                null
            }
        }?.let { return it }

        // RFC 4287: omitted `rel` defaults to "alternate".
        links.firstNotNullOfOrNull { link ->
            if (link.attr("rel").isBlank()) {
                resolveSafeUrl(baseUrl, linkHrefOrText(link))
            } else {
                null
            }
        }?.let { return it }

        // Fallback to first safe non-self link, then any safe link.
        for (link in links) {
            if (link.attr("rel").trim().equals("self", ignoreCase = true)) continue
            resolveSafeUrl(baseUrl, linkHrefOrText(link))?.let { return it }
        }
        for (link in links) {
            resolveSafeUrl(baseUrl, linkHrefOrText(link))?.let { return it }
        }
        return null
    }

    private fun extractRssLink(container: Element, baseUrl: String): String? {
        val links = directChildren(container, "link")
        // Prefer unprefixed RSS <link>text</link> over <atom:link rel="self" .../>.
        for (link in links) {
            if (!link.tagName().equals("link", ignoreCase = true)) continue
            resolveSafeUrl(baseUrl, linkTextOrHref(link))?.let { return it }
        }
        for (link in links) {
            val rel = link.attr("rel").trim().lowercase(Locale.ROOT)
            if (rel == "self") continue
            resolveSafeUrl(baseUrl, linkHrefOrText(link))?.let { return it }
        }
        return null
    }

    private fun extractRssItemLink(itemEl: Element, baseUrl: String): String? {
        extractRssLink(itemEl, baseUrl)?.let { return it }
        val guidEl = directChild(itemEl, "guid") ?: return null
        if (guidEl.attr("isPermaLink").equals("false", ignoreCase = true)) return null
        val rawGuid = guidEl.text().trim()
        return rawGuid.takeIf(::isSafeFeedUrl)
    }

    private fun linkHrefOrText(el: Element): String {
        val href = el.attr("href").trim()
        return if (href.isNotEmpty()) href else el.text().trim()
    }

    private fun linkTextOrHref(el: Element): String {
        val text = el.text().trim()
        return if (text.isNotEmpty()) text else el.attr("href").trim()
    }

    private fun directChild(parent: Element, localNameLower: String): Element? {
        for (child in parent.children()) {
            if (localTagName(child) == localNameLower) return child
        }
        return null
    }

    private fun directChildren(parent: Element, localNameLower: String): List<Element> {
        val matches = ArrayList<Element>()
        for (child in parent.children()) {
            if (localTagName(child) == localNameLower) {
                matches.add(child)
            }
        }
        return matches
    }

    private fun localTagName(element: Element): String {
        val raw = element.tagName()
        val colon = raw.lastIndexOf(':')
        val local = if (colon >= 0) raw.substring(colon + 1) else raw
        return local.lowercase(Locale.ROOT)
    }

    private fun xmlElementRawText(element: Element): String =
        if (element.children().isNotEmpty()) element.html() else element.text()

    private fun extractAtomTextElement(element: Element?): String {
        if (element == null) return ""
        val type = element.attr("type").trim().lowercase(Locale.ROOT)
        val raw = xmlElementRawText(element)
        return if (type == "html" || type == "xhtml") {
            stripHtmlToInlineText(raw)
        } else {
            UrlArticleExtractor.cleanInlineText(raw)
        }
    }

    private fun extractAtomSummary(element: Element): String {
        val raw = xmlElementRawText(element)
        if (raw.isBlank()) return ""
        val type = element.attr("type").trim().lowercase(Locale.ROOT)
        return if (type == "text") {
            truncateSummary(raw)
        } else {
            stripHtmlToSummary(raw)
        }
    }

    private fun stripHtmlToInlineText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val fragment = Jsoup.parseBodyFragment(raw)
        fragment.select("script, style, noscript").remove()
        return UrlArticleExtractor.cleanInlineText(fragment.text())
    }

    private fun stripHtmlToSummary(raw: String?): String =
        truncateSummary(stripHtmlToInlineText(raw))

    private fun truncateSummary(raw: String, maxChars: Int = MAX_SUMMARY_CHARS): String {
        val cleaned = UrlArticleExtractor.cleanInlineText(raw)
        if (maxChars <= 0 || cleaned.isEmpty()) return ""
        if (cleaned.length <= maxChars) return cleaned
        if (maxChars == 1) return "…"
        var cut = cleaned.substring(0, maxChars - 1)
        if (cut.isNotEmpty() && Character.isHighSurrogate(cut[cut.lastIndex])) {
            cut = cut.dropLast(1)
        }
        return cut.trimEnd() + "…"
    }

    private fun firstNonBlankSummary(vararg candidates: String?): String {
        for (candidate in candidates) {
            if (!candidate.isNullOrBlank()) return candidate
        }
        return ""
    }

    private fun classifyFeedLinkFormat(
        rawType: String,
        title: String,
        href: String,
    ): FeedFormat? {
        val mime = rawType.substringBefore(';').trim().lowercase(Locale.ROOT)
        return when (mime) {
            "application/rss+xml", "application/rdf+xml" -> FeedFormat.RSS2
            "application/atom+xml" -> FeedFormat.ATOM
            "application/feed+json" -> FeedFormat.JSON_FEED
            "application/json" -> {
                if (JSON_FEED_HINT_REGEX.containsMatchIn(title) || JSON_FEED_HINT_REGEX.containsMatchIn(href)) {
                    FeedFormat.JSON_FEED
                } else {
                    null
                }
            }
            else -> null
        }
    }

    private fun defaultTitleForFormat(format: FeedFormat): String = when (format) {
        FeedFormat.RSS2 -> "RSS 订阅源"
        FeedFormat.ATOM -> "Atom 订阅源"
        FeedFormat.JSON_FEED -> "JSON Feed 订阅源"
    }

    private fun resolveSafeUrl(baseUrl: String, candidateUrl: String?): String? {
        val trimmed = candidateUrl?.trim().orEmpty()
        if (trimmed.isEmpty() || hasControlChars(trimmed)) return null

        if (EXPLICIT_SCHEME_REGEX.containsMatchIn(trimmed)) {
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            val resolved = parsed.toString()
            return resolved.takeIf(::isSafeFeedUrl)
        }

        val base = baseUrl.trim().toHttpUrlOrNull() ?: return null
        val resolved = base.resolve(trimmed)?.toString() ?: return null
        return resolved.takeIf(::isSafeFeedUrl)
    }

    private fun isTrackingParam(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.startsWith("utm_") || lower in TRACKING_QUERY_PARAMS
    }

    private fun canonicalizeFallbackUrl(trimmed: String): String {
        val withoutFragment = trimmed.substringBefore('#').trim()
        if (withoutFragment == "/") return "/"
        return withoutFragment.trimEnd('/')
    }

    private fun hasControlChars(value: String): Boolean =
        value.any { it.code < 0x20 || it.code == 0x7F }

    private fun hostOf(url: String): String =
        url.toHttpUrlOrNull()?.host?.removePrefix("www.").orEmpty()

    private fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.content else null
    }
}
