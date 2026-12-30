package io.mixread.app.ui.reader

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import io.mixread.app.data.db.BookEntity
import io.mixread.app.data.db.ChapterEntity
import io.mixread.app.data.db.PurifyRuleEntity
import io.mixread.app.data.db.ReadingReceiptEntity
import io.mixread.app.data.db.WordStateEntity
import io.mixread.app.data.db.toEntity as toSourceEntity
import io.mixread.app.data.db.toModel
import io.mixread.app.data.prefs.MixReadPrefs
import io.mixread.app.data.prefs.MixReadPrefsState
import io.mixread.app.di.MixReadAppContainer
import io.mixread.app.ui.mixread.MixReadPackChip
import io.mixread.app.ui.mixread.MixReadReceiptUi
import io.mixread.app.ui.mixread.MixReadReviewCardUi
import io.mixread.app.ui.mixread.MixReadReviewOptionUi
import io.mixread.app.ui.mixread.MixReadWordLookupUi
import io.mixread.app.ui.mixread.MixReadReviewMode as UiReviewMode
import io.mixread.core.engine.MixReadChapterPlanner
import io.mixread.core.engine.PlannedReplacement
import io.mixread.core.engine.WordMatchState
import io.mixread.core.lexicon.MixReadLexicon
import io.mixread.core.model.QuotePolicy
import io.mixread.core.review.MixReadReadingReceipt
import io.mixread.core.review.MixReadReviewCard
import io.mixread.core.review.MixReadReviewMode as CoreReviewMode
import io.mixread.core.review.MixReadWordFootprint
import io.mixread.core.review.MixReadWordProgress
import io.mixread.reader.eyecare.EyeCareColorTemp
import io.mixread.reader.layout.MixReadLayoutConfig
import io.mixread.reader.layout.MixReadLayoutReplacement
import io.mixread.reader.layout.MixReadPage
import io.mixread.reader.layout.MixReadPaginator
import io.mixread.reader.layout.MixReadRun
import io.mixread.reader.layout.MixReadTokenRef
import io.mixread.reader.pipeline.ChapterCatalogResolver
import io.mixread.reader.pipeline.ChapterContentFetcher
import io.mixread.reader.pipeline.ChapterContentPurifier
import io.mixread.reader.pipeline.ChapterLayoutConfig
import io.mixread.reader.pipeline.ChapterMixReadPlanner
import io.mixread.reader.pipeline.ChapterPaginator
import io.mixread.reader.pipeline.ChapterRef
import io.mixread.reader.pipeline.PaginatedChapterResult
import io.mixread.reader.view.AndroidTextMeasurer
import io.mixread.reader.view.MixReadPageStyle
import io.mixread.reader.view.PageTurnMode
import io.mixread.reader.view.VerticalGestureMode
import io.mixread.source.classics.WikisourceClassics
import io.mixread.source.local.EpubBookParser
import io.mixread.source.local.LocalBookChapter
import io.mixread.source.local.LocalBookFormat
import io.mixread.source.local.TxtBookParser
import io.mixread.source.model.ContentRule
import io.mixread.source.model.PurifyRule
import io.mixread.source.model.SourceBook
import io.mixread.source.model.SourceChapter
import io.mixread.source.purify.ContentPurifier
import io.mixread.source.web.MixReadWebBook
import io.mixread.source.web.SmartNovelSourceDetector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Process-wide handoff slot so exiting [ReaderActivity] during night eye-care mode (<= 3500K)
 * gently surfaces「今夜阅读小结」in the main shell regardless of back gesture / hardware back / top bar.
 */
object MixReadNightSummaryHolder {
    private val mutablePending = MutableStateFlow<MixReadReceiptUi?>(null)
    val pending: StateFlow<MixReadReceiptUi?> = mutablePending.asStateFlow()

    fun publish(receipt: MixReadReceiptUi) {
        mutablePending.value = receipt
    }

    fun consume(): MixReadReceiptUi? {
        val current = mutablePending.value
        mutablePending.value = null
        return current
    }
}

/**
 * Pure color-temperature filter for Compose sheets and floating reader cards:
 * - API 31+: hardware RenderEffect ColorMatrix (zero offscreen layer recreation, #000000 stays #000000).
 * - API 26–30: CompositingStrategy.Offscreen + BlendMode.Modulate so transparent pixels are never tinted
 *   opaque orange and OLED true black remains strictly #000000.
 * - Disabled / 6500K: returns `this` unchanged with zero overhead.
 */
@Stable
fun Modifier.eyeCareSheetFilter(effectiveKelvin: Int?): Modifier {
    val normalized = effectiveKelvin
        ?.let(EyeCareColorTemp::clampKelvin)
        ?.takeUnless(EyeCareColorTemp::isIdentityKelvin)
        ?: return this

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        this.graphicsLayer {
            renderEffect = EyeCareComposeRenderEffectCache.get(normalized)
        }
    } else {
        val tintColor = Color(EyeCareColorTemp.multiplyTintArgbForKelvin(normalized))
        this
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                drawRect(color = tintColor, blendMode = BlendMode.Modulate)
            }
    }
}

