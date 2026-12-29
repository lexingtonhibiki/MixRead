package io.mixread.source.model

import io.mixread.source.rule.RuleSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Common metadata contract exposed by a book source to the rule and HTTP engine.
 * Kept free of Room, Koin, Parcelable, and Gson dependencies.
 */
interface BaseSource {
    val jsLib: String?
    val enabledCookieJar: Boolean?
    val concurrentRate: String?
    val header: String?
    val loginUrl: String?
    val loginUi: String?

    fun getTag(): String
    fun getKey(): String
}

/**
 * Full 33-column Legado-compatible book source model (schema v90..v131 identical).
 *
 * Column alignment (see board #88):
 * - 17 plain-text columns (including raw `homepageModules` string, never parsed as a rule object)
 * - 5 boolean columns (`enabled`, `enabledExplore`, `enabledCookieJar?`, `eventListener`, `customButton`)
 * - 5 integer columns (`bookSourceType`, `customOrder`, `lastUpdateTime`, `respondTime`, `weight`)
 * - 6 embedded rule columns (`ruleExplore`, `ruleSearch`, `ruleBookInfo`, `ruleToc`, `ruleContent`, `ruleReview`)
 */
@Serializable
data class BookSource(
    // 1. Primary key URL
    val bookSourceUrl: String = "",
    // 2. Display name
    val bookSourceName: String = "",
    // 3. Group(s), comma separated
    val bookSourceGroup: String? = null,
    // 4. 0=text, 1=audio, 2=image, 3=file, 4=video
    val bookSourceType: Int = 0,
    // 5. Detail page URL regex
    val bookUrlPattern: String? = null,
    // 6. Manual sort order
    val customOrder: Int = 0,
    // 7. Enabled flag
    val enabled: Boolean = true,
    // 8. Explore enabled flag
    val enabledExplore: Boolean = true,
    // 9. JS library
    override val jsLib: String? = null,
    // 10. Nullable CookieJar flag (SQLite NULL -> null)
    override val enabledCookieJar: Boolean? = true,
    // 11. Concurrency limit string (e.g. "1000" or "2/1000")
    override val concurrentRate: String? = null,
    // 12. HTTP headers JSON or JS
    override val header: String? = null,
    // 13. Login URL
    override val loginUrl: String? = null,
    // 14. Login UI JSON
    override val loginUi: String? = null,
    // 15. Login check JS
    val loginCheckJs: String? = null,
    // 16. Cover decode JS
    val coverDecodeJs: String? = null,
    // 17. Source comment
    val bookSourceComment: String? = null,
    // 18. Custom variable comment
    val variableComment: String? = null,
    // 19. Last update epoch millis
    val lastUpdateTime: Long = 0L,
    // 20. Measured response time millis
    val respondTime: Long = DEFAULT_RESPOND_TIME_MS,
    // 21. Weight for sorting
    val weight: Int = 0,
    // 22. Explore URL template
    val exploreUrl: String? = null,
    // 23. Explore filter rules
    val exploreScreen: String? = null,
    // 24. Explore parse rule object
    val ruleExplore: ExploreRule? = null,
    // 25. Search URL template
    val searchUrl: String? = null,
    // 26. Search parse rule object
    val ruleSearch: SearchRule? = null,
    // 27. Book info parse rule object
    val ruleBookInfo: BookInfoRule? = null,
    // 28. TOC parse rule object
    val ruleToc: TocRule? = null,
    // 29. Chapter content parse rule object
    val ruleContent: ContentRule? = null,
    // 30. Paragraph review rule object (always serialized as JSON null per #88)
    val ruleReview: ReviewRule? = null,
    // 31. Event listener flag
    val eventListener: Boolean = false,
    // 32. Custom button flag
    val customButton: Boolean = false,
    // 33. Raw homepage modules JSON string (kept verbatim, never unwrapped)
    val homepageModules: String? = null,
) : BaseSource, RuleSource {

    override fun getSourceType(): Int = bookSourceType

    @Transient
    var temporaryVariable: String? = null

    override fun getTag(): String = bookSourceName

    override fun getKey(): String = bookSourceUrl

    fun displayNameWithGroup(): String =
        if (bookSourceGroup.isNullOrBlank()) bookSourceName else "$bookSourceName ($bookSourceGroup)"

    fun groups(): Set<String> =
        bookSourceGroup
            ?.split(',', ';', '，', '；', '\n')
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?.toCollection(LinkedHashSet())
            ?: emptySet()

    fun hasGroup(group: String): Boolean = group.trim() in groups()

    fun addGroup(rawGroups: String): BookSource {
        val merged = LinkedHashSet(groups())
        rawGroups.split(',', ';', '，', '；', '\n')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .forEach(merged::add)
        return copy(bookSourceGroup = merged.joinToString(",").ifEmpty { null })
    }

    fun removeGroup(rawGroups: String): BookSource {
        val toRemove = rawGroups.split(',', ';', '，', '；', '\n')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()
        val remaining = groups().filterNot { it in toRemove }
        return copy(bookSourceGroup = remaining.joinToString(",").ifEmpty { null })
    }

    fun getCheckKeyword(default: String): String {
        val candidate = ruleSearch?.checkKeyWord
        return if (!candidate.isNullOrBlank() &&
            !candidate.contains("http") &&
            !candidate.contains("::") &&
            !candidate.contains("++") &&
            !candidate.contains("--")
        ) {
            candidate
        } else {
            default
        }
    }

    fun effectiveSearchRule(): SearchRule = ruleSearch ?: SearchRule()
    fun effectiveExploreRule(): ExploreRule = ruleExplore ?: ExploreRule()
    fun effectiveBookInfoRule(): BookInfoRule = ruleBookInfo ?: BookInfoRule()
    fun effectiveTocRule(): TocRule = ruleToc ?: TocRule()
    fun effectiveContentRule(): ContentRule = ruleContent ?: ContentRule()

    /** Content-level equality ignoring runtime metrics (`lastUpdateTime`, `respondTime`, `weight`). */
    fun contentEquals(other: BookSource): Boolean =
        sameText(bookSourceUrl, other.bookSourceUrl) &&
            sameText(bookSourceName, other.bookSourceName) &&
            sameText(bookSourceGroup, other.bookSourceGroup) &&
            bookSourceType == other.bookSourceType &&
            sameText(bookUrlPattern, other.bookUrlPattern) &&
            customOrder == other.customOrder &&
            enabled == other.enabled &&
            enabledExplore == other.enabledExplore &&
            enabledCookieJar == other.enabledCookieJar &&
            sameText(jsLib, other.jsLib) &&
            sameText(concurrentRate, other.concurrentRate) &&
            sameText(header, other.header) &&
            sameText(loginUrl, other.loginUrl) &&
            sameText(loginUi, other.loginUi) &&
            sameText(loginCheckJs, other.loginCheckJs) &&
            sameText(coverDecodeJs, other.coverDecodeJs) &&
            sameText(bookSourceComment, other.bookSourceComment) &&
            sameText(variableComment, other.variableComment) &&
            sameText(exploreUrl, other.exploreUrl) &&
            sameText(exploreScreen, other.exploreScreen) &&
            sameText(searchUrl, other.searchUrl) &&
            eventListener == other.eventListener &&
            customButton == other.customButton &&
            sameText(homepageModules, other.homepageModules) &&
            effectiveExploreRule() == other.effectiveExploreRule() &&
            effectiveSearchRule() == other.effectiveSearchRule() &&
            effectiveBookInfoRule() == other.effectiveBookInfoRule() &&
            effectiveTocRule() == other.effectiveTocRule() &&
            effectiveContentRule() == other.effectiveContentRule()

    private fun sameText(a: String?, b: String?): Boolean =
        a == b || (a.isNullOrEmpty() && b.isNullOrEmpty())

    companion object {
        const val DEFAULT_RESPOND_TIME_MS: Long = 180_000L
        const val TYPE_TEXT: Int = 0
        const val TYPE_AUDIO: Int = 1
        const val TYPE_IMAGE: Int = 2
        const val TYPE_FILE: Int = 3
        const val TYPE_VIDEO: Int = 4

        /** Exact 33 column names aligned with SQLite `book_sources` v90..v131 (board #88). */
        val COLUMN_NAMES_33: List<String> = listOf(
            "bookSourceUrl",
            "bookSourceName",
            "bookSourceGroup",
            "bookSourceType",
            "bookUrlPattern",
            "customOrder",
            "enabled",
            "enabledExplore",
            "jsLib",
            "enabledCookieJar",
            "concurrentRate",
            "header",
            "loginUrl",
            "loginUi",
            "loginCheckJs",
            "coverDecodeJs",
            "bookSourceComment",
            "variableComment",
            "lastUpdateTime",
            "respondTime",
            "weight",
            "exploreUrl",
            "exploreScreen",
            "ruleExplore",
            "searchUrl",
            "ruleSearch",
            "ruleBookInfo",
            "ruleToc",
            "ruleContent",
            "ruleReview",
            "eventListener",
            "customButton",
            "homepageModules",
        )
    }
}

