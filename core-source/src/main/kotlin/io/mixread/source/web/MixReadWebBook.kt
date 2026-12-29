package io.mixread.source.web

import io.mixread.source.classics.WikisourceClassics
import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.http.SourceNetworkUtils
import io.mixread.source.http.StrResponse
import io.mixread.source.model.BookListRule
import io.mixread.source.model.BookSource
import io.mixread.source.model.ExploreKind
import io.mixread.source.model.PurifyRule
import io.mixread.source.model.SearchBook
import io.mixread.source.model.SourceBook
import io.mixread.source.model.SourceChapter
import io.mixread.source.purify.ContentPurifier
import io.mixread.source.rule.AnalyzeRule
import io.mixread.source.rule.AnalyzeUrl
import io.mixread.source.rule.RuleData
import io.mixread.source.rule.SourceJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.LinkedHashSet
import kotlin.coroutines.coroutineContext

/**
 * Streaming event emitted by [MixReadWebBook.searchBooksFlow].
 */
sealed class SourceSearchEvent {
    abstract val source: BookSource
    abstract val elapsedMs: Long

    data class Results(
        override val source: BookSource,
        val books: List<SearchBook>,
        override val elapsedMs: Long,
    ) : SourceSearchEvent()

    data class Failure(
        override val source: BookSource,
        val error: Throwable,
        override val elapsedMs: Long,
    ) : SourceSearchEvent()
}

/**
 * Decoupled, Room-free, Koin-free book-source execution engine for MixRead v2.
 *
 * Bridges:
 * - [io.mixread.source.rule] (`AnalyzeUrl`, `AnalyzeRule`, Rhino + hutool)
 * - [io.mixread.source.http] (`MixReadHttpClient`)
 * - [WikisourceClassics] (zero-network offline path for the 4 bundled classics)
 * - [ContentPurifier] (optional literal / safe-regex purification)
 */