/**
 * Applies the exact eye-care color-temperature matrix to a single Compose [Color]
 * (e.g. for `ModalBottomSheet(containerColor = ...)` so untinted sheet chrome never flashes
 * cold-white behind a warmed sheet during pull/drag gestures).
 */
@Stable
fun Color.applyEyeCareTint(effectiveKelvin: Int?): Color {
    val normalized = effectiveKelvin
        ?.let(EyeCareColorTemp::clampKelvin)
        ?.takeUnless(EyeCareColorTemp::isIdentityKelvin)
        ?: return this
    return Color(
        EyeCareColorTemp.applyMatrixToArgb(
            this.toArgb(),
            EyeCareColorTemp.matrixValuesForKelvin(normalized),
        ),
    )
}

@RequiresApi(Build.VERSION_CODES.S)
private object EyeCareComposeRenderEffectCache {
    @Volatile
    private var cachedKelvin: Int = -1

    @Volatile
    private var cachedEffect: androidx.compose.ui.graphics.RenderEffect? = null

    @Synchronized
    fun get(kelvin: Int): androidx.compose.ui.graphics.RenderEffect {
        val existing = cachedEffect
        if (cachedKelvin == kelvin && existing != null) {
            return existing
        }
        val matrix = ColorMatrix(EyeCareColorTemp.matrixValuesForKelvin(kelvin))
        val effect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
            .asComposeRenderEffect()
        cachedKelvin = kelvin
        cachedEffect = effect
        return effect
    }
}

internal fun prefsToPresetId(themeId: String, bgAsset: String): String {
    if (bgAsset.isNotBlank()) {
        return "mixread"
    }
    return when (themeId.trim().lowercase(Locale.ROOT)) {
        "mixread_paper", "mixread", "warm_white" -> "mixread"
        "paper_sage", "sage_green" -> "sage_green"
        "pure_white" -> "pure_white"
        "parchment" -> "parchment"
        "warm_sand" -> "warm_sand"
        "slate_night" -> "slate_night"
        "deep_ocean" -> "deep_ocean"
        "oled_black" -> "oled_black"
        else -> "mixread"
    }
}

internal fun applyPresetToPrefs(current: MixReadPrefsState, preset: ReaderPaperPreset): MixReadPrefsState {
    val mappedThemeId = when (preset.id) {
        "mixread" -> MixReadPrefs.DEFAULT_THEME_ID
        else -> preset.id
    }
    val nextDark = when (preset.id) {
        "oled_black", "slate_night", "deep_ocean" -> true
        else -> false
    }
    return current.copy(
        themeId = mappedThemeId,
        bgAsset = "",
        isDark = nextDark,
    )
}

internal fun toVerticalGestureMode(
    actionId: String?,
    fallback: ReaderSwipeAction,
): VerticalGestureMode = when (ReaderSwipeAction.fromId(actionId, fallback)) {
    ReaderSwipeAction.NONE -> VerticalGestureMode.NONE
    ReaderSwipeAction.NEXT_PAGE -> VerticalGestureMode.PAGE_NEXT
    ReaderSwipeAction.PREV_PAGE -> VerticalGestureMode.PAGE_PREV
    ReaderSwipeAction.TOGGLE_BOOKMARK -> VerticalGestureMode.BOOKMARK_TOGGLE
    ReaderSwipeAction.OPEN_MENU -> VerticalGestureMode.OPEN_MENU
}

internal fun toReaderTurnMode(id: String?): ReaderTurnMode = ReaderTurnMode.fromId(id)

internal fun toPageTurnMode(mode: ReaderTurnMode): PageTurnMode = when (mode) {
    ReaderTurnMode.COVER -> PageTurnMode.COVER
    ReaderTurnMode.SLIDE -> PageTurnMode.SLIDE
    ReaderTurnMode.CURL -> PageTurnMode.CURL
    ReaderTurnMode.SCROLL -> PageTurnMode.SCROLL
}

internal fun toReaderStyleUiState(
    prefs: MixReadPrefsState,
    effectiveKelvin: Int?,
): ReaderStyleUiState = ReaderStyleUiState(
    fontSizeSp = prefs.fontSizeSp,
    lineSpacingMultiplier = prefs.lineSpacingEm,
    isDark = prefs.isDark,
    turnMode = toReaderTurnMode(prefs.pageTurnMode),
    selectedPresetId = prefsToPresetId(prefs.themeId, prefs.bgAsset),
    eyeCareEnabled = prefs.eyeCareEnabled,
    eyeCareKelvin = prefs.eyeCareKelvin,
    effectiveKelvin = effectiveKelvin,
    tokenItalic = prefs.tokenItalic,
    leftHandMode = prefs.leftHandMode,
    swipeUpAction = ReaderSwipeAction.fromId(prefs.swipeUpAction, ReaderSwipeAction.NEXT_PAGE),
    swipeDownAction = ReaderSwipeAction.fromId(prefs.swipeDownAction, ReaderSwipeAction.TOGGLE_BOOKMARK),
)