data class BookSourceImportError(
    val index: Int,
    val bookSourceUrl: String? = null,
    val bookSourceName: String? = null,
    val reason: String,
    val field: String? = null,
)

data class BookSourceImportReport(
    val totalCount: Int,
    val sources: List<BookSource>,
    val errors: List<BookSourceImportError>,
    val warnings: List<String> = emptyList(),
) {
    val importedCount: Int get() = sources.size
    val errorCount: Int get() = errors.size
    val hasErrors: Boolean get() = errors.isNotEmpty()
}

/**
 * Tolerant, zero-Gson `kotlinx.serialization.json` codec for [BookSource].
 *
 * Design guarantees:
 * - Tolerates boolean/integer/string coercion (e.g. `enabled=1`, `isPrivate=0`, `enabledCookieJar=null`).
 * - Never double-escapes embedded rule objects when encoding; accepts either JSON objects or
 *   legacy stringified JSON objects when decoding.
 * - Preserves `homepageModules` as a raw `String?` (never parsed into a rule object).
 * - Always encodes `ruleReview` as JSON `null` per board #88.
 * - Reports every malformed entry with an explicit count and index instead of silently dropping it.
 */
object BookSourceJsonCodec {
    private const val UTF8_BOM = '\uFEFF'

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private val prettyJson: Json = Json(json) {
        prettyPrint = true
    }

