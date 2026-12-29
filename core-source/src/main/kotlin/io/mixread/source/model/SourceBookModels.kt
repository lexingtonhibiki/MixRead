package io.mixread.source.model

import io.mixread.source.rule.RuleBook
import io.mixread.source.rule.RuleChapter
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Lightweight, Room-free search result produced by [io.mixread.source.web.MixReadWebBook]
 * and [io.mixread.source.classics.WikisourceClassics].
 */
@Serializable
data class SearchBook(
    val bookUrl: String,
    val origin: String,
    val originName: String,
    val type: Int = BookSource.TYPE_TEXT,
    val name: String,
    val author: String = "",
    val kind: String? = null,
    val intro: String? = null,
    val coverUrl: String? = null,
    val latestChapterTitle: String? = null,
    val updateTime: String? = null,
    val wordCount: String? = null,
    val tocUrl: String = bookUrl,
    val originOrder: Int = 0,
    val respondTimeMs: Long = 0L,
    val variable: String? = null,
    val infoHtml: String? = null,
    val tocHtml: String? = null,
) {
    fun toSourceBook(): SourceBook = SourceBook(
        bookUrl = bookUrl,
        tocUrl = tocUrl.ifBlank { bookUrl },
        origin = origin,
        originName = originName,
        name = name,
        author = author,
        kind = kind,
        intro = intro,
        coverUrl = coverUrl,
        latestChapterTitle = latestChapterTitle,
        wordCount = wordCount,
        type = type,
        variable = variable,
        infoHtml = infoHtml,
        tocHtml = tocHtml,
    )
}

/**
 * Lightweight, Room-free book representation used across `:core-source`.
 */
@Serializable
data class SourceBook(
    override val bookUrl: String = "",
    override var tocUrl: String = bookUrl,
    val origin: String = "",
    val originName: String = "",
    override var name: String = "",
    override var author: String = "",
    var kind: String? = null,
    var intro: String? = null,
    var coverUrl: String? = null,
    var latestChapterTitle: String? = null,
    var updateTime: String? = null,
    var wordCount: String? = null,
    var type: Int = BookSource.TYPE_TEXT,
    var canReName: Boolean = false,
    var reverseToc: Boolean = false,
    var variable: String? = null,
    var infoHtml: String? = null,
    var tocHtml: String? = null,
) : RuleBook {
    @Transient
    override val variableMap: HashMap<String, String> = HashMap()

    @Transient
    private val bigVariables: HashMap<String, String> = HashMap()

    override fun putBigVariable(key: String, value: String?) {
        if (value == null) bigVariables.remove(key) else bigVariables[key] = value
    }

    override fun getBigVariable(key: String): String? = bigVariables[key]
}

/**
 * Lightweight, Room-free chapter metadata produced by TOC parsing and built-in classics.
 */
@Serializable
data class SourceChapter(
    override val url: String,
    override var title: String,
    val bookUrl: String,
    val baseUrl: String = "",
    override var index: Int = 0,
    val isVolume: Boolean = false,
    val isVip: Boolean = false,
    val isPay: Boolean = false,
    val tag: String? = null,
    val updateTime: String? = null,
) : RuleChapter {
    @Transient
    override val variableMap: HashMap<String, String> = HashMap()

    @Transient
    private val bigVariables: HashMap<String, String> = HashMap()

    override fun putBigVariable(key: String, value: String?) {
        if (value == null) bigVariables.remove(key) else bigVariables[key] = value
    }

    override fun getBigVariable(key: String): String? = bigVariables[key]

    fun resolveUrl(): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return baseUrl
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("data:", ignoreCase = true) ||
            trimmed.startsWith("javascript:", ignoreCase = true)
        ) {
            return trimmed
        }
        return resolveRelativeUrl(baseUrl.ifBlank { bookUrl }, trimmed)
    }
}

/**
 * Pure Kotlin RFC 3986 relative URL resolver suitable for JVM tests and Android alike.
 */
fun resolveRelativeUrl(baseUrl: String, relative: String): String {
    val clean = relative.trim()
    if (clean.isEmpty()) return baseUrl
    if (clean.startsWith("http://", ignoreCase = true) ||
        clean.startsWith("https://", ignoreCase = true)
    ) {
        return clean
    }
    if (baseUrl.isBlank()) return clean
    return runCatching {
        java.net.URI(baseUrl).resolve(clean).toString()
    }.getOrElse {
        runCatching { java.net.URL(java.net.URL(baseUrl), clean).toString() }.getOrDefault(clean)
    }
}

/**
 * Content/title purification rule model aligned with legacy `ReplaceRule`.
 */
@Serializable
data class PurifyRule(
    val id: Long = 0L,
    val name: String = "",
    val group: String? = null,
    val pattern: String = "",
    val replacement: String = "",
    val scope: String? = null,
    val scopeTitle: Boolean = false,
    val scopeContent: Boolean = true,
    val excludeScope: String? = null,
    val isEnabled: Boolean = true,
    val isRegex: Boolean = true,
    val timeoutMillisecond: Long = DEFAULT_TIMEOUT_MS,
    val order: Int = 0,
) {
    fun effectiveTimeoutMs(): Long =
        if (timeoutMillisecond <= 0L) DEFAULT_TIMEOUT_MS else timeoutMillisecond.coerceIn(50L, MAX_TIMEOUT_MS)

    companion object {
        const val DEFAULT_TIMEOUT_MS: Long = 3_000L
        const val MAX_TIMEOUT_MS: Long = 10_000L
    }
}
