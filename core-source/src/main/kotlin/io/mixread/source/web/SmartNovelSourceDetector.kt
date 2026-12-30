package io.mixread.source.web

import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.http.SourceNetworkUtils
import io.mixread.source.http.newCallStrResponse
import io.mixread.source.model.BookInfoRule
import io.mixread.source.model.BookSource
import io.mixread.source.model.ContentRule
import io.mixread.source.model.TocRule
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.util.Locale
import kotlin.math.ln
import kotlin.math.min

data class DetectedNovelSource(
    val source: BookSource,
    val detectedTitle: String,
    val detectedTocSelector: String,
    val detectedContentSelector: String,
    val sampleChapters: List<Pair<String, String>>,
    val confidenceNote: String,
)

object SmartNovelSourceDetector {

    private const val MAX_SAMPLE_CHAPTERS = 10
    private const val DEFAULT_FALLBACK_CONTENT_RULE =
        "#content@html||#chaptercontent@html||.content@html||.read-content@html"

    private val CHAPTER_LINK_REGEX = Regex(
        """第\s*[零一二三四五六七八九十百千万两0-9]+\s*[章节回卷节]|Chapter\s*\d+""",
        RegexOption.IGNORE_CASE,
    )

    private val KNOWN_CONTENT_SELECTORS = listOf(
        "#content",
        "#chaptercontent",
        ".content",
        ".read-content",
    )

    private val NEXT_LINK_CANDIDATES = listOf(
        "下一页" to "a:contains(下一页)@href",
        "下一章" to "a:contains(下一章)@href",
        "下一节" to "a:contains(下一节)@href",
        "下一回" to "a:contains(下一回)@href",
        "Next Page" to "a:contains(Next Page)@href",
        "Next Chapter" to "a:contains(Next Chapter)@href",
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
        val tocDetection = detectToc(doc, effectiveBaseUrl)
        val contentDetection = detectContentContainer(doc, tocDetection?.container)
        val nextContentRule = detectNextContentRule(doc)

        val detectedTocSelector = tocDetection?.selector.orEmpty()
        val sampleChapters = tocDetection?.sampleChapters.orEmpty()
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
        )

        val effectiveContentRule = when {
            detectedContentSelector.isNotEmpty() -> "$detectedContentSelector@html"
            tocDetection != null -> DEFAULT_FALLBACK_CONTENT_RULE
            else -> null
        }

        val authorMetaPresent = !doc.selectFirst("meta[property=og:novel:author]")?.attr("content").isNullOrBlank()
        val bookInfoRule = BookInfoRule(
            name = "@CSS:meta[property=og:novel:book_name]@content||meta[property=og:title]@content||h1@text",
            author = if (authorMetaPresent) "@CSS:meta[property=og:novel:author]@content" else null,
        )

        val tocRule = TocRule(
            chapterList = detectedTocSelector.ifBlank { null },
            chapterName = "text",
            chapterUrl = "href",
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
        )
    }

    suspend fun fetchAndDetect(
        url: String,
        httpClient: MixReadHttpClient,
    ): DetectedNovelSource {
        val validated = UrlArticleExtractor.validateHttpUrl(url)
        val normalizedUrl = validated.toString()
        val response = httpClient.client.newCallStrResponse(retry = 1) {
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
        return detectFromHtml(finalUrl, html)
    }

    private data class TocDetection(
        val container: Element,
        val selector: String,
        val totalMatchedChapters: Int,
        val density: Double,
        val sampleChapters: List<Pair<String, String>>,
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

        val chapterPairs = ArrayList<Pair<String, String>>(MAX_SAMPLE_CHAPTERS)
        val seenUrls = LinkedHashSet<String>()

        fun collectMatching(onlyRegexMatch: Boolean) {
            for (link in selectedLinks) {
                if (chapterPairs.size >= MAX_SAMPLE_CHAPTERS) break
                val rawHref = link.attr("href").trim()
                if (!isValidChapterHref(rawHref)) continue
                val title = UrlArticleExtractor.cleanInlineText(link.text())
                if (title.isEmpty()) continue
                if (onlyRegexMatch && !CHAPTER_LINK_REGEX.containsMatchIn(title)) continue
                val resolved = resolveUrl(baseUrl, rawHref)
                if (resolved.isBlank() || !seenUrls.add(resolved)) continue
                chapterPairs.add(title to resolved)
            }
        }

        collectMatching(onlyRegexMatch = true)
        if (chapterPairs.isEmpty()) {
            collectMatching(onlyRegexMatch = false)
        }

        return TocDetection(
            container = container,
            selector = selector,
            totalMatchedChapters = bestMatchedCount,
            density = bestDensity,
            sampleChapters = chapterPairs,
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
        for ((needle, rule) in NEXT_LINK_CANDIDATES) {
            val found = links.any { link ->
                UrlArticleExtractor.cleanInlineText(link.text()).contains(needle, ignoreCase = true)
            }
            if (found) return rule
        }
        return null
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
    ): String {
        return when {
            tocDetection != null && contentDetection != null -> {
                val pct = (tocDetection.density * 100).toInt()
                val nextNote = if (nextContentRule != null) "，翻页规则 $nextContentRule" else ""
                "高置信度：已探测目录选择器 ${tocDetection.selector}（命中 ${tocDetection.totalMatchedChapters} 章，密度 $pct%）与正文选择器 ${contentDetection.selector}$nextNote；可在书源管理中按需微调。"
            }

            tocDetection != null -> {
                val pct = (tocDetection.density * 100).toInt()
                "中等置信度：已探测目录选择器 ${tocDetection.selector}（命中 ${tocDetection.totalMatchedChapters} 章，密度 $pct%），当前页未检测到正文容器，正文规则已填入常见候选回退选择器，建议进入章节页复核。"
            }

            contentDetection != null -> {
                val kind = if (contentDetection.matchedKnownSelector) "常见正文容器" else "高分正文区块"
                val nextNote = if (nextContentRule != null) "与翻页规则 $nextContentRule" else ""
                "中等置信度：已探测${kind} ${contentDetection.selector}$nextNote，但当前页未检测到章节目录列表，请改用目录页重新探测或手动补充目录选择器。"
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
