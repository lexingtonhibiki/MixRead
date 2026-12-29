package io.mixread.app.data.db

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class BookSourceDecodeError(
    val index: Int,
    val url: String?,
    val reason: String,
)

data class BookSourceBulkDecodeResult(
    val sources: List<BookSourceEntity>,
    val errors: List<BookSourceDecodeError>,
)

/**
 * Lossless 33-field JSON <-> [BookSourceEntity] codec powered by `kotlinx.serialization.json`.
 * - Zero Gson dependency, zero double-escaping of embedded rule objects.
 * - Tolerates boolean/integer/stringified-boolean differences (e.g. `0`/`1`/`true`/`false`/`null`).
 * - Preserves `homepageModules` strictly verbatim as a raw string or null.
 * - Reports invalid items explicitly with 1-based index rather than failing silently.
 */
object BookSourceEntityCodec {
    private val compactJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun decodeArray(rawJson: String): BookSourceBulkDecodeResult {
        val cleaned = stripBom(rawJson).trim()
        if (cleaned.isEmpty()) {
            return BookSourceBulkDecodeResult(emptyList(), emptyList())
        }
        val root = try {
            compactJson.parseToJsonElement(cleaned)
        } catch (e: Exception) {
            return BookSourceBulkDecodeResult(
                sources = emptyList(),
                errors = listOf(BookSourceDecodeError(index = 0, url = null, reason = "JSON 解析失败: ${e.message}")),
            )
        }
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> JsonArray(listOf(root))
            else -> return BookSourceBulkDecodeResult(
                sources = emptyList(),
                errors = listOf(BookSourceDecodeError(index = 0, url = null, reason = "顶层必须为书源 JSON 数组或对象")),
            )
        }

