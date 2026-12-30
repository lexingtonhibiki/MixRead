package io.mixread.app.data.ai

import io.mixread.app.data.prefs.MixReadPrefs
import io.mixread.app.data.prefs.MixReadPrefsState
import io.mixread.core.ports.LanguagePair
import io.mixread.core.ports.PiiRedactor
import io.mixread.core.ports.SafeRemoteTranslationGateway
import io.mixread.core.ports.TranslationPort
import io.mixread.core.ports.TranslationRequest
import io.mixread.core.ports.TranslationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

data class AiWordExplain(
    val contextMeaning: String,
    val nuance: String,
    val etymology: String,
    val fromCache: Boolean,
    val redactedCount: Int,
)

sealed interface MixReadAiLookupUi {
    data object Idle : MixReadAiLookupUi
    data object Loading : MixReadAiLookupUi
    data class Ready(val explain: AiWordExplain) : MixReadAiLookupUi
    data class Error(val message: String) : MixReadAiLookupUi
}

data class AiHttpRequest(
    val url: String,
    val method: String,
    val headers: Map<String, String>,
    val body: String?,
)

data class AiHttpResponse(
    val code: Int,
    val body: String,
)

interface AiHttpTransport {
    fun execute(request: AiHttpRequest): AiHttpResponse
}

/**
 * Offline-first contextual AI word-explanation gateway implementing the formal
 * safety invariants in `formal/MixReadSpec/MixReadSpec/AiGatewaySafety.lean`:
 *
 * 1. Disabled/unconfigured prefs -> instant offline fallback with zero network I/O.
 * 2. Thread-safe bounded LRU cache (`MAX_CACHE_ENTRIES = 128`) checked before network,
 *    preserving offline hits when available and strictly bounding memory.
 * 3. Every non-loopback endpoint (`isLoopbackUrl(baseUrl) == false`) is wrapped in
 *    [SafeRemoteTranslationGateway] with [PiiRedactor] so emails, CN/US phones,
 *    payment cards, and API keys are masked locally BEFORE leaving the device and
 *    restored locally afterward.
 * 4. Network, HTTP, or parsing failures NEVER throw unhandled exceptions or block reading.
 */
object MixReadAiGateway {
    const val MAX_CACHE_ENTRIES: Int = 128

    private const val DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"
    private const val DEFAULT_DEEPSEEK_BASE_URL = "https://api.deepseek.com/v1"
    private const val DEFAULT_GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
    private const val DEFAULT_OLLAMA_BASE_URL = "http://127.0.0.1:11434/v1"

    private const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
    private const val DEFAULT_DEEPSEEK_MODEL = "deepseek-chat"
    private const val DEFAULT_GEMINI_MODEL = "gemini-2.0-flash"
    private const val DEFAULT_OLLAMA_MODEL = "qwen2.5:7b"

    private const val SYSTEM_PROMPT =
        "你是 MixRead 阅读器的词义精讲助手。请用简洁中文解释目标词在当前原句中的语境义、语气或细微差别，" +
            "以及简短词源/记忆点。严格返回 JSON：{\"contextMeaning\":\"...\",\"nuance\":\"...\",\"etymology\":\"...\"}，" +
            "不要输出额外说明。"

    private val FENCED_JSON_REGEX = Regex("""```(?:json)?\s*([\s\S]*?)```""", RegexOption.IGNORE_CASE)
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private data class CacheKey(
        val provider: String,
        val model: String,
        val word: String,
        val source: String,
        val sentenceHash: Int,
    )