    fun decodeList(rawJson: String): BookSourceImportReport {
        val cleaned = rawJson.removePrefix(UTF8_BOM.toString()).trim()
        if (cleaned.isEmpty()) {
            return BookSourceImportReport(
                totalCount = 0,
                sources = emptyList(),
                errors = listOf(BookSourceImportError(index = -1, reason = "书源 JSON 内容为空")),
            )
        }
        val root = try {
            json.parseToJsonElement(cleaned)
        } catch (e: Exception) {
            return BookSourceImportReport(
                totalCount = 0,
                sources = emptyList(),
                errors = listOf(
                    BookSourceImportError(
                        index = -1,
                        reason = "JSON 语法错误: ${e.message ?: e::class.simpleName}",
                    ),
                ),
            )
        }

        val items: List<JsonElement> = when (root) {
            is JsonArray -> root
            is JsonObject -> listOf(root)
            else -> return BookSourceImportReport(
                totalCount = 1,
                sources = emptyList(),
                errors = listOf(BookSourceImportError(index = 0, reason = "顶层必须为 JSON 数组或对象")),
            )
        }

        val sources = ArrayList<BookSource>(items.size)
        val errors = ArrayList<BookSourceImportError>()
        val warnings = ArrayList<String>()

        items.forEachIndexed { index, element ->
            if (element !is JsonObject) {
                errors += BookSourceImportError(
                    index = index,
                    reason = "第 ${index + 1} 项不是 JSON 对象",
                )
                return@forEachIndexed
            }
            decodeSingleObject(element, index, warnings)
                .onSuccess { sources += it }
                .onFailure { err ->
                    val url = element.tolerantString("bookSourceUrl")
                    val name = element.tolerantString("bookSourceName")
                    errors += BookSourceImportError(
                        index = index,
                        bookSourceUrl = url,
                        bookSourceName = name,
                        reason = err.message ?: err::class.simpleName.orEmpty(),
                    )
                }
        }

        return BookSourceImportReport(
            totalCount = items.size,
            sources = sources,
            errors = errors,
            warnings = warnings,
        )
    }

    fun decodeSingle(rawJson: String): Result<BookSource> {
        val report = decodeList(rawJson)
        val first = report.sources.firstOrNull()
        return if (first != null && report.errorCount == 0) {
            Result.success(first)
        } else {
            val message = report.errors.firstOrNull()?.reason ?: "无法解析书源对象"
            Result.failure(IllegalArgumentException(message))
        }
    }

    fun encodeSingle(source: BookSource, pretty: Boolean = false): String {
        val formatter = if (pretty) prettyJson else json
        return formatter.encodeToString(JsonObject.serializer(), toJsonObject(source))
    }

