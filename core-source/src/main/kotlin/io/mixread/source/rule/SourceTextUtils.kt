package io.mixread.source.rule

import org.jsoup.parser.Parser
import java.net.URI
import java.util.Base64

/**
 * Pure-JVM text, encoding, HTML formatting, and URL wrapper helpers
 * replacing commons-text, android.util.Base64, and Legado utils.
 */
@Suppress("unused")
object SourceTextUtils {

    private const val FLAG_NO_PADDING = 1
    private const val FLAG_NO_WRAP = 2
    private const val FLAG_URL_SAFE = 8

    /** Optional host-injected Traditional/Simplified Chinese converter hooks. */
    @Volatile
    var tradToSimpConverter: ((String) -> String)? = null

    @Volatile
    var simpToTradConverter: ((String) -> String)? = null

    fun unescapeHtml(input: String): String {
        if (input.indexOf('&') < 0) return input
        return Parser.unescapeEntities(input, false)
    }

    fun base64Encode(bytes: ByteArray, flags: Int = FLAG_NO_WRAP): String {
        val urlSafe = (flags and FLAG_URL_SAFE) != 0
        val noWrap = (flags and FLAG_NO_WRAP) != 0
        val noPad = (flags and FLAG_NO_PADDING) != 0
        var encoder = when {
            urlSafe -> Base64.getUrlEncoder()
            noWrap -> Base64.getEncoder()
            else -> Base64.getMimeEncoder(76, byteArrayOf('\n'.code.toByte()))
        }
        if (noPad) encoder = encoder.withoutPadding()
        return encoder.encodeToString(bytes)
    }

    fun base64Encode(str: String, flags: Int = FLAG_NO_WRAP): String =
        base64Encode(str.toByteArray(Charsets.UTF_8), flags)

    fun base64DecodeToByteArray(str: String, flags: Int = 0): ByteArray {
        val cleaned = str.replace(Regex("\\s"), "")
        return if ((flags and FLAG_URL_SAFE) != 0) {
            Base64.getUrlDecoder().decode(cleaned)
        } else {
            cleaned.base64ToByteArray()
        }
    }

    fun base64Decode(str: String, flags: Int = 0): String =
        String(base64DecodeToByteArray(str, flags), Charsets.UTF_8)

    /**
     * JS-style escape() encoding for non-UTF-8 form parameters.
     */
    fun escape(src: String): String {
        val sb = StringBuilder(src.length * 2)
        for (ch in src) {
            when {
                ch.isLetterOrDigit() || ch in "@*_+-./" -> sb.append(ch)
                ch.code < 256 -> sb.append('%').append(ch.code.toString(16).uppercase().padStart(2, '0'))
                else -> sb.append("%u").append(ch.code.toString(16).uppercase().padStart(4, '0'))
            }
        }
        return sb.toString()
    }

    fun formatHtmlKeepImg(content: String?): String {
        if (content.isNullOrBlank()) return ""
        var text = content
            .replace(Regex("(?i)<script[\\s\\S]*?</script>"), "")
            .replace(Regex("(?i)<style[\\s\\S]*?</style>"), "")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p\\s*>|</div\\s*>"), "\n")
            .replace(Regex("(?i)<p[^>]*>|<div[^>]*>"), "")
        text = unescapeHtml(text)
            .replace("&nbsp;", " ")
            .replace("\u00A0", " ")
        return text.replace(Regex("(?i)<(?!img\\b)[^>]+>"), "")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    fun toCodePointStrings(text: String): Array<String> {
        val result = ArrayList<String>(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            result.add(String(Character.toChars(cp)))
            i += Character.charCount(cp)
        }
        return result.toTypedArray()
    }

    fun chineseNumberToInt(raw: String): Int {
        val trimmed = raw.trim()
        trimmed.toIntOrNull()?.let { return it }
        val digits = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '壹' to 1, '二' to 2, '两' to 2, '贰' to 2,
            '三' to 3, '叁' to 3, '四' to 4, '肆' to 4, '五' to 5, '伍' to 5,
            '六' to 6, '陆' to 6, '七' to 7, '柒' to 7, '八' to 8, '捌' to 8, '九' to 9, '玖' to 9
        )
        val units = mapOf('十' to 10, '拾' to 10, '百' to 100, '佰' to 100, '千' to 1000, '仟' to 1000)
        var section = 0
        var number = 0
        var total = 0
        for (c in trimmed) {
            when {
                c in digits -> number = digits.getValue(c)
                c in units -> {
                    val unit = units.getValue(c)
                    section += (if (number == 0 && unit == 10) 1 else number) * unit
                    number = 0
                }
                c == '万' || c == '萬' -> {
                    section += number
                    total += (if (section == 0) 1 else section) * 10_000
                    section = 0
                    number = 0
                }
                c == '亿' || c == '億' -> {
                    section += number
                    total += (if (section == 0) 1 else section) * 100_000_000
                    section = 0
                    number = 0
                }
            }
        }
        return total + section + number
    }

    fun splitNotBlank(input: String, delimiter: String): Array<String> =
        input.split(delimiter).map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()

    fun t2s(text: String): String = tradToSimpConverter?.invoke(text) ?: text

    fun s2t(text: String): String = simpToTradConverter?.invoke(text) ?: text

    fun Throwable.shortStackTrace(): String =
        "${javaClass.simpleName}: ${message.orEmpty()}"
}

/**
 * Lightweight JS-compatible URL wrapper matching Legado `java.toURL(...)`.
 */
@Suppress("unused")
class JsURL(urlStr: String, baseUrl: String? = null) {
    private val uri: URI = if (baseUrl.isNullOrBlank()) {
        URI(urlStr)
    } else {
        URI(baseUrl).resolve(urlStr)
    }

    val protocol: String get() = uri.scheme.orEmpty()
    val host: String get() = uri.host.orEmpty()
    val port: Int get() = uri.port
    val pathname: String get() = uri.path.orEmpty()
    val search: String get() = uri.rawQuery?.let { "?$it" }.orEmpty()
    val hash: String get() = uri.fragment?.let { "#$it" }.orEmpty()
    val href: String get() = uri.toString()

    override fun toString(): String = href
}

internal fun <K, V> MutableMap<K, V>.getOrPutLimit(key: K, limit: Int, defaultValue: () -> V): V {
    val existing = this[key]
    if (existing != null) return existing
    val created = defaultValue()
    if (size >= limit && isNotEmpty()) {
        val firstKey = keys.first()
        remove(firstKey)
    }
    this[key] = created
    return created
}
