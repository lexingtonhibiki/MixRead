package io.mixread.core.lexicon

import io.mixread.core.engine.MixReadRegexSafety
import io.mixread.core.model.VocabTier
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.util.Locale

enum class CustomImportFormat(val label: String) {
    AUTO("自动识别"),
    JSON_V2("MixRead JSON v2"),
    CSV("CSV"),
    TSV("TSV"),
    TEXT_RULES("纯文本规则"),
}

enum class ImportDuplicateKind {
    IN_PACK,
    OVERRIDES_BUILTIN,
    OVERRIDES_EXISTING_PACK,
}

data class ImportRowError(
    val line: Int,
    val reason: String,
)

data class ImportDuplicate(
    val line: Int,
    val source: String,
    val kind: ImportDuplicateKind,
    val detail: String,
)

@Serializable
data class CustomEntryDraft(
    val id: String,
    val source: String,
    val target: String,
    val level: Int = 1,
    val tier: Int = VocabTier.defaultTierForLevel(level),
    val partOfSpeech: String = "词",
    val meaning: String = "",
    val context: String = "word-boundary",
    val phonetic: String = "",
    val reading: String = "",
    val ipaUk: String? = null,
    val gloss: String = "",
    val priority: Int = 100,
    val isRegex: Boolean = false,
    val enabled: Boolean = true,
    val before: List<String> = emptyList(),
    val after: List<String> = emptyList(),
    val blockBefore: List<String> = emptyList(),
    val blockAfter: List<String> = emptyList(),
)

@Serializable
data class CustomPackDraft(
    val schemaVersion: Int = 2,
    val id: String,
    val version: Int = 1,
    val sourceLanguage: String = "zh",
    val targetLanguage: String = "ja",
    val domain: String = "custom",
    val displayName: String,
    val description: String = "",
    val tags: List<String> = listOf("custom"),
    val entries: List<CustomEntryDraft> = emptyList(),
    val rules: List<CustomEntryDraft> = emptyList(),
) {
    val totalItemCount: Int get() = entries.size + rules.size
}

data class CustomImportPreview(
    val detectedFormat: CustomImportFormat,
    val pack: CustomPackDraft,
    val errors: List<ImportRowError> = emptyList(),
    val duplicates: List<ImportDuplicate> = emptyList(),
    val warnings: List<String> = emptyList(),
    val skippedEmptyOrCommentLines: Int = 0,
    val packIdConflict: Boolean = false,
) {
    val entryCount: Int get() = pack.entries.size
    val ruleCount: Int get() = pack.rules.size
    val validCount: Int get() = pack.totalItemCount
    val hasValidItems: Boolean get() = validCount > 0
}

/**
 * Pure-Kotlin parser for user-supplied custom wordpacks and multilingual replacement rules.
 * Supports:
 *  - MixRead native JSON v2 (single object or array, with entries & optional rules) and strict v1 (`zh→en` only)
 *  - Generic RFC-4180 CSV / TSV (quotes, header auto-detection, positional 2/3/4 columns, BOM)
 *  - Plain text rules (`source->target`, `source→target`, `source=target`, `source\ttarget`, `#`/`//` comments)
 *  - Deduplication by source keeping the later item, 1-based error reporting, and ReDoS rejection via [MixReadRegexSafety]
 */
object MixReadCustomPackParser {
    const val MAX_ITEMS_PER_PACK = 5_000
    const val MAX_CUSTOM_PACKS = 30
    const val MAX_SOURCE_LEN = 80
    const val MAX_TARGET_LEN = 120
    const val MAX_EXTRA_LEN = 80
    const val MAX_JSON_RAW_BYTES = 2_097_152

    val RESERVED_PACK_IDS: Set<String> = setOf(
        "core-novel",
        "novel-daily",
        "exam-practice",
        "technical",
        "office-tech",
        "novel-actions",
        "novel-objects",
        "novel-genre",
        "novel-core-ext",
        "novel-genre-ext",
    )

    val idPattern = Regex("[a-z0-9][a-z0-9-]{0,47}")
    val bcp47Pattern = Regex("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*")

    private val jsonFormat = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun parse(
        rawBytes: ByteArray,
        fileNameHint: String? = null,
        requestedFormat: CustomImportFormat = CustomImportFormat.AUTO,
        overridePackName: String? = null,
        overrideSourceLanguage: String = "zh",
        overrideTargetLanguage: String = "ja",
        existingBuiltInSources: Set<String> = emptySet(),
        existingCustomPackIds: Set<String> = emptySet(),
        existingCustomSources: Map<String, String> = emptyMap(),
    ): CustomImportPreview {
        val text = try {
            val payload = if (MixReadGzipUtils.isGzip(rawBytes)) {
                MixReadGzipUtils.decompressBounded(
                    rawBytes,
                    maxCompressedBytes = MixReadGzipUtils.DEFAULT_MAX_COMPRESSED_BYTES,
                    maxDecompressedBytes = MAX_JSON_RAW_BYTES,
                )
            } else {
                if (rawBytes.size > MAX_JSON_RAW_BYTES) {
                    throw IllegalArgumentException("文件大小超过限制（最大 ${MAX_JSON_RAW_BYTES / 1024} KB）")
                }
                rawBytes
            }
            MixReadGzipUtils.decodeUtf8Strict(payload)
        } catch (e: Exception) {
            val fallbackPack = CustomPackDraft(
                id = slugifyPackId(overridePackName ?: fileNameHint.orEmpty(), overrideTargetLanguage),
                sourceLanguage = normalizeLang(overrideSourceLanguage, "zh"),
                targetLanguage = normalizeLang(overrideTargetLanguage, "ja"),
                displayName = overridePackName?.trim().orEmpty().ifEmpty { "自定义词包" },
            )
            return CustomImportPreview(
                detectedFormat = if (requestedFormat == CustomImportFormat.AUTO) CustomImportFormat.TEXT_RULES else requestedFormat,
                pack = fallbackPack,
                errors = listOf(ImportRowError(0, e.message ?: "无法解码 UTF-8 文本，请确认文件编码为 UTF-8")),
            )
        }
        return parseText(
            text = text,
            fileNameHint = fileNameHint?.removeSuffix(".gz")?.removeSuffix(".GZ"),
            requestedFormat = requestedFormat,
            overridePackName = overridePackName,
            overrideSourceLanguage = overrideSourceLanguage,
            overrideTargetLanguage = overrideTargetLanguage,
            existingBuiltInSources = existingBuiltInSources,
            existingCustomPackIds = existingCustomPackIds,
            existingCustomSources = existingCustomSources,
        )
    }