    fun encodeList(sources: List<BookSource>, pretty: Boolean = false): String {
        val formatter = if (pretty) prettyJson else json
        val array = buildJsonArray {
            for (source in sources) {
                add(toJsonObject(source))
            }
        }
        return formatter.encodeToString(JsonArray.serializer(), array)
    }

    fun toJsonObject(source: BookSource): JsonObject = buildJsonObject {
        put("bookSourceUrl", source.bookSourceUrl)
        put("bookSourceName", source.bookSourceName)
        putNullableString("bookSourceGroup", source.bookSourceGroup)
        put("bookSourceType", source.bookSourceType)
        putNullableString("bookUrlPattern", source.bookUrlPattern)
        put("customOrder", source.customOrder)
        put("enabled", source.enabled)
        put("enabledExplore", source.enabledExplore)
        putNullableString("jsLib", source.jsLib)
        if (source.enabledCookieJar == null) {
            put("enabledCookieJar", JsonNull)
        } else {
            put("enabledCookieJar", source.enabledCookieJar)
        }
        putNullableString("concurrentRate", source.concurrentRate)
        putNullableString("header", source.header)
        putNullableString("loginUrl", source.loginUrl)
        putNullableString("loginUi", source.loginUi)
        putNullableString("loginCheckJs", source.loginCheckJs)
        putNullableString("coverDecodeJs", source.coverDecodeJs)
        putNullableString("bookSourceComment", source.bookSourceComment)
        putNullableString("variableComment", source.variableComment)
        put("lastUpdateTime", source.lastUpdateTime)
        put("respondTime", source.respondTime)
        put("weight", source.weight)
        putNullableString("exploreUrl", source.exploreUrl)
        putNullableString("exploreScreen", source.exploreScreen)
        putRule("ruleExplore", source.ruleExplore, ExploreRule.serializer())
        putNullableString("searchUrl", source.searchUrl)
        putRule("ruleSearch", source.ruleSearch, SearchRule.serializer())
        putRule("ruleBookInfo", source.ruleBookInfo, BookInfoRule.serializer())
        putRule("ruleToc", source.ruleToc, TocRule.serializer())
        putRule("ruleContent", source.ruleContent, ContentRule.serializer())
        // Per board #88: ruleReview is always serialized as JSON null.
        put("ruleReview", JsonNull)
        put("eventListener", source.eventListener)
        put("customButton", source.customButton)
        // Per board #88: homepageModules stays a raw String? (never unwrapped into a JSON array).
        putNullableString("homepageModules", source.homepageModules)
    }

    /** Serializes a single rule object to a compact JSON string (for Room TEXT columns). */
    fun encodeExploreRule(rule: ExploreRule?): String = encodeRuleColumn(rule, ExploreRule.serializer())
    fun encodeSearchRule(rule: SearchRule?): String = encodeRuleColumn(rule, SearchRule.serializer())
    fun encodeBookInfoRule(rule: BookInfoRule?): String = encodeRuleColumn(rule, BookInfoRule.serializer())
    fun encodeTocRule(rule: TocRule?): String = encodeRuleColumn(rule, TocRule.serializer())
    fun encodeContentRule(rule: ContentRule?): String = encodeRuleColumn(rule, ContentRule.serializer())

    fun decodeExploreRule(raw: String?): ExploreRule? = decodeRuleColumn(raw, ExploreRule.serializer())
    fun decodeSearchRule(raw: String?): SearchRule? = decodeRuleColumn(raw, SearchRule.serializer())
    fun decodeBookInfoRule(raw: String?): BookInfoRule? = decodeRuleColumn(raw, BookInfoRule.serializer())
    fun decodeTocRule(raw: String?): TocRule? = decodeRuleColumn(raw, TocRule.serializer())
    fun decodeContentRule(raw: String?): ContentRule? = decodeRuleColumn(raw, ContentRule.serializer())

    private fun <T> encodeRuleColumn(
        value: T?,
        serializer: kotlinx.serialization.KSerializer<T>,
    ): String = if (value == null) "null" else json.encodeToString(serializer, value)

