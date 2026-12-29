package io.mixread.reader.pipeline

enum class ChapterCacheSource(val logValue: String) {
    MEMORY_LAYOUT("memory_layout"),
    MEMORY_RAW("memory_raw"),
    DISK("disk"),
    REMOTE("remote"),
}

enum class ChapterWindowSlot {
    CURRENT,
    NEXT,
    PREVIOUS,
}

data class ChapterRef(
    val bookId: String,
    val bookName: String,
    val bookUrl: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val chapterUrl: String = "",
) {
    init {
        require(chapterIndex >= 0) { "chapterIndex must be non-negative, got $chapterIndex" }
    }

    fun toCacheBookKey(): CacheBookKey = CacheBookKey(name = bookName, url = bookUrl)

    fun toCacheChapterKey(): CacheChapterKey = CacheChapterKey(index = chapterIndex, title = chapterTitle)
}

/**
 * Snapshot of all reading, MixRead, lexicon, and viewport inputs that affect
 * chapter planning or pagination. Changing any field increments pipeline
 * `generation`, cancels in-flight stale jobs, and re-lays out from raw RAM/disk.
 */
data class ChapterLayoutConfig(
    val themeId: String,
    val isDark: Boolean,
    val lexiconRevision: Int,
    val densityLevel: Int,
    val vocabFloorTier: Int,
    val vocabCeilingTier: Int,
    val enabledPacksKey: String,
    val languagePair: String,
    val hintsEnabled: Boolean,
    val quotePolicy: String,
    val fontSizeSp: Float,
    val lineSpacingEm: Float,
    val viewportWidthPx: Int,
    val viewportHeightPx: Int,
    val twoPageMode: Boolean = false,
    val extraKey: String = "",
)

/**
 * Resolves chapter metadata by book ID and index so `:core-reader` stays
 * completely decoupled from `:core-source` and Room.
 */
fun interface ChapterCatalogResolver {
    suspend fun resolveChapter(bookId: String, chapterIndex: Int): ChapterRef?
}

/**
 * Fetches raw chapter content when L1 raw memory and L2 disk cache miss.
 * Bridged by `:app` to `:core-source` (`MixReadWebBook`, `WikisourceClassics`, local parsers).
 */
fun interface ChapterContentFetcher {
    suspend fun fetchContent(chapter: ChapterRef): String?
}

/**
 * Runs purification rules on raw chapter text before MixRead planning.
 * Bridged by `:app` to `:core-source`'s `ContentPurifier`.
 */
fun interface ChapterContentPurifier {
    suspend fun purify(chapter: ChapterRef, rawContent: String): String
}

/**
 * Runs MixRead vocabulary matching, replacement, and 4-stage scaffolding decay.
 * Bridged by `:app` to `:core-mixread`'s `MixReadChapterPlanner`.
 */
fun interface ChapterMixReadPlanner<TPlan> {
    suspend fun plan(
        chapter: ChapterRef,
        purifiedContent: String,
        layoutConfig: ChapterLayoutConfig,
    ): TPlan
}

data class PaginatedChapterResult<TPage>(
    val pages: List<TPage>,
    val initialPageIndex: Int,
)

/**
 * Streams the first visible screen page via [onFirstPage] before finishing
 * pagination of the remaining chapter pages.
 */
fun interface ChapterPaginator<TPlan, TPage> {
    suspend fun paginate(
        chapter: ChapterRef,
        plan: TPlan,
        layoutConfig: ChapterLayoutConfig,
        targetCharOffset: Int,
        onFirstPage: suspend (page: TPage, estimatedPageIndex: Int) -> Unit,
    ): PaginatedChapterResult<TPage>
}

data class PreparedChapter<TPage>(
    val chapter: ChapterRef,
    val generation: Long,
    val layoutConfig: ChapterLayoutConfig,
    val cacheSource: ChapterCacheSource,
    val pages: List<TPage>,
    val initialPageIndex: Int,
    val charOffset: Int,
    val isComplete: Boolean,
)

data class ChapterLoadError(
    val chapterIndex: Int,
    val reason: String,
    val cause: Throwable? = null,
)

data class ChapterWindowState<TPage>(
    val bookId: String? = null,
    val generation: Long = 0L,
    val targetChapterIndex: Int = 0,
    val targetCharOffset: Int = 0,
    val isLoading: Boolean = false,
    val currentChapter: PreparedChapter<TPage>? = null,
    val nextChapter: PreparedChapter<TPage>? = null,
    val previousChapter: PreparedChapter<TPage>? = null,
    val error: ChapterLoadError? = null,
)
