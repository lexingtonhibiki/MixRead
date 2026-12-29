package io.mixread.source.rule

import androidx.annotation.Keep
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Rule variable bag contract compatible with Legado books, chapters, and ad-hoc rule contexts.
 */
@Keep
interface RuleDataInterface {
    val variableMap: HashMap<String, String>

    fun putVariable(key: String, value: String?): Boolean {
        val existed = variableMap.containsKey(key)
        return when {
            value == null -> {
                variableMap.remove(key)
                putBigVariable(key, null)
                existed
            }
            value.length < 10_000 -> {
                putBigVariable(key, null)
                variableMap[key] = value
                true
            }
            else -> {
                variableMap.remove(key)
                putBigVariable(key, value)
                existed
            }
        }
    }

    fun putBigVariable(key: String, value: String?)

    fun getVariable(key: String): String =
        variableMap[key] ?: getBigVariable(key) ?: ""

    fun getBigVariable(key: String): String?
}

/**
 * Lightweight source contract decoupled from Room/model concrete classes.
 * [io.mixread.source.model.BookSource] can implement this directly or pass an adapter.
 */
@Keep
interface RuleSource {
    fun getKey(): String
    fun getTag(): String
    fun getSourceType(): Int = 0
    val enabledCookieJar: Boolean? get() = false
    val concurrentRate: String? get() = null
    val jsLib: String? get() = null
    val header: String? get() = null
    val loginUrl: String? get() = null

    fun getHeaderMap(defaultUserAgent: String, hasLoginHeader: Boolean = true): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        header?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            val parsed = SourceJson.parseStringMap(raw)
            if (parsed != null) {
                map.putAll(parsed)
            }
        }
        if (map.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            map["User-Agent"] = defaultUserAgent
        }
        return map
    }

    fun get(key: String): String = SourceCache.get("source_${getKey()}_$key").orEmpty()

    fun put(key: String, value: String): String {
        SourceCache.put("source_${getKey()}_$key", value)
        return value
    }
}

@Keep
interface RuleBook : RuleDataInterface {
    val name: String
    val author: String get() = ""
    val bookUrl: String get() = ""
    val tocUrl: String get() = ""
}

@Keep
interface RuleChapter : RuleDataInterface {
    val title: String
    val url: String get() = ""
    val index: Int get() = 0
}

/**
 * Optional lightweight WebView hook. By default no WebView is wired, keeping :core-source
 * free of forced Android WebView / BackstageWebView overhead.
 */
interface WebViewBridge {
    suspend fun evalWebView(
        url: String?,
        html: String?,
        javaScript: String?,
        headerMap: Map<String, String>?,
        tag: String?,
        sourceRegex: String? = null,
        overrideUrlRegex: String? = null,
        delayTime: Long = 0L,
        timeoutMs: Long = 15_000L,
        resultJson: String? = null,
        isRule: Boolean = false
    ): String?
}

object SourceRuntimeHooks {
    @Volatile
    var webViewBridge: WebViewBridge? = null

    @Volatile
    var cacheDir: File? = null

    @Volatile
    var defaultUserAgent: String = io.mixread.source.http.MixReadHttpClient.DEFAULT_USER_AGENT

    @Volatile
    var defaultThreadCount: Int = 4

    @Volatile
    var logger: (tag: String?, message: String) -> Unit = { _, _ -> }

    @Volatile
    var toastHandler: ((message: String, long: Boolean) -> Unit)? = null
}

/**
 * Thread-safe in-memory TTL cache bound as `cache` inside book-source JS scopes.
 */
@Keep
@Suppress("unused")
object SourceCache {
    private data class Entry(val value: Any, val expiresAtMs: Long)

    private val memory = ConcurrentHashMap<String, Any>()
    private val store = ConcurrentHashMap<String, Entry>()
    private val ttfCache = ConcurrentHashMap<String, QueryTTF>()

    fun put(key: String, value: String, saveTimeSeconds: Int = 0) {
        val expires = if (saveTimeSeconds > 0) {
            System.currentTimeMillis() + saveTimeSeconds * 1000L
        } else {
            Long.MAX_VALUE
        }
        store[key] = Entry(value, expires)
    }