internal fun toMixReadPageStyle(
    prefs: MixReadPrefsState,
    preset: ReaderPaperPreset,
    density: Float,
    scaledDensity: Float,
    safeTopInsetPx: Float,
    safeBottomInsetPx: Float,
    hintTierVersion: Int,
): MixReadPageStyle {
    val bgArgb = if (prefs.isDark) preset.bgArgbNight else preset.bgArgbDay
    val textArgb = if (prefs.isDark) preset.textArgbNight else preset.textArgbDay
    val isOledBlack = prefs.isDark && bgArgb == MixReadPageStyle.OLED_BLACK_ARGB
    val chromeColor = (textArgb and 0x00FFFFFF) or (0x99 shl 24)
    val selectionColor = if (prefs.isDark) 0x5575A482 else 0x404E7C59
    val curlBack = if (isOledBlack) {
        MixReadPageStyle.DARK_CURL_BACK_ARGB
    } else if (prefs.isDark) {
        0xFF20252A.toInt()
    } else {
        0xFFECE8DF.toInt()
    }
    return MixReadPageStyle(
        backgroundColorArgb = bgArgb,
        textColorArgb = textArgb,
        chromeTextColorArgb = chromeColor,
        bookmarkAccentColorArgb = if (prefs.isDark) {
            MixReadPageStyle.DEFAULT_BOOKMARK_ACCENT_DARK_ARGB
        } else {
            MixReadPageStyle.DEFAULT_BOOKMARK_ACCENT_LIGHT_ARGB
        },
        selectionHighlightArgb = selectionColor,
        curlBackColorArgb = curlBack,
        bodyTextSizePx = prefs.fontSizeSp * scaledDensity,
        isDark = prefs.isDark,
        isOledBlack = isOledBlack,
        backgroundAsset = if (prefs.isDark) null else preset.bgAssetPath,
        hintsEnabled = prefs.hintsEnabled,
        hintTierVersion = hintTierVersion,
        headerPaddingTopPx = 10f * density + safeTopInsetPx,
        footerPaddingBottomPx = 10f * density + safeBottomInsetPx,
        sidePaddingPx = 20f * density,
        chromeTextSizePx = 11.5f * scaledDensity,
        showHeader = true,
        showFooter = true,
    )
}

internal fun toChapterLayoutConfig(
    prefs: MixReadPrefsState,
    preset: ReaderPaperPreset,
    lexiconRevision: Int,
    mutedWordIdsKey: String,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    density: Float,
): ChapterLayoutConfig {
    val twoPageThresholdPx = (720f * density).roundToInt()
    return ChapterLayoutConfig(
        themeId = preset.id,
        isDark = prefs.isDark,
        lexiconRevision = lexiconRevision,
        densityLevel = prefs.densityLevel,
        vocabFloorTier = prefs.vocabFloorTier,
        vocabCeilingTier = prefs.vocabCeilingTier,
        enabledPacksKey = if (prefs.mixreadEnabled) {
            prefs.enabledPacks.sorted().joinToString(",")
        } else {
            "__off__"
        },
        languagePair = prefs.languagePair,
        hintsEnabled = prefs.hintsEnabled,
        quotePolicy = prefs.quotePolicy,
        fontSizeSp = prefs.fontSizeSp,
        lineSpacingEm = prefs.lineSpacingEm,
        viewportWidthPx = viewportWidthPx,
        viewportHeightPx = viewportHeightPx,
        twoPageMode = viewportWidthPx >= twoPageThresholdPx,
        extraKey = buildString {
            append(prefs.mixreadEnabled)
            append('|').append(prefs.tokenItalic)
            append('|').append(prefs.protectedWords.sorted().joinToString(","))
            append('|').append(mutedWordIdsKey)
        },
    )
}

internal fun parseQuotePolicy(raw: String): QuotePolicy? = when (raw.trim().lowercase(Locale.ROOT)) {
    MixReadPrefs.QUOTE_POLICY_BLOCK_ALL -> QuotePolicy.BLOCK_ALL
    MixReadPrefs.QUOTE_POLICY_TITLE_AND_SHORT_6 -> QuotePolicy.TITLE_AND_SHORT_6
    else -> null
}

internal fun buildPackChips(): List<MixReadPackChip> =
    MixReadLexicon.availablePacks().map { meta ->
        MixReadPackChip(
            id = meta.id,
            displayName = meta.displayName,
            wordCount = meta.wordCount,
            languagePair = meta.languagePair,
            isBuiltIn = meta.isBuiltIn,
        )
    }

internal fun WordStateEntity.toWordMatchState(): WordMatchState = WordMatchState(
    exposures = exposures,
    correct = correct,
    familiar = familiar,
    muted = muted,
    dueMillis = dueMillis,
    streak = streak,
    firstSeenMillis = firstSeenMillis,
    masteredAtMillis = masteredAtMillis,
    lastReviewAttemptCorrect = lastReviewAttemptCorrect,
)