    fun parseText(
        text: String,
        fileNameHint: String? = null,
        requestedFormat: CustomImportFormat = CustomImportFormat.AUTO,
        overridePackName: String? = null,
        overrideSourceLanguage: String = "zh",
        overrideTargetLanguage: String = "ja",
        existingBuiltInSources: Set<String> = emptySet(),
        existingCustomPackIds: Set<String> = emptySet(),
        existingCustomSources: Map<String, String> = emptyMap(),
    ): CustomImportPreview {
        val cleaned = if (text.startsWith('\uFEFF')) text.substring(1) else text
        val format = if (requestedFormat != CustomImportFormat.AUTO) {
            requestedFormat
        } else {
            detectFormat(cleaned, fileNameHint)
        }
        val basePackName = overridePackName?.trim().orEmpty()
            .ifEmpty { fileNameHint?.substringAfterLast('/')?.substringBeforeLast('.')?.trim().orEmpty() }
            .ifEmpty { "自定义词包" }
        val srcLang = normalizeLang(overrideSourceLanguage, "zh")
        val tgtLang = normalizeLang(overrideTargetLanguage, "ja")

        return when (format) {
            CustomImportFormat.JSON_V2 -> parseJson(
                text = cleaned,
                fallbackName = basePackName,
                overridePackName = overridePackName?.trim()?.takeIf { it.isNotEmpty() },
                overrideSourceLanguage = srcLang,
                overrideTargetLanguage = tgtLang,
                existingBuiltInSources = existingBuiltInSources,
                existingCustomPackIds = existingCustomPackIds,
                existingCustomSources = existingCustomSources,
            )
            CustomImportFormat.CSV -> parseDelimited(
                text = cleaned,
                delimiter = ',',
                format = CustomImportFormat.CSV,
                packName = basePackName,
                sourceLanguage = srcLang,
                targetLanguage = tgtLang,
                existingBuiltInSources = existingBuiltInSources,
                existingCustomPackIds = existingCustomPackIds,
                existingCustomSources = existingCustomSources,
            )
            CustomImportFormat.TSV -> parseDelimited(
                text = cleaned,
                delimiter = '\t',
                format = CustomImportFormat.TSV,
                packName = basePackName,
                sourceLanguage = srcLang,
                targetLanguage = tgtLang,
                existingBuiltInSources = existingBuiltInSources,
                existingCustomPackIds = existingCustomPackIds,
                existingCustomSources = existingCustomSources,
            )
            CustomImportFormat.TEXT_RULES, CustomImportFormat.AUTO -> parseTextRules(
                text = cleaned,
                packName = basePackName,
                sourceLanguage = srcLang,
                targetLanguage = tgtLang,
                existingBuiltInSources = existingBuiltInSources,
                existingCustomPackIds = existingCustomPackIds,
                existingCustomSources = existingCustomSources,
            )
        }
    }