    fun get(key: String): String? {
        val entry = store[key] ?: return null
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            store.remove(key)
            return null
        }
        return entry.value as? String
    }

    fun getByteArray(key: String): ByteArray? {
        val entry = store[key] ?: return null
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            store.remove(key)
            return null
        }
        return entry.value as? ByteArray
    }

    fun put(key: String, value: ByteArray, saveTimeSeconds: Int = 0) {
        val expires = if (saveTimeSeconds > 0) {
            System.currentTimeMillis() + saveTimeSeconds * 1000L
        } else {
            Long.MAX_VALUE
        }
        store[key] = Entry(value, expires)
    }

    fun delete(key: String) {
        store.remove(key)
    }

    fun putMemory(key: String, value: Any) {
        memory[key] = value
    }

    fun getFromMemory(key: String): Any? = memory[key]

    fun deleteMemory(key: String) {
        memory.remove(key)
    }

    fun putQueryTTF(key: String, ttf: QueryTTF) {
        if (ttfCache.size >= 16) {
            val first = ttfCache.keys.firstOrNull()
            if (first != null) ttfCache.remove(first)
        }
        ttfCache[key] = ttf
    }

    fun getQueryTTF(key: String): QueryTTF? = ttfCache[key]

    fun clear() {
        memory.clear()
        store.clear()
        ttfCache.clear()
    }
}

/**
 * Simple per-source concurrent rate limiter supporting Legado `"count/ms"` and `"ms"` formats.
 */
class ConcurrentRateLimiter(private val source: RuleSource?) {

    private data class Record(
        val lastStartMs: AtomicLong = AtomicLong(0L),
        val inFlight: AtomicInteger = AtomicInteger(0)
    )

    private val spec: Pair<Int, Long>? = parseRate(source?.concurrentRate)

    private fun parseRate(raw: String?): Pair<Int, Long>? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "0") return null
        return if (trimmed.contains('/')) {
            val count = trimmed.substringBefore('/').toIntOrNull()?.coerceAtLeast(1) ?: return null
            val interval = trimmed.substringAfter('/').toLongOrNull()?.coerceAtLeast(0L) ?: return null
            count to interval
        } else {
            val interval = trimmed.toLongOrNull()?.takeIf { it > 0L } ?: return null
            1 to interval
        }
    }

    suspend fun <T> withLimit(block: suspend () -> T): T {
        val key = source?.getKey()
        val (limit, intervalMs) = spec ?: return block()
        if (key.isNullOrEmpty() || intervalMs <= 0L) return block()

        val record = records.getOrPut(key) { Record() }
        while (true) {
            val now = System.currentTimeMillis()
            val last = record.lastStartMs.get()
            val elapsed = now - last
            val waitMs = if (record.inFlight.get() >= limit) {
                25L
            } else if (elapsed < intervalMs) {
                intervalMs - elapsed
            } else {
                if (record.lastStartMs.compareAndSet(last, now)) {
                    record.inFlight.incrementAndGet()
                    break
                }
                10L
            }
            delay(waitMs.coerceAtMost(2000L))
        }
        return try {
            block()
        } finally {
            record.inFlight.decrementAndGet()
        }
    }

    fun <T> withLimitBlocking(block: () -> T): T {
        val key = source?.getKey()
        val (limit, intervalMs) = spec ?: return block()
        if (key.isNullOrEmpty() || intervalMs <= 0L) return block()

        val record = records.getOrPut(key) { Record() }
        while (true) {
            val now = System.currentTimeMillis()
            val last = record.lastStartMs.get()
            val elapsed = now - last
            val waitMs = if (record.inFlight.get() >= limit) {
                25L
            } else if (elapsed < intervalMs) {
                intervalMs - elapsed
            } else {
                if (record.lastStartMs.compareAndSet(last, now)) {
                    record.inFlight.incrementAndGet()
                    break
                }
                10L
            }
            Thread.sleep(waitMs.coerceAtMost(2000L))
        }
        return try {
            block()
        } finally {
            record.inFlight.decrementAndGet()
        }
    }

    companion object {
        private val records = ConcurrentHashMap<String, Record>()
    }
}
