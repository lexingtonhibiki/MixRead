package io.mixread.app.data.packs

import io.mixread.core.lexicon.CustomEntryDraft
import io.mixread.core.lexicon.CustomPackDraft
import io.mixread.core.lexicon.MixReadCustomPackParser
import io.mixread.core.lexicon.MixReadGzipUtils
import io.mixread.core.lexicon.MixReadLexicon
import io.mixread.core.model.VocabTier
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream

data class CustomPackSummary(
    val id: String,
    val displayName: String,
    val description: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val entryCount: Int,
    val ruleCount: Int,
    val enabledEntryCount: Int,
    val enabledRuleCount: Int,
) {
    val languagePair: String get() = "$sourceLanguage-$targetLanguage"
    val totalCount: Int get() = entryCount + ruleCount
}

data class ValidatedCustomPackFile(
    val packId: String,
    val json: String,
)

data class ValidatedCustomPackBundle(
    val files: List<ValidatedCustomPackFile>,
) {
    val packCount: Int get() = files.size
}

@Serializable
private data class CustomPacksBackupBundle(
    val version: Int = MixReadCustomPackStore.BACKUP_VERSION,
    val packs: Map<String, String> = emptyMap(),
)

/**
 * Atomic file-backed persistence for user-imported MixRead custom packs & replacement rules.
 * Stored under `<filesDir>/mixread/packs/<packId>.json`:
 * - Limits: up to 30 packs, up to 5,000 items per pack.
 * - Dual-gate validation via [MixReadLexicon.decode] before mutating disk files.
 * - Atomic `.tmp` -> `flush` -> `fsync` -> `renameTo` (with `.bak` rollback fallback).
 */
