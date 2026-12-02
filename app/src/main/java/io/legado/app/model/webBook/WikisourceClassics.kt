package io.legado.app.model.webBook

import android.os.SystemClock
import androidx.annotation.Keep
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.http.newCallStrResponse
import io.legado.app.help.source.getBookType
import io.legado.app.utils.GSON
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.apache.commons.text.StringEscapeUtils
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import splitties.init.appCtx
import java.io.IOException
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Local catalogue for a fixed set of public-domain editions on Chinese Wikisource. */
internal object WikisourceClassics {
    const val sourceUrl = "https://zh.wikisource.org/#mixread-classics"
    const val catalogUrl = "https://zh.wikisource.org/#mixread-catalog"
    const val catalogAsset = "mixread/wikisource-classics.json"
    private const val parserOutput = "#mw-content-text .mw-parser-output"
    private val contentSelector = listOf(
        parserOutput,
        "$parserOutput section[id^=mf-section-]",
        "$parserOutput .prp-pages-output",
        "$parserOutput .prose",
    ).flatMap { parent -> listOf("p", "dl", ".poem").map { "$parent > $it" } }.joinToString(", ")
    private val navigationLabels = setOf("回目录", "回目錄", "上一回", "下一回")
    private const val wiki = "https://zh.wikisource.org/zh-hans"
    private const val kind = "古典小说,公版"
    private const val requestGapMs = 1_500L
    private val requestLock = Mutex()
    private var lastRequestElapsedMs = -requestGapMs
    private var retryAfterElapsedMs = 0L
    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val catalog by lazy {
        appCtx.assets.open(catalogAsset).bufferedReader(Charsets.UTF_8).use {
            parseCatalog(it.readText())
        }
    }

    fun newSource() = BookSource(
        bookSourceUrl = sourceUrl,
        bookSourceName = "维基文库 · 公版小说",
        bookSourceGroup = "内置",
        bookSourceComment = "中文维基文库公版作品。目录与正文随 MixRead 提供，可离线阅读。\n" +
            "数字整理按 CC BY-SA 许可。https://zh.wikisource.org/zh-hans/",
        bookUrlPattern = """https://zh\.wikisource\.org/zh-hans/(故鄉|三國演義|西遊記|紅樓夢)""",
        enabledCookieJar = false,
        searchUrl = catalogUrl,
        exploreUrl = "公版小说::$catalogUrl",
        ruleContent = ContentRule(content = "@css:$contentSelector@html"),
    )

    fun isCatalog(source: BookSource, url: String?) =
        source.bookSourceUrl == sourceUrl && url == catalogUrl

    fun ownsBook(source: BookSource, bookUrl: String) = findEdition(source, bookUrl) != null

    fun findBooks(
        source: BookSource,
        query: String,
        page: Int?,
        filter: ((name: String, author: String, kind: String?) -> Boolean)? = null,
        shouldBreak: ((size: Int) -> Boolean)? = null,
    ): ArrayList<SearchBook> {
        val results = arrayListOf<SearchBook>()
        if (page != null && page > 1) return results
        for (edition in catalog) {
            val bookKind = edition.kind ?: kind
            if (!edition.matches(query) || filter?.invoke(edition.title, edition.author, bookKind) == false) continue
            results += SearchBook(
                bookUrl = edition.url,
                origin = source.bookSourceUrl,
                originName = source.bookSourceName,
                type = source.getBookType(),
                name = edition.title,
                author = edition.author,
                kind = bookKind,
                intro = edition.intro,
                latestChapterTitle = edition.chapters.last().title,
                tocUrl = edition.url,
                originOrder = source.customOrder,
            )
            if (shouldBreak?.invoke(results.size) == true) break
        }
        return results
    }

    fun fillBookInfo(source: BookSource, book: Book): Boolean {
        val edition = findEdition(source, book.bookUrl) ?: return false
        if (book.name.isBlank()) book.name = edition.title
        if (book.author.isBlank()) book.author = edition.author
        if (book.intro.isNullOrBlank()) book.intro = edition.intro
        if (book.kind.isNullOrBlank()) book.kind = edition.kind ?: kind
        book.tocUrl = edition.url
        return true
    }

    fun chapters(source: BookSource, book: Book): List<BookChapter>? {
        val edition = findEdition(source, book.bookUrl) ?: return null
        val ordered = if (book.getReverseToc()) edition.chapters.asReversed() else edition.chapters
        return ordered.mapIndexed { index, chapter ->
            BookChapter(
                url = chapter.url(edition.url),
                title = chapter.title,
                baseUrl = edition.url,
                bookUrl = book.bookUrl,
                index = index,
            )
        }
    }

