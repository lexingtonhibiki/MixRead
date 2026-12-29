package io.mixread.source.http

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Slim OkHttp client pool for book-source fetching (zero Koin, zero Cronet, zero Room).
 */
@Suppress("unused")
class MixReadHttpClient(
    private val config: Config = Config(),
    private val cookieStore: CookieStoreGateway = CookieStore
) {

    data class Config(
        val connectTimeoutSeconds: Long = 15,
        val readTimeoutSeconds: Long = 45,
        val writeTimeoutSeconds: Long = 15,
        val callTimeoutSeconds: Long = 60,
        val maxIdleConnections: Int = 16,
        val keepAliveMinutes: Long = 5,
        val followRedirects: Boolean = true,
        val followSslRedirects: Boolean = true,
        val allowUnsafeSsl: Boolean = true,
        val defaultUserAgent: String = DEFAULT_USER_AGENT,
        val cacheDir: File? = null,
        val cacheSizeBytes: Long = 32L * 1024L * 1024L
    )

    private val connectionPool = ConnectionPool(
        config.maxIdleConnections,
        config.keepAliveMinutes,
        TimeUnit.MINUTES
    )

    private val proxyClients = ConcurrentHashMap<String, OkHttpClient>()

    @Volatile
    var userAgentProvider: () -> String = { config.defaultUserAgent }

    @Volatile
    var allowUnsafeSsl: Boolean = config.allowUnsafeSsl

    val client: OkHttpClient by lazy {
        buildBaseClient(allowUnsafeSsl)
    }

    private fun buildBaseClient(unsafeSsl: Boolean): OkHttpClient {
        val specs = listOf(
            ConnectionSpec.MODERN_TLS,
            ConnectionSpec.COMPATIBLE_TLS,
            ConnectionSpec.CLEARTEXT
        )
        val builder = OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .connectionSpecs(specs)
            .connectTimeout(config.connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(config.readTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(config.writeTimeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(config.callTimeoutSeconds, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(config.followRedirects)
            .followSslRedirects(config.followSslRedirects)
            .addInterceptor { chain ->
                val request = chain.request()
                val reqBuilder = request.newBuilder()
                val ua = request.header(HEADER_USER_AGENT)
                if (ua == null) {
                    reqBuilder.addHeader(HEADER_USER_AGENT, userAgentProvider())
                } else if (ua == "null") {
                    reqBuilder.removeHeader(HEADER_USER_AGENT)
                }
                chain.proceed(reqBuilder.build())
            }
            .addInterceptor(DecompressInterceptor)
            .addNetworkInterceptor { chain ->
                var request = chain.request()
                val enableCookieJar = request.header(MixReadCookieManager.COOKIE_JAR_HEADER) != null
                if (enableCookieJar) {
                    val cleaned = request.newBuilder()
                        .removeHeader(MixReadCookieManager.COOKIE_JAR_HEADER)
                        .build()
                    request = MixReadCookieManager.loadRequest(cleaned, cookieStore)
                }
                val networkResponse = chain.proceed(request)
                if (enableCookieJar) {
                    MixReadCookieManager.saveResponse(networkResponse, cookieStore)
                }
                networkResponse
            }

        config.cacheDir?.let { dir ->
            if (!dir.exists()) dir.mkdirs()
            builder.cache(Cache(dir, config.cacheSizeBytes))
        }

        if (unsafeSsl) {
            builder.sslSocketFactory(SSLHelper.unsafeSSLSocketFactory, SSLHelper.unsafeTrustManager)
            builder.hostnameVerifier(SSLHelper.unsafeHostnameVerifier)
        }

        return builder.build()
    }

    /**
     * Returns the base [OkHttpClient] or a cached proxy-configured derived client sharing the pool.
     */
    fun getProxyClient(proxySpec: String? = null): OkHttpClient {
        if (proxySpec.isNullOrBlank()) return client
        return proxyClients.getOrPut(proxySpec) {
            val parsed = parseProxy(proxySpec) ?: return@getOrPut client
            client.newBuilder().apply {
                proxy(parsed.proxy)
                if (!parsed.username.isNullOrEmpty() && !parsed.password.isNullOrEmpty()) {
                    proxyAuthenticator { _, response ->
                        val credential = Credentials.basic(parsed.username, parsed.password)
                        response.request.newBuilder()
                            .header("Proxy-Authorization", credential)
                            .build()
                    }
                }
            }.build()
        }
    }

    private data class ParsedProxy(
        val proxy: Proxy,
        val username: String? = null,
        val password: String? = null
    )

    private fun parseProxy(spec: String): ParsedProxy? {
        val raw = spec.trim()
        val type = when {
            raw.startsWith("socks5://", true) || raw.startsWith("socks4://", true) -> Proxy.Type.SOCKS
            raw.startsWith("http://", true) || raw.startsWith("https://", true) -> Proxy.Type.HTTP
            else -> return null
        }
        val body = raw.substringAfter("://")
        val parts = body.split("@", limit = 2)
        val auth = if (parts.size == 2) parts[0] else null
        val hostPort = if (parts.size == 2) parts[1] else parts[0]
        val host = hostPort.substringBefore(":")
        val port = hostPort.substringAfter(":", "").toIntOrNull() ?: return null
        val user = auth?.substringBefore(":")?.takeIf { it.isNotEmpty() }
        val pass = auth?.substringAfter(":", "")?.takeIf { it.isNotEmpty() }
        return ParsedProxy(Proxy(type, InetSocketAddress(host, port)), user, pass)
    }

    fun shutdown() {
        proxyClients.clear()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    companion object {
        const val HEADER_USER_AGENT = "User-Agent"
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

        @Volatile
        var default: MixReadHttpClient = MixReadHttpClient()
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) {
                cont.resume(response)
            } else {
                response.close()
            }
        }
    })
}

suspend fun OkHttpClient.newCallResponse(
    retry: Int = 0,
    builder: Request.Builder.() -> Unit
): Response {
    val request = Request.Builder().apply(builder).build()
    var lastResponse: Response? = null
    val maxAttempts = retry.coerceAtLeast(0)
    for (attempt in 0..maxAttempts) {
        lastResponse?.close()
        val response = newCall(request).await()
        if (response.isSuccessful || attempt == maxAttempts) {
            return response
        }
        lastResponse = response
    }
    return lastResponse!!
}

suspend fun OkHttpClient.newCallStrResponse(
    retry: Int = 0,
    encode: String? = null,
    builder: Request.Builder.() -> Unit
): StrResponse {
    newCallResponse(retry, builder).use { response ->
        val text = response.body.text(encode)
        return StrResponse(response, text)
    }
}

fun ResponseBody.text(encode: String? = null): String {
    val rawBytes = SourceEncodingDetect.removeUtf8Bom(bytes())
    if (!encode.isNullOrBlank()) {
        val cs = runCatching { Charset.forName(encode) }.getOrDefault(Charsets.UTF_8)
        return String(rawBytes, cs)
    }
    contentType()?.charset()?.let { charset ->
        return String(rawBytes, charset)
    }
    val detected = SourceEncodingDetect.getHtmlEncode(rawBytes)
    val cs = runCatching { Charset.forName(detected) }.getOrDefault(Charsets.UTF_8)
    return String(rawBytes, cs)
}

fun Request.Builder.addHeaders(headers: Map<String, String>) {
    headers.forEach { (k, v) -> addHeader(k, v) }
}

fun Request.Builder.get(url: String, encodedQuery: String?) {
    val httpBuilder = url.toHttpUrl().newBuilder()
    if (!encodedQuery.isNullOrEmpty()) {
        httpBuilder.encodedQuery(encodedQuery)
    }
    url(httpBuilder.build())
}

private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded".toMediaType()
private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()

fun Request.Builder.postForm(encodedForm: String) {
    post(encodedForm.toRequestBody(FORM_MEDIA_TYPE))
}

fun Request.Builder.postForm(form: Map<String, String>, encoded: Boolean = false) {
    val formBody = FormBody.Builder()
    form.forEach { (k, v) ->
        if (encoded) formBody.addEncoded(k, v) else formBody.add(k, v)
    }
    post(formBody.build())
}

fun Request.Builder.postJson(json: String?) {
    if (json != null) {
        post(json.toRequestBody(JSON_MEDIA_TYPE))
    }
}

fun Request.Builder.postMultipart(type: String?, form: Map<String, Any?>) {
    val multipartBody = MultipartBody.Builder()
    if (!type.isNullOrBlank()) {
        multipartBody.setType(type.toMediaType())
    }
    form.forEach { (key, value) ->
        when (value) {
            is Map<*, *> -> {
                val fileName = value["fileName"]?.toString() ?: "file"
                val file = value["file"]
                val mediaType = value["contentType"]?.toString()?.toMediaType()
                val reqBody = when (file) {
                    is File -> file.asRequestBody(mediaType)
                    is ByteArray -> file.toRequestBody(mediaType)
                    else -> file?.toString().orEmpty().toRequestBody(mediaType)
                }
                multipartBody.addFormDataPart(key, fileName, reqBody)
            }

            else -> multipartBody.addFormDataPart(key, value?.toString().orEmpty())
        }
    }
    post(multipartBody.build())
}
