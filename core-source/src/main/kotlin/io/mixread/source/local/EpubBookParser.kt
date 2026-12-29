package io.mixread.source.local

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Pure JDK ZipFile + Jsoup EPUB2/EPUB3 parser with zero native libraries.
 *
 * Security hardening:
 * - Rejects Zip Slip paths (raw or percent-encoded `..`, leading `/`, drive letters, `\0`).
 * - Enforces entry count, single-entry, cumulative uncompressed byte, and compression-ratio limits
 *   while streaming bytes (never trusts spoofable `ZipEntry.size` headers).
 */
object EpubBookParser {

    data class Limits(
        val maxEntries: Int = 10_000,
        val maxSingleEntryBytes: Long = 16L * 1024 * 1024,
        val maxTotalUncompressedBytes: Long = 128L * 1024 * 1024,
        val maxCompressionRatio: Double = 200.0,
    )

    private data class ManifestItem(
        val id: String,
        val zipPath: String,
        val mediaType: String,
        val properties: Set<String>,
    )

    private data class SpineItemRef(
        val idRef: String,
        val linear: Boolean,
    )

    private data class OpfData(
        val title: String,
        val author: String,
        val description: String,
        val language: String,
        val publisher: String,
        val coverEntryPath: String?,
        val navEntryPath: String?,
        val ncxEntryPath: String?,
        val manifestById: Map<String, ManifestItem>,
        val spine: List<SpineItemRef>,
    )

    private class Budget(val limits: Limits) {
        var totalBytesRead: Long = 0L
    }

