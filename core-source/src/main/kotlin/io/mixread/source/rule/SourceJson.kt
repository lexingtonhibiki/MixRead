package io.mixread.source.rule

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.Wrapper

/**
 * Pure kotlinx.serialization.json helper replacing Gson for book-source rules,
 * URL options, and `@put:{...}` maps. Handles lenient JS-style JSON safely.
 */
@Suppress("unused")
object SourceJson {

    val strictJson: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        encodeDefaults = false
        explicitNulls = false
    }

    val lenientJson: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        allowTrailingComma = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun isJson(text: String?): Boolean = isJsonObject(text) || isJsonArray(text)

    fun isJsonObject(text: String?): Boolean {
        val trimmed = text?.trim() ?: return false
        return trimmed.length >= 2 && trimmed.startsWith('{') && trimmed.endsWith('}')
    }

    fun isJsonArray(text: String?): Boolean {
        val trimmed = text?.trim() ?: return false
        return trimmed.length >= 2 && trimmed.startsWith('[') && trimmed.endsWith(']')
    }

    fun isXml(text: String?): Boolean {
        val trimmed = text?.trim() ?: return false
        return trimmed.startsWith('<') && trimmed.endsWith('>')
    }

    fun parseElementStrict(raw: String?): JsonElement? {
        if (raw.isNullOrBlank()) return null
        return runCatching { strictJson.parseToJsonElement(raw.trim()) }.getOrNull()
    }

    fun parseElementLenient(raw: String?): JsonElement? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        runCatching { return strictJson.parseToJsonElement(trimmed) }
        runCatching { return lenientJson.parseToJsonElement(trimmed) }
        val normalized = normalizeLenientJson(trimmed)
        return runCatching { lenientJson.parseToJsonElement(normalized) }.getOrNull()
    }

    fun parseMapStrict(raw: String?): Map<String, Any?>? {
        val obj = parseElementStrict(raw) as? JsonObject ?: return null
        return obj.toAnyMap()
    }

    fun parseMap(raw: String?): Map<String, Any?>? {
        val obj = parseElementLenient(raw) as? JsonObject ?: return null
        return obj.toAnyMap()
    }

    fun parseStringMapStrict(raw: String?): Map<String, String>? {
        val obj = parseElementStrict(raw) as? JsonObject ?: return null
        val map = LinkedHashMap<String, String>(obj.size)
        for ((k, v) in obj) {
            if (v !is JsonNull) {
                map[k] = v.toPlainString()
            }
        }
        return map
    }

    fun parseStringMap(raw: String?): Map<String, String>? {
        val obj = parseElementLenient(raw) as? JsonObject ?: return null
        val map = LinkedHashMap<String, String>(obj.size)
        for ((k, v) in obj) {
            if (v !is JsonNull) {
                map[k] = v.toPlainString()
            }
        }
        return map
    }

    fun parseStringList(raw: String?): List<String>? {
        val arr = parseElementLenient(raw) as? JsonArray ?: return null
        return arr.mapNotNull { el -> if (el is JsonNull) null else el.toPlainString() }
    }

    fun parseMapList(raw: String?): List<Map<String, Any?>>? {
        val arr = parseElementLenient(raw) as? JsonArray ?: return null
        return arr.mapNotNull { (it as? JsonObject)?.toAnyMap() }
    }

    fun toJson(value: Any?): String = anyToJsonElement(value).toString()

    fun anyToJsonElement(value: Any?): JsonElement = when (value) {
        null, is Undefined -> JsonNull
        is JsonElement -> value
        is Wrapper -> anyToJsonElement(value.unwrap())
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is NativeObject -> {
            val map = LinkedHashMap<String, JsonElement>()
            for (id in value.ids) {
                when (id) {
                    is Int -> map[id.toString()] = anyToJsonElement(value.get(id, value))
                    is String -> map[id] = anyToJsonElement(value.get(id, value))
                    null -> continue
                    else -> {
                        val key = id.toString()
                        map[key] = anyToJsonElement(value.get(key, value))
                    }
                }
            }
            JsonObject(map)
        }
        is NativeArray -> {
            val list = ArrayList<JsonElement>(value.length.toInt())
            for (i in 0 until value.length.toInt()) {
                list.add(anyToJsonElement(value.get(i, value)))
            }
            JsonArray(list)
        }
        is Map<*, *> -> {
            val map = LinkedHashMap<String, JsonElement>(value.size)
            for ((k, v) in value) {
                if (k != null) {
                    map[k.toString()] = anyToJsonElement(v)
                }
            }
            JsonObject(map)
        }
        is Iterable<*> -> JsonArray(value.map { anyToJsonElement(it) })
        is Array<*> -> JsonArray(value.map { anyToJsonElement(it) })
        else -> JsonPrimitive(value.toString())
    }

    fun JsonObject.toAnyMap(): LinkedHashMap<String, Any?> {
        val result = LinkedHashMap<String, Any?>(size)
        for ((k, v) in this) {
            result[k] = v.toAnyValue()
        }
        return result
    }

    fun JsonElement.toAnyValue(): Any? = when (this) {
        is JsonNull -> null
        is JsonPrimitive -> {
            if (isString) {
                content
            } else {
                booleanOrNull ?: longOrNull ?: doubleOrNull ?: content
            }
        }
        is JsonObject -> toAnyMap()
        is JsonArray -> map { it.toAnyValue() }
    }

    fun JsonElement.toPlainString(): String = when (this) {
        is JsonNull -> ""
        is JsonPrimitive -> content
        else -> toString()
    }

    /**
     * Converts common non-standard JS object literals (single-quoted strings,
     * unquoted ASCII keys) into valid JSON without pulling in Gson.
     */
    internal fun normalizeLenientJson(input: String): String {
        val sb = StringBuilder(input.length + 16)
        var i = 0
        val len = input.length
        while (i < len) {
            val c = input[i]
            when {
                c == '"' -> {
                    sb.append(c)
                    i++
                    while (i < len) {
                        val ch = input[i]
                        if (ch == '\\' && i + 1 < len) {
                            sb.append(ch).append(input[i + 1])
                            i += 2
                        } else if (ch == '"') {
                            sb.append(ch)
                            i++
                            break
                        } else {
                            sb.append(escapeControlChar(ch))
                            i++
                        }
                    }
                }
                c == '\'' -> {
                    sb.append('"')
                    i++
                    while (i < len) {
                        val ch = input[i]
                        if (ch == '\\' && i + 1 < len) {
                            val next = input[i + 1]
                            if (next == '\'') {
                                sb.append('\'')
                            } else {
                                sb.append('\\').append(next)
                            }
                            i += 2
                        } else if (ch == '\'') {
                            sb.append('"')
                            i++
                            break
                        } else if (ch == '"') {
                            sb.append("\\\"")
                            i++
                        } else {
                            sb.append(escapeControlChar(ch))
                            i++
                        }
                    }
                }
                c.isLetter() || c == '_' || c == '$' -> {
                    val start = i
                    while (i < len && (input[i].isLetterOrDigit() || input[i] == '_' || input[i] == '-' || input[i] == '$')) {
                        i++
                    }
                    val token = input.substring(start, i)
                    var j = i
                    while (j < len && input[j].isWhitespace()) j++
                    if (j < len && input[j] == ':' && token != "true" && token != "false" && token != "null") {
                        sb.append('"').append(token).append('"')
                    } else {
                        sb.append(token)
                    }
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun escapeControlChar(ch: Char): String = when (ch) {
        '\n' -> "\\n"
        '\r' -> "\\r"
        '\t' -> "\\t"
        else -> ch.toString()
    }
}
