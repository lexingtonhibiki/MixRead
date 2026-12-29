package io.mixread.source.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Safely imports local TXT / EPUB books into app-private storage with SHA-256 deduplication.
 *
 * Pure JVM methods ([importFromStream], [importFromFile], [readChapter]) are decoupled from
 * Android [Context]/[Uri] so they run directly in fast JVM unit tests.
 */
object LocalBookImporter {

    const val DEFAULT_MAX_IMPORT_BYTES: Long = 256L * 1024L * 1024L
    private const val COPY_BUFFER_BYTES = 64 * 1024

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        targetDir: File = File(context.filesDir, "local_books"),
        customTxtRules: List<TxtTocRuleDef> = emptyList(),
        existingBySha256: Map<String, File> = emptyMap(),
        maxImportBytes: Long = DEFAULT_MAX_IMPORT_BYTES,
    ): LocalImportResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "imported_book"
        val mimeHint = resolver.getType(uri)?.lowercase(Locale.ROOT)
        val formatHint = when (mimeHint) {
            "application/epub+zip" -> LocalBookFormat.EPUB
            "text/plain" -> LocalBookFormat.TXT
            else -> null
        }
        val input = resolver.openInputStream(uri)
            ?: throw LocalBookException("Cannot open input stream for URI: $uri")
        input.use { stream ->
            importFromStream(
                input = stream,
                displayName = displayName,
                targetDir = targetDir,
                formatHint = formatHint,
                maxImportBytes = maxImportBytes,
                customTxtRules = customTxtRules,
                existingBySha256 = existingBySha256,
            )
        }
    }

    fun importFromFile(
        sourceFile: File,
        targetDir: File,
        formatHint: LocalBookFormat? = null,
        maxImportBytes: Long = DEFAULT_MAX_IMPORT_BYTES,
        customTxtRules: List<TxtTocRuleDef> = emptyList(),
        existingBySha256: Map<String, File> = emptyMap(),
    ): LocalImportResult {
        if (!sourceFile.isFile) {
            throw LocalBookException("Source book file does not exist: ${sourceFile.absolutePath}")
        }
        return FileInputStream(sourceFile).use { stream ->
            importFromStream(
                input = stream,
                displayName = sourceFile.name,
                targetDir = targetDir,
                formatHint = formatHint,
                maxImportBytes = maxImportBytes,
                customTxtRules = customTxtRules,
                existingBySha256 = existingBySha256,
            )
        }
    }

    fun importFromStream(
        input: InputStream,
        displayName: String,
        targetDir: File,
        formatHint: LocalBookFormat? = null,
        maxImportBytes: Long = DEFAULT_MAX_IMPORT_BYTES,
        customTxtRules: List<TxtTocRuleDef> = emptyList(),
        existingBySha256: Map<String, File> = emptyMap(),
    ): LocalImportResult {
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw LocalBookException("Failed to create local book directory: ${targetDir.absolutePath}")
        }
        val safeName = sanitizeDisplayName(displayName)
        val tempFile = File(targetDir, ".importing-${UUID.randomUUID()}.tmp")
        var movedToNewTarget = false
        var finalFile: File? = null

        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val header = ByteArray(4)
            var headerLen = 0
            var totalBytes = 0L
            val buf = ByteArray(COPY_BUFFER_BYTES)

            FileOutputStream(tempFile).use { out ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    totalBytes += n
                    if (totalBytes > maxImportBytes) {
                        throw LocalBookException("Imported book exceeds max allowed size ($maxImportBytes bytes)")
                    }
                    if (headerLen < header.size) {
                        val copy = minOf(n, header.size - headerLen)
                        System.arraycopy(buf, 0, header, headerLen, copy)
                        headerLen += copy
                    }
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
                out.fd.sync()
            }

            if (totalBytes == 0L) {
                throw LocalBookException("Imported book file is empty")
            }

            val sha256 = digest.digest().toHexStringLower()
            val headerSlice = header.copyOf(headerLen)
            val format = detectFormat(safeName, headerSlice)
                ?: formatHint
                ?: throw LocalBookException("Unsupported local book format: $safeName")

            val titleOverride = stripKnownExtension(safeName)
            val registered = existingBySha256[sha256]
            val candidateExisting = when {
                registered != null && registered.isFile && verifiedSha256(registered, sha256) -> registered
                else -> {
                    val canonicalTarget = File(targetDir, "$sha256.${format.extension}")
                    if (canonicalTarget.isFile &&
                        canonicalTarget.length() == totalBytes &&
                        verifiedSha256(canonicalTarget, sha256)
                    ) {
                        canonicalTarget
                    } else {
                        null
                    }
                }
            }

            if (candidateExisting != null) {
                tempFile.delete()
                val meta = parseBook(
                    file = candidateExisting,
                    format = format,
                    sha256 = sha256,
                    titleOverride = titleOverride,
                    customTxtRules = customTxtRules,
                )
                return LocalImportResult(meta = meta, deduplicated = true, copiedFile = candidateExisting)
            }

            val dest = File(targetDir, "$sha256.${format.extension}")
            moveAtomically(tempFile, dest)
            finalFile = dest
            movedToNewTarget = true

            val meta = parseBook(
                file = dest,
                format = format,
                sha256 = sha256,
                titleOverride = titleOverride,
                customTxtRules = customTxtRules,
            )
            return LocalImportResult(meta = meta, deduplicated = false, copiedFile = dest)
        } catch (t: Throwable) {
            tempFile.delete()
            if (movedToNewTarget) {
                finalFile?.delete()
            }
            throw t
        }
    }

    fun readChapter(
        meta: LocalBookMeta,
        chapter: LocalBookChapter,
        includeTitle: Boolean = false,
    ): LocalChapterContent {
        val file = File(meta.localFilePath)
        return when (meta.format) {
            LocalBookFormat.TXT -> TxtBookParser.readChapter(
                file = file,
                chapter = chapter,
                charset = runCatching { Charset.forName(meta.charsetName) }.getOrElse { Charsets.UTF_8 },
                includeTitle = includeTitle,
            )
            LocalBookFormat.EPUB -> EpubBookParser.readChapter(
                file = file,
                chapter = chapter,
                includeTitle = includeTitle,
            )
        }
    }

    fun detectFormat(fileName: String?, headerBytes: ByteArray? = null): LocalBookFormat? {
        val lower = fileName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        when {
            lower.endsWith(".epub") -> return LocalBookFormat.EPUB
            lower.endsWith(".txt") -> return LocalBookFormat.TXT
        }
        if (headerBytes != null && headerBytes.size >= 4) {
            val isZip = (headerBytes[0].toInt() and 0xFF) == 0x50 &&
                (headerBytes[1].toInt() and 0xFF) == 0x4B &&
                ((headerBytes[2].toInt() and 0xFF) == 0x03 || (headerBytes[2].toInt() and 0xFF) == 0x05)
            if (isZip) return LocalBookFormat.EPUB
        }
        return null
    }

    fun computeSha256(file: File): String {
        return FileInputStream(file).use { computeSha256(it) }
    }

    fun computeSha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n > 0) digest.update(buf, 0, n)
        }
        return digest.digest().toHexStringLower()
    }

    internal fun sanitizeDisplayName(rawName: String?): String {
        val base = rawName
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            ?.replace(Regex("[\\u0000-\\u001F<>:\"|?*]"), "_")
            ?.trim()
            ?.trimStart('.')
            .orEmpty()
        val safe = base.ifEmpty { "imported_book" }
        return if (safe.length > 120) safe.take(120) else safe
    }

    private fun stripKnownExtension(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".epub") -> name.dropLast(5)
            lower.endsWith(".txt") -> name.dropLast(4)
            else -> name
        }.trim().ifEmpty { "未命名书籍" }
    }

    private fun parseBook(
        file: File,
        format: LocalBookFormat,
        sha256: String,
        titleOverride: String,
        customTxtRules: List<TxtTocRuleDef>,
    ): LocalBookMeta {
        return when (format) {
            LocalBookFormat.TXT -> TxtBookParser.parse(
                file = file,
                sha256 = sha256,
                titleOverride = titleOverride,
                customRules = customTxtRules,
            )
            LocalBookFormat.EPUB -> EpubBookParser.parse(
                file = file,
                sha256 = sha256,
                // Keep EPUB internal dc:title when present; fallback to filename if missing.
                titleOverride = null,
            ).let { meta ->
                if (meta.title.isBlank() || meta.title == file.nameWithoutExtension) {
                    meta.copy(title = titleOverride)
                } else {
                    meta
                }
            }
        }
    }

    private fun verifiedSha256(file: File, expected: String): Boolean {
        return runCatching { computeSha256(file) == expected }.getOrDefault(false)
    }

    private fun moveAtomically(src: File, dst: File) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun ByteArray.toHexStringLower(): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}
