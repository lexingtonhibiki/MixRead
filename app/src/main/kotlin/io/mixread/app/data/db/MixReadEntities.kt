package io.mixread.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Core bookshelf entity (no private-book lock columns, no comic/RSS fields).
 * Natural primary key [bookUrl] unifies web books, `local://<sha256>`, and `wikisource://<id>`.
 */
@Entity(
    tableName = "books",
    indices = [
        Index("origin"),
        Index("durChapterTime"),
        Index("isSample"),
    ],
)
data class BookEntity(
    @PrimaryKey
    val bookUrl: String,
    val tocUrl: String = bookUrl,
    val origin: String = "",
    val originName: String = "",
    val name: String,
    val author: String = "",
    val kind: String? = null,
    val coverUrl: String? = null,
    val intro: String? = null,
    val charset: String? = null,
    /** 0 = web text, 1 = local file (TXT/EPUB), 2 = built-in offline sample classic. */
    val type: Int = TYPE_WEB,
    val isSample: Boolean = false,
    val latestChapterTitle: String? = null,
    val latestChapterTime: Long = 0L,
    val lastCheckTime: Long = 0L,
    val totalChapterNum: Int = 0,
    val durChapterTitle: String? = null,
    val durChapterIndex: Int = 0,
    val durChapterPos: Int = 0,
    val durChapterTime: Long = 0L,
    val wordCount: String? = null,
    val canUpdate: Boolean = true,
    val pinned: Boolean = false,
    val sortOrder: Int = 0,
    val variable: String? = null,
) {
    companion object {
        const val TYPE_WEB = 0
        const val TYPE_LOCAL = 1
        const val TYPE_SAMPLE = 2
    }
}

/**
 * Lossless 33-column BookSource storage matching Legado v90-v131 schema identically.
 * Embedded rule objects are stored as nullable JSON object strings (never double-escaped).
 * [homepageModules] is always stored verbatim as raw text or null.
 */
@Entity(
    tableName = "book_sources",
    indices = [
        Index("enabled"),
        Index("customOrder"),
        Index("bookSourceGroup"),
    ],
)
data class BookSourceEntity(
    @PrimaryKey
    val bookSourceUrl: String,
    val bookSourceName: String,
    val bookSourceGroup: String? = null,
    val bookSourceType: Int = 0,
    val bookUrlPattern: String? = null,
    val customOrder: Int = 0,
    val enabled: Boolean = true,
    val enabledExplore: Boolean = true,
    val jsLib: String? = null,
    val enabledCookieJar: Boolean? = false,
    val concurrentRate: String? = null,
    val header: String? = null,
    val loginUrl: String? = null,
    val loginUi: String? = null,
    val loginCheckJs: String? = null,
    val coverDecodeJs: String? = null,
    val bookSourceComment: String? = null,
    val variableComment: String? = null,
    val lastUpdateTime: Long = 0L,
    val respondTime: Long = DEFAULT_RESPOND_TIME_MS,
    val weight: Int = 0,
    val exploreUrl: String? = null,
    val exploreScreen: String? = null,
    val ruleExplore: String? = null,
    val searchUrl: String? = null,
    val ruleSearch: String? = null,
    val ruleBookInfo: String? = null,
    val ruleToc: String? = null,
    val ruleContent: String? = null,
    val ruleReview: String? = null,
    val eventListener: Boolean = false,
    val customButton: Boolean = false,
    val homepageModules: String? = null,
) {
    companion object {
        const val DEFAULT_RESPOND_TIME_MS = 180_000L
    }
}

/**
 * Chapter TOC cache. Includes optional byte offsets for zero-copy local TXT random reads.
 */
@Entity(
    tableName = "chapters",
    primaryKeys = ["bookUrl", "chapterIndex"],
    indices = [Index("bookUrl")],
)
data class ChapterEntity(
    val bookUrl: String,
    val chapterIndex: Int,
    val title: String,
    val url: String,
    val baseUrl: String? = null,
    val isVolume: Boolean = false,
    val startOffset: Long? = null,
    val endOffset: Long? = null,
    val wordCount: Int = 0,
)

/**
 * Bookmarks & text highlights.
 */
@Entity(
    tableName = "bookmarks",
    indices = [
        Index("bookUrl"),
        Index("createdAtMillis"),
    ],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val bookUrl: String,
    val bookName: String,
    val bookAuthor: String = "",
    val chapterIndex: Int,
    val chapterTitle: String = "",
    val chapterPos: Int = 0,
    val selectedText: String = "",
    val note: String = "",
    val createdAtMillis: Long = 0L,
)

/**
 * Content purification / replacement rules.
 */
@Entity(
    tableName = "purify_rules",
    indices = [
        Index("enabled"),
        Index("sortOrder"),
    ],
)
data class PurifyRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val groupName: String = "",
    val pattern: String,
    val replacement: String = "",
    val isRegex: Boolean = false,
    /** Empty/blank means global; otherwise comma-separated book names or bookUrls. */
    val scope: String = "",
    val enabled: Boolean = true,
    val sortOrder: Int = 0,
)

/**
 * Per-word exposure, familiarity, scaffolding stage, first-encounter footprint,
 * and permanent "太简单" mute flag.
 */
@Entity(
    tableName = "word_states",
    indices = [
        Index("muted"),
        Index("stage"),
        Index("dueMillis"),
        Index("familiar"),
    ],
)
data class WordStateEntity(
    @PrimaryKey
    val wordId: String,
    val exposures: Int = 0,
    val correct: Int = 0,
    val familiar: Boolean = false,
    /** Scaffolding stage: 0=初见, 1=眼熟, 2=裸读, 3=隐退让位. */
    val stage: Int = 0,
    val dueMillis: Long = Long.MAX_VALUE,
    val streak: Int = 0,
    val intervalMillis: Long = 0L,
    val lastReviewAttemptId: String = "",
    val lastReviewAttemptCorrect: Boolean? = null,
    val lastExposurePageKey: String = "",
    val firstSeenMillis: Long = 0L,
    val lastReviewedMillis: Long = 0L,
    val masteredAtMillis: Long = 0L,
    /** First-encounter vocabulary footprint (write-once when first encountered). */
    val firstBookTitle: String = "",
    val firstChapterTitle: String = "",
    val firstSnippet: String = "",
    /** Permanent user mute ("太简单 · 不再出现"). */
    val muted: Boolean = false,
)

/**
 * 30-minute reading micro-receipt history.
 */
@Entity(
    tableName = "reading_receipts",
    indices = [
        Index("endedAtMillis"),
        Index("bookUrl"),
    ],
)
data class ReadingReceiptEntity(
    @PrimaryKey
    val receiptId: String,
    val endedAtMillis: Long,
    val bookUrl: String = "",
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val effectiveSeconds: Double = 0.0,
    val hanziCount: Int = 0,
    val encounterCount: Int = 0,
    val newFamiliarCount: Int = 0,
    val reviewedCount: Int = 0,
    val skippedQuiz: Boolean = false,
    val nightQuiet: Boolean = false,
    val message: String = "",
)

/**
 * Per-day rollup powering the unified learning timeline.
 */
@Entity(tableName = "daily_stats")
data class DailyStatEntity(
    /** Local ISO date key `YYYY-MM-DD`. */
    @PrimaryKey
    val dateIso: String,
    val readingSeconds: Long = 0L,
    val hanziRead: Long = 0L,
    val newWords: Int = 0,
    val exposures: Int = 0,
    val reviewsAttempted: Int = 0,
    val reviewsCorrect: Int = 0,
    val sessionsCompleted: Int = 0,
    val consolidatedWords: Int = 0,
)
