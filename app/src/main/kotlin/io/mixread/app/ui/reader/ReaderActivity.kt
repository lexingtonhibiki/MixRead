package io.mixread.app.ui.reader

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.mixread.app.MixReadApp
import io.mixread.app.data.ai.MixReadAiGateway
import io.mixread.app.data.ai.MixReadAiLookupUi
import io.mixread.app.data.db.BookmarkEntity
import io.mixread.app.data.db.ChapterEntity
import io.mixread.app.data.db.WordStateEntity
import io.mixread.app.data.prefs.MixReadPrefs
import io.mixread.app.data.prefs.MixReadPrefsState
import io.mixread.app.di.MixReadAppContainer
import io.mixread.app.ui.main.MainActivity
import io.mixread.app.ui.mixread.MixReadBookmarkRibbonInvitation
import io.mixread.app.ui.mixread.MixReadInvitationUi
import io.mixread.app.ui.mixread.MixReadLightReviewCard
import io.mixread.app.ui.mixread.MixReadPackChip
import io.mixread.app.ui.mixread.MixReadReadingReceiptCard
import io.mixread.app.ui.mixread.MixReadReviewMode as UiReviewMode
import io.mixread.app.ui.mixread.MixReadSettingsSheet
import io.mixread.app.ui.mixread.MixReadWordLookupCard
import io.mixread.app.ui.mixread.MixReadWordLookupUi
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.engine.MixReadDensityPolicy
import io.mixread.core.fsrs.Fsrs5Scheduler
import io.mixread.core.fsrs.FsrsCardState
import io.mixread.core.fsrs.WordVisibilityStatus
import io.mixread.core.lexicon.MixReadLexicon
import io.mixread.core.review.EncounterInput
import io.mixread.core.review.EyeRestPhase
import io.mixread.core.review.EyeRestReminderFsm
import io.mixread.core.review.EyeRestState
import io.mixread.core.review.InvitationState
import io.mixread.core.review.MixReadReadingReceipt
import io.mixread.core.review.MixReadReviewCard
import io.mixread.core.review.MixReadReviewItem
import io.mixread.core.review.MixReadReviewPolicy
import io.mixread.core.review.MixReadSessionConfig
import io.mixread.core.review.MixReadSessionTracker
import io.mixread.core.review.ReviewWordEntry
import io.mixread.reader.eyecare.EyeCareColorTemp
import io.mixread.reader.eyecare.EyeCareViewEffect
import io.mixread.reader.eyecare.EyeProtectionPreviewState
import io.mixread.reader.layout.MixReadPage
import io.mixread.reader.layout.MixReadTokenRef
import io.mixread.reader.pipeline.ChapterWindowPipeline
import io.mixread.reader.pipeline.EXTRA_FIRST_FRAME_STARTED_AT_NANOS
import io.mixread.reader.pipeline.PreparedChapter
import io.mixread.reader.pipeline.ReaderFirstFrameTracker
import io.mixread.reader.pipeline.ReaderStartupFramePhase
import io.mixread.reader.speech.MixReadSpeech
import io.mixread.reader.view.MixReadPageView
import io.mixread.reader.view.TurnDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Full-screen immersive reader hosting hardware-accelerated native [MixReadPageView] underneath
 * a lightweight Compose overlay layer (zero Compose work on the reading text hot path).
 *
 * Key guarantees:
 * - Concurrent 3-chapter preload via [ChapterWindowPipeline] + [ReaderFirstFrameTracker].
 * - Live pure color-temperature eye-care (`6500K -> 2700K`) with OLED `#000000` fidelity;
 *   never alters window or system brightness.
 * - Offline US/GB pronunciation & quiet-mode coordination (`<= 3500K` auto-mutes non-user calls).
 * - Foreground-only reading dwell tracker, 30-min gentle bookmark-ribbon review, reading micro-receipt,
 *   and late-night exit summary handoff through [MixReadNightSummaryHolder].
 */
class ReaderActivity : ComponentActivity() {

    private lateinit var container: MixReadAppContainer
    private lateinit var pageView: MixReadPageView
    private lateinit var speech: MixReadSpeech
    private lateinit var readerBridge: ReaderChapterBridge
    private lateinit var pipeline: ChapterWindowPipeline<PlannedChapterBundle, MixReadPage>
    private lateinit var firstFrameTracker: ReaderFirstFrameTracker

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionTracker = MixReadSessionTracker()
    private val nightSummaryPublished = AtomicBoolean(false)

    private var bookUrl: String = ""
    private var requestedChapterIndex: Int = -1
    private var requestedCharOffset: Int = -1
    private var initialOpenDispatched = false

    private var viewportWidthPx: Int = 0
    private var viewportHeightPx: Int = 0
    private var safeTopInsetPx: Float = 0f
    private var safeBottomInsetPx: Float = 0f
    private var batteryPercent: Int = 100
    private var clockText: String = formatClockText()
    private var receiversRegistered = false

    private var currentPrefs: MixReadPrefsState = MixReadPrefsState()
    private var chapters: List<ChapterEntity> = emptyList()
    private var bookmarks: List<BookmarkEntity> = emptyList()
    private var wordStateEntities: Map<String, WordStateEntity> = emptyMap()
    private var mutedWordIds: Set<String> = emptySet()

    private var currentPrepared: PreparedChapter<MixReadPage>? = null
    private var previousPrepared: PreparedChapter<MixReadPage>? = null
    private var nextPrepared: PreparedChapter<MixReadPage>? = null
    private var currentChapterIndex: Int = 0
    private var currentPageIndex: Int = 0
    private var pendingCrossChapterSide: TurnDirection? = null
    private var pendingRelayoutAnchor: PendingRelayoutAnchor? = null
    private var streamingChapterIndex: Int = -1
    private var streamingPage: MixReadPage? = null
    private var contentRevision: Long = 1L
    private var hintTierVersion: Int = 0

    // Cached review artifacts built off the main thread
    private var cachedReviewLexiconRevision: Int = -1
    private var cachedReviewEntries: Map<String, ReviewWordEntry> = emptyMap()
    private var cachedDistractorIndex: MixReadReviewPolicy.DistractorIndex? = null
    private var activeReviewItems: List<MixReadReviewItem> = emptyList()
    private val activeReviewReinforcedWordIds = mutableSetOf<String>()
    private var activeReviewIndex: Int = 0
    private var activeReviewCardModel: MixReadReviewCard? = null
    private var activeReviewNewFamiliarCount: Int = 0
    private var activeReviewRecognizedCount: Int = 0
    private var saveProgressJob: Job? = null
    private var lookupAiJob: Job? = null

    // Boundary-deferred eye-rest reminder controller (never interrupts mid-page)
    private var eyeRestState: EyeRestState = EyeRestState()
    private var activitySessionStartMillis: Long = System.currentTimeMillis()
    private var isActivityResumed: Boolean = false
    private var eyeRestCountdownActive: Boolean = false
    private var eyeRestReadTickerJob: Job? = null
    private var eyeRestCountdownJob: Job? = null
    private var eyeRestStatsJob: Job? = null
    private var cachedEyeRestStats: EyeRestStatsSnapshot = EyeRestStatsSnapshot()

    // Compose overlay UI states (single exclusive overlay state machine)
    private var overlayState by mutableStateOf<ReaderOverlayState>(ReaderOverlayState.CleanReading)
    private var hudState by mutableStateOf(ReaderHudUiState())
    private var styleState by mutableStateOf(ReaderStyleUiState())
    private var effectiveKelvinState by mutableStateOf<Int?>(null)
    private var invitationUi by mutableStateOf<MixReadInvitationUi?>(null)
    private var availablePacksState by mutableStateOf<List<MixReadPackChip>>(emptyList())
    private var availableLanguagePairsState by mutableStateOf<List<String>>(listOf("zh-en"))
    private var chapterItemsState by mutableStateOf<List<ReaderChapterItem>>(emptyList())
    private var prefsStateForCompose by mutableStateOf(MixReadPrefsState())

