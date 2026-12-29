package io.mixread.source.web

import io.mixread.source.model.resolveRelativeUrl
import org.jsoup.parser.Parser

/**
 * Lightweight HTML-to-paragraph formatter for web-source intros and chapter bodies.
 * Replaces Legado's heavy `HtmlFormatter` + `commons-text` with pure regex + Jsoup entity decoding.
 */
object HtmlContentFormatter {
    private const val PARAGRAPH_INDENT = "　　"

    private val nbspRegex = Regex("(&nbsp;)+", RegexOption.IGNORE_CASE)
    private val espRegex = Regex("(&ensp;|&emsp;)", RegexOption.IGNORE_CASE)
    private val noPrintRegex = Regex("(&thinsp;|&zwnj;|&zwj;|\\u2009|\\u200C|\\u200D)", RegexOption.IGNORE_CASE)
    private val scriptStyleRegex = Regex("(?is)<(script|style)\\b[^>]*>.*?</\\1\\s*>")
    private val wrapHtmlRegex = Regex("</?(?:div|p|br|hr|h\\d|article|dd|dl)[^>]*>", RegexOption.IGNORE_CASE)
    private val commentRegex = Regex("<!--[^>]*-->")
    private val notImgHtmlRegex = Regex("</?(?!img\\b)[a-zA-Z]+(?=[ >])[^<>]*>")
    private val otherHtmlRegex = Regex("</?[a-zA-Z]+(?=[ >])[^<>]*>")
    private val imgTagRegex = Regex(
        """<img[^>]*\s(?:data-src|src)\s*=\s*['"]([^'">]+)['"][^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val indent1Regex = Regex("\\s*\\n+\\s*")
    private val indent2Regex = Regex("^[\\n\\s]+")
    private val lastRegex = Regex("[\\n\\s]+$")

    fun formatPlain(html: String?, indent: String = PARAGRAPH_INDENT): String {
        if (html.isNullOrEmpty()) return ""
        val text = html
            .replace(scriptStyleRegex, "")
            .replace(nbspRegex, " ")
            .replace(espRegex, " ")
            .replace(noPrintRegex, "")
            .replace(wrapHtmlRegex, "\n")
            .replace(commentRegex, "")
            .replace(otherHtmlRegex, "")
            .replace(indent1Regex, "\n$indent")
            .replace(indent2Regex, indent)
            .replace(lastRegex, "")
        return if ('&' in text) Parser.unescapeEntities(text, false) else text
    }

    fun formatKeepImg(html: String?, baseUrl: String? = null): String {
        if (html.isNullOrEmpty()) return ""
        val normalized = html
            .replace(scriptStyleRegex, "")
            .replace(nbspRegex, " ")
            .replace(espRegex, " ")
            .replace(noPrintRegex, "")
            .replace(wrapHtmlRegex, "\n")
            .replace(commentRegex, "")
            .replace(notImgHtmlRegex, "")
            .replace(imgTagRegex) { match ->
                val rawSrc = match.groupValues[1].trim()
                val resolved = if (baseUrl.isNullOrBlank()) rawSrc else resolveRelativeUrl(baseUrl, rawSrc)
                "\n<img src=\"$resolved\">\n"
            }
            .replace(indent1Regex, "\n$PARAGRAPH_INDENT")
            .replace(indent2Regex, PARAGRAPH_INDENT)
            .replace(lastRegex, "")
        return if ('&' in normalized) Parser.unescapeEntities(normalized, false) else normalized
    }

    fun cleanTitle(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val unescaped = if ('&' in raw) Parser.unescapeEntities(raw, false) else raw
        return unescaped
            .replace(otherHtmlRegex, "")
            .replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