internal fun WordStateEntity.toWordProgress(): MixReadWordProgress = MixReadWordProgress(
    exposures = exposures.coerceAtLeast(0),
    correct = correct.coerceAtLeast(0),
    familiar = familiar,
    dueMillis = dueMillis,
    streak = streak.coerceAtLeast(0),
    intervalMillis = intervalMillis.coerceAtLeast(0L),
    lastReviewAttemptId = lastReviewAttemptId,
    lastReviewAttemptCorrect = lastReviewAttemptCorrect,
    lastExposurePageKey = lastExposurePageKey,
    firstSeenMillis = firstSeenMillis,
    lastReviewedMillis = lastReviewedMillis,
    masteredAtMillis = masteredAtMillis,
    muted = muted,
    footprint = if (firstBookTitle.isNotBlank() || firstChapterTitle.isNotBlank()) {
        MixReadWordFootprint(
            firstBookTitle = firstBookTitle,
            firstChapterTitle = firstChapterTitle,
            firstSnippet = firstSnippet,
            firstSeenAtMillis = firstSeenMillis,
        )
    } else {
        null
    },
)

internal fun MixReadWordProgress.toEntity(
    wordId: String,
    existing: WordStateEntity?,
): WordStateEntity = (existing ?: WordStateEntity(wordId = wordId)).copy(
    correct = correct,
    familiar = familiar,
    dueMillis = dueMillis,
    streak = streak,
    intervalMillis = intervalMillis,
    lastReviewAttemptId = lastReviewAttemptId,
    lastReviewAttemptCorrect = lastReviewAttemptCorrect,
    firstSeenMillis = firstSeenMillis,
    lastReviewedMillis = lastReviewedMillis,
    masteredAtMillis = masteredAtMillis,
    muted = muted,
    stage = when {
        muted -> 3
        familiar && streak >= 3 -> 2
        familiar || exposures >= 2 -> 1
        else -> 0
    },
)

internal fun buildWordLookupUi(
    tokenRef: MixReadTokenRef,
    wordState: WordStateEntity?,
    languagePair: String,
): MixReadWordLookupUi {
    val entry = MixReadLexicon.byId[tokenRef.tokenId]
    return MixReadWordLookupUi(
        wordId = tokenRef.tokenId,
        target = tokenRef.targetText,
        source = tokenRef.originalText,
        reading = tokenRef.reading ?: entry?.reading.orEmpty(),
        ipaUk = entry?.ipaUk,
        meaning = tokenRef.meaning ?: entry?.meaning.orEmpty(),
        pos = tokenRef.pos ?: entry?.pos.orEmpty(),
        snippet = tokenRef.snippet,
        tier = tokenRef.tier.takeIf { it in 1..6 } ?: entry?.tier ?: 1,
        stage = wordState?.stage ?: tokenRef.stage,
        exposures = wordState?.exposures ?: 0,
        firstBookTitle = wordState?.firstBookTitle.orEmpty(),
        firstChapterTitle = wordState?.firstChapterTitle.orEmpty(),
        muted = wordState?.muted ?: false,
        languagePair = languagePair,
    )
}

internal fun CoreReviewMode.toUiMode(): UiReviewMode = when (this) {
    CoreReviewMode.FLASHCARD -> UiReviewMode.FLASHCARD
    CoreReviewMode.LISTENING -> UiReviewMode.LISTENING
    CoreReviewMode.CONTEXT_REPLAY, CoreReviewMode.QUIZ_4 -> UiReviewMode.CHOICE
}

internal fun UiReviewMode.toCoreMode(): CoreReviewMode = when (this) {
    UiReviewMode.FLASHCARD -> CoreReviewMode.FLASHCARD
    UiReviewMode.LISTENING -> CoreReviewMode.LISTENING
    UiReviewMode.CHOICE -> CoreReviewMode.QUIZ_4
}

internal fun MixReadReviewCard.toUi(
    index: Int,
    total: Int,
    revealed: Boolean = false,
    answeredCorrect: Boolean? = null,
    reinforcementQueued: Boolean = false,
): MixReadReviewCardUi = MixReadReviewCardUi(
    attemptId = attemptId,
    wordId = wordId,
    target = target,
    source = source,
    reading = reading,
    correctMeaning = correctMeaning,
    sourceSnippet = contextSnippet,
    options = options.map { opt ->
        MixReadReviewOptionUi(
            wordId = opt.optionId,
            label = opt.meaning,
        )
    },
    index = index,
    total = total,
    mode = mode.toUiMode(),
    revealed = revealed,
    answeredCorrect = answeredCorrect,
    voiceEnabled = audioEnabled,
    isReinforcement = isReinforcement,
    familiar = familiar,
    reinforcementQueued = reinforcementQueued,
)

internal fun MixReadReadingReceipt.toUi(isNightSummary: Boolean = nightQuiet): MixReadReceiptUi =
    MixReadReceiptUi(
        receiptId = receiptId,
        bookTitle = bookTitle,
        chapterTitle = chapterTitle,
        effectiveMinutes = (effectiveSeconds / 60.0).roundToInt().coerceAtLeast(1),
        hanziCount = hanziCount,
        encounterCount = encounterCount,
        newFamiliarCount = newFamiliarCount,
        reviewedCount = reviewedCount,
        skippedQuiz = skippedQuiz,
        nightQuiet = nightQuiet,
        message = encouragement.ifBlank { listOf(durationLine, statsLine).filter(String::isNotBlank).joinToString(" · ") },
        isNightSummary = isNightSummary,
    )