    private val cacheLock = Any()
    private val lruCache = object : LinkedHashMap<CacheKey, AiWordExplain>(
        MAX_CACHE_ENTRIES + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, AiWordExplain>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    val defaultTransport: AiHttpTransport = object : AiHttpTransport {
        override fun execute(request: AiHttpRequest): AiHttpResponse {
            val builder = Request.Builder().url(request.url)
            for ((name, value) in request.headers) {
                builder.header(name, value)
            }
            val method = request.method.uppercase(Locale.ROOT)
            when (method) {
                "GET", "HEAD" -> builder.method(method, null)
                else -> {
                    val mediaType = request.headers.entries
                        .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                        ?.value
                        ?.let { raw -> runCatching { raw.toMediaType() }.getOrNull() }
                        ?: JSON_MEDIA_TYPE
                    builder.method(method, (request.body ?: "").toRequestBody(mediaType))
                }
            }
            okHttpClient.newCall(builder.build()).execute().use { response ->
                return AiHttpResponse(
                    code = response.code,
                    body = response.body.string(),
                )
            }
        }
    }

    fun isLoopbackUrl(urlStr: String): Boolean {
        val trimmed = urlStr.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return host == "localhost" || host == "127.0.0.1" || host == "[::1]" || host == "::1"
    }

    fun isConfigured(prefs: MixReadPrefsState): Boolean {
        if (!prefs.aiEnabled) return false
        val provider = MixReadPrefs.normalizeAiProvider(prefs.aiProvider)
        return provider == MixReadPrefs.AI_PROVIDER_OLLAMA || prefs.aiApiKey.isNotBlank()
    }

    fun clearCache() {
        synchronized(cacheLock) {
            lruCache.clear()
        }
    }

    internal fun cacheSize(): Int = synchronized(cacheLock) { lruCache.size }

    fun defaultBaseUrl(provider: String): String = when (MixReadPrefs.normalizeAiProvider(provider)) {
        MixReadPrefs.AI_PROVIDER_DEEPSEEK -> DEFAULT_DEEPSEEK_BASE_URL
        MixReadPrefs.AI_PROVIDER_GEMINI -> DEFAULT_GEMINI_BASE_URL
        MixReadPrefs.AI_PROVIDER_OLLAMA -> DEFAULT_OLLAMA_BASE_URL
        else -> DEFAULT_OPENAI_BASE_URL
    }

    fun defaultModel(provider: String): String = when (MixReadPrefs.normalizeAiProvider(provider)) {
        MixReadPrefs.AI_PROVIDER_DEEPSEEK -> DEFAULT_DEEPSEEK_MODEL
        MixReadPrefs.AI_PROVIDER_GEMINI -> DEFAULT_GEMINI_MODEL
        MixReadPrefs.AI_PROVIDER_OLLAMA -> DEFAULT_OLLAMA_MODEL
        else -> DEFAULT_OPENAI_MODEL
    }

    suspend fun explainWordInContext(
        word: String,
        source: String,
        sentence: String,
        prefs: MixReadPrefsState,
        transport: AiHttpTransport = defaultTransport,
    ): Result<AiWordExplain> {
        // 1. Offline fast path: disabled or unconfigured -> zero network calls.
        if (!isConfigured(prefs)) {
            return Result.failure(
                IllegalStateException("请先在设置 → AI 语境助手开启并配置密钥或本地 Ollama"),
            )
        }

        val cleanWord = word.trim()
        val cleanSource = source.trim()
        val cleanSentence = sentence.trim()
        if (cleanWord.isEmpty() && cleanSource.isEmpty()) {
            return Result.failure(IllegalArgumentException("缺少待解析词条"))
        }

        val provider = MixReadPrefs.normalizeAiProvider(prefs.aiProvider)
        val model = prefs.aiModel.trim().ifEmpty { defaultModel(provider) }
        val baseUrl = prefs.aiBaseUrl.trim().trimEnd('/').ifEmpty { defaultBaseUrl(provider) }

        // 2. Bounded LRU cache check before any network call (serves offline hits).
        val cacheKey = CacheKey(
            provider = provider,
            model = model,
            word = cleanWord,
            source = cleanSource,
            sentenceHash = cleanSentence.hashCode(),
        )
        val cached = synchronized(cacheLock) { lruCache[cacheKey] }
        if (cached != null) {
            return Result.success(cached.copy(fromCache = true))
        }

        // 3. Validate resolved endpoint URL before dispatch.
        if (!isValidHttpUrl(baseUrl)) {
            return Result.failure(IllegalArgumentException("AI 接口地址格式无效，请检查 Base URL"))
        }

        // 4. Local loopback vs remote BYOK routing (mandatory PII redaction on non-loopback).
        val isLocalEndpoint = isLoopbackUrl(baseUrl)
        val apiKey = prefs.aiApiKey.trim()
        val languagePair = runCatching { LanguagePair.parse(prefs.languagePair) }
            .getOrElse { LanguagePair.ZH_EN }

        val userPrompt = buildUserPrompt(cleanWord, cleanSource, cleanSentence)
        val rawPort = object : TranslationPort {
            override val providerId: String = provider
            override val isLocal: Boolean = isLocalEndpoint

            override suspend fun translate(request: TranslationRequest): TranslationResult {
                val httpRequest = buildProviderRequest(
                    provider = provider,
                    baseUrl = baseUrl,
                    model = model,
                    apiKey = apiKey,
                    userPrompt = request.text,
                )
                val response = transport.execute(httpRequest)
                if (response.code !in 200..299) {
                    throw AiHttpException(response.code)
                }
                val content = extractProviderContent(provider, response.body)
                    ?: throw IllegalStateException("AI 返回内容为空")
                return TranslationResult(
                    translatedText = content,
                    providerId = provider,
                )
            }
        }

        val safeGateway = SafeRemoteTranslationGateway(rawPort, PiiRedactor)

        return try {
            val result = withContext(Dispatchers.IO) {
                safeGateway.translate(
                    TranslationRequest(
                        text = userPrompt,
                        languagePair = languagePair,
                    ),
                )
            }
            val parsed = parseExplainPayload(
                rawContent = result.translatedText,
                redactedCount = result.redactedTokenCount,
            ) ?: return Result.failure(IllegalStateException("AI 返回内容为空"))

            synchronized(cacheLock) {
                lruCache[cacheKey] = parsed.copy(fromCache = false)
            }
            Result.success(parsed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiHttpException) {
            val msg = when (e.code) {
                401, 403 -> "密钥无效或无访问权限（HTTP ${e.code}）"
                429 -> "请求过于频繁，请稍后再试（HTTP 429）"
                else -> "AI 服务暂不可用（HTTP ${e.code}）"
            }
            Result.failure(IllegalStateException(msg))
        } catch (e: Throwable) {
            val rawMsg = e.message?.takeIf { it.isNotBlank() }
            val safeMsg = if (rawMsg != null && apiKey.isNotEmpty()) {
                rawMsg.replace(apiKey, "***")
            } else {
                rawMsg
            }
            Result.failure(
                IllegalStateException(
                    if (safeMsg.isNullOrBlank()) "网络不可用，已保持离线阅读" else "AI 请求失败：$safeMsg",
                ),
            )
        }
    }

    private class AiHttpException(val code: Int) : RuntimeException("HTTP $code")

    private fun isValidHttpUrl(urlStr: String): Boolean {
        val uri = runCatching { URI(urlStr) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    private fun buildUserPrompt(word: String, source: String, sentence: String): String = buildString {
        if (word.isNotEmpty()) {
            append("目标词：").append(word)
        }
        if (source.isNotEmpty()) {
            if (isNotEmpty()) append('\n')
            append("原文对应：").append(source)
        }
        if (sentence.isNotEmpty()) {
            if (isNotEmpty()) append('\n')
            append("所在原句：").append(sentence)
        }
    }

    private fun buildProviderRequest(
        provider: String,
        baseUrl: String,
        model: String,
        apiKey: String,
        userPrompt: String,
    ): AiHttpRequest = when (provider) {
        MixReadPrefs.AI_PROVIDER_GEMINI -> buildGeminiRequest(baseUrl, model, apiKey, userPrompt)
        else -> buildOpenAiCompatibleRequest(provider, baseUrl, model, apiKey, userPrompt)
    }

    private fun buildOpenAiCompatibleRequest(
        provider: String,
        baseUrl: String,
        model: String,
        apiKey: String,
        userPrompt: String,
    ): AiHttpRequest {
        val endpoint = resolveOpenAiEndpoint(provider, baseUrl)
        val headers = LinkedHashMap<String, String>(4)
        headers["Content-Type"] = "application/json"
        headers["Accept"] = "application/json"
        if (apiKey.isNotEmpty()) {
            headers["Authorization"] = "Bearer $apiKey"
        }
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", 0.2)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", SYSTEM_PROMPT)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", userPrompt)
                        },
                    )
                },
            )
        }
        return AiHttpRequest(
            url = endpoint,
            method = "POST",
            headers = headers,
            body = payload.toString(),
        )
    }

    private fun resolveOpenAiEndpoint(provider: String, baseUrl: String): String {
        val trimmed = baseUrl.trimEnd('/')
        if (trimmed.endsWith("/chat/completions", ignoreCase = true)) {
            return trimmed
        }
        if (provider == MixReadPrefs.AI_PROVIDER_OLLAMA) {
            val uri = runCatching { URI(trimmed) }.getOrNull()
            val path = uri?.path?.trimEnd('/').orEmpty()
            if (path.isEmpty()) {
                return "$trimmed/v1/chat/completions"
            }
        }
        return "$trimmed/chat/completions"
    }

    private fun buildGeminiRequest(
        baseUrl: String,
        model: String,
        apiKey: String,
        userPrompt: String,
    ): AiHttpRequest {
        val trimmed = baseUrl.trimEnd('/')
        val endpoint = if (":generateContent" in trimmed) {
            trimmed
        } else {
            val modelPath = if (model.startsWith("models/")) model else "models/$model"
            "$trimmed/$modelPath:generateContent"
        }
        val headers = LinkedHashMap<String, String>(4)
        headers["Content-Type"] = "application/json"
        headers["Accept"] = "application/json"
        if (apiKey.isNotEmpty()) {
            headers["x-goog-api-key"] = apiKey
        }
        val payload = buildJsonObject {
            put(
                "systemInstruction",
                buildJsonObject {
                    put(
                        "parts",
                        buildJsonArray {
                            add(buildJsonObject { put("text", SYSTEM_PROMPT) })
                        },
                    )
                },
            )
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", userPrompt) })
                                },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", 0.2)
                },
            )
        }
        return AiHttpRequest(
            url = endpoint,
            method = "POST",
            headers = headers,
            body = payload.toString(),
        )
    }

    private fun extractProviderContent(provider: String, responseBody: String): String? {
        val trimmed = responseBody.trim()
        if (trimmed.isEmpty()) return null
        val root = runCatching { jsonParser.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return trimmed

        return when (provider) {
            MixReadPrefs.AI_PROVIDER_GEMINI -> extractGeminiContent(root)
            else -> extractOpenAiContent(root)
        }
    }

    private fun extractOpenAiContent(root: JsonObject): String? {
        val choices = root["choices"] as? JsonArray ?: return null
        val first = choices.firstOrNull() as? JsonObject ?: return null
        val message = first["message"] as? JsonObject ?: return null
        val contentElem = message["content"] ?: return null
        val extracted = when (contentElem) {
            is JsonPrimitive -> contentElem.contentOrNull
            is JsonArray -> contentElem.mapNotNull { item ->
                (item as? JsonObject)?.stringField("text")
            }.joinToString("\n")
            else -> null
        }
        return extracted?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractGeminiContent(root: JsonObject): String? {
        val candidates = root["candidates"] as? JsonArray ?: return null
        val first = candidates.firstOrNull() as? JsonObject ?: return null
        val content = first["content"] as? JsonObject ?: return null
        val parts = content["parts"] as? JsonArray ?: return null
        val joined = parts.mapNotNull { part ->
            (part as? JsonObject)?.stringField("text")
        }.joinToString("\n").trim()
        return joined.takeIf { it.isNotEmpty() }
    }

    internal fun parseExplainPayload(rawContent: String, redactedCount: Int): AiWordExplain? {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) return null

        val jsonObj = extractJsonObject(trimmed)
        if (jsonObj != null) {
            val contextMeaning = jsonObj.stringField("contextMeaning")
                ?: jsonObj.stringField("context_meaning")
                ?: ""
            val nuance = jsonObj.stringField("nuance") ?: ""
            val etymology = jsonObj.stringField("etymology") ?: ""
            if (contextMeaning.isNotBlank()) {
                return AiWordExplain(
                    contextMeaning = contextMeaning,
                    nuance = nuance,
                    etymology = etymology,
                    fromCache = false,
                    redactedCount = redactedCount,
                )
            }
        }

        // Graceful plain-text fallback when model ignores JSON formatting.
        return AiWordExplain(
            contextMeaning = trimmed,
            nuance = "",
            etymology = "",
            fromCache = false,
            redactedCount = redactedCount,
        )
    }

    private fun extractJsonObject(text: String): JsonObject? {
        val candidates = ArrayList<String>(3)
        FENCED_JSON_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()?.let {
            if (it.isNotEmpty()) candidates.add(it)
        }
        candidates.add(text)
        val firstBrace = text.indexOf('{')
        val lastBrace = text.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            candidates.add(text.substring(firstBrace, lastBrace + 1))
        }
        for (candidate in candidates) {
            val parsed = runCatching { jsonParser.parseToJsonElement(candidate) as? JsonObject }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()
}
