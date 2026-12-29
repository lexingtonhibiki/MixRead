package io.mixread.source.rule

import androidx.annotation.Keep
import io.mixread.source.http.CookieStore
import io.mixread.source.http.MixReadCookieManager
import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.http.RequestMethod
import io.mixread.source.http.SourceNetworkUtils
import io.mixread.source.http.StrResponse
import io.mixread.source.http.addHeaders
import io.mixread.source.http.get
import io.mixread.source.http.newCallResponse
import io.mixread.source.http.newCallStrResponse
import io.mixread.source.http.postForm
import io.mixread.source.http.postJson
import io.mixread.source.http.postMultipart
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.max

/**
 * Legado-compatible URL rule parser and HTTP request executor.
 * Purely decoupled from Koin, Room, Cronet, Glide, Media3, and Gson.
 */
@Keep
@Suppress("unused", "MemberVisibilityCanBePrivate")
class AnalyzeUrl(
    private val mUrl: String,
    private val key: String? = null,
    private val page: Int? = null,
    private val speakText: String? = null,
    private val speakSpeed: Int? = null,
    private var baseUrl: String = "",
    private val source: RuleSource? = null,
    private val ruleData: RuleDataInterface? = null,
    private val chapter: RuleChapter? = null,
    private val readTimeout: Long? = null,
    private val callTimeout: Long? = null,
    coroutineContext: CoroutineContext = EmptyCoroutineContext,
    headerMapF: Map<String, String>? = null,
    hasLoginHeader: Boolean = true,
    private val infoMap: MutableMap<String, String>? = null,
    private val httpClient: MixReadHttpClient = MixReadHttpClient.default
) : JsExtensions {

    constructor(mUrl: String) : this(mUrl, null)

    private val execContext: CoroutineContext = coroutineContext.minusKey(ContinuationInterceptor)

    var ruleUrl: String = ""
        private set
    var url: String = ""
        private set
    var type: String? = null
        private set
    val headerMap: LinkedHashMap<String, String> = LinkedHashMap()
    private var body: String? = null
    var urlNoQuery: String = ""
        private set
    private var encodedForm: String? = null
    private var encodedQuery: String? = null
    private var charset: String? = null
    private var method: RequestMethod = RequestMethod.GET
    private var proxy: String? = null
    private var retry: Int = 0
    private var useWebView: Boolean = false
    private var webJs: String? = null
    private var bodyJs: String? = null
    private var dnsIp: String? = null
    private val enabledCookieJar: Boolean = source?.enabledCookieJar == true
    private val domain: String
    private var webViewDelayTime: Long = 0
    private val concurrentRateLimiter = ConcurrentRateLimiter(source)

    var serverID: Long? = null
        private set

    init {
        val baseMatch = paramPattern.find(baseUrl)
        if (baseMatch != null) {
            baseUrl = baseUrl.substring(0, baseMatch.range.first)
        }
        val headers = headerMapF ?: source?.getHeaderMap(SourceRuntimeHooks.defaultUserAgent, hasLoginHeader)
        headers?.let {
            headerMap.putAll(it)
            if (it.containsKey("proxy")) {
                proxy = it["proxy"]
                headerMap.remove("proxy")
            }
        }
        initUrl()
        domain = SourceNetworkUtils.getSubDomain(source?.getKey() ?: url)
    }

    fun initUrl() {
        ruleUrl = mUrl
        analyzeJs()
        replaceKeyPageJs()
        analyzeUrl()
    }

    private fun analyzeJs() {
        var start = 0
        var result = ruleUrl
        for (m in SourcePatterns.JS_PATTERN.findAll(ruleUrl)) {
            if (m.range.first > start) {
                val segment = ruleUrl.substring(start, m.range.first).trim()
                if (segment.isNotEmpty()) {
                    result = segment.replace("@result", result)
                }
            }
            val code = m.groupValues[2].ifEmpty { m.groupValues[1] }
            result = evalJS(code, result)?.toString().orEmpty()
            start = m.range.last + 1
        }
        if (ruleUrl.length > start) {
            val tail = ruleUrl.substring(start).trim()
            if (tail.isNotEmpty()) {
                result = tail.replace("@result", result)
            }
        }
        ruleUrl = result
    }

    private fun replaceKeyPageJs() {
        if (ruleUrl.contains("{{") && ruleUrl.contains("}}")) {
            val analyzer = RuleAnalyzer(ruleUrl)
            val replaced = analyzer.innerRule("{{", "}}") { expr ->
                val evaluated = evalJS(expr) ?: ""
                when {
                    evaluated is String -> evaluated
                    evaluated is Double && evaluated % 1.0 == 0.0 ->
                        String.format(Locale.ROOT, "%.0f", evaluated)
                    else -> evaluated.toString()
                }
            }
            if (replaced.isNotEmpty()) ruleUrl = replaced
        }
        page?.let { p ->
            for (m in pagePattern.findAll(ruleUrl)) {
                val pages = m.groupValues[1].split(',')
                val idx = (p - 1).coerceAtLeast(0)
                val replacement = if (idx < pages.size) {
                    pages[idx].trim { it <= ' ' }
                } else {
                    pages.last().trim { it <= ' ' }
                }
                ruleUrl = ruleUrl.replace(m.value, replacement)
            }
        }
    }

    private fun analyzeUrl() {
        val urlMatch = paramPattern.find(ruleUrl)
        val urlNoOption = if (urlMatch != null) ruleUrl.substring(0, urlMatch.range.first) else ruleUrl
        url = SourceNetworkUtils.getAbsoluteURL(baseUrl, urlNoOption)
        SourceNetworkUtils.getBaseUrl(url)?.let { baseUrl = it }

        if (urlMatch != null) {
            val optionStr = ruleUrl.substring(urlMatch.range.last + 1)
            val optionMap = SourceJson.parseMapStrict(optionStr)
                ?: SourceJson.parseMap(optionStr)?.also {
                    SourceRuntimeHooks.logger(getTag(), "URL option JSON is non-standard; parsed leniently")
                }
            optionMap?.let { applyUrlOption(it) }
        }

        urlNoQuery = url
        when (method) {
            RequestMethod.GET -> {
                val pos = url.indexOf('?')
                if (pos != -1) {
                    encodedQuery = encodeParams(url.substring(pos + 1), charset, isQuery = true)
                    urlNoQuery = url.substring(0, pos)
                }
            }
            RequestMethod.POST -> body?.let { bodyText ->
                if (!SourceJson.isJson(bodyText) && !SourceJson.isXml(bodyText) &&
                    headerMap.keys.none { it.equals("Content-Type", ignoreCase = true) }
                ) {
                    encodedForm = encodeParams(bodyText, charset, isQuery = false)
                }
            }
            RequestMethod.HEAD -> Unit
        }
    }

    private fun applyUrlOption(map: Map<String, Any?>) {
        map["method"]?.toString()?.takeIf { it.isNotBlank() }?.let { m ->
            method = when (m.uppercase(Locale.ROOT)) {
                "POST" -> RequestMethod.POST
                "HEAD" -> RequestMethod.HEAD
                else -> RequestMethod.GET
            }
        }
        when (val rawHeaders = map["headers"]) {
            is Map<*, *> -> rawHeaders.forEach { (k, v) ->
                if (k != null && v != null) headerMap[k.toString()] = v.toString()
            }
            is String -> SourceJson.parseStringMap(rawHeaders)?.forEach { (k, v) ->
                headerMap[k] = v
            }
        }
        when (val rawBody = map["body"]) {
            null -> Unit
            is String -> body = rawBody
            else -> body = SourceJson.toJson(rawBody)
        }
        type = map["type"]?.toString()?.takeIf { it.isNotBlank() }
        charset = map["charset"]?.toString()?.takeIf { it.isNotBlank() }
        retry = map["retry"]?.toString()?.toIntOrNull() ?: 0
        useWebView = when (val wv = map["webView"]) {
            null, "", false, "false" -> false
            else -> true
        }
        webJs = map["webJs"]?.toString()?.takeIf { it.isNotBlank() }
        bodyJs = map["bodyJs"]?.toString()?.takeIf { it.isNotBlank() }
        dnsIp = map["dnsIp"]?.toString()?.takeIf { it.isNotBlank() }
        map["js"]?.toString()?.takeIf { it.isNotBlank() }?.let { jsStr ->
            evalJS(jsStr, url)?.toString()?.let { url = it }
        }
        serverID = map["serverID"]?.toString()?.toLongOrNull()
        webViewDelayTime = max(0L, map["webViewDelayTime"]?.toString()?.toLongOrNull() ?: 0L)
    }

    private fun encodeParams(params: String, charsetName: String?, isQuery: Boolean): String {
        val checkEncoded = charsetName.isNullOrEmpty()
        val resolvedCharset: Charset? = when {
            charsetName.isNullOrEmpty() -> Charsets.UTF_8
            charsetName.equals("escape", ignoreCase = true) -> null
            else -> runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
        }
        if (isQuery && resolvedCharset != null) {
            if (SourceNetworkUtils.encodedQuery(params)) return params
            return encodeQueryParams(params, resolvedCharset)
        }
        val len = params.length
        val sb = StringBuilder()
        var pos = 0
        while (pos <= len) {
            if (sb.isNotEmpty()) sb.append('&')
            var ampOffset = params.indexOf('&', pos)
            if (ampOffset == -1) ampOffset = len
            val eqOffset = params.indexOf('=', pos)
            val paramKey: String
            val paramVal: String?
            if (eqOffset == -1 || eqOffset > ampOffset) {
                paramKey = params.substring(pos, ampOffset)
                paramVal = null
            } else {
                paramKey = params.substring(pos, eqOffset)
                paramVal = params.substring(eqOffset + 1, ampOffset)
            }
            sb.appendEncoded(paramKey, checkEncoded, resolvedCharset)
            if (paramVal != null) {
                sb.append('=')
                sb.appendEncoded(paramVal, checkEncoded, resolvedCharset)
            }
            pos = ampOffset + 1
        }
        return sb.toString()
    }

    private fun StringBuilder.appendEncoded(
        value: String,
        checkEncoded: Boolean,
        resolvedCharset: Charset?
    ) {
        if (checkEncoded && SourceNetworkUtils.encodedForm(value)) {
            append(value)
        } else if (resolvedCharset == null) {
            append(SourceTextUtils.escape(value))
        } else {
            append(URLEncoder.encode(value, resolvedCharset.name()))
        }
    }

    fun evalJS(jsStr: String, result: Any? = null): Any? =
        RhinoRuntime.eval(jsStr, execContext, source) { bindings ->
            bindings["java"] = this
            bindings["baseUrl"] = baseUrl
            bindings["cookie"] = CookieStore
            bindings["cache"] = SourceCache
            bindings["page"] = page
            bindings["key"] = key
            bindings["speakText"] = speakText
            bindings["speakSpeed"] = speakSpeed
            bindings["book"] = ruleData as? RuleBook
            bindings["source"] = source
            bindings["result"] = result
            bindings["infoMap"] = infoMap
        }

    fun put(key: String, value: String): String {
        chapter?.putVariable(key, value) ?: ruleData?.putVariable(key, value)
        return value
    }

    fun get(key: String): String {
        when (key) {
            "bookName" -> (ruleData as? RuleBook)?.let { return it.name }
            "title" -> chapter?.let { return it.title }
        }
        return chapter?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: ruleData?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: ""
    }

    override fun getHttpClient(): MixReadHttpClient = httpClient

    suspend fun getStrResponseAwait(
        jsStr: String? = null,
        sourceRegex: String? = null,
        useWebView: Boolean = true,
        isTest: Boolean = false,
        skipRateLimit: Boolean = false
    ): StrResponse {
        if (type != null) {
            return StrResponse(url, getByteArrayAwait().toHexString())
        }
        return if (skipRateLimit) {
            executeStrRequest(jsStr, sourceRegex, useWebView, isTest)
        } else {
            concurrentRateLimiter.withLimit {
                executeStrRequest(jsStr, sourceRegex, useWebView, isTest)
            }
        }
    }

    private suspend fun executeStrRequest(
        jsStr: String?,
        sourceRegex: String?,
        allowWebView: Boolean,
        isTest: Boolean
    ): StrResponse {
        setCookie()
        val startTime = System.currentTimeMillis()
        try {
            val response: StrResponse = if (this.useWebView && allowWebView) {
                val bridge = SourceRuntimeHooks.webViewBridge
                    ?: throw UnsupportedOperationException("WebView bridge is not configured")
                val htmlInput = if (method == RequestMethod.POST) {
                    getClient().newCallStrResponse(retry, charset) {
                        configureRequest(this)
                    }.body
                } else {
                    null
                }
                val bodyStr = bridge.evalWebView(
                    url = url,
                    html = htmlInput,
                    javaScript = webJs ?: jsStr,
                    headerMap = headerMap,
                    tag = source?.getKey(),
                    sourceRegex = sourceRegex,
                    delayTime = webViewDelayTime
                )
                StrResponse(url, bodyStr)
            } else {
                getClient().newCallStrResponse(retry, charset) {
                    configureRequest(this)
                }.let { res ->
                    val isXml = res.raw.body.contentType()?.toString()
                        ?.matches(SourcePatterns.XML_CONTENT_TYPE_REGEX) == true
                    when {
                        isXml && res.body?.trim()?.startsWith("<?xml", ignoreCase = true) == false ->
                            StrResponse(res.raw, "<?xml version=\"1.0\"?>${res.body}")
                        bodyJs != null -> {
                            val processed = evalJS(bodyJs!!, res.body)?.toString()
                            StrResponse(res.raw, processed)
                        }
                        else -> res
                    }
                }
            }
            response.putCallTime((System.currentTimeMillis() - startTime).toInt())
            return response
        } catch (e: Exception) {
            if (!isTest) throw e
            val errorCode = when (e) {
                is java.net.SocketTimeoutException -> -2
                is java.net.UnknownHostException -> -3
                is java.net.ConnectException -> -4
                is java.net.SocketException -> -5
                is javax.net.ssl.SSLException -> -6
                is java.io.InterruptedIOException -> if (e.message?.contains("timeout") == true) -1 else -7
                else -> -7
            }
            return StrResponse(url, e.message).apply { putCallTime(errorCode) }
        }
    }

    private fun configureRequest(builder: Request.Builder) {
        builder.addHeaders(headerMap)
        when (method) {
            RequestMethod.POST -> {
                builder.url(urlNoQuery)
                val contentType = headerMap.entries
                    .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                val bodyText = body
                when {
                    !encodedForm.isNullOrEmpty() || bodyText.isNullOrBlank() ->
                        builder.postForm(encodedForm.orEmpty())
                    !contentType.isNullOrBlank() ->
                        builder.post(bodyText.toRequestBody(contentType.toMediaType()))
                    else -> builder.postJson(bodyText)
                }
            }
            RequestMethod.HEAD -> {
                builder.get(urlNoQuery, encodedQuery)
                builder.head()
            }
            RequestMethod.GET -> builder.get(urlNoQuery, encodedQuery)
        }
    }

    @JvmOverloads
    fun getStrResponse(
        jsStr: String? = null,
        sourceRegex: String? = null,
        useWebView: Boolean = true
    ): StrResponse = runBlocking(execContext) {
        getStrResponseAwait(jsStr, sourceRegex, useWebView)
    }

    suspend fun getResponseAwait(): Response = concurrentRateLimiter.withLimit {
        setCookie()
        getClient().newCallResponse(retry) {
            configureRequest(this)
        }
    }

    fun getResponse(): Response = runBlocking(execContext) {
        getResponseAwait()
    }

    private fun getByteArrayIfDataUri(): ByteArray? {
        if (!urlNoQuery.startsWith("data:", ignoreCase = true)) return null
        val match = SourcePatterns.DATA_URI_REGEX.find(urlNoQuery) ?: return null
        return SourceTextUtils.base64DecodeToByteArray(match.groupValues[1], 0)
    }

    suspend fun getByteArrayAwait(): ByteArray {
        getByteArrayIfDataUri()?.let { return it }
        return getResponseAwait().use { it.body.bytes() }
    }

    fun getByteArray(): ByteArray = runBlocking(execContext) {
        getByteArrayAwait()
    }

    suspend fun getInputStreamAwait(): InputStream {
        getByteArrayIfDataUri()?.let { return ByteArrayInputStream(it) }
        return getResponseAwait().body.byteStream()
    }

    fun getInputStream(): InputStream = runBlocking(execContext) {
        getInputStreamAwait()
    }

    suspend fun upload(fileName: String, file: Any, contentType: String): StrResponse {
        val bodyMap = SourceJson.parseMap(body)?.toMutableMap()
            ?: return getErrStrResponse(IllegalArgumentException("请求体不是合法的JSON格式"))
        bodyMap.entries.forEach { entry ->
            if (entry.value?.toString() == "fileRequest") {
                bodyMap[entry.key] = mapOf(
                    "fileName" to fileName,
                    "file" to file,
                    "contentType" to contentType
                )
            }
        }
        return httpClient.getProxyClient(proxy).newCallStrResponse(retry, charset) {
            url(urlNoQuery)
            addHeaders(headerMap)
            postMultipart(type, bodyMap)
        }
    }

    fun getErrResponse(e: Throwable): Response = Response.Builder()
        .request(Request.Builder().url(runCatching { url }.getOrDefault("http://localhost/")).build())
        .protocol(Protocol.HTTP_1_1)
        .code(500)
        .message(e.message ?: "Error Response")
        .body("${e.javaClass.simpleName}: ${e.message.orEmpty()}".toResponseBody(null))
        .build()

    fun getErrStrResponse(e: Throwable): StrResponse =
        StrResponse(getErrResponse(e), "${e.javaClass.simpleName}: ${e.message.orEmpty()}")

    private fun getClient(): OkHttpClient {
        val base = httpClient.getProxyClient(proxy)
        if (readTimeout == null && callTimeout == null && dnsIp == null) {
            return base
        }
        return base.newBuilder().apply {
            if (readTimeout != null) {
                readTimeout(readTimeout, TimeUnit.MILLISECONDS)
                callTimeout(max(60_000L, readTimeout * 2), TimeUnit.MILLISECONDS)
            }
            if (callTimeout != null) {
                callTimeout(callTimeout, TimeUnit.MILLISECONDS)
            }
            if (dnsIp != null) {
                val addrs = SourceNetworkUtils.parseIpsFromString(dnsIp)
                dns { hostname -> addrs ?: Dns.SYSTEM.lookup(hostname) }
            }
        }.build()
    }

    private fun setCookie() {
        val storedCookie = CookieStore.getCookie(domain)
        if (storedCookie.isNotEmpty()) {
            val cookieKey = headerMap.keys.firstOrNull { it.equals("Cookie", ignoreCase = true) } ?: "Cookie"
            MixReadCookieManager.mergeCookies(storedCookie, headerMap[cookieKey])?.let {
                headerMap[cookieKey] = it
            }
        }
        if (enabledCookieJar) {
            headerMap[MixReadCookieManager.COOKIE_JAR_HEADER] = "1"
        } else {
            headerMap.remove(MixReadCookieManager.COOKIE_JAR_HEADER)
        }
    }

    fun getUrlAndHeaders(): Pair<String, Map<String, String>> {
        setCookie()
        return url to headerMap
    }

    fun getUserAgent(): String =
        headerMap.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            ?: SourceRuntimeHooks.defaultUserAgent

    fun isPost(): Boolean = method == RequestMethod.POST

    override fun getSource(): RuleSource? = source

    override fun getTag(): String? = source?.getTag()

    companion object {
        val paramPattern: Regex = Regex("\\s*,\\s*(?=\\{)")
        private val pagePattern = Regex("<(.*?)>")
        private const val QUERY_HEX_UPPER = "0123456789ABCDEF"
        private val querySafeChars = BooleanArray(128).apply {
            for (c in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_.-~!$%&()*+,/:;=?@[\\]^`{|}") {
                this[c.code] = true
            }
        }

        private fun encodeQueryParams(str: String, charset: Charset): String {
            val sb = StringBuilder(str.length)
            for (c in str) {
                if (c.code < 128 && querySafeChars[c.code]) {
                    sb.append(c)
                } else {
                    for (b in c.toString().toByteArray(charset)) {
                        val v = b.toInt() and 0xFF
                        sb.append('%')
                        sb.append(QUERY_HEX_UPPER[v ushr 4])
                        sb.append(QUERY_HEX_UPPER[v and 0x0F])
                    }
                }
            }
            return sb.toString()
        }
    }
}