    private fun <T> decodeRuleColumn(
        raw: String?,
        serializer: kotlinx.serialization.KSerializer<T>,
    ): T? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        val element = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return null
        return decodeRuleElement(element, serializer, "rule", -1, null)
    }

    private fun decodeSingleObject(
        obj: JsonObject,
        index: Int,
        warnings: MutableList<String>,
    ): Result<BookSource> = runCatching {
        val url = obj.tolerantString("bookSourceUrl")?.trim().orEmpty()
        require(url.isNotEmpty()) { "缺少必填字段 bookSourceUrl" }
        val name = obj.tolerantString("bookSourceName")?.trim().orEmpty()
        require(name.isNotEmpty()) { "缺少必填字段 bookSourceName" }

        val source = BookSource(
            bookSourceUrl = url,
            bookSourceName = name,
            bookSourceGroup = obj.tolerantString("bookSourceGroup"),
            bookSourceType = obj.tolerantInt("bookSourceType", 0),
            bookUrlPattern = obj.tolerantString("bookUrlPattern"),
            customOrder = obj.tolerantInt("customOrder", 0),
            enabled = obj.tolerantBoolean("enabled", default = true),
            enabledExplore = obj.tolerantBoolean("enabledExplore", default = true),
            jsLib = obj.tolerantString("jsLib"),
            enabledCookieJar = obj.tolerantNullableBoolean("enabledCookieJar", absentDefault = true),
            concurrentRate = obj.tolerantString("concurrentRate"),
            header = obj.tolerantRawOrString("header"),
            loginUrl = obj.tolerantString("loginUrl"),
            loginUi = obj.tolerantRawOrString("loginUi"),
            loginCheckJs = obj.tolerantString("loginCheckJs"),
            coverDecodeJs = obj.tolerantString("coverDecodeJs"),
            bookSourceComment = obj.tolerantString("bookSourceComment"),
            variableComment = obj.tolerantString("variableComment"),
            lastUpdateTime = obj.tolerantLong("lastUpdateTime", 0L),
            respondTime = obj.tolerantLong("respondTime", BookSource.DEFAULT_RESPOND_TIME_MS),
            weight = obj.tolerantInt("weight", 0),
            exploreUrl = obj.tolerantString("exploreUrl"),
            exploreScreen = obj.tolerantString("exploreScreen"),
            ruleExplore = obj.decodeRuleField("ruleExplore", ExploreRule.serializer(), index, warnings),
            searchUrl = obj.tolerantString("searchUrl"),
            ruleSearch = obj.decodeRuleField("ruleSearch", SearchRule.serializer(), index, warnings),
            ruleBookInfo = obj.decodeRuleField("ruleBookInfo", BookInfoRule.serializer(), index, warnings),
            ruleToc = obj.decodeRuleField("ruleToc", TocRule.serializer(), index, warnings),
            ruleContent = obj.decodeRuleField("ruleContent", ContentRule.serializer(), index, warnings),
            // Per board #88: ruleReview is normalized to null.
            ruleReview = null,
            eventListener = obj.tolerantBoolean("eventListener", default = false),
            customButton = obj.tolerantBoolean("customButton", default = false),
            // Per board #88: keep homepageModules as raw String? verbatim.
            homepageModules = obj.tolerantRawOrString("homepageModules"),
        )
        source
    }

    private fun <T> JsonObject.decodeRuleField(
        key: String,
        serializer: kotlinx.serialization.KSerializer<T>,
        index: Int,
        warnings: MutableList<String>,
    ): T? {
        val element = this[key] ?: return null
        return decodeRuleElement(element, serializer, key, index, warnings)
    }

    private fun <T> decodeRuleElement(
        element: JsonElement,
        serializer: kotlinx.serialization.KSerializer<T>,
        fieldName: String,
        index: Int,
        warnings: MutableList<String>?,
    ): T? {
        return when (element) {
            is JsonNull -> null
            is JsonObject -> {
                val normalized = normalizeRuleObjectStrings(element)
                json.decodeFromJsonElement(serializer, normalized)
            }
            is JsonPrimitive -> {
                if (!element.isString) {
                    error("字段 $fieldName 必须为 JSON 对象或 null，实际为 ${element.content}")
                }
                val text = element.content.trim()
                if (text.isEmpty() || text.equals("null", ignoreCase = true)) {
                    null
                } else {
                    val inner = runCatching { json.parseToJsonElement(text) }.getOrElse {
                        error("字段 $fieldName 为非法 JSON 字符串: ${it.message}")
                    }
                    if (inner is JsonObject) {
                        warnings?.add("第 ${index + 1} 条书源字段 $fieldName 为字符串化对象，已自动解包")
                        json.decodeFromJsonElement(serializer, normalizeRuleObjectStrings(inner))
                    } else if (inner is JsonNull) {
                        null
                    } else {
                        error("字段 $fieldName 解包后不是 JSON 对象")
                    }
                }
            }
            else -> error("字段 $fieldName 必须为 JSON 对象或 null")
        }
    }

    /**
     * Legado rules occasionally encode primitive booleans or numbers inside rule string fields
     * (e.g. `canReName: false`). Converting primitive non-null scalars to their string content
     * prevents `kotlinx.serialization` from failing on strict `String?` properties.
     */
    private fun normalizeRuleObjectStrings(obj: JsonObject): JsonObject = buildJsonObject {
        for ((k, v) in obj) {
            when (v) {
                is JsonNull -> put(k, JsonNull)
                is JsonPrimitive -> if (v.isString) put(k, v) else put(k, JsonPrimitive(v.content))
                else -> put(k, JsonPrimitive(v.toString()))
            }
        }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableString(
        key: String,
        value: String?,
    ) {
        if (value == null) put(key, JsonNull) else put(key, value)
    }

    private fun <T> kotlinx.serialization.json.JsonObjectBuilder.putRule(
        key: String,
        value: T?,
        serializer: kotlinx.serialization.KSerializer<T>,
    ) {
        if (value == null) {
            put(key, JsonNull)
        } else {
            val encoded = json.encodeToJsonElement(serializer, value).jsonObject
            put(key, encoded)
        }
    }

    fun JsonObject.tolerantString(key: String): String? {
        val el = this[key] ?: return null
        return when (el) {
            is JsonNull -> null
            is JsonPrimitive -> el.content
            else -> el.toString()
        }
    }

    fun JsonObject.tolerantRawOrString(key: String): String? {
        val el = this[key] ?: return null
        return when (el) {
            is JsonNull -> null
            is JsonPrimitive -> if (el.isString) el.content else el.content
            else -> el.toString()
        }
    }

    fun JsonObject.tolerantBoolean(key: String, default: Boolean): Boolean {
        val el = this[key] ?: return default
        return TolerantJson.parseBoolean(el) ?: default
    }

    fun JsonObject.tolerantNullableBoolean(key: String, absentDefault: Boolean?): Boolean? {
        if (!containsKey(key)) return absentDefault
        val el = this[key] ?: return null
        if (el is JsonNull) return null
        return TolerantJson.parseBoolean(el)
            ?: error("字段 $key 无法解析为布尔值: $el")
    }

    fun JsonObject.tolerantInt(key: String, default: Int): Int {
        val el = this[key] ?: return default
        return TolerantJson.parseInt(el) ?: default
    }

    fun JsonObject.tolerantLong(key: String, default: Long): Long {
        val el = this[key] ?: return default
        return TolerantJson.parseLong(el) ?: default
    }

    fun encodePurifyRules(rules: List<PurifyRule>): String =
        json.encodeToString(ListSerializer(PurifyRule.serializer()), rules)
}