    fun detectFormat(text: String, fileNameHint: String? = null): CustomImportFormat {
        val ext = fileNameHint?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase(Locale.ROOT).orEmpty()
        val firstNonEmpty = text.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }.orEmpty()
        if (ext == "json" || firstNonEmpty.startsWith('{') || firstNonEmpty.startsWith('[')) {
            return CustomImportFormat.JSON_V2
        }
        if (ext == "tsv") return CustomImportFormat.TSV
        if (ext == "csv") return CustomImportFormat.CSV
        val contentLines = text.lineSequence()
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .take(5)
            .toList()
        if (contentLines.isEmpty()) return CustomImportFormat.TEXT_RULES
        val hasRuleArrow = contentLines.any { "->" in it || "→" in it || "=" in it }
        if (hasRuleArrow && contentLines.none { '\t' in it && it.count { ch -> ch == '\t' } >= 2 }) {
            return CustomImportFormat.TEXT_RULES
        }
        if (contentLines.all { '\t' in it }) return CustomImportFormat.TSV
        if (contentLines.any { ',' in it } && !hasRuleArrow) return CustomImportFormat.CSV
        return CustomImportFormat.TEXT_RULES
    }

    private fun parseJson(
        text: String,
        fallbackName: String,
        overridePackName: String?,
        overrideSourceLanguage: String,
        overrideTargetLanguage: String,
        existingBuiltInSources: Set<String>,
        existingCustomPackIds: Set<String>,
        existingCustomSources: Map<String, String>,
    ): CustomImportPreview {
        val errors = mutableListOf<ImportRowError>()
        val duplicates = mutableListOf<ImportDuplicate>()
        val warnings = mutableListOf<String>()

        val root = try {
            jsonFormat.parseToJsonElement(text)
        } catch (e: Exception) {
            return CustomImportPreview(
                detectedFormat = CustomImportFormat.JSON_V2,
                pack = CustomPackDraft(
                    id = slugifyPackId(fallbackName, overrideTargetLanguage),
                    sourceLanguage = overrideSourceLanguage,
                    targetLanguage = overrideTargetLanguage,
                    displayName = fallbackName,
                ),
                errors = listOf(ImportRowError(1, "JSON 解析失败：${e.message?.lineSequence()?.firstOrNull().orEmpty()}")),
            )
        }

        val packObjects: List<JsonObject> = when (root) {
            is JsonObject -> listOf(root)
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }
        if (packObjects.isEmpty()) {
            return CustomImportPreview(
                detectedFormat = CustomImportFormat.JSON_V2,
                pack = CustomPackDraft(
                    id = slugifyPackId(fallbackName, overrideTargetLanguage),
                    sourceLanguage = overrideSourceLanguage,
                    targetLanguage = overrideTargetLanguage,
                    displayName = fallbackName,
                ),
                errors = listOf(ImportRowError(1, "JSON 必须为词包对象或词包数组")),
            )
        }
        if (packObjects.size > 1) {
            warnings += "检测到 ${packObjects.size} 个词包对象，预览已合并为单个包导入"
        }

        val first = packObjects.first()
        val rawSchemaVersion = first["schemaVersion"]?.jsonPrimitive?.intOrNull ?: 2
        if (rawSchemaVersion !in 1..2) {
            errors += ImportRowError(1, "不支持的 schemaVersion：$rawSchemaVersion（仅支持 1 或 2）")
        }
        val defaultSrc = if (rawSchemaVersion == 1) "zh" else overrideSourceLanguage
        val defaultTgt = if (rawSchemaVersion == 1) "en" else overrideTargetLanguage
        val rawSourceLang = first["sourceLanguage"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifEmpty { defaultSrc }
        val rawTargetLang = first["targetLanguage"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifEmpty { defaultTgt }
        val validLanguages = bcp47Pattern.matches(rawSourceLang) &&
            bcp47Pattern.matches(rawTargetLang) &&
            rawSourceLang != rawTargetLang
        if (!bcp47Pattern.matches(rawSourceLang) || !bcp47Pattern.matches(rawTargetLang)) {
            errors += ImportRowError(1, "语言标签不合法（须为 BCP-47，如 zh / en / ja / ko）")
        } else if (rawSourceLang == rawTargetLang) {
            errors += ImportRowError(1, "源语言与目标语言不能相同（$rawSourceLang）")
        }
        val invalidV1Lang = rawSchemaVersion == 1 && (rawSourceLang != "zh" || rawTargetLang != "en")
        if (invalidV1Lang) {
            errors += ImportRowError(1, "schemaVersion=1 严格仅支持 zh→en，多语言请使用 schemaVersion=2")
        }

        val displayName = overridePackName
            ?: first["displayName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .ifEmpty { fallbackName }
        val rawId = first["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val packId = if (rawId.isNotEmpty() && idPattern.matches(rawId) && rawId !in RESERVED_PACK_IDS) {
            rawId
        } else {
            if (rawId in RESERVED_PACK_IDS) {
                warnings += "包 ID「$rawId」与内置词包冲突，已自动重命名为安全 ID"
            } else if (rawId.isNotEmpty() && !idPattern.matches(rawId)) {
                warnings += "包 ID「$rawId」包含非法字符，已自动规范化"
            }
            slugifyPackId(displayName, rawTargetLang)
        }
        val description = first["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(200)
        val domain = first["domain"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .takeIf { it.isNotEmpty() && it.length <= 48 } ?: "custom"
        val tags = (first["tags"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            ?.take(8)
            .orEmpty()
            .ifEmpty { listOf("custom", rawTargetLang) }

        if (rawSchemaVersion !in 1..2 || !validLanguages || invalidV1Lang) {
            return CustomImportPreview(
                detectedFormat = CustomImportFormat.JSON_V2,
                pack = CustomPackDraft(
                    schemaVersion = if (rawSchemaVersion == 1) 1 else 2,
                    id = packId,
                    version = (first["version"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1),
                    sourceLanguage = if (bcp47Pattern.matches(rawSourceLang)) rawSourceLang else overrideSourceLanguage,
                    targetLanguage = if (bcp47Pattern.matches(rawTargetLang)) rawTargetLang else overrideTargetLanguage,
                    domain = domain,
                    displayName = displayName,
                    description = description,
                    tags = tags,
                ),
                errors = errors,
                warnings = warnings,
                packIdConflict = packId in existingCustomPackIds,
            )
        }

        val entriesMap = linkedMapOf<String, CustomEntryDraft>()
        val rulesMap = linkedMapOf<String, CustomEntryDraft>()
        val seenSources = hashMapOf<String, Pair<Boolean, String>>()
        var itemIndex = 0

        fun processItem(obj: JsonObject, isRuleSection: Boolean) {
            itemIndex++
            if (itemIndex > MAX_ITEMS_PER_PACK) {
                if (itemIndex == MAX_ITEMS_PER_PACK + 1) {
                    errors += ImportRowError(itemIndex, "超出单包最大条数限制（$MAX_ITEMS_PER_PACK），后续条目已忽略")
                }
                return
            }
            val source = obj["source"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val target = obj["target"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val isRegex = obj["isRegex"]?.jsonPrimitive?.booleanOrNull ?: false
            if (rawSchemaVersion == 1 && isRegex) {
                errors += ImportRowError(itemIndex, "schemaVersion=1 不支持正则规则，请使用 schemaVersion=2")
                return
            }
            val validationError = validateSourceAndTarget(source, target, isRegex)
            if (validationError != null) {
                errors += ImportRowError(itemIndex, validationError)
                return
            }
            val rawEntryId = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val entryId = if (rawEntryId.isNotEmpty() && idPattern.matches(rawEntryId)) {
                rawEntryId
            } else {
                deriveItemId(if (isRuleSection) "r" else "w", source, target, isRegex)
            }
            val reading = (obj["reading"]?.jsonPrimitive?.contentOrNull
                ?: obj["phonetic"]?.jsonPrimitive?.contentOrNull)
                ?.trim().orEmpty().take(MAX_EXTRA_LEN)
            val ipaUk = obj["ipaUk"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_EXTRA_LEN)
            val gloss = (obj["gloss"]?.jsonPrimitive?.contentOrNull
                ?: obj["meaning"]?.jsonPrimitive?.contentOrNull)
                ?.trim().orEmpty().ifEmpty { source }.take(MAX_EXTRA_LEN)
            val pos = obj["partOfSpeech"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .ifEmpty { if (isRuleSection) "规则" else "词" }.take(MAX_EXTRA_LEN)
            val level = (obj["level"]?.jsonPrimitive?.intOrNull ?: 1).coerceIn(1, 4)
            val tier = obj["tier"]?.jsonPrimitive?.intOrNull?.let(VocabTier::coerce)
                ?: VocabTier.defaultTierForLevel(level)
            val priority = (obj["priority"]?.jsonPrimitive?.intOrNull ?: if (isRuleSection) 200 else 100)
                .coerceIn(0, 1000)
            val enabled = obj["enabled"]?.jsonPrimitive?.booleanOrNull ?: true
            val before = readStringList(obj["before"])
            val after = readStringList(obj["after"])
            val blockBefore = readStringList(obj["blockBefore"])
            val blockAfter = readStringList(obj["blockAfter"])
            val requestedContext = obj["context"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val context = when (requestedContext) {
                "completed-action" -> if (level >= 3 && pos == "短语" && domain == "general") "completed-action" else "word-boundary"
                "anchored" -> if (before.isNotEmpty() && after.isNotEmpty()) "anchored" else "word-boundary"
                "word-boundary", "" -> "word-boundary"
                else -> "word-boundary"
            }

            val dedupKey = "${if (isRegex) "rx" else "lit"}:$source"
            val previous = seenSources[dedupKey]
            if (previous != null) {
                val (prevInRules, prevId) = previous
                if (prevInRules) rulesMap.remove(prevId) else entriesMap.remove(prevId)
                duplicates += ImportDuplicate(itemIndex, source, ImportDuplicateKind.IN_PACK, "包内重复，将保留后出现项")
            } else {
                if (source in existingBuiltInSources) {
                    duplicates += ImportDuplicate(itemIndex, source, ImportDuplicateKind.OVERRIDES_BUILTIN, "将覆盖/优先于内置词条")
                }
                existingCustomSources[source]?.takeIf { it != packId }?.let { otherPack ->
                    duplicates += ImportDuplicate(itemIndex, source, ImportDuplicateKind.OVERRIDES_EXISTING_PACK, "与自定义包「$otherPack」重复")
                }
            }

            val draft = CustomEntryDraft(
                id = entryId,
                source = source,
                target = target,
                level = level,
                tier = tier,
                partOfSpeech = pos,
                meaning = gloss,
                context = context,
                phonetic = reading,
                reading = reading,
                ipaUk = ipaUk,
                gloss = gloss,
                priority = priority,
                isRegex = isRegex,
                enabled = enabled,
                before = before,
                after = after,
                blockBefore = blockBefore,
                blockAfter = blockAfter,
            )
            val inRules = isRuleSection || isRegex
            entriesMap.remove(entryId)
            rulesMap.remove(entryId)
            val bucket = if (inRules) rulesMap else entriesMap
            bucket[entryId] = draft
            seenSources[dedupKey] = inRules to entryId
        }

        for (packObj in packObjects) {
            (packObj["entries"] as? JsonArray)?.forEach { el ->
                val obj = el as? JsonObject
                if (obj == null) {
                    itemIndex++
                    errors += ImportRowError(itemIndex, "entries 项必须是 JSON 对象")
                } else {
                    processItem(obj, isRuleSection = false)
                }
            }
            (packObj["rules"] as? JsonArray)?.forEach { el ->
                val obj = el as? JsonObject
                if (obj == null) {
                    itemIndex++
                    errors += ImportRowError(itemIndex, "rules 项必须是 JSON 对象")
                } else {
                    processItem(obj, isRuleSection = true)
                }
            }
        }

        val pack = CustomPackDraft(
            schemaVersion = 2,
            id = packId,
            version = (first["version"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1),
            sourceLanguage = rawSourceLang,
            targetLanguage = rawTargetLang,
            domain = domain,
            displayName = displayName,
            description = description,
            tags = tags,
            entries = entriesMap.values.toList(),
            rules = rulesMap.values.toList(),
        )
        return CustomImportPreview(
            detectedFormat = CustomImportFormat.JSON_V2,
            pack = pack,
            errors = errors,
            duplicates = duplicates,
            warnings = warnings,
            packIdConflict = packId in existingCustomPackIds,
        )
    }

    private fun parseDelimited(
        text: String,
        delimiter: Char,
        format: CustomImportFormat,
        packName: String,
        sourceLanguage: String,
        targetLanguage: String,
        existingBuiltInSources: Set<String>,
        existingCustomPackIds: Set<String>,
        existingCustomSources: Map<String, String>,
    ): CustomImportPreview {
        val records = parseRfc4180Records(text, delimiter)
        val errors = mutableListOf<ImportRowError>()
        val duplicates = mutableListOf<ImportDuplicate>()
        val warnings = mutableListOf<String>()
        val entriesMap = linkedMapOf<String, CustomEntryDraft>()
        val rulesMap = linkedMapOf<String, CustomEntryDraft>()
        val seenSources = hashMapOf<String, Pair<Boolean, String>>()
        var skipped = 0

        val nonCommentRecords = mutableListOf<Pair<Int, List<String>>>()
        for ((lineNo, cols) in records) {
            if (cols.all { it.isBlank() }) {
                skipped++
                continue
            }
            val firstCell = cols.first().trim()
            if (firstCell.startsWith("#") || firstCell.startsWith("//")) {
                skipped++
                continue
            }
            nonCommentRecords += lineNo to cols
        }

        if (nonCommentRecords.isEmpty()) {
            val packId = slugifyPackId(packName, targetLanguage)
            return CustomImportPreview(
                detectedFormat = format,
                pack = CustomPackDraft(
                    id = packId,
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLanguage,
                    displayName = packName,
                    tags = listOf("custom", targetLanguage),
                ),
                errors = listOf(ImportRowError(1, "未找到有效数据行")),
                skippedEmptyOrCommentLines = skipped,
            )
        }

        val headerMap = detectHeaderMapping(nonCommentRecords.first().second)
        val dataStart = if (headerMap != null) {
            skipped++
            1
        } else {
            0
        }

        val packId = slugifyPackId(packName, targetLanguage)
        var validAdded = 0
        for (idx in dataStart until nonCommentRecords.size) {
            val (lineNo, rawCols) = nonCommentRecords[idx]
            val cols = rawCols.map(String::trim)
            if (validAdded >= MAX_ITEMS_PER_PACK) {
                errors += ImportRowError(lineNo, "超出单包最大条数限制（$MAX_ITEMS_PER_PACK），后续行已忽略")
                break
            }
            val parsed = if (headerMap != null) {
                mapByHeader(cols, headerMap)
            } else {
                mapByPosition(cols)
            }
            if (parsed == null) {
                errors += ImportRowError(lineNo, "列数不足，至少需要 2 列（中文${if (delimiter == '\t') "\\t" else ","}替换词）")
                continue
            }
            val errorMsg = validateSourceAndTarget(parsed.source, parsed.target, parsed.isRegex)
            if (errorMsg != null) {
                errors += ImportRowError(lineNo, errorMsg)
                continue
            }
            val dedupKey = "${if (parsed.isRegex) "rx" else "lit"}:${parsed.source}"
            val previous = seenSources[dedupKey]
            if (previous != null) {
                val (prevInRules, prevId) = previous
                if (prevInRules) rulesMap.remove(prevId) else entriesMap.remove(prevId)
                duplicates += ImportDuplicate(lineNo, parsed.source, ImportDuplicateKind.IN_PACK, "包内重复，将保留后出现行")
            } else {
                if (parsed.source in existingBuiltInSources) {
                    duplicates += ImportDuplicate(lineNo, parsed.source, ImportDuplicateKind.OVERRIDES_BUILTIN, "将覆盖/优先于内置词条")
                }
                existingCustomSources[parsed.source]?.takeIf { it != packId }?.let { other ->
                    duplicates += ImportDuplicate(lineNo, parsed.source, ImportDuplicateKind.OVERRIDES_EXISTING_PACK, "与自定义包「$other」重复")
                }
            }
            val itemId = deriveItemId(if (parsed.isRegex) "r" else "w", parsed.source, parsed.target, parsed.isRegex)
            val normalizedLevel = parsed.level.coerceIn(1, 4)
            val normalizedTier = parsed.tier?.let(VocabTier::coerce) ?: VocabTier.defaultTierForLevel(normalizedLevel)
            val draft = CustomEntryDraft(
                id = itemId,
                source = parsed.source,
                target = parsed.target,
                level = normalizedLevel,
                tier = normalizedTier,
                partOfSpeech = parsed.partOfSpeech.ifEmpty { if (parsed.isRegex) "规则" else "词" }.take(MAX_EXTRA_LEN),
                meaning = parsed.gloss.ifEmpty { parsed.source }.take(MAX_EXTRA_LEN),
                context = "word-boundary",
                phonetic = parsed.reading.take(MAX_EXTRA_LEN),
                reading = parsed.reading.take(MAX_EXTRA_LEN),
                ipaUk = parsed.ipaUk?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_EXTRA_LEN),
                gloss = parsed.gloss.ifEmpty { parsed.source }.take(MAX_EXTRA_LEN),
                priority = parsed.priority.coerceIn(0, 1000),
                isRegex = parsed.isRegex,
                enabled = parsed.enabled,
            )
            entriesMap.remove(itemId)
            rulesMap.remove(itemId)
            if (parsed.isRegex) {
                rulesMap[itemId] = draft
            } else {
                entriesMap[itemId] = draft
            }
            seenSources[dedupKey] = parsed.isRegex to itemId
            validAdded++
        }

        if (headerMap != null) {
            warnings += "已自动识别表头并跳过第 ${nonCommentRecords.first().first} 行"
        }
        return CustomImportPreview(
            detectedFormat = format,
            pack = CustomPackDraft(
                schemaVersion = 2,
                id = packId,
                version = 1,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                domain = "custom",
                displayName = packName,
                tags = listOf("custom", targetLanguage),
                entries = entriesMap.values.toList(),
                rules = rulesMap.values.toList(),
            ),
            errors = errors,
            duplicates = duplicates,
            warnings = warnings,
            skippedEmptyOrCommentLines = skipped,
            packIdConflict = packId in existingCustomPackIds,
        )
    }

    private fun parseTextRules(
        text: String,
        packName: String,
        sourceLanguage: String,
        targetLanguage: String,
        existingBuiltInSources: Set<String>,
        existingCustomPackIds: Set<String>,
        existingCustomSources: Map<String, String>,
    ): CustomImportPreview {
        val errors = mutableListOf<ImportRowError>()
        val duplicates = mutableListOf<ImportDuplicate>()
        val entriesMap = linkedMapOf<String, CustomEntryDraft>()
        val seenSources = hashMapOf<String, String>()
        var skipped = 0
        val packId = slugifyPackId(packName, targetLanguage)

        val lines = text.split(Regex("\\r\\n|\\n|\\r"))
        var validAdded = 0
        lines.forEachIndexed { idx, rawLine ->
            val lineNo = idx + 1
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
                skipped++
                return@forEachIndexed
            }
            if (validAdded >= MAX_ITEMS_PER_PACK) {
                errors += ImportRowError(lineNo, "超出单包最大条数限制（$MAX_ITEMS_PER_PACK），后续行已忽略")
                return@forEachIndexed
            }
            val split = splitRuleLine(line)
            if (split == null) {
                errors += ImportRowError(lineNo, "未识别分隔符，请使用 ->、→、= 或 Tab 分隔中文与替换词")
                return@forEachIndexed
            }
            val (source, target) = split
            val errorMsg = validateSourceAndTarget(source, target, isRegex = false)
            if (errorMsg != null) {
                errors += ImportRowError(lineNo, errorMsg)
                return@forEachIndexed
            }
            val prevId = seenSources[source]
            if (prevId != null) {
                entriesMap.remove(prevId)
                duplicates += ImportDuplicate(lineNo, source, ImportDuplicateKind.IN_PACK, "包内重复，将保留后出现行")
            } else {
                if (source in existingBuiltInSources) {
                    duplicates += ImportDuplicate(lineNo, source, ImportDuplicateKind.OVERRIDES_BUILTIN, "将覆盖/优先于内置词条")
                }
                existingCustomSources[source]?.takeIf { it != packId }?.let { other ->
                    duplicates += ImportDuplicate(lineNo, source, ImportDuplicateKind.OVERRIDES_EXISTING_PACK, "与自定义包「$other」重复")
                }
            }
            val itemId = deriveItemId("w", source, target, isRegex = false)
            entriesMap[itemId] = CustomEntryDraft(
                id = itemId,
                source = source,
                target = target,
                level = 1,
                tier = VocabTier.G1_FOUNDATION,
                partOfSpeech = "规则",
                meaning = source.take(MAX_EXTRA_LEN),
                context = "word-boundary",
                gloss = source.take(MAX_EXTRA_LEN),
                priority = 150,
                isRegex = false,
                enabled = true,
            )
            seenSources[source] = itemId
            validAdded++
        }

        return CustomImportPreview(
            detectedFormat = CustomImportFormat.TEXT_RULES,
            pack = CustomPackDraft(
                schemaVersion = 2,
                id = packId,
                version = 1,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                domain = "custom",
                displayName = packName,
                tags = listOf("custom", targetLanguage),
                entries = entriesMap.values.toList(),
            ),
            errors = errors,
            duplicates = duplicates,
            skippedEmptyOrCommentLines = skipped,
            packIdConflict = packId in existingCustomPackIds,
        )
    }

    private fun splitRuleLine(line: String): Pair<String, String>? {
        val delimiters = listOf("->", "→", "=", "\t")
        for (delimiter in delimiters) {
            val at = line.indexOf(delimiter)
            if (at > 0) {
                val left = line.substring(0, at).trim()
                val right = line.substring(at + delimiter.length).trim()
                return left to right
            }
        }
        return null
    }

    private data class DelimitedRow(
        val source: String,
        val target: String,
        val reading: String = "",
        val ipaUk: String? = null,
        val gloss: String = "",
        val partOfSpeech: String = "",
        val level: Int = 1,
        val tier: Int? = null,
        val priority: Int = 100,
        val isRegex: Boolean = false,
        val enabled: Boolean = true,
    )

    private fun mapByPosition(cols: List<String>): DelimitedRow? = when {
        cols.size < 2 -> null
        cols.size == 2 -> DelimitedRow(source = cols[0], target = cols[1])
        cols.size == 3 -> DelimitedRow(source = cols[0], target = cols[1], gloss = cols[2])
        else -> DelimitedRow(source = cols[0], target = cols[1], reading = cols[2], gloss = cols[3])
    }

    private fun mapByHeader(cols: List<String>, mapping: Map<String, Int>): DelimitedRow? {
        val srcIdx = mapping["source"] ?: return null
        val tgtIdx = mapping["target"] ?: return null
        val src = cols.getOrNull(srcIdx).orEmpty()
        val tgt = cols.getOrNull(tgtIdx).orEmpty()
        if (cols.size <= maxOf(srcIdx, tgtIdx)) return null
        val reading = mapping["reading"]?.let { cols.getOrNull(it).orEmpty() }.orEmpty()
        val ipaUk = mapping["ipaUk"]?.let { cols.getOrNull(it).orEmpty() }?.takeIf { it.isNotEmpty() }
        val gloss = mapping["gloss"]?.let { cols.getOrNull(it).orEmpty() }.orEmpty()
        val pos = mapping["pos"]?.let { cols.getOrNull(it).orEmpty() }.orEmpty()
        val level = mapping["level"]?.let { cols.getOrNull(it)?.toIntOrNull() } ?: 1
        val tier = mapping["tier"]?.let { cols.getOrNull(it)?.toIntOrNull() }
        val priority = mapping["priority"]?.let { cols.getOrNull(it)?.toIntOrNull() } ?: 100
        val isRegex = mapping["isRegex"]?.let { parseBool(cols.getOrNull(it)) } ?: false
        val enabled = mapping["enabled"]?.let { parseBool(cols.getOrNull(it)) } ?: true
        return DelimitedRow(src, tgt, reading, ipaUk, gloss, pos, level, tier, priority, isRegex, enabled)
    }

    private fun detectHeaderMapping(firstRow: List<String>): Map<String, Int>? {
        val map = mutableMapOf<String, Int>()
        firstRow.forEachIndexed { idx, raw ->
            when (raw.trim().lowercase(Locale.ROOT)) {
                "source", "src", "zh", "chinese", "中文", "源词", "原文", "匹配词" -> map.putIfAbsent("source", idx)
                "target", "tgt", "word", "en", "ja", "ko", "replacement", "替换词", "目标词", "外语", "译词" -> map.putIfAbsent("target", idx)
                "reading", "phonetic", "kana", "furigana", "ipa", "假名", "音标", "注音", "读音" -> map.putIfAbsent("reading", idx)
                "ipauk", "ipa_uk", "ukipa", "uk_ipa", "英式音标" -> map.putIfAbsent("ipaUk", idx)
                "gloss", "meaning", "def", "definition", "释义", "意思", "中文释义", "注释" -> map.putIfAbsent("gloss", idx)
                "pos", "partofspeech", "part_of_speech", "词性" -> map.putIfAbsent("pos", idx)
                "level", "难度", "等级" -> map.putIfAbsent("level", idx)
                "tier", "阶梯", "词汇阶梯" -> map.putIfAbsent("tier", idx)
                "priority", "优先级" -> map.putIfAbsent("priority", idx)
                "isregex", "is_regex", "regex", "正则" -> map.putIfAbsent("isRegex", idx)
                "enabled", "active", "启用" -> map.putIfAbsent("enabled", idx)
            }
        }
        return if ("source" in map && "target" in map) map else null
    }

    private fun parseBool(raw: String?): Boolean? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "true", "1", "yes", "y", "是", "启用" -> true
        "false", "0", "no", "n", "否", "禁用" -> false
        else -> null
    }

    internal fun parseRfc4180Records(text: String, delimiter: Char): List<Pair<Int, List<String>>> {
        val records = mutableListOf<Pair<Int, List<String>>>()
        var currentRow = mutableListOf<String>()
        val currentField = StringBuilder()
        var inQuotes = false
        var line = 1
        var rowStartLine = 1
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        currentField.append('"')
                        i += 2
                    } else {
                        inQuotes = false
                        i++
                    }
                } else {
                    if (c == '\r') {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        currentField.append('\n')
                        line++
                    } else if (c == '\n') {
                        currentField.append('\n')
                        line++
                    } else {
                        currentField.append(c)
                    }
                    i++
                }
            } else {
                when (c) {
                    '"' -> {
                        if (currentField.isEmpty()) {
                            inQuotes = true
                        } else {
                            currentField.append(c)
                        }
                        i++
                    }
                    delimiter -> {
                        currentRow += currentField.toString()
                        currentField.setLength(0)
                        i++
                    }
                    '\r', '\n' -> {
                        currentRow += currentField.toString()
                        currentField.setLength(0)
                        records += rowStartLine to currentRow
                        currentRow = mutableListOf()
                        if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                        line++
                        rowStartLine = line
                        i++
                    }
                    else -> {
                        currentField.append(c)
                        i++
                    }
                }
            }
        }
        if (currentField.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += currentField.toString()
            records += rowStartLine to currentRow
        }
        return records
    }

    private fun validateSourceAndTarget(source: String, target: String, isRegex: Boolean): String? {
        if (source.isEmpty()) return "源词（中文）不能为空"
        if (target.isEmpty()) return "替换词不能为空"
        if (source.any(Char::isISOControl)) return "源词包含非法控制字符"
        if (target.any(Char::isISOControl)) return "替换词包含非法控制字符"
        if (target.length > MAX_TARGET_LEN) return "替换词长度超过 $MAX_TARGET_LEN 字符"
        if (isRegex) {
            return MixReadRegexSafety.validate(source)
        }
        if (source.length > MAX_SOURCE_LEN) return "源词长度超过 $MAX_SOURCE_LEN 字符"
        return null
    }

    private fun readStringList(element: JsonElement?): List<String> =
        (element as? JsonArray)
            ?.mapNotNull {
                it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s ->
                    s.isNotEmpty() && s.length <= 20 && s.none(Char::isISOControl)
                }
            }
            ?.take(16)
            .orEmpty()

    private fun normalizeLang(raw: String, fallback: String): String {
        val cleaned = raw.trim().replace('_', '-')
        return if (bcp47Pattern.matches(cleaned)) cleaned else fallback
    }

    fun slugifyPackId(name: String, targetLang: String): String {
        val ascii = name.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(32)
        val langPart = targetLang.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "")
            .take(6)
            .ifEmpty { "xx" }
        val candidate = if (ascii.length >= 2 && idPattern.matches("custom-$ascii")) {
            "custom-$ascii".take(48).trimEnd('-')
        } else {
            val hash = sha256Hex("${name.trim()}|$langPart").take(8)
            "custom-$langPart-$hash"
        }
        return if (candidate in RESERVED_PACK_IDS || !idPattern.matches(candidate)) {
            "custom-$langPart-${sha256Hex(candidate).take(8)}"
        } else {
            candidate
        }
    }

    fun deriveItemId(prefix: String, source: String, target: String, isRegex: Boolean): String {
        val tag = if (isRegex) "rx" else "lit"
        val hash = sha256Hex("$tag|$source|$target").take(10)
        return "$prefix-$hash"
    }

    fun encodeNormalizedJsonV2(pack: CustomPackDraft): String {
        val normalized = pack.copy(
            schemaVersion = 2,
            version = pack.version.coerceAtLeast(1),
        )
        return jsonFormat.encodeToString(listOf(normalized))
    }

    /** Built-in original Japanese (zh → ja) sample wordpack & replacement rule template. */
    fun japaneseTemplateJson(): String = """
        [
          {
            "schemaVersion": 2,
            "id": "custom-ja-starter",
            "version": 1,
            "sourceLanguage": "zh",
            "targetLanguage": "ja",
            "domain": "custom",
            "displayName": "日语小说入门",
            "description": "自编原创日语高频小说词与替换规则示例（含假名读音与中文释义）",
            "tags": ["custom", "ja", "sample"],
            "entries": [
              { "id": "moonlight", "source": "月光", "target": "月明かり", "reading": "つきあかり", "phonetic": "つきあかり", "gloss": "月光", "meaning": "月光", "partOfSpeech": "名詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 100 },
              { "id": "footsteps", "source": "脚步声", "target": "足音", "reading": "あしおと", "phonetic": "あしおと", "gloss": "脚步声", "meaning": "脚步声", "partOfSpeech": "名詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 100 },
              { "id": "voice", "source": "声音", "target": "声", "reading": "こえ", "phonetic": "こえ", "gloss": "声音", "meaning": "声音", "partOfSpeech": "名詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 100 },
              { "id": "wind", "source": "风", "target": "風", "reading": "かぜ", "phonetic": "かぜ", "gloss": "风", "meaning": "风", "partOfSpeech": "名詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 80 },
              { "id": "window", "source": "窗户", "target": "窓", "reading": "まど", "phonetic": "まど", "gloss": "窗户", "meaning": "窗户", "partOfSpeech": "名詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 100 },
              { "id": "memory", "source": "记忆", "target": "記憶", "reading": "きおく", "phonetic": "きおく", "gloss": "记忆", "meaning": "记忆", "partOfSpeech": "名詞", "level": 1, "tier": 2, "context": "word-boundary", "priority": 100 },
              { "id": "promise", "source": "约定", "target": "約束", "reading": "やくそく", "phonetic": "やくそく", "gloss": "约定；承诺", "meaning": "约定；承诺", "partOfSpeech": "名詞", "level": 1, "tier": 2, "context": "word-boundary", "priority": 100 },
              { "id": "silence", "source": "沉默", "target": "沈黙", "reading": "ちんもく", "phonetic": "ちんもく", "gloss": "沉默", "meaning": "沉默", "partOfSpeech": "名詞", "level": 2, "tier": 2, "context": "word-boundary", "priority": 100 },
              { "id": "shadow", "source": "影子", "target": "影", "reading": "かげ", "phonetic": "かげ", "gloss": "影子", "meaning": "影子", "partOfSpeech": "名詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 100 },
              { "id": "quietly", "source": "安静地", "target": "静かに", "reading": "しずかに", "phonetic": "しずかに", "gloss": "安静地", "meaning": "安静地", "partOfSpeech": "副詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 120 },
              { "id": "suddenly", "source": "突然", "target": "突然", "reading": "とつぜん", "phonetic": "とつぜん", "gloss": "突然", "meaning": "突然", "partOfSpeech": "副詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 120 },
              { "id": "nodded", "source": "点了点头", "target": "頷いた", "reading": "うなずいた", "phonetic": "うなずいた", "gloss": "点了点头", "meaning": "点了点头", "partOfSpeech": "動詞", "level": 1, "tier": 2, "context": "word-boundary", "priority": 140 },
              { "id": "smiled", "source": "笑了笑", "target": "微笑んだ", "reading": "ほほえんだ", "phonetic": "ほほえんだ", "gloss": "笑了笑；微笑", "meaning": "笑了笑；微笑", "partOfSpeech": "動詞", "level": 1, "tier": 2, "context": "word-boundary", "priority": 140 },
              { "id": "whispered", "source": "低声说", "target": "囁いた", "reading": "ささやいた", "phonetic": "ささやいた", "gloss": "低声说；呢喃", "meaning": "低声说；呢喃", "partOfSpeech": "動詞", "level": 2, "tier": 3, "context": "word-boundary", "priority": 140 },
              { "id": "night-sky", "source": "夜空", "target": "夜空", "reading": "よぞら", "phonetic": "よぞら", "gloss": "夜空", "meaning": "夜空", "partOfSpeech": "名詞", "level": 1, "tier": 1, "context": "word-boundary", "priority": 100 }
            ],
            "rules": [
              { "id": "rule-sigh", "source": "叹了口气", "target": "ため息をついた", "reading": "ためいきをついた", "phonetic": "ためいきをついた", "gloss": "叹了口气", "meaning": "叹了口气", "partOfSpeech": "规则", "level": 1, "tier": 2, "context": "word-boundary", "priority": 200, "isRegex": false, "enabled": true },
              { "id": "rule-look-up", "source": "抬头看了?", "target": "見上げた", "reading": "みあげた", "phonetic": "みあげた", "gloss": "抬头看", "meaning": "抬头看", "partOfSpeech": "规则", "level": 2, "tier": 2, "context": "word-boundary", "priority": 180, "isRegex": true, "enabled": true }
            ]
          }
        ]
    """.trimIndent()

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
