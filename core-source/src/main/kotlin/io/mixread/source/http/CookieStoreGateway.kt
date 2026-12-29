package io.mixread.source.http

import androidx.annotation.Keep
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistence hook allowing host apps (e.g. Room) to back cookies without coupling
 * :core-source to Room or Android WebView.
 */
interface DbCookiePersistence {
    fun load(domain: String): String?
    fun save(domain: String, cookie: String)
    fun delete(domain: String)
    fun clearAll()
}

/**
 * Contract for cookie management decoupled from Room and WebView.
 */
@Keep
interface CookieStoreGateway {
    fun setCookie(url: String, cookie: String?)
    fun replaceCookie(url: String, cookie: String)
    fun getCookie(url: String): String
    fun getKey(url: String, key: String): String
    fun removeCookie(url: String)
    fun setSessionCookie(url: String, cookie: String?)
    fun getSessionCookie(url: String): String
    fun cookieToMap(cookie: String): MutableMap<String, String>
    fun mapToCookie(cookieMap: Map<String, String>?): String?
    fun clear()
}

/**
 * Thread-safe in-memory cookie store with optional DB persistence adapter.
 */
@Keep
class MemoryAndDbCookieStore(
    @Volatile var persistence: DbCookiePersistence? = null
) : CookieStoreGateway {

    private val persistentCache = ConcurrentHashMap<String, String>()
    private val sessionCache = ConcurrentHashMap<String, String>()

    override fun setCookie(url: String, cookie: String?) {
        val domain = SourceNetworkUtils.getSubDomain(url)
        val value = cookie.orEmpty()
        persistentCache[domain] = value
        runCatching { persistence?.save(domain, value) }
    }

    override fun replaceCookie(url: String, cookie: String) {
        if (url.isEmpty() || cookie.isEmpty()) return
        val oldCookie = getCookieNoSession(url)
        if (oldCookie.isEmpty()) {
            setCookie(url, cookie)
        } else {
            val map = cookieToMap(oldCookie)
            map.putAll(cookieToMap(cookie))
            setCookie(url, mapToCookie(map))
        }
    }

    internal fun getCookieNoSession(url: String): String {
        val domain = SourceNetworkUtils.getSubDomain(url)
        persistentCache[domain]?.let { return it }
        val loaded = runCatching { persistence?.load(domain) }.getOrNull().orEmpty()
        if (loaded.isNotEmpty()) {
            persistentCache[domain] = loaded
        }
        return loaded
    }

    override fun getCookie(url: String): String {
        val domain = SourceNetworkUtils.getSubDomain(url)
        val cookie = getCookieNoSession(url)
        val sessionCookie = sessionCache[domain].orEmpty()
        val cookieMap = mergeCookiesToMap(cookie, sessionCookie)
        var ck = mapToCookie(cookieMap).orEmpty()
        while (ck.length > MAX_COOKIE_HEADER_LENGTH && cookieMap.isNotEmpty()) {
            val firstKey = cookieMap.keys.first()
            cookieMap.remove(firstKey)
            ck = mapToCookie(cookieMap).orEmpty()
        }
        return ck
    }

    override fun getKey(url: String, key: String): String {
        val domain = SourceNetworkUtils.getSubDomain(url)
        val cookie = getCookieNoSession(url)
        val sessionCookie = sessionCache[domain].orEmpty()
        val cookieMap = mergeCookiesToMap(cookie, sessionCookie)
        return cookieMap[key].orEmpty()
    }

    override fun removeCookie(url: String) {
        val domain = SourceNetworkUtils.getSubDomain(url)
        persistentCache.remove(domain)
        sessionCache.remove(domain)
        runCatching { persistence?.delete(domain) }
    }

    override fun setSessionCookie(url: String, cookie: String?) {
        val domain = SourceNetworkUtils.getSubDomain(url)
        if (cookie.isNullOrEmpty()) {
            sessionCache.remove(domain)
        } else {
            sessionCache[domain] = cookie
        }
    }

    override fun getSessionCookie(url: String): String {
        val domain = SourceNetworkUtils.getSubDomain(url)
        return sessionCache[domain].orEmpty()
    }

    override fun cookieToMap(cookie: String): MutableMap<String, String> {
        val cookieMap = LinkedHashMap<String, String>()
        if (cookie.isBlank()) return cookieMap
        val pairs = cookie.split(SEMICOLON_REGEX)
        for (pair in pairs) {
            if (pair.isEmpty()) continue
            val parts = pair.split(EQUALS_REGEX, limit = 2)
            if (parts.size <= 1) continue
            val key = parts[0].trim { it <= ' ' }
            val value = parts[1].trim { it <= ' ' }
            if (key.isNotEmpty() && (value.isNotBlank() || value == "null")) {
                cookieMap[key] = value
            }
        }
        return cookieMap
    }

    override fun mapToCookie(cookieMap: Map<String, String>?): String? {
        if (cookieMap.isNullOrEmpty()) return null
        val sb = StringBuilder()
        var first = true
        for ((k, v) in cookieMap) {
            if (!first) sb.append("; ")
            sb.append(k).append('=').append(v)
            first = false
        }
        return sb.toString()
    }

    override fun clear() {
        persistentCache.clear()
        sessionCache.clear()
        runCatching { persistence?.clearAll() }
    }

    internal fun mergeCookiesToMap(vararg cookies: String?): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        for (ck in cookies) {
            if (!ck.isNullOrBlank()) {
                map.putAll(cookieToMap(ck))
            }
        }
        return map
    }

    companion object {
        private const val MAX_COOKIE_HEADER_LENGTH = 4096
        private val SEMICOLON_REGEX = Regex(";")
        private val EQUALS_REGEX = Regex("=")
    }
}

/**
 * Default process-wide cookie facade bound as `cookie` inside book-source JS scopes.
 * Host apps may attach a Room-backed [DbCookiePersistence] or replace [delegate].
 */
@Keep
@Suppress("unused")
object CookieStore : CookieStoreGateway {

    @Volatile
    var delegate: CookieStoreGateway = MemoryAndDbCookieStore()

    fun attachPersistence(persistence: DbCookiePersistence?) {
        val current = delegate
        if (current is MemoryAndDbCookieStore) {
            current.persistence = persistence
        }
    }

    override fun setCookie(url: String, cookie: String?) = delegate.setCookie(url, cookie)
    override fun replaceCookie(url: String, cookie: String) = delegate.replaceCookie(url, cookie)
    override fun getCookie(url: String): String = delegate.getCookie(url)
    override fun getKey(url: String, key: String): String = delegate.getKey(url, key)
    override fun removeCookie(url: String) = delegate.removeCookie(url)
    override fun setSessionCookie(url: String, cookie: String?) = delegate.setSessionCookie(url, cookie)
    override fun getSessionCookie(url: String): String = delegate.getSessionCookie(url)
    override fun cookieToMap(cookie: String): MutableMap<String, String> = delegate.cookieToMap(cookie)
    override fun mapToCookie(cookieMap: Map<String, String>?): String? = delegate.mapToCookie(cookieMap)
    override fun clear() = delegate.clear()
}
