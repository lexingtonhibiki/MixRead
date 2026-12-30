package io.mixread.app.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.mixread.app.MixReadApp
import io.mixread.app.data.db.BookEntity
import io.mixread.app.data.db.BookSourceEntityCodec
import io.mixread.app.data.db.ChapterEntity
import io.mixread.app.data.db.PurifyRuleEntity
import io.mixread.app.data.db.WordStateEntity
import io.mixread.app.data.db.toEntity as toSourceEntity
import io.mixread.app.data.db.toModel
import io.mixread.app.data.feed.CachedFeedArticleBody
import io.mixread.app.ui.bookshelf.BookshelfBookItem
import io.mixread.app.ui.bookshelf.BookshelfScreen
import io.mixread.app.ui.bookshelf.BuiltInClassicBooks
import io.mixread.app.ui.bookshelf.ClassicBookItem
import io.mixread.app.ui.feeds.FeedInitialDiscoveryPrompt
import io.mixread.app.ui.feeds.FeedSubscriptionsScreen
import io.mixread.app.ui.feeds.deriveDefaultLinkTitle
import io.mixread.app.ui.learn.FootprintWordUi
import io.mixread.app.ui.learn.LearningHubScreen
import io.mixread.app.ui.learn.StudySwipeQuizScreen
import io.mixread.app.ui.learn.VocabSizeTestScreen
import io.mixread.app.ui.mixread.MixReadPackChip
import io.mixread.app.ui.mixread.MixReadReadingReceiptCard
import io.mixread.app.ui.mixread.MixReadSettingsSheet
import io.mixread.app.ui.onboarding.OnboardingScreen
import io.mixread.app.ui.packs.CustomPackCardUi
import io.mixread.app.ui.packs.CustomPackManagerScreen
import io.mixread.app.ui.packs.CustomPackPreviewErrorUi
import io.mixread.app.ui.packs.CustomPackPreviewUi
import io.mixread.app.ui.reader.MixReadNightSummaryHolder
import io.mixread.app.ui.reader.ReaderActivity
import io.mixread.app.ui.reader.toEntity
import io.mixread.app.ui.reader.toWordProgress
import io.mixread.app.ui.search.BookSearchScreen
import io.mixread.app.ui.search.BookSearchUiState
import io.mixread.app.ui.search.ConcurrentBookSearcher
import io.mixread.app.ui.search.SearchBookDetailState
import io.mixread.app.ui.search.SearchResultItem
import io.mixread.app.ui.settings.SettingsHubScreen
import io.mixread.app.ui.sources.PurifyRuleManageScreen
import io.mixread.app.ui.sources.SourceManageScreen
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.assessment.VocabAssessmentResult
import io.mixread.core.fsrs.Fsrs5Scheduler
import io.mixread.core.fsrs.FsrsCardState
import io.mixread.core.fsrs.WordVisibilityStatus
import io.mixread.core.lexicon.CustomImportPreview
import io.mixread.core.lexicon.MixReadCustomPackParser
import io.mixread.core.lexicon.MixReadLexicon
import io.mixread.core.lexicon.MixReadLocaleMapper
import io.mixread.core.review.MixReadReviewPolicy
import io.mixread.core.review.MixReadWordProgress
import io.mixread.core.review.ReviewWordEntry
import io.mixread.core.review.StudyQuizCard
import io.mixread.core.review.StudyQuizSnippet
import io.mixread.core.review.StudyQuizWordCandidate
import io.mixread.core.review.StudySwipeAction
import io.mixread.core.review.StudySwipeQuizEngine
import io.mixread.reader.eyecare.EyeCareViewEffect
import io.mixread.reader.eyecare.EyeProtectionPreviewState
import io.mixread.reader.speech.MixReadSpeech
import io.mixread.source.local.LocalBookImporter
import io.mixread.source.model.BookSource
import io.mixread.source.model.SearchBook
import io.mixread.source.web.FeedSubscriptionEngine
import io.mixread.source.web.MixReadWebBook
import io.mixread.source.web.ResolvedUrlNovel
import io.mixread.source.web.SmartNovelSourceDetector
import io.mixread.source.web.SourceSearchEvent
import io.mixread.source.web.UpstreamDiscoveryResult
import io.mixread.source.web.UrlArticleExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale

private const val FEED_PREVIEW_BOOK_URL = "mixread://feed-preview"

private sealed interface MainOverlay {
    data object None : MainOverlay
    data object Search : MainOverlay
    data object Sources : MainOverlay
    data object PurifyRules : MainOverlay
    data object Packs : MainOverlay
    data object StudyQuiz : MainOverlay
    data object VocabAssessment : MainOverlay
    data object Feeds : MainOverlay
}

class MainActivity : ComponentActivity() {

    private var speech: MixReadSpeech? = null
    private val pendingRouteState = mutableStateOf<String?>(null)

