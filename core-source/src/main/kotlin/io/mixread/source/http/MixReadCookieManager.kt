package io.mixread.source.http

import okhttp3.Cookie
import okhttp3.Request
import okhttp3.Response

/**
 * CookieJar request/response adapter operating purely through [CookieStoreGateway].
 */
@Suppress("unused")
object MixReadCookieManager {

    const val COOKIE_JAR_HEADER = "CookieJar-Header"

    fun mergeCookies(vararg cookies: String?): String? {
        val merged = mergeCookiesToMap(*cookies)
        return CookieStore.mapToCookie(merged)
    }

    fun mergeCookiesToMap(vararg cookies: String?): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        for (ck in cookies) {
            if (!ck.isNullOrBlank()) {
                map.putAll(CookieStore.cookieToMap(ck))
            }
        }
        return map
    }

    fun loadRequest(request: Request, store: CookieStoreGateway = CookieStore): Request {
        val url = request.url.toString()
        val storedCookie = store.getCookie(url)
        val requestCookie = request.header("Cookie")
        val merged = mergeCookies(storedCookie, requestCookie)
        return if (!merged.isNullOrEmpty()) {
            request.newBuilder().header("Cookie", merged).build()
        } else {
            request
        }
    }

    fun saveResponse(response: Response, store: CookieStoreGateway = CookieStore) {
        val cookies = Cookie.parseAll(response.request.url, response.headers)
        if (cookies.isEmpty()) return
        val url = response.request.url.toString()
        val persistent = cookies.filter { it.persistent }
        val session = cookies.filter { !it.persistent }
        if (persistent.isNotEmpty()) {
            val map = store.cookieToMap(store.getCookie(url))
            for (c in persistent) {
                if (c.value.isNotEmpty() && c.expiresAt > System.currentTimeMillis()) {
                    map[c.name] = c.value
                } else {
                    map.remove(c.name)
                }
            }
            store.setCookie(url, store.mapToCookie(map))
        }
        if (session.isNotEmpty()) {
            val map = store.cookieToMap(store.getSessionCookie(url))
            for (c in session) {
                if (c.value.isNotEmpty()) {
                    map[c.name] = c.value
                } else {
                    map.remove(c.name)
                }
            }
            store.setSessionCookie(url, store.mapToCookie(map))
        }
    }

    fun List<Cookie>.toCookieHeader(): String = buildString {
        this@toCookieHeader.forEachIndexed { index, cookie ->
            if (index > 0) append("; ")
            append(cookie.name).append('=').append(cookie.value)
        }
    }
}