class MixReadCustomPackStore(
    val directory: File,
) {

    fun savePackAtomic(
        pack: CustomPackDraft,
        overwriteExisting: Boolean = true,
    ): File = Companion.savePackAtomic(directory, pack, overwriteExisting)

    fun deletePack(packId: String): Boolean = Companion.deletePack(directory, packId)

    fun readPackJson(packId: String): String? = Companion.readPackJson(directory, packId)

    fun readPackDraft(packId: String): CustomPackDraft? = Companion.readPackDraft(directory, packId)

    fun listPackSummaries(): List<CustomPackSummary> = Companion.listPackSummaries(directory)

    fun existingSourcesByPack(): Map<String, String> = Companion.existingSourcesByPack(directory)

    fun toggleItemEnabled(
        packId: String,
        itemId: String,
        isRule: Boolean,
        enabled: Boolean,
    ): Boolean = Companion.toggleItemEnabled(directory, packId, itemId, isRule, enabled)

    fun refreshLexicon() {
        MixReadLexicon.loadExternalPacks(directory)
    }

    fun exportBundleJson(): String? = Companion.encodeBundle(directory)

    fun validateBundleJson(rawJson: String): ValidatedCustomPackBundle =
        ValidatedCustomPackBundle(Companion.parseAndValidateBundleJson(rawJson))

    fun restoreBundle(bundle: ValidatedCustomPackBundle) {
        Companion.restoreBundleAtomic(bundle.files, directory)
    }

    companion object {
        const val BACKUP_FILE_NAME = "mixread_custom_packs.json"
        const val BACKUP_VERSION = 1
        const val MAX_CUSTOM_PACKS = MixReadCustomPackParser.MAX_CUSTOM_PACKS // 30
        const val MAX_ITEMS_PER_PACK = MixReadCustomPackParser.MAX_ITEMS_PER_PACK // 5,000
        const val MAX_BACKUP_BYTES = 8 * 1024 * 1024

        private val jsonFormat = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun defaultDirectory(filesDir: File): File = File(filesDir, "mixread/packs")

        fun savePackAtomic(
            directory: File,
            pack: CustomPackDraft,
            overwriteExisting: Boolean = true,
        ): File {
            require(MixReadCustomPackParser.idPattern.matches(pack.id)) {
                "词包 ID 非法：${pack.id}"
            }
            require(pack.id !in MixReadCustomPackParser.RESERVED_PACK_IDS) {
                "不能覆盖内置词包 ID：${pack.id}"
            }
            require(pack.totalItemCount in 1..MAX_ITEMS_PER_PACK) {
                "词包条目数量需在 1..$MAX_ITEMS_PER_PACK 之间"
            }
            if (!directory.exists()) {
                check(directory.mkdirs() || directory.isDirectory) { "无法创建自定义词包目录" }
            }
            val target = File(directory, "${pack.id}.json")
            if (!target.exists()) {
                val currentCount = listPackFiles(directory).size
                require(currentCount < MAX_CUSTOM_PACKS) {
                    "自定义词包数量已达上限（最多 $MAX_CUSTOM_PACKS 个）"
                }
            } else if (!overwriteExisting) {
                throw IllegalArgumentException("已存在同名词包：${pack.id}")
            }

            // Dual-gate: encode normalized v2 JSON, then strictly verify through MixReadLexicon.decode.
            val json = MixReadCustomPackParser.encodeNormalizedJsonV2(pack)
            val bytes = json.toByteArray(Charsets.UTF_8)
            require(bytes.size <= MixReadCustomPackParser.MAX_JSON_RAW_BYTES) {
                "词包体积超过上限（最大 ${MixReadCustomPackParser.MAX_JSON_RAW_BYTES / 1024} KB）"
            }
            val decoded = MixReadLexicon.decode(bytes, isExternal = true)
            check(decoded.packs.singleOrNull()?.id == pack.id && (decoded.contexts.isNotEmpty() || decoded.rules.isNotEmpty())) {
                "词包校验未通过，未写入磁盘"
            }
            writeAtomic(directory, target, bytes)
            return target
        }

        fun deletePack(directory: File, packId: String): Boolean {
            if (!MixReadCustomPackParser.idPattern.matches(packId)) return false
            if (packId in MixReadCustomPackParser.RESERVED_PACK_IDS) return false
            val file = File(directory, "$packId.json")
            return !file.exists() || file.delete()
        }

        fun readPackJson(directory: File, packId: String): String? {
            if (!MixReadCustomPackParser.idPattern.matches(packId)) return null
            val file = File(directory, "$packId.json")
            if (!file.isFile || file.length() !in 1L..MixReadCustomPackParser.MAX_JSON_RAW_BYTES.toLong()) return null
            return runCatching { MixReadGzipUtils.decodeUtf8Strict(file.readBytes()) }.getOrNull()
        }

        fun readPackDraft(directory: File, packId: String): CustomPackDraft? {
            val raw = readPackJson(directory, packId) ?: return null
            return decodeDraftFromJson(raw)
        }

        fun listPackSummaries(directory: File): List<CustomPackSummary> =
            listPackFiles(directory).mapNotNull { file ->
                runCatching {
                    val raw = MixReadGzipUtils.decodeUtf8Strict(file.readBytes())
                    val draft = decodeDraftFromJson(raw) ?: return@mapNotNull null
                    CustomPackSummary(
                        id = draft.id,
                        displayName = draft.displayName.ifBlank { draft.id },
                        description = draft.description,
                        sourceLanguage = draft.sourceLanguage,
                        targetLanguage = draft.targetLanguage,
                        entryCount = draft.entries.size,
                        ruleCount = draft.rules.size,
                        enabledEntryCount = draft.entries.count { it.enabled },
                        enabledRuleCount = draft.rules.count { it.enabled },
                    )
                }.getOrNull()
            }.sortedBy { it.id }

        fun existingSourcesByPack(directory: File): Map<String, String> {
            val result = linkedMapOf<String, String>()
            for (file in listPackFiles(directory)) {
                runCatching {
                    val draft = decodeDraftFromJson(MixReadGzipUtils.decodeUtf8Strict(file.readBytes())) ?: return@runCatching
                    draft.entries.forEach { result.putIfAbsent(it.source, draft.id) }
                    draft.rules.forEach { result.putIfAbsent(it.source, draft.id) }
                }
            }
            return result
        }

        fun toggleItemEnabled(
            directory: File,
            packId: String,
            itemId: String,
            isRule: Boolean,
            enabled: Boolean,
        ): Boolean {
            val draft = readPackDraft(directory, packId) ?: return false
            val updated = if (isRule) {
                draft.copy(rules = draft.rules.map { if (it.id == itemId) it.copy(enabled = enabled) else it })
            } else {
                draft.copy(entries = draft.entries.map { if (it.id == itemId) it.copy(enabled = enabled) else it })
            }
            savePackAtomic(directory, updated, overwriteExisting = true)
            return true
        }

        fun encodeBundle(directory: File): String? {
            val files = listPackFiles(directory)
            if (files.isEmpty()) return null
            val packs = linkedMapOf<String, String>()
            for (file in files.take(MAX_CUSTOM_PACKS)) {
                val packId = file.nameWithoutExtension
                if (!MixReadCustomPackParser.idPattern.matches(packId) || packId in MixReadCustomPackParser.RESERVED_PACK_IDS) continue
                val raw = runCatching { MixReadGzipUtils.decodeUtf8Strict(file.readBytes()) }.getOrNull() ?: continue
                packs[packId] = raw
            }
            if (packs.isEmpty()) return null
            val encoded = jsonFormat.encodeToString(CustomPacksBackupBundle(version = BACKUP_VERSION, packs = packs))
            return encoded.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_BACKUP_BYTES }
        }

        fun readAndValidateBundle(backupExtractDir: File): List<ValidatedCustomPackFile>? {
            val file = File(backupExtractDir, BACKUP_FILE_NAME)
            if (!file.exists()) return null
            require(file.isFile && file.length() in 1L..MAX_BACKUP_BYTES.toLong()) {
                "MixRead 自定义词包备份文件过大或损坏"
            }
            return parseAndValidateBundleJson(MixReadGzipUtils.decodeUtf8Strict(file.readBytes()))
        }

        fun parseAndValidateBundleJson(content: String): List<ValidatedCustomPackFile> {
            return try {
                require(content.toByteArray(Charsets.UTF_8).size in 1..MAX_BACKUP_BYTES) {
                    "自定义词包备份体积超限"
                }
                val bundle = jsonFormat.decodeFromString<CustomPacksBackupBundle>(content)
                require(bundle.version == BACKUP_VERSION) { "不支持的自定义词包备份版本" }
                require(bundle.packs.size <= MAX_CUSTOM_PACKS) { "自定义词包数量超出上限（最多 $MAX_CUSTOM_PACKS 个）" }
                bundle.packs.entries.map { (packId, rawJson) ->
                    require(MixReadCustomPackParser.idPattern.matches(packId)) { "备份词包 ID 非法" }
                    require(packId !in MixReadCustomPackParser.RESERVED_PACK_IDS) { "备份词包 ID 与内置冲突" }
                    val bytes = rawJson.toByteArray(Charsets.UTF_8)
                    require(bytes.size in 1..MixReadCustomPackParser.MAX_JSON_RAW_BYTES) { "单个备份词包体积超限" }
                    // Gate 1: validate raw JSON via MixReadLexicon.decode.
                    val rawDecoded = MixReadLexicon.decode(bytes, isExternal = true)
                    val decodedMeta = rawDecoded.packs.singleOrNull()
                        ?: throw IllegalArgumentException("单个备份词包文件须仅包含一个词包")
                    require(decodedMeta.id == packId && (rawDecoded.contexts.isNotEmpty() || rawDecoded.rules.isNotEmpty())) {
                        "备份词包内容不一致"
                    }
                    val draft = decodeDraftFromJson(rawJson) ?: throw IllegalArgumentException("备份词包 JSON 解析失败")
                    require(draft.totalItemCount in 1..MAX_ITEMS_PER_PACK) { "单个备份词包条目数超限" }
                    // Gate 2: re-encode normalized v2 JSON and validate again via MixReadLexicon.decode.
                    val normalizedJson = MixReadCustomPackParser.encodeNormalizedJsonV2(draft)
                    val verified = MixReadLexicon.decode(normalizedJson.toByteArray(Charsets.UTF_8), isExternal = true)
                    require(verified.packs.singleOrNull()?.id == packId) { "备份词包规范化校验失败" }
                    ValidatedCustomPackFile(packId = packId, json = normalizedJson)
                }
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("MixRead 自定义词包备份损坏或不受支持：${e.message.orEmpty()}")
            } catch (_: Exception) {
                throw IllegalArgumentException("MixRead 自定义词包备份损坏或不受支持")
            }
        }

        fun restoreBundleAtomic(validated: List<ValidatedCustomPackFile>, targetDir: File) {
            if (validated.isEmpty()) return
            if (!targetDir.exists()) {
                check(targetDir.mkdirs() || targetDir.isDirectory) { "无法创建自定义词包目录" }
            }
            for (item in validated) {
                val dest = File(targetDir, "${item.packId}.json")
                writeAtomic(targetDir, dest, item.json.toByteArray(Charsets.UTF_8))
            }
        }

        fun collectBuiltInSources(): Set<String> = MixReadLexicon.builtInSources()

        private fun listPackFiles(directory: File): List<File> {
            if (!directory.isDirectory) return emptyList()
            return directory.listFiles { file ->
                file.isFile &&
                    file.extension.equals("json", ignoreCase = true) &&
                    file.length() in 1L..MixReadCustomPackParser.MAX_JSON_RAW_BYTES.toLong()
            }?.sortedBy { it.name }.orEmpty()
        }

        private fun writeAtomic(directory: File, target: File, bytes: ByteArray) {
            val temp = File(directory, "${target.name}.${System.nanoTime()}.tmp")
            try {
                FileOutputStream(temp).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                if (!temp.renameTo(target)) {
                    val backup = File(directory, "${target.name}.bak")
                    if (backup.exists()) backup.delete()
                    val hadTarget = target.exists()
                    if (hadTarget && !target.renameTo(backup)) {
                        throw IllegalStateException("无法替换旧词包文件")
                    }
                    if (!temp.renameTo(target)) {
                        if (hadTarget) backup.renameTo(target)
                        throw IllegalStateException("无法写入新词包文件")
                    }
                    if (backup.exists()) backup.delete()
                }
            } finally {
                if (temp.exists()) temp.delete()
            }
        }

        private fun decodeDraftFromJson(raw: String): CustomPackDraft? {
            val element = runCatching { jsonFormat.parseToJsonElement(raw) }.getOrNull() ?: return null
            val obj = when (element) {
                is JsonObject -> element
                is JsonArray -> element.firstOrNull() as? JsonObject
                else -> null
            } ?: return null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (!MixReadCustomPackParser.idPattern.matches(id)) return null
            val entries = (obj["entries"] as? JsonArray)?.mapNotNull { decodeEntry(it as? JsonObject) }.orEmpty()
            val rules = (obj["rules"] as? JsonArray)?.mapNotNull { decodeEntry(it as? JsonObject, defaultRule = true) }.orEmpty()
            return CustomPackDraft(
                schemaVersion = (obj["schemaVersion"]?.jsonPrimitive?.intOrNull ?: 2).coerceIn(1, 2),
                id = id,
                version = (obj["version"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1),
                sourceLanguage = obj["sourceLanguage"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "zh" },
                targetLanguage = obj["targetLanguage"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "en" },
                domain = obj["domain"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "custom" },
                displayName = obj["displayName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { id },
                description = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                tags = (obj["tags"] as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                    .orEmpty(),
                entries = entries,
                rules = rules,
            )
        }

        private fun decodeEntry(obj: JsonObject?, defaultRule: Boolean = false): CustomEntryDraft? {
            obj ?: return null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val source = obj["source"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val target = obj["target"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (id.isEmpty() || source.isEmpty() || target.isEmpty()) return null
            val level = (obj["level"]?.jsonPrimitive?.intOrNull ?: 1).coerceIn(1, 4)
            val tier = (obj["tier"]?.jsonPrimitive?.intOrNull ?: VocabTier.defaultTierForLevel(level))
                .coerceIn(VocabTier.MIN, VocabTier.MAX)
            val reading = (obj["reading"]?.jsonPrimitive?.contentOrNull
                ?: obj["phonetic"]?.jsonPrimitive?.contentOrNull).orEmpty()
            val ipaUk = obj["ipaUk"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val gloss = (obj["gloss"]?.jsonPrimitive?.contentOrNull
                ?: obj["meaning"]?.jsonPrimitive?.contentOrNull).orEmpty().ifEmpty { source }
            val isRegex = obj["isRegex"]?.jsonPrimitive?.booleanOrNull ?: false
            return CustomEntryDraft(
                id = id,
                source = source,
                target = target,
                level = level,
                tier = tier,
                partOfSpeech = obj["partOfSpeech"]?.jsonPrimitive?.contentOrNull.orEmpty().ifEmpty { if (defaultRule) "规则" else "词" },
                meaning = gloss,
                context = obj["context"]?.jsonPrimitive?.contentOrNull.orEmpty().ifEmpty { "word-boundary" },
                phonetic = reading,
                reading = reading,
                ipaUk = ipaUk,
                gloss = gloss,
                priority = (obj["priority"]?.jsonPrimitive?.intOrNull ?: if (defaultRule) 200 else 100).coerceIn(0, 1000),
                isRegex = isRegex,
                enabled = obj["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                before = (obj["before"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                after = (obj["after"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                blockBefore = (obj["blockBefore"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                blockAfter = (obj["blockAfter"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
            )
        }
    }
}