    private fun ensureSpeech(): MixReadSpeech {
        return speech ?: MixReadSpeech(this).also { speech = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as MixReadApp).container
        pendingRouteState.value = intent?.getStringExtra(ReaderActivity.EXTRA_OPEN_MAIN_ROUTE)

        setContent {
            val prefs by container.prefs.state.collectAsState()
            val previewKelvin by EyeProtectionPreviewState.previewKelvin.collectAsState()

            // Real-time pure color-temperature eye-care overlay on Window DecorView.
            LaunchedEffect(prefs.eyeCareEnabled, prefs.eyeCareKelvin, previewKelvin) {
                EyeCareViewEffect.applyFromKelvin(
                    view = window.decorView,
                    enabled = prefs.eyeCareEnabled,
                    kelvin = prefs.eyeCareKelvin,
                    previewKelvin = previewKelvin,
                )
            }

            MixReadTheme(
                themeId = prefs.themeId,
                darkTheme = prefs.isDark,
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MixReadRoot(
                        activity = this,
                        pendingRoute = pendingRouteState.value,
                        onRouteConsumed = { pendingRouteState.value = null },
                        ensureSpeech = ::ensureSpeech,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(ReaderActivity.EXTRA_OPEN_MAIN_ROUTE)?.let { route ->
            pendingRouteState.value = route
        }
    }

    override fun onDestroy() {
        speech?.close()
        speech = null
        super.onDestroy()
    }

    fun openReader(
        bookUrl: String,
        chapterIndex: Int = 0,
        charOffset: Int = 0,
    ) {
        val intent = ReaderActivity.createIntent(
            context = this,
            bookUrl = bookUrl,
            chapterIndex = chapterIndex.coerceAtLeast(0),
            charOffset = charOffset.coerceAtLeast(0),
            firstFrameStartedAtNanos = SystemClock.elapsedRealtimeNanos(),
        )
        startActivity(intent)
    }

    companion object {
        const val EXTRA_BOOK_URL = ReaderActivity.EXTRA_BOOK_URL
        const val EXTRA_CHAPTER_INDEX = ReaderActivity.EXTRA_CHAPTER_INDEX
        const val EXTRA_CHAR_OFFSET = ReaderActivity.EXTRA_CHAR_OFFSET
    }
}

@Composable
private fun MixReadRoot(
    activity: MainActivity,
    pendingRoute: String?,
    onRouteConsumed: () -> Unit,
    ensureSpeech: () -> MixReadSpeech,
) {
    val container = (activity.application as MixReadApp).container
    val prefs by container.prefs.state.collectAsState()
    val shelfEntities by container.bookRepository.observeShelf().collectAsState(initial = emptyList())
    val sourceEntities by container.bookSourceRepository.observeAll().collectAsState(initial = emptyList())
    val purifyEntities by container.purifyRuleRepository.observeAll().collectAsState(initial = emptyList())
    val wordStateEntities by container.learningRepository.observeWordStates().collectAsState(initial = emptyList())
    val receiptEntities by container.learningRepository.observeRecentReceipts().collectAsState(initial = emptyList())
    val dailyStatEntities by container.learningRepository.observeDailyStats().collectAsState(initial = emptyList())
    val nightSummary by MixReadNightSummaryHolder.pending.collectAsState()
    val externalPackRevision by MixReadLexicon.externalRevision.collectAsState()
    val feedSnapshot by container.feedStore.state.collectAsState()

    val scope = rememberCoroutineScope()
    val webBook = remember(container) {
        MixReadWebBook(
            httpClient = container.httpClient,
            classics = container.classics,
        )
    }

    var selectedTab by remember { mutableStateOf(MainTab.BOOKSHELF) }
    var overlay by remember { mutableStateOf<MainOverlay>(MainOverlay.None) }
    var isGridView by remember { mutableStateOf(true) }
    var showMixReadSheet by remember { mutableStateOf(false) }
    var quizCards by remember { mutableStateOf<List<StudyQuizCard>>(emptyList()) }
    var quizLoading by remember { mutableStateOf(false) }
    var cachedClassicSentences by remember { mutableStateOf<List<StudyQuizSnippet>>(emptyList()) }
    var feedCacheStats by remember { mutableStateOf(0 to 0L) }
    var feedsInitialTab by remember { mutableStateOf(0) }
    var pendingFeedDiscovery by remember { mutableStateOf<FeedInitialDiscoveryPrompt?>(null) }

    LaunchedEffect(Unit) {
        feedCacheStats = withContext(Dispatchers.IO) {
            container.feedStore.snapshot()
            container.feedStore.cacheStats()
        }
    }

    LaunchedEffect(feedSnapshot.cachedBodyOrder) {
        feedCacheStats = withContext(Dispatchers.IO) {
            container.feedStore.cacheStats()
        }
    }

    fun launchSwipeQuiz() {
        overlay = MainOverlay.StudyQuiz
        quizLoading = true
        quizCards = emptyList()
        scope.launch {
            val deck = withContext(Dispatchers.Default) {
                val sentencePool = cachedClassicSentences.ifEmpty {
                    buildClassicSentencePool(container.classics).also { cachedClassicSentences = it }
                }
                val activePair = prefs.languagePair
                val activePackIds = MixReadLexicon.availablePacks(activePair).map { it.id }.toSet()
                val isZhEn = MixReadLocaleMapper.isChineseToEnglishPair(activePair)
                val stateMap = wordStateEntities.associateBy { it.wordId }
                val activeEntries = MixReadLexicon.entries.filter { entry ->
                    val pairMatch = if (isZhEn) {
                        entry.effectivePackId in activePackIds || !entry.effectivePackId.startsWith("custom-")
                    } else {
                        entry.effectivePackId in activePackIds
                    }
                    val tierOk = entry.tier in prefs.vocabFloorTier..prefs.vocabCeilingTier
                    pairMatch && (tierOk || (stateMap[entry.id]?.exposures ?: 0) > 0)
                }
                val sourceEntries = if (activeEntries.isNotEmpty()) activeEntries else MixReadLexicon.entries
                val reviewEntries = sourceEntries.map { e ->
                    ReviewWordEntry(
                        id = e.id,
                        source = e.source,
                        target = e.target,
                        meaning = e.meaning,
                        pos = e.pos,
                        domain = e.domain,
                        reading = e.reading,
                        ipaUk = e.ipaUk,
                        tier = e.tier,
                    )
                }
                val candidates = reviewEntries.map { entry ->
                    val st = stateMap[entry.id]
                    StudyQuizWordCandidate(
                        entry = entry,
                        exposures = st?.exposures ?: 0,
                        familiar = st?.familiar ?: false,
                        muted = st?.muted ?: false,
                        dueMillis = st?.dueMillis ?: Long.MAX_VALUE,
                        lastSeenMillis = st?.lastReviewedMillis ?: st?.firstSeenMillis ?: 0L,
                        snippet = st?.firstSnippet?.takeIf { it.isNotBlank() }?.let { snip ->
                            StudyQuizSnippet(
                                text = snip,
                                bookTitle = st.firstBookTitle,
                                chapterTitle = st.firstChapterTitle,
                            )
                        },
                    )
                }
                val allReviewForDistractors = MixReadLexicon.entries.map { e ->
                    ReviewWordEntry(
                        id = e.id,
                        source = e.source,
                        target = e.target,
                        meaning = e.meaning,
                        pos = e.pos,
                        domain = e.domain,
                        reading = e.reading,
                        ipaUk = e.ipaUk,
                        tier = e.tier,
                    )
                }
                val distractorIndex = MixReadReviewPolicy.distractorIndex(
                    entries = allReviewForDistractors,
                    revision = externalPackRevision,
                )
                StudySwipeQuizEngine.buildDeck(
                    candidates = candidates,
                    distractorIndex = distractorIndex,
                    deckSize = StudySwipeQuizEngine.DEFAULT_DECK_SIZE,
                    nowMillis = System.currentTimeMillis(),
                    englishAccent = prefs.englishAccent,
                    fallbackSnippetProvider = { src ->
                        if (src.isBlank()) null
                        else sentencePool.firstOrNull { src in it.text }
                    },
                )
            }
            quizCards = deck
            quizLoading = false
        }
    }

    LaunchedEffect(pendingRoute) {
        when (pendingRoute) {
            "packs" -> {
                overlay = MainOverlay.Packs
                onRouteConsumed()
            }
            "learn" -> {
                overlay = MainOverlay.None
                selectedTab = MainTab.LEARN
                onRouteConsumed()
            }
            null -> Unit
            else -> onRouteConsumed()
        }
    }

    // Concurrent streaming search state
    var searchState by remember { mutableStateOf(BookSearchUiState()) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchDetailJob by remember { mutableStateOf<Job?>(null) }
    var lastSearchCache by remember { mutableStateOf<Map<String, Pair<BookSource, SearchBook>>>(emptyMap()) }

    val enabledSourceCount = remember(sourceEntities) { sourceEntities.count { it.enabled } }
    LaunchedEffect(enabledSourceCount) {
        searchState = searchState.copy(enabledSourceCount = enabledSourceCount)
    }

    // Custom pack cards synchronized with installed directory + lexicon revision
    var customPackCards by remember { mutableStateOf<List<CustomPackCardUi>>(emptyList()) }
    LaunchedEffect(externalPackRevision, prefs.enabledPacks) {
        val summaries = withContext(Dispatchers.IO) { container.customPackStore.listPackSummaries() }
        customPackCards = summaries.map { summary ->
            CustomPackCardUi(
                id = summary.id,
                displayName = summary.displayName,
                description = summary.description,
                languagePair = summary.languagePair,
                entryCount = summary.entryCount,
                ruleCount = summary.ruleCount,
                enabled = summary.id in prefs.enabledPacks,
            )
        }
    }

    val availablePacks = remember(externalPackRevision, prefs.languagePair) {
        MixReadLexicon.availablePacks(prefs.languagePair).map { meta ->
            MixReadPackChip(
                id = meta.id,
                displayName = meta.displayName,
                wordCount = meta.wordCount,
                languagePair = meta.languagePair,
                isBuiltIn = meta.isBuiltIn,
            )
        }
    }
    val availableLanguagePairs = remember(externalPackRevision) {
        val pairs = linkedSetOf("zh-en")
        MixReadLexicon.availablePacks(null).forEach { pairs.add(it.languagePair) }
        pairs.toList()
    }

    // Local TXT / EPUB importer via SAF
    val importLocalLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val imported = LocalBookImporter.importFromUri(
                    context = activity,
                    uri = uri,
                    targetDir = container.localBooksDir,
                )
                val meta = imported.meta
                val bookUrl = "local://${meta.sha256}"
                val book = BookEntity(
                    bookUrl = bookUrl,
                    tocUrl = meta.localFilePath,
                    origin = "local://${meta.format.extension}",
                    originName = "本地 ${meta.format.name}",
                    name = meta.title,
                    author = meta.author,
                    intro = meta.description.ifBlank { null },
                    charset = meta.charsetName,
                    type = BookEntity.TYPE_LOCAL,
                    isSample = false,
                    latestChapterTitle = meta.chapters.lastOrNull()?.title,
                    totalChapterNum = meta.chapters.size,
                    durChapterTitle = meta.chapters.firstOrNull()?.title,
                    durChapterTime = System.currentTimeMillis(),
                    canUpdate = false,
                )
                val chapters = meta.chapters.map { ch ->
                    ChapterEntity(
                        bookUrl = bookUrl,
                        chapterIndex = ch.index,
                        title = ch.title,
                        url = ch.href ?: "txt://${ch.startOffset}-${ch.endOffset}",
                        baseUrl = meta.localFilePath,
                        startOffset = ch.startOffset,
                        endOffset = ch.endOffset,
                        wordCount = ch.wordCount,
                    )
                }
                withContext(Dispatchers.IO) {
                    container.bookRepository.saveBook(book)
                    container.bookRepository.replaceChapters(bookUrl, chapters)
                }
                if (imported.deduplicated) {
                    Toast.makeText(activity, "已打开本地已有书籍《${meta.title}》", Toast.LENGTH_SHORT).show()
                }
                activity.openReader(bookUrl = bookUrl, chapterIndex = 0, charOffset = 0)
            }.onFailure { err ->
                Toast.makeText(activity, "导入失败：${err.message ?: "格式不支持"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        searchJob = null
        searchState = searchState.copy(isSearching = false)
    }

    fun startSearch(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            cancelSearch()
            searchState = searchState.copy(
                query = "",
                searchedSourceCount = 0,
                results = emptyList(),
                errorMessage = null,
            )
            return
        }

        searchJob?.cancel()
        val enabledModels = sourceEntities.filter { it.enabled }.map { it.toModel() }
        if (enabledModels.isEmpty()) {
            searchState = searchState.copy(
                query = query,
                isSearching = false,
                enabledSourceCount = 0,
                searchedSourceCount = 0,
                results = emptyList(),
                errorMessage = null,
            )
            return
        }

        searchState = searchState.copy(
            query = query,
            isSearching = true,
            enabledSourceCount = enabledModels.size,
            searchedSourceCount = 0,
            results = emptyList(),
            errorMessage = null,
        )
        val cachedLookup = HashMap<String, Pair<BookSource, SearchBook>>()
        lastSearchCache = emptyMap()

        searchJob = scope.launch {
            var completedCount = 0
            var merged = emptyList<SearchResultItem>()
            webBook.searchBooksFlow(
                sources = enabledModels,
                key = query,
                page = 1,
                sortByPriority = true,
            ).catch { err ->
                if (err !is CancellationException) {
                    searchState = searchState.copy(
                        isSearching = false,
                        errorMessage = "搜书异常：${err.message ?: "请重试"}",
                    )
                }
            }.collect { event ->
                completedCount++
                when (event) {
                    is SourceSearchEvent.Results -> {
                        val incoming = event.books.map { book ->
                            val id = "${event.source.bookSourceUrl}|${book.bookUrl}"
                            cachedLookup[id] = event.source to book
                            SearchResultItem(
                                id = id,
                                bookUrl = book.bookUrl,
                                name = book.name,
                                author = book.author,
                                latestChapterTitle = book.latestChapterTitle.orEmpty(),
                                intro = book.intro.orEmpty(),
                                sourceUrl = event.source.bookSourceUrl,
                                sourceName = event.source.bookSourceName,
                                respondTimeMs = event.elapsedMs.coerceAtLeast(1L),
                                kind = book.kind.orEmpty(),
                                wordCount = book.wordCount.orEmpty(),
                            )
                        }
                        if (incoming.isNotEmpty()) {
                            merged = ConcurrentBookSearcher.mergeSorted(merged, incoming)
                            lastSearchCache = cachedLookup.toMap()
                        }
                        // Persist measured response time asynchronously to speed up future searches.
                        launch(Dispatchers.IO) {
                            runCatching {
                                container.bookSourceRepository.updateRespondTime(
                                    url = event.source.bookSourceUrl,
                                    respondTimeMs = event.elapsedMs,
                                )
                            }
                        }
                    }
                    is SourceSearchEvent.Failure -> {
                        // Individual source failures are isolated to keep fast sources streaming.
                    }
                }
                searchState = searchState.copy(
                    searchedSourceCount = completedCount,
                    results = merged,
                )
            }
            searchState = searchState.copy(
                isSearching = false,
                searchedSourceCount = completedCount,
            )
        }
    }

    fun loadSearchDetail(item: SearchResultItem) {
        val pair = lastSearchCache[item.id] ?: return
        val (source, searchBook) = pair
        searchDetailJob?.cancel()
        searchState = searchState.copy(
            selectedDetail = SearchBookDetailState(item = item, loading = true),
        )
        searchDetailJob = scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val info = webBook.getBookInfo(source, searchBook.toSourceBook())
                    val chapters = webBook.getChapterList(source, info)
                    info to chapters
                }
            }.onSuccess { (info, chapters) ->
                searchState = searchState.copy(
                    selectedDetail = SearchBookDetailState(
                        item = item,
                        loading = false,
                        intro = info.intro?.takeIf { it.isNotBlank() } ?: item.intro,
                        chapters = chapters.map { it.title },
                    ),
                )
            }.onFailure { err ->
                if (err is CancellationException) return@onFailure
                searchState = searchState.copy(
                    selectedDetail = SearchBookDetailState(
                        item = item,
                        loading = false,
                        errorMessage = "详情加载失败：${err.message ?: "可尝试直接加入书架"}",
                    ),
                )
            }
        }
    }

