package io.mixread.source.web

import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.http.newCallStrResponse
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.IOException
import java.util.Locale
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class ExtractedWebArticle(
    val url: String,
    val title: String,
    val author: String,
    val siteName: String,
    val content: String,
    val isWeChatOfficial: Boolean,
)

object UrlArticleExtractor {

    private const val WECHAT_HOST = "mp.weixin.qq.com"

    internal const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    internal const val ACCEPT_HTML =
        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
    internal const val ACCEPT_LANGUAGE =
        "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7"

    private val IGNORED_TAGS = setOf(
        "script", "style", "noscript", "iframe", "svg", "canvas",
        "form", "button", "input", "select", "textarea", "template",
    )

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "main", "blockquote", "pre",
        "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "dd", "dt",
        "figcaption", "address", "details", "summary",
    )

    private val GENERIC_NOISE_SELECTORS = listOf(
        "script", "style", "noscript", "iframe", "svg", "canvas",
        "form", "button", "input", "select", "textarea", "template",
        "nav", "footer", "header", "aside",
        ".sidebar", "#sidebar",
        ".comment", ".comments", "#comment", "#comments",
        ".ad", ".ads", ".advertisement", ".advert",
        ".share", ".social-share", ".related-posts", ".breadcrumb", ".breadcrumbs",
        "[role=navigation]", "[role=banner]", "[role=complementary]", "[role=contentinfo]",
        "[aria-hidden=true]",
    ).joinToString(", ")

    private val WECHAT_NOISE_SELECTORS = listOf(
        "script", "style", "noscript", "iframe", "svg", "canvas",
        "form", "button", "input", "select", "textarea", "template",
        ".qr_code_pc", ".qr_code_pc_outer", "#js_pc_qr_code",
        ".reward_area", ".reward_qrcode_area", "#js_reward_area",
        ".rich_media_tool", ".wx_follow_context", ".mp_profile_iframe_wrp",
        ".js_mp_profile_card", ".original_area_primary",
    ).joinToString(", ")

    private val WECHAT_PROMO_ATTR_REGEX = Regex(
        """(?i)(^|[-_\s])(qrcode|qr[-_]?code|wx[-_]?qr|follow[-_]?card|promo[-_]?box|footer[-_]?promo|reward[-_]?box|read[-_]?more[-_]?card)($|[-_\s])""",
    )

    private val WECHAT_PROMO_LINE_PATTERNS = listOf(
        Regex("""(长按|扫描|扫码|识别).{0,12}二维码"""),
        Regex("""^(点击|戳).{0,10}(阅读原文|下方|上方|名片|关注)"""),
        Regex("""^(欢迎|扫码|长按|点击).{0,10}关注.{0,20}(公众号|我们|获取)"""),
        Regex("""^(点赞|点个?在看|在看|转发|分享|收藏|星标).{0,14}(点赞|在看|转发|分享|收藏|支持|一下)"""),
        Regex("""^(往期推荐|精选推荐|延伸阅读|精彩回顾|推荐阅读|相关阅读)[:：\s]*$"""),
        Regex("""^关注公众号[:：\s]"""),
        Regex("""^(商务合作|投稿联系|版权声明)[:：].{0,45}(微信|邮箱|删除)"""),
    )

    private val POSITIVE_HINT_REGEX = Regex(
        """(?i)(^|[-_\s])(article|post|entry|content|story|markdown|prose|detail|main|body|text|blog)($|[-_\s])""",
    )

    private val NEGATIVE_HINT_REGEX = Regex(
        """(?i)(^|[-_\s])(nav|menu|footer|header|sidebar|widget|comment|comments|recommend|related|share|social|meta|author-bio|breadcrumb|popup|modal|copyright|promo|banner|ad|ads|advertisement|sponsor)($|[-_\s])""",
    )

    private val DISPLAY_NONE_REGEX = Regex("""(?i)display\s*:\s*none""")
    private val ZERO_WIDTH_REGEX = Regex("""[\u200B\u200C\u200D\uFEFF]""")
    private val MULTI_SPACE_REGEX = Regex("""[ \t\r\n\u00A0]+""")
    private val LINE_SPACE_REGEX = Regex("""[ \t\u00A0\u3000]+""")
    private val CLOUDFLARE_EMAIL_REGEX = Regex("""(?i)\[email[\s\u00A0\u3000]+protected\]""")
    private val CLOUDFLARE_WRAPPED_PARENS_REGEX = Regex(
        """(?i)[(（][\s\u00A0\u3000]*\[email[\s\u00A0\u3000]+protected\](?:[\s\u00A0\u3000]*\[email[\s\u00A0\u3000]+protected\])*[\s\u00A0\u3000]*[)）]""",
    )
    private val CLOUDFLARE_SPACE_BEFORE_PUNCT_REGEX = Regex(
        """(?i)[ \t\u00A0\u3000]+\[email[\s\u00A0\u3000]+protected\](?=[.,!?;:，。！？；：、)）\]】])""",
    )
    private val CLOUDFLARE_AFTER_OPEN_PAREN_SPACE_REGEX = Regex(
        """(?i)(?<=[(（])\[email[\s\u00A0\u3000]+protected\][ \t\u00A0\u3000]+""",
    )
    private val AUTHOR_PREFIX_REGEX = Regex(
        """(?i)^(?:(?:(?:作者|author)[\s\u00A0\u3000]*[:：]|文[\s\u00A0\u3000]*[/／|｜])[\s\u00A0\u3000]*)+""",
    )
    private val DECORATIVE_SEPARATOR_CHARS = setOf(
        '=', '-', '_', '*', '—', '─', '━', '·', '~', '#',
    )
    private val PUNCTUATION_CHARS = setOf(
        '，', '。', '！', '？', '；', '：', '、', '“', '”', '「', '」', '《', '》',
        ',', '.', '!', '?', ';', ':',
    )

    fun isWeChatOfficialUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        val host = parsed.host.lowercase(Locale.ROOT).trimEnd('.')
        return host == WECHAT_HOST || host.endsWith(".$WECHAT_HOST")
    }

    fun extractFromHtml(url: String, html: String): ExtractedWebArticle {
        val cleanUrl = url.trim()
        val parsedUrl = cleanUrl.toHttpUrlOrNull()
        val doc = Jsoup.parse(html, cleanUrl)

        val hasWeChatDom = doc.selectFirst("#js_content") != null &&
            (doc.selectFirst("#activity-name") != null || doc.selectFirst("#js_name") != null)
        val isWeChat = isWeChatOfficialUrl(cleanUrl) || hasWeChatDom

        return if (isWeChat) {
            extractWeChatArticle(cleanUrl, parsedUrl, doc)
        } else {
            extractGenericArticle(cleanUrl, parsedUrl, doc)
        }
    }

    suspend fun fetchAndExtract(
        url: String,
        httpClient: MixReadHttpClient,
    ): ExtractedWebArticle {
        val validated = validateHttpUrl(url)
        val normalizedUrl = validated.toString()
        val response = httpClient.client.newCallStrResponse(retry = 1) {
            url(validated)
            header(MixReadHttpClient.HEADER_USER_AGENT, BROWSER_USER_AGENT)
            header("Accept", ACCEPT_HTML)
            header("Accept-Language", ACCEPT_LANGUAGE)
        }
        if (!response.isSuccessful()) {
            throw IOException("网页请求失败 (HTTP ${response.code()}): $normalizedUrl")
        }
        val html = response.body().orEmpty()
        if (html.isBlank()) {
            throw IOException("网页返回内容为空: $normalizedUrl")
        }
        val finalUrl = response.url().takeIf { it.isNotBlank() } ?: normalizedUrl
        return extractFromHtml(finalUrl, html)
    }

    internal fun validateHttpUrl(rawUrl: String): HttpUrl {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "网址不能为空" }
        val parsed = trimmed.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("仅支持有效的 http/https 网址: $trimmed")
        val scheme = parsed.scheme.lowercase(Locale.ROOT)
        require(scheme == "http" || scheme == "https") {
            "仅支持 http/https 协议的网址: $trimmed"
        }
        require(parsed.host.isNotBlank()) { "网址缺少有效主机名: $trimmed" }
        return parsed
    }

    internal fun cleanInlineText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace(ZERO_WIDTH_REGEX, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    internal fun stripCloudflareEmailPlaceholder(raw: String): String {
        if (!raw.contains("protected", ignoreCase = true) || !CLOUDFLARE_EMAIL_REGEX.containsMatchIn(raw)) {
            return raw
        }
        var current = raw
        while (CLOUDFLARE_WRAPPED_PARENS_REGEX.containsMatchIn(current)) {
            current = current.replace(CLOUDFLARE_WRAPPED_PARENS_REGEX, "[email protected]")
        }
        return current
            .replace(CLOUDFLARE_SPACE_BEFORE_PUNCT_REGEX, "")
            .replace(CLOUDFLARE_AFTER_OPEN_PAREN_SPACE_REGEX, "")
            .replace(CLOUDFLARE_EMAIL_REGEX, "")
            .replace(LINE_SPACE_REGEX, " ")
            .trim()
    }

    internal fun isDecorativeSeparatorLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 5) return false
        var hasSeparator = false
        for (ch in trimmed) {
            when {
                ch in DECORATIVE_SEPARATOR_CHARS -> hasSeparator = true
                ch.isWhitespace() || ch == '\u00A0' -> Unit
                else -> return false
            }
        }
        return hasSeparator
    }

    internal fun cleanAuthor(raw: String?): String {
        val normalized = stripCloudflareEmailPlaceholder(cleanInlineText(raw))
        if (normalized.isEmpty()) return ""
        return normalized.replace(AUTHOR_PREFIX_REGEX, "").trim()
    }

    internal fun scoreProseBlock(el: Element, depthOverride: Int? = null): Double {
        val text = cleanInlineText(el.text())
        val textLen = text.length
        if (textLen < 20) return Double.NEGATIVE_INFINITY

        val linkTextLen = el.select("a").sumOf { cleanInlineText(it.text()).length }
        val linkDensity = (linkTextLen.toDouble() / textLen.toDouble()).coerceIn(0.0, 1.0)
        val nonLinkLen = (textLen - linkTextLen).coerceAtLeast(0)
        if (nonLinkLen < 15) return Double.NEGATIVE_INFINITY

        var punctCount = 0
        for (ch in text) {
            if (ch in PUNCTUATION_CHARS) punctCount++
        }
        val punctDensity = (punctCount.toDouble() / textLen.toDouble()).coerceAtMost(0.15)
        val paragraphCount = el.select("p").count { cleanInlineText(it.text()).length >= 15 }

        val lengthScore = min(nonLinkLen, 4000) * 0.1 + sqrt(nonLinkLen.toDouble()) * 2.5
        val punctuationScore = min(punctCount, 160) * 3.0 + punctDensity * 260.0
        val paragraphScore = min(paragraphCount, 24) * 6.0

        val tag = el.tagName().lowercase(Locale.ROOT)
        val tagBonus = when (tag) {
            "article" -> 45.0
            "main" -> 30.0
            "section" -> 6.0
            else -> 0.0
        }
        val tagMultiplier = when (tag) {
            "article" -> 1.25
            "main" -> 1.15
            else -> 1.0
        }

        val idAndClass = "${el.id()} ${el.className()}"
        var hintBonus = 0.0
        if (POSITIVE_HINT_REGEX.containsMatchIn(idAndClass)) hintBonus += 25.0
        if (NEGATIVE_HINT_REGEX.containsMatchIn(idAndClass)) hintBonus -= 60.0

        var rawScore = (lengthScore + punctuationScore + paragraphScore + tagBonus + hintBonus) * tagMultiplier

        // Discourage outer layout wrappers that enclose an explicit <article> or <main>.
        if (tag != "article" && tag != "main" && el.selectFirst("article, main") != null) {
            rawScore *= 0.70
        }

        // Strongly penalize link-heavy menus, sidebars, and related-post lists.
        val linkFactor = if (linkDensity > 0.5) {
            (1.0 - linkDensity).pow(2.0) * 0.35
        } else {
            (1.0 - linkDensity).pow(1.5)
        }
        rawScore *= linkFactor

        // Mild preference for more specific (deeper) wrappers when text is otherwise identical.
        val depth = (depthOverride ?: el.parents().size).coerceAtMost(20)
        return rawScore + depth * 0.4
    }

    private fun extractWeChatArticle(
        url: String,
        parsedUrl: HttpUrl?,
        doc: Document,
    ): ExtractedWebArticle {
        val title = firstNonBlank(
            doc.selectFirst("#activity-name")?.text(),
            doc.selectFirst("meta[property=og:title]")?.attr("content"),
            doc.selectFirst("meta[name=twitter:title]")?.attr("content"),
            doc.selectFirst("h1.rich_media_title")?.text(),
            doc.selectFirst("h1")?.text(),
            doc.title(),
        ).ifBlank { parsedUrl?.host ?: "微信公众号文章" }

        val author = firstCleanAuthor(
            doc.selectFirst("#js_name")?.text(),
            doc.selectFirst(".rich_media_meta_nickname")?.text(),
            doc.selectFirst("#meta_content .rich_media_meta_text")?.text(),
            doc.selectFirst("meta[name=author]")?.attr("content"),
            doc.selectFirst("meta[property=og:article:author]")?.attr("content"),
        )

        val siteName = firstNonBlank(
            doc.selectFirst("meta[property=og:site_name]")?.attr("content"),
        ).ifBlank { "微信公众号" }

        val jsContent = doc.selectFirst("#js_content")
        val content = if (jsContent != null) {
            val working = jsContent.clone()
            stripWeChatNoise(working)
            extractCleanParagraphs(working, stripWeChatPromos = true)
        } else {
            extractGenericBodyContent(doc)
        }

        return ExtractedWebArticle(
            url = url,
            title = title,
            author = author,
            siteName = siteName,
            content = content,
            isWeChatOfficial = true,
        )
    }

    private fun extractGenericArticle(
        url: String,
        parsedUrl: HttpUrl?,
        doc: Document,
    ): ExtractedWebArticle {
        // Extract metadata before stripping <header>.
        val siteName = firstNonBlank(
            doc.selectFirst("meta[property=og:site_name]")?.attr("content"),
            doc.selectFirst("meta[name=application-name]")?.attr("content"),
            parsedUrl?.host?.removePrefix("www."),
        )

        val title = firstNonBlank(
            doc.selectFirst("meta[property=og:title]")?.attr("content"),
            doc.selectFirst("meta[name=twitter:title]")?.attr("content"),
            doc.selectFirst("article h1")?.text(),
            doc.selectFirst("main h1")?.text(),
            doc.selectFirst("h1")?.text(),
            doc.title(),
        ).ifBlank { siteName.ifBlank { "网页文章" } }

        val author = firstCleanAuthor(
            doc.selectFirst("meta[name=author]")?.attr("content"),
            doc.selectFirst("meta[property=article:author]")?.attr("content"),
            doc.selectFirst("[rel=author]")?.text(),
            doc.selectFirst("[itemprop=author]")?.text(),
            doc.selectFirst(".author, .byline, .post-author, .article-author")
                ?.text()
                ?.takeIf { cleanInlineText(it).length <= 60 },
        )

        val content = extractGenericBodyContent(doc)

        return ExtractedWebArticle(
            url = url,
            title = title,
            author = author,
            siteName = siteName,
            content = content,
            isWeChatOfficial = false,
        )
    }

    private fun extractGenericBodyContent(doc: Document): String {
        val working = doc.clone()
        working.select(GENERIC_NOISE_SELECTORS).remove()

        val candidates = working.select("article, main, div, section")
        var bestElement: Element? = null
        var bestScore = Double.NEGATIVE_INFINITY

        for (candidate in candidates) {
            val score = scoreProseBlock(candidate)
            if (score > bestScore) {
                bestScore = score
                bestElement = candidate
            }
        }

        val chosen = bestElement?.let { tightenSingleWrapper(it) } ?: working.body()
        val extracted = chosen?.let { extractCleanParagraphs(it, stripWeChatPromos = false) }.orEmpty()
        if (extracted.isNotBlank()) return extracted
        return working.body()?.let { extractCleanParagraphs(it, stripWeChatPromos = false) }.orEmpty()
    }

    /**
     * If a winning generic wrapper simply encloses one child block containing >= 95% of its text,
     * descend to the tighter child so stray sibling chrome is excluded.
     */
    private fun tightenSingleWrapper(element: Element): Element {
        var current = element
        while (current.tagName().lowercase(Locale.ROOT) in setOf("div", "section")) {
            val parentLen = cleanInlineText(current.text()).length
            if (parentLen == 0) break
            val dominantChild = current.children().firstOrNull { child ->
                val childTag = child.tagName().lowercase(Locale.ROOT)
                childTag in setOf("article", "main", "div", "section") &&
                    cleanInlineText(child.text()).length >= (parentLen * 0.95).toInt()
            } ?: break
            current = dominantChild
        }
        return current
    }

    private fun stripWeChatNoise(root: Element) {
        root.select(WECHAT_NOISE_SELECTORS)
            .filter { it !== root }
            .forEach { it.remove() }
        val toRemove = ArrayList<Element>()
        for (el in root.allElements) {
            if (el === root) continue
            val attrs = "${el.id()} ${el.className()}"
            if (attrs.isNotBlank() && WECHAT_PROMO_ATTR_REGEX.containsMatchIn(attrs)) {
                toRemove.add(el)
            }
        }
        toRemove.forEach { if (it.parent() != null) it.remove() }
    }

    private fun extractCleanParagraphs(
        root: Element,
        stripWeChatPromos: Boolean,
    ): String {
        val sb = StringBuilder()

        fun ensureNewline() {
            val len = sb.length
            if (len > 0 && sb[len - 1] != '\n') {
                sb.append('\n')
            }
        }

        fun walk(node: Node, isRoot: Boolean, inPre: Boolean) {
            when (node) {
                is TextNode -> {
                    val cleaned = if (inPre) {
                        node.wholeText
                            .replace("\r\n", "\n")
                            .replace('\r', '\n')
                            .replace(ZERO_WIDTH_REGEX, "")
                    } else {
                        node.wholeText
                            .replace(ZERO_WIDTH_REGEX, "")
                            .replace('\u00A0', ' ')
                            .replace(MULTI_SPACE_REGEX, " ")
                    }
                    if (cleaned.isNotEmpty()) {
                        sb.append(cleaned)
                    }
                }

                is Element -> {
                    val tag = node.tagName().lowercase(Locale.ROOT)
                    if (tag in IGNORED_TAGS) return
                    // Do not skip root on visibility:hidden because WeChat hides #js_content before JS init.
                    if (!isRoot && isHiddenDescendant(node)) return
                    if (tag == "br") {
                        sb.append('\n')
                        return
                    }
                    if (tag == "hr") {
                        ensureNewline()
                        return
                    }
                    val isBlock = !isRoot && tag in BLOCK_TAGS
                    if (isBlock) ensureNewline()
                    val childInPre = inPre || tag == "pre"
                    for (child in node.childNodes()) {
                        walk(child, isRoot = false, inPre = childInPre)
                    }
                    if (isBlock) ensureNewline()
                }
            }
        }

        walk(root, isRoot = true, inPre = false)

        val lines = sb.toString()
            .split('\n')
            .map { line ->
                cleanParagraphLine(line)
            }
            .filter { it.isNotEmpty() && !isDecorativeSeparatorLine(it) }

        val finalLines = if (stripWeChatPromos) {
            val filtered = lines.filterNot { isWeChatPromoLine(it) }
            if (filtered.isNotEmpty()) filtered else lines
        } else {
            lines
        }

        return finalLines.joinToString("\n\n")
    }

    private fun cleanParagraphLine(line: String): String {
        val normalized = line.replace(LINE_SPACE_REGEX, " ").trim()
        if (normalized.isEmpty()) return ""
        return stripCloudflareEmailPlaceholder(normalized)
    }

    private fun isHiddenDescendant(element: Element): Boolean {
        if (element.hasAttr("hidden")) return true
        val style = element.attr("style")
        if (style.isNotBlank() && DISPLAY_NONE_REGEX.containsMatchIn(style)) return true
        return false
    }

    private fun isWeChatPromoLine(line: String): Boolean {
        if (line.length > 80) return false
        return WECHAT_PROMO_LINE_PATTERNS.any { it.containsMatchIn(line) }
    }

    private fun firstNonBlank(vararg values: String?): String {
        for (value in values) {
            val cleaned = cleanInlineText(value)
            if (cleaned.isNotEmpty()) return cleaned
        }
        return ""
    }

    private fun firstCleanAuthor(vararg values: String?): String {
        for (value in values) {
            val cleaned = cleanAuthor(value)
            if (cleaned.isNotEmpty()) return cleaned
        }
        return ""
    }
}
