package io.mixread.source.web

import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.http.SourceNetworkUtils
import io.mixread.source.http.newCallStrResponse
import io.mixread.source.model.BookInfoRule
import io.mixread.source.model.BookSource
import io.mixread.source.model.ContentRule
import io.mixread.source.model.SourceBook
import io.mixread.source.model.TocRule
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.ln
import kotlin.math.min

data class DetectedNovelSource(
    val source: BookSource,
    val detectedTitle: String,
    val detectedTocSelector: String,
    val detectedContentSelector: String,
    val sampleChapters: List<Pair<String, String>>,
    val confidenceNote: String,
    val detectedAuthor: String = "",
    val allChapters: List<Pair<String, String>> = sampleChapters,
    val detectedTocPageUrl: String? = null,
    val detectedNextChapterUrl: String? = null,
    val detectedPrevChapterUrl: String? = null,
    val detectedNextTocRule: String? = null,
)

data class ResolvedUrlNovel(
    val source: BookSource,
    val bookUrl: String,
    val tocUrl: String,
    val title: String,
    val author: String,
    val chapters: List<Pair<String, String>>,
    val startChapterIndex: Int,
    val detectedTocSelector: String,
    val detectedContentSelector: String,
    val confidenceNote: String,
    val usedTocHop: Boolean = false,
    val isChainOnly: Boolean = false,
)

object SmartNovelSourceDetector {

    private const val MAX_SAMPLE_CHAPTERS = 10
    private const val DEFAULT_FALLBACK_CONTENT_RULE =
        "@CSS:#content@html||#chaptercontent@html||#BookText@html||#nr1@html||#txt@html||.read-content@html||.content@html||.txtnav@html||.showtxt@html||article@html"

    private val CHAPTER_LINK_REGEX = Regex(
        """第\s*[零一二三四五六七八九十百千万两0-9]+\s*[章节回卷节]|Chapter\s*\d+|^\s*(?:\d{1,4}[\s.、:：\-]\s*\S|序章|楔子|引子|前言|尾声|番外|后记|Prologue|Epilogue|Part\s*\d+)""",
        RegexOption.IGNORE_CASE,
    )

    private val AUTHOR_TEXT_REGEX = Regex("""作者\s*[:：]\s*([^\s|/,，。；;<>]{1,24})""")

    private val KNOWN_CONTENT_SELECTORS = listOf(
        "#content",
        "#chaptercontent",
        "#BookText",
        "#nr1",
        "#txt",
        ".read-content",
        ".content",
        ".txtnav",
        ".showtxt",
    )

    // Intra-chapter pagination ONLY (multi-page single chapter).
    private val NEXT_CONTENT_PAGE_CANDIDATES = listOf(
        "下一页" to "@CSS:a:contains(下一页)@href",
        "下页" to "@CSS:a:contains(下页)@href",
        "Next Page" to "@CSS:a:contains(Next Page)@href",
    )

    // Inter-chapter navigation (strictly distinct from intra-chapter pagination).
    private val NEXT_CHAPTER_LABELS = listOf("下一章", "下一节", "下一回", "Next Chapter")
    private val PREV_CHAPTER_LABELS = listOf("上一章", "上一节", "上一回", "Previous Chapter", "Prev Chapter")

    private val TOC_LINK_EXACT_LABELS = setOf(
        "目录", "章节目录", "返回目录", "全部章节", "查看目录", "书目", "章节列表",
        "table of contents", "contents", "index", "toc",
    )
    private val TOC_LINK_CONTAINS_LABELS = listOf(
        "返回目录", "章节目录", "全部章节", "查看目录", "table of contents",
    )

    private val NON_CHAPTER_NAV_LABELS = setOf(
        "首页", "上一页", "下一页", "下页", "上一章", "下一章", "尾页", "末页",
        "加入书架", "投票推荐", "推荐本书", "返回顶部", "返回书页", "返回目录",
        "登录", "注册", "报错", "章节报错", "收藏", "投推荐票", "直达底部",
    )

    private val VALID_CSS_IDENT_REGEX = Regex("""^[A-Za-z_][A-Za-z0-9_-]*$""")

    private val GENERIC_UTILITY_CLASSES = setOf(
        "clearfix", "clear", "active", "open", "show", "hide", "hidden",
        "flex", "grid", "block", "inline", "row", "col", "left", "right",
        "pull-left", "pull-right", "container", "wrapper", "wrap", "inner", "outer",
    )

    private val TITLE_SUFFIX_SPLIT_REGEX = Regex("""\s*[-_|—–]\s*""")

    private val BOILERPLATE_CLASSES = setOf(
        "sidebar", "comment", "comments", "ad", "ads", "advertisement", "advert",
    )

    private val BOILERPLATE_IDS = setOf(
        "sidebar", "comment", "comments",
    )

    private val BOILERPLATE_REMOVE_SELECTORS = listOf(
        "script", "style", "noscript", "iframe", "svg", "nav", "footer", "header", "aside",
        ".sidebar", "#sidebar", ".comment", ".comments", "#comments",
        ".ad", ".ads", ".advertisement",
    ).joinToString(", ")