    suspend fun saveSearchBookToShelf(item: SearchResultItem): BookEntity {
        val pair = lastSearchCache[item.id]
        val existing = withContext(Dispatchers.IO) { container.bookRepository.findBook(item.bookUrl) }
        val entity = existing?.copy(durChapterTime = System.currentTimeMillis()) ?: BookEntity(
            bookUrl = item.bookUrl,
            tocUrl = pair?.second?.tocUrl?.ifBlank { item.bookUrl } ?: item.bookUrl,
            origin = item.sourceUrl,
            originName = item.sourceName,
            name = item.name,
            author = item.author,
            kind = item.kind.ifBlank { null },
            coverUrl = pair?.second?.coverUrl,
            intro = item.intro.ifBlank { null },
            type = BookEntity.TYPE_WEB,
            isSample = false,
            latestChapterTitle = item.latestChapterTitle.ifBlank { null },
            durChapterTime = System.currentTimeMillis(),
            wordCount = item.wordCount.ifBlank { null },
            canUpdate = true,
        )
        withContext(Dispatchers.IO) { container.bookRepository.saveBook(entity) }
        return entity
    }

    fun openClassic(classic: ClassicBookItem) {
        MixReadNightSummaryHolder.consume()
        scope.launch {
            withContext(Dispatchers.IO) { container.seedBuiltInClassicsIfNeeded() }
            activity.openReader(bookUrl = classic.bookUrl, chapterIndex = 0, charOffset = 0)
        }
    }

    suspend fun persistExtractedArticleAndOpen(
        url: String,
        article: io.mixread.source.web.ExtractedWebArticle,
    ) {
        val (bookUrl, title) = withContext(Dispatchers.IO) {
            val bodyText = article.content.trim()
            if (bodyText.isBlank()) {
                error("未能提取到有效正文内容")
            }
            val resolvedTitle = article.title.trim().ifBlank {
                if (article.isWeChatOfficial) "微信公众号文章" else article.siteName.ifBlank { "网页文章" }
            }
            val resolvedOriginName = if (article.isWeChatOfficial) {
                "微信公众号"
            } else {
                article.siteName.trim().ifBlank { "网页文章" }
            }
            val dir = container.localBooksDir
            if (!dir.exists() && !dir.mkdirs()) {
                error("无法创建本地存储目录")
            }
            val sha256 = sha256Hex("web-article|$url")
            val outFile = File(dir, "$sha256.txt")
            val tmpFile = File(dir, ".article-$sha256.tmp")
            val utf8Bytes = bodyText.toByteArray(Charsets.UTF_8)
            tmpFile.writeBytes(utf8Bytes)
            if (!tmpFile.renameTo(outFile)) {
                outFile.writeBytes(utf8Bytes)
                tmpFile.delete()
            }
            val nowMs = System.currentTimeMillis()
            val localBookUrl = "local://$sha256"
            val book = BookEntity(
                bookUrl = localBookUrl,
                tocUrl = outFile.absolutePath,
                origin = url,
                originName = resolvedOriginName,
                name = resolvedTitle,
                author = article.author.trim(),
                intro = url,
                charset = Charsets.UTF_8.name(),
                type = BookEntity.TYPE_LOCAL,
                isSample = false,
                latestChapterTitle = resolvedTitle,
                totalChapterNum = 1,
                durChapterTitle = resolvedTitle,
                durChapterIndex = 0,
                durChapterPos = 0,
                durChapterTime = nowMs,
                wordCount = "${bodyText.length} 字",
                canUpdate = false,
            )
            val chapter = ChapterEntity(
                bookUrl = localBookUrl,
                chapterIndex = 0,
                title = resolvedTitle,
                url = "txt://0-${utf8Bytes.size}",
                baseUrl = outFile.absolutePath,
                startOffset = 0L,
                endOffset = utf8Bytes.size.toLong(),
                wordCount = bodyText.length,
            )
            container.bookRepository.saveBook(book)
            container.bookRepository.replaceChapters(localBookUrl, listOf(chapter))
            localBookUrl to resolvedTitle
        }
        MixReadNightSummaryHolder.consume()
        Toast.makeText(activity, "已保存离线文章《$title》", Toast.LENGTH_SHORT).show()
        activity.openReader(bookUrl = bookUrl, chapterIndex = 0, charOffset = 0)
    }

