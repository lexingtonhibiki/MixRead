package io.mixread.source.classics

import io.mixread.source.model.BookSource
import io.mixread.source.model.ContentRule
import io.mixread.source.model.SearchBook
import io.mixread.source.model.SourceBook
import io.mixread.source.model.SourceChapter
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.InputStream
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Built-in zero-network catalog for the 4 preserved public-domain editions from Chinese Wikisource:
 * - 《故乡》 (1 chapter)
 * - 《三国演义》 (120 chapters)
 * - 《西游记》 (100 chapters)
 * - 《红楼梦》 (120 chapters)
 * Total: 341 bundled offline chapters read via injected [assetOpener] (no static Context coupling).
 */
class WikisourceClassics(
    private val assetOpener: (String) -> InputStream?,
    private val htmlFetcher: (suspend (url: String) -> String)? = null,
) {
    val catalog: List<Edition> by lazy {
        val stream = assetOpener(CATALOG_ASSET)
            ?: throw IllegalStateException("缺少内置公版名著目录资源: $CATALOG_ASSET")
        stream.bufferedReader(Charsets.UTF_8).use { parseCatalog(it.readText()) }
    }

    fun isCatalog(source: BookSource, url: String?): Boolean =
        source.bookSourceUrl == SOURCE_URL && url == CATALOG_URL

    fun ownsBook(source: BookSource, bookUrl: String): Boolean =
        findEdition(source, bookUrl) != null

    fun allBooks(source: BookSource = newSource()): List<SearchBook> =
        findBooks(source = source, query = "", page = 1)

    fun findBooks(
        source: BookSource = newSource(),
        query: String,
        page: Int? = 1,
        filter: ((name: String, author: String, kind: String?) -> Boolean)? = null,
        shouldBreak: ((size: Int) -> Boolean)? = null,
    ): ArrayList<SearchBook> {
        val results = ArrayList<SearchBook>()
        if (page != null && page > 1) return results
        for (edition in catalog) {
            val bookKind = edition.kind ?: DEFAULT_KIND
            if (!edition.matches(query) || filter?.invoke(edition.title, edition.author, bookKind) == false) {
                continue
            }
            results += SearchBook(
                bookUrl = edition.url,
                origin = source.bookSourceUrl,
                originName = source.bookSourceName,
                type = source.bookSourceType,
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

    fun fillBookInfo(source: BookSource, book: SourceBook): Boolean {
        val edition = findEdition(source, book.bookUrl) ?: return false
        if (book.name.isBlank()) book.name = edition.title
        if (book.author.isBlank()) book.author = edition.author
        if (book.intro.isNullOrBlank()) book.intro = edition.intro
        if (book.kind.isNullOrBlank()) book.kind = edition.kind ?: DEFAULT_KIND
        book.latestChapterTitle = edition.chapters.last().title
        book.tocUrl = edition.url
        return true
    }

    fun chapters(source: BookSource, book: SourceBook): List<SourceChapter>? =
        chapters(source = source, bookUrl = book.bookUrl, reverseToc = book.reverseToc)

    fun chapters(
        source: BookSource,
        bookUrl: String,
        reverseToc: Boolean = false,
    ): List<SourceChapter>? {
        val edition = findEdition(source, bookUrl) ?: return null
        val ordered = if (reverseToc) edition.chapters.asReversed() else edition.chapters
        return ordered.mapIndexed { index, chapter ->
            SourceChapter(
                url = chapter.url(edition.url),
                title = chapter.title,
                bookUrl = bookUrl,
                baseUrl = edition.url,
                index = index,
            )
        }
    }

    fun readOfflineChapter(bookUrl: String, chapterUrl: String): String {
        val edition = catalog.firstOrNull { it.url == bookUrl }
            ?: throw IllegalArgumentException("未找到内置名著: $bookUrl")
        val spec = edition.chapters.firstOrNull { it.url(edition.url) == chapterUrl }
            ?: throw IllegalArgumentException("未找到章节: $chapterUrl")
        val asset = spec.asset
            ?: throw IllegalStateException("章节未内置离线资源: $chapterUrl")
        return readAssetText(asset)
    }

    fun readOfflineChapterByIndex(bookUrl: String, chapterIndex: Int): String {
        val edition = catalog.firstOrNull { it.url == bookUrl }
            ?: throw IllegalArgumentException("未找到内置名著: $bookUrl")
        val spec = edition.chapters.getOrNull(chapterIndex)
            ?: throw IndexOutOfBoundsException("章节索引越界: $chapterIndex (total=${edition.chapters.size})")
        val asset = spec.asset
            ?: throw IllegalStateException("章节未内置离线资源: ${spec.title}")
        return readAssetText(asset)
    }

    suspend fun readChapter(source: BookSource, chapter: SourceChapter): String {
        val edition = findEdition(source, chapter.bookUrl)
        val spec = edition?.let { book -> book.chapters.firstOrNull { it.url(book.url) == chapter.url } }
            ?: throw IllegalArgumentException("无效的公版名著章节: ${chapter.url}")
        spec.asset?.let { asset ->
            return readAssetText(asset)
        }
        val fetcher = htmlFetcher
            ?: throw IllegalStateException("章节未离线内置且未配置网络读取器: ${chapter.url}")
        val text = parseChapterText(fetcher(chapter.url))
        return text.ifBlank {
            throw IllegalStateException("无法解析维基文库章节正文: ${chapter.url}")
        }
    }

    private fun readAssetText(asset: String): String {
        val stream = assetOpener(asset)
            ?: throw IllegalStateException("缺少离线名著章节资源: $asset")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun findEdition(source: BookSource, bookUrl: String): Edition? {
        if (source.bookSourceUrl != SOURCE_URL) return null
        return catalog.firstOrNull { it.url == bookUrl }
    }

    @Serializable
    data class Edition(
        val path: String,
        val title: String,
        val author: String,
        val aliases: List<String> = emptyList(),
        val intro: String = "",
        val revision: String = "",
        val chapters: List<Chapter> = emptyList(),
        val kind: String? = null,
    ) {
        val url: String get() = "$WIKI_BASE/$path"

        fun matches(query: String): Boolean {
            val key = query.filterNot(Char::isWhitespace)
            return key.isEmpty() || sequenceOf(title, author, path)
                .plus(aliases)
                .any { it.filterNot(Char::isWhitespace).contains(key, ignoreCase = true) }
        }
    }

    @Serializable
    data class Chapter(
        val path: String,
        val title: String,
        val asset: String? = null,
    ) {
        fun url(editionUrl: String): String =
            if (path.isEmpty()) editionUrl else "$editionUrl/$path"
    }

    companion object {
        const val SOURCE_URL = "https://zh.wikisource.org/#mixread-classics"
        const val CATALOG_URL = "https://zh.wikisource.org/#mixread-catalog"
        const val CATALOG_ASSET = "mixread/wikisource-classics.json"
        const val GUXIANG_URL = "https://zh.wikisource.org/zh-hans/故鄉"
        const val SANGUO_URL = "https://zh.wikisource.org/zh-hans/三國演義"
        const val XIYOU_URL = "https://zh.wikisource.org/zh-hans/西遊記"
        const val HONGLOU_URL = "https://zh.wikisource.org/zh-hans/紅樓夢"
        const val TOTAL_EXPECTED_CHAPTERS = 341

        private const val WIKI_BASE = "https://zh.wikisource.org/zh-hans"
        private const val DEFAULT_KIND = "古典小说,公版"
        private const val PARSER_OUTPUT = "#mw-content-text .mw-parser-output"
        private val CONTENT_SELECTOR = listOf(
            PARSER_OUTPUT,
            "$PARSER_OUTPUT section[id^=mf-section-]",
            "$PARSER_OUTPUT .prp-pages-output",
            "$PARSER_OUTPUT .prose",
        ).flatMap { parent -> listOf("p", "dl", ".poem").map { "$parent > $it" } }.joinToString(", ")

        private val NAVIGATION_LABELS = setOf("回目录", "回目錄", "上一回", "下一回")
        private val catalogJson = Json { ignoreUnknownKeys = true; isLenient = true }

        private val nbspRegex = Regex("(&nbsp;)+")
        private val espRegex = Regex("(&ensp;|&emsp;)")
        private val noPrintRegex = Regex("(&thinsp;|&zwnj;|&zwj;|\\u2009|\\u200C|\\u200D)")
        private val wrapHtmlRegex = Regex("</?(?:div|p|br|hr|h\\d|article|dd|dl)[^>]*>", RegexOption.IGNORE_CASE)
        private val commentRegex = Regex("<!--[^>]*-->")
        private val htmlTagRegex = Regex("</?[a-zA-Z]+(?=[ >])[^<>]*>")
        private val indent1Regex = Regex("\\s*\\n+\\s*")
        private val indent2Regex = Regex("^[\\n\\s]+")
        private val lastRegex = Regex("[\\n\\s]+$")
        private const val PARAGRAPH_INDENT = "　　"

        fun newSource(): BookSource = BookSource(
            bookSourceUrl = SOURCE_URL,
            bookSourceName = "维基文库 · 公版小说",
            bookSourceGroup = "内置",
            bookSourceComment = "中文维基文库公版作品。目录与正文随 MixRead 提供，可离线阅读。\n" +
                "数字整理按 CC BY-SA 许可。https://zh.wikisource.org/zh-hans/",
            bookUrlPattern = """https://zh\.wikisource\.org/zh-hans/(故鄉|三國演義|西遊記|紅樓夢)""",
            enabledCookieJar = false,
            searchUrl = CATALOG_URL,
            exploreUrl = "公版小说::$CATALOG_URL",
            ruleContent = ContentRule(content = "@css:$CONTENT_SELECTOR@html"),
        )

        fun parseCatalog(json: String): List<Edition> =
            catalogJson.decodeFromString(ListSerializer(Edition.serializer()), json)

        fun parseChapterText(body: String): String {
            val document = Jsoup.parse(body)
            document.outputSettings().prettyPrint(false)
            document.select("sup.reference, .variant-tooltip, .mw-editsection, script, style, img, noscript").remove()
            val html = document.select(CONTENT_SELECTOR)
                .filterNot(::isChapterNavigation)
                .joinToString("\n", transform = Element::outerHtml)
            return formatPlainParagraphs(html).trimEnd()
        }

        internal fun formatPlainParagraphs(html: String): String {
            if (html.isEmpty()) return ""
            val plain = html
                .replace(nbspRegex, " ")
                .replace(espRegex, " ")
                .replace(noPrintRegex, "")
                .replace(wrapHtmlRegex, "\n")
                .replace(commentRegex, "")
                .replace(htmlTagRegex, "")
                .replace(indent1Regex, "\n$PARAGRAPH_INDENT")
                .replace(indent2Regex, PARAGRAPH_INDENT)
                .replace(lastRegex, "")
            return if ('&' in plain) Parser.unescapeEntities(plain, false) else plain
        }

        private fun isChapterNavigation(paragraph: Element): Boolean =
            paragraph.normalName() == "p" &&
                paragraph.ownText().isBlank() &&
                paragraph.childrenSize() >= 2 &&
                paragraph.children().all { link -> link.normalName() == "a" && link.text() in NAVIGATION_LABELS }

        fun retryDelaySeconds(value: String?, now: ZonedDateTime = ZonedDateTime.now()): Long {
            val seconds = value?.trim()?.let { header ->
                header.toLongOrNull() ?: runCatching {
                    val date = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)
                    Duration.between(now, date).seconds
                }.getOrNull()
            }
            return (seconds ?: 60L).coerceIn(1L, Int.MAX_VALUE.toLong())
        }
    }
}