    fun detectFromHtml(url: String, html: String): DetectedNovelSource {
        val cleanUrl = url.trim()
        val parsedUrl = cleanUrl.toHttpUrlOrNull()
        val doc = Jsoup.parse(html, cleanUrl)
        val effectiveBaseUrl = resolveBaseHref(cleanUrl, parsedUrl, doc)

        val detectedTitle = extractBookTitle(doc, parsedUrl)
        val detectedAuthor = extractAuthor(doc)
        val tocDetection = detectToc(doc, effectiveBaseUrl)
        val contentDetection = detectContentContainer(doc, tocDetection?.container)
        val nextContentRule = detectNextContentRule(doc)
        val nextTocRule = if (tocDetection != null) {
            detectNextTocRule(doc, effectiveBaseUrl, tocDetection.allChapters)
        } else {
            null
        }
        val tocPageUrl = detectTocPageUrl(doc, effectiveBaseUrl, cleanUrl)
        val nextChapterUrl = detectNavChapterUrl(doc, effectiveBaseUrl, cleanUrl, NEXT_CHAPTER_LABELS)
        val prevChapterUrl = detectNavChapterUrl(doc, effectiveBaseUrl, cleanUrl, PREV_CHAPTER_LABELS)

        val detectedTocSelector = tocDetection?.selector.orEmpty()
        val allChapters = tocDetection?.allChapters.orEmpty()
        val sampleChapters = allChapters.take(MAX_SAMPLE_CHAPTERS)
        val detectedContentSelector = contentDetection?.selector.orEmpty()

        val bookSourceUrl = buildHostOriginUrl(cleanUrl, parsedUrl)
        val siteName = extractSiteName(doc, parsedUrl)
        val bookSourceName = siteName.ifBlank {
            parsedUrl?.host?.removePrefix("www.")?.ifBlank { cleanUrl } ?: cleanUrl
        }

        val confidenceNote = buildConfidenceNote(
            tocDetection = tocDetection,
            contentDetection = contentDetection,
            nextContentRule = nextContentRule,
            nextTocRule = nextTocRule,
        )

        val effectiveContentRule = when {
            detectedContentSelector.isNotEmpty() -> "@CSS:$detectedContentSelector@html"
            tocDetection != null -> DEFAULT_FALLBACK_CONTENT_RULE
            else -> null
        }

        val authorMetaPresent = !doc.selectFirst("meta[property=og:novel:author]")?.attr("content").isNullOrBlank()
        val bookInfoRule = BookInfoRule(
            name = "@CSS:meta[property=og:novel:book_name]@content||meta[property=og:title]@content||h1@text",
            author = if (authorMetaPresent) "@CSS:meta[property=og:novel:author]@content" else null,
        )

        val tocRule = TocRule(
            chapterList = detectedTocSelector.takeIf { it.isNotBlank() }?.let { "@CSS:$it" },
            chapterName = "text",
            chapterUrl = "href",
            nextTocUrl = nextTocRule,
        )

        val contentRule = ContentRule(
            content = effectiveContentRule,
            nextContentUrl = nextContentRule,
        )

        val source = BookSource(
            bookSourceUrl = bookSourceUrl,
            bookSourceName = bookSourceName,
            bookSourceGroup = "自动探测",
            bookSourceType = BookSource.TYPE_TEXT,
            enabled = true,
            enabledExplore = false,
            enabledCookieJar = true,
            bookSourceComment = confidenceNote,
            lastUpdateTime = System.currentTimeMillis(),
            ruleBookInfo = bookInfoRule,
            ruleToc = tocRule,
            ruleContent = contentRule,
        )

        return DetectedNovelSource(
            source = source,
            detectedTitle = detectedTitle,
            detectedTocSelector = detectedTocSelector,
            detectedContentSelector = detectedContentSelector,
            sampleChapters = sampleChapters,
            confidenceNote = confidenceNote,
            detectedAuthor = detectedAuthor,
            allChapters = allChapters,
            detectedTocPageUrl = tocPageUrl,
            detectedNextChapterUrl = nextChapterUrl,
            detectedPrevChapterUrl = prevChapterUrl,
            detectedNextTocRule = nextTocRule,
        )
    }