    suspend fun persistResolvedNovelAndOpen(resolved: ResolvedUrlNovel) {
        data class SavedNovelMeta(val bookUrl: String, val name: String, val count: Int, val index: Int)
        val saved = withContext(Dispatchers.IO) {
            container.bookSourceRepository.upsert(resolved.source.toSourceEntity())
            val existing = container.bookRepository.findBook(resolved.bookUrl)
            val resolvedIndex = if (resolved.usedTocHop) {
                resolved.startChapterIndex.coerceIn(0, (resolved.chapters.size - 1).coerceAtLeast(0))
            } else {
                existing?.durChapterIndex?.coerceIn(0, (resolved.chapters.size - 1).coerceAtLeast(0))
                    ?: resolved.startChapterIndex.coerceIn(0, (resolved.chapters.size - 1).coerceAtLeast(0))
            }
            val nowMs = System.currentTimeMillis()
            val name = resolved.title.trim().ifBlank { resolved.source.bookSourceName }
            val book = BookEntity(
                bookUrl = resolved.bookUrl,
                tocUrl = resolved.tocUrl,
                origin = resolved.source.bookSourceUrl,
                originName = resolved.source.bookSourceName,
                name = name,
                author = resolved.author.trim(),
                intro = resolved.confidenceNote.ifBlank { null },
                type = BookEntity.TYPE_WEB,
                isSample = false,
                latestChapterTitle = resolved.chapters.lastOrNull()?.first,
                totalChapterNum = resolved.chapters.size,
                durChapterTitle = resolved.chapters.getOrNull(resolvedIndex)?.first,
                durChapterIndex = resolvedIndex,
                durChapterPos = 0,
                durChapterTime = nowMs,
                canUpdate = !resolved.isChainOnly,
            )
            val chapters = resolved.chapters.mapIndexed { idx, (chTitle, chUrl) ->
                ChapterEntity(
                    bookUrl = resolved.bookUrl,
                    chapterIndex = idx,
                    title = chTitle,
                    url = chUrl,
                    baseUrl = resolved.tocUrl,
                )
            }
            container.bookRepository.saveBook(book)
            container.bookRepository.replaceChapters(resolved.bookUrl, chapters)
            SavedNovelMeta(resolved.bookUrl, name, chapters.size, resolvedIndex)
        }
        MixReadNightSummaryHolder.consume()
        overlay = MainOverlay.None
        val suffix = if (resolved.isChainOnly) "（章节链模式，读至末章自动续探）" else ""
        Toast.makeText(
            activity,
            "已加入书架《${saved.name}》（共 ${saved.count} 章）$suffix",
            Toast.LENGTH_LONG,
        ).show()
        activity.openReader(bookUrl = saved.bookUrl, chapterIndex = saved.index, charOffset = 0)
    }