    private val BLOCK_TAGS = setOf(
        "address", "article", "aside", "blockquote", "dd", "div", "dl", "dt",
        "fieldset", "figcaption", "figure", "footer", "form", "h1", "h2", "h3",
        "h4", "h5", "h6", "header", "hgroup", "hr", "li", "main", "nav", "ol",
        "p", "pre", "section", "table", "tr", "ul",
    )
    private val SKIP_TAGS = setOf("script", "style", "noscript", "head")
    private val DRIVE_LETTER_REGEX = Regex("^[A-Za-z]:")
    private val XML_ENCODING_REGEX = Regex("""encoding\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val META_CHARSET_REGEX = Regex("""charset\s*=\s*["']?([A-Za-z0-9._-]+)""", RegexOption.IGNORE_CASE)
    private val EXTERNAL_SCHEME_REGEX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val GB_FALLBACK: Charset = runCatching { Charset.forName("GB18030") }
        .recoverCatching { Charset.forName("GBK") }
        .getOrElse { Charsets.ISO_8859_1 }

    fun parse(
        file: File,
        sha256: String = "",
        titleOverride: String? = null,
        limits: Limits = Limits(),
    ): LocalBookMeta {
        if (!file.isFile) {
            throw LocalBookException("EPUB file does not exist: ${file.absolutePath}")
        }
        val budget = Budget(limits)
        ZipFile(file, StandardCharsets.UTF_8).use { zip ->
            val entriesByPath = indexAndValidateEntries(zip, limits)
            val containerEntry = findEntry(entriesByPath, "META-INF/container.xml")
                ?: throw LocalBookException("Invalid EPUB: missing META-INF/container.xml")
            val containerXml = decodeXmlOrHtmlBytes(readEntryBounded(zip, containerEntry, budget))
            val opfRawPath = parseContainerOpfPath(containerXml)
                ?: throw LocalBookException("Invalid EPUB: container.xml missing rootfile full-path")
            val opfPath = normalizeArchiveEntryPath(opfRawPath)
            val opfEntry = findEntry(entriesByPath, opfPath)
                ?: throw LocalBookException("Invalid EPUB: OPF file not found at $opfPath")
            val opfDir = parentDir(opfEntry.name)
            val opfXml = decodeXmlOrHtmlBytes(readEntryBounded(zip, opfEntry, budget))
            val opf = parseOpf(opfXml, opfDir)

            val tocTitles = buildMap<String, String> {
                // Prefer EPUB3 nav.xhtml labels when available, then fill gaps from EPUB2 toc.ncx.
                opf.navEntryPath?.let { path ->
                    findEntry(entriesByPath, path)?.let { entry ->
                        val html = decodeXmlOrHtmlBytes(readEntryBounded(zip, entry, budget))
                        parseNavToc(html, parentDir(entry.name)).forEach { (k, v) ->
                            putIfAbsent(k, v)
                        }
                    }
                }
                opf.ncxEntryPath?.let { path ->
                    findEntry(entriesByPath, path)?.let { entry ->
                        val xml = decodeXmlOrHtmlBytes(readEntryBounded(zip, entry, budget))
                        parseNcxToc(xml, parentDir(entry.name)).forEach { (k, v) ->
                            putIfAbsent(k, v)
                        }
                    }
                }
            }

            val linearItems = opf.spine.filter { it.linear }
            val activeSpine = if (linearItems.isNotEmpty()) linearItems else opf.spine
            val chapters = ArrayList<LocalBookChapter>(activeSpine.size)
            for (ref in activeSpine) {
                val item = opf.manifestById[ref.idRef] ?: continue
                if (!isReadableContentItem(item)) continue
                if (item.zipPath == opf.navEntryPath && activeSpine.size > 1) continue
                val entry = findEntry(entriesByPath, item.zipPath) ?: continue
                val title = tocTitles[entry.name]
                    ?: tocTitles[item.zipPath]
                    ?: tocTitles.entries.firstOrNull { it.key.equals(item.zipPath, ignoreCase = true) }?.value
                    ?: "第 ${chapters.size + 1} 章"
                chapters.add(
                    LocalBookChapter(
                        index = chapters.size,
                        title = title,
                        href = entry.name,
                    )
                )
            }

            val resolvedTitle = titleOverride?.trim()?.takeIf { it.isNotEmpty() }
                ?: opf.title.ifBlank { file.nameWithoutExtension.trim().ifEmpty { "未命名电子书" } }
            val coverPath = opf.coverEntryPath?.let { findEntry(entriesByPath, it)?.name }

            return LocalBookMeta(
                sha256 = sha256,
                format = LocalBookFormat.EPUB,
                title = resolvedTitle,
                author = opf.author,
                description = opf.description,
                language = opf.language,
                publisher = opf.publisher,
                coverEntryPath = coverPath,
                charsetName = "UTF-8",
                localFilePath = file.absolutePath,
                fileSizeBytes = file.length(),
                chapters = chapters,
            )
        }
    }

    fun readChapter(
        file: File,
        chapter: LocalBookChapter,
        includeTitle: Boolean = false,
        limits: Limits = Limits(),
    ): LocalChapterContent {
        val rawHref = chapter.href?.takeIf { it.isNotBlank() }
            ?: throw LocalBookException("EPUB chapter '${chapter.title}' is missing href")
        val normalizedPath = normalizeArchiveEntryPath(rawHref)
        val budget = Budget(limits)
        ZipFile(file, StandardCharsets.UTF_8).use { zip ->
            val entriesByPath = indexAndValidateEntries(zip, limits)
            val entry = findEntry(entriesByPath, normalizedPath)
                ?: throw LocalBookException("EPUB chapter entry not found: $normalizedPath")
            val html = decodeXmlOrHtmlBytes(readEntryBounded(zip, entry, budget))
            val extracted = extractChapterTextAndImages(
                html = html,
                chapterDir = parentDir(entry.name),
                chapterTitle = chapter.title,
                includeTitle = includeTitle,
            )
            return LocalChapterContent(
                index = chapter.index,
                title = chapter.title,
                text = extracted.first,
                images = extracted.second,
            )
        }
    }

    fun readCoverBytes(file: File, coverEntryPath: String, limits: Limits = Limits()): ByteArray? {
        return readEntryBytes(file, coverEntryPath, limits)
    }

    fun readEntryBytes(file: File, entryPath: String, limits: Limits = Limits()): ByteArray? {
        val normalized = normalizeArchiveEntryPath(entryPath)
        val budget = Budget(limits)
        ZipFile(file, StandardCharsets.UTF_8).use { zip ->
            val entriesByPath = indexAndValidateEntries(zip, limits)
            val entry = findEntry(entriesByPath, normalized) ?: return null
            return readEntryBounded(zip, entry, budget)
        }
    }

    /**
     * Validates an archive member name against Zip Slip patterns and normalizes slashes.
     */
    internal fun normalizeArchiveEntryPath(rawName: String): String {
        val decoded = decodePercentRepeatedly(rawName)
        checkPathSafeAbsoluteAndControl(rawName)
        checkPathSafeAbsoluteAndControl(decoded)

        val cleaned = decoded.substringBefore('#').substringBefore('?').replace('\\', '/')
        val parts = cleaned.split('/')
        val out = ArrayList<String>(parts.size)
        for (part in parts) {
            when {
                part.isEmpty() || part == "." -> continue
                part == ".." -> throw ZipSecurityException("Zip Slip path traversal rejected: $rawName")
                else -> out.add(part)
            }
        }
        if (out.isEmpty()) {
            throw ZipSecurityException("Invalid empty archive entry path: $rawName")
        }
        return out.joinToString("/")
    }

    /**
     * Resolves a relative href (from OPF/NCX/NAV/chapter XHTML) against [baseDir] inside the zip.
     * Rejects paths that escape above the archive root. Returns null for external/data URIs.
     */
    internal fun resolveRelativeZipPath(baseDir: String, rawHref: String): String? {
        val trimmed = rawHref.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
        val decoded = decodePercentRepeatedly(trimmed)
        if (decoded.indexOf('\u0000') >= 0 || trimmed.indexOf('\u0000') >= 0) {
            throw ZipSecurityException("Null byte in EPUB href rejected: $rawHref")
        }
        // Ignore remote or inline data URIs (never zip entries).
        if (EXTERNAL_SCHEME_REGEX.containsMatchIn(decoded) && !DRIVE_LETTER_REGEX.containsMatchIn(decoded)) {
            return null
        }
        val withoutFrag = decoded.substringBefore('#').substringBefore('?').replace('\\', '/')
        if (withoutFrag.startsWith("/") || DRIVE_LETTER_REGEX.containsMatchIn(withoutFrag)) {
            throw ZipSecurityException("Absolute EPUB href rejected: $rawHref")
        }

        val stack = ArrayDeque<String>()
        if (baseDir.isNotBlank()) {
            for (seg in baseDir.replace('\\', '/').split('/')) {
                if (seg.isNotEmpty() && seg != ".") {
                    if (seg == "..") {
                        throw ZipSecurityException("Invalid base directory in EPUB: $baseDir")
                    }
                    stack.addLast(seg)
                }
            }
        }
        for (seg in withoutFrag.split('/')) {
            when {
                seg.isEmpty() || seg == "." -> continue
                seg == ".." -> {
                    if (stack.isEmpty()) {
                        throw ZipSecurityException("Zip Slip href escapes archive root: $rawHref (base=$baseDir)")
                    }
                    stack.removeLast()
                }
                else -> stack.addLast(seg)
            }
        }
        return if (stack.isEmpty()) null else stack.joinToString("/")
    }

    private fun checkPathSafeAbsoluteAndControl(value: String) {
        if (value.indexOf('\u0000') >= 0) {
            throw ZipSecurityException("Null byte in zip entry name rejected: $value")
        }
        val normalizedSlashes = value.replace('\\', '/')
        if (normalizedSlashes.startsWith("/") || DRIVE_LETTER_REGEX.containsMatchIn(normalizedSlashes)) {
            throw ZipSecurityException("Absolute zip entry path rejected: $value")
        }
        if (EXTERNAL_SCHEME_REGEX.containsMatchIn(normalizedSlashes)) {
            throw ZipSecurityException("URI scheme in zip entry path rejected: $value")
        }
    }

    private fun decodePercentRepeatedly(input: String): String {
        var current = input
        repeat(3) {
            val next = decodePercentUtf8(current)
            if (next == current) return current
            current = next
        }
        return current
    }

    private fun decodePercentUtf8(input: String): String {
        if (!input.contains('%')) return input
        return try {
            // Preserve literal '+' signs in filenames (URLDecoder turns '+' into ' ').
            URLDecoder.decode(input.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            input
        }
    }

    private fun indexAndValidateEntries(zip: ZipFile, limits: Limits): Map<String, ZipEntry> {
        val map = LinkedHashMap<String, ZipEntry>()
        val entries = zip.entries()
        var count = 0
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            count++
            if (count > limits.maxEntries) {
                throw ZipSecurityException("EPUB exceeds max entry count limit (${limits.maxEntries})")
            }
            val rawName = entry.name
            if (entry.isDirectory) {
                // Still validate directory names against Zip Slip.
                val trimmed = rawName.trimEnd('/', '\\')
                if (trimmed.isNotEmpty()) {
                    normalizeArchiveEntryPath(trimmed)
                }
                continue
            }
            val normalized = normalizeArchiveEntryPath(rawName)
            map[normalized] = entry
        }
        return map
    }

    private fun findEntry(entries: Map<String, ZipEntry>, path: String): ZipEntry? {
        return entries[path]
            ?: entries.entries.firstOrNull { it.key.equals(path, ignoreCase = true) }?.value
    }

    private fun readEntryBounded(zip: ZipFile, entry: ZipEntry, budget: Budget): ByteArray {
        val limits = budget.limits
        val remainingGlobal = limits.maxTotalUncompressedBytes - budget.totalBytesRead
        if (remainingGlobal <= 0L) {
            throw ZipSecurityException("EPUB exceeded cumulative uncompressed size limit (${limits.maxTotalUncompressedBytes} bytes)")
        }
        val entryCap = minOf(limits.maxSingleEntryBytes, remainingGlobal)
        val compressedSize = entry.compressedSize
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var readForEntry = 0L

        zip.getInputStream(entry).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                readForEntry += n
                budget.totalBytesRead += n
                if (readForEntry > entryCap) {
                    throw ZipSecurityException(
                        "EPUB entry '${entry.name}' exceeded safe uncompressed limit ($entryCap bytes)"
                    )
                }
                if (compressedSize == 0L && readForEntry > 0L) {
                    throw ZipSecurityException(
                        "EPUB entry '${entry.name}' reports zero compressed size for non-empty content"
                    )
                }
                if (compressedSize > 0L && readForEntry > 64L * 1024L) {
                    val ratio = readForEntry.toDouble() / compressedSize.toDouble()
                    if (ratio > limits.maxCompressionRatio) {
                        throw ZipSecurityException(
                            "EPUB entry '${entry.name}' exceeded compression ratio limit ($ratio > ${limits.maxCompressionRatio})"
                        )
                    }
                }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun parseContainerOpfPath(xml: String): String? {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val rootfile = findFirstByLocalName(doc, "rootfile") ?: return null
        return rootfile.attr("full-path").trim().takeIf { it.isNotEmpty() }
    }

    private fun parseOpf(xml: String, opfDir: String): OpfData {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val title = findAllByLocalName(doc, "title").firstOrNull()?.text()?.trim().orEmpty()
        val author = findAllByLocalName(doc, "creator")
            .map { it.text().trim() }
            .filter { it.isNotEmpty() }
            .joinToString(", ")
        val description = findAllByLocalName(doc, "description")
            .firstOrNull()?.text()?.let { raw -> cleanInlineText(Jsoup.parse(raw).text()) }.orEmpty()
        val language = findAllByLocalName(doc, "language").firstOrNull()?.text()?.trim().orEmpty()
        val publisher = findAllByLocalName(doc, "publisher").firstOrNull()?.text()?.trim().orEmpty()

        val manifestById = LinkedHashMap<String, ManifestItem>()
        var navEntryPath: String? = null
        var ncxEntryPath: String? = null
        var coverEntryPath: String? = null

        val manifestEl = findFirstByLocalName(doc, "manifest") ?: doc
        for (itemEl in findAllByLocalName(manifestEl, "item")) {
            val id = itemEl.attr("id").trim()
            val href = itemEl.attr("href").trim()
            if (id.isEmpty() || href.isEmpty()) continue
            val resolved = resolveRelativeZipPath(opfDir, href) ?: continue
            val mediaType = itemEl.attr("media-type").trim().lowercase(Locale.ROOT)
            val props = itemEl.attr("properties")
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .map { it.lowercase(Locale.ROOT) }
                .toSet()
            val item = ManifestItem(id = id, zipPath = resolved, mediaType = mediaType, properties = props)
            manifestById[id] = item
            if ("nav" in props && navEntryPath == null) {
                navEntryPath = resolved
            }
            if (mediaType == "application/x-dtbncx+xml" && ncxEntryPath == null) {
                ncxEntryPath = resolved
            }
            if ("cover-image" in props && coverEntryPath == null) {
                coverEntryPath = resolved
            }
        }

        // EPUB 2 cover fallback via <meta name="cover" content="cover-id">.
        if (coverEntryPath == null) {
            for (metaEl in findAllByLocalName(doc, "meta")) {
                if (metaEl.attr("name").equals("cover", ignoreCase = true)) {
                    val coverId = metaEl.attr("content").trim()
                    val coverItem = manifestById[coverId]
                    if (coverItem != null && coverItem.mediaType.startsWith("image/")) {
                        coverEntryPath = coverItem.zipPath
                        break
                    }
                }
            }
        }
        // Heuristic cover fallback when manifest item id is literally "cover" / "cover-image".
        if (coverEntryPath == null) {
            coverEntryPath = manifestById.values.firstOrNull {
                it.mediaType.startsWith("image/") &&
                    (it.id.equals("cover", ignoreCase = true) || it.id.equals("cover-image", ignoreCase = true))
            }?.zipPath
        }

        val spineEl = findFirstByLocalName(doc, "spine")
        val spineTocId = spineEl?.attr("toc")?.trim().orEmpty()
        if (spineTocId.isNotEmpty()) {
            manifestById[spineTocId]?.let { ncxEntryPath = it.zipPath }
        }
        val spine = if (spineEl != null) {
            findAllByLocalName(spineEl, "itemref").mapNotNull { el ->
                val idRef = el.attr("idref").trim()
                if (idRef.isEmpty()) return@mapNotNull null
                val linear = !el.attr("linear").equals("no", ignoreCase = true)
                SpineItemRef(idRef = idRef, linear = linear)
            }
        } else {
            emptyList()
        }

        return OpfData(
            title = title,
            author = author,
            description = description,
            language = language,
            publisher = publisher,
            coverEntryPath = coverEntryPath,
            navEntryPath = navEntryPath,
            ncxEntryPath = ncxEntryPath,
            manifestById = manifestById,
            spine = spine,
        )
    }

    private fun parseNavToc(html: String, navDir: String): Map<String, String> {
        val doc = Jsoup.parse(html, "", Parser.htmlParser())
        val navs = doc.select("nav")
        val tocNav = navs.firstOrNull { el ->
            el.attr("epub:type").split(Regex("\\s+")).any { it.equals("toc", ignoreCase = true) } ||
                el.attr("type").equals("toc", ignoreCase = true) ||
                el.attr("role").equals("doc-toc", ignoreCase = true)
        } ?: navs.firstOrNull() ?: return emptyMap()

        val result = LinkedHashMap<String, Pair<String, Boolean>>()
        for (anchor in tocNav.select("a[href]")) {
            val href = anchor.attr("href").trim()
            val label = cleanInlineText(anchor.text())
            if (href.isEmpty() || label.isEmpty()) continue
            val resolved = resolveRelativeZipPath(navDir, href) ?: continue
            val hasFragment = href.contains('#')
            val existing = result[resolved]
            if (existing == null || (existing.second && !hasFragment)) {
                result[resolved] = label to hasFragment
            }
        }
        return result.mapValues { it.value.first }
    }

    private fun parseNcxToc(xml: String, ncxDir: String): Map<String, String> {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val result = LinkedHashMap<String, String>()
        for (navPoint in findAllByLocalName(doc, "navPoint")) {
            val navLabel = childByLocalName(navPoint, "navLabel") ?: continue
            val textEl = findFirstByLocalName(navLabel, "text") ?: continue
            val contentEl = childByLocalName(navPoint, "content") ?: continue
            val label = cleanInlineText(textEl.text())
            val src = contentEl.attr("src").trim()
            if (label.isEmpty() || src.isEmpty()) continue
            val resolved = resolveRelativeZipPath(ncxDir, src) ?: continue
            result.putIfAbsent(resolved, label)
        }
        return result
    }

    private fun isReadableContentItem(item: ManifestItem): Boolean {
        val mt = item.mediaType
        if (mt == "application/xhtml+xml" || mt == "text/html" || mt == "application/html+xml") {
            return true
        }
        val lowerPath = item.zipPath.lowercase(Locale.ROOT)
        return lowerPath.endsWith(".xhtml") || lowerPath.endsWith(".html") || lowerPath.endsWith(".htm")
    }

    internal fun extractChapterTextAndImages(
        html: String,
        chapterDir: String,
        chapterTitle: String,
        includeTitle: Boolean,
    ): Pair<String, List<LocalChapterImage>> {
        val doc = Jsoup.parse(html, "", Parser.htmlParser())
        val body = doc.body()
        body.select(SKIP_TAGS.joinToString(",")).remove()

        val paragraphs = ArrayList<String>()
        val images = ArrayList<LocalChapterImage>()
        val current = StringBuilder()

        fun flushParagraph() {
            val line = cleanParagraphText(current.toString())
            current.setLength(0)
            if (line.isNotEmpty()) {
                paragraphs.add(line)
            }
        }

        fun walk(node: Node) {
            when (node) {
                is TextNode -> {
                    current.append(node.wholeText)
                }
                is Element -> {
                    val tag = node.normalName()
                    if (tag in SKIP_TAGS) return
                    when (tag) {
                        "br" -> flushParagraph()
                        "img" -> {
                            val src = node.attr("src").trim()
                            if (src.isNotEmpty()) {
                                resolveRelativeZipPath(chapterDir, src)?.let { zipPath ->
                                    images.add(
                                        LocalChapterImage(
                                            src = src,
                                            resolvedZipPath = zipPath,
                                            alt = cleanInlineText(node.attr("alt")),
                                            paragraphIndex = paragraphs.size,
                                        )
                                    )
                                }
                            }
                        }
                        "image" -> {
                            val src = node.attr("xlink:href").trim().ifEmpty { node.attr("href").trim() }
                            if (src.isNotEmpty()) {
                                resolveRelativeZipPath(chapterDir, src)?.let { zipPath ->
                                    images.add(
                                        LocalChapterImage(
                                            src = src,
                                            resolvedZipPath = zipPath,
                                            alt = "",
                                            paragraphIndex = paragraphs.size,
                                        )
                                    )
                                }
                            }
                        }
                        else -> {
                            val isBlock = tag in BLOCK_TAGS
                            if (isBlock) flushParagraph()
                            for (child in node.childNodes()) {
                                walk(child)
                            }
                            if (isBlock) flushParagraph()
                        }
                    }
                }
            }
        }

        for (child in body.childNodes()) {
            walk(child)
        }
        flushParagraph()

        if (!includeTitle && paragraphs.size > 1) {
            val normalizedChapterTitle = cleanInlineText(chapterTitle)
            if (normalizedChapterTitle.isNotEmpty() && paragraphs.first() == normalizedChapterTitle) {
                paragraphs.removeAt(0)
            }
        }

        return paragraphs.joinToString("\n") to images
    }

    private fun findAllByLocalName(root: Element, localName: String): List<Element> {
        val result = ArrayList<Element>()
        val target = localName.lowercase(Locale.ROOT)
        for (el in root.allElements) {
            if (localTagName(el.tagName()) == target) {
                result.add(el)
            }
        }
        return result
    }

    private fun findFirstByLocalName(root: Element, localName: String): Element? {
        val target = localName.lowercase(Locale.ROOT)
        for (el in root.allElements) {
            if (localTagName(el.tagName()) == target) {
                return el
            }
        }
        return null
    }

    private fun childByLocalName(parent: Element, localName: String): Element? {
        val target = localName.lowercase(Locale.ROOT)
        return parent.children().firstOrNull { localTagName(it.tagName()) == target }
    }

    private fun localTagName(rawTag: String): String {
        val colon = rawTag.lastIndexOf(':')
        return (if (colon >= 0) rawTag.substring(colon + 1) else rawTag).lowercase(Locale.ROOT)
    }

    private fun parentDir(path: String): String {
        val slash = path.lastIndexOf('/')
        return if (slash >= 0) path.substring(0, slash) else ""
    }

    private fun decodeXmlOrHtmlBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xEF &&
            (bytes[1].toInt() and 0xFF) == 0xBB &&
            (bytes[2].toInt() and 0xFF) == 0xBF
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            if (b0 == 0xFE && b1 == 0xFF) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }

        val probeLen = minOf(bytes.size, 1024)
        val asciiHeader = String(bytes, 0, probeLen, Charsets.ISO_8859_1)
        val declaredName = XML_ENCODING_REGEX.find(asciiHeader)?.groupValues?.get(1)
            ?: META_CHARSET_REGEX.find(asciiHeader)?.groupValues?.get(1)
        if (!declaredName.isNullOrBlank()) {
            val declaredCharset = runCatching { Charset.forName(declaredName.trim()) }.getOrNull()
            if (declaredCharset != null) {
                return String(bytes, declaredCharset)
            }
        }

        val utf8Ok = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: Exception) {
            false
        }
        return if (utf8Ok) String(bytes, Charsets.UTF_8) else String(bytes, GB_FALLBACK)
    }

    private fun cleanInlineText(raw: String): String {
        return raw.replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun cleanParagraphText(raw: String): String {
        return raw.replace('\u00A0', ' ')
            .replace(Regex("[ \\t\\r\\n]+"), " ")
            .trim()
    }
}