    suspend fun fetchHtml(
        url: String,
        httpClient: MixReadHttpClient,
        readTimeoutMs: Long? = null,
    ): Pair<String, String> {
        val validated = UrlArticleExtractor.validateHttpUrl(url)
        val normalizedUrl = validated.toString()
        val client = if (readTimeoutMs != null && readTimeoutMs > 0L) {
            httpClient.client.newBuilder()
                .connectTimeout(min(readTimeoutMs, 6_000L), TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .build()
        } else {
            httpClient.client
        }
        val response = client.newCallStrResponse(retry = if (readTimeoutMs != null) 0 else 1) {
            url(validated)
            header(MixReadHttpClient.HEADER_USER_AGENT, UrlArticleExtractor.BROWSER_USER_AGENT)
            header("Accept", UrlArticleExtractor.ACCEPT_HTML)
            header("Accept-Language", UrlArticleExtractor.ACCEPT_LANGUAGE)
        }
        if (!response.isSuccessful()) {
            throw IOException("网页请求失败 (HTTP ${response.code()}): $normalizedUrl")
        }
        val html = response.body().orEmpty()
        if (html.isBlank()) {
            throw IOException("网页返回内容为空: $normalizedUrl")
        }
        val finalUrl = response.url().takeIf { it.isNotBlank() } ?: normalizedUrl
        return finalUrl to html
    }

    suspend fun fetchAndDetect(
        url: String,
        httpClient: MixReadHttpClient,
    ): DetectedNovelSource {
        val (finalUrl, html) = fetchHtml(url, httpClient)
        return detectFromHtml(finalUrl, html)
    }

    /**
     * Extracts clean chapter prose using the detected content selector when available,
     * falling back to [UrlArticleExtractor.extractFromHtml] when selector output is too short.
     */
    fun extractCleanChapterText(
        url: String,
        html: String,
        detected: DetectedNovelSource? = null,
    ): String {
        val effectiveDetected = detected ?: detectFromHtml(url, html)
        val selector = effectiveDetected.detectedContentSelector
        if (selector.isNotBlank()) {
            val doc = Jsoup.parse(html, url)
            val node = runCatching { doc.selectFirst(selector) }.getOrNull()
            if (node != null) {
                val cleaned = cloneWithoutNoise(node)
                val formatted = HtmlContentFormatter.formatPlain(cleaned.html()).trim()
                if (formatted.length >= 40) {
                    return formatted
                }
            }
        }
        return runCatching { UrlArticleExtractor.extractFromHtml(url, html).content.trim() }
            .getOrDefault("")
    }

    /**
     * Smart URL resolver unifying novel TOC pages, novel chapter pages, and chapter-chain sites:
     * - Case A: Pasted URL is a TOC page (>= 2 chapters) -> collects full chapter list (multi-page TOC
     *   when `nextTocUrl` exists) and performs 1 fast best-effort probe of chapter 1 for body rules.
     * - Case B: Pasted URL is a chapter page with a TOC link -> hops once to the TOC page, merges
     *   TOC + verified content rules, and positions `startChapterIndex` at the pasted chapter.
     * - Case C: Pasted URL is a chapter page with NO TOC link, only `下一章` -> returns a 2-chapter
     *   chain (`isChainOnly = true`) so the reader appends subsequent chapters dynamically.
     * - Case D: WeChat article or plain blog/article -> returns `null` (caller uses single-article mode).
     */
    suspend fun resolveNovelFromUrl(
        rawUrl: String,
        httpClient: MixReadHttpClient,
        prefetchedHtml: Pair<String, String>? = null,
    ): ResolvedUrlNovel? {
        val validated = UrlArticleExtractor.validateHttpUrl(rawUrl)
        val normalizedUrl = validated.toString()
        if (UrlArticleExtractor.isWeChatOfficialUrl(normalizedUrl)) {
            return null
        }

        val (finalUrl, html) = prefetchedHtml ?: fetchHtml(normalizedUrl, httpClient)
        val first = detectFromHtml(finalUrl, html)

        // Case A: Pasted URL is a novel TOC page.
        if (first.allChapters.size >= 2) {
            val chapters = fetchFullTocIfPaginated(
                source = first.source,
                tocUrl = finalUrl,
                title = first.detectedTitle,
                author = first.detectedAuthor,
                fallbackChapters = first.allChapters,
                httpClient = httpClient,
                tocHtml = html,
            )

            var upgradedSource = first.source
            var contentSelector = first.detectedContentSelector
            var note = first.confidenceNote

            if (contentSelector.isBlank() && chapters.isNotEmpty()) {
                val sampleChapterUrl = chapters.first().second
                val probe = runCatching {
                    val (chUrl, chHtml) = fetchHtml(sampleChapterUrl, httpClient, readTimeoutMs = 5_000L)
                    detectFromHtml(chUrl, chHtml)
                }.getOrNull()
                if (probe != null && probe.detectedContentSelector.isNotBlank()) {
                    contentSelector = probe.detectedContentSelector
                    upgradedSource = upgradedSource.copy(
                        ruleContent = ContentRule(
                            content = "@CSS:${probe.detectedContentSelector}@html",
                            nextContentUrl = probe.source.ruleContent?.nextContentUrl
                                ?: upgradedSource.ruleContent?.nextContentUrl,
                        ),
                        bookSourceComment = "${note} | 样章已实测正文选择器 ${probe.detectedContentSelector}",
                    )
                    note = upgradedSource.bookSourceComment.orEmpty()
                }
            }

            return ResolvedUrlNovel(
                source = upgradedSource,
                bookUrl = finalUrl,
                tocUrl = finalUrl,
                title = first.detectedTitle.ifBlank { upgradedSource.bookSourceName },
                author = first.detectedAuthor,
                chapters = chapters,
                startChapterIndex = 0,
                detectedTocSelector = first.detectedTocSelector,
                detectedContentSelector = contentSelector,
                confidenceNote = note,
                usedTocHop = false,
                isChainOnly = false,
            )
        }

        // Case B: Pasted URL is a chapter page with a TOC link -> 1 hop to TOC.
        val tocHopUrl = first.detectedTocPageUrl
        if (!tocHopUrl.isNullOrBlank() && canonicalPathKey(tocHopUrl) != canonicalPathKey(finalUrl)) {
            val hopped = runCatching {
                val (resolvedTocUrl, tocHtml) = fetchHtml(tocHopUrl, httpClient, readTimeoutMs = 8_000L)
                resolvedTocUrl to detectFromHtml(resolvedTocUrl, tocHtml).let { it to tocHtml }
            }.getOrNull()

            if (hopped != null) {
                val (resolvedTocUrl, pair) = hopped
                val (tocDetected, tocHtml) = pair
                if (tocDetected.allChapters.size >= 2) {
                    val chapters = fetchFullTocIfPaginated(
                        source = tocDetected.source,
                        tocUrl = resolvedTocUrl,
                        title = tocDetected.detectedTitle,
                        author = tocDetected.detectedAuthor,
                        fallbackChapters = tocDetected.allChapters,
                        httpClient = httpClient,
                        tocHtml = tocHtml,
                    )
                    val mergedContentRule = if (first.detectedContentSelector.isNotBlank()) {
                        ContentRule(
                            content = "@CSS:${first.detectedContentSelector}@html",
                            nextContentUrl = first.source.ruleContent?.nextContentUrl
                                ?: tocDetected.source.ruleContent?.nextContentUrl,
                        )
                    } else {
                        tocDetected.source.ruleContent ?: first.source.ruleContent
                    }
                    val mergedSource = tocDetected.source.copy(
                        ruleContent = mergedContentRule,
                        bookSourceComment = "目录页探测 + 章节页实测合并：${tocDetected.detectedTocSelector} | ${first.detectedContentSelector.ifBlank { "候选回退" }}",
                    )
                    val startIdx = findChapterIndexForUrl(
                        chapters = chapters,
                        targetUrl = finalUrl,
                        targetTitle = extractHeadingTitle(Jsoup.parse(html, finalUrl), first.detectedTitle),
                    )
                    return ResolvedUrlNovel(
                        source = mergedSource,
                        bookUrl = resolvedTocUrl,
                        tocUrl = resolvedTocUrl,
                        title = tocDetected.detectedTitle.ifBlank { first.detectedTitle.ifBlank { mergedSource.bookSourceName } },
                        author = tocDetected.detectedAuthor.ifBlank { first.detectedAuthor },
                        chapters = chapters,
                        startChapterIndex = startIdx,
                        detectedTocSelector = tocDetected.detectedTocSelector,
                        detectedContentSelector = first.detectedContentSelector.ifBlank { tocDetected.detectedContentSelector },
                        confidenceNote = mergedSource.bookSourceComment.orEmpty(),
                        usedTocHop = true,
                        isChainOnly = false,
                    )
                }
            }
        }

        // Case C: Chapter page with NO TOC link, only a "下一章" link -> starter 2-chapter chain.
        val nextChapterUrl = first.detectedNextChapterUrl
        if (!nextChapterUrl.isNullOrBlank() &&
            first.detectedContentSelector.isNotBlank() &&
            canonicalPathKey(nextChapterUrl) != canonicalPathKey(finalUrl)
        ) {
            val currentTitle = extractHeadingTitle(Jsoup.parse(html, finalUrl), first.detectedTitle)
                .ifBlank { "第 1 章" }
            val starterChapters = listOf(
                currentTitle to finalUrl,
                "下一章" to nextChapterUrl,
            )
            val chainNote = "章节链模式：当前页未发现目录链接，已按「下一章」建链并将在读至末章时自动续探。"
            val chainSource = first.source.copy(bookSourceComment = chainNote)
            return ResolvedUrlNovel(
                source = chainSource,
                bookUrl = finalUrl,
                tocUrl = finalUrl,
                title = first.detectedTitle.ifBlank { chainSource.bookSourceName },
                author = first.detectedAuthor,
                chapters = starterChapters,
                startChapterIndex = 0,
                detectedTocSelector = "",
                detectedContentSelector = first.detectedContentSelector,
                confidenceNote = chainNote,
                usedTocHop = false,
                isChainOnly = true,
            )
        }

        // Case D: Plain article / blog / non-novel.
        return null
    }

    private suspend fun fetchFullTocIfPaginated(
        source: BookSource,
        tocUrl: String,
        title: String,
        author: String,
        fallbackChapters: List<Pair<String, String>>,
        httpClient: MixReadHttpClient,
        tocHtml: String,
    ): List<Pair<String, String>> {
        if (source.ruleToc?.nextTocUrl.isNullOrBlank()) {
            return fallbackChapters
        }
        val paginated = runCatching {
            val webBook = MixReadWebBook(httpClient = httpClient)
            val sb = SourceBook(
                bookUrl = tocUrl,
                tocUrl = tocUrl,
                origin = source.bookSourceUrl,
                originName = source.bookSourceName,
                name = title,
                author = author,
                tocHtml = tocHtml,
            )
            webBook.getChapterList(source, sb).map { it.title to it.resolveUrl() }
                .filter { it.first.isNotBlank() && it.second.isNotBlank() }
        }.getOrNull()

        return if (!paginated.isNullOrEmpty() && paginated.size >= fallbackChapters.size) {
            paginated
        } else {
            fallbackChapters
        }
    }

    private data class TocDetection(
        val container: Element,
        val selector: String,
        val totalMatchedChapters: Int,
        val density: Double,
        val allChapters: List<Pair<String, String>>,
    )

    private data class ContentDetection(
        val element: Element,
        val selector: String,
        val matchedKnownSelector: Boolean,
        val textLength: Int,
    )

    private fun extractBookTitle(doc: Document, parsedUrl: HttpUrl?): String {
        val direct = firstNonBlank(
            doc.selectFirst("meta[property=og:novel:book_name]")?.attr("content"),
            doc.selectFirst("meta[property=og:title]")?.attr("content"),
            doc.selectFirst("#info h1, .book-info h1, .bookinfo h1")?.text(),
            doc.selectFirst("h1")?.text(),
        )
        if (direct.isNotEmpty()) return direct

        val rawTitle = UrlArticleExtractor.cleanInlineText(doc.title())
        if (rawTitle.isNotEmpty()) {
            val head = TITLE_SUFFIX_SPLIT_REGEX.split(rawTitle)
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()
            return head.ifEmpty { rawTitle }
        }
        return parsedUrl?.host?.removePrefix("www.").orEmpty()
    }

    private fun extractHeadingTitle(doc: Document, fallback: String): String {
        return firstNonBlank(
            doc.selectFirst("h1")?.text(),
            fallback,
        )
    }

    private fun extractAuthor(doc: Document): String {
        val meta = firstNonBlank(
            doc.selectFirst("meta[property=og:novel:author]")?.attr("content"),
            doc.selectFirst("meta[name=author]")?.attr("content"),
        )
        if (meta.isNotEmpty()) return meta

        val headerText = doc.select("#info, .book-info, .bookinfo, .book-meta, .author")
            .joinToString(" ") { UrlArticleExtractor.cleanInlineText(it.text()) }
        AUTHOR_TEXT_REGEX.find(headerText)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            return it
        }
        return ""
    }