        val sources = ArrayList<BookSourceEntity>(array.size)
        val errors = mutableListOf<BookSourceDecodeError>()
        array.forEachIndexed { idx, element ->
            val obj = element as? JsonObject
            if (obj == null) {
                errors += BookSourceDecodeError(index = idx + 1, url = null, reason = "条目不是 JSON 对象")
                return@forEachIndexed
            }
            val urlHint = obj["bookSourceUrl"]?.let(::asNullableString)
            try {
                sources += decodeObject(obj)
            } catch (e: Exception) {
                errors += BookSourceDecodeError(
                    index = idx + 1,
                    url = urlHint,
                    reason = e.message ?: "书源字段无效",
                )
            }
        }
        return BookSourceBulkDecodeResult(sources = sources, errors = errors)
    }

    fun encodeArray(sources: List<BookSourceEntity>, pretty: Boolean = false): String {
        val array = buildJsonArray {
            for (src in sources) {
                add(encodeObject(src))
            }
        }
        val formatter = if (pretty) prettyJson else compactJson
        return formatter.encodeToString(JsonArray.serializer(), array)
    }

    fun decodeObject(obj: JsonObject): BookSourceEntity {
        val url = asNullableString(obj["bookSourceUrl"])?.trim().orEmpty()
        require(url.isNotEmpty()) { "bookSourceUrl 不能为空" }
        val name = asNullableString(obj["bookSourceName"])?.trim().orEmpty()
        require(name.isNotEmpty()) { "bookSourceName 不能为空" }

        return BookSourceEntity(
            bookSourceUrl = url,
            bookSourceName = name,
            bookSourceGroup = asNullableString(obj["bookSourceGroup"]),
            bookSourceType = asInt(obj["bookSourceType"], 0),
            bookUrlPattern = asNullableString(obj["bookUrlPattern"]),
            customOrder = asInt(obj["customOrder"], 0),
            enabled = asBoolean(obj["enabled"], defaultValue = true),
            enabledExplore = asBoolean(obj["enabledExplore"], defaultValue = true),
            jsLib = asNullableString(obj["jsLib"]),
            enabledCookieJar = asNullableBoolean(obj["enabledCookieJar"]),
            concurrentRate = asNullableString(obj["concurrentRate"]),
            header = asNullableString(obj["header"]),
            loginUrl = asNullableString(obj["loginUrl"]),
            loginUi = asNullableString(obj["loginUi"]),
            loginCheckJs = asNullableString(obj["loginCheckJs"]),
            coverDecodeJs = asNullableString(obj["coverDecodeJs"]),
            bookSourceComment = asNullableString(obj["bookSourceComment"]),
            variableComment = asNullableString(obj["variableComment"]),
            lastUpdateTime = asLong(obj["lastUpdateTime"], 0L),
            respondTime = asLong(obj["respondTime"], BookSourceEntity.DEFAULT_RESPOND_TIME_MS),
            weight = asInt(obj["weight"], 0),
            exploreUrl = asNullableString(obj["exploreUrl"]),
            exploreScreen = asNullableString(obj["exploreScreen"]),
            ruleExplore = asRuleJsonString(obj["ruleExplore"]),
            searchUrl = asNullableString(obj["searchUrl"]),
            ruleSearch = asRuleJsonString(obj["ruleSearch"]),
            ruleBookInfo = asRuleJsonString(obj["ruleBookInfo"]),
            ruleToc = asRuleJsonString(obj["ruleToc"]),
            ruleContent = asRuleJsonString(obj["ruleContent"]),
            ruleReview = asRuleJsonString(obj["ruleReview"]),
            eventListener = asBoolean(obj["eventListener"], defaultValue = false),
            customButton = asBoolean(obj["customButton"], defaultValue = false),
            // Strictly raw text or null; never JSON-decoded.
            homepageModules = asRawStringOrNull(obj["homepageModules"]),
        )
    }

    fun encodeObject(src: BookSourceEntity): JsonObject = buildJsonObject {
        put("bookSourceUrl", src.bookSourceUrl)
        put("bookSourceName", src.bookSourceName)
        putNullableString("bookSourceGroup", src.bookSourceGroup)
        put("bookSourceType", src.bookSourceType)
        putNullableString("bookUrlPattern", src.bookUrlPattern)
        put("customOrder", src.customOrder)
        put("enabled", src.enabled)
        put("enabledExplore", src.enabledExplore)
        putNullableString("jsLib", src.jsLib)
        if (src.enabledCookieJar == null) put("enabledCookieJar", JsonNull) else put("enabledCookieJar", src.enabledCookieJar)
        putNullableString("concurrentRate", src.concurrentRate)
        putNullableString("header", src.header)
        putNullableString("loginUrl", src.loginUrl)
        putNullableString("loginUi", src.loginUi)
        putNullableString("loginCheckJs", src.loginCheckJs)
        putNullableString("coverDecodeJs", src.coverDecodeJs)
        putNullableString("bookSourceComment", src.bookSourceComment)
        putNullableString("variableComment", src.variableComment)
        put("lastUpdateTime", src.lastUpdateTime)
        put("respondTime", src.respondTime)
        put("weight", src.weight)
        putNullableString("exploreUrl", src.exploreUrl)
        putNullableString("exploreScreen", src.exploreScreen)
        putRuleObject("ruleExplore", src.ruleExplore)
        putNullableString("searchUrl", src.searchUrl)
        putRuleObject("ruleSearch", src.ruleSearch)
        putRuleObject("ruleBookInfo", src.ruleBookInfo)
        putRuleObject("ruleToc", src.ruleToc)
        putRuleObject("ruleContent", src.ruleContent)
        putRuleObject("ruleReview", src.ruleReview)
        put("eventListener", src.eventListener)
        put("customButton", src.customButton)
        // Verbatim raw string or null.
        putNullableString("homepageModules", src.homepageModules)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableString(key: String, value: String?) {
        if (value == null) put(key, JsonNull) else put(key, value)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putRuleObject(key: String, raw: String?) {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "null") {
            put(key, JsonNull)
            return
        }
        val parsed = runCatching { compactJson.parseToJsonElement(trimmed) }.getOrNull()
        when (parsed) {
            is JsonObject -> put(key, parsed)
            is JsonNull -> put(key, JsonNull)
            else -> put(key, raw!!)
        }
    }

    private fun asRuleJsonString(element: JsonElement?): String? {
        if (element == null || element is JsonNull) return null
        return when (element) {
            is JsonObject -> compactJson.encodeToString(JsonObject.serializer(), element)
            is JsonPrimitive -> {
                val text = element.contentOrNull ?: return null
                val trimmed = text.trim()
                if (trimmed.isEmpty() || trimmed == "null") return null
                // Normalize already-stringified JSON object without losing literal strings.
                val reparsed = runCatching { compactJson.parseToJsonElement(trimmed) }.getOrNull()
                if (reparsed is JsonObject) {
                    compactJson.encodeToString(JsonObject.serializer(), reparsed)
                } else {
                    text
                }
            }
            else -> compactJson.encodeToString(JsonElement.serializer(), element)
        }
    }

    private fun asRawStringOrNull(element: JsonElement?): String? {
        if (element == null || element is JsonNull) return null
        return when (element) {
            is JsonPrimitive -> element.contentOrNull
            else -> compactJson.encodeToString(JsonElement.serializer(), element)
        }
    }

    private fun asNullableString(element: JsonElement?): String? {
        if (element == null || element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull
    }

    private fun asBoolean(element: JsonElement?, defaultValue: Boolean): Boolean =
        asNullableBoolean(element) ?: defaultValue

    private fun asNullableBoolean(element: JsonElement?): Boolean? {
        if (element == null || element is JsonNull) return null
        val p = element as? JsonPrimitive ?: return null
        p.booleanOrNull?.let { return it }
        p.intOrNull?.let { return it != 0 }
        return when (p.contentOrNull?.trim()?.lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            "null", "" -> null
            else -> null
        }
    }

    private fun asInt(element: JsonElement?, defaultValue: Int): Int {
        if (element == null || element is JsonNull) return defaultValue
        val p = element as? JsonPrimitive ?: return defaultValue
        p.intOrNull?.let { return it }
        p.longOrNull?.let { return it.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt() }
        p.booleanOrNull?.let { return if (it) 1 else 0 }
        return p.contentOrNull?.trim()?.toIntOrNull() ?: defaultValue
    }

    private fun asLong(element: JsonElement?, defaultValue: Long): Long {
        if (element == null || element is JsonNull) return defaultValue
        val p = element as? JsonPrimitive ?: return defaultValue
        p.longOrNull?.let { return it }
        p.intOrNull?.let { return it.toLong() }
        return p.contentOrNull?.trim()?.toLongOrNull() ?: defaultValue
    }

    private fun stripBom(text: String): String =
        if (text.startsWith('\uFEFF')) text.substring(1) else text
}