    suspend fun readChapter(source: BookSource, chapter: BookChapter): String {
        val edition = findEdition(source, chapter.bookUrl)
        val spec = edition?.let { book -> book.chapters.firstOrNull { it.url(book.url) == chapter.url } }
            ?: throw NoStackTraceException(appCtx.getString(R.string.mixread_classics_invalid_chapter))
        spec.asset?.let { asset ->
            return appCtx.assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        val text = parseChapterText(fetchChapterHtml(chapter.url))
        return text.ifBlank {
            throw NoStackTraceException(appCtx.getString(R.string.mixread_classics_unreadable))
        }
    }

    private suspend fun fetchChapterHtml(url: String): String = requestLock.withLock {
        val now = SystemClock.elapsedRealtime()
        if (now < retryAfterElapsedMs) {
            throw NoStackTraceException(appCtx.getString(R.string.mixread_classics_busy))
        }
        delay((lastRequestElapsedMs + requestGapMs - now).coerceAtLeast(0L))
        lastRequestElapsedMs = SystemClock.elapsedRealtime()
        val response = try {
            client.newCallStrResponse {
                url(url)
                header("User-Agent", "MixRead/0.5 (Android personal reading client)")
                header("Accept", "text/html")
            }
        } catch (_: IOException) {
            coroutineContext.ensureActive()
            throw NoStackTraceException(appCtx.getString(R.string.mixread_classics_network))
        }
        if (response.code() == 429 || response.code() == 503) {
            val delaySeconds = retryDelaySeconds(response.headers()["Retry-After"])
            retryAfterElapsedMs = SystemClock.elapsedRealtime() + delaySeconds * 1000
            throw NoStackTraceException(appCtx.getString(R.string.mixread_classics_busy))
        }
        if (!response.isSuccessful()) {
            throw NoStackTraceException(
                appCtx.getString(R.string.mixread_classics_unavailable, response.code())
            )
        }
        response.body.orEmpty()
    }

    internal fun parseChapterText(body: String): String {
        val document = Jsoup.parse(body)
        document.outputSettings().prettyPrint(false)
        document.select("sup.reference, .variant-tooltip, .mw-editsection, script, style, img, noscript").remove()
        val html = document.select(contentSelector)
            .filterNot(::isChapterNavigation)
            .joinToString("\n", transform = Element::outerHtml)
        return StringEscapeUtils.unescapeHtml4(HtmlFormatter.format(html)).trimEnd()
    }

    private fun isChapterNavigation(paragraph: Element): Boolean =
        paragraph.normalName() == "p" && paragraph.ownText().isBlank() && paragraph.childrenSize() >= 2 &&
            paragraph.children().all { link -> link.normalName() == "a" && link.text() in navigationLabels }

    internal fun retryDelaySeconds(value: String?, now: ZonedDateTime = ZonedDateTime.now()): Long {
        val seconds = value?.trim()?.let { header ->
            header.toLongOrNull() ?: runCatching {
                val date = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)
                Duration.between(now, date).seconds
            }.getOrNull()
        }
        return (seconds ?: 60L).coerceIn(1L, Int.MAX_VALUE.toLong())
    }

    private fun findEdition(source: BookSource, bookUrl: String): Edition? {
        if (source.bookSourceUrl != sourceUrl) return null
        return catalog.firstOrNull { it.url == bookUrl }
    }

    internal fun parseCatalog(json: String): List<Edition> =
        GSON.fromJsonArray<Edition>(json).getOrThrow()

    @Keep
    internal data class Edition(
        val path: String,
        val title: String,
        val author: String,
        val aliases: List<String>,
        val intro: String,
        val revision: String,
        val chapters: List<Chapter>,
        val kind: String? = null,
    ) {
        val url get() = "$wiki/$path"

        fun matches(query: String): Boolean {
            val key = query.filterNot(Char::isWhitespace)
            return key.isEmpty() || sequenceOf(title, author, path).plus(aliases)
                .any { it.filterNot(Char::isWhitespace).contains(key, ignoreCase = true) }
        }
    }

    @Keep
    internal data class Chapter(val path: String, val title: String, val asset: String? = null) {
        fun url(editionUrl: String) = if (path.isEmpty()) editionUrl else "$editionUrl/$path"
    }
}