    private fun extractSiteName(doc: Document, parsedUrl: HttpUrl?): String {
        return firstNonBlank(
            doc.selectFirst("meta[property=og:site_name]")?.attr("content"),
            doc.selectFirst("meta[name=application-name]")?.attr("content"),
            parsedUrl?.host?.removePrefix("www."),
        )
    }

    private fun detectToc(doc: Document, baseUrl: String): TocDetection? {
        val candidates = doc.select("ul, dl, div")
        var bestContainer: Element? = null
        var bestScore = Double.NEGATIVE_INFINITY
        var bestMatchedCount = 0
        var bestDensity = 0.0

        for (container in candidates) {
            val allLinks = container.select("a[href]").filter { isValidChapterHref(it.attr("href")) }
            if (allLinks.isEmpty()) continue

            val matchedLinks = allLinks.filter { link ->
                val label = UrlArticleExtractor.cleanInlineText(link.text())
                label.isNotEmpty() && CHAPTER_LINK_REGEX.containsMatchIn(label)
            }
            val matchCount = matchedLinks.size
            if (matchCount == 0) continue

            val density = matchCount.toDouble() / allLinks.size.toDouble()
            // Require at least 2 chapter links unless density is 1.0 on a tiny fixture.
            if (matchCount == 1 && density < 1.0) continue

            // Prefer high chapter-link density and larger chapter counts while favoring concrete TOC nodes.
            var score = (density * density) * ln(matchCount.toDouble() + 1.0) * 14.0 +
                density * min(matchCount, 200) * 0.25

            val tag = container.tagName().lowercase(Locale.ROOT)
            if (tag == "ul" || tag == "dl") score += 1.5
            if (isValidCssIdent(container.id())) score += 1.2
            if (container.classNames().any { isMeaningfulClass(it) }) score += 0.6

            // Slight specificity preference for tighter containers when counts/density match.
            score += container.parents().size.coerceAtMost(20) * 0.15

            if (score > bestScore) {
                bestScore = score
                bestContainer = container
                bestMatchedCount = matchCount
                bestDensity = density
            }
        }

        val container = bestContainer ?: return null
        val selector = buildTocLinkSelector(container, doc)

        val selectedLinks = runCatching { doc.select(selector) }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: container.select("a[href]")

        // Collect ALL valid chapters and deduplicate keeping the LAST occurrence in DOM order
        // so Biquge-style "最新章节" headers above "正文目录" never push Chapter 1 down.
        fun collectDeduplicatedLastWins(onlyRegexMatch: Boolean): List<Pair<String, String>> {
            val rawPairs = ArrayList<Pair<String, String>>()
            for (link in selectedLinks) {
                val rawHref = link.attr("href").trim()
                if (!isValidChapterHref(rawHref)) continue
                val title = UrlArticleExtractor.cleanInlineText(link.text())
                if (title.isEmpty()) continue
                if (!onlyRegexMatch && title in NON_CHAPTER_NAV_LABELS) continue
                if (onlyRegexMatch && !CHAPTER_LINK_REGEX.containsMatchIn(title)) continue
                val resolved = resolveUrl(baseUrl, rawHref)
                if (resolved.isBlank()) continue
                rawPairs.add(title to resolved)
            }
            if (rawPairs.isEmpty()) return emptyList()
            val dedupReversed = LinkedHashMap<String, Pair<String, String>>(rawPairs.size)
            for (idx in rawPairs.lastIndex downTo 0) {
                val pair = rawPairs[idx]
                dedupReversed.putIfAbsent(canonicalUrlForDedup(pair.second), pair)
            }
            return dedupReversed.values.toList().asReversed()
        }

        val chapters = collectDeduplicatedLastWins(onlyRegexMatch = true)
            .ifEmpty { collectDeduplicatedLastWins(onlyRegexMatch = false) }

        return TocDetection(
            container = container,
            selector = selector,
            totalMatchedChapters = bestMatchedCount,
            density = bestDensity,
            allChapters = chapters,
        )
    }

