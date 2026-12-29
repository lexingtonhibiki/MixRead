package io.mixread.source.http

import okhttp3.internal.publicsuffix.PublicSuffixDatabase
import java.net.InetAddress
import java.net.URI
import java.net.URL

/**
 * Pure-JVM URL, domain, IP, and query encoding utilities (zero Android framework deps).
 */
@Suppress("unused")
object SourceNetworkUtils {

    private val ipv4Pattern =
        Regex("^(([1-9]?\\d|1\\d\\d|2[0-4]\\d|25[0-5])\\.){3}([1-9]?\\d|1\\d\\d|2[0-4]\\d|25[0-5])$")
    private val ipv6Pattern =
        Regex("^([0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}$|^(([0-9a-fA-F]{1,4}:)*[0-9a-fA-F]{1,4})?::(([0-9a-fA-F]{1,4}:)*[0-9a-fA-F]{1,4})?$")
    private val ipTokenRegex = Regex("\\b((?:\\d{1,3}\\.){3}\\d{1,3})\\b")

    private val querySafeChars = BooleanArray(128).apply {
        for (c in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_.-~!$%&'()*+,/:;=?@[]^`{|}") {
            this[c.code] = true
        }
    }

    private val formSafeChars = BooleanArray(128).apply {
        for (c in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_.-~!*()%") {
            this[c.code] = true
        }
    }

    fun isAbsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
    }

    fun isDataUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("data:", ignoreCase = true)
    }

    fun encodedQuery(str: String): Boolean {
        var i = 0
        while (i < str.length) {
            val c = str[i]
            if (c.code >= 128 || !querySafeChars[c.code]) return false
            if (c == '%') {
                if (i + 2 >= str.length || !isHexDigit(str[i + 1]) || !isHexDigit(str[i + 2])) {
                    return false
                }
                i += 2
            }
            i++
        }
        return true
    }

    fun encodedForm(str: String): Boolean {
        var i = 0
        while (i < str.length) {
            val c = str[i]
            if (c.code >= 128 || !formSafeChars[c.code]) return false
            if (c == '%') {
                if (i + 2 >= str.length || !isHexDigit(str[i + 1]) || !isHexDigit(str[i + 2])) {
                    return false
                }
                i += 2
            }
            i++
        }
        return true
    }

    private fun isHexDigit(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    fun getAbsoluteURL(baseURL: String?, relativePath: String): String {
        val trimmed = relativePath.trim()
        if (baseURL.isNullOrEmpty()) return trimmed
        if (isAbsUrl(trimmed) || isDataUrl(trimmed)) return trimmed
        if (trimmed.startsWith("javascript", ignoreCase = true)) return ""
        val parsedBase = runCatching { URL(baseURL.substringBefore(",")) }.getOrNull()
        return getAbsoluteURL(parsedBase, trimmed)
    }

    fun getAbsoluteURL(baseURL: URL?, relativePath: String): String {
        val trimmed = relativePath.trim()
        if (baseURL == null) return trimmed
        if (isAbsUrl(trimmed) || isDataUrl(trimmed)) return trimmed
        if (trimmed.startsWith("javascript", ignoreCase = true)) return ""
        return runCatching { URL(baseURL, trimmed).toString() }.getOrDefault(trimmed)
    }

    fun getBaseUrl(url: String?): String? {
        url ?: return null
        if (isAbsUrl(url)) {
            val index = url.indexOf('/', 9)
            return if (index == -1) url else url.substring(0, index)
        }
        return null
    }

    fun getDomain(url: String): String {
        val baseUrl = getBaseUrl(url) ?: return url
        return runCatching { URI(baseUrl).host ?: baseUrl }.getOrDefault(baseUrl)
    }

    fun getSubDomain(url: String): String = getSubDomainOrNull(url) ?: getBaseUrl(url) ?: url

    fun getSubDomainOrNull(url: String): String? {
        val baseUrl = getBaseUrl(url) ?: return null
        return runCatching {
            val host = URL(baseUrl).host
            if (host.isNullOrBlank()) return null
            if (isIPAddress(host)) return host
            PublicSuffixDatabase.get().getEffectiveTldPlusOne(host) ?: host
        }.getOrNull()
    }

    fun isIPv4Address(input: String?): Boolean =
        !input.isNullOrEmpty() &&
            input[0] in '1'..'9' &&
            input.count { it == '.' } == 3 &&
            ipv4Pattern.matches(input)

    fun isIPv6Address(input: String?): Boolean =
        !input.isNullOrEmpty() && input.contains(':') && ipv6Pattern.matches(input)

    fun isIPAddress(input: String?): Boolean = isIPv4Address(input) || isIPv6Address(input)

    fun parseIpsFromString(input: String?): List<InetAddress>? {
        if (input.isNullOrBlank()) return null
        val matches = ipTokenRegex.findAll(input)
            .map { it.groupValues[1] }
            .filter { isIPv4Address(it) }
            .mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
            .toList()
        return matches.ifEmpty { null }
    }

    fun getUrlSuffix(url: String, defaultSuffix: String = "tmp"): String {
        val path = runCatching { URI(url.substringBefore(',')).path }.getOrNull() ?: url.substringBefore('?')
        val fileName = path.substringAfterLast('/')
        val dot = fileName.lastIndexOf('.')
        if (dot in 1 until fileName.lastIndex) {
            val ext = fileName.substring(dot + 1)
            if (ext.length in 1..8 && ext.all { it.isLetterOrDigit() }) return ext
        }
        return defaultSuffix
    }
}
