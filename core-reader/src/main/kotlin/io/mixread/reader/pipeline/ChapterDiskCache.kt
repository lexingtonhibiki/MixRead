package io.mixread.reader.pipeline

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

data class CacheBookKey(
    val name: String,
    val url: String,
)

data class CacheChapterKey(
    val index: Int,
    val title: String,
) {
    init {
        require(index >= 0) { "chapter index must be non-negative, got $index" }
    }
}

/**
 * Legacy-compatible chapter text disk cache using exact direct path lookup
 * (zero `listFiles()` scan on the hot path):
 *
 * `<book_cache>/<sanitized9 + md5_16(bookUrl)>/<"%05d-%s.nb">`
 *
 * Writes use UTF-8 into a unique sibling `.tmp` file followed by an atomic
 * replace so readers never observe truncated content.
 */
class ChapterDiskCache(
    val bookCacheDir: File,
    private val syncOnWrite: Boolean = true,
) {
    private val tempSequence = AtomicLong(0L)
    private val writeLocks = Array(LOCK_STRIPE_COUNT) { Any() }

    /**
     * Reads cached UTF-8 chapter text directly by path. Returns `null` when
     * missing, empty, or unreadable.
     */
    fun read(book: CacheBookKey, chapter: CacheChapterKey): String? {
        val file = resolveChapterFile(book, chapter) ?: return null
        if (!file.isFile) return null
        return try {
            val content = file.readText(Charsets.UTF_8)
            content.ifEmpty { null }
        } catch (_: IOException) {
            null
        }
    }

    fun read(bookName: String, bookUrl: String, chapterIndex: Int, chapterTitle: String): String? =
        read(CacheBookKey(bookName, bookUrl), CacheChapterKey(chapterIndex, chapterTitle))

    /**
     * Atomically writes UTF-8 chapter text via `.tmp` -> rename/replace.
     * Skips empty content to match legacy cache semantics.
     */
    fun write(book: CacheBookKey, chapter: CacheChapterKey, content: String): Boolean {
        if (content.isEmpty()) return false
        val target = resolveChapterFile(book, chapter) ?: return false
        val lock = writeLocks[(target.path.hashCode() and Int.MAX_VALUE) % LOCK_STRIPE_COUNT]
        synchronized(lock) {
            val parent = target.parentFile ?: return false
            if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                return false
            }
            val tmp = File(
                parent,
                "${target.name}.${tempSequence.incrementAndGet()}.${System.nanoTime()}.tmp",
            )
            return try {
                FileOutputStream(tmp).use { output ->
                    output.write(content.toByteArray(Charsets.UTF_8))
                    output.flush()
                    if (syncOnWrite) {
                        runCatching { output.fd.sync() }
                    }
                }
                moveAtomically(tmp, target)
            } catch (_: IOException) {
                false
            } finally {
                if (tmp.exists()) {
                    tmp.delete()
                }
            }
        }
    }

    fun write(
        bookName: String,
        bookUrl: String,
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
    ): Boolean = write(CacheBookKey(bookName, bookUrl), CacheChapterKey(chapterIndex, chapterTitle), content)

    fun contains(book: CacheBookKey, chapter: CacheChapterKey): Boolean {
        val file = resolveChapterFile(book, chapter) ?: return false
        return file.isFile && file.length() > 0L
    }

    fun deleteChapter(book: CacheBookKey, chapter: CacheChapterKey): Boolean {
        val file = resolveChapterFile(book, chapter) ?: return false
        if (!file.exists()) return true
        val lock = writeLocks[(file.path.hashCode() and Int.MAX_VALUE) % LOCK_STRIPE_COUNT]
        return synchronized(lock) {
            !file.exists() || file.delete()
        }
    }

    /**
     * Deletes all cached chapters and temp files belonging to one book.
     */
    fun deleteBook(book: CacheBookKey): Boolean {
        val dir = resolveBookDir(book) ?: return false
        if (!dir.exists()) return true
        return dir.deleteRecursively()
    }

    fun deleteBook(bookName: String, bookUrl: String): Boolean =
        deleteBook(CacheBookKey(bookName, bookUrl))

    /**
     * Removes all cached book directories while keeping [bookCacheDir] itself.
     */
    fun clearAll(): Boolean {
        if (!bookCacheDir.exists()) return true
        val children = bookCacheDir.listFiles() ?: return true
        var allDeleted = true
        for (child in children) {
            if (!child.deleteRecursively()) {
                allDeleted = false
            }
        }
        return allDeleted
    }

    /**
     * Computes disk usage for one book (off the reading hot path).
     */
    fun bookCacheSizeBytes(book: CacheBookKey): Long {
        val dir = resolveBookDir(book) ?: return 0L
        if (!dir.isDirectory) return 0L
        return dir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    /**
     * Cleans orphaned `.tmp` files under one book folder (off the reading hot path).
     */
    fun purgeTempFiles(book: CacheBookKey): Int {
        val dir = resolveBookDir(book) ?: return 0
        if (!dir.isDirectory) return 0
        val temps = dir.listFiles { file -> file.isFile && file.name.endsWith(".tmp") } ?: return 0
        var removed = 0
        for (file in temps) {
            if (file.delete()) removed++
        }
        return removed
    }

    fun bookDirectory(book: CacheBookKey): File =
        File(bookCacheDir, bookFolderName(book.name, book.url))

    fun chapterFile(book: CacheBookKey, chapter: CacheChapterKey): File =
        File(bookDirectory(book), chapterFileName(chapter.index, chapter.title))

    private fun resolveBookDir(book: CacheBookKey): File? {
        val rootPath = bookCacheDir.toPath().toAbsolutePath().normalize()
        val candidate = rootPath.resolve(bookFolderName(book.name, book.url)).normalize()
        return if (candidate.parent == rootPath) candidate.toFile() else null
    }

    private fun resolveChapterFile(book: CacheBookKey, chapter: CacheChapterKey): File? {
        val dir = resolveBookDir(book) ?: return null
        val dirPath = dir.toPath().toAbsolutePath().normalize()
        val candidate = dirPath.resolve(chapterFileName(chapter.index, chapter.title)).normalize()
        return if (candidate.parent == dirPath) candidate.toFile() else null
    }

    private fun moveAtomically(source: File, target: File): Boolean {
        if (source.renameTo(target)) return true
        return try {
            try {
                Files.move(
                    source.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    source.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            true
        } catch (_: IOException) {
            false
        }
    }

    companion object {
        const val DEFAULT_CACHE_FOLDER_NAME = "book_cache"
        const val DEFAULT_CHAPTER_SUFFIX = "nb"
        private const val LOCK_STRIPE_COUNT = 16
        private val INVALID_FILENAME_REGEX = Regex("[\\\\/:*?\"<>|.]")
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        fun forExternalFiles(
            externalFilesDir: File,
            syncOnWrite: Boolean = true,
        ): ChapterDiskCache = ChapterDiskCache(
            bookCacheDir = File(externalFilesDir, DEFAULT_CACHE_FOLDER_NAME),
            syncOnWrite = syncOnWrite,
        )

        /**
         * Matches legacy `Book.getFolderNameNoCache()`:
         * strip `[\/:*?"<>|.]`, take first 9 chars, append 16-char lowercase MD5 slice `[8, 24)` of `bookUrl`.
         */
        fun bookFolderName(bookName: String, bookUrl: String): String {
            val sanitized = bookName.replace(INVALID_FILENAME_REGEX, "")
            val prefix = sanitized.substring(0, min(9, sanitized.length))
            return prefix + md5Encode16(bookUrl)
        }

        /**
         * Matches legacy `BookChapter.getFileName()`:
         * `"%05d-%s.nb"` with lowercase 16-char MD5 slice `[8, 24)` of `chapterTitle`.
         */
        fun chapterFileName(
            chapterIndex: Int,
            chapterTitle: String,
            suffix: String = DEFAULT_CHAPTER_SUFFIX,
        ): String {
            require(chapterIndex >= 0) { "chapter index must be non-negative, got $chapterIndex" }
            val safeSuffix = suffix.replace(INVALID_FILENAME_REGEX, "").ifEmpty { DEFAULT_CHAPTER_SUFFIX }
            return String.format(Locale.ROOT, "%05d-%s.%s", chapterIndex, md5Encode16(chapterTitle), safeSuffix)
        }

        /**
         * Matches legacy `MD5Utils.md5Encode16`: lowercase UTF-8 MD5 hex characters `[8, 24)`.
         */
        fun md5Encode16(value: String): String {
            val digest = MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
            val hex = CharArray(digest.size * 2)
            for (i in digest.indices) {
                val byte = digest[i].toInt() and 0xFF
                hex[i * 2] = HEX_CHARS[byte ushr 4]
                hex[i * 2 + 1] = HEX_CHARS[byte and 0x0F]
            }
            return String(hex, 8, 16)
        }
    }
}