    private fun buildTocLinkSelector(container: Element, doc: Document): String {
        val baseSelector = buildConcreteCssSelector(container, doc)
        val containerTotalMatched = container.select("a[href]").count {
            isValidChapterHref(it.attr("href")) &&
                CHAPTER_LINK_REGEX.containsMatchIn(UrlArticleExtractor.cleanInlineText(it.text()))
        }

        val preferredSuffixes = when (container.tagName().lowercase(Locale.ROOT)) {
            "dl" -> listOf("dd a", "a")
            "ul", "ol" -> listOf("li a", "a")
            else -> listOf("dd a", "li a", "a")
        }

        for (suffix in preferredSuffixes) {
            val candidate = "$baseSelector $suffix"
            val matched = runCatching { doc.select(candidate) }.getOrNull() ?: continue
            val validCount = matched.count {
                isValidChapterHref(it.attr("href")) &&
                    CHAPTER_LINK_REGEX.containsMatchIn(UrlArticleExtractor.cleanInlineText(it.text()))
            }
            if (validCount > 0 && validCount >= (containerTotalMatched * 0.85).toInt()) {
                return candidate
            }
        }
        return "$baseSelector a"
    }

    private fun detectContentContainer(
        doc: Document,
        tocContainer: Element?,
    ): ContentDetection? {
        for (selector in KNOWN_CONTENT_SELECTORS) {
            val matches = doc.select(selector)
            for (match in matches) {
                if (overlapsToc(match, tocContainer)) continue
                if (isInsideBoilerplate(match)) continue
                val cleaned = cloneWithoutNoise(match)
                val text = UrlArticleExtractor.cleanInlineText(cleaned.text())
                if (text.length < 30) continue
                val linkLen = cleaned.select("a").sumOf { UrlArticleExtractor.cleanInlineText(it.text()).length }
                val linkDensity = linkLen.toDouble() / text.length.toDouble()
                if (linkDensity >= 0.5) continue
                val concreteSelector = if (matches.size == 1) selector else buildConcreteCssSelector(match, doc)
                return ContentDetection(
                    element = match,
                    selector = concreteSelector,
                    matchedKnownSelector = true,
                    textLength = text.length,
                )
            }
        }

        // Fallback: score prose blocks directly on original doc (while ignoring boilerplate subtrees
        // and excluding the TOC container / its ancestors & descendants).
        var bestElement: Element? = null
        var bestScore = Double.NEGATIVE_INFINITY
        var bestTextLen = 0

        for (candidate in doc.select("article, main, div, section")) {
            if (overlapsToc(candidate, tocContainer)) continue
            if (isInsideBoilerplate(candidate)) continue

            val cleaned = cloneWithoutNoise(candidate)
            val text = UrlArticleExtractor.cleanInlineText(cleaned.text())
            if (text.length < 80) continue

            val linkLen = cleaned.select("a").sumOf { UrlArticleExtractor.cleanInlineText(it.text()).length }
            val linkDensity = linkLen.toDouble() / text.length.toDouble()
            if (linkDensity >= 0.35) continue

            val score = UrlArticleExtractor.scoreProseBlock(
                el = cleaned,
                depthOverride = candidate.parents().size,
            )
            if (score > bestScore && score >= 45.0) {
                bestScore = score
                bestElement = candidate
                bestTextLen = text.length
            }
        }

        val chosen = bestElement ?: return null
        val selector = buildConcreteCssSelector(chosen, doc)
        return ContentDetection(
            element = chosen,
            selector = selector,
            matchedKnownSelector = false,
            textLength = bestTextLen,
        )
    }