/**
 * Shared scalar coercion helpers tolerant to SQLite/Gson numeric-vs-boolean drift
 * (such as `isPrivate: 0` or `enabled: "1"`).
 */
object TolerantJson {
    fun parseBoolean(element: JsonElement?): Boolean? {
        if (element == null || element is JsonNull) return null
        if (element !is JsonPrimitive) return null
        val text = element.content.trim()
        return when {
            text.equals("true", ignoreCase = true) || text == "1" -> true
            text.equals("false", ignoreCase = true) || text == "0" -> false
            text.isEmpty() -> null
            else -> text.toDoubleOrNull()?.let { it != 0.0 }
        }
    }

    fun parseInt(element: JsonElement?): Int? {
        if (element == null || element is JsonNull) return null
        if (element !is JsonPrimitive) return null
        val text = element.content.trim()
        if (text.isEmpty()) return null
        text.toIntOrNull()?.let { return it }
        text.toLongOrNull()?.let { return it.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt() }
        text.toDoubleOrNull()?.let { if (it.isFinite()) return it.toLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt() }
        if (text.equals("true", ignoreCase = true)) return 1
        if (text.equals("false", ignoreCase = true)) return 0
        return null
    }

    fun parseLong(element: JsonElement?): Long? {
        if (element == null || element is JsonNull) return null
        if (element !is JsonPrimitive) return null
        val text = element.content.trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { return it }
        text.toDoubleOrNull()?.let { if (it.isFinite()) return it.toLong() }
        if (text.equals("true", ignoreCase = true)) return 1L
        if (text.equals("false", ignoreCase = true)) return 0L
        return null
    }
}
