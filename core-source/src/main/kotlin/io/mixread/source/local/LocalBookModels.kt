package io.mixread.source.local

import kotlinx.serialization.Serializable
import java.io.File

@Serializable
enum class LocalBookFormat(val extension: String) {
    TXT("txt"),
    EPUB("epub"),
}

@Serializable
data class LocalBookChapter(
    val index: Int,
    val title: String,
    /** Inclusive raw byte offset for TXT files; 0 for EPUB chapters. */
    val startOffset: Long = 0L,
    /** Exclusive raw byte offset for TXT files; 0 for EPUB chapters. */
    val endOffset: Long = 0L,
    /** Normalized archive-relative entry path for EPUB chapters; null for TXT. */
    val href: String? = null,
    val wordCount: Int = 0,
)

@Serializable
data class LocalChapterImage(
    /** Original `src` or `href` attribute in chapter XHTML. */
    val src: String,
    /** Validated normalized path inside the EPUB zip archive. */
    val resolvedZipPath: String,
    val alt: String = "",
    /** Zero-based paragraph index where this image appeared. */
    val paragraphIndex: Int = 0,
)

@Serializable
data class LocalChapterContent(
    val index: Int,
    val title: String,
    val text: String,
    val images: List<LocalChapterImage> = emptyList(),
)

@Serializable
data class LocalBookMeta(
    val sha256: String,
    val format: LocalBookFormat,
    val title: String,
    val author: String = "",
    val description: String = "",
    val language: String = "",
    val publisher: String = "",
    /** Validated archive-relative path for the EPUB cover image, if any. */
    val coverEntryPath: String? = null,
    val charsetName: String = "UTF-8",
    val localFilePath: String,
    val fileSizeBytes: Long,
    val chapters: List<LocalBookChapter>,
)

@Serializable
data class TxtTocRuleDef(
    val id: String,
    val name: String,
    val chapterPattern: String,
    val enabled: Boolean = true,
    val priority: Int = 0,
)

data class LocalImportResult(
    val meta: LocalBookMeta,
    val deduplicated: Boolean,
    val copiedFile: File,
)

class ZipSecurityException(message: String) : SecurityException(message)

class LocalBookException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