    private fun detectNextContentRule(doc: Document): String? {
        val links = doc.select("a[href]").filter { isValidChapterHref(it.attr("href")) }
        for ((needle, rule) in NEXT_CONTENT_PAGE_CANDIDATES) {
            val found = links.any { link ->
                UrlArticleExtractor.cleanInlineText(link.text()).contains(needle, ignoreCase = true)
            }
            if (found) return rule
        }
        return null
    }

    private fun detectNextTocRule(
        doc: Document,
        baseUrl: String,
        tocChapters: List<Pair<String, String>>,
    ): String? {
        val chapterUrlKeys = tocChapters.mapTo(HashSet()) { canonicalUrlForDedup(it.second) }
        val links = doc.select("a[href]").filter { isValidChapterHref(it.attr("href")) }
        for ((needle, rule) in NEXT_CONTENT_PAGE_CANDIDATES) {
            val found = links.any { link ->
                val text = UrlArticleExtractor.cleanInlineText(link.text())
                if (!text.contains(needle, ignoreCase = true)) return@any false
                val resolved = resolveUrl(baseUrl, link.attr("href"))
                resolved.isNotBlank() && canonicalUrlForDedup(resolved) !in chapterUrlKeys
            }
            if (found) return rule
        }
        return null
    }

    private fun detectTocPageUrl(
        doc: Document,
        baseUrl: String,
        currentPageUrl: String,
    ): String? {
        val currentHost = currentPageUrl.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT)
        val currentKey = canonicalPathKey(currentPageUrl)
        val candidates = ArrayList<Pair<Int, String>>()