internal fun MixReadReadingReceipt.toEntity(bookUrl: String): ReadingReceiptEntity =
    ReadingReceiptEntity(
        receiptId = receiptId,
        endedAtMillis = endedAtMillis,
        bookUrl = bookUrl,
        bookTitle = bookTitle,
        chapterTitle = chapterTitle,
        effectiveSeconds = effectiveSeconds,
        hanziCount = hanziCount,
        encounterCount = encounterCount,
        newFamiliarCount = newFamiliarCount,
        reviewedCount = reviewedCount,
        skippedQuiz = skippedQuiz,
        nightQuiet = nightQuiet,
        message = encouragement.ifBlank { statsLine },
    )

internal fun extractPagePlainText(page: MixReadPage?): String {
    if (page == null) return ""
    val sb = StringBuilder(512)
    for (line in page.lines) {
        if (line.isTitle) continue
        for (run in line.runs) {
            when (run) {
                is MixReadRun.TextRun -> sb.append(run.text)
                is MixReadRun.TokenRun -> sb.append(run.token.displayText)
            }
        }
        sb.append('\n')
    }
    return sb.toString().trim()
}

internal fun countPageHanzi(page: MixReadPage?): Int {
    if (page == null) return 0
    var count = 0
    for (line in page.lines) {
        for (run in line.runs) {
            if (run is MixReadRun.TextRun) {
                for (ch in run.text) {
                    val code = ch.code
                    if (code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF) {
                        count++
                    }
                }
            }
        }
    }
    return count
}

internal fun formatClockText(timeMillis: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timeMillis))

/**
 * Planned chapter payload passed from [ChapterMixReadPlanner] into [ChapterPaginator].
 */
internal data class PlannedChapterBundle(
    val purifiedContent: String,
    val replacements: List<PlannedReplacement>,
)

/**
 * Bridges `:core-reader`'s decoupled `ChapterWindowPipeline` interfaces to `:app` repositories,
 * `:core-source` (`WikisourceClassics`, `TxtBookParser`, `EpubBookParser`, `MixReadWebBook`,
 * `ContentPurifier`), and `:core-mixread` (`MixReadChapterPlanner`).
 */