    fun importUrlAsArticle(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        Toast.makeText(activity, "正在抓取网页正文…", Toast.LENGTH_SHORT).show()
        scope.launch {
            runCatching {
                val article = withContext(Dispatchers.IO) {
                    UrlArticleExtractor.fetchAndExtract(url, container.httpClient)
                }
                persistExtractedArticleAndOpen(url, article)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Toast.makeText(
                    activity,
                    "抓取失败：${err.message ?: "请检查网址或网络"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun importUrlSmart(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        if (UrlArticleExtractor.isWeChatOfficialUrl(url)) {
            importUrlAsArticle(url)
            return
        }
        Toast.makeText(activity, "正在识别网页 / 小说章节…", Toast.LENGTH_SHORT).show()
        scope.launch {
            runCatching {
                val (fetched, resolved) = withContext(Dispatchers.IO) {
                    val pair = SmartNovelSourceDetector.fetchHtml(url, container.httpClient)
                    val novel = SmartNovelSourceDetector.resolveNovelFromUrl(
                        rawUrl = url,
                        httpClient = container.httpClient,
                        prefetchedHtml = pair,
                    )
                    pair to novel
                }
                if (resolved != null) {
                    persistResolvedNovelAndOpen(resolved)
                } else {
                    val article = withContext(Dispatchers.IO) {
                        UrlArticleExtractor.extractFromHtml(fetched.first, fetched.second)
                    }
                    persistExtractedArticleAndOpen(fetched.first, article)
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Toast.makeText(
                    activity,
                    "导入失败：${err.message ?: "请检查网址或网络"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun openFeedOrPinnedArticle(
        title: String,
        url: String,
        forceRefresh: Boolean = false,
        subscriptionId: String? = null,
        pinnedLinkId: String? = null,
    ) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return
        scope.launch {
            runCatching {
                val cached = if (!forceRefresh) {
                    withContext(Dispatchers.IO) { container.feedStore.readCachedBody(cleanUrl) }
                } else {
                    null
                }
                val cachedBodyText = cached?.paragraphs?.joinToString("\n\n")?.trim().orEmpty()
                val resolved = if (cached != null && cachedBodyText.isNotBlank()) {
                    Triple(
                        cached.title.trim().ifBlank { title.trim().ifBlank { "订阅文章" } },
                        cached.author.trim(),
                        cachedBodyText,
                    )
                } else {
                    Toast.makeText(activity, "正在抓取正文…", Toast.LENGTH_SHORT).show()
                    withContext(Dispatchers.IO) {
                        val article = UrlArticleExtractor.fetchAndExtract(cleanUrl, container.httpClient)
                        val bodyText = article.content.trim()
                        if (bodyText.isBlank()) {
                            error("未能提取到有效正文内容")
                        }
                        val resolvedTitle = article.title.trim().ifBlank {
                            title.trim().ifBlank {
                                if (article.isWeChatOfficial) "微信公众号文章" else article.siteName.ifBlank { "网页文章" }
                            }
                        }
                        val paragraphs = bodyText
                            .split(Regex("""\n{2,}"""))
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                        container.feedStore.putCachedBody(
                            CachedFeedArticleBody(
                                url = cleanUrl,
                                title = resolvedTitle,
                                author = article.author.trim(),
                                paragraphs = paragraphs,
                                cachedAtMs = System.currentTimeMillis(),
                            ),
                        )
                        Triple(resolvedTitle, article.author.trim(), bodyText)
                    }
                }
                val (resolvedTitle, resolvedAuthor, bodyText) = resolved
                val nextStats = withContext(Dispatchers.IO) {
                    if (!subscriptionId.isNullOrBlank()) {
                        container.feedStore.markItemRead(subscriptionId, cleanUrl)
                    }
                    if (!pinnedLinkId.isNullOrBlank()) {
                        container.feedStore.markLinkOpened(pinnedLinkId)
                    }

                    val dir = container.localBooksDir
                    if (!dir.exists() && !dir.mkdirs()) {
                        error("无法创建本地阅读缓存目录")
                    }
                    val outFile = File(dir, "mixread-feed-preview.txt")
                    val tmpFile = File(dir, ".feed-preview-${System.nanoTime()}.tmp")
                    val utf8Bytes = bodyText.toByteArray(Charsets.UTF_8)
                    tmpFile.writeBytes(utf8Bytes)
                    if (!tmpFile.renameTo(outFile)) {
                        outFile.writeBytes(utf8Bytes)
                        tmpFile.delete()
                    }

                    // Clear stale ChapterDiskCache for the reusable transient slot before opening.
                    container.bookRepository.findBook(FEED_PREVIEW_BOOK_URL)?.let { prev ->
                        container.chapterDiskCache.deleteBook(prev.name, prev.bookUrl)
                    }
                    container.chapterDiskCache.deleteBook(resolvedTitle, FEED_PREVIEW_BOOK_URL)

                    val nowMs = System.currentTimeMillis()
                    val previewBook = BookEntity(
                        bookUrl = FEED_PREVIEW_BOOK_URL,
                        tocUrl = outFile.absolutePath,
                        origin = cleanUrl,
                        originName = if (UrlArticleExtractor.isWeChatOfficialUrl(cleanUrl)) "微信公众号" else "订阅与常读",
                        name = resolvedTitle,
                        author = resolvedAuthor,
                        intro = cleanUrl,
                        charset = Charsets.UTF_8.name(),
                        type = BookEntity.TYPE_LOCAL,
                        isSample = false,
                        latestChapterTitle = resolvedTitle,
                        totalChapterNum = 1,
                        durChapterTitle = resolvedTitle,
                        durChapterIndex = 0,
                        durChapterPos = 0,
                        durChapterTime = nowMs,
                        wordCount = "${bodyText.length} 字",
                        canUpdate = false,
                    )
                    val chapter = ChapterEntity(
                        bookUrl = FEED_PREVIEW_BOOK_URL,
                        chapterIndex = 0,
                        title = resolvedTitle,
                        url = "txt://0-${utf8Bytes.size}",
                        baseUrl = outFile.absolutePath,
                        startOffset = 0L,
                        endOffset = utf8Bytes.size.toLong(),
                        wordCount = bodyText.length,
                    )
                    container.bookRepository.saveBook(previewBook)
                    container.bookRepository.replaceChapters(FEED_PREVIEW_BOOK_URL, listOf(chapter))
                    container.feedStore.cacheStats()
                }
                feedCacheStats = nextStats
                MixReadNightSummaryHolder.consume()
                activity.openReader(bookUrl = FEED_PREVIEW_BOOK_URL, chapterIndex = 0, charOffset = 0)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Toast.makeText(
                    activity,
                    "打开文章失败：${err.message ?: "请检查网址或网络"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun subscribeUpstreamFromUrl(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        Toast.makeText(activity, "正在探测上游订阅源…", Toast.LENGTH_SHORT).show()
        scope.launch {
            runCatching {
                val result = withContext(Dispatchers.IO) {
                    FeedSubscriptionEngine.discoverOrFetchUpstream(url, container.okHttpClient)
                }
                when (result) {
                    is UpstreamDiscoveryResult.DirectFeed -> {
                        val saved = withContext(Dispatchers.IO) {
                            container.feedStore.upsertSubscription(result.feed)
                        }
                        feedsInitialTab = 0
                        pendingFeedDiscovery = null
                        overlay = MainOverlay.Feeds
                        Toast.makeText(
                            activity,
                            "已订阅「${saved.title}」（${saved.items.size} 篇）",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }

                    is UpstreamDiscoveryResult.Discovered -> {
                        if (result.feeds.size == 1) {
                            val feed = result.feeds.first()
                            val saved = withContext(Dispatchers.IO) {
                                val parsed = FeedSubscriptionEngine.fetchAndParseFeed(
                                    feed.feedUrl,
                                    container.okHttpClient,
                                )
                                container.feedStore.upsertSubscription(parsed)
                            }
                            feedsInitialTab = 0
                            pendingFeedDiscovery = null
                            overlay = MainOverlay.Feeds
                            Toast.makeText(
                                activity,
                                "已发现并订阅「${saved.title}」（${saved.items.size} 篇）",
                                Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            feedsInitialTab = 0
                            pendingFeedDiscovery = FeedInitialDiscoveryPrompt(url = url, result = result)
                            overlay = MainOverlay.Feeds
                        }
                    }

                    is UpstreamDiscoveryResult.WeChatBridgeHint,
                    is UpstreamDiscoveryResult.NoFeedFound,
                    -> {
                        feedsInitialTab = 0
                        pendingFeedDiscovery = FeedInitialDiscoveryPrompt(url = url, result = result)
                        overlay = MainOverlay.Feeds
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Toast.makeText(
                    activity,
                    "探测失败：${err.message ?: "请检查网址或网络"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun pinReadLinkFromUrl(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        scope.launch {
            runCatching {
                val saved = withContext(Dispatchers.IO) {
                    val autoTag = if (UrlArticleExtractor.isWeChatOfficialUrl(url)) "公众号" else "技术文档"
                    val defaultTitle = deriveDefaultLinkTitle(url)
                    container.feedStore.pinLink(title = defaultTitle, url = url, tag = autoTag)
                }
                feedsInitialTab = 1
                pendingFeedDiscovery = null
                overlay = MainOverlay.Feeds
                Toast.makeText(activity, "已存入常读文档「${saved.title}」", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Toast.makeText(
                    activity,
                    "保存失败：${err.message ?: "请检查链接格式"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun detectNovelSourceFromUrl(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        Toast.makeText(activity, "正在探测小说书源与章节…", Toast.LENGTH_SHORT).show()
        scope.launch {
            runCatching {
                val (resolved, fallbackDetected) = withContext(Dispatchers.IO) {
                    val fetched = SmartNovelSourceDetector.fetchHtml(url, container.httpClient)
                    val novel = SmartNovelSourceDetector.resolveNovelFromUrl(
                        rawUrl = url,
                        httpClient = container.httpClient,
                        prefetchedHtml = fetched,
                    )
                    if (novel != null) {
                        novel to null
                    } else {
                        val det = SmartNovelSourceDetector.detectFromHtml(fetched.first, fetched.second)
                        container.bookSourceRepository.upsert(det.source.toSourceEntity())
                        null to det
                    }
                }
                if (resolved != null) {
                    persistResolvedNovelAndOpen(resolved)
                } else if (fallbackDetected != null) {
                    val summary = buildString {
                        append("已保存基础书源「").append(fallbackDetected.source.bookSourceName).append("」")
                        if (fallbackDetected.detectedTitle.isNotBlank()) {
                            append(" · 《").append(fallbackDetected.detectedTitle).append("》")
                        }
                        append("\n当前页未发现多章目录，请在书源管理中补充目录选择器")
                    }
                    Toast.makeText(activity, summary, Toast.LENGTH_LONG).show()
                    overlay = MainOverlay.Sources
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Toast.makeText(
                    activity,
                    "书源探测失败：${err.message ?: "请检查网址或网络"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun applyVocabAssessmentRecommendation(
        floorTier: Int,
        ceilingTier: Int,
        result: VocabAssessmentResult,
    ) {
        val floor = floorTier.coerceIn(1, 6)
        val ceil = ceilingTier.coerceIn(floor, 6)
        container.prefs.update { state ->
            state.copy(
                vocabFloorTier = floor,
                vocabCeilingTier = ceil,
                lastVocabEstimate = result.estimatedVocabSize,
                lastVocabCefr = result.cefrGrade.code,
                lastVocabTestedAtMillis = System.currentTimeMillis(),
            )
        }
        Toast.makeText(
            activity,
            "已应用推荐区间 G${floor}–G${ceil}（约 ${String.format(Locale.US, "%,d", result.estimatedVocabSize)} 词 · ${result.cefrGrade.code}）",
            Toast.LENGTH_SHORT,
        ).show()
        overlay = MainOverlay.None
    }

    fun speakAssessmentWord(word: String) {
        ensureSpeech().speak(
            word = word,
            targetLocale = MixReadLocaleMapper.toTtsLocale("en", prefs.englishAccent),
            quietMode = false,
            userInitiated = true,
        )
    }

    // First-run onboarding with fixed FlowRow baseline alignment and 1-step vocab floor choice.
    if (!prefs.onboardingDone) {
        if (overlay == MainOverlay.VocabAssessment) {
            BackHandler(enabled = true) {
                overlay = MainOverlay.None
            }
            VocabSizeTestScreen(
                lastEstimate = prefs.lastVocabEstimate,
                lastCefr = prefs.lastVocabCefr,
                onApplyRecommendation = ::applyVocabAssessmentRecommendation,
                onSpeakWord = ::speakAssessmentWord,
                onExit = { overlay = MainOverlay.None },
            )
        } else {
            OnboardingScreen(
                initialFloorTier = prefs.vocabFloorTier,
                onTryGuxiang = { floorTier ->
                    container.prefs.update {
                        it.copy(onboardingDone = true, vocabFloorTier = floorTier)
                    }
                    openClassic(BuiltInClassicBooks.first())
                },
                onEnterBookshelf = { floorTier ->
                    container.prefs.update {
                        it.copy(onboardingDone = true, vocabFloorTier = floorTier)
                    }
                },
                onStartVocabTest = { overlay = MainOverlay.VocabAssessment },
            )
        }
        return
    }

    // Back handling without Navigation library overhead
    BackHandler(enabled = overlay != MainOverlay.None || selectedTab != MainTab.BOOKSHELF) {
        when {
            overlay == MainOverlay.Search -> {
                cancelSearch()
                searchDetailJob?.cancel()
                searchState = searchState.copy(selectedDetail = null)
                overlay = MainOverlay.None
            }
            overlay == MainOverlay.Feeds -> {
                pendingFeedDiscovery = null
                overlay = MainOverlay.None
            }
            overlay != MainOverlay.None -> overlay = MainOverlay.None
            else -> selectedTab = MainTab.BOOKSHELF
        }
    }

    when (overlay) {
        MainOverlay.Search -> {
            BookSearchScreen(
                state = searchState,
                onQueryChange = { q -> searchState = searchState.copy(query = q) },
                onSubmitSearch = ::startSearch,
                onCancelSearch = ::cancelSearch,
                onBack = {
                    searchDetailJob?.cancel()
                    searchState = searchState.copy(selectedDetail = null)
                    overlay = MainOverlay.None
                },
                onSelectResult = ::loadSearchDetail,
                onDismissDetail = {
                    searchDetailJob?.cancel()
                    searchState = searchState.copy(selectedDetail = null)
                },
                onAddToShelf = { item ->
                    scope.launch {
                        saveSearchBookToShelf(item)
                        searchState = searchState.copy(selectedDetail = null)
                        Toast.makeText(activity, "已加入书架：《${item.name}》", Toast.LENGTH_SHORT).show()
                    }
                },
                onAddAndRead = { item ->
                    scope.launch {
                        val saved = saveSearchBookToShelf(item)
                        cancelSearch()
                        searchDetailJob?.cancel()
                        searchState = searchState.copy(selectedDetail = null)
                        overlay = MainOverlay.None
                        activity.openReader(
                            bookUrl = saved.bookUrl,
                            chapterIndex = saved.durChapterIndex,
                            charOffset = saved.durChapterPos,
                        )
                    }
                },
            )
        }

        MainOverlay.Sources -> {
            SourceManageScreen(
                sources = sourceEntities,
                onBack = { overlay = MainOverlay.None },
                onImportJsonText = { rawJson ->
                    withContext(Dispatchers.IO) {
                        val decoded = BookSourceEntityCodec.decodeArray(rawJson)
                        if (decoded.sources.isEmpty()) {
                            val firstErr = decoded.errors.firstOrNull()?.reason ?: "未识别到有效书源"
                            Result.failure(IllegalArgumentException(firstErr))
                        } else {
                            container.bookSourceRepository.upsertAll(decoded.sources)
                            val errNote = if (decoded.errors.isNotEmpty()) {
                                "（跳过 ${decoded.errors.size} 条异常）"
                            } else {
                                ""
                            }
                            Result.success("已导入 ${decoded.sources.size} 个书源$errNote")
                        }
                    }
                },
                onToggleEnabled = { url, enabled ->
                    scope.launch(Dispatchers.IO) {
                        container.bookSourceRepository.setEnabled(url, enabled)
                    }
                },
                onDeleteSource = { url ->
                    scope.launch(Dispatchers.IO) {
                        container.bookSourceRepository.deleteByUrl(url)
                    }
                },
                onRestoreBuiltInClassics = {
                    withContext(Dispatchers.IO) {
                        container.seedBuiltInClassicsIfNeeded()
                        "已恢复内置「维基文库 · 公版小说」及 4 本名著"
                    }
                },
                onAutoDetectFromUrl = ::detectNovelSourceFromUrl,
            )
        }

        MainOverlay.PurifyRules -> {
            PurifyRuleManageScreen(
                rules = purifyEntities,
                onBack = { overlay = MainOverlay.None },
                onAddRule = { name, pattern, replacement, isRegex ->
                    scope.launch(Dispatchers.IO) {
                        container.purifyRuleRepository.save(
                            PurifyRuleEntity(
                                name = name,
                                pattern = pattern,
                                replacement = replacement,
                                isRegex = isRegex,
                                enabled = true,
                            ),
                        )
                    }
                },
                onToggleEnabled = { id, enabled ->
                    scope.launch(Dispatchers.IO) {
                        container.purifyRuleRepository.setEnabled(id, enabled)
                    }
                },
                onDeleteRule = { id ->
                    scope.launch(Dispatchers.IO) {
                        container.purifyRuleRepository.delete(id)
                    }
                },
            )
        }

        MainOverlay.Packs -> {
            CustomPackManagerScreen(
                packs = customPackCards,
                japaneseTemplateJson = remember { MixReadCustomPackParser.japaneseTemplateJson() },
                onBack = { overlay = MainOverlay.None },
                onParsePreview = { rawBytes, fileName, packName, targetLang ->
                    withContext(Dispatchers.IO) {
                        val existingIds = container.customPackStore.listPackSummaries().map { it.id }.toSet()
                        val existingCustomSources = container.customPackStore.existingSourcesByPack()
                        val builtInSources = MixReadLexicon.entries.map { it.source }.toSet()
                        val preview = MixReadCustomPackParser.parse(
                            rawBytes = rawBytes,
                            fileNameHint = fileName,
                            overridePackName = packName,
                            overrideTargetLanguage = targetLang,
                            existingBuiltInSources = builtInSources,
                            existingCustomPackIds = existingIds,
                            existingCustomSources = existingCustomSources,
                        )
                        val sampleLines = (preview.pack.entries + preview.pack.rules)
                            .take(6)
                            .map { "${it.source} → ${it.target}" }
                        CustomPackPreviewUi(
                            detectedFormatLabel = preview.detectedFormat.label,
                            packId = preview.pack.id,
                            packName = preview.pack.displayName,
                            sourceLanguage = preview.pack.sourceLanguage,
                            targetLanguage = preview.pack.targetLanguage,
                            entryCount = preview.entryCount,
                            ruleCount = preview.ruleCount,
                            skippedLines = preview.skippedEmptyOrCommentLines,
                            errors = preview.errors.map { CustomPackPreviewErrorUi(it.line, it.reason) },
                            warnings = preview.warnings,
                            sampleLines = sampleLines,
                            packIdConflict = preview.packIdConflict,
                            payloadTag = preview,
                        )
                    }
                },
                onCommitImport = { previewUi, overwriteExisting, switchLanguage ->
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val parsed = previewUi.payloadTag as? CustomImportPreview
                                ?: error("预览数据已失效，请重新解析")
                            container.customPackStore.savePackAtomic(parsed.pack, overwriteExisting)
                            container.customPackStore.refreshLexicon()
                            val pair = "${parsed.pack.sourceLanguage}-${parsed.pack.targetLanguage}"
                            container.prefs.update { state ->
                                state.copy(
                                    enabledPacks = state.enabledPacks + parsed.pack.id,
                                    languagePair = if (switchLanguage) pair else state.languagePair,
                                )
                            }
                            "已导入「${parsed.pack.displayName}」（${parsed.validCount} 条）"
                        }
                    }
                },
                onTogglePackEnabled = { packId, enabled ->
                    container.prefs.update { state ->
                        val next = if (enabled) state.enabledPacks + packId else state.enabledPacks - packId
                        state.copy(enabledPacks = next)
                    }
                },
                onDeletePack = { packId ->
                    withContext(Dispatchers.IO) {
                        val deleted = container.customPackStore.deletePack(packId)
                        if (deleted) {
                            container.customPackStore.refreshLexicon()
                            container.prefs.update { state ->
                                state.copy(enabledPacks = state.enabledPacks - packId)
                            }
                        }
                        deleted
                    }
                },
                onExportPackJson = { packId ->
                    withContext(Dispatchers.IO) {
                        container.customPackStore.readPackJson(packId)
                    }
                },
                englishAccent = prefs.englishAccent,
                mutedWordIds = remember(wordStateEntities) {
                    wordStateEntities.asSequence().filter { it.muted }.map { it.wordId }.toSet()
                },
                onSpeakWord = { wordId, target ->
                    val locale = MixReadLexicon.ttsLocaleForWordId(wordId, prefs.englishAccent)
                    ensureSpeech().speak(
                        word = target,
                        targetLocale = locale,
                        quietMode = false,
                        userInitiated = true,
                    )
                },
            )
        }

        MainOverlay.StudyQuiz -> {
            StudySwipeQuizScreen(
                cards = quizCards,
                loading = quizLoading,
                onSpeakWord = { wordId, target, userInitiated ->
                    val locale = MixReadLexicon.ttsLocaleForWordId(wordId, prefs.englishAccent)
                    ensureSpeech().speak(
                        word = target,
                        targetLocale = locale,
                        quietMode = EyeCareViewEffect.isNightQuietActive(),
                        userInitiated = userInitiated,
                    )
                },
                onDecision = { card, action ->
                    val nowMs = System.currentTimeMillis()
                    scope.launch(Dispatchers.IO) {
                        val existing = container.learningRepository.findWordState(card.wordId)
                        val prev = existing?.toWordProgress() ?: MixReadWordProgress()
                        val (nextProg, shouldMute) = StudySwipeQuizEngine.applyDecision(
                            current = prev,
                            action = action,
                            attemptId = card.attemptId,
                            nowMillis = nowMs,
                            isReinforcement = card.isReinforcement,
                        )
                        val skipFirstAttemptUpdate = card.isReinforcement &&
                            action != StudySwipeAction.SWIPE_RIGHT_TOO_EASY
                        if (!skipFirstAttemptUpdate) {
                            container.learningRepository.upsertWordState(
                                nextProg.toEntity(card.wordId, existing).copy(
                                    muted = if (shouldMute) true else nextProg.muted,
                                    stage = if (shouldMute) 3 else nextProg.toEntity(card.wordId, existing).stage,
                                    firstBookTitle = existing?.firstBookTitle?.ifBlank { card.bookTitle } ?: card.bookTitle,
                                    firstChapterTitle = existing?.firstChapterTitle?.ifBlank { card.chapterTitle } ?: card.chapterTitle,
                                    firstSnippet = existing?.firstSnippet?.ifBlank { card.novelSnippet } ?: card.novelSnippet,
                                ),
                            )
                            if (shouldMute) {
                                container.learningRepository.setWordMuted(card.wordId, true)
                            }
                            val isCorrect = action == StudySwipeAction.CHOICE_CORRECT ||
                                action == StudySwipeAction.SWIPE_RIGHT_TOO_EASY
                            container.learningRepository.updateDailyStat { stat ->
                                stat.copy(
                                    reviewsAttempted = stat.reviewsAttempted + 1,
                                    reviewsCorrect = stat.reviewsCorrect + if (isCorrect) 1 else 0,
                                    consolidatedWords = stat.consolidatedWords + if (isCorrect) 1 else 0,
                                )
                            }
                        }
                    }
                },
                onStartAnotherRound = { launchSwipeQuiz() },
                onExit = { overlay = MainOverlay.None },
                voiceEnabled = prefs.reviewVoice,
                onToggleVoice = {
                    container.prefs.update { it.copy(reviewVoice = !it.reviewVoice) }
                },
            )
        }

        MainOverlay.VocabAssessment -> {
            VocabSizeTestScreen(
                lastEstimate = prefs.lastVocabEstimate,
                lastCefr = prefs.lastVocabCefr,
                onApplyRecommendation = ::applyVocabAssessmentRecommendation,
                onSpeakWord = ::speakAssessmentWord,
                onExit = { overlay = MainOverlay.None },
            )
        }

        MainOverlay.Feeds -> {
            FeedSubscriptionsScreen(
                snapshot = feedSnapshot,
                cachedArticleCount = feedCacheStats.first,
                cachedBytes = feedCacheStats.second,
                initialTabIndex = feedsInitialTab,
                initialDiscoveryPrompt = pendingFeedDiscovery,
                onConsumeInitialDiscoveryPrompt = { pendingFeedDiscovery = null },
                onBack = {
                    pendingFeedDiscovery = null
                    overlay = MainOverlay.None
                },
                onDiscoverUpstream = { rawUrl ->
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val result = FeedSubscriptionEngine.discoverOrFetchUpstream(
                                rawUrl,
                                container.okHttpClient,
                            )
                            if (result is UpstreamDiscoveryResult.DirectFeed) {
                                container.feedStore.upsertSubscription(result.feed)
                            }
                            result
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                        }
                    }
                },
                onSubscribeFeedUrl = { feedUrl ->
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val parsed = FeedSubscriptionEngine.fetchAndParseFeed(
                                feedUrl,
                                container.okHttpClient,
                            )
                            container.feedStore.upsertSubscription(parsed)
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                        }
                    }
                },
                onRefreshSubscription = { sub ->
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val parsed = FeedSubscriptionEngine.fetchAndParseFeed(
                                sub.feedUrl,
                                container.okHttpClient,
                            )
                            container.feedStore.upsertSubscription(parsed, category = sub.category)
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                        }
                    }
                },
                onRefreshAll = {
                    withContext(Dispatchers.IO) {
                        val subs = container.feedStore.snapshot().subscriptions
                        var ok = 0
                        var fail = 0
                        for (sub in subs) {
                            runCatching {
                                val parsed = FeedSubscriptionEngine.fetchAndParseFeed(
                                    sub.feedUrl,
                                    container.okHttpClient,
                                )
                                container.feedStore.upsertSubscription(parsed, category = sub.category)
                            }.onSuccess {
                                ok++
                            }.onFailure { err ->
                                if (err is CancellationException) throw err
                                fail++
                            }
                        }
                        ok to fail
                    }
                },
                onRemoveSubscription = { subId ->
                    scope.launch(Dispatchers.IO) {
                        container.feedStore.removeSubscription(subId)
                    }
                },
                onOpenFeedArticle = { subId, item ->
                    openFeedOrPinnedArticle(
                        title = item.title,
                        url = item.url,
                        forceRefresh = false,
                        subscriptionId = subId,
                    )
                },
                onPinLink = { title, url, tag ->
                    withContext(Dispatchers.IO) {
                        runCatching {
                            container.feedStore.pinLink(title = title, url = url, tag = tag)
                        }
                    }
                },
                onOpenPinnedLink = { link, forceRefresh ->
                    openFeedOrPinnedArticle(
                        title = link.title,
                        url = link.url,
                        forceRefresh = forceRefresh,
                        pinnedLinkId = link.id,
                    )
                },
                onRemovePinnedLink = { linkId ->
                    scope.launch(Dispatchers.IO) {
                        container.feedStore.removePinnedLink(linkId)
                    }
                },
            )
        }

        MainOverlay.None -> {
            val bookshelfItems = remember(shelfEntities) {
                shelfEntities
                    .filterNot { it.bookUrl == FEED_PREVIEW_BOOK_URL }
                    .map { it.toShelfItem() }
            }

            MainScreen(
                selectedTab = selectedTab,
                onSelectTab = {
                    MixReadNightSummaryHolder.consume()
                    selectedTab = it
                },
                bookshelfContent = {
                    BookshelfScreen(
                        books = bookshelfItems,
                        isGridView = isGridView,
                        nightSummaryBanner = nightSummary?.let { summary ->
                            {
                                Box(
                                    modifier = Modifier.padding(top = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MixReadReadingReceiptCard(
                                        receipt = summary,
                                        onDismiss = { MixReadNightSummaryHolder.consume() },
                                    )
                                }
                            }
                        },
                        onToggleViewMode = { isGridView = !isGridView },
                        onSearchClick = { overlay = MainOverlay.Search },
                        onImportLocalClick = {
                            importLocalLauncher.launch(
                                arrayOf("text/plain", "application/epub+zip", "application/octet-stream"),
                            )
                        },
                        onOpenBook = { item ->
                            MixReadNightSummaryHolder.consume()
                            val entity = shelfEntities.firstOrNull { it.bookUrl == item.bookUrl }
                            activity.openReader(
                                bookUrl = item.bookUrl,
                                chapterIndex = entity?.durChapterIndex ?: item.currentChapterIndex,
                                charOffset = entity?.durChapterPos ?: 0,
                            )
                        },
                        onOpenClassic = ::openClassic,
                        onTogglePin = { item ->
                            scope.launch(Dispatchers.IO) {
                                container.bookRepository.setPinned(item.bookUrl, !item.pinned)
                            }
                        },
                        onClearCache = { item ->
                            scope.launch(Dispatchers.IO) {
                                container.chapterDiskCache.deleteBook(item.name, item.bookUrl)
                            }
                            Toast.makeText(activity, "已清理《${item.name}》缓存", Toast.LENGTH_SHORT).show()
                        },
                        onDeleteBook = { item ->
                            scope.launch(Dispatchers.IO) {
                                container.bookRepository.deleteBook(item.bookUrl)
                                container.chapterDiskCache.deleteBook(item.name, item.bookUrl)
                            }
                        },
                        onImportUrlClick = { url, smartNovelAuto ->
                            if (smartNovelAuto) {
                                importUrlSmart(url)
                            } else {
                                importUrlAsArticle(url)
                            }
                        },
                        onOpenFeedsClick = {
                            feedsInitialTab = 0
                            pendingFeedDiscovery = null
                            overlay = MainOverlay.Feeds
                        },
                        onSubscribeUpstreamClick = ::subscribeUpstreamFromUrl,
                        onPinReadLinkClick = ::pinReadLinkFromUrl,
                    )
                },
                learnContent = {
                    LearningHubScreen(
                        dailyStats = dailyStatEntities,
                        receipts = receiptEntities,
                        wordStates = wordStateEntities,
                        wordDisplayResolver = { state -> state.toFootprintUi() },
                        onOpenMixReadSettings = { showMixReadSheet = true },
                        onOpenManagePacks = { overlay = MainOverlay.Packs },
                        onStartSwipeQuiz = { launchSwipeQuiz() },
                        lastVocabEstimate = prefs.lastVocabEstimate,
                        lastVocabCefr = prefs.lastVocabCefr,
                        onStartVocabTest = { overlay = MainOverlay.VocabAssessment },
                        onSpeakWord = { wordId, target ->
                            val locale = MixReadLexicon.ttsLocaleForWordId(wordId, prefs.englishAccent)
                            ensureSpeech().speak(
                                word = target,
                                targetLocale = locale,
                                quietMode = EyeCareViewEffect.isNightQuietActive(),
                                userInitiated = true,
                            )
                        },
                        onToggleMute = { wordId, defer ->
                            if (wordId.isNotBlank()) {
                                val nowMs = System.currentTimeMillis()
                                scope.launch {
                                    val toastText = withContext(Dispatchers.IO) {
                                        val existing = container.learningRepository.findWordState(wordId)
                                            ?: wordStateEntities.firstOrNull { it.wordId == wordId }
                                        val base = existing ?: WordStateEntity(wordId = wordId)
                                        if (defer) {
                                            val fsrsState = FsrsCardState(
                                                stabilityDays = (base.intervalMillis.toDouble() / Fsrs5Scheduler.DAY_MILLIS.toDouble())
                                                    .coerceAtLeast(0.0),
                                                reps = base.streak.coerceAtLeast(0),
                                                lapses = (base.exposures - base.correct).coerceAtLeast(0),
                                                lastReviewMillis = base.lastReviewedMillis.coerceAtLeast(0L),
                                                dueMillis = if (base.dueMillis == Long.MAX_VALUE) 0L else base.dueMillis.coerceAtLeast(0L),
                                                status = if (base.muted) WordVisibilityStatus.DORMANT else WordVisibilityStatus.ACTIVE,
                                            )
                                            val deferred = Fsrs5Scheduler.deferAsTooEasy(fsrsState, nowMs)
                                            val daysRemaining = Fsrs5Scheduler.dormancyDaysRemaining(deferred, nowMs)
                                                .coerceAtLeast(1)
                                            val nextIntervalMillis = (deferred.dueMillis - nowMs)
                                                .coerceAtLeast(Fsrs5Scheduler.MIN_EASY_DORMANCY_DAYS * Fsrs5Scheduler.DAY_MILLIS)
                                            val updated = base.copy(
                                                dueMillis = deferred.dueMillis,
                                                intervalMillis = nextIntervalMillis,
                                                familiar = true,
                                                muted = true,
                                                lastReviewedMillis = nowMs,
                                                masteredAtMillis = if (base.masteredAtMillis == 0L) nowMs else base.masteredAtMillis,
                                                stage = 3,
                                            )
                                            container.learningRepository.upsertWordState(updated)
                                            "已暂缓 $daysRemaining 天，遗忘前再轻检"
                                        } else {
                                            val restoredStage = when {
                                                base.familiar && base.streak >= 3 -> 2
                                                base.familiar || base.exposures >= 2 -> 1
                                                else -> 0
                                            }
                                            val updated = base.copy(
                                                muted = false,
                                                dueMillis = nowMs,
                                                stage = restoredStage,
                                            )
                                            container.learningRepository.upsertWordState(updated)
                                            "已恢复出现"
                                        }
                                    }
                                    Toast.makeText(activity, toastText, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                },
                profileContent = {
                    SettingsHubScreen(
                        prefs = prefs,
                        sourceCount = sourceEntities.size,
                        updater = container.updater,
                        onUpdatePrefs = { transform -> container.prefs.update(transform) },
                        onOpenMixReadSettings = { showMixReadSheet = true },
                        onOpenManagePacks = { overlay = MainOverlay.Packs },
                        onOpenSourceManage = { overlay = MainOverlay.Sources },
                        onOpenPurifyRules = { overlay = MainOverlay.PurifyRules },
                    )
                },
            )
        }
    }

    MixReadSettingsSheet(
        show = showMixReadSheet,
        prefs = prefs,
        availablePacks = availablePacks,
        availableLanguagePairs = availableLanguagePairs,
        onDismiss = { showMixReadSheet = false },
        onUpdatePrefs = { transform -> container.prefs.update(transform) },
        onPreviewAccent = { accent, sampleWord ->
            val locale = MixReadLocaleMapper.normalizeEnglishAccent(accent)
            ensureSpeech().speak(
                word = sampleWord,
                targetLocale = locale,
                quietMode = false,
                userInitiated = true,
            )
        },
        onOpenManagePacks = {
            showMixReadSheet = false
            overlay = MainOverlay.Packs
        },
        onOpenLearningStats = {
            showMixReadSheet = false
            selectedTab = MainTab.LEARN
        },
        mutedWordIds = remember(wordStateEntities) {
            wordStateEntities.asSequence().filter { it.muted }.map { it.wordId }.toSet()
        },
        onSpeakWord = { wordId, target ->
            val locale = MixReadLexicon.ttsLocaleForWordId(wordId, prefs.englishAccent)
            ensureSpeech().speak(
                word = target,
                targetLocale = locale,
                quietMode = false,
                userInitiated = true,
            )
        },
    )
}

private fun BookEntity.toShelfItem(): BookshelfBookItem = BookshelfBookItem(
    bookUrl = bookUrl,
    name = name,
    author = author,
    originName = originName,
    currentChapterTitle = durChapterTitle.orEmpty(),
    currentChapterIndex = durChapterIndex,
    totalChapters = totalChapterNum,
    lastReadTimeMillis = durChapterTime,
    pinned = pinned,
    isLocal = type == BookEntity.TYPE_LOCAL,
    isSample = isSample || type == BookEntity.TYPE_SAMPLE,
)

private fun WordStateEntity.toFootprintUi(): FootprintWordUi {
    val entry = MixReadLexicon.byId[wordId]
    return FootprintWordUi(
        wordId = wordId,
        target = entry?.target ?: wordId,
        reading = entry?.reading.orEmpty(),
        meaning = entry?.meaning.orEmpty(),
        stage = stage,
        exposures = exposures,
        familiar = familiar,
        muted = muted,
        dueMillis = dueMillis,
        firstBookTitle = firstBookTitle,
        firstChapterTitle = firstChapterTitle,
        firstSnippet = firstSnippet,
    )
}

private fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    val hexChars = "0123456789abcdef"
    val out = CharArray(digest.size * 2)
    for (i in digest.indices) {
        val v = digest[i].toInt() and 0xFF
        out[i * 2] = hexChars[v ushr 4]
        out[i * 2 + 1] = hexChars[v and 0x0F]
    }
    return String(out)
}

private fun buildClassicSentencePool(
    classics: io.mixread.source.classics.WikisourceClassics,
): List<StudyQuizSnippet> {
    val result = ArrayList<StudyQuizSnippet>(400)
    val sentenceSplit = Regex("[。！？；\\n]+")
    val editions = runCatching { classics.catalog }.getOrNull().orEmpty()
    for (edition in editions) {
        val chapterLimit = if (edition.chapters.size <= 2) edition.chapters.size else 2
        for (i in 0 until chapterLimit) {
            val raw = runCatching { classics.readOfflineChapterByIndex(edition.url, i) }.getOrNull().orEmpty()
            if (raw.isBlank()) continue
            val chapterTitle = edition.chapters.getOrNull(i)?.title.orEmpty()
            for (part in sentenceSplit.split(raw)) {
                val cleaned = part.trim()
                if (cleaned.length in 10..62) {
                    result.add(StudyQuizSnippet(cleaned + "。", edition.title, chapterTitle))
                    if (result.size >= 500) return result
                }
            }
        }
    }
    return result
}
