package io.mixread.source.rule

import android.webkit.JavascriptInterface
import androidx.annotation.Keep
import io.mixread.source.http.CookieStore
import io.mixread.source.http.MixReadCookieManager
import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.http.SSLHelper
import io.mixread.source.http.SourceEncodingDetect
import io.mixread.source.http.SourceNetworkUtils
import io.mixread.source.http.StrResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jsoup.Connection
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.coroutines.CoroutineContext

/**
 * Legado-compatible JS extension API exposed as `java` inside Rhino scripts.
 *
 * Intentionally decoupled from Koin, Room, libarchive, Glide, Media3, and forced
 * Android WebView. WebView calls delegate to the optional [SourceRuntimeHooks.webViewBridge].
 */
@Keep
@Suppress("unused")
interface JsExtensions : JsEncodeUtils {

    fun getSource(): RuleSource?
    fun getTag(): String?

    fun getHttpClient(): MixReadHttpClient = MixReadHttpClient.default

    private val context: CoroutineContext
        get() = RhinoRuntime.currentCoroutineContext()

    fun ajax(url: Any): String? = ajax(url, null)

    fun ajax(url: Any, callTimeout: Long?): String? {
        val urlStr = if (url is List<*>) {
            url.firstOrNull().toString()
        } else {
            url.toString()
        }
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            source = getSource(),
            callTimeout = callTimeout,
            coroutineContext = context,
            httpClient = getHttpClient()
        )
        return runCatching {
            analyzeUrl.getStrResponse().body
        }.onFailure {
            RhinoRuntime.ensureActive()
            SourceRuntimeHooks.logger(getTag(), "ajax($urlStr) error: ${it.message}")
        }.getOrElse {
            "${it.javaClass.simpleName}: ${it.message.orEmpty()}"
        }
    }

    fun ajaxAll(urlList: Array<String>): Array<StrResponse> = ajaxAll(urlList, false)

    fun ajaxAll(urlList: Array<String>, skipRateLimit: Boolean): Array<StrResponse> {
        val limit = Semaphore(SourceRuntimeHooks.defaultThreadCount.coerceIn(1, 16))
        return runBlocking(context + Dispatchers.IO) {
            urlList.map { url ->
                async {
                    limit.withPermit {
                        AnalyzeUrl(
                            url,
                            source = getSource(),
                            coroutineContext = coroutineContext,
                            httpClient = getHttpClient()
                        ).getStrResponseAwait(skipRateLimit = skipRateLimit)
                    }
                }
            }.awaitAll().toTypedArray()
        }
    }

    fun ajaxTestAll(urlList: Array<String>, timeout: Int): Array<StrResponse> =
        ajaxTestAll(urlList, timeout, false)

    fun ajaxTestAll(
        urlList: Array<String>,
        timeout: Int,
        skipRateLimit: Boolean
    ): Array<StrResponse> {
        val limit = Semaphore(SourceRuntimeHooks.defaultThreadCount.coerceIn(1, 16))
        return runBlocking(context + Dispatchers.IO) {
            urlList.map { url ->
                async {
                    limit.withPermit {
                        AnalyzeUrl(
                            url,
                            source = getSource(),
                            coroutineContext = coroutineContext,
                            callTimeout = timeout.toLong(),
                            httpClient = getHttpClient()
                        ).getStrResponseAwait(isTest = true, skipRateLimit = skipRateLimit)
                    }
                }
            }.awaitAll().toTypedArray()
        }
    }

    fun connect(urlStr: String): StrResponse = connect(urlStr, null, null)

    fun connect(urlStr: String, header: String?): StrResponse = connect(urlStr, header, null)

    fun connect(urlStr: String, header: String?, callTimeout: Long?): StrResponse {
        val headerMap = SourceJson.parseStringMap(header)
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            headerMapF = headerMap,
            source = getSource(),
            callTimeout = callTimeout,
            coroutineContext = context,
            httpClient = getHttpClient()
        )
        return runCatching {
            analyzeUrl.getStrResponse()
        }.onFailure {
            RhinoRuntime.ensureActive()
            SourceRuntimeHooks.logger(getTag(), "connect($urlStr) error: ${it.message}")
        }.getOrElse {
            StrResponse(analyzeUrl.url, "${it.javaClass.simpleName}: ${it.message.orEmpty()}")
        }
    }

    fun webView(html: String?, url: String?, js: String?): String? =
        webView(html, url, js, false)

    fun webView(html: String?, url: String?, js: String?, cacheFirst: Boolean): String? {
        val bridge = SourceRuntimeHooks.webViewBridge
            ?: throw UnsupportedOperationException("WebView bridge is not configured")
        return runBlocking(context) {
            bridge.evalWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(SourceRuntimeHooks.defaultUserAgent, true),
                tag = getSource()?.getKey()
            )
        }
    }

    fun webViewGetSource(html: String?, url: String?, js: String?, sourceRegex: String): String? =
        webViewGetSource(html, url, js, sourceRegex, false, 0)

    fun webViewGetSource(
        html: String?,
        url: String?,
        js: String?,
        sourceRegex: String,
        cacheFirst: Boolean
    ): String? = webViewGetSource(html, url, js, sourceRegex, cacheFirst, 0)

    fun webViewGetSource(
        html: String?,
        url: String?,
        js: String?,
        sourceRegex: String,
        cacheFirst: Boolean,
        delayTime: Long
    ): String? {
        val bridge = SourceRuntimeHooks.webViewBridge
            ?: throw UnsupportedOperationException("WebView bridge is not configured")
        return runBlocking(context) {
            bridge.evalWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(SourceRuntimeHooks.defaultUserAgent, true),
                tag = getSource()?.getKey(),
                sourceRegex = sourceRegex,
                delayTime = delayTime
            )
        }
    }

    fun webViewGetOverrideUrl(
        html: String?,
        url: String?,
        js: String?,
        overrideUrlRegex: String
    ): String? = webViewGetOverrideUrl(html, url, js, overrideUrlRegex, false, 0)

    fun webViewGetOverrideUrl(
        html: String?,
        url: String?,
        js: String?,
        overrideUrlRegex: String,
        cacheFirst: Boolean
    ): String? = webViewGetOverrideUrl(html, url, js, overrideUrlRegex, cacheFirst, 0)

    fun webViewGetOverrideUrl(
        html: String?,
        url: String?,
        js: String?,
        overrideUrlRegex: String,
        cacheFirst: Boolean,
        delayTime: Long
    ): String? {
        val bridge = SourceRuntimeHooks.webViewBridge
            ?: throw UnsupportedOperationException("WebView bridge is not configured")
        return runBlocking(context) {
            bridge.evalWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(SourceRuntimeHooks.defaultUserAgent, true),
                tag = getSource()?.getKey(),
                overrideUrlRegex = overrideUrlRegex,
                delayTime = delayTime
            )
        }
    }

    @JavascriptInterface
    fun importScript(path: String): String {
        val result = if (path.startsWith("http", ignoreCase = true)) {
            cacheFile(path)
        } else {
            readTxtFile(path)
        }
        if (result.isBlank()) {
            throw IllegalStateException("$path 内容获取失败或者为空")
        }
        return result
    }

    @JavascriptInterface
    fun cacheFile(urlStr: String): String = cacheFile(urlStr, 0)

    @JavascriptInterface
    fun cacheFile(urlStr: String, saveTime: Int): String {
        val key = md5Encode16(urlStr)
        val cachedPath = SourceCache.get(key)
        return if (cachedPath.isNullOrBlank() || !getFile(cachedPath).exists()) {
            val path = downloadFile(urlStr)
            SourceCache.put(key, path, saveTime)
            readTxtFile(path)
        } else {
            readTxtFile(cachedPath)
        }
    }

    @JavascriptInterface
    fun getCookie(tag: String): String = getCookie(tag, null)

    @JavascriptInterface
    fun getCookie(tag: String, key: String?): String = if (key != null) {
        CookieStore.getKey(tag, key)
    } else {
        CookieStore.getCookie(tag)
    }

    @JavascriptInterface
    fun downloadFile(url: String): String {
        RhinoRuntime.ensureActive()
        val analyzeUrl = AnalyzeUrl(
            url,
            source = getSource(),
            coroutineContext = context,
            httpClient = getHttpClient()
        )
        val type = analyzeUrl.type ?: SourceNetworkUtils.getUrlSuffix(url)
        val baseDir = resolveCacheRoot()
        val relPath = "${SourceCrypto.md5Encode16(url)}.$type"
        val file = File(baseDir, relPath)
        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
        analyzeUrl.getInputStream().use { input ->
            try {
                file.outputStream().buffered().use { output -> input.copyTo(output) }
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }
        return relPath
    }

    fun get(urlStr: String, headers: Map<String, String>): Connection.Response =
        get(urlStr, headers, null)

    fun get(urlStr: String, headers: Map<String, String>, timeout: Int?): Connection.Response =
        executeJsoupRequest(Connection.Method.GET, urlStr, null, headers, timeout)

    fun head(urlStr: String, headers: Map<String, String>): Connection.Response =
        head(urlStr, headers, null)

    fun head(urlStr: String, headers: Map<String, String>, timeout: Int?): Connection.Response =
        executeJsoupRequest(Connection.Method.HEAD, urlStr, null, headers, timeout)

    fun post(urlStr: String, body: String, headers: Map<String, String>): Connection.Response =
        post(urlStr, body, headers, null)

    fun post(
        urlStr: String,
        body: String,
        headers: Map<String, String>,
        timeout: Int?
    ): Connection.Response = executeJsoupRequest(Connection.Method.POST, urlStr, body, headers, timeout)

    private fun executeJsoupRequest(
        method: Connection.Method,
        urlStr: String,
        body: String?,
        headers: Map<String, String>,
        timeout: Int?
    ): Connection.Response {
        val requestHeaders = LinkedHashMap<String, String>(headers)
        if (getSource()?.enabledCookieJar == true) {
            requestHeaders[MixReadCookieManager.COOKIE_JAR_HEADER] = "1"
        }
        val limiter = ConcurrentRateLimiter(getSource())
        return limiter.withLimitBlocking {
            RhinoRuntime.ensureActive()
            val conn = Jsoup.connect(urlStr)
                .timeout(timeout ?: 30_000)
                .ignoreContentType(true)
                .followRedirects(false)
                .headers(requestHeaders)
                .method(method)
            if (getHttpClient().allowUnsafeSsl) {
                conn.sslSocketFactory(SSLHelper.unsafeSSLSocketFactory)
            }
            if (body != null) {
                conn.requestBody(body)
            }
            conn.execute()
        }
    }

    fun strToBytes(str: String): ByteArray = str.toByteArray(Charsets.UTF_8)
    fun strToBytes(str: String, charset: String): ByteArray = str.toByteArray(Charset.forName(charset))
    fun bytesToStr(bytes: ByteArray): String = String(bytes, Charsets.UTF_8)
    fun bytesToStr(bytes: ByteArray, charset: String): String = String(bytes, Charset.forName(charset))

    @JavascriptInterface
    fun base64Decode(str: String?): String =
        str?.let { String(it.base64ToByteArray(), Charsets.UTF_8) }.orEmpty()

    @JavascriptInterface
    fun base64Decode(str: String?, charset: String): String =
        str?.let { String(it.base64ToByteArray(), Charset.forName(charset)) }.orEmpty()

    @JavascriptInterface
    fun base64Decode(str: String, flags: Int): String = SourceTextUtils.base64Decode(str, flags)

    fun base64DecodeToByteArray(str: String?): ByteArray? =
        if (str.isNullOrBlank()) null else SourceTextUtils.base64DecodeToByteArray(str, 0)

    fun base64DecodeToByteArray(str: String?, flags: Int): ByteArray? =
        if (str.isNullOrBlank()) null else SourceTextUtils.base64DecodeToByteArray(str, flags)

    @JavascriptInterface
    fun base64Encode(str: String): String = SourceTextUtils.base64Encode(str, 2)

    @JavascriptInterface
    fun base64Encode(str: String, flags: Int): String = SourceTextUtils.base64Encode(str, flags)

    fun hexDecodeToByteArray(hex: String): ByteArray = hex.hexToByteArray()

    @JavascriptInterface
    fun hexDecodeToString(hex: String): String = String(hex.hexToByteArray(), Charsets.UTF_8)

    @JavascriptInterface
    fun hexEncodeToString(utf8: String): String = utf8.toByteArray(Charsets.UTF_8).toHexString()

    @JavascriptInterface
    fun timeFormatUTC(time: Long, format: String, sh: Int): String {
        val utc = SimpleTimeZone(sh, "UTC")
        return SimpleDateFormat(format, Locale.getDefault()).apply {
            timeZone = utc
        }.format(Date(time))
    }

    @JavascriptInterface
    fun timeFormat(time: Long): String =
        SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(time))

    @JavascriptInterface
    fun encodeURI(str: String): String = encodeURI(str, "UTF-8")

    @JavascriptInterface
    fun encodeURI(str: String, enc: String): String =
        runCatching { URLEncoder.encode(str, enc) }.getOrDefault("")

    @JavascriptInterface
    fun htmlFormat(str: String): String = SourceTextUtils.formatHtmlKeepImg(str)

    @JavascriptInterface
    fun t2s(text: String): String = SourceTextUtils.t2s(text)

    @JavascriptInterface
    fun s2t(text: String): String = SourceTextUtils.s2t(text)

    fun getFile(path: String): File {
        val root = resolveCacheRoot()
        val normalized = if (path.startsWith(File.separator)) path.substring(1) else path
        val file = File(root, normalized)
        val rootCanonical = root.canonicalPath
        val fileCanonical = file.canonicalPath
        if (fileCanonical != rootCanonical && !fileCanonical.startsWith(rootCanonical + File.separator)) {
            throw SecurityException("Illegal cache path: $path")
        }
        return file
    }

    private fun resolveCacheRoot(): File {
        val dir = SourceRuntimeHooks.cacheDir
            ?: File(System.getProperty("java.io.tmpdir"), "mixread_source_cache")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun readFile(path: String): ByteArray? {
        val file = getFile(path)
        return if (file.exists() && file.isFile) file.readBytes() else null
    }

    @JavascriptInterface
    fun readTxtFile(path: String): String {
        val file = getFile(path)
        if (!file.exists() || !file.isFile) return ""
        val charsetName = SourceEncodingDetect.getEncode(file)
        return String(file.readBytes(), runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8))
    }

    @JavascriptInterface
    fun readTxtFile(path: String, charsetName: String): String {
        val file = getFile(path)
        if (!file.exists() || !file.isFile) return ""
        return String(file.readBytes(), Charset.forName(charsetName))
    }

    @JavascriptInterface
    fun deleteFile(path: String): Boolean {
        val file = getFile(path)
        return if (file.isDirectory) file.deleteRecursively() else file.delete()
    }

    @JavascriptInterface
    fun getZipStringContent(url: String, path: String): String {
        val bytes = getZipByteArrayContent(url, path) ?: return ""
        val charsetName = SourceEncodingDetect.getEncode(bytes)
        return String(bytes, Charset.forName(charsetName))
    }

    @JavascriptInterface
    fun getZipStringContent(url: String, path: String, charsetName: String): String {
        val bytes = getZipByteArrayContent(url, path) ?: return ""
        return String(bytes, Charset.forName(charsetName))
    }

    fun getZipByteArrayContent(url: String, path: String): ByteArray? {
        val bytes = if (SourceNetworkUtils.isAbsUrl(url)) {
            AnalyzeUrl(
                url,
                source = getSource(),
                coroutineContext = context,
                httpClient = getHttpClient()
            ).getByteArray()
        } else {
            url.hexToByteArray()
        }
        val maxBytes = 16L * 1024L * 1024L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name == path) {
                    val bos = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = zis.read(buf)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) {
                            throw IllegalStateException("ZIP entry exceeds size limit")
                        }
                        bos.write(buf, 0, read)
                    }
                    return bos.toByteArray()
                }
            }
        }
        return null
    }

    @Deprecated("Use queryTTF(data)", ReplaceWith("queryTTF(data)"))
    fun queryBase64TTF(data: String?): QueryTTF? = queryTTF(data)

    fun queryTTF(data: Any?): QueryTTF? = queryTTF(data, true)

    fun queryTTF(data: Any?, useCache: Boolean): QueryTTF? {
        var cacheKey: String? = null
        val ttf = when (data) {
            is String -> {
                if (useCache) {
                    cacheKey = SourceCrypto.digest("SHA-256", data.toByteArray(Charsets.UTF_8)).toHexString()
                    SourceCache.getQueryTTF(cacheKey)?.let { return it }
                }
                val bytes = if (SourceNetworkUtils.isAbsUrl(data)) {
                    AnalyzeUrl(
                        data,
                        source = getSource(),
                        coroutineContext = context,
                        httpClient = getHttpClient()
                    ).getByteArray()
                } else {
                    base64DecodeToByteArray(data)
                } ?: return null
                QueryTTF(bytes)
            }
            is ByteArray -> {
                if (useCache) {
                    cacheKey = SourceCrypto.digest("SHA-256", data).toHexString()
                    SourceCache.getQueryTTF(cacheKey)?.let { return it }
                }
                QueryTTF(data)
            }
            else -> return null
        }
        if (cacheKey != null) SourceCache.putQueryTTF(cacheKey, ttf)
        return ttf
    }

    fun replaceFont(text: String, errorQueryTTF: QueryTTF?, correctQueryTTF: QueryTTF?): String =
        replaceFont(text, errorQueryTTF, correctQueryTTF, false)

    fun replaceFont(
        text: String,
        errorQueryTTF: QueryTTF?,
        correctQueryTTF: QueryTTF?,
        filter: Boolean
    ): String {
        if (errorQueryTTF == null || correctQueryTTF == null) return text
        val contentArray = SourceTextUtils.toCodePointStrings(text)
        val intArray = IntArray(1)
        contentArray.forEachIndexed { index, s ->
            val oldCode = s.codePointAt(0)
            if (errorQueryTTF.isBlankUnicode(oldCode)) return@forEachIndexed
            var glyf = errorQueryTTF.getGlyfByUnicode(oldCode)
            if (errorQueryTTF.getGlyfIdByUnicode(oldCode) == 0) glyf = null
            if (filter && glyf == null) {
                contentArray[index] = ""
                return@forEachIndexed
            }
            val code = correctQueryTTF.getUnicodeByGlyf(glyf)
            if (code != 0) {
                intArray[0] = code
                contentArray[index] = String(intArray, 0, 1)
            }
        }
        return contentArray.joinToString("")
    }

    @JavascriptInterface
    fun toNumChapter(s: String?): String? {
        s ?: return null
        val match = SourcePatterns.TITLE_NUM_PATTERN.find(s) ?: return s
        val intVal = SourceTextUtils.chineseNumberToInt(match.groupValues[2])
        return "${match.groupValues[1]}$intVal${match.groupValues[3]}"
    }

    fun toURL(urlStr: String): JsURL = JsURL(urlStr)

    fun toURL(url: String, baseUrl: String? = null): JsURL = JsURL(url, baseUrl)

    fun toast(msg: Any?) {
        RhinoRuntime.ensureActive()
        SourceRuntimeHooks.toastHandler?.invoke("${getTag()}: $msg", false)
    }

    fun longToast(msg: Any?) {
        RhinoRuntime.ensureActive()
        SourceRuntimeHooks.toastHandler?.invoke("${getTag()}: $msg", true)
    }

    fun log(msg: Any?): Any? {
        RhinoRuntime.ensureActive()
        SourceRuntimeHooks.logger(getTag(), msg.toString())
        return msg
    }

    fun logType(any: Any?) {
        log(any?.javaClass?.name ?: "null")
    }

    @JavascriptInterface
    fun randomUUID(): String = UUID.randomUUID().toString()
}