internal class ReaderChapterBridge(
    private val container: MixReadAppContainer,
    private val density: Float,
    private val scaledDensity: Float,
    private val safeTopInsetProvider: () -> Float,
    private val safeBottomInsetProvider: () -> Float,
    private val onBookMetadataLoaded: (BookEntity, List<ChapterEntity>) -> Unit,
    private val onStreamingFirstPage: (ChapterRef, MixReadPage) -> Unit,
) {
    private val textMeasurer = AndroidTextMeasurer()
    private val paginatorEngine = MixReadPaginator(textMeasurer)
    private val webBook by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MixReadWebBook(
            httpClient = container.httpClient,
            classics = container.classics,
        )
    }

    @Volatile
    private var activeBook: BookEntity? = null

    @Volatile
    private var cachedChapters: List<ChapterEntity> = emptyList()

    @Volatile
    private var cachedPurifyRules: List<PurifyRule> = emptyList()

    @Volatile
    private var wordStatesSnapshot: Map<String, WordMatchState> = emptyMap()

    @Volatile
    private var mutedWordIdsSnapshot: Set<String> = emptySet()

    @Volatile
    private var prefsSnapshot: MixReadPrefsState = container.prefs.current

    fun updatePrefs(prefs: MixReadPrefsState) {
        prefsSnapshot = prefs
    }

    fun updateWordStates(
        states: Map<String, WordMatchState>,
        mutedIds: Set<String>,
    ) {
        wordStatesSnapshot = states
        mutedWordIdsSnapshot = mutedIds
    }

    fun updatePurifyRules(entities: List<PurifyRuleEntity>) {
        cachedPurifyRules = entities
            .filter { it.enabled && it.pattern.isNotEmpty() }
            .map { entity ->
                PurifyRule(
                    id = entity.id,
                    name = entity.name,
                    group = entity.groupName.takeIf(String::isNotBlank),
                    pattern = entity.pattern,
                    replacement = entity.replacement,
                    scope = entity.scope.takeIf(String::isNotBlank),
                    scopeTitle = false,
                    scopeContent = true,
                    isEnabled = entity.enabled,
                    isRegex = entity.isRegex,
                    order = entity.sortOrder,
                )
            }
    }

    fun chapters(): List<ChapterEntity> = cachedChapters

    fun currentBook(): BookEntity? = activeBook

    val catalogResolver = ChapterCatalogResolver { bookId, chapterIndex ->
        val book = ensureBook(bookId) ?: return@ChapterCatalogResolver null
        val chapters = ensureChapters(book)
        val chapter = chapters.getOrNull(chapterIndex) ?: return@ChapterCatalogResolver null
        ChapterRef(
            bookId = book.bookUrl,
            bookName = book.name,
            bookUrl = book.bookUrl,
            chapterIndex = chapter.chapterIndex,
            chapterTitle = chapter.title,
            chapterUrl = chapter.url,
        )
    }

    val contentFetcher = ChapterContentFetcher { chapterRef ->
        val book = ensureBook(chapterRef.bookId) ?: return@ChapterContentFetcher null
        val chapters = ensureChapters(book)
        val chapterEntity = chapters.getOrNull(chapterRef.chapterIndex)
        when (book.type) {
            BookEntity.TYPE_SAMPLE -> {
                runCatching {
                    container.classics.readOfflineChapterByIndex(book.bookUrl, chapterRef.chapterIndex)
                }.getOrElse {
                    container.classics.readOfflineChapter(book.bookUrl, chapterRef.chapterUrl)
                }
            }

            BookEntity.TYPE_LOCAL -> {
                val file = resolveLocalBookFile(container, book) ?: return@ChapterContentFetcher null
                val entity = chapterEntity ?: return@ChapterContentFetcher null
                val isEpub = file.extension.equals(LocalBookFormat.EPUB.extension, ignoreCase = true) ||
                    entity.url.startsWith("epub://", ignoreCase = true)
                if (isEpub) {
                    val href = entity.url.removePrefix("epub://").ifBlank { entity.baseUrl.orEmpty() }
                    EpubBookParser.readChapter(
                        file = file,
                        chapter = LocalBookChapter(
                            index = entity.chapterIndex,
                            title = entity.title,
                            href = href,
                        ),
                    ).text
                } else {
                    val charset = book.charset?.takeIf(String::isNotBlank)
                        ?.let { name -> runCatching { Charset.forName(name) }.getOrNull() }
                        ?: TxtBookParser.detectCharset(file)
                    TxtBookParser.readChapter(
                        file = file,
                        chapter = LocalBookChapter(
                            index = entity.chapterIndex,
                            title = entity.title,
                            startOffset = entity.startOffset ?: 0L,
                            endOffset = entity.endOffset ?: file.length(),
                        ),
                        charset = charset,
                    ).text
                }
            }

            else -> {
                val sourceEntity = container.bookSourceRepository.findByUrl(book.origin)
                    ?: return@ChapterContentFetcher null
                val source = sourceEntity.toModel()
                val sourceBook = SourceBook(
                    bookUrl = book.bookUrl,
                    tocUrl = book.tocUrl.ifBlank { book.bookUrl },
                    origin = book.origin,
                    originName = book.originName,
                    name = book.name,
                    author = book.author,
                    kind = book.kind,
                    intro = book.intro,
                    coverUrl = book.coverUrl,
                    type = book.type,
                    variable = book.variable,
                )
                val sourceChapter = SourceChapter(
                    url = chapterRef.chapterUrl,
                    title = chapterRef.chapterTitle,
                    bookUrl = book.bookUrl,
                    baseUrl = chapterEntity?.baseUrl.orEmpty().ifBlank { book.tocUrl },
                    index = chapterRef.chapterIndex,
                    isVolume = chapterEntity?.isVolume ?: false,
                )
                val nextChapterUrl = chapters.getOrNull(chapterRef.chapterIndex + 1)?.url
                val isAutoDetected = source.bookSourceGroup == "自动探测"
                val primaryResult = runCatching {
                    webBook.getChapterContent(
                        source = source,
                        book = sourceBook,
                        chapter = sourceChapter,
                        nextChapterUrl = nextChapterUrl,
                        purifyRules = emptyList(),
                    )
                }
                val primaryText = primaryResult.getOrNull()?.trim().orEmpty()
                val needsSelfHeal = primaryResult.isFailure || (isAutoDetected && primaryText.length < 40)
                val needsChainProbe = isAutoDetected && chapterRef.chapterIndex == chapters.lastIndex

                if (isAutoDetected && (needsSelfHeal || needsChainProbe)) {
                    val resolvedChapterUrl = sourceChapter.resolveUrl()
                    val fetched = runCatching {
                        SmartNovelSourceDetector.fetchHtml(resolvedChapterUrl, container.httpClient)
                    }.getOrNull()
                    if (fetched != null) {
                        val (finalChapterUrl, html) = fetched
                        val detected = SmartNovelSourceDetector.detectFromHtml(finalChapterUrl, html)

                        // Dynamic next-chapter discovery for chain-only / tail chapters.
                        val discoveredNext = detected.detectedNextChapterUrl?.trim().orEmpty()
                        if (needsChainProbe && discoveredNext.isNotEmpty() && chapters.none { it.url == discoveredNext }) {
                            val nextIdx = chapters.size
                            val updatedChapters = chapters + ChapterEntity(
                                bookUrl = book.bookUrl,
                                chapterIndex = nextIdx,
                                title = "第 ${nextIdx + 1} 章",
                                url = discoveredNext,
                                baseUrl = finalChapterUrl,
                            )
                            val updatedBook = book.copy(totalChapterNum = updatedChapters.size)
                            container.bookRepository.replaceChapters(book.bookUrl, updatedChapters)
                            container.bookRepository.saveBook(updatedBook)
                            activeBook = updatedBook
                            cachedChapters = updatedChapters
                            onBookMetadataLoaded(updatedBook, updatedChapters)
                        }

                        if (needsSelfHeal) {
                            if (detected.detectedContentSelector.isNotBlank()) {
                                val upgradedSource = source.copy(
                                    ruleContent = ContentRule(
                                        content = "@CSS:${detected.detectedContentSelector}@html",
                                        nextContentUrl = detected.source.ruleContent?.nextContentUrl
                                            ?: source.ruleContent?.nextContentUrl,
                                    ),
                                    lastUpdateTime = System.currentTimeMillis(),
                                )
                                runCatching {
                                    container.bookSourceRepository.upsert(upgradedSource.toSourceEntity())
                                }
                            }
                            val healed = SmartNovelSourceDetector.extractCleanChapterText(
                                url = finalChapterUrl,
                                html = html,
                                detected = detected,
                            )
                            if (healed.isNotBlank()) {
                                return@ChapterContentFetcher healed
                            }
                        }
                    }
                }
                primaryResult.getOrThrow()
            }
        }
    }

    val contentPurifier = ChapterContentPurifier { chapterRef, rawContent ->
        val rules = cachedPurifyRules
        if (rules.isEmpty()) {
            rawContent
        } else {
            val origin = activeBook?.origin.orEmpty()
            ContentPurifier.purifyContent(
                content = rawContent,
                rules = rules,
                bookName = chapterRef.bookName,
                origin = origin,
            )
        }
    }

    val mixReadPlanner = ChapterMixReadPlanner<PlannedChapterBundle> { _, purifiedContent, layoutConfig ->
        val prefs = prefsSnapshot
        val replacements = if (!prefs.mixreadEnabled || layoutConfig.enabledPacksKey == "__off__") {
            emptyList()
        } else {
            MixReadChapterPlanner.plan(
                content = purifiedContent,
                enabled = true,
                densityLevel = layoutConfig.densityLevel,
                difficultyMax = 4,
                packIds = prefs.enabledPacks,
                languagePair = layoutConfig.languagePair,
                hintsEnabled = layoutConfig.hintsEnabled,
                protectedWords = prefs.protectedWords,
                states = wordStatesSnapshot,
                vocabFloorTier = layoutConfig.vocabFloorTier,
                vocabCeilingTier = layoutConfig.vocabCeilingTier,
                mutedWordIds = mutedWordIdsSnapshot,
                quotePolicy = parseQuotePolicy(layoutConfig.quotePolicy),
            )
        }
        PlannedChapterBundle(purifiedContent = purifiedContent, replacements = replacements)
    }

    val chapterPaginator = ChapterPaginator<PlannedChapterBundle, MixReadPage> { chapterRef, plan, layoutConfig, targetCharOffset, onFirstPage ->
        val preset = ReaderPaperPresets.find(layoutConfig.themeId)
        val bgArgb = if (layoutConfig.isDark) preset.bgArgbNight else preset.bgArgbDay
        val textArgb = if (layoutConfig.isDark) preset.textArgbNight else preset.textArgbDay
        val bodySizePx = layoutConfig.fontSizeSp * scaledDensity
        val pageConfig = MixReadLayoutConfig(
            pageWidthPx = layoutConfig.viewportWidthPx.toFloat(),
            pageHeightPx = layoutConfig.viewportHeightPx.toFloat(),
            paddingLeftPx = 20f * density,
            paddingRightPx = 20f * density,
            paddingTopPx = 38f * density + safeTopInsetProvider(),
            paddingBottomPx = 38f * density + safeBottomInsetProvider(),
            bodyTextSizePx = bodySizePx,
            lineSpacingMultiplier = layoutConfig.lineSpacingEm,
            hintsEnabled = layoutConfig.hintsEnabled,
            tokenItalic = prefsSnapshot.tokenItalic,
            twoPageMode = layoutConfig.twoPageMode,
            twoPageMinWidthPx = 0f,
            bgColorArgb = bgArgb,
            textColorArgb = textArgb,
            titleTextColorArgb = textArgb,
            pageMarginSafeTopPx = 6f * density,
        )
        val layoutReplacements = plan.replacements.map { r ->
            MixReadLayoutReplacement(
                originalStart = r.originalStart,
                originalEnd = r.originalEnd,
                tokenId = r.tokenId,
                targetText = r.target,
                hint = r.source.ifBlank { r.meaning }.takeIf(String::isNotBlank),
                reading = r.reading.takeIf(String::isNotBlank),
                meaning = r.meaning.takeIf(String::isNotBlank),
                pos = r.pos.takeIf(String::isNotBlank),
                level = r.level,
                tier = r.tier,
                lang = r.lang,
                stage = r.stage,
                showHint = r.showHint,
                showUnderline = r.showUnderline,
            )
        }
        var streamedFirstPage: MixReadPage? = null
        val chapterLayout = paginatorEngine.paginate(
            chapterIndex = chapterRef.chapterIndex,
            chapterTitle = chapterRef.chapterTitle,
            content = plan.purifiedContent,
            replacements = layoutReplacements,
            config = pageConfig,
            includeTitle = chapterRef.chapterTitle.isNotBlank(),
            onFirstPage = { firstPage ->
                streamedFirstPage = firstPage
                if (targetCharOffset == 0) {
                    onStreamingFirstPage(chapterRef, firstPage)
                }
            },
        )
        val pages = chapterLayout.pages
        val resolvedPageIndex = chapterLayout.pageIndexForOffset(targetCharOffset)
        val initialPage = pages.getOrNull(resolvedPageIndex) ?: streamedFirstPage
        if (initialPage != null) {
            onFirstPage(initialPage, resolvedPageIndex)
        }
        PaginatedChapterResult(
            pages = pages,
            initialPageIndex = resolvedPageIndex,
        )
    }

    private suspend fun ensureBook(bookId: String): BookEntity? {
        activeBook?.takeIf { it.bookUrl == bookId }?.let { return it }
        val loaded = container.bookRepository.findBook(bookId) ?: return null
        activeBook = loaded
        return loaded
    }

    private suspend fun ensureChapters(book: BookEntity): List<ChapterEntity> {
        if (activeBook?.bookUrl == book.bookUrl && cachedChapters.isNotEmpty()) {
            return cachedChapters
        }
        var chapters = container.bookRepository.getChapters(book.bookUrl)
        if (chapters.isEmpty()) {
            chapters = loadAndPersistChapters(book)
        }
        activeBook = book
        cachedChapters = chapters
        onBookMetadataLoaded(book, chapters)
        return chapters
    }

    private suspend fun loadAndPersistChapters(book: BookEntity): List<ChapterEntity> {
        val loaded = when (book.type) {
            BookEntity.TYPE_SAMPLE -> {
                val sampleSource = WikisourceClassics.newSource()
                container.classics.chapters(sampleSource, book.bookUrl)
                    .orEmpty()
                    .mapIndexed { idx, ch ->
                        ChapterEntity(
                            bookUrl = book.bookUrl,
                            chapterIndex = idx,
                            title = ch.title,
                            url = ch.url,
                            baseUrl = ch.baseUrl,
                        )
                    }
            }

            BookEntity.TYPE_LOCAL -> {
                val file = resolveLocalBookFile(container, book) ?: return emptyList()
                val meta = if (file.extension.equals(LocalBookFormat.EPUB.extension, ignoreCase = true)) {
                    EpubBookParser.parse(file = file, titleOverride = book.name)
                } else {
                    TxtBookParser.parse(file = file, titleOverride = book.name)
                }
                meta.chapters.mapIndexed { idx, ch ->
                    ChapterEntity(
                        bookUrl = book.bookUrl,
                        chapterIndex = idx,
                        title = ch.title,
                        url = ch.href?.let { "epub://$it" } ?: "txt://$idx",
                        baseUrl = file.absolutePath,
                        startOffset = ch.startOffset.takeIf { meta.format == LocalBookFormat.TXT },
                        endOffset = ch.endOffset.takeIf { meta.format == LocalBookFormat.TXT },
                        wordCount = ch.wordCount,
                    )
                }
            }

            else -> {
                val sourceEntity = container.bookSourceRepository.findByUrl(book.origin) ?: return emptyList()
                val source = sourceEntity.toModel()
                val sourceBook = SourceBook(
                    bookUrl = book.bookUrl,
                    tocUrl = book.tocUrl.ifBlank { book.bookUrl },
                    origin = book.origin,
                    originName = book.originName,
                    name = book.name,
                    author = book.author,
                    type = book.type,
                    variable = book.variable,
                )
                webBook.getChapterList(source, sourceBook).mapIndexed { idx, ch ->
                    ChapterEntity(
                        bookUrl = book.bookUrl,
                        chapterIndex = idx,
                        title = ch.title,
                        url = ch.url,
                        baseUrl = ch.baseUrl,
                        isVolume = ch.isVolume,
                    )
                }
            }
        }
        if (loaded.isNotEmpty()) {
            container.bookRepository.replaceChapters(book.bookUrl, loaded)
        }
        return loaded
    }

    private fun resolveLocalBookFile(container: MixReadAppContainer, book: BookEntity): File? {
        val directCandidates = listOf(book.bookUrl, book.tocUrl)
        for (candidate in directCandidates) {
            if (candidate.startsWith("/") || (candidate.length > 2 && candidate[1] == ':')) {
                val file = File(candidate)
                if (file.isFile) return file
            }
            if (candidate.startsWith("file://", ignoreCase = true)) {
                val file = File(candidate.removePrefix("file://"))
                if (file.isFile) return file
            }
        }
        val sha = book.bookUrl.removePrefix("local://").substringBefore('#').trim()
        val dir = container.localBooksDir
        if (sha.isNotEmpty() && dir.isDirectory) {
            val txt = File(dir, "$sha.txt")
            if (txt.isFile) return txt
            val epub = File(dir, "$sha.epub")
            if (epub.isFile) return epub
            dir.listFiles()?.firstOrNull { it.isFile && it.name.startsWith(sha) }?.let { return it }
        }
        return null
    }
}