class MixReadWebBook(
    private val httpClient: MixReadHttpClient = MixReadHttpClient.default,
    private val classics: WikisourceClassics? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultSearchConcurrency: Int = DEFAULT_SEARCH_CONCURRENCY,
    private val defaultSourceTimeoutMs: Long = DEFAULT_SOURCE_TIMEOUT_MS,
) {

    /**
     * Multi-source concurrent streaming search with bounded concurrency, per-source timeout,
     * and structured cancellation (cancelling collection cancels all in-flight HTTP calls).
     */
    fun searchBooksFlow(
        sources: List<BookSource>,
        key: String,
        page: Int = 1,
        concurrency: Int = defaultSearchConcurrency,
        perSourceTimeoutMs: Long = defaultSourceTimeoutMs,
        sortByPriority: Boolean = true,
        filter: ((name: String, author: String, kind: String?) -> Boolean)? = null,
    ): Flow<SourceSearchEvent> = channelFlow {
        val trimmedKey = key.trim()
        if (trimmedKey.isEmpty() || sources.isEmpty()) return@channelFlow

        val eligible = sources
            .filter { it.enabled && (!it.searchUrl.isNullOrBlank() || classics?.let { c -> it.bookSourceUrl == WikisourceClassics.SOURCE_URL } == true) }
            .let { list ->
                if (sortByPriority) {
                    list.sortedWith(compareBy<BookSource> { it.customOrder }.thenBy { it.respondTime })
                } else {
                    list
                }
            }
        if (eligible.isEmpty()) return@channelFlow

        val semaphore = Semaphore(concurrency.coerceIn(1, 64))
        for (source in eligible) {
            launch(ioDispatcher) {
                semaphore.withPermit {
                    val startNs = System.nanoTime()
                    try {
                        val books = withTimeout(perSourceTimeoutMs.coerceAtLeast(500L)) {
                            searchBooks(
                                source = source,
                                key = trimmedKey,
                                page = page,
                                filter = filter,
                            )
                        }
                        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                        send(SourceSearchEvent.Results(source, books, elapsedMs))
                    } catch (e: TimeoutCancellationException) {
                        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                        send(SourceSearchEvent.Failure(source, e, elapsedMs))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                        send(SourceSearchEvent.Failure(source, e, elapsedMs))
                    }
                }
            }
        }
    }

    /**
     * Convenience multi-source concurrent search returning aggregated results sorted by source order
     * and response speed. Individual source timeouts/errors do not fail the batch.
     */
    suspend fun searchBooksMulti(
        sources: List<BookSource>,
        key: String,
        page: Int = 1,
        concurrency: Int = defaultSearchConcurrency,
        perSourceTimeoutMs: Long = defaultSourceTimeoutMs,
        filter: ((name: String, author: String, kind: String?) -> Boolean)? = null,
    ): List<SearchBook> {
        val collected = ArrayList<SearchBook>()
        searchBooksFlow(
            sources = sources,
            key = key,
            page = page,
            concurrency = concurrency,
            perSourceTimeoutMs = perSourceTimeoutMs,
            filter = filter,
        ).collect { event ->
            if (event is SourceSearchEvent.Results) {
                collected.addAll(event.books)
            }
        }
        return collected
    }

    /**
     * Searches a single [BookSource]. Routes the built-in Wikisource classics source offline.
     */
    suspend fun searchBooks(
        source: BookSource,
        key: String,
        page: Int? = 1,
        filter: ((name: String, author: String, kind: String?) -> Boolean)? = null,
        shouldBreak: ((size: Int) -> Boolean)? = null,
    ): List<SearchBook> {
        val trimmedKey = key.trim()
        if (source.bookSourceUrl == WikisourceClassics.SOURCE_URL) {
            return classics?.findBooks(source, trimmedKey, page, filter, shouldBreak).orEmpty()
        }
        val searchUrl = source.searchUrl?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("书源未配置 searchUrl: ${source.bookSourceName}")

        val startNs = System.nanoTime()
        return withContext(ioDispatcher) {
            val ruleData = RuleData()
            val analyzeUrl = AnalyzeUrl(
                mUrl = searchUrl,
                key = trimmedKey,
                page = page,
                baseUrl = source.bookSourceUrl,
                source = source,
                ruleData = ruleData,
                coroutineContext = coroutineContext,
                httpClient = httpClient,
            )
            var res = analyzeUrl.getStrResponseAwait()
            res = applyLoginCheckJsIfNeeded(source, analyzeUrl, res)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            analyzeBookList(
                source = source,
                ruleData = ruleData,
                baseUrl = res.url,
                body = res.body,
                isSearch = true,
                isRedirect = isRedirected(res),
                respondTimeMs = elapsedMs,
                filter = filter,
                shouldBreak = shouldBreak,
            )
        }
    }

    /**
     * Fetches explore/discovery books for a given category [exploreUrl].
     */
    suspend fun exploreBooks(
        source: BookSource,
        exploreUrl: String,
        page: Int? = 1,
        filter: ((name: String, author: String, kind: String?) -> Boolean)? = null,
        shouldBreak: ((size: Int) -> Boolean)? = null,
    ): List<SearchBook> {
        val cleanUrl = exploreUrl.substringAfter("::").trim()
        if (classics?.isCatalog(source, cleanUrl) == true ||
            source.bookSourceUrl == WikisourceClassics.SOURCE_URL
        ) {
            return classics?.findBooks(source, query = "", page = page, filter = filter, shouldBreak = shouldBreak).orEmpty()
        }
        if (cleanUrl.isEmpty()) return emptyList()

        val startNs = System.nanoTime()
        return withContext(ioDispatcher) {
            val ruleData = RuleData()
            val analyzeUrl = AnalyzeUrl(
                mUrl = cleanUrl,
                page = page,
                baseUrl = source.bookSourceUrl,
                source = source,
                ruleData = ruleData,
                coroutineContext = coroutineContext,
                httpClient = httpClient,
            )
            var res = analyzeUrl.getStrResponseAwait()
            res = applyLoginCheckJsIfNeeded(source, analyzeUrl, res)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            analyzeBookList(
                source = source,
                ruleData = ruleData,
                baseUrl = res.url,
                body = res.body,
                isSearch = false,
                isRedirect = isRedirected(res),
                respondTimeMs = elapsedMs,
                filter = filter,
                shouldBreak = shouldBreak,
            )
        }
    }

    /**
     * Parses `source.exploreUrl` into structured categories (`title::url` lines or JSON array).
     */
    fun parseExploreKinds(source: BookSource): List<ExploreKind> {
        val raw = source.exploreUrl?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        if (raw.startsWith("[")) {
            return runCatching {
                val array = SourceJson.parseMapList(raw).orEmpty()
                array.mapNotNull { map ->
                    val title = map["title"]?.toString()?.trim().orEmpty()
                    if (title.isEmpty()) return@mapNotNull null
                    ExploreKind(
                        title = title,
                        url = map["url"]?.toString(),
                        type = map["type"]?.toString() ?: ExploreKind.TYPE_URL,
                        action = map["action"]?.toString(),
                        default = map["default"]?.toString(),
                        viewName = map["viewName"]?.toString(),
                    )
                }
            }.getOrDefault(emptyList())
        }
        return raw.lineSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .mapNotNull { line ->
                val idx = line.indexOf("::")
                if (idx <= 0) null
                else ExploreKind(
                    title = line.substring(0, idx).trim(),
                    url = line.substring(idx + 2).trim(),
                )
            }
            .toList()
    }

    /**
     * Fetches and parses book details. Routes bundled classics offline with zero network traffic.
     */
    suspend fun getBookInfo(source: BookSource, book: SourceBook): SourceBook {
        if (classics?.ownsBook(source, book.bookUrl) == true) {
            classics.fillBookInfo(source, book)
            return book
        }
        return withContext(ioDispatcher) {
            val cachedHtml = book.infoHtml
            val html = if (!cachedHtml.isNullOrBlank()) {
                cachedHtml
            } else {
                val analyzeUrl = AnalyzeUrl(
                    mUrl = book.bookUrl,
                    baseUrl = source.bookSourceUrl,
                    source = source,
                    ruleData = book,
                    coroutineContext = coroutineContext,
                    httpClient = httpClient,
                )
                var res = analyzeUrl.getStrResponseAwait()
                res = applyLoginCheckJsIfNeeded(source, analyzeUrl, res)
                res.body.orEmpty()
            }
            if (html.isBlank()) {
                throw IllegalStateException("获取书籍详情为空: ${book.bookUrl}")
            }
            book.infoHtml = html
            val rule = source.effectiveBookInfoRule()
            val analyzeRule = AnalyzeRule(book, source, isFromBookInfo = true, httpClient = httpClient)
            analyzeRule.setContent(html, book.bookUrl)
            analyzeRule.setRedirectUrl(book.bookUrl)
            analyzeRule.setCoroutineContext(coroutineContext)

            val initRule = rule.init
            if (!initRule.isNullOrBlank()) {
                val initObj = analyzeRule.getElement(initRule)
                if (initObj != null) {
                    analyzeRule.setContent(initObj, book.bookUrl)
                }
            }

            if (!rule.name.isNullOrBlank()) {
                val name = HtmlContentFormatter.cleanTitle(analyzeRule.getString(rule.name))
                if (name.isNotBlank()) book.name = name
            }
            if (!rule.author.isNullOrBlank()) {
                val author = HtmlContentFormatter.cleanTitle(analyzeRule.getString(rule.author))
                if (author.isNotBlank()) book.author = author
            }
            if (!rule.kind.isNullOrBlank()) {
                val kind = analyzeRule.getStringList(rule.kind)
                    ?.map(String::trim)
                    ?.filter(String::isNotEmpty)
                    ?.joinToString(",")
                if (!kind.isNullOrBlank()) book.kind = kind
            }
            if (!rule.wordCount.isNullOrBlank()) {
                val wc = analyzeRule.getString(rule.wordCount).trim()
                if (wc.isNotBlank()) book.wordCount = wc
            }
            if (!rule.lastChapter.isNullOrBlank()) {
                val latest = HtmlContentFormatter.cleanTitle(analyzeRule.getString(rule.lastChapter))
                if (latest.isNotBlank()) book.latestChapterTitle = latest
            }
            if (!rule.updateTime.isNullOrBlank()) {
                val updated = analyzeRule.getString(rule.updateTime).trim()
                if (updated.isNotBlank()) book.updateTime = updated
            }
            if (!rule.intro.isNullOrBlank()) {
                val intro = HtmlContentFormatter.formatPlain(analyzeRule.getString(rule.intro))
                if (intro.isNotBlank()) book.intro = intro
            }
            if (!rule.coverUrl.isNullOrBlank()) {
                val cover = analyzeRule.getString(rule.coverUrl, isUrl = true)
                if (cover.isNotBlank()) book.coverUrl = cover
            }
            if (!rule.canReName.isNullOrBlank()) {
                book.canReName = isRuleTrue(analyzeRule.getString(rule.canReName))
            }
            val tocUrl = if (!rule.tocUrl.isNullOrBlank()) {
                analyzeRule.getString(rule.tocUrl, isUrl = true)
            } else {
                ""
            }
            book.tocUrl = tocUrl.ifBlank { book.bookUrl }
            if (book.tocUrl == book.bookUrl) {
                book.tocHtml = html
            }
            book
        }
    }

    /**
     * Fetches and parses the table of contents (including single/multi-page `nextTocUrl`).
     * Routes bundled classics offline with zero network traffic.
     */
    suspend fun getChapterList(source: BookSource, book: SourceBook): List<SourceChapter> {
        classics?.chapters(source, book)?.let { return it }

        val tocRule = source.effectiveTocRule()
        if (tocRule.chapterList.isNullOrBlank()) {
            return listOf(
                SourceChapter(
                    url = book.tocUrl.ifBlank { book.bookUrl },
                    title = book.name.ifBlank { "正文" },
                    bookUrl = book.bookUrl,
                    baseUrl = book.bookUrl,
                    index = 0,
                ),
            )
        }

        return withContext(ioDispatcher) {
            val tocUrl = book.tocUrl.ifBlank { book.bookUrl }
            val (baseUrl, redirectUrl, initialBody) = if (tocUrl == book.bookUrl && !book.tocHtml.isNullOrBlank()) {
                Triple(tocUrl, tocUrl, book.tocHtml.orEmpty())
            } else {
                val analyzeUrl = AnalyzeUrl(
                    mUrl = tocUrl,
                    baseUrl = book.bookUrl,
                    source = source,
                    ruleData = book,
                    coroutineContext = coroutineContext,
                    httpClient = httpClient,
                )
                var res = analyzeUrl.getStrResponseAwait()
                res = applyLoginCheckJsIfNeeded(source, analyzeUrl, res)
                Triple(tocUrl, res.url, res.body.orEmpty())
            }
            if (initialBody.isBlank()) {
                throw IllegalStateException("获取目录为空: $tocUrl")
            }

            var reverse = false
            var listRule = tocRule.chapterList.orEmpty()
            if (listRule.startsWith('-')) {
                reverse = true
                listRule = listRule.substring(1)
            } else if (listRule.startsWith('+')) {
                listRule = listRule.substring(1)
            }

            val allChapters = ArrayList<SourceChapter>()
            val visitedUrls = LinkedHashSet<String>().apply { add(redirectUrl) }

            val firstPage = analyzeTocPage(source, book, baseUrl, redirectUrl, initialBody, listRule, runPreUpdateJs = true)
            allChapters.addAll(firstPage.first)

            when (firstPage.second.size) {
                0 -> Unit
                1 -> {
                    var nextUrl = firstPage.second[0]
                    var pages = 1
                    while (nextUrl.isNotEmpty() && visitedUrls.add(nextUrl) && pages < MAX_TOC_PAGES) {
                        coroutineContext.ensureActive()
                        pages++
                        val analyzeUrl = AnalyzeUrl(
                            mUrl = nextUrl,
                            baseUrl = redirectUrl,
                            source = source,
                            ruleData = book,
                            coroutineContext = coroutineContext,
                            httpClient = httpClient,
                        )
                        val res = analyzeUrl.getStrResponseAwait()
                        val body = res.body.orEmpty()
                        if (body.isBlank()) break
                        val parsed = analyzeTocPage(source, book, nextUrl, res.url, body, listRule, runPreUpdateJs = false)
                        allChapters.addAll(parsed.first)
                        nextUrl = parsed.second.firstOrNull().orEmpty()
                    }
                }
                else -> {
                    val urlsToFetch = firstPage.second
                        .filter { it.isNotBlank() && visitedUrls.add(it) }
                        .take(MAX_TOC_PAGES)
                    val semaphore = Semaphore(4)
                    val fetchedPages = coroutineScope {
                        urlsToFetch.map { pageUrl ->
                            async(ioDispatcher) {
                                semaphore.withPermit {
                                    val analyzeUrl = AnalyzeUrl(
                                        mUrl = pageUrl,
                                        baseUrl = redirectUrl,
                                        source = source,
                                        ruleData = book,
                                        coroutineContext = coroutineContext,
                                        httpClient = httpClient,
                                    )
                                    val res = analyzeUrl.getStrResponseAwait()
                                    val body = res.body.orEmpty()
                                    if (body.isBlank()) emptyList()
                                    else analyzeTocPage(source, book, pageUrl, res.url, body, listRule, runPreUpdateJs = false).first
                                }
                            }
                        }.awaitAll()
                    }
                    fetchedPages.forEach(allChapters::addAll)
                }
            }

            if (allChapters.isEmpty()) {
                throw IllegalStateException("目录列表为空: $tocUrl")
            }

            // Preserve Legado's dedup + reverse ordering convention.
            if (!reverse) allChapters.reverse()
            val deduped = LinkedHashMap<String, SourceChapter>(allChapters.size)
            for (chapter in allChapters) {
                val key = "${chapter.resolveUrl()}#${chapter.title}"
                deduped.putIfAbsent(key, chapter)
            }
            val result = ArrayList(deduped.values)
            if (!book.reverseToc) {
                result.reverse()
            }
            result.forEachIndexed { idx, chapter -> chapter.index = idx }
            result
        }
    }

    /**
     * Fetches and parses a chapter body (with multi-page `nextContentUrl`, `subContent`,
     * `replaceRegex`, and optional [ContentPurifier] rules).
     * Routes bundled classics offline with zero network traffic.
     */
    suspend fun getChapterContent(
        source: BookSource,
        book: SourceBook,
        chapter: SourceChapter,
        nextChapterUrl: String? = null,
        purifyRules: List<PurifyRule> = emptyList(),
        keepImages: Boolean = false,
    ): String {
        if (classics?.ownsBook(source, book.bookUrl) == true) {
            val raw = classics.readChapter(source, chapter)
            return applyPurifyIfNeeded(raw, purifyRules, book.name, source.bookSourceUrl)
        }
        val contentRule = source.effectiveContentRule()
        if (contentRule.content.isNullOrEmpty()) {
            return chapter.resolveUrl()
        }
        if (chapter.isVolume && chapter.url.startsWith(chapter.title)) {
            return chapter.tag.orEmpty()
        }

        return withContext(ioDispatcher) {
            val resolvedChapterUrl = chapter.resolveUrl()
            val (redirectUrl, initialBody) = if (chapter.url == book.bookUrl && !book.tocHtml.isNullOrBlank()) {
                resolvedChapterUrl to book.tocHtml.orEmpty()
            } else {
                val analyzeUrl = AnalyzeUrl(
                    mUrl = resolvedChapterUrl,
                    baseUrl = book.tocUrl,
                    source = source,
                    ruleData = book,
                    chapter = chapter,
                    coroutineContext = coroutineContext,
                    httpClient = httpClient,
                )
                var res = analyzeUrl.getStrResponseAwait(
                    jsStr = contentRule.webJs,
                    sourceRegex = contentRule.sourceRegex,
                )
                res = applyLoginCheckJsIfNeeded(source, analyzeUrl, res)
                res.url to res.body.orEmpty()
            }
            if (initialBody.isBlank()) {
                throw IllegalStateException("获取章节正文为空: $resolvedChapterUrl")
            }

            val builder = StringBuilder()
            val visitedUrls = LinkedHashSet<String>().apply {
                add(resolvedChapterUrl)
                add(redirectUrl)
            }
            val nextChapterResolved = nextChapterUrl?.let { SourceNetworkUtils.getAbsoluteURL(redirectUrl, it) }

            val firstPage = analyzeContentPage(
                source = source,
                book = book,
                chapter = chapter,
                baseUrl = resolvedChapterUrl,
                redirectUrl = redirectUrl,
                body = initialBody,
                nextChapterUrl = nextChapterResolved,
                keepImages = keepImages,
            )
            builder.append(firstPage.first)

            var nextUrls = firstPage.second
            var pageCount = 1
            while (nextUrls.isNotEmpty() && pageCount < MAX_CONTENT_PAGES) {
                val candidate = nextUrls.firstOrNull { url ->
                    val abs = SourceNetworkUtils.getAbsoluteURL(redirectUrl, url)
                    abs.isNotBlank() && abs != nextChapterResolved && visitedUrls.add(abs)
                } ?: break
                coroutineContext.ensureActive()
                pageCount++
                val absUrl = SourceNetworkUtils.getAbsoluteURL(redirectUrl, candidate)
                val analyzeUrl = AnalyzeUrl(
                    mUrl = absUrl,
                    baseUrl = resolvedChapterUrl,
                    source = source,
                    ruleData = book,
                    chapter = chapter,
                    coroutineContext = coroutineContext,
                    httpClient = httpClient,
                )
                val res = analyzeUrl.getStrResponseAwait(
                    jsStr = contentRule.webJs,
                    sourceRegex = contentRule.sourceRegex,
                )
                val body = res.body.orEmpty()
                if (body.isBlank()) break
                val parsed = analyzeContentPage(
                    source = source,
                    book = book,
                    chapter = chapter,
                    baseUrl = absUrl,
                    redirectUrl = res.url,
                    body = body,
                    nextChapterUrl = nextChapterResolved,
                    keepImages = keepImages,
                )
                if (parsed.first.isNotBlank()) {
                    if (builder.isNotEmpty()) builder.append('\n')
                    builder.append(parsed.first)
                }
                nextUrls = parsed.second
            }

            // Optional subContent rule.
            val rawSubRule = contentRule.subContent
            if (!rawSubRule.isNullOrBlank()) {
                val subRule = AnalyzeRule(book, source, httpClient = httpClient)
                subRule.setContent(initialBody, resolvedChapterUrl)
                subRule.setRedirectUrl(redirectUrl)
                subRule.setChapter(chapter)
                subRule.setCoroutineContext(coroutineContext)
                val subValue = subRule.getString(rawSubRule).trim()
                val subText = if (SourceNetworkUtils.isAbsUrl(subValue)) {
                    AnalyzeUrl(
                        mUrl = subValue,
                        baseUrl = resolvedChapterUrl,
                        source = source,
                        ruleData = book,
                        chapter = chapter,
                        coroutineContext = coroutineContext,
                        httpClient = httpClient,
                    ).getStrResponseAwait().body.orEmpty()
                } else {
                    subValue
                }
                if (subText.isNotBlank() && source.bookSourceType == BookSource.TYPE_TEXT) {
                    if (builder.isNotEmpty()) builder.append('\n')
                    builder.append(HtmlContentFormatter.formatPlain(subText))
                }
            }

            var contentText = builder.toString()

            // Optional in-content chapter title override.
            val titleRule = contentRule.title
            if (!titleRule.isNullOrBlank()) {
                val titleAnalyzer = AnalyzeRule(book, source, httpClient = httpClient)
                titleAnalyzer.setContent(initialBody, resolvedChapterUrl)
                titleAnalyzer.setRedirectUrl(redirectUrl)
                titleAnalyzer.setChapter(chapter)
                titleAnalyzer.setCoroutineContext(coroutineContext)
                val resolvedTitle = runCatching {
                    HtmlContentFormatter.cleanTitle(titleAnalyzer.getString(titleRule))
                }.getOrNull()
                if (!resolvedTitle.isNullOrBlank()) {
                    chapter.title = resolvedTitle
                }
            }

            // Optional source-level replaceRegex rule.
            val replaceRule = contentRule.replaceRegex
            if (!replaceRule.isNullOrEmpty()) {
                val normalized = contentText.lineSequence().joinToString("\n") { it.trim() }
                val replacer = AnalyzeRule(book, source, httpClient = httpClient)
                replacer.setContent(normalized, resolvedChapterUrl)
                replacer.setChapter(chapter)
                replacer.setCoroutineContext(coroutineContext)
                val replaced = replacer.getString(replaceRule, mContent = normalized)
                contentText = replaced.lineSequence().joinToString("\n") {
                    if (it.isBlank()) "" else "　　$it"
                }.trimEnd()
            }

            if (!chapter.isVolume && contentText.isBlank()) {
                throw IllegalStateException("章节正文为空: ${chapter.title}")
            }

            applyPurifyIfNeeded(contentText, purifyRules, book.name, source.bookSourceUrl)
        }
    }

    private fun applyPurifyIfNeeded(
        text: String,
        purifyRules: List<PurifyRule>,
        bookName: String,
        origin: String,
    ): String {
        if (purifyRules.isEmpty()) return text
        return ContentPurifier.purifyContent(text, purifyRules, bookName, origin)
    }

    private suspend fun analyzeBookList(
        source: BookSource,
        ruleData: RuleData,
        baseUrl: String,
        body: String?,
        isSearch: Boolean,
        isRedirect: Boolean,
        respondTimeMs: Long,
        filter: ((name: String, author: String, kind: String?) -> Boolean)?,
        shouldBreak: ((size: Int) -> Boolean)?,
    ): List<SearchBook> {
        if (body.isNullOrBlank()) {
            throw IllegalStateException("获取网页内容为空: $baseUrl")
        }
        val analyzeRule = AnalyzeRule(ruleData, source, httpClient = httpClient)
        analyzeRule.setContent(body, baseUrl)
        analyzeRule.setRedirectUrl(baseUrl)
        analyzeRule.setCoroutineContext(coroutineContext)

        val urlPattern = source.bookUrlPattern
        if (isSearch && !urlPattern.isNullOrBlank()) {
            val pattern = runCatching { urlPattern.toRegex() }.getOrNull()
            if (pattern != null && pattern.matches(baseUrl)) {
                val single = parseInfoAsSearchBook(source, analyzeRule, body, baseUrl, ruleData, respondTimeMs, filter)
                return if (single != null) listOf(single) else emptyList()
            }
        }

        val listRuleSpec: BookListRule = when {
            isSearch -> source.effectiveSearchRule()
            source.effectiveExploreRule().bookList.isNullOrBlank() -> source.effectiveSearchRule()
            else -> source.effectiveExploreRule()
        }
        var reverse = false
        var listRule = listRuleSpec.bookList.orEmpty()
        if (listRule.startsWith('-')) {
            reverse = true
            listRule = listRule.substring(1)
        } else if (listRule.startsWith('+')) {
            listRule = listRule.substring(1)
        }

        val elements = if (listRule.isBlank()) emptyList() else analyzeRule.getElements(listRule)
        coroutineContext.ensureActive()

        if (elements.isEmpty() && source.bookUrlPattern.isNullOrEmpty()) {
            val single = parseInfoAsSearchBook(source, analyzeRule, body, baseUrl, ruleData, respondTimeMs, filter)
            return if (single != null) listOf(single) else emptyList()
        }

        val ruleName = analyzeRule.splitSourceRule(listRuleSpec.name)
        val ruleBookUrl = analyzeRule.splitSourceRule(listRuleSpec.bookUrl)
        val ruleAuthor = analyzeRule.splitSourceRule(listRuleSpec.author)
        val ruleCoverUrl = analyzeRule.splitSourceRule(listRuleSpec.coverUrl)
        val ruleIntro = analyzeRule.splitSourceRule(listRuleSpec.intro)
        val ruleKind = analyzeRule.splitSourceRule(listRuleSpec.kind)
        val ruleLastChapter = analyzeRule.splitSourceRule(listRuleSpec.lastChapter)
        val ruleUpdateTime = analyzeRule.splitSourceRule(listRuleSpec.updateTime)
        val ruleWordCount = analyzeRule.splitSourceRule(listRuleSpec.wordCount)

        val results = ArrayList<SearchBook>(elements.size)
        for (item in elements) {
            coroutineContext.ensureActive()
            analyzeRule.setContent(item, baseUrl)
            val name = HtmlContentFormatter.cleanTitle(analyzeRule.getString(ruleName))
            if (name.isEmpty()) continue
            val author = HtmlContentFormatter.cleanTitle(analyzeRule.getString(ruleAuthor))
            val kind = analyzeRule.getStringList(ruleKind)
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                ?.joinToString(",")
                ?.ifEmpty { null }
            if (filter?.invoke(name, author, kind) == false) continue

            val rawBookUrl = analyzeRule.getString(ruleBookUrl, isUrl = true)
            val resolvedBookUrl = if (rawBookUrl.isBlank()) {
                if (isRedirect) baseUrl else continue
            } else {
                rawBookUrl
            }
            val coverUrl = if (ruleCoverUrl.isEmpty()) null else analyzeRule.getString(ruleCoverUrl, isUrl = true).ifBlank { null }
            val intro = if (ruleIntro.isEmpty()) null else HtmlContentFormatter.formatPlain(analyzeRule.getString(ruleIntro)).ifBlank { null }
            val latest = if (ruleLastChapter.isEmpty()) null else HtmlContentFormatter.cleanTitle(analyzeRule.getString(ruleLastChapter)).ifBlank { null }
            val updateTime = if (ruleUpdateTime.isEmpty()) null else analyzeRule.getString(ruleUpdateTime).trim().ifBlank { null }
            val wordCount = if (ruleWordCount.isEmpty()) null else analyzeRule.getString(ruleWordCount).trim().ifBlank { null }
            val serializedVar = ruleData.variableMap.takeIf { it.isNotEmpty() }?.let(SourceJson::toJson)

            results += SearchBook(
                bookUrl = resolvedBookUrl,
                origin = source.bookSourceUrl,
                originName = source.bookSourceName,
                type = source.bookSourceType,
                name = name,
                author = author,
                kind = kind,
                intro = intro,
                coverUrl = coverUrl,
                latestChapterTitle = latest,
                updateTime = updateTime,
                wordCount = wordCount,
                tocUrl = resolvedBookUrl,
                originOrder = source.customOrder,
                respondTimeMs = respondTimeMs,
                variable = serializedVar,
            )
            if (shouldBreak?.invoke(results.size) == true) break
        }
        if (reverse) results.reverse()
        return results
    }

    private fun parseInfoAsSearchBook(
        source: BookSource,
        analyzeRule: AnalyzeRule,
        body: String,
        baseUrl: String,
        ruleData: RuleData,
        respondTimeMs: Long,
        filter: ((name: String, author: String, kind: String?) -> Boolean)?,
    ): SearchBook? {
        val info = source.effectiveBookInfoRule()
        if (!info.init.isNullOrBlank()) {
            val initEl = analyzeRule.getElement(info.init)
            if (initEl != null) analyzeRule.setContent(initEl, baseUrl)
        }
        val name = HtmlContentFormatter.cleanTitle(analyzeRule.getString(info.name))
        if (name.isEmpty()) return null
        val author = HtmlContentFormatter.cleanTitle(analyzeRule.getString(info.author))
        val kind = analyzeRule.getStringList(info.kind)
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?.joinToString(",")
            ?.ifEmpty { null }
        if (filter?.invoke(name, author, kind) == false) return null
        val coverUrl = if (info.coverUrl.isNullOrBlank()) null else analyzeRule.getString(info.coverUrl, isUrl = true).ifBlank { null }
        val intro = if (info.intro.isNullOrBlank()) null else HtmlContentFormatter.formatPlain(analyzeRule.getString(info.intro)).ifBlank { null }
        val latest = if (info.lastChapter.isNullOrBlank()) null else HtmlContentFormatter.cleanTitle(analyzeRule.getString(info.lastChapter)).ifBlank { null }
        val tocUrl = if (info.tocUrl.isNullOrBlank()) baseUrl else analyzeRule.getString(info.tocUrl, isUrl = true).ifBlank { baseUrl }
        val serializedVar = ruleData.variableMap.takeIf { it.isNotEmpty() }?.let(SourceJson::toJson)
        return SearchBook(
            bookUrl = baseUrl,
            origin = source.bookSourceUrl,
            originName = source.bookSourceName,
            type = source.bookSourceType,
            name = name,
            author = author,
            kind = kind,
            intro = intro,
            coverUrl = coverUrl,
            latestChapterTitle = latest,
            tocUrl = tocUrl,
            originOrder = source.customOrder,
            respondTimeMs = respondTimeMs,
            variable = serializedVar,
            infoHtml = body,
        )
    }

    private suspend fun analyzeTocPage(
        source: BookSource,
        book: SourceBook,
        baseUrl: String,
        redirectUrl: String,
        body: String,
        listRule: String,
        runPreUpdateJs: Boolean,
    ): Pair<List<SourceChapter>, List<String>> {
        val tocRule = source.effectiveTocRule()
        val analyzeRule = AnalyzeRule(book, source, preUpdateJs = runPreUpdateJs, httpClient = httpClient)
        var effectiveBody: Any = body
        analyzeRule.setContent(effectiveBody, baseUrl)
        analyzeRule.setRedirectUrl(redirectUrl)
        analyzeRule.setCoroutineContext(coroutineContext)

        val preUpdateJs = tocRule.preUpdateJs
        if (runPreUpdateJs && !preUpdateJs.isNullOrBlank()) {
            val preResult = runCatching { analyzeRule.evalJS(preUpdateJs, body) }.getOrNull()
            if (preResult != null) {
                effectiveBody = preResult
                analyzeRule.setContent(effectiveBody, baseUrl)
            }
        }

        val elements = analyzeRule.getElements(listRule)
        val nameRule = analyzeRule.splitSourceRule(tocRule.chapterName)
        val urlRule = analyzeRule.splitSourceRule(tocRule.chapterUrl)
        val isVolumeRule = analyzeRule.splitSourceRule(tocRule.isVolume)
        val isVipRule = analyzeRule.splitSourceRule(tocRule.isVip)
        val isPayRule = analyzeRule.splitSourceRule(tocRule.isPay)
        val updateTimeRule = analyzeRule.splitSourceRule(tocRule.updateTime)
        val formatJs = tocRule.formatJs

        val chapters = ArrayList<SourceChapter>(elements.size)
        for (el in elements) {
            analyzeRule.setContent(el, baseUrl)
            var title = HtmlContentFormatter.cleanTitle(analyzeRule.getString(nameRule))
            if (!formatJs.isNullOrBlank()) {
                val formatted = runCatching { analyzeRule.evalJS(formatJs, title)?.toString() }.getOrNull()
                if (!formatted.isNullOrBlank()) title = formatted.trim()
            }
            if (title.isEmpty()) continue
            val isVolume = isVolumeRule.isNotEmpty() && isRuleTrue(analyzeRule.getString(isVolumeRule))
            val url = analyzeRule.getString(urlRule, isUrl = true)
            if (url.isEmpty() && !isVolume) continue
            val chapterUrl = url.ifEmpty { "$title#${chapters.size}" }
            val isVip = isVipRule.isNotEmpty() && isRuleTrue(analyzeRule.getString(isVipRule))
            val isPay = isPayRule.isNotEmpty() && isRuleTrue(analyzeRule.getString(isPayRule))
            val updateTime = if (updateTimeRule.isEmpty()) null else analyzeRule.getString(updateTimeRule).trim().ifBlank { null }
            chapters += SourceChapter(
                url = chapterUrl,
                title = title,
                bookUrl = book.bookUrl,
                baseUrl = redirectUrl,
                isVolume = isVolume,
                isVip = isVip,
                isPay = isPay,
                updateTime = updateTime,
            )
        }

        val nextUrls = if (!tocRule.nextTocUrl.isNullOrBlank()) {
            analyzeRule.setContent(effectiveBody, baseUrl)
            analyzeRule.getStringList(tocRule.nextTocUrl, isUrl = true)
                ?.filter { it.isNotBlank() && it != redirectUrl }
                .orEmpty()
        } else {
            emptyList()
        }

        return chapters to nextUrls
    }

    private suspend fun analyzeContentPage(
        source: BookSource,
        book: SourceBook,
        chapter: SourceChapter,
        baseUrl: String,
        redirectUrl: String,
        body: String,
        nextChapterUrl: String?,
        keepImages: Boolean,
    ): Pair<String, List<String>> {
        val contentRule = source.effectiveContentRule()
        val analyzeRule = AnalyzeRule(book, source, httpClient = httpClient)
        analyzeRule.setContent(body, baseUrl)
        analyzeRule.setRedirectUrl(redirectUrl)
        analyzeRule.setNextChapterUrl(nextChapterUrl)
        analyzeRule.setChapter(chapter)
        analyzeRule.setCoroutineContext(coroutineContext)

        val rawContent = analyzeRule.getString(contentRule.content, unescape = false)
        val formatted = if (source.bookSourceType == BookSource.TYPE_AUDIO || source.bookSourceType == BookSource.TYPE_VIDEO) {
            rawContent
        } else if (keepImages) {
            HtmlContentFormatter.formatKeepImg(rawContent, redirectUrl)
        } else {
            HtmlContentFormatter.formatPlain(rawContent)
        }

        val nextUrls = if (!contentRule.nextContentUrl.isNullOrBlank()) {
            analyzeRule.getStringList(contentRule.nextContentUrl, isUrl = true)
                ?.filter { it.isNotBlank() }
                .orEmpty()
        } else {
            emptyList()
        }
        return formatted to nextUrls
    }

    private suspend fun applyLoginCheckJsIfNeeded(
        source: BookSource,
        analyzeUrl: AnalyzeUrl,
        response: StrResponse,
    ): StrResponse {
        val checkJs = source.loginCheckJs
        if (checkJs.isNullOrBlank()) return response
        val evaluated = analyzeUrl.evalJS(checkJs, response)
        return evaluated as? StrResponse ?: response
    }

    private fun isRedirected(response: StrResponse): Boolean =
        response.raw.priorResponse?.isRedirect == true

    private fun isRuleTrue(value: String?): Boolean {
        val trimmed = value?.trim().orEmpty()
        return trimmed.isNotEmpty() &&
            !trimmed.equals("null", ignoreCase = true) &&
            !trimmed.equals("false", ignoreCase = true) &&
            trimmed != "0"
    }

    companion object {
        const val DEFAULT_SEARCH_CONCURRENCY = 16
        const val DEFAULT_SOURCE_TIMEOUT_MS = 12_000L
        const val MAX_TOC_PAGES = 64
        const val MAX_CONTENT_PAGES = 32
    }
}