        for (link in doc.select("a[href]")) {
            val rawHref = link.attr("href").trim()
            if (!isValidChapterHref(rawHref)) continue
            val text = UrlArticleExtractor.cleanInlineText(link.text())
            if (text.isEmpty() || text.length > 24) continue
            val lower = text.lowercase(Locale.ROOT)
            val isExact = lower in TOC_LINK_EXACT_LABELS
            val isContains = !isExact && TOC_LINK_CONTAINS_LABELS.any { lower.contains(it) }
            if (!isExact && !isContains) continue

            val resolved = resolveUrl(baseUrl, rawHref)
            val parsed = resolved.toHttpUrlOrNull() ?: continue
            if (parsed.scheme != "http" && parsed.scheme != "https") continue
            if (canonicalPathKey(resolved) == currentKey) continue

            val sameHostScore = if (currentHost != null && parsed.host.equals(currentHost, ignoreCase = true)) 10 else 0
            val exactScore = if (isExact) 5 else 2
            candidates.add((sameHostScore + exactScore) to resolved)
        }
        return candidates.maxByOrNull { it.first }?.second
    }

    private fun detectNavChapterUrl(
        doc: Document,
        baseUrl: String,
        currentPageUrl: String,
        labels: List<String>,
    ): String? {
        val currentKey = canonicalPathKey(currentPageUrl)
        for (label in labels) {
            for (link in doc.select("a[href]")) {
                val rawHref = link.attr("href").trim()
                if (!isValidChapterHref(rawHref)) continue
                val text = UrlArticleExtractor.cleanInlineText(link.text())
                if (text.isEmpty() || text.length > 24) continue
                if (!text.contains(label, ignoreCase = true)) continue
                val resolved = resolveUrl(baseUrl, rawHref)
                val parsed = resolved.toHttpUrlOrNull() ?: continue
                if (parsed.scheme != "http" && parsed.scheme != "https") continue
                if (canonicalPathKey(resolved) == currentKey) continue
                return resolved
            }
        }
        return null
    }

    private fun findChapterIndexForUrl(
        chapters: List<Pair<String, String>>,
        targetUrl: String,
        targetTitle: String,
    ): Int {
        if (chapters.isEmpty()) return 0
        val exactKey = canonicalUrlForDedup(targetUrl)
        chapters.indexOfFirst { canonicalUrlForDedup(it.second) == exactKey }
            .takeIf { it >= 0 }?.let { return it }

        val pathKey = canonicalPathKey(targetUrl)
        chapters.indexOfFirst { canonicalPathKey(it.second) == pathKey }
            .takeIf { it >= 0 }?.let { return it }

        val cleanedTarget = targetTitle.trim()
        if (cleanedTarget.isNotEmpty()) {
            chapters.indexOfFirst {
                val chTitle = it.first.trim()
                chTitle.equals(cleanedTarget, ignoreCase = true) ||
                    cleanedTarget.contains(chTitle) ||
                    (cleanedTarget.length >= 4 && chTitle.contains(cleanedTarget))
            }.takeIf { it >= 0 }?.let { return it }
        }
        return 0
    }

    private fun canonicalUrlForDedup(rawUrl: String): String =
        FeedSubscriptionEngine.canonicalizeItemUrl(rawUrl)

    private fun canonicalPathKey(rawUrl: String): String {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return rawUrl.trim().lowercase(Locale.ROOT)
        val path = parsed.encodedPath.trimEnd('/').ifEmpty { "/" }
        return "${parsed.host.lowercase(Locale.ROOT)}$path"
    }

    private fun buildConcreteCssSelector(element: Element, doc: Document): String {
        val tag = element.tagName().lowercase(Locale.ROOT)

        // 1. Unique valid ID.
        val id = element.id().trim()
        if (isValidCssIdent(id)) {
            val byId = "#$id"
            if (selectsUniquely(doc, byId, element)) {
                return byId
            }
        }

        // 2. Meaningful class on this element.
        val classes = element.classNames()
            .filter { isValidCssIdent(it) }
            .sortedByDescending { if (isMeaningfulClass(it)) 1 else 0 }

        for (cls in classes) {
            val tagClass = "$tag.$cls"
            if (selectsUniquely(doc, tagClass, element)) {
                return tagClass
            }
            val bareClass = ".$cls"
            if (selectsUniquely(doc, bareClass, element)) {
                return bareClass
            }
        }
        if (classes.size >= 2) {
            val multi = "$tag.${classes[0]}.${classes[1]}"
            if (selectsUniquely(doc, multi, element)) {
                return multi
            }
        }

        // 3. Anchor to nearest uniquely identifiable ancestor (up to 4 levels).
        val selfToken = classes.firstOrNull { isMeaningfulClass(it) }?.let { "$tag.$it" }
            ?: classes.firstOrNull()?.let { "$tag.$it" }
            ?: tag

        var parent = element.parent()
        var hops = 0
        while (parent != null && parent.tagName().lowercase(Locale.ROOT) != "#root" && hops < 4) {
            val parentTag = parent.tagName().lowercase(Locale.ROOT)
            if (parentTag == "body" || parentTag == "html") break

            val parentId = parent.id().trim()
            if (isValidCssIdent(parentId) && selectsUniquely(doc, "#$parentId", parent)) {
                val combined = "#$parentId $selfToken"
                if (selectsUniquely(doc, combined, element)) return combined
            }

            val parentClass = parent.classNames().firstOrNull { isValidCssIdent(it) && isMeaningfulClass(it) }
            if (parentClass != null) {
                val parentSel = "$parentTag.$parentClass"
                if (selectsUniquely(doc, parentSel, parent)) {
                    val combined = "$parentSel $selfToken"
                    if (selectsUniquely(doc, combined, element)) return combined
                }
            }
            parent = parent.parent()
            hops++
        }

        // 4. Fallback: parent > tag or tag:nth-of-type(n).
        val directParent = element.parent()
        if (directParent != null && directParent.tagName().lowercase(Locale.ROOT) !in setOf("#root", "html")) {
            val sameTagSiblings = directParent.children().filter { it.tagName().equals(tag, ignoreCase = true) }
            val nthIndex = sameTagSiblings.indexOf(element)
            if (nthIndex >= 0 && sameTagSiblings.size > 1) {
                val nthSel = "$selfToken:nth-of-type(${nthIndex + 1})"
                val parentId = directParent.id().trim()
                if (isValidCssIdent(parentId)) {
                    return "#$parentId > $nthSel"
                }
                return "${directParent.tagName().lowercase(Locale.ROOT)} > $nthSel"
            }
        }
        return selfToken
    }

    private fun selectsUniquely(doc: Document, selector: String, target: Element): Boolean {
        val matched = runCatching { doc.select(selector) }.getOrNull() ?: return false
        return matched.size == 1 && matched[0] === target
    }

    private fun overlapsToc(candidate: Element, tocContainer: Element?): Boolean {
        if (tocContainer == null) return false
        if (candidate === tocContainer) return true
        if (candidate.parents().any { it === tocContainer }) return true
        if (tocContainer.parents().any { it === candidate }) return true
        return false
    }

    private fun isInsideBoilerplate(element: Element): Boolean {
        val ignoredTags = setOf("nav", "footer", "header", "aside")
        fun isBoilerplateNode(el: Element): Boolean {
            if (el.tagName().lowercase(Locale.ROOT) in ignoredTags) return true
            if (el.id().lowercase(Locale.ROOT) in BOILERPLATE_IDS) return true
            if (el.classNames().any { it.lowercase(Locale.ROOT) in BOILERPLATE_CLASSES }) return true
            return false
        }
        if (isBoilerplateNode(element)) return true
        return element.parents().any { isBoilerplateNode(it) }
    }

    private fun cloneWithoutNoise(element: Element): Element {
        val copy = element.clone()
        copy.select(BOILERPLATE_REMOVE_SELECTORS)
            .filter { it !== copy && it.parent() != null }
            .forEach { it.remove() }
        return copy
    }

    private fun buildHostOriginUrl(rawUrl: String, parsedUrl: HttpUrl?): String {
        if (parsedUrl == null) {
            return SourceNetworkUtils.getBaseUrl(rawUrl) ?: rawUrl
        }
        val defaultPort = HttpUrl.defaultPort(parsedUrl.scheme)
        return if (parsedUrl.port == defaultPort) {
            "${parsedUrl.scheme}://${parsedUrl.host}"
        } else {
            "${parsedUrl.scheme}://${parsedUrl.host}:${parsedUrl.port}"
        }
    }

    private fun resolveBaseHref(rawUrl: String, parsedUrl: HttpUrl?, doc: Document): String {
        val baseHref = doc.selectFirst("base[href]")?.attr("href")?.trim().orEmpty()
        if (baseHref.isEmpty()) return rawUrl
        return parsedUrl?.resolve(baseHref)?.toString()
            ?: SourceNetworkUtils.getAbsoluteURL(rawUrl, baseHref)
    }

    private fun resolveUrl(baseUrl: String, relativeHref: String): String {
        val cleanHref = relativeHref.trim()
        if (cleanHref.isEmpty()) return ""
        val baseHttp = baseUrl.toHttpUrlOrNull()
        if (baseHttp != null) {
            baseHttp.resolve(cleanHref)?.toString()?.let { return it }
        }
        return SourceNetworkUtils.getAbsoluteURL(baseUrl, cleanHref)
    }

    private fun isValidChapterHref(href: String?): Boolean {
        val trimmed = href?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        if (trimmed == "#" || trimmed.startsWith("#")) return false
        if (trimmed.startsWith("javascript:", ignoreCase = true)) return false
        if (trimmed.startsWith("mailto:", ignoreCase = true)) return false
        if (trimmed.startsWith("tel:", ignoreCase = true)) return false
        return true
    }

    private fun isValidCssIdent(token: String): Boolean =
        token.isNotEmpty() && VALID_CSS_IDENT_REGEX.matches(token)

    private fun isMeaningfulClass(token: String): Boolean =
        isValidCssIdent(token) && token.lowercase(Locale.ROOT) !in GENERIC_UTILITY_CLASSES

    private fun buildConfidenceNote(
        tocDetection: TocDetection?,
        contentDetection: ContentDetection?,
        nextContentRule: String?,
        nextTocRule: String?,
    ): String {
        val tocPageNote = if (nextTocRule != null) "，目录翻页 $nextTocRule" else ""
        return when {
            tocDetection != null && contentDetection != null -> {
                val pct = (tocDetection.density * 100).toInt()
                val nextNote = if (nextContentRule != null) "，翻页规则 $nextContentRule" else ""
                "高置信度：已探测目录选择器 ${tocDetection.selector}（去重 ${tocDetection.allChapters.size} 章，命中 ${tocDetection.totalMatchedChapters}，密度 $pct%）$tocPageNote 与正文选择器 ${contentDetection.selector}$nextNote；可在书源管理中按需微调。"
            }

            tocDetection != null -> {
                val pct = (tocDetection.density * 100).toInt()
                "中等置信度：已探测目录选择器 ${tocDetection.selector}（去重 ${tocDetection.allChapters.size} 章，命中 ${tocDetection.totalMatchedChapters}，密度 $pct%）$tocPageNote，当前页未检测到正文容器，正文规则已填入常见候选回退选择器，建议进入章节页复核。"
            }

            contentDetection != null -> {
                val kind = if (contentDetection.matchedKnownSelector) "常见正文容器" else "高分正文区块"
                val nextNote = if (nextContentRule != null) "与翻页规则 $nextContentRule" else ""
                "中等置信度：已探测${kind} ${contentDetection.selector}$nextNote，但当前页未检测到章节目录列表，将自动尝试关联目录页或「下一章」链路。"
            }

            else -> {
                "低置信度：当前页面未识别出典型小说目录或章节正文结构，已生成基础站点书源模板，需在书源管理中手动配置目录与正文规则。"
            }
        }
    }

    private fun firstNonBlank(vararg values: String?): String {
        for (value in values) {
            val cleaned = UrlArticleExtractor.cleanInlineText(value)
            if (cleaned.isNotEmpty()) return cleaned
        }
        return ""
    }
}
