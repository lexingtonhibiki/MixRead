package io.mixread.app.di

import android.content.Context
import io.mixread.app.data.db.BookEntity
import io.mixread.app.data.db.MixReadDatabase
import io.mixread.app.data.db.toEntity
import io.mixread.app.data.feed.FeedSubscriptionStore
import io.mixread.app.data.packs.MixReadCustomPackStore
import io.mixread.app.data.prefs.MixReadPrefs
import io.mixread.app.data.repository.BookRepository
import io.mixread.app.data.repository.BookSourceRepository
import io.mixread.app.data.repository.LearningRepository
import io.mixread.app.data.repository.PurifyRuleRepository
import io.mixread.app.update.MixReadUpdater
import io.mixread.core.lexicon.MixReadLexicon
import io.mixread.reader.pipeline.ChapterDiskCache
import io.mixread.source.classics.WikisourceClassics
import io.mixread.source.http.MixReadHttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal manual DI container (zero Koin, zero reflection).
 *
 * Construction performs only a single `context.applicationContext` reference assignment so
 * `Application.onCreate` finishes in `< 1 ms` (budget `< 10 ms`). Every heavy collaborator is
 * lazily initialized on first use off the cold-start critical path.
 */
class MixReadAppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    private val warmedUp = AtomicBoolean(false)

    val database: MixReadDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MixReadDatabase.build(appContext)
    }

    val prefs: MixReadPrefs by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MixReadPrefs.fromContext(appContext)
    }

    val customPacksDir: File by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MixReadCustomPackStore.defaultDirectory(appContext.filesDir)
    }

    val customPackStore: MixReadCustomPackStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MixReadCustomPackStore(customPacksDir)
    }

    val feedStore: FeedSubscriptionStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        FeedSubscriptionStore(File(appContext.filesDir, "mixread"))
    }

    val httpClient: MixReadHttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MixReadHttpClient(
            config = MixReadHttpClient.Config(
                cacheDir = File(appContext.cacheDir, "http_cache"),
            ),
        )
    }

    val okHttpClient: OkHttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        httpClient.client
    }

    val lexicon: MixReadLexicon get() = MixReadLexicon

    val classics: WikisourceClassics by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        WikisourceClassics(
            assetOpener = { assetPath ->
                runCatching { appContext.assets.open(assetPath) }.getOrNull()
            },
        )
    }

    val chapterDiskCache: ChapterDiskCache by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val baseDir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        ChapterDiskCache.forExternalFiles(baseDir)
    }

    val localBooksDir: File by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        File(appContext.filesDir, "local_books")
    }

    val bookRepository: BookRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BookRepository(
            bookDao = database.bookDao(),
            chapterDao = database.chapterDao(),
            bookmarkDao = database.bookmarkDao(),
        )
    }

    val bookSourceRepository: BookSourceRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BookSourceRepository(database.bookSourceDao())
    }

    val purifyRuleRepository: PurifyRuleRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        PurifyRuleRepository(database.purifyRuleDao())
    }

    val learningRepository: LearningRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LearningRepository(
            wordStateDao = database.wordStateDao(),
            readingReceiptDao = database.readingReceiptDao(),
            dailyStatDao = database.dailyStatDao(),
        )
    }

    val updater: MixReadUpdater by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MixReadUpdater(appContext, okHttpClient)
    }

    /**
     * Background warm-up invoked asynchronously after `Application.onCreate` returns.
     * Safe to call multiple times; executes heavy initialization at most once.
     */
    suspend fun warmUpAsync(dispatcher: CoroutineDispatcher = Dispatchers.IO) {
        if (!warmedUp.compareAndSet(false, true)) return
        withContext(dispatcher) {
            runCatching { customPackStore.refreshLexicon() }
            runCatching { lexicon.availablePacks() }
            runCatching { seedBuiltInClassicsIfNeeded() }
        }
    }

    /**
     * Idempotently seeds the built-in Wikisource source and the 4 offline sample classics
     * (`故乡`, `三国演义`, `西游记`, `红楼梦`) without overwriting existing reading progress.
     */
    suspend fun seedBuiltInClassicsIfNeeded() {
        val sampleSource = WikisourceClassics.newSource()
        if (bookSourceRepository.findByUrl(sampleSource.bookSourceUrl) == null) {
            bookSourceRepository.upsert(sampleSource.toEntity())
        }
        val editions = runCatching { classics.catalog }.getOrNull().orEmpty()
        editions.forEachIndexed { index, edition ->
            val existing = bookRepository.findBook(edition.url)
            if (existing == null) {
                bookRepository.saveBook(
                    BookEntity(
                        bookUrl = edition.url,
                        tocUrl = edition.url,
                        origin = sampleSource.bookSourceUrl,
                        originName = sampleSource.bookSourceName,
                        name = edition.title,
                        author = edition.author,
                        kind = edition.kind,
                        intro = edition.intro,
                        type = BookEntity.TYPE_SAMPLE,
                        isSample = true,
                        latestChapterTitle = edition.chapters.lastOrNull()?.title,
                        totalChapterNum = edition.chapters.size,
                        durChapterTitle = edition.chapters.firstOrNull()?.title,
                        canUpdate = false,
                        sortOrder = index,
                    ),
                )
            }
        }
    }
}