    private val systemStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (level >= 0 && scale > 0) {
                        batteryPercent = ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
                    }
                }
                Intent.ACTION_TIME_TICK -> {
                    clockText = formatClockText()
                }
            }
            pushHeaderFooter()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        container = (application as MixReadApp).container

        bookUrl = intent.getStringExtra(EXTRA_BOOK_URL).orEmpty().trim()
        requestedChapterIndex = intent.getIntExtra(EXTRA_CHAPTER_INDEX, -1)
        requestedCharOffset = intent.getIntExtra(EXTRA_CHAR_OFFSET, -1)
        val startedAtNanos = intent.getLongExtra(
            EXTRA_FIRST_FRAME_STARTED_AT_NANOS,
            SystemClock.elapsedRealtimeNanos(),
        )
        firstFrameTracker = ReaderFirstFrameTracker(startedAtNanos = startedAtNanos)

        if (bookUrl.isEmpty()) {
            Toast.makeText(this, "未找到书籍信息", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        currentPrefs = container.prefs.current
        prefsStateForCompose = currentPrefs
        activitySessionStartMillis = System.currentTimeMillis()
        initEyeRestStateFromPrefs(currentPrefs)
        EyeCareViewEffect.updatePersistedKelvin(currentPrefs.eyeCareEnabled, currentPrefs.eyeCareKelvin)
        syncSessionConfig(currentPrefs)

        speech = MixReadSpeech(this)

        val density = resources.displayMetrics.density
        val scaledDensity = resources.displayMetrics.scaledDensity
        readerBridge = ReaderChapterBridge(
            container = container,
            density = density,
            scaledDensity = scaledDensity,
            safeTopInsetProvider = { safeTopInsetPx },
            safeBottomInsetProvider = { safeBottomInsetPx },
            onBookMetadataLoaded = { book, chapterList ->
                runOnUiThread {
                    chapters = chapterList
                    chapterItemsState = chapterList.map { ReaderChapterItem(it.chapterIndex, it.title) }
                    hudState = hudState.copy(
                        bookTitle = book.name,
                        totalChapters = chapterList.size,
                    )
                    updateChapterBoundaryFlags()
                }
            },
            onStreamingFirstPage = { chapterRef, firstPage ->
                runOnUiThread {
                    if (currentPrepared == null && chapterRef.chapterIndex == currentChapterIndex) {
                        streamingChapterIndex = chapterRef.chapterIndex
                        streamingPage = firstPage
                        pageView.setPageWindow(
                            previous = null,
                            current = firstPage,
                            next = null,
                            chapterKey = "${chapterRef.bookId}:${chapterRef.chapterIndex}",
                            contentRevision = contentRevision,
                        )
                        hudState = hudState.copy(
                            chapterTitle = chapterRef.chapterTitle,
                            chapterIndex = chapterRef.chapterIndex,
                            loading = false,
                            errorMessage = null,
                        )
                        pushHeaderFooter()
                        firstFrameTracker.report(
                            phase = ReaderStartupFramePhase.CONTENT,
                            chapterIndex = chapterRef.chapterIndex,
                        )
                    }
                }
            },
        )
        readerBridge.updatePrefs(currentPrefs)

        val root = FrameLayout(this)
        pageView = MixReadPageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setPageTurnMode(toPageTurnMode(toReaderTurnMode(currentPrefs.pageTurnMode)))
            leftHandMode = currentPrefs.leftHandMode
            verticalSwipeUpMode = toVerticalGestureMode(currentPrefs.swipeUpAction, ReaderSwipeAction.NEXT_PAGE)
            verticalSwipeDownMode = toVerticalGestureMode(currentPrefs.swipeDownAction, ReaderSwipeAction.TOGGLE_BOOKMARK)
            onTokenTapped = { ref -> handleTokenTapped(ref) }
            onTokenLongPressed = { ref -> handleTokenLongPressed(ref) }
            onMenuZoneTapped = { dispatchOverlay(ReaderOverlayEvent.TapCenter) }
            onPageTurnRequested = { dir -> handlePageTurn(dir) }
            onVerticalSwipeUp = { dispatchSwipeAction(currentPrefs.swipeUpAction) }
            onVerticalSwipeDown = { dispatchSwipeAction(currentPrefs.swipeDownAction) }
        }
        applyPageViewStyle(currentPrefs)
        pageView.applyEyeCareKelvin(EyeCareViewEffect.currentEffectiveKelvin())

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            safeTopInsetPx = bars.top.toFloat()
            safeBottomInsetPx = bars.bottom.toFloat()
            applyPageViewStyle(currentPrefs)
            insets
        }

        pageView.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val w = right - left
            val h = bottom - top
            val sizeChanged = w != (oldRight - oldLeft) || h != (oldBottom - oldTop)
            if (w > 0 && h > 0 && (sizeChanged || !initialOpenDispatched)) {
                viewportWidthPx = w
                viewportHeightPx = h
                onViewportReady()
            }
        }

        val composeOverlay = ComposeView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                ReaderOverlayContent()
            }
        }

        root.addView(pageView)
        root.addView(composeOverlay)
        setContentView(root)
        updateSystemBars(showBars = false)

        onBackPressedDispatcher.addCallback(this) {
            handleBackAction()
        }

        initPipeline()
        registerStatusReceivers()
        observeStateStreams()
        startForegroundDwellTicker()
        startEyeRestReadTicker()
        loadInitialData()
    }

    private fun initPipeline() {
        val density = resources.displayMetrics.density
        val initialPreset = ReaderPaperPresets.find(prefsToPresetId(currentPrefs.themeId, currentPrefs.bgAsset))
        val initialLayoutConfig = toChapterLayoutConfig(
            prefs = currentPrefs,
            preset = initialPreset,
            lexiconRevision = MixReadLexicon.externalRevision.value,
            mutedWordIdsKey = "",
            viewportWidthPx = 1080,
            viewportHeightPx = 1920,
            density = density,
        )
        pipeline = ChapterWindowPipeline(
            scope = lifecycleScope,
            diskCache = container.chapterDiskCache,
            catalogResolver = readerBridge.catalogResolver,
            fetcher = readerBridge.contentFetcher,
            planner = readerBridge.mixReadPlanner,
            paginator = readerBridge.chapterPaginator,
            initialLayoutConfig = initialLayoutConfig,
            purifier = readerBridge.contentPurifier,
            firstFrameTracker = firstFrameTracker,
            pageOffsetResolver = { pages, charOffset ->
                if (pages.isEmpty()) {
                    0
                } else {
                    val target = charOffset.coerceAtLeast(0)
                    val idx = pages.indexOfFirst { target < it.endCharOffset }
                    if (idx >= 0) idx else pages.lastIndex
                }
            },
        )
    }

    private fun loadInitialData() {
        lifecycleScope.launch {
            val (book, chapterList, purifyRules, allWords) = withContext(Dispatchers.IO) {
                val b = container.bookRepository.findBook(bookUrl)
                val c = b?.let { container.bookRepository.getChapters(it.bookUrl) }.orEmpty()
                val r = container.purifyRuleRepository.getEnabled()
                val w = container.learningRepository.getAllWordStates()
                Quad(b, c, r, w)
            }
            if (book == null) {
                Toast.makeText(this@ReaderActivity, "书籍已不在书架中", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            readerBridge.updatePurifyRules(purifyRules)
            applyWordStates(allWords)
            chapters = chapterList
            chapterItemsState = chapterList.map { ReaderChapterItem(it.chapterIndex, it.title) }
            currentChapterIndex = when {
                requestedChapterIndex >= 0 -> requestedChapterIndex
                else -> book.durChapterIndex.coerceAtLeast(0)
            }
            requestedCharOffset = when {
                requestedCharOffset >= 0 -> requestedCharOffset
                requestedChapterIndex >= 0 -> 0
                else -> book.durChapterPos.coerceAtLeast(0)
            }
            hudState = hudState.copy(
                bookTitle = book.name,
                chapterTitle = book.durChapterTitle.orEmpty(),
                chapterIndex = currentChapterIndex,
                totalChapters = chapterList.size,
                loading = true,
            )
            refreshPackCatalog()
            onViewportReady()
        }
    }

    private fun onViewportReady() {
        if (viewportWidthPx <= 0 || viewportHeightPx <= 0) return
        if (hudState.bookTitle.isEmpty() && !initialOpenDispatched) return
        val preset = ReaderPaperPresets.find(prefsToPresetId(currentPrefs.themeId, currentPrefs.bgAsset))
        val layoutConfig = toChapterLayoutConfig(
            prefs = currentPrefs,
            preset = preset,
            lexiconRevision = MixReadLexicon.externalRevision.value,
            mutedWordIdsKey = mutedKey(),
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            density = resources.displayMetrics.density,
        )
        if (!initialOpenDispatched) {
            initialOpenDispatched = true
            firstFrameTracker.report(
                phase = ReaderStartupFramePhase.LOADING,
                chapterIndex = currentChapterIndex,
            )
            pipeline.updateLayoutConfig(layoutConfig, reloadActiveWindow = false)
            pipeline.openBook(
                bookId = bookUrl,
                chapterIndex = currentChapterIndex.coerceAtLeast(0),
                charOffset = requestedCharOffset.coerceAtLeast(0),
            )
        } else {
            val anchor = currentAnchorCharOffset()
            val prevGen = pipeline.currentGeneration()
            val nextGen = pipeline.updateLayoutConfig(
                newConfig = layoutConfig,
                reloadActiveWindow = true,
                anchorCharOffset = anchor,
            )
            if (nextGen > prevGen) {
                pendingRelayoutAnchor = PendingRelayoutAnchor(
                    chapterIndex = currentChapterIndex,
                    charOffset = anchor,
                    generation = nextGen,
                )
            }
        }
    }

    private fun observeStateStreams() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    container.prefs.state.collectLatest { prefs ->
                        val previous = currentPrefs
                        currentPrefs = prefs
                        prefsStateForCompose = prefs
                        readerBridge.updatePrefs(prefs)
                        syncSessionConfig(prefs)
                        syncEyeRestStateWithPrefs(prefs)
                        EyeCareViewEffect.updatePersistedKelvin(prefs.eyeCareEnabled, prefs.eyeCareKelvin)
                        applyEyeCareKelvinNow()
                        pageView.setPageTurnMode(toPageTurnMode(toReaderTurnMode(prefs.pageTurnMode)))
                        pageView.leftHandMode = prefs.leftHandMode
                        pageView.verticalSwipeUpMode = toVerticalGestureMode(prefs.swipeUpAction, ReaderSwipeAction.NEXT_PAGE)
                        pageView.verticalSwipeDownMode = toVerticalGestureMode(prefs.swipeDownAction, ReaderSwipeAction.TOGGLE_BOOKMARK)
                        applyPageViewStyle(prefs)
                        if (prefs != previous && initialOpenDispatched) {
                            contentRevision++
                            val layoutAffecting = previous.mixreadEnabled != prefs.mixreadEnabled ||
                                previous.densityLevel != prefs.densityLevel ||
                                previous.vocabFloorTier != prefs.vocabFloorTier ||
                                previous.vocabCeilingTier != prefs.vocabCeilingTier ||
                                previous.enabledPacks != prefs.enabledPacks ||
                                previous.languagePair != prefs.languagePair ||
                                previous.hintsEnabled != prefs.hintsEnabled ||
                                previous.tokenItalic != prefs.tokenItalic ||
                                previous.quotePolicy != prefs.quotePolicy ||
                                previous.fontSizeSp != prefs.fontSizeSp ||
                                previous.lineSpacingEm != prefs.lineSpacingEm ||
                                previous.protectedWords != prefs.protectedWords ||
                                previous.isDark != prefs.isDark ||
                                previous.themeId != prefs.themeId ||
                                previous.bgAsset != prefs.bgAsset
                            if (layoutAffecting) {
                                pushLayoutConfigUpdate()
                            }
                        }
                        if (previous.isDark != prefs.isDark) {
                            updateSystemBars(showBars = overlayState is ReaderOverlayState.HudVisible)
                        }
                        if (previous.reviewVoice != prefs.reviewVoice) {
                            val effectiveAudio = prefs.reviewVoice && !EyeCareViewEffect.isNightQuietActive()
                            activeReviewCardModel = activeReviewCardModel?.copy(audioEnabled = effectiveAudio)
                            val activeReview = overlayState as? ReaderOverlayState.LightReview
                            if (activeReview != null) {
                                dispatchOverlay(
                                    ReaderOverlayEvent.UpdateReview(
                                        activeReview.ui.copy(voiceEnabled = effectiveAudio),
                                    ),
                                )
                            }
                        }
                        hudState = hudState.copy(
                            mixReadEnabled = prefs.mixreadEnabled,
                            mixReadDensityLabel = MixReadDensityPolicy.shortLabelZh(prefs.densityLevel),
                            isDark = prefs.isDark,
                        )
                    }
                }
                launch {
                    EyeProtectionPreviewState.previewKelvin.collectLatest {
                        applyEyeCareKelvinNow()
                    }
                }
                launch {
                    MixReadLexicon.externalRevision.collectLatest {
                        refreshPackCatalog()
                        if (initialOpenDispatched) {
                            contentRevision++
                            pushLayoutConfigUpdate()
                        }
                    }
                }
                launch {
                    pipeline.windowState.collectLatest { window ->
                        previousPrepared = window.previousChapter
                        nextPrepared = window.nextChapter
                        val nextCur = window.currentChapter
                        if (nextCur != null) {
                            val isSameChapter = currentPrepared?.chapter?.chapterIndex == nextCur.chapter.chapterIndex
                            val pendingRelayout = pendingRelayoutAnchor?.takeIf {
                                it.chapterIndex == nextCur.chapter.chapterIndex
                            }
                            val deferPartialDuringRelayout = isSameChapter &&
                                currentPrepared != null &&
                                pendingRelayout != null &&
                                !nextCur.isComplete
                            if (!deferPartialDuringRelayout) {
                                val prevPageCount = currentPrepared?.pages?.size ?: 0
                                currentPrepared = nextCur
                                currentChapterIndex = nextCur.chapter.chapterIndex
                                streamingPage = null
                                streamingChapterIndex = -1
                                val maxPageIdx = (nextCur.pages.size - 1).coerceAtLeast(0)
                                if (!isSameChapter) {
                                    currentPageIndex = when (pendingCrossChapterSide) {
                                        TurnDirection.PREVIOUS -> maxPageIdx
                                        TurnDirection.NEXT -> 0
                                        null -> nextCur.initialPageIndex.coerceIn(0, maxPageIdx)
                                    }
                                    pendingCrossChapterSide = null
                                    pendingRelayoutAnchor = null
                                    contentRevision++
                                } else if (pendingRelayout != null &&
                                    nextCur.isComplete &&
                                    nextCur.generation >= pendingRelayout.generation
                                ) {
                                    currentPageIndex = nextCur.initialPageIndex.coerceIn(0, maxPageIdx)
                                    pendingRelayoutAnchor = null
                                    contentRevision++
                                } else if (nextCur.isComplete && prevPageCount <= 1 && currentPageIndex == 0) {
                                    currentPageIndex = nextCur.initialPageIndex.coerceIn(0, maxPageIdx)
                                    contentRevision++
                                } else {
                                    currentPageIndex = currentPageIndex.coerceIn(0, maxPageIdx)
                                }
                                syncPageWindowToView()
                                saveReadingProgressDebounced()
                            }
                        } else if (window.error != null) {
                            val pending = pendingRelayoutAnchor
                            if (pending != null && window.generation >= pending.generation) {
                                pendingRelayoutAnchor = null
                            }
                        }
                        hudState = hudState.copy(
                            loading = window.isLoading &&
                                nextCur == null &&
                                streamingPage == null &&
                                pendingRelayoutAnchor == null,
                            errorMessage = if (nextCur == null && streamingPage == null) window.error?.reason else null,
                        )
                        updateChapterBoundaryFlags()
                    }
                }
                launch {
                    container.bookRepository.observeBookmarks(bookUrl).collectLatest { list ->
                        bookmarks = list
                        updateBookmarkFlag()
                    }
                }
                launch {
                    container.learningRepository.observeWordStates().collectLatest { list ->
                        applyWordStates(list)
                    }
                }
            }
        }
    }

    private fun startForegroundDwellTicker() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var lastTickMs = SystemClock.elapsedRealtime()
                while (isActive) {
                    delay(1_000L)
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val deltaSec = ((nowElapsed - lastTickMs) / 1000.0).coerceIn(0.0, 5.0)
                    lastTickMs = nowElapsed
                    val page = activePage()
                    val quietForReading = overlayState is ReaderOverlayState.CleanReading
                    if (page != null && quietForReading) {
                        val pageKey = currentPageKey(page)
                        sessionTracker.observeForegroundDwell(
                            pageKey = pageKey,
                            hanziCount = countPageHanzi(page),
                            deltaSeconds = deltaSec,
                            encounters = pageEncounters(page),
                            bookTitle = hudState.bookTitle,
                            chapterTitle = page.chapterTitle,
                        )
                    }
                    val before = sessionTracker.currentState
                    val after = sessionTracker.tick(System.currentTimeMillis())
                    if (before != after) {
                        syncTrackerUiState(after)
                    }
                }
            }
        }
    }

    private fun handlePageTurn(direction: TurnDirection) {
        val transition = dispatchOverlay(ReaderOverlayEvent.PageTurn)
        if (transition.state !is ReaderOverlayState.CleanReading) return
        val leavingPage = activePage()
        val nowMs = System.currentTimeMillis()
        if (leavingPage != null) {
            val isChapterEnd = leavingPage.isLastPageOfChapter && direction == TurnDirection.NEXT
            val leavingEncounters = pageEncounters(leavingPage)
            val newState = sessionTracker.commitPendingPage(
                pageKey = currentPageKey(leavingPage),
                atChapterEnd = isChapterEnd,
                isPageBoundary = true,
                uiQuiet = overlayState is ReaderOverlayState.CleanReading,
                eyeCareKelvin = effectiveKelvinState ?: currentPrefs.eyeCareKelvin.takeIf { currentPrefs.eyeCareEnabled } ?: EyeCareColorTemp.MAX_KELVIN,
                nightQuietOverride = EyeCareViewEffect.isNightQuietActive(),
                nowMillis = nowMs,
                mutedWordIds = mutedWordIds,
            )
            persistEncounterFootprints(leavingEncounters, nowMs)
            syncTrackerUiState(newState)
        }

        val cur = currentPrepared ?: return
        val pages = cur.pages
        if (pages.isEmpty()) return

        when (direction) {
            TurnDirection.NEXT -> {
                if (currentPageIndex + 1 < pages.size) {
                    pendingRelayoutAnchor = null
                    currentPageIndex++
                    requestedCharOffset = pages[currentPageIndex].startCharOffset
                    syncPageWindowToView()
                    saveReadingProgressDebounced()
                } else {
                    val nextIdx = currentChapterIndex + 1
                    if (chapters.isEmpty() || nextIdx < chapters.size) {
                        val preloaded = nextPrepared?.takeIf { it.chapter.chapterIndex == nextIdx }
                        pendingRelayoutAnchor = null
                        pendingCrossChapterSide = TurnDirection.NEXT
                        currentChapterIndex = nextIdx
                        requestedCharOffset = 0
                        if (preloaded != null) {
                            currentPrepared = preloaded
                            currentPageIndex = 0
                            syncPageWindowToView()
                            saveReadingProgressDebounced()
                        }
                        pipeline.openBook(bookUrl, nextIdx, 0)
                    } else {
                        Toast.makeText(this, "已经是最后一页了", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            TurnDirection.PREVIOUS -> {
                if (currentPageIndex - 1 >= 0) {
                    pendingRelayoutAnchor = null
                    currentPageIndex--
                    requestedCharOffset = pages[currentPageIndex].startCharOffset
                    syncPageWindowToView()
                    saveReadingProgressDebounced()
                } else if (currentChapterIndex > 0) {
                    val prevIdx = currentChapterIndex - 1
                    val preloaded = previousPrepared?.takeIf { it.chapter.chapterIndex == prevIdx }
                    pendingRelayoutAnchor = null
                    pendingCrossChapterSide = TurnDirection.PREVIOUS
                    currentChapterIndex = prevIdx
                    requestedCharOffset = preloaded?.pages?.lastOrNull()?.startCharOffset ?: (Int.MAX_VALUE / 4)
                    if (preloaded != null && preloaded.pages.isNotEmpty()) {
                        currentPrepared = preloaded
                        currentPageIndex = preloaded.pages.lastIndex
                        syncPageWindowToView()
                        saveReadingProgressDebounced()
                    }
                    pipeline.openBook(bookUrl, prevIdx, Int.MAX_VALUE / 4)
                } else {
                    Toast.makeText(this, "已经是第一页了", Toast.LENGTH_SHORT).show()
                }
            }
        }
        updateChapterBoundaryFlags()
        if (currentPrefs.eyeRestEnabled &&
            eyeRestState.phase is EyeRestPhase.PendingBoundary &&
            overlayState is ReaderOverlayState.CleanReading
        ) {
            triggerEyeRestAtPageBoundary()
        }
    }

    private fun initEyeRestStateFromPrefs(prefs: MixReadPrefsState) {
        val todayIso = LocalDate.now().toString()
        val effectiveSkips = MixReadPrefs.effectiveEyeRestSkipsToday(
            skipsToday = prefs.eyeRestSkipsToday,
            skipDateIso = prefs.eyeRestSkipDateIso,
            todayIso = todayIso,
        )
        eyeRestState = EyeRestState(
            intervalSec = prefs.eyeRestIntervalMinutes * 60,
            restDurationSec = EyeRestState.DEFAULT_REST_SEC,
            skipsToday = effectiveSkips,
        )
    }

    private fun syncEyeRestStateWithPrefs(prefs: MixReadPrefsState) {
        val todayIso = LocalDate.now().toString()
        val effectiveSkips = MixReadPrefs.effectiveEyeRestSkipsToday(
            skipsToday = prefs.eyeRestSkipsToday,
            skipDateIso = prefs.eyeRestSkipDateIso,
            todayIso = todayIso,
        )
        val disarmPending = !prefs.eyeRestEnabled && eyeRestState.phase is EyeRestPhase.PendingBoundary
        eyeRestState = eyeRestState.copy(
            intervalSec = prefs.eyeRestIntervalMinutes * 60,
            skipsToday = effectiveSkips,
            phase = if (disarmPending) EyeRestPhase.Reading else eyeRestState.phase,
            elapsedReadSec = if (disarmPending) 0 else eyeRestState.elapsedReadSec,
        )
    }

    private fun startEyeRestReadTicker() {
        eyeRestReadTickerJob?.cancel()
        eyeRestReadTickerJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    delay(1_000L)
                    if (isActivityResumed &&
                        currentPrefs.eyeRestEnabled &&
                        overlayState is ReaderOverlayState.CleanReading
                    ) {
                        eyeRestState = EyeRestReminderFsm.onReadTick(
                            state = eyeRestState,
                            deltaSec = 1,
                            enabled = currentPrefs.eyeRestEnabled,
                        )
                    }
                }
            }
        }
    }

    private fun triggerEyeRestAtPageBoundary() {
        val todayIso = LocalDate.now().toString()
        val effectiveSkips = MixReadPrefs.effectiveEyeRestSkipsToday(
            skipsToday = currentPrefs.eyeRestSkipsToday,
            skipDateIso = currentPrefs.eyeRestSkipDateIso,
            todayIso = todayIso,
        )
        val armed = eyeRestState.copy(
            intervalSec = currentPrefs.eyeRestIntervalMinutes * 60,
            skipsToday = effectiveSkips,
        )
        val nextState = EyeRestReminderFsm.onPageBoundary(armed)
        if (nextState.phase !is EyeRestPhase.Resting) return

        eyeRestState = nextState
        eyeRestCountdownJob?.cancel()
        eyeRestCountdownJob = null
        eyeRestCountdownActive = false

        triggerEyeRestHapticIfEnabled()

        val immediateStats = computeFallbackEyeRestStats()
        cachedEyeRestStats = immediateStats
        dispatchOverlay(
            ReaderOverlayEvent.OpenEyeRest(
                buildEyeRestOverlayUi(
                    state = eyeRestState,
                    isCountdownActive = false,
                    stats = immediateStats,
                ),
            ),
        )
        refreshEyeRestStatsAsync()
    }

    private fun handleStartEyeRestCountdown() {
        if (overlayState !is ReaderOverlayState.EyeRestInterstitial) return
        if (eyeRestCountdownActive) return

        if (eyeRestState.phase is EyeRestPhase.PendingBoundary) {
            eyeRestState = EyeRestReminderFsm.onStartRest(eyeRestState)
        }
        if (eyeRestState.phase !is EyeRestPhase.Resting) return

        eyeRestCountdownActive = true
        dispatchOverlay(
            ReaderOverlayEvent.UpdateEyeRest(
                buildEyeRestOverlayUi(
                    state = eyeRestState,
                    isCountdownActive = true,
                    stats = cachedEyeRestStats,
                ),
            ),
        )

        eyeRestCountdownJob?.cancel()
        eyeRestCountdownJob = lifecycleScope.launch {
            while (isActive && eyeRestCountdownActive && overlayState is ReaderOverlayState.EyeRestInterstitial) {
                delay(1_000L)
                if (!isActivityResumed) continue
                val ticked = EyeRestReminderFsm.onRestTick(eyeRestState)
                eyeRestState = ticked
                if (EyeRestReminderFsm.canShowEncouragement(ticked)) {
                    eyeRestCountdownActive = false
                    triggerEyeRestHapticIfEnabled()
                    val liveEffectiveSec = sessionTracker.currentEffectiveSeconds
                    val liveEncounterCount = sessionTracker.sessionEncounters().size
                    val freshStats = withContext(Dispatchers.IO) {
                        loadTodayEyeRestStats(liveEffectiveSec, liveEncounterCount)
                    }
                    cachedEyeRestStats = freshStats
                    dispatchOverlay(
                        ReaderOverlayEvent.UpdateEyeRest(
                            buildEyeRestOverlayUi(
                                state = eyeRestState,
                                isCountdownActive = false,
                                stats = freshStats,
                            ),
                        ),
                    )
                    break
                } else {
                    dispatchOverlay(
                        ReaderOverlayEvent.UpdateEyeRest(
                            buildEyeRestOverlayUi(
                                state = eyeRestState,
                                isCountdownActive = true,
                                stats = cachedEyeRestStats,
                            ),
                        ),
                    )
                }
            }
        }
    }

    private fun handleSkipEyeRest(event: ReaderOverlayEvent = ReaderOverlayEvent.Dismiss) {
        eyeRestCountdownJob?.cancel()
        eyeRestCountdownJob = null
        eyeRestStatsJob?.cancel()
        eyeRestStatsJob = null
        eyeRestCountdownActive = false

        val todayIso = LocalDate.now().toString()
        val effectiveSkips = MixReadPrefs.effectiveEyeRestSkipsToday(
            skipsToday = currentPrefs.eyeRestSkipsToday,
            skipDateIso = currentPrefs.eyeRestSkipDateIso,
            todayIso = todayIso,
        )
        eyeRestState = EyeRestReminderFsm.onSkip(
            eyeRestState.copy(
                intervalSec = currentPrefs.eyeRestIntervalMinutes * 60,
                skipsToday = effectiveSkips,
            ),
        )
        container.prefs.update { cur ->
            val baseSkips = MixReadPrefs.effectiveEyeRestSkipsToday(
                skipsToday = cur.eyeRestSkipsToday,
                skipDateIso = cur.eyeRestSkipDateIso,
                todayIso = todayIso,
            )
            cur.copy(
                eyeRestSkipsToday = baseSkips + 1,
                eyeRestSkipDateIso = todayIso,
            )
        }
        dispatchOverlay(event)
    }

    private fun handleResumeAfterEyeRest(event: ReaderOverlayEvent = ReaderOverlayEvent.Dismiss) {
        eyeRestCountdownJob?.cancel()
        eyeRestCountdownJob = null
        eyeRestStatsJob?.cancel()
        eyeRestStatsJob = null
        eyeRestCountdownActive = false

        eyeRestState = EyeRestReminderFsm.onResumeAfterEncouragement(
            eyeRestState.copy(intervalSec = currentPrefs.eyeRestIntervalMinutes * 60),
        )
        dispatchOverlay(event)
    }

    private fun triggerEyeRestHapticIfEnabled() {
        if (!currentPrefs.eyeRestVibrate) return
        runCatching {
            window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    private fun refreshEyeRestStatsAsync() {
        eyeRestStatsJob?.cancel()
        val liveEffectiveSec = sessionTracker.currentEffectiveSeconds
        val liveEncounterCount = sessionTracker.sessionEncounters().size
        eyeRestStatsJob = lifecycleScope.launch {
            val freshStats = withContext(Dispatchers.IO) {
                loadTodayEyeRestStats(liveEffectiveSec, liveEncounterCount)
            }
            cachedEyeRestStats = freshStats
            if (overlayState is ReaderOverlayState.EyeRestInterstitial) {
                dispatchOverlay(
                    ReaderOverlayEvent.UpdateEyeRest(
                        buildEyeRestOverlayUi(
                            state = eyeRestState,
                            isCountdownActive = eyeRestCountdownActive,
                            stats = freshStats,
                        ),
                    ),
                )
            }
        }
    }

    private fun computeFallbackEyeRestStats(): EyeRestStatsSnapshot {
        val appSessionMin = (((System.currentTimeMillis() - activitySessionStartMillis).coerceAtLeast(0L)) / 60_000L)
            .toInt()
            .coerceAtLeast(1)
        val liveSessionMin = (sessionTracker.currentEffectiveSeconds / 60.0).toInt().coerceAtLeast(0)
        return EyeRestStatsSnapshot(
            todayReadMinutes = maxOf(appSessionMin, liveSessionMin),
            appSessionMinutes = appSessionMin,
            streakDays = 1,
            todayEncounteredWords = sessionTracker.sessionEncounters().size,
        )
    }

    private suspend fun loadTodayEyeRestStats(
        liveEffectiveSec: Double,
        liveEncounterCount: Int,
    ): EyeRestStatsSnapshot {
        val today = LocalDate.now()
        val todayIso = today.toString()
        val startOfTodayMillis = today
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        val appSessionMin = (((System.currentTimeMillis() - activitySessionStartMillis).coerceAtLeast(0L)) / 60_000L)
            .toInt()
            .coerceAtLeast(1)

        val dailyStats = try {
            container.learningRepository.getAllDailyStats()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        val wordStates = try {
            container.learningRepository.getAllWordStates()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }

        val todayStat = dailyStats.firstOrNull { it.dateIso == todayIso }
        val persistedTodaySec = todayStat?.readingSeconds?.coerceAtLeast(0L) ?: 0L
        val safeLiveSec = liveEffectiveSec.roundToInt().coerceAtLeast(0).toLong()
        val todayReadMin = maxOf(appSessionMin, ((persistedTodaySec + safeLiveSec) / 60L).toInt())

        val activeDates = buildSet {
            add(today)
            for (stat in dailyStats) {
                if (stat.readingSeconds > 0L || stat.sessionsCompleted > 0 || stat.exposures > 0) {
                    runCatching { LocalDate.parse(stat.dateIso) }.getOrNull()?.let(::add)
                }
            }
        }
        var streak = 0
        var cursor = today
        while (cursor in activeDates) {
            streak++
            cursor = cursor.minusDays(1)
        }

        val todayFirstSeenCount = wordStates.count { it.firstSeenMillis >= startOfTodayMillis }
        val todayEncountered = maxOf(
            todayFirstSeenCount,
            (todayStat?.exposures?.coerceAtLeast(0) ?: 0) + liveEncounterCount.coerceAtLeast(0),
        )

        return EyeRestStatsSnapshot(
            todayReadMinutes = todayReadMin,
            appSessionMinutes = appSessionMin,
            streakDays = streak.coerceAtLeast(1),
            todayEncounteredWords = todayEncountered,
        )
    }

    private fun buildEyeRestOverlayUi(
        state: EyeRestState,
        isCountdownActive: Boolean,
        stats: EyeRestStatsSnapshot,
    ): EyeRestOverlayUi {
        val tip = EyeRestReminderFsm.currentTip(state)
        val showEncouragement = EyeRestReminderFsm.canShowEncouragement(state)
        val (remainingSec, totalSec) = when (val phase = state.phase) {
            is EyeRestPhase.Resting -> phase.remainingSec to phase.totalSec
            EyeRestPhase.RestCompleteEncouragement -> 0 to state.restDurationSec
            else -> state.restDurationSec to state.restDurationSec
        }
        return EyeRestOverlayUi(
            tipTitle = tip.title,
            tipGuidance = tip.guidance,
            isRestingCountdown = isCountdownActive && state.phase is EyeRestPhase.Resting,
            remainingSec = remainingSec,
            totalSec = totalSec,
            showEncouragement = showEncouragement,
            skipsToday = state.skipsToday.coerceAtLeast(0),
            todayReadMinutes = stats.todayReadMinutes,
            appSessionMinutes = stats.appSessionMinutes,
            streakDays = stats.streakDays,
            todayEncounteredWords = stats.todayEncounteredWords,
        )
    }

    private fun dispatchOverlay(event: ReaderOverlayEvent): OverlayTransition {
        val prevOverlay = overlayState
        val transition = ReaderOverlayFsm.reduce(overlayState, event)
        overlayState = transition.state
        if (prevOverlay is ReaderOverlayState.EyeRestInterstitial &&
            transition.state !is ReaderOverlayState.EyeRestInterstitial
        ) {
            eyeRestCountdownJob?.cancel()
            eyeRestCountdownJob = null
            eyeRestStatsJob?.cancel()
            eyeRestStatsJob = null
            eyeRestCountdownActive = false
            if (eyeRestState.phase !is EyeRestPhase.Reading) {
                eyeRestState = eyeRestState.copy(
                    phase = EyeRestPhase.Reading,
                    elapsedReadSec = 0,
                )
            }
        }
        val nextHudVisible = transition.state is ReaderOverlayState.HudVisible
        if (hudState.visible != nextHudVisible) {
            hudState = hudState.copy(visible = nextHudVisible)
        }
        for (effect in transition.effects) {
            when (effect) {
                OverlayEffect.ExitToBookshelf -> finishWithSessionFlush()
                OverlayEffect.DismissReceiptTracker -> sessionTracker.dismissReceipt()
                OverlayEffect.ClearTokenSelection -> {
                    lookupAiJob?.cancel()
                    lookupAiJob = null
                    pageView.setSelectedToken(null)
                }
                OverlayEffect.ShowSystemBars -> updateSystemBars(showBars = true)
                OverlayEffect.HideSystemBars -> updateSystemBars(showBars = false)
            }
        }
        return transition
    }

    private fun handleTokenTapped(ref: MixReadTokenRef) {
        val nowMs = System.currentTimeMillis()
        val existingState = wordStateEntities[ref.tokenId]
        val lookupUi = buildWordLookupUi(ref, existingState, currentPrefs.languagePair)
        lookupAiJob?.cancel()
        lookupAiJob = null
        val transition = dispatchOverlay(ReaderOverlayEvent.TapToken(lookupUi))
        if (transition.state !is ReaderOverlayState.WordLookup) return
        pageView.setSelectedToken(ref)
        sessionTracker.recordActiveLookup(
            wordId = ref.tokenId,
            bookKey = bookUrl,
            bookTitle = hudState.bookTitle,
            chapterTitle = ref.chapterTitle,
            snippet = ref.snippet,
            nowMillis = nowMs,
            isDue = (existingState?.dueMillis ?: Long.MAX_VALUE) <= nowMs,
            isNew = (existingState?.exposures ?: 0) == 0,
            contextOffset = ref.originalStart,
        )
        persistScope.launch {
            container.learningRepository.recordFirstEncounter(
                wordId = ref.tokenId,
                bookTitle = hudState.bookTitle,
                chapterTitle = ref.chapterTitle,
                snippet = ref.snippet,
                nowMillis = nowMs,
            )
        }
        if (currentPrefs.autoSpeak) {
            speakWord(wordId = ref.tokenId, text = ref.targetText, userInitiated = false)
        }
    }

    private fun handleTokenLongPressed(ref: MixReadTokenRef) {
        handleTokenTapped(ref)
        if (overlayState is ReaderOverlayState.WordLookup) {
            speakWord(wordId = ref.tokenId, text = ref.targetText, userInitiated = true)
        }
    }

    private fun requestLookupAiExplain(lookup: MixReadWordLookupUi) {
        val tokenId = lookup.wordId
        val prefsSnapshot = currentPrefs
        if (!MixReadAiGateway.isConfigured(prefsSnapshot)) {
            dispatchOverlay(
                ReaderOverlayEvent.UpdateLookupAi(
                    tokenId = tokenId,
                    aiState = MixReadAiLookupUi.Error("请先在设置 → AI 语境助手配置密钥或本地 Ollama"),
                ),
            )
            return
        }
        lookupAiJob?.cancel()
        dispatchOverlay(
            ReaderOverlayEvent.UpdateLookupAi(
                tokenId = tokenId,
                aiState = MixReadAiLookupUi.Loading,
            ),
        )
        lookupAiJob = lifecycleScope.launch {
            val result = MixReadAiGateway.explainWordInContext(
                word = lookup.target,
                source = lookup.source,
                sentence = lookup.snippet,
                prefs = prefsSnapshot,
            )
            val nextAiState = result.fold(
                onSuccess = { explain -> MixReadAiLookupUi.Ready(explain) },
                onFailure = { err ->
                    MixReadAiLookupUi.Error(err.message?.takeIf(String::isNotBlank) ?: "AI 语境分析暂不可用")
                },
            )
            dispatchOverlay(
                ReaderOverlayEvent.UpdateLookupAi(
                    tokenId = tokenId,
                    aiState = nextAiState,
                ),
            )
        }
    }

    private fun speakWord(wordId: String, text: String, userInitiated: Boolean) {
        val locale = MixReadLexicon.ttsLocaleForWordId(wordId, currentPrefs.englishAccent)
        val quietMode = EyeCareViewEffect.isNightQuietActive()
        hudState = hudState.copy(isSpeaking = true)
        speech.speak(
            word = text,
            targetLocale = locale,
            quietMode = quietMode,
            userInitiated = userInitiated,
            onFailure = {
                runOnUiThread {
                    hudState = hudState.copy(isSpeaking = false)
                }
            },
        )
        lifecycleScope.launch {
            delay(1_800L)
            hudState = hudState.copy(isSpeaking = false)
        }
    }

    private fun togglePageSpeech() {
        if (hudState.isSpeaking) {
            speech.stop()
            hudState = hudState.copy(isSpeaking = false)
            return
        }
        val text = extractPagePlainText(activePage())
        if (text.isBlank()) {
            Toast.makeText(this, "当前页暂无可朗读内容", Toast.LENGTH_SHORT).show()
            return
        }
        hudState = hudState.copy(isSpeaking = true)
        speech.speak(
            word = text.take(400),
            targetLocale = "zh-CN",
            quietMode = false,
            userInitiated = true,
            onFailure = {
                runOnUiThread {
                    hudState = hudState.copy(isSpeaking = false)
                }
            },
        )
    }

    private fun dispatchSwipeAction(actionId: String) {
        val action = ReaderSwipeAction.fromId(actionId, ReaderSwipeAction.NONE)
        if (action == ReaderSwipeAction.OPEN_MENU) {
            dispatchOverlay(ReaderOverlayEvent.TapCenter)
            return
        }
        val transition = dispatchOverlay(ReaderOverlayEvent.SwipeAction)
        if (transition.state !is ReaderOverlayState.CleanReading) return
        when (action) {
            ReaderSwipeAction.NONE -> Unit
            ReaderSwipeAction.NEXT_PAGE -> pageView.turnNext()
            ReaderSwipeAction.PREV_PAGE -> pageView.turnPrevious()
            ReaderSwipeAction.TOGGLE_BOOKMARK -> toggleBookmark()
            ReaderSwipeAction.OPEN_MENU -> Unit
        }
    }

    private fun toggleBookmark() {
        val page = activePage() ?: return
        val existing = findCurrentPageBookmark(page)
        persistScope.launch {
            if (existing != null) {
                container.bookRepository.deleteBookmark(existing.id)
            } else {
                val snippet = extractPagePlainText(page).take(60)
                container.bookRepository.saveBookmark(
                    BookmarkEntity(
                        bookUrl = bookUrl,
                        bookName = hudState.bookTitle,
                        chapterIndex = page.chapterIndex,
                        chapterTitle = page.chapterTitle,
                        chapterPos = page.startCharOffset,
                        selectedText = snippet,
                        createdAtMillis = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private fun openLearningSummaryOrReview() {
        dispatchOverlay(ReaderOverlayEvent.Dismiss)
        val nowMs = System.currentTimeMillis()
        val state = sessionTracker.startReviewNow(nowMs, mutedWordIds)
        if (state is InvitationState.Reviewing) {
            startReviewSession(nowMs)
        } else {
            launchMainRoute("learn")
        }
    }

    private fun startReviewSession(nowMs: Long) {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.Default) {
                MixReadReviewPolicy.selectSessionReviewItems(
                    encounters = sessionTracker.sessionEncounters(),
                    targetSize = sessionTracker.currentConfig.effectiveTargetReviewSize,
                    mutedWordIds = mutedWordIds,
                    nowMillis = nowMs,
                )
            }
            if (items.isEmpty()) {
                Toast.makeText(this@ReaderActivity, "本段暂无可回顾词，继续安心阅读吧", Toast.LENGTH_SHORT).show()
                return@launch
            }
            ensureReviewIndex()
            activeReviewReinforcedWordIds.clear()
            activeReviewItems = items
            activeReviewIndex = 0
            activeReviewNewFamiliarCount = 0
            activeReviewRecognizedCount = 0
            showCurrentReviewCard(isInitialOpen = true)
        }
    }

    private fun showCurrentReviewCard(isInitialOpen: Boolean = false) {
        val item = activeReviewItems.getOrNull(activeReviewIndex) ?: run {
            finishReviewSession()
            return
        }
        val word = cachedReviewEntries[item.wordId] ?: run {
            activeReviewIndex++
            showCurrentReviewCard(isInitialOpen = isInitialOpen)
            return
        }
        val index = cachedDistractorIndex ?: return
        val card = MixReadReviewPolicy.buildCard(
            item = item,
            word = word,
            index = index,
            reviewVoiceEnabled = currentPrefs.reviewVoice,
            nightQuiet = EyeCareViewEffect.isNightQuietActive(),
            footprint = wordStateEntities[item.wordId]?.toWordProgress()?.footprint,
            familiar = !item.isReinforcement && wordStateEntities[item.wordId]?.familiar == true,
        )
        activeReviewCardModel = card
        val cardUi = card.toUi(
            index = activeReviewIndex,
            total = activeReviewItems.size,
            revealed = false,
            answeredCorrect = null,
        )
        val event = if (isInitialOpen) {
            ReaderOverlayEvent.OpenReview(cardUi)
        } else {
            ReaderOverlayEvent.UpdateReview(cardUi)
        }
        val transition = dispatchOverlay(event)
        if (transition.state is ReaderOverlayState.LightReview && card.audioEnabled) {
            speakWord(wordId = card.wordId, text = card.target, userInitiated = false)
        }
    }

    private fun handleReviewSwitchMode(uiMode: UiReviewMode) {
        val item = activeReviewItems.getOrNull(activeReviewIndex) ?: return
        val updated = item.copy(mode = uiMode.toCoreMode())
        activeReviewItems = activeReviewItems.toMutableList().apply { set(activeReviewIndex, updated) }
        showCurrentReviewCard(isInitialOpen = false)
    }

    private fun handleReviewAnswer(selectedOptionId: String?) {
        val card = activeReviewCardModel ?: return
        val item = activeReviewItems.getOrNull(activeReviewIndex)
        val known = when (card.mode.toUiMode()) {
            UiReviewMode.FLASHCARD -> selectedOptionId == card.wordId
            UiReviewMode.CHOICE, UiReviewMode.LISTENING -> {
                selectedOptionId != null && card.options.any { it.optionId == selectedOptionId && it.isCorrect }
            }
        }
        val revealed = MixReadReviewPolicy.revealCard(card, known)
        activeReviewCardModel = revealed
        var reinforcementQueued = false
        if (!known) {
            if (card.audioEnabled) {
                speakWord(wordId = card.wordId, text = card.target, userInitiated = false)
            }
            if (item != null) {
                val reinforcement = MixReadReviewPolicy.createReinforcementItem(
                    missed = item,
                    reinforcedWordIds = activeReviewReinforcedWordIds,
                )
                if (reinforcement != null) {
                    activeReviewReinforcedWordIds.add(item.wordId)
                    activeReviewItems = activeReviewItems + reinforcement
                    reinforcementQueued = true
                }
            }
        }
        dispatchOverlay(
            ReaderOverlayEvent.UpdateReview(
                revealed.toUi(
                    index = activeReviewIndex,
                    total = activeReviewItems.size,
                    revealed = true,
                    answeredCorrect = known,
                    reinforcementQueued = reinforcementQueued,
                ),
            ),
        )
        if (known && !card.isReinforcement) {
            activeReviewRecognizedCount++
        }
        val nowMs = System.currentTimeMillis()
        persistScope.launch {
            val existing = container.learningRepository.findWordState(card.wordId)
            val prevProgress = existing?.toWordProgress() ?: io.mixread.core.review.MixReadWordProgress()
            val nextProgress = MixReadReviewPolicy.gradeReinforcementSafe(
                current = prevProgress,
                known = known,
                attemptId = card.attemptId,
                nowMillis = nowMs,
                isReinforcement = card.isReinforcement,
            )
            if (!card.isReinforcement && !prevProgress.familiar && nextProgress.familiar) {
                runOnUiThread {
                    activeReviewNewFamiliarCount++
                    sessionTracker.recordNewFamiliarWords(1)
                }
            }
            if (!card.isReinforcement) {
                container.learningRepository.upsertWordState(nextProgress.toEntity(card.wordId, existing))
            }
        }
    }

    private fun handleReviewRevealFlashcard() {
        val card = activeReviewCardModel ?: return
        dispatchOverlay(
            ReaderOverlayEvent.UpdateReview(
                card.toUi(
                    index = activeReviewIndex,
                    total = activeReviewItems.size,
                    revealed = true,
                    answeredCorrect = null,
                ),
            ),
        )
    }

    private fun handleReviewNext() {
        activeReviewIndex++
        sessionTracker.updateReviewProgress(activeReviewIndex, activeReviewItems.size)
        if (activeReviewIndex >= activeReviewItems.size) {
            finishReviewSession()
        } else {
            showCurrentReviewCard(isInitialOpen = false)
        }
    }

    private fun finishReviewSession() {
        activeReviewCardModel = null
        val receipt = sessionTracker.completeReview(
            reviewedCount = activeReviewItems.size,
            newFamiliarCount = activeReviewNewFamiliarCount,
            recognizedCount = activeReviewRecognizedCount,
            nowMillis = System.currentTimeMillis(),
        )
        persistReceiptAndRollup(receipt, activeReviewItems.size, activeReviewRecognizedCount)
        dispatchOverlay(ReaderOverlayEvent.ShowReceipt(receipt.toUi(isNightSummary = false)))
        requestGenerationRelayout()
    }

    private fun skipReviewAndReturn(event: ReaderOverlayEvent = ReaderOverlayEvent.Dismiss) {
        val receipt = sessionTracker.returnToText(System.currentTimeMillis(), activeReviewNewFamiliarCount)
        activeReviewCardModel = null
        dispatchOverlay(event)
        if (receipt != null) {
            persistReceiptAndRollup(receipt, 0, 0)
        }
        requestGenerationRelayout()
    }

    private fun ensureReviewIndex() {
        val rev = MixReadLexicon.externalRevision.value
        if (cachedReviewLexiconRevision == rev && cachedDistractorIndex != null) return
        val entries = MixReadLexicon.entries.map { entry ->
            ReviewWordEntry(
                id = entry.id,
                source = entry.source,
                target = entry.target,
                meaning = entry.meaning,
                pos = entry.pos,
                domain = entry.domain,
                reading = entry.reading,
                ipaUk = entry.ipaUk,
                tier = entry.tier,
            )
        }
        cachedReviewEntries = entries.associateBy(ReviewWordEntry::id)
        cachedDistractorIndex = MixReadReviewPolicy.distractorIndex(entries, rev)
        cachedReviewLexiconRevision = rev
    }

    private fun syncTrackerUiState(state: InvitationState) {
        when (state) {
            is InvitationState.Invited -> {
                invitationUi = MixReadInvitationUi(
                    effectiveMinutes = (state.effectiveSeconds / 60.0).roundToInt().coerceAtLeast(1),
                    encounterCount = state.encounterCount,
                    isNightQuiet = false,
                )
            }
            is InvitationState.Reading,
            is InvitationState.QuietSummaryPending,
            is InvitationState.Reviewing,
            -> {
                invitationUi = null
            }
            is InvitationState.Receipt -> {
                invitationUi = null
                dispatchOverlay(ReaderOverlayEvent.ShowReceipt(state.receipt.toUi(isNightSummary = false)))
            }
            is InvitationState.NightReceipt -> {
                invitationUi = null
                publishNightSummaryOnce(state.receipt)
            }
        }
    }

    private fun persistReceiptAndRollup(
        receipt: MixReadReadingReceipt,
        reviewsAttempted: Int,
        reviewsCorrect: Int,
    ) {
        persistScope.launch {
            val entity = receipt.toEntity(bookUrl)
            container.learningRepository.saveReceipt(entity)
            container.learningRepository.recordSessionRollup(
                receipt = entity,
                reviewsAttempted = reviewsAttempted,
                reviewsCorrect = reviewsCorrect,
            )
        }
    }

    private fun publishNightSummaryOnce(receipt: MixReadReadingReceipt) {
        if (!nightSummaryPublished.compareAndSet(false, true)) return
        persistReceiptAndRollup(receipt, 0, 0)
        MixReadNightSummaryHolder.publish(receipt.toUi(isNightSummary = true))
        setResult(
            Activity.RESULT_OK,
            Intent().putExtra(EXTRA_NIGHT_RECEIPT_ID, receipt.receiptId),
        )
    }

    private fun handleBackAction() {
        when (overlayState) {
            is ReaderOverlayState.LightReview -> skipReviewAndReturn(ReaderOverlayEvent.SystemBack)
            is ReaderOverlayState.EyeRestInterstitial -> {
                if (EyeRestReminderFsm.canShowEncouragement(eyeRestState)) {
                    handleResumeAfterEyeRest(ReaderOverlayEvent.SystemBack)
                } else {
                    handleSkipEyeRest(ReaderOverlayEvent.SystemBack)
                }
            }
            is ReaderOverlayState.StyleSheet -> {
                EyeProtectionPreviewState.clear()
                dispatchOverlay(ReaderOverlayEvent.SystemBack)
            }
            else -> dispatchOverlay(ReaderOverlayEvent.SystemBack)
        }
    }

    private fun finishWithSessionFlush(launchBookshelfIfRoot: Boolean = true) {
        flushActivePageDwellAndProgress()
        val nightReceipt = sessionTracker.exitToBookshelf(System.currentTimeMillis())
        if (nightReceipt != null) {
            publishNightSummaryOnce(nightReceipt)
        }
        if (launchBookshelfIfRoot && isTaskRoot) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
        finish()
    }

    private fun flushActivePageDwellAndProgress() {
        val page = activePage() ?: return
        val nowMs = System.currentTimeMillis()
        sessionTracker.commitPendingPage(
            pageKey = currentPageKey(page),
            atChapterEnd = page.isLastPageOfChapter,
            isPageBoundary = false,
            uiQuiet = true,
            eyeCareKelvin = effectiveKelvinState ?: currentPrefs.eyeCareKelvin.takeIf { currentPrefs.eyeCareEnabled } ?: EyeCareColorTemp.MAX_KELVIN,
            nightQuietOverride = EyeCareViewEffect.isNightQuietActive(),
            nowMillis = nowMs,
            mutedWordIds = mutedWordIds,
        )
        persistScope.launch {
            container.bookRepository.saveProgress(
                bookUrl = bookUrl,
                chapterIndex = page.chapterIndex,
                chapterPos = page.startCharOffset,
                chapterTitle = page.chapterTitle,
                timeMillis = nowMs,
            )
        }
    }

    private fun saveReadingProgressDebounced() {
        val page = activePage() ?: return
        saveProgressJob?.cancel()
        saveProgressJob = lifecycleScope.launch {
            delay(300L)
            persistScope.launch {
                container.bookRepository.saveProgress(
                    bookUrl = bookUrl,
                    chapterIndex = page.chapterIndex,
                    chapterPos = page.startCharOffset,
                    chapterTitle = page.chapterTitle,
                    timeMillis = System.currentTimeMillis(),
                )
            }
        }
    }

    private fun persistEncounterFootprints(encounters: List<EncounterInput>, nowMs: Long) {
        if (encounters.isEmpty()) return
        persistScope.launch {
            for (enc in encounters) {
                container.learningRepository.recordFirstEncounter(
                    wordId = enc.wordId,
                    bookTitle = enc.bookTitle,
                    chapterTitle = enc.chapterTitle,
                    snippet = enc.snippet,
                    nowMillis = nowMs,
                )
            }
        }
    }

    private fun syncPageWindowToView() {
        val cur = currentPrepared ?: return
        val pages = cur.pages
        val current = pages.getOrNull(currentPageIndex)
        val prev = when {
            currentPageIndex > 0 -> pages[currentPageIndex - 1]
            else -> previousPrepared?.takeIf { it.chapter.chapterIndex == currentChapterIndex - 1 }?.pages?.lastOrNull()
        }
        val next = when {
            currentPageIndex + 1 < pages.size -> pages[currentPageIndex + 1]
            else -> nextPrepared?.takeIf { it.chapter.chapterIndex == currentChapterIndex + 1 }?.pages?.firstOrNull()
        }
        pageView.setPageWindow(
            previous = prev,
            current = current,
            next = next,
            chapterKey = "${cur.chapter.bookId}:${cur.chapter.chapterIndex}",
            contentRevision = contentRevision,
        )
        hudState = hudState.copy(
            chapterTitle = cur.chapter.chapterTitle,
            chapterIndex = cur.chapter.chapterIndex,
            pageIndex = currentPageIndex,
            totalPagesInChapter = pages.size.coerceAtLeast(1),
            loading = false,
            errorMessage = null,
        )
        pushHeaderFooter()
        updateBookmarkFlag()
        updateChapterBoundaryFlags()
    }

    private fun pushHeaderFooter() {
        val page = activePage()
        val totalChapters = chapters.size.coerceAtLeast(1)
        val totalPages = currentPrepared?.pages?.size?.coerceAtLeast(1) ?: 1
        val progress = (((currentChapterIndex + (currentPageIndex.toFloat() / totalPages)) / totalChapters) * 100f)
            .coerceIn(0f, 100f)
        val bookmarked = page != null && findCurrentPageBookmark(page) != null
        pageView.setHeaderFooter(
            chapterTitle = page?.chapterTitle ?: hudState.chapterTitle,
            progressPercent = progress,
            batteryPercent = batteryPercent,
            clockText = clockText,
            pageText = "${currentPageIndex + 1} / $totalPages 页",
            isBookmarked = bookmarked,
        )
    }

    private fun updateChapterBoundaryFlags() {
        pageView.hasPreviousChapterPage = currentPageIndex > 0 || currentChapterIndex > 0
        val curPages = currentPrepared?.pages?.size ?: 0
        val hasNextInChapter = currentPageIndex + 1 < curPages
        val hasNextChapter = chapters.isEmpty() || currentChapterIndex + 1 < chapters.size
        pageView.hasNextChapterPage = hasNextInChapter || hasNextChapter
    }

    private fun updateBookmarkFlag() {
        val page = activePage()
        hudState = hudState.copy(isBookmarked = page != null && findCurrentPageBookmark(page) != null)
        pushHeaderFooter()
    }

    private fun findCurrentPageBookmark(page: MixReadPage): BookmarkEntity? =
        bookmarks.firstOrNull { bm ->
            bm.chapterIndex == page.chapterIndex &&
                bm.chapterPos in page.startCharOffset..page.endCharOffset.coerceAtLeast(page.startCharOffset)
        }

    private fun applyPageViewStyle(prefs: MixReadPrefsState) {
        val preset = ReaderPaperPresets.find(prefsToPresetId(prefs.themeId, prefs.bgAsset))
        val density = resources.displayMetrics.density
        val scaledDensity = resources.displayMetrics.scaledDensity
        pageView.setStyle(
            toMixReadPageStyle(
                prefs = prefs,
                preset = preset,
                density = density,
                scaledDensity = scaledDensity,
                safeTopInsetPx = safeTopInsetPx,
                safeBottomInsetPx = safeBottomInsetPx,
                hintTierVersion = hintTierVersion,
            ),
        )
    }

    private fun applyEyeCareKelvinNow() {
        val effective = EyeCareColorTemp.resolveEffectiveKelvinFromKelvin(
            enabled = currentPrefs.eyeCareEnabled,
            persistedKelvin = currentPrefs.eyeCareKelvin,
            previewKelvin = EyeProtectionPreviewState.previewKelvin.value,
        )
        effectiveKelvinState = effective
        styleState = toReaderStyleUiState(currentPrefs, effective)
        pageView.applyEyeCareKelvin(effective)
    }

    private fun currentAnchorCharOffset(): Int =
        (activePage()?.startCharOffset
            ?: pendingRelayoutAnchor?.takeIf { it.chapterIndex == currentChapterIndex }?.charOffset
            ?: requestedCharOffset).coerceAtLeast(0)

    private fun requestGenerationRelayout() {
        if (!initialOpenDispatched) return
        val anchor = currentAnchorCharOffset()
        val nextGen = pipeline.bumpGeneration(
            reloadActiveWindow = true,
            anchorCharOffset = anchor,
        )
        pendingRelayoutAnchor = PendingRelayoutAnchor(
            chapterIndex = currentChapterIndex,
            charOffset = anchor,
            generation = nextGen,
        )
    }

    private fun pushLayoutConfigUpdate() {
        if (viewportWidthPx <= 0 || viewportHeightPx <= 0) return
        val preset = ReaderPaperPresets.find(prefsToPresetId(currentPrefs.themeId, currentPrefs.bgAsset))
        val nextConfig = toChapterLayoutConfig(
            prefs = currentPrefs,
            preset = preset,
            lexiconRevision = MixReadLexicon.externalRevision.value,
            mutedWordIdsKey = mutedKey(),
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            density = resources.displayMetrics.density,
        )
        val anchor = currentAnchorCharOffset()
        val prevGen = pipeline.currentGeneration()
        val nextGen = pipeline.updateLayoutConfig(
            newConfig = nextConfig,
            reloadActiveWindow = true,
            anchorCharOffset = anchor,
        )
        if (nextGen > prevGen) {
            pendingRelayoutAnchor = PendingRelayoutAnchor(
                chapterIndex = currentChapterIndex,
                charOffset = anchor,
                generation = nextGen,
            )
        }
    }

    private fun handleToggleWordDormancy(wordId: String, defer: Boolean) {
        if (wordId.isBlank()) return
        val nowMs = System.currentTimeMillis()
        val cached = wordStateEntities[wordId]
        persistScope.launch {
            val existing = container.learningRepository.findWordState(wordId) ?: cached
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
                runOnUiThread {
                    Toast.makeText(
                        this@ReaderActivity,
                        "已暂缓 $daysRemaining 天，遗忘前再轻检",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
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
                runOnUiThread {
                    Toast.makeText(
                        this@ReaderActivity,
                        "已恢复出现",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun applyWordStates(entities: List<WordStateEntity>) {
        wordStateEntities = entities.associateBy(WordStateEntity::wordId)
        val nowMs = System.currentTimeMillis()
        val permanentlySuppressedIds = entities.asSequence()
            .filter { it.muted && (it.dueMillis == Long.MAX_VALUE || it.dueMillis <= 0L) }
            .map { it.wordId }
            .toSet()
        val activeSuppressedIds = entities.asSequence()
            .filter { it.muted && (it.dueMillis == Long.MAX_VALUE || it.dueMillis <= 0L || nowMs < it.dueMillis) }
            .map { it.wordId }
            .toSet()
        val mutedChanged = activeSuppressedIds != mutedWordIds
        mutedWordIds = activeSuppressedIds
        readerBridge.updateWordStates(
            states = entities.associate { it.wordId to it.toWordMatchState() },
            mutedIds = permanentlySuppressedIds,
        )
        if (mutedChanged && initialOpenDispatched) {
            hintTierVersion++
            pushLayoutConfigUpdate()
        }
    }

    private fun mutedKey(): String = mutedWordIds.sorted().joinToString(",")

    private fun refreshPackCatalog() {
        availablePacksState = buildPackChips()
        availableLanguagePairsState = MixReadLexicon.availableLanguagePairs()
    }

    private fun syncSessionConfig(prefs: MixReadPrefsState) {
        sessionTracker.updateConfig { cfg ->
            MixReadSessionConfig(
                reviewEnabled = prefs.reviewEnabled,
                reviewMinutes = prefs.reviewMinutes,
                reviewVoice = prefs.reviewVoice,
                nightQuietKelvinThreshold = EyeCareColorTemp.NIGHT_QUIET_THRESHOLD_KELVIN,
                maxSessionEncounters = cfg.maxSessionEncounters,
                targetReviewSize = cfg.targetReviewSize,
            )
        }
    }

    private fun activePage(): MixReadPage? =
        currentPrepared?.pages?.getOrNull(currentPageIndex) ?: streamingPage

    private fun currentPageKey(page: MixReadPage): String =
        "$bookUrl:${page.chapterIndex}:${page.pageIndexInChapter}:${page.startCharOffset}"

    private fun pageEncounters(page: MixReadPage): List<EncounterInput> {
        val nowMs = System.currentTimeMillis()
        return page.tokens.map { token ->
            val ref = token.tokenRef
            val state = wordStateEntities[ref.tokenId]
            EncounterInput(
                wordId = ref.tokenId,
                bookKey = bookUrl,
                bookTitle = hudState.bookTitle,
                chapterTitle = ref.chapterTitle,
                snippet = ref.snippet,
                seenAtMillis = nowMs,
                tapped = false,
                encounterCount = 1,
                isDue = (state?.dueMillis ?: Long.MAX_VALUE) <= nowMs,
                isNew = (state?.exposures ?: 0) == 0,
                contextOffset = ref.originalStart,
            )
        }
    }

    private fun updateSystemBars(showBars: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (showBars) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        val lightBars = !currentPrefs.isDark
        controller.isAppearanceLightStatusBars = lightBars
        controller.isAppearanceLightNavigationBars = lightBars
    }

    private fun registerStatusReceivers() {
        if (receiversRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_TIME_TICK)
        }
        ContextCompat.registerReceiver(this, systemStatusReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiversRegistered = true
    }

    private fun launchMainRoute(route: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            launchIntent.putExtra(EXTRA_OPEN_MAIN_ROUTE, route)
            startActivity(launchIntent)
        }
        finishWithSessionFlush(launchBookshelfIfRoot = false)
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        syncEyeRestStateWithPrefs(currentPrefs)
        sessionTracker.onForeground()
        clockText = formatClockText()
        pushHeaderFooter()
    }

    override fun onPause() {
        isActivityResumed = false
        sessionTracker.onBackground()
        flushActivePageDwellAndProgress()
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing) {
            val nightReceipt = sessionTracker.exitToBookshelf(System.currentTimeMillis())
            if (nightReceipt != null) {
                publishNightSummaryOnce(nightReceipt)
            }
            EyeProtectionPreviewState.clear()
        }
        saveProgressJob?.cancel()
        lookupAiJob?.cancel()
        eyeRestReadTickerJob?.cancel()
        eyeRestReadTickerJob = null
        eyeRestCountdownJob?.cancel()
        eyeRestCountdownJob = null
        eyeRestStatsJob?.cancel()
        eyeRestStatsJob = null
        eyeRestCountdownActive = false
        if (::pipeline.isInitialized) pipeline.cancelAll()
        if (::speech.isInitialized) speech.close()
        if (::pageView.isInitialized) pageView.release()
        if (receiversRegistered) {
            runCatching { unregisterReceiver(systemStatusReceiver) }
            receiversRegistered = false
        }
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            val transition = dispatchOverlay(ReaderOverlayEvent.VolumeKey)
            if (transition.state is ReaderOverlayState.CleanReading) {
                if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                    pageView.turnNext()
                } else {
                    pageView.turnPrevious()
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    @Composable
    private fun ReaderOverlayContent() {
        val prefs = prefsStateForCompose
        val currentOverlay = overlayState
        val lookupState = currentOverlay as? ReaderOverlayState.WordLookup
        val reviewState = currentOverlay as? ReaderOverlayState.LightReview
        val receiptState = currentOverlay as? ReaderOverlayState.ReadingReceipt
        val eyeRestOverlayState = currentOverlay as? ReaderOverlayState.EyeRestInterstitial
        val todayEyeRestSkips = MixReadPrefs.effectiveEyeRestSkipsToday(
            skipsToday = prefs.eyeRestSkipsToday,
            skipDateIso = prefs.eyeRestSkipDateIso,
            todayIso = LocalDate.now().toString(),
        )
        val presetId = prefsToPresetId(prefs.themeId, prefs.bgAsset)
        val composeThemeId = if (presetId == "sage_green") "paper_sage" else "warm_white"
        val eyeCareModifier = Modifier.eyeCareSheetFilter(effectiveKelvinState)

        MixReadTheme(
            themeId = composeThemeId,
            darkTheme = prefs.isDark,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                ReaderHudOverlay(
                    state = hudState,
                    onBack = { dispatchOverlay(ReaderOverlayEvent.HudBack) },
                    onToggleBookmark = { toggleBookmark() },
                    onOpenSummary = { openLearningSummaryOrReview() },
                    onOpenToc = { dispatchOverlay(ReaderOverlayEvent.OpenToc) },
                    onOpenMixRead = {
                        refreshPackCatalog()
                        dispatchOverlay(ReaderOverlayEvent.OpenMixRead)
                    },
                    onToggleDayNight = {
                        container.prefs.update { cur -> cur.copy(isDark = !cur.isDark) }
                        updateSystemBars(showBars = overlayState is ReaderOverlayState.HudVisible)
                    },
                    onOpenStyleAndEyeCare = { dispatchOverlay(ReaderOverlayEvent.OpenStyle) },
                    onToggleSpeech = { togglePageSpeech() },
                    onDismiss = { dispatchOverlay(ReaderOverlayEvent.Dismiss) },
                    invitationBannerSlot = {
                        if (ReaderOverlayFsm.canShowInvitationBanner(currentOverlay)) {
                            MixReadBookmarkRibbonInvitation(
                                invitation = invitationUi,
                                onAcceptReview = {
                                    val nowMs = System.currentTimeMillis()
                                    sessionTracker.acceptInvitation(nowMs)
                                    invitationUi = null
                                    startReviewSession(nowMs)
                                },
                                onDismissKeepReading = {
                                    val receipt = sessionTracker.continueReadingSkip(System.currentTimeMillis())
                                    invitationUi = null
                                    if (receipt != null) {
                                        persistReceiptAndRollup(receipt, 0, 0)
                                    }
                                },
                                modifier = eyeCareModifier,
                            )
                        }
                    },
                )

                MixReadWordLookupCard(
                    word = lookupState?.ui,
                    englishAccent = prefs.englishAccent,
                    onSpeak = { w -> speakWord(w.wordId, w.target, userInitiated = true) },
                    onToggleMute = { wordId, muted ->
                        handleToggleWordDormancy(wordId, muted)
                    },
                    onDismiss = { dispatchOverlay(ReaderOverlayEvent.Dismiss) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .then(eyeCareModifier),
                    aiState = lookupState?.aiState,
                    onRequestAiExplain = lookupState?.let { currentLookup ->
                        if (MixReadAiGateway.isConfigured(prefs) || prefs.aiEnabled) {
                            { requestLookupAiExplain(currentLookup.ui) }
                        } else {
                            null
                        }
                    },
                )

                MixReadLightReviewCard(
                    card = reviewState?.ui,
                    onSpeak = { card -> speakWord(card.wordId, card.target, userInitiated = true) },
                    onSwitchMode = { mode -> handleReviewSwitchMode(mode) },
                    onAnswer = { optionId -> handleReviewAnswer(optionId) },
                    onRevealFlashcard = { handleReviewRevealFlashcard() },
                    onNext = { handleReviewNext() },
                    onSkipAndReturn = { skipReviewAndReturn() },
                    onToggleVoice = {
                        val nextVoice = !currentPrefs.reviewVoice
                        container.prefs.update { it.copy(reviewVoice = nextVoice) }
                        val effectiveAudio = nextVoice && !EyeCareViewEffect.isNightQuietActive()
                        activeReviewCardModel = activeReviewCardModel?.copy(audioEnabled = effectiveAudio)
                        val activeReview = overlayState as? ReaderOverlayState.LightReview
                        if (activeReview != null) {
                            dispatchOverlay(
                                ReaderOverlayEvent.UpdateReview(
                                    activeReview.ui.copy(voiceEnabled = effectiveAudio),
                                ),
                            )
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .then(eyeCareModifier),
                )

                MixReadReadingReceiptCard(
                    receipt = receiptState?.ui,
                    onDismiss = { dispatchOverlay(ReaderOverlayEvent.Dismiss) },
                    modifier = Modifier
                        .align(Alignment.Center)
                        .then(eyeCareModifier),
                )

                EyeRestOverlayCard(
                    ui = eyeRestOverlayState?.ui,
                    onStartRest = { handleStartEyeRestCountdown() },
                    onSkip = { handleSkipEyeRest() },
                    onResume = { handleResumeAfterEyeRest() },
                    modifier = eyeCareModifier,
                )

                if (currentOverlay is ReaderOverlayState.StyleSheet) {
                    ReaderStyleSheet(
                        state = styleState,
                        onDismiss = {
                            EyeProtectionPreviewState.clear()
                            dispatchOverlay(ReaderOverlayEvent.Dismiss)
                        },
                        onFontSizeChange = { size ->
                            container.prefs.update { it.copy(fontSizeSp = size) }
                        },
                        onLineSpacingChange = { mult ->
                            container.prefs.update { it.copy(lineSpacingEm = mult) }
                        },
                        onTurnModeChange = { mode ->
                            container.prefs.update { it.copy(pageTurnMode = mode.id) }
                        },
                        onPresetSelected = { preset ->
                            container.prefs.update { cur -> applyPresetToPrefs(cur, preset) }
                        },
                        onEyeCareEnabledChange = { enabled ->
                            container.prefs.update { it.copy(eyeCareEnabled = enabled) }
                        },
                        onEyeCareKelvinPreview = { kelvin ->
                            EyeProtectionPreviewState.update(kelvin)
                        },
                        onEyeCareKelvinCommit = { kelvin ->
                            container.prefs.update { cur ->
                                cur.copy(
                                    eyeCareEnabled = !EyeCareColorTemp.isIdentityKelvin(kelvin),
                                    eyeCareKelvin = EyeCareColorTemp.clampKelvin(kelvin),
                                )
                            }
                            EyeProtectionPreviewState.clear()
                        },
                        onTokenItalicChange = { italic ->
                            container.prefs.update { it.copy(tokenItalic = italic) }
                        },
                        onLeftHandModeChange = { leftHand ->
                            container.prefs.update { it.copy(leftHandMode = leftHand) }
                        },
                        onSwipeUpActionChange = { action ->
                            container.prefs.update { it.copy(swipeUpAction = action.id) }
                        },
                        onSwipeDownActionChange = { action ->
                            container.prefs.update { it.copy(swipeDownAction = action.id) }
                        },
                        eyeCareSheetModifier = eyeCareModifier,
                        effectiveEyeCareKelvin = effectiveKelvinState,
                        eyeRestEnabled = prefs.eyeRestEnabled,
                        eyeRestIntervalMinutes = prefs.eyeRestIntervalMinutes,
                        eyeRestVibrate = prefs.eyeRestVibrate,
                        todaySkips = todayEyeRestSkips,
                        onEyeRestEnabledChange = { enabled ->
                            container.prefs.update { it.copy(eyeRestEnabled = enabled) }
                        },
                        onEyeRestIntervalChange = { minutes ->
                            container.prefs.update { it.copy(eyeRestIntervalMinutes = minutes) }
                        },
                        onEyeRestVibrateChange = { vibrate ->
                            container.prefs.update { it.copy(eyeRestVibrate = vibrate) }
                        },
                    )
                }

                if (currentOverlay is ReaderOverlayState.TocSheet) {
                    ReaderTocSheet(
                        bookTitle = hudState.bookTitle,
                        chapters = chapterItemsState,
                        currentChapterIndex = currentChapterIndex,
                        onChapterSelected = { index ->
                            dispatchOverlay(ReaderOverlayEvent.Dismiss)
                            pendingRelayoutAnchor = null
                            pendingCrossChapterSide = TurnDirection.NEXT
                            currentChapterIndex = index
                            currentPageIndex = 0
                            requestedCharOffset = 0
                            pipeline.openBook(bookUrl, index, 0)
                        },
                        onDismiss = { dispatchOverlay(ReaderOverlayEvent.Dismiss) },
                        eyeCareSheetModifier = eyeCareModifier,
                        effectiveEyeCareKelvin = effectiveKelvinState,
                    )
                }

                if (currentOverlay is ReaderOverlayState.MixReadSheet) {
                    MixReadSettingsSheet(
                        show = true,
                        prefs = prefs,
                        availablePacks = availablePacksState,
                        availableLanguagePairs = availableLanguagePairsState,
                        onDismiss = { dispatchOverlay(ReaderOverlayEvent.Dismiss) },
                        onUpdatePrefs = { transform -> container.prefs.update(transform) },
                        onPreviewAccent = { accent, sampleWord ->
                            speech.speak(
                                word = sampleWord,
                                targetLocale = accent,
                                quietMode = false,
                                userInitiated = true,
                            )
                        },
                        onOpenManagePacks = {
                            dispatchOverlay(ReaderOverlayEvent.Dismiss)
                            launchMainRoute("packs")
                        },
                        onOpenLearningStats = {
                            dispatchOverlay(ReaderOverlayEvent.Dismiss)
                            launchMainRoute("learn")
                        },
                        mutedWordIds = mutedWordIds,
                        onSpeakWord = { wordId, text ->
                            speakWord(wordId = wordId, text = text, userInitiated = true)
                        },
                    )
                }
            }
        }
    }

    private data class PendingRelayoutAnchor(
        val chapterIndex: Int,
        val charOffset: Int,
        val generation: Long,
    )

    private data class EyeRestStatsSnapshot(
        val todayReadMinutes: Int = 0,
        val appSessionMinutes: Int = 0,
        val streakDays: Int = 1,
        val todayEncounteredWords: Int = 0,
    )

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    companion object {
        const val EXTRA_BOOK_URL = "book_url"
        const val EXTRA_CHAPTER_INDEX = "chapter_index"
        const val EXTRA_CHAR_OFFSET = "char_offset"
        const val EXTRA_NIGHT_RECEIPT_ID = "night_receipt_id"
        const val EXTRA_OPEN_MAIN_ROUTE = "open_main_route"

        fun createIntent(
            context: Context,
            bookUrl: String,
            chapterIndex: Int = -1,
            charOffset: Int = -1,
            firstFrameStartedAtNanos: Long = SystemClock.elapsedRealtimeNanos(),
        ): Intent = Intent(context, ReaderActivity::class.java).apply {
            putExtra(EXTRA_BOOK_URL, bookUrl)
            putExtra(EXTRA_CHAPTER_INDEX, chapterIndex)
            putExtra(EXTRA_CHAR_OFFSET, charOffset)
            putExtra(EXTRA_FIRST_FRAME_STARTED_AT_NANOS, firstFrameStartedAtNanos)
        }
    }
}
