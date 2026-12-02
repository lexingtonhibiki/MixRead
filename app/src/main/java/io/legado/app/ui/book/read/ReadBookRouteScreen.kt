package io.legado.app.ui.book.read

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.ReadMenuBlurMode
import io.legado.app.feature.reader.ReaderBackgroundSurface
import io.legado.app.feature.reader.ReaderBatteryIndicator
import io.legado.app.feature.reader.ReaderBatteryStripHeight
import io.legado.app.feature.reader.ReaderCanvasSurface
import io.legado.app.feature.reader.core.gesture.ReaderTapActionGrid
import io.legado.app.feature.reader.core.model.readerBackgroundAlpha
import io.legado.app.feature.reader.core.transition.ReaderPageTurnSpeed
import io.legado.app.feature.reader.core.transition.ReaderTransitionMode
import io.legado.app.feature.reader.platform.ReaderPerfTrace
import io.legado.app.help.IntentHelp
import io.legado.app.model.ReadBook
import io.legado.app.model.SourceCallBack
import io.legado.app.model.translation.TranslationChapterStatus
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.sheet.CastSheetVisuals
import io.legado.app.ui.book.read.sheet.LocalCastSheetVisuals
import io.legado.app.ui.book.read.sheet.ReaderBookSheetRoute
import io.legado.app.ui.book.read.sheet.ReaderBookSourceActions
import io.legado.app.ui.book.read.sheet.TextSelectMenuConfigSheet
import io.legado.app.ui.book.searchContent.SearchContentResult
import io.legado.app.ui.login.SourceLoginType
import io.legado.app.ui.main.AndroidPlatformCapabilities
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.main.readerSharedBounds
import io.legado.app.ui.replace.ReplaceEditRoute
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.widget.components.button.series.MediumPlainButton
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.takePersistablePermissionSafely
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds


interface ReadBookRouteHost {

    val isInMultiWindowModeCompat: Boolean

    fun closeReadBook()

    fun previewBrightness(value: Int)

    fun upSystemUiVisibility()

    fun upSystemUiVisibility(
        isInMultiWindow: Boolean,
        toolBarHide: Boolean,
    )
}

/**
 * Narrow interface for hardware input delegation from Activity.
 * MainActivity holds this instead of the full bridge/controller.
 */
interface ReadBookInputHandler {
    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean
    fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean
    fun mouseWheelPage(direction: PageDirection)
    fun handleKeyPage(direction: PageDirection, longPress: Boolean = false)
    fun toggleMenu()
}

/**
 * Outer wrapper for ReadBookScreen — handles system UI state sync
 * and ActivityResult launcher registration.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ReadBookRouteScreen(
    viewModel: ReadBookViewModel,
    readerSessionViewModel: ReaderSessionViewModel,
    host: ReadBookRouteHost,
    controller: ReadBookController,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    sharedCoverKey: String? = null,
    isTopRoute: Boolean = true,
    onEffectsReady: () -> Unit = {},
    onOpenSearch: (word: String?, bookUrl: String, autoFocus: Boolean) -> Unit = { _, _, _ -> },
    onOpenBookInfo: (name: String, author: String, bookUrl: String) -> Unit,
    onOpenToc: (bookUrl: String, initialPage: Int) -> Unit,
    onOpenReplaceRule: (bookUrl: String?, editor: ReplaceEditRoute?) -> Unit,
    onOpenVoiceCasting: (bookUrl: String) -> Unit = {},
    onOpenReadAloudSubPage: (ReadAloudSubPage) -> Unit = {},
    onOpenTtsEnginesAndVoices: () -> Unit = {},
    onOpenTtsCache: () -> Unit = {},
    onNavigateBack: () -> Boolean = { true },
) {
    // 归因定界：与末尾 compose.screen.end 成对。若首帧 `Compose:recompose` 里出现
    // begin 之前的空档，说明那部分耗时在本屏之外（导航宿主 / 共享转场层）。
    ReaderPerfTrace.marker("compose.screen.begin")
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val mixReadViewModel = org.koin.androidx.compose.koinViewModel<io.legado.app.feature.mixread.MixReadViewModel>()
    val mixReadState by mixReadViewModel.uiState.collectAsStateWithLifecycle()
    val readPreferences by viewModel.readPreferences.collectAsStateWithLifecycle()
    val markingState by viewModel.markingState.collectAsStateWithLifecycle()
    val readerRenderState by readerSessionViewModel.uiState.collectAsStateWithLifecycle()
    val readerPageWindow = readerRenderState.pageWindow
    var mixReadVisiblePages by remember { mutableStateOf<(() -> List<io.legado.app.feature.reader.core.gesture.ReaderPagePlacement>)?>(null) }
    val mixReadPageTracker = remember { io.legado.app.platform.mixread.MixReadPageTracker() }
    var mixReadLastInteraction by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    val mixReadCanCount = mixReadState.persistedEnabled && isTopRoute && !state.menuVisible &&
        state.activeSheet == null && state.activeDialog == null && mixReadState.word == null &&
        !mixReadState.settingsVisible && !mixReadState.reviewVisible &&
        !state.isAutoPage && !state.isShowingSearchResult
    val mixReadLifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(mixReadLifecycleOwner, mixReadViewModel, mixReadCanCount, mixReadState.persistedEnabled) {
        if (!mixReadCanCount) {
            if (!mixReadState.persistedEnabled) mixReadPageTracker.flush()
            return@LaunchedEffect
        }
        mixReadLifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            mixReadLastInteraction = SystemClock.elapsedRealtime()
            var lastSample: Long? = null
            try {
                while (isActive) {
                    val now = SystemClock.elapsedRealtime()
                    val lastInteraction = mixReadLastInteraction
                    if (now - lastInteraction >= 60_000L) {
                        mixReadPageTracker.pause().forEach(mixReadViewModel::onIntent)
                        snapshotFlow { mixReadLastInteraction }.first { it != lastInteraction }
                        lastSample = null
                        continue
                    }
                    val seconds = lastSample?.let { ((now - it) / 1000.0).coerceAtMost(1.0) } ?: 0.0
                    lastSample = now
                    val pages = mixReadVisiblePages?.invoke().orEmpty()
                    val bookKey = ReadBook.book?.bookUrl.orEmpty()
                    mixReadPageTracker.sample(bookKey, pages, seconds).forEach(mixReadViewModel::onIntent)
                    delay(500)
                }
            } finally {
                mixReadPageTracker.pause().forEach(mixReadViewModel::onIntent)
            }
        }
    }
    DisposableEffect(mixReadViewModel, mixReadPageTracker) {
        onDispose {
            mixReadPageTracker.flush().forEach(mixReadViewModel::onIntent)
        }
    }
    val readerPaginationError = readerRenderState.paginationError
    val readerBackground = readerRenderState.background
    val localDensity = LocalDensity.current
    val density = localDensity.density
    // 正文避让是配置驱动的（ReaderContentAvoidancePolicy，对照原版 PageView 占位 View）：
    // 菜单开关翻转系统栏可见性时，本 padding 保持恒定，正文不随 overlay 重排。
    val readerSystemBarInsets = rememberReaderSystemBarInsets()
    val baseReaderContentPadding = ReaderContentAvoidancePolicy.padding(
        insets = readerSystemBarInsets,
        hideStatusBar = readPreferences.hideStatusBar,
        hideNavigationBar = readPreferences.hideNavigationBar,
        paddingDisplayCutouts = readPreferences.paddingDisplayCutouts,
        inMultiWindow = controller.isInMultiWindowModeCompat,
    )
    val showImmersiveBattery = readPreferences.hideStatusBar && !controller.isInMultiWindowModeCompat
    val batteryStripHeight = if (showImmersiveBattery) {
        with(localDensity) { (ReaderBatteryStripHeight * fontScale.coerceAtLeast(1f)).roundToPx() }
    } else 0
    val readerContentPadding = baseReaderContentPadding.copy(
        top = baseReaderContentPadding.top + batteryStripHeight,
    )
    var readerViewportSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(controller, readerViewportSize, density, readerContentPadding) {
        if (readerViewportSize.width > 0 && readerViewportSize.height > 0) {
            controller.onComposeReaderViewportChanged(
                widthPx = readerViewportSize.width,
                heightPx = readerViewportSize.height,
                density = density,
                contentPadding = readerContentPadding,
            )
        }
    }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val appUiConfiguration = LocalAppUiConfiguration.current
    val isDarkTheme = appUiConfiguration.isDarkTheme
    val isEInkMode = appUiConfiguration.theme.appTheme == "4"
    val eyeProtectionActive = rememberEyeProtectionActive(
        enabled = state.eyeProtection.enabled,
        autoNight = state.eyeProtection.autoNight,
        isDark = isDarkTheme,
        schedule = state.eyeProtection.schedule,
        startTime = state.eyeProtection.startTime,
        endTime = state.eyeProtection.endTime,
    )
    val effectsReady = remember(viewModel) { CompletableDeferred<Unit>() }
    val menuBackdrop = rememberLayerBackdrop()
    val menuHazeState = remember { HazeState() }
    val useMenuHazeSource = state.menuConfig.readMenuTopBarBlurMode == ReadMenuBlurMode.Haze ||
            state.menuConfig.readMenuBottomBarBlurMode == ReadMenuBlurMode.Haze ||
            (
                    !state.menuConfig.readMenuFloatingBottomBar &&
                            state.menuConfig.readMenuBottomBarBlurMode == ReadMenuBlurMode.LiquidGlass
                    )
    val canHandleBack = isTopRoute

    var isDismissed by remember { mutableStateOf(false) }

    val performExit: () -> Boolean = {
        if (isDismissed) {
            true
        } else {
            onNavigateBack().also { popped ->
                if (popped) isDismissed = true
            }
        }
    }

    val requestClose: () -> Unit = {
        if (!isDismissed) {
            viewModel.onIntent(ReadBookIntent.CloseReadBook())
        }
    }

    BackHandler(enabled = canHandleBack) {
        when {
            mixReadState.word != null -> mixReadViewModel.onIntent(io.legado.app.feature.mixread.MixReadIntent.DismissWord)
            mixReadState.settingsVisible -> mixReadViewModel.onIntent(io.legado.app.feature.mixread.MixReadIntent.DismissSettings)
            mixReadState.reviewVisible -> mixReadViewModel.onIntent(io.legado.app.feature.mixread.MixReadIntent.SkipReview)
            state.activeSheet != null -> viewModel.onIntent(ReadBookIntent.DismissSheet)
            controller.textMenuState.value != null -> viewModel.onIntent(ReadBookIntent.CancelSelect)
            state.isShowingSearchResult -> viewModel.onIntent(ReadBookIntent.ExitSearch)
            state.menuVisible -> viewModel.onIntent(ReadBookIntent.ReadMenuBack)
            state.isAutoPage -> viewModel.onIntent(ReadBookIntent.StopAutoPage)
            else -> requestClose()
        }
    }

    DisposableEffect(controller, mixReadViewModel) {
        controller.onMixReadWordClick = { id, context, offset ->
            mixReadViewModel.onIntent(io.legado.app.feature.mixread.MixReadIntent.OpenWord(id, context, offset))
        }
        controller.onComposeRendererAttached()
        onDispose {
            controller.onComposeRendererDetached()
            controller.clearAppThemeOverride()
        }
    }

    LaunchedEffect(mixReadViewModel, controller, lifecycleOwner, isTopRoute) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            mixReadViewModel.effects.collect { effect ->
                if (!isTopRoute) return@collect
                when (effect) {
                    is io.legado.app.feature.mixread.MixReadEffect.Speak -> {
                        controller.speakMixReadWord(effect.english) { unavailable ->
                            mixReadViewModel.onIntent(io.legado.app.feature.mixread.MixReadIntent.SpeechFailed(unavailable))
                        }
                    }
                    io.legado.app.feature.mixread.MixReadEffect.StopSpeech -> controller.stopMixReadSpeech()
                }
            }
        }
    }
    // Renderer requests remain state until applied, so a paused host cannot lose a save.
    LaunchedEffect(mixReadState.relayoutRevision, mixReadState.appliedRelayoutRevision, controller, lifecycleOwner, isTopRoute) {
        if (isTopRoute && mixReadState.relayoutRevision > mixReadState.appliedRelayoutRevision) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                controller.refreshMixReadContent()
                mixReadViewModel.onIntent(io.legado.app.feature.mixread.MixReadIntent.RelayoutApplied(mixReadState.relayoutRevision))
            }
        }
    }

    LaunchedEffect(isTopRoute, controller) {
        if (!isTopRoute) controller.stopMixReadSpeech()
    }

    LaunchedEffect(viewModel, controller, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.readAloudProgress.collect { chapterStart ->
                chapterStart?.let(controller::updateReadAloudProgress)
            }
        }
    }

    // ── ActivityResult Launchers ──────────────────────────────────────

    val sourceEditLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            viewModel.onIntent(ReadBookIntent.SourceEditResult)
        }
    }
    val fontFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            it.takePersistablePermissionSafely(context)
            viewModel.onIntent(ReadBookIntent.FontFolderSelected(it))
        }
    }

    val booksDirPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            it.takePersistablePermissionSafely(context)
            viewModel.onIntent(ReadBookIntent.BooksDirSelected(it))
        }
    }

    val readStyleImagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { viewModel.onIntent(ReadBookIntent.ReadStyleImageSelected(it)) }
    }

    var pendingReadStyleImageIsNight by remember { mutableStateOf(false) }
    val readStyleImagePickerForMode = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let {
            viewModel.onIntent(ReadBookIntent.ReadStyleImageSelectedForMode(it, pendingReadStyleImageIsNight))
        }
    }

    val readStyleImportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.onIntent(ReadBookIntent.ReadStyleConfigImportSelected(it)) }
    }

    val readStyleExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let { viewModel.onIntent(ReadBookIntent.ReadStyleConfigExportSelected(it)) }
    }

    var pendingMenuCustomIconId by remember { mutableStateOf<String?>(null) }
    val menuCustomIconPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        val id = pendingMenuCustomIconId
        pendingMenuCustomIconId = null
        if (id != null && uri != null) {
            viewModel.onIntent(ReadBookIntent.SaveMenuCustomIcon(id, uri))
        }
    }

    var pendingTitleBarCustomIconId by remember { mutableStateOf<String?>(null) }
    val titleBarCustomIconPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        val id = pendingTitleBarCustomIconId
        pendingTitleBarCustomIconId = null
        if (id != null && uri != null) {
            viewModel.onIntent(ReadBookIntent.SaveTitleBarCustomIcon(id, uri))
        }
    }

    val bookmarkBadgeImagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { viewModel.onIntent(ReadBookIntent.BookmarkBadgeImageSelected(it)) }
    }

    val txtTocRuleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            result.data?.getStringExtra("tocRegex")?.let { rule ->
                viewModel.onIntent(ReadBookIntent.TocRegexResult(rule))
            }
        }
    }

    val importHighlightRulePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.onIntent(ReadBookIntent.HighlightRuleImportFileSelected(it)) }
    }

    val exportHighlightRulePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let { viewModel.onIntent(ReadBookIntent.ExportHighlightRulesToFile(it)) }
    }

    val currentOpenBookInfo by rememberUpdatedState(onOpenBookInfo)

    AutoSuggestDayNightObserver(
        viewModel = viewModel,
        autoSuggestDayNight = readPreferences.autoSuggestDayNight,
        lifecycleOwner = lifecycleOwner,
    )

    // ── Effect collection: route handles launcher effects, rest goes to bridge ──

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects
                .onSubscription {
                    if (effectsReady.complete(Unit)) {
                        onEffectsReady()
                    }
                }
                .collect { effect ->
                    try {
                        when (effect) {
                            // Launcher-dependent effects — handled directly by route
                            is ReadBookEffect.OpenSourceEdit -> {
                                sourceEditLauncher.launch(
                                    MainActivity.createBookSourceEditIntent(
                                        context,
                                        effect.sourceUrl
                                    )
                                )
                            }
                            is ReadBookEffect.OpenChapterList -> {
                                onOpenToc(effect.bookUrl, 0)
                            }
                            is ReadBookEffect.OpenBookInfo -> {
                                currentOpenBookInfo(effect.name, effect.author, effect.bookUrl)
                            }
                            is ReadBookEffect.ShowLogin -> {
                                context.startActivity(
                                    MainActivity.createSourceLoginIntent(
                                        context,
                                        SourceLoginType.ReadingBook
                                    )
                                )
                            }
                            is ReadBookEffect.OpenWebView -> {
                                context.startActivity(
                                    MainActivity.createWebViewIntent(
                                        context, effect.title, effect.url, effect.sourceOrigin,
                                        effect.sourceName, effect.sourceType, html = effect.html,
                                    )
                                )
                            }
                            is ReadBookEffect.RunSourceCustomButton -> {
                                (context as? AppCompatActivity)?.let { activity ->
                                    SourceCallBack.callBackBtn(
                                        activity,
                                        effect.event,
                                        effect.source,
                                        effect.book,
                                        effect.chapter,
                                        BookType.text,
                                    )
                                }
                            }
                            is ReadBookEffect.OpenSearch -> {
                                onOpenSearch(effect.word, effect.bookUrl, effect.autoFocus)
                            }
                            is ReadBookEffect.OpenBookVoiceCasting -> {
                                onOpenVoiceCasting(effect.bookUrl)
                            }
                            is ReadBookEffect.OpenReadAloudSubPage -> {
                                onOpenReadAloudSubPage(effect.page)
                            }
                            ReadBookEffect.OpenTtsEnginesAndVoices -> onOpenTtsEnginesAndVoices()
                            ReadBookEffect.OpenTtsCache -> onOpenTtsCache()
                            is ReadBookEffect.MenuSettingReplace -> {
                                onOpenReplaceRule(ReadBook.book?.bookUrl, null)
                            }
                            is ReadBookEffect.TextActionReplace -> {
                                val scopes = arrayListOf<String>()
                                effect.bookName?.let { scopes.add(it) }
                                effect.bookSourceUrl?.let { scopes.add(it) }
                                val text = effect.text.lineSequence().map { it.trim() }.joinToString("\n")
                                val editRoute = ReplaceEditRoute(
                                    id = -1, pattern = text,
                                    scope = scopes.joinToString(";"),
                                    isScopeTitle = false, isScopeContent = true,
                                )
                                onOpenReplaceRule(ReadBook.book?.bookUrl, editRoute)
                            }
                            is ReadBookEffect.OpenReplaceEditor -> {
                                val editRoute = ReplaceEditRoute(id = effect.id, pattern = effect.pattern)
                                onOpenReplaceRule(ReadBook.book?.bookUrl, editRoute)
                            }
                            is ReadBookEffect.MenuTocRegex -> {
                                val intent = Intent(
                                    context,
                                    io.legado.app.ui.book.toc.rule.preview.TxtTocRulePreviewActivity::class.java
                                )
                                intent.putExtra("bookUrl", effect.bookUrl)
                                intent.putExtra("tocRegex", effect.tocRegex)
                                txtTocRuleLauncher.launch(intent)
                            }
                            is ReadBookEffect.OpenFontFolderPicker -> {
                                fontFolderPicker.launch(null)
                            }
                            is ReadBookEffect.OpenBooksDirPicker -> {
                                booksDirPicker.launch(null)
                            }
                            is ReadBookEffect.OpenReadStyleImagePicker -> {
                                readStyleImagePicker.launch("image/*")
                            }
                            is ReadBookEffect.OpenReadStyleImagePickerForMode -> {
                                pendingReadStyleImageIsNight = effect.isNight
                                readStyleImagePickerForMode.launch("image/*")
                            }
                            is ReadBookEffect.OpenReadStyleImport -> {
                                readStyleImportPicker.launch(
                                    arrayOf("application/zip", "application/octet-stream", "*/*")
                                )
                            }
                            is ReadBookEffect.OpenReadStyleExport -> {
                                readStyleExportPicker.launch(effect.fileName)
                            }
                            is ReadBookEffect.OpenMenuCustomIconPicker -> {
                                pendingMenuCustomIconId = effect.id
                                menuCustomIconPicker.launch("image/*")
                            }
                            is ReadBookEffect.OpenTitleBarCustomIconPicker -> {
                                pendingTitleBarCustomIconId = effect.id
                                titleBarCustomIconPicker.launch("image/*")
                            }
                            is ReadBookEffect.OpenSystemTtsSettings -> {
                                IntentHelp.openTTSSetting()
                            }
                            is ReadBookEffect.TtsCacheCleared -> {
                                context.toastOnUi(effect.message)
                            }
                            is ReadBookEffect.OpenHighlightRuleImportPicker -> {
                                importHighlightRulePicker.launch(
                                    arrayOf(
                                        "application/json",
                                        "text/plain"
                                    )
                                )
                            }

                            is ReadBookEffect.OpenHighlightRuleExportPicker -> {
                                exportHighlightRulePicker.launch("highlightRule.json")
                            }

                            is ReadBookEffect.Finish -> {
                                if (!isDismissed) performExit()
                            }

                            // All other effects — delegate to bridge (View/Window/Activity operations)
                            else -> controller.handleEffect(effect)
                        }
                    } catch (e: Exception) {
                        AppLog.put("ReadBook effect处理异常: ${effect::class.simpleName}", e)
                    }
                }
        }
    }

    // ── System UI sync ────────────────────────────────────────────────

    LaunchedEffect(state.menuVisible) {
        host.upSystemUiVisibility(host.isInMultiWindowModeCompat, !state.menuVisible)
    }

    // ── Search result collection (from Navigation3 search route) ──────

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            SearchContentResult.results.collect { result ->
                effectsReady.await()
                if (result.bookUrl != ReadBook.book?.bookUrl) {
                    SearchContentResult.resetReplayCache()
                    return@collect
                }
                when (result) {
                    is SearchContentResult.Clear -> {
                        viewModel.onIntent(ReadBookIntent.SetSearchResults(emptyList(), 0, ""))
                        viewModel.onIntent(ReadBookIntent.ExitSearch)
                    }

                    is SearchContentResult.Result -> {
                        viewModel.onIntent(
                            ReadBookIntent.SetSearchResults(
                                result.searchResults,
                                result.index,
                                result.query
                            )
                        )
                        result.searchResults.getOrNull(result.index)?.let { searchResult ->
                            viewModel.onIntent(
                                ReadBookIntent.NavigateToSearchResult(searchResult, result.index)
                            )
                        }
                    }
                }
                SearchContentResult.resetReplayCache()
            }
        }
    }

    // ── View layer + Compose UI ───────────────────────────────────────

    var showSelectMenuConfigSheet by rememberSaveable { mutableStateOf(false) }
    var featureOverlaysInitialized by remember { mutableStateOf(false) }
    val featureOverlayRequested = state.activeSheet != null ||
        state.activeDialog != null ||
        state.pendingBookmarkTarget != null
    LaunchedEffect(featureOverlayRequested) {
        if (featureOverlayRequested) featureOverlaysInitialized = true
    }

    val firstFrameStartedAtNanos = remember(controller) {
        val requestedStart = controller.activity.intent.getLongExtra(
            EXTRA_FIRST_FRAME_STARTED_AT_NANOS,
            0L,
        )
        requestedStart.takeIf { it > 0L } ?: SystemClock.elapsedRealtimeNanos()
    }
    val loadingFrameTracker = remember(controller) {
        ReaderFirstFrameTracker(firstFrameStartedAtNanos)
    }
    val contentFrameTracker = remember(controller) {
        ReaderFirstFrameTracker(firstFrameStartedAtNanos)
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        loadingFrameTracker.report(ReaderStartupFramePhase.LOADING)
    }
    LaunchedEffect(isDarkTheme) {
        controller.onAppThemeChanged(isDarkTheme)
    }
    // 消息进出时重发窗口：消息页由画布按普通页渲染，画布要在 msg 变化当帧拿到它。
    LaunchedEffect(state.msg) {
        controller.onReaderMessageChanged()
    }
    val readerSnackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(controller) {
        controller.composeBoundaryMessages.collect { message ->
            readerSnackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }
    val firstContentPage = readerPageWindow.current?.takeUnless { it.isPlaceholder }
    LaunchedEffect(firstContentPage?.id, firstContentPage?.layoutRevision) {
        if (firstContentPage != null) {
            withFrameNanos { }
            contentFrameTracker.report(ReaderStartupFramePhase.CONTENT)
        }
    }

    val backgroundType = when {
        isEInkMode -> state.styleConfig.bgTypeEInk
        isDarkTheme -> state.styleConfig.bgTypeNight
        else -> state.styleConfig.bgType
    }
    val backgroundValue = when {
        isEInkMode -> state.styleConfig.bgStrEInk
        isDarkTheme -> state.styleConfig.bgStrNight
        else -> state.styleConfig.bgStr
    }
    val usesImageBackground = backgroundType != 0
    // Only image backgrounds need a neutral placeholder independent of asynchronous color extraction.
    val readerPlaceholderColor = if (usesImageBackground) {
        LegadoTheme.colorScheme.surface
    } else {
        runCatching { Color(android.graphics.Color.parseColor(backgroundValue)) }
            .getOrDefault(if (isDarkTheme && !isEInkMode) Color.Black else Color.White)
    }
    val readerSurfaceColor = if (usesImageBackground) {
        readerBackground.meanColorArgb.takeIf { it != 0 }?.let(::Color) ?: readerPlaceholderColor
    } else readerPlaceholderColor
    val readerEntranceSettled = animatedVisibilityScope?.transition?.let { transition ->
        !transition.isRunning &&
            transition.currentState == EnterExitState.Visible &&
            transition.targetState == EnterExitState.Visible
    } ?: true
    LaunchedEffect(readerEntranceSettled) {
        controller.onReaderEntranceStateChanged(readerEntranceSettled)
        if (readerEntranceSettled) viewModel.onReaderEntranceSettled()
    }
    // A chapter boundary can publish an empty window for one composition while the controller
    // swaps a simulated-page turn to its cached/placeholder successor. Keeping the last complete
    // window for that gap prevents the root reader background from becoming a visible fallback.
    var lastReadablePageWindow by remember {
        mutableStateOf<io.legado.app.feature.reader.core.model.ReaderPageWindow?>(
            null
        )
    }
    LaunchedEffect(readerPageWindow.current?.id, readerPageWindow.current?.layoutRevision) {
        if (readerPageWindow.current != null) lastReadablePageWindow = readerPageWindow
    }
    val displayedReaderPageWindow =
        readerPageWindow.takeIf { it.current != null } ?: lastReadablePageWindow
    // 消息（`state.msg`）由画布按普通页绘制：旧 View 的取页器在 `msg != null` 时整窗返回
    // 消息页（chrome 保留），所以画布不再因为 msg 隐藏。保留的上一窗只用于跨章瞬间；
    // 真正的排版失败仍要让位给可重试的错误态，不能留着过期正文。
    val hasReadablePage = displayedReaderPageWindow?.current != null &&
            readerPaginationError == null && state.loadFailure == null
    var firstReadablePageTraced by remember { mutableStateOf(false) }
    val displaysContent = hasReadablePage && displayedReaderPageWindow?.current?.isPlaceholder == false
    LaunchedEffect(displaysContent) {
        if (displaysContent && !firstReadablePageTraced) {
            firstReadablePageTraced = true
            ReaderPerfTrace.marker("surface.page-ready")
        }
    }
    val platformCapabilities =
        remember(controller) { AndroidPlatformCapabilities(controller.activity) }
    val displayConfiguration = LocalConfiguration.current
    val displayCornerRadiusPx =
        remember(displayConfiguration) { platformCapabilities.displayCornerRadiusPx }
    // 控制器自己发起的关闭（菜单里的「退出阅读」等）复用同一条退栈路径。
    SideEffect { controller.onClose = requestClose }
    // 阅读页是普通 nav3 目的地：转场是 `readerEntryMetadata` 的 600ms 交叉淡入淡出，
    // 封面飞行交给共享元素 —— 正文被当成「只裁剪、不缩放」的一块面，从封面那一格长到满屏。
    Box(
        Modifier
            .fillMaxSize()
            .semantics { testTagsAsResourceId = true }
            .readerSharedBounds(
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                sharedCoverKey = sharedCoverKey,
                displayCornerRadiusPx = displayCornerRadiusPx,
                density = density,
            )
            .background(readerPlaceholderColor)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { readerViewportSize = it }
        ) {
            // 背景由画布自己负责：滚动模式是画布内的固定层，分页模式是每页自绘的不透明底色
            // 与背景图（`readerSurfaceColor` 不透明，根层这一遍会被整屏遮住）。画布可见时
            // 一律让出根层，否则每个翻页帧都要重画一次未压缩的全屏背景位图；画布不可见
            // （首个可读页之前、退出之后）仍由根层兜底。
            val readerCanvasVisible = hasReadablePage
            val readerTransitionMode = ReaderTransitionMode.fromPageAnim(controller.pageAnim)
            if (!readerCanvasVisible) {
                // 归因用：成对 marker 夹住子树，其间隔即该子树的组合耗时（都在
                // `Compose:recompose` 之内）。子系统不用 tracing 时 marker 是空操作。
                ReaderPerfTrace.marker("compose.background.begin")
                ReaderBackgroundSurface(
                    backgroundImage = readerBackground.drawable,
                    backgroundImageAlpha = readerBackgroundAlpha(state.styleConfig.bgAlpha),
                    modifier = Modifier.fillMaxSize(),
                    animateAppearance = true,
                )
                ReaderPerfTrace.marker("compose.background.end")
            }
            AnimatedVisibility(
                visible = readerCanvasVisible,
                // Once pagination is ready, draw legible text on the first frame.
                enter = EnterTransition.None,
                exit = fadeOut(animationSpec = tween(450)),
            ) {
                ReaderPerfTrace.marker("compose.canvas.begin")
                ReaderCanvasSurface(
                    hostPages = displayedReaderPageWindow ?: readerPageWindow,
                    transitionMode = readerTransitionMode,
                    pageTurnSpeed = ReaderPageTurnSpeed.fromValue(state.styleConfig.pageAnimSpeed),
                backgroundColor = readerSurfaceColor,
                backgroundImage = readerBackground.drawable,
                backgroundRevision = readerBackground.revision,
                backgroundImageAlpha = readerBackgroundAlpha(state.styleConfig.bgAlpha),
                selectionColor = LegadoTheme.colorScheme.primary.copy(alpha = 0.28f),
                    selectionPreviewStyle = markingState.previewStyle,
                textAccentColor = Color(state.sheetConfig.textAccentColor),
                autoPageIndicatorColor = LegadoTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (displayedReaderPageWindow?.current?.isPlaceholder == false) {
                            Modifier.testTag("reader_content")
                        } else Modifier
                    )
                    .then(
                        if (useMenuHazeSource) {
                            Modifier.hazeSource(menuHazeState)
                        } else {
                            Modifier
                        }
                    )
                    .layerBackdrop(menuBackdrop),
                onPreviousPage = { controller.completeComposePageTurn(PageDirection.PREV) },
                onNextPage = { controller.completeComposePageTurn(PageDirection.NEXT) },
                    onPageBoundaryReached = controller::showComposePageBoundary,
                    // 放行条件读取"书中是否还有邻章"（旧 View hasNextChapter/hasPrevChapter），
                    // 而不是邻章当前是否已排版完成：两章交接期间排版批次可能还没落地。
                    hasNextChapter = controller::hasNextComposeChapter,
                    hasPreviousChapter = controller::hasPreviousComposeChapter,
                onToggleMenu = controller::showComposeActionMenu,
                onToggleBookmark = { viewModel.onIntent(ReadBookIntent.ToggleBookmark) },
                swipeToBookmarkEnabled = readPreferences.swipeToAddBookmark,
                hasBookmarkOnCurrentPage = controller::hasBookmarkOnComposePage,
                cachedImage = controller::cachedReaderImage,
                loadImage = controller::loadReaderImage,
                autoPageActive = state.isAutoPage,
                autoPagePaused = !isTopRoute || state.menuVisible || state.activeSheet != null ||
                    state.activeDialog != null || state.pendingBookmarkTarget != null ||
                    mixReadState.settingsVisible || mixReadState.word != null || mixReadState.reviewVisible,
                autoReadSpeedSeconds = readPreferences.autoReadSpeed,
                isEInkMode = isEInkMode,
                onAutoPageStop = controller::stopAutoPage,
                onShowSelectionMenu = controller::showComposeTextActionMenu,
                onDismissSelectionMenu = controller::dismissTextActionMenu,
                onElementClick = controller::onComposeReaderElementClick,
                onElementLongPress = controller::onComposeReaderElementLongPress,
                selectionEnabled = readPreferences.selectText,
                selectionHapticsEnabled = readPreferences.selectVibrator,
                tapActionGrid = ReaderTapActionGrid.fromLegacyValues(
                    readPreferences.clickActionTL,
                    readPreferences.clickActionTC,
                    readPreferences.clickActionTR,
                    readPreferences.clickActionML,
                    readPreferences.clickActionMC,
                    readPreferences.clickActionMR,
                    readPreferences.clickActionBL,
                    readPreferences.clickActionBC,
                    readPreferences.clickActionBR,
                ),
                onTapAction = controller::onComposeTapAction,
                onReaderInteraction = { mixReadLastInteraction = SystemClock.elapsedRealtime(); controller.screenOffTimerStart() },
                configuredTouchSlopPx = readPreferences.pageTouchSlop,
                noAnimationScrollPage = readPreferences.noAnimScrollPage,
                externalPageTurns = controller.composePageTurns,
                externalSelectionCancels = controller.composeSelectionCancels,
                    externalSelections = controller.composeSelections,
                    onVisibleBodyTextPositionProvider = controller::setComposeVisibleBodyTextPositionProvider,
                    onMixReadVisiblePagesProvider = { mixReadVisiblePages = it },
                )
                ReaderPerfTrace.marker("compose.canvas.end")
            }
            AnimatedVisibility(
                // 旧 View 把消息画成页（chrome 保留）；只有画布无从成页（还没有窗口/视口）
                // 或排版失败需要重试入口时，才退回外层浮层。
                visible = readerEntranceSettled && (
                        state.loadFailure != null || readerPaginationError != null ||
                            (state.msg != null && !hasReadablePage)
                        ),
                enter = fadeIn(animationSpec = tween(300)),
                exit = fadeOut(animationSpec = tween(300)),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val failure = state.loadFailure
                    if (failure != null || readerPaginationError != null) {
                        val retry = if (failure != null) {
                            { viewModel.onIntent(ReadBookIntent.RetryCurrentChapter) }
                        } else {
                            controller::retryComposeReaderPagination
                        }
                        ReaderLoadRecovery(
                            message = failure ?: stringResource(R.string.error_get_content),
                            onRetry = retry,
                            onOpenToc = { viewModel.onIntent(ReadBookIntent.OpenChapterList) },
                            onChangeSource = if (state.book != null && !state.isLocalBook) {
                                { viewModel.onIntent(ReadBookIntent.MenuChangeSource) }
                            } else null,
                        )
                    } else {
                        AppText(
                            text = state.msg.orEmpty(),
                            color = LegadoTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            // 触边界提示：对照旧 `PageDelegate` 的 Snackbar（LENGTH_SHORT），不再用 Toast，
            // 重复由控制器侧 1.5s 抑制窗口挡掉。
            SnackbarHost(
                hostState = readerSnackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        if (showImmersiveBattery && !state.menuVisible && hasReadablePage &&
            !mixReadState.settingsVisible && state.activeSheet !is ReadBookSheet.BookNavigation
        ) {
            ReaderBatteryIndicator(
                batteryLevel = viewModel.readerBatteryLevel,
                background = readerSurfaceColor,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = with(localDensity) { baseReaderContentPadding.top.toDp() } + 3.dp,
                        end = with(localDensity) { baseReaderContentPadding.right.toDp() } + 16.dp,
                    ),
            )
        }
        ReaderPerfTrace.marker("compose.chrome.begin")
        ReadBookColorTheme(
            styleConfig = state.styleConfig,
            preferences = readPreferences,
            isDarkTheme = isDarkTheme,
        ) {
            ReadBookMenuBar(
                state = state,
                preferences = readPreferences,
                eyeProtectionActive = eyeProtectionActive,
                onIntent = { intent ->
                    if (intent !is ReadBookIntent.SkipToPage ||
                        !controller.seekComposeChapterPage(intent.pageIndex)
                    ) {
                        viewModel.onIntent(intent)
                    }
                },
                onBrightnessPreview = host::previewBrightness,
                backdrop = menuBackdrop,
                hazeState = if (useMenuHazeSource) menuHazeState else null,
                seekState = viewModel.seekState,
                mixReadLevel = mixReadState.draft.level.takeIf { mixReadState.draft.enabled },
                onOpenMixRead = {
                    viewModel.onIntent(ReadBookIntent.HideMenu)
                    mixReadViewModel.onIntent(io.legado.app.feature.mixread.MixReadIntent.OpenSettings)
                },
            )
            ReadBookSearchBar(state = state, onIntent = viewModel::onIntent)
            if (isTopRoute) {
                io.legado.app.feature.mixread.MixReadOverlays(
                    mixReadState.copy(reviewAllowed = mixReadState.reviewAllowed &&
                        !state.menuVisible && state.activeSheet == null && !state.isShowingSearchResult),
                    mixReadViewModel::onIntent,
                )
            }
            ReadBookFloatingActionBar(
                state = state,
                onIntent = viewModel::onIntent,
                seekState = viewModel.seekState,
            )
            AnimatedVisibility(
                visible = state.translationStatus == TranslationChapterStatus.Thinking,
                enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.88f),
                exit = fadeOut(tween(140)) + scaleOut(tween(180), targetScale = 0.88f),
            ) {
                TranslationThinkingCapsule()
            }
            if (featureOverlaysInitialized) {
                // 正文内新做的悬浮窗（分配角色 / 分配表 / AI 分配 / 背景音乐 / 听书下载）用底栏
                // 同一份模糊与玻璃数据源；消费方是 CastSheetCard 里的 LocalCastSheetVisuals。
                CompositionLocalProvider(
                    LocalCastSheetVisuals provides CastSheetVisuals(
                        backdrop = menuBackdrop,
                        hazeState = menuHazeState.takeIf { useMenuHazeSource },
                    ),
                ) {
                    ReadBookOverlayRoute(
                        viewModel = viewModel,
                        state = state,
                        preferences = readPreferences,
                        onOpenTextSelectMenuConfig = {
                            viewModel.onIntent(ReadBookIntent.DismissSheet)
                            showSelectMenuConfigSheet = true
                        },
                        onPickBookmarkBadgeImage = { bookmarkBadgeImagePicker.launch("image/*") },
                        onResetBookmarkBadge = {
                            viewModel.onIntent(ReadBookIntent.ClearBookmarkBadgeImage)
                        },
                    )
                }
            }
            val bookNavigationSheet = state.activeSheet as? ReadBookSheet.BookNavigation
            ReaderPerfTrace.marker("compose.sheet.begin")
            ReaderBookSheetRoute(
                show = bookNavigationSheet != null,
                bookUrl = state.book?.bookUrl.orEmpty(),
                initialTab = bookNavigationSheet?.initialTab
                    ?: io.legado.app.ui.book.read.sheet.ReaderBookSheetTab.Information,
                onDismissRequest = { viewModel.onIntent(ReadBookIntent.DismissSheet) },
                onChapterClick = { index, chapterPos ->
                    viewModel.onIntent(ReadBookIntent.DismissSheet)
                    viewModel.onIntent(ReadBookIntent.OpenChapterResult(index, chapterPos))
                },
                onBookmarkNavigate = { bookmark ->
                    viewModel.onIntent(ReadBookIntent.NavigateToBookmark(bookmark))
                },
                onMarkingNavigate = { item ->
                    viewModel.onIntent(
                        ReadBookIntent.NavigateToMarking(
                            marking = item.raw,
                        )
                    )
                },
                onMarkingEdit = { markingId ->
                    viewModel.onIntent(ReadBookIntent.EditMarking(markingId))
                },
                onOpenFullBookInfo = {
                    state.book?.let { book ->
                        viewModel.onIntent(ReadBookIntent.DismissSheet)
                        onOpenBookInfo(book.name, book.author, book.bookUrl)
                    }
                },
                onOpenFullToc = { page ->
                    viewModel.onIntent(ReadBookIntent.DismissSheet)
                    state.book?.bookUrl?.let { onOpenToc(it, page) }
                },
                bookSource = state.bookSource,
                onOpenChapterUrl = { viewModel.onIntent(ReadBookIntent.OpenChapterUrl) },
                onToggleReadUrlInBrowser = {
                    viewModel.onIntent(ReadBookIntent.ToggleReadUrlInBrowser)
                },
                sourceActions = ReaderBookSourceActions(
                    onLogin = { viewModel.onIntent(ReadBookIntent.ShowLogin) },
                    onPay = { viewModel.onIntent(ReadBookIntent.PayAction) },
                    onEdit = { viewModel.onIntent(ReadBookIntent.OpenSourceEdit) },
                    onDisable = { viewModel.onIntent(ReadBookIntent.DisableSource) },
                ),
            )
            ReaderPerfTrace.marker("compose.sheet.end")
            ReaderPerfTrace.marker("compose.selection.begin")
            ReaderTextSelectionOverlay(
                controller = controller,
                viewModel = viewModel,
                expandTextMenu = readPreferences.expandTextMenu,
                showSelectMenuIcon = readPreferences.showSelectMenuIcon,
                lastMarkingStyle = readPreferences.lastMarkingStyle,
                onOpenManage = { showSelectMenuConfigSheet = true },
            )
            var configItems by remember { mutableStateOf<List<ActionMenuItem>>(emptyList()) }
            LaunchedEffect(showSelectMenuConfigSheet) {
                if (showSelectMenuConfigSheet) {
                    configItems = controller.getActionMenuItems()
                } else {
                    configItems = emptyList()
                }
            }
            ReaderPerfTrace.marker("compose.selection.end")
            TextSelectMenuConfigSheet(
                show = showSelectMenuConfigSheet,
                items = configItems,
                expandTextMenu = readPreferences.expandTextMenu,
                showSelectMenuIcon = readPreferences.showSelectMenuIcon,
                onExpandTextMenuChange = {
                    viewModel.onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.ExpandTextMenu(it)))
                },
                onShowSelectMenuIconChange = {
                    viewModel.onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.ShowSelectMenuIcon(it)))
                    controller.refreshActionMenuItems()
                },
                onDismissRequest = { showSelectMenuConfigSheet = false },
                onSaved = { items -> controller.saveMenuConfig(items) }
            )
        }
        ReaderPerfTrace.marker("compose.chrome.end")
    }
    ReaderPerfTrace.marker("compose.screen.end")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderLoadRecovery(
    message: String,
    onRetry: () -> Unit,
    onOpenToc: () -> Unit,
    onChangeSource: (() -> Unit)?,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppText(
            text = message,
            textAlign = TextAlign.Center,
            style = LegadoTheme.typography.bodyLarge,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MediumTonalButton(text = stringResource(R.string.retry), onClick = onRetry)
            MediumPlainButton(text = stringResource(R.string.view_toc), onClick = onOpenToc)
            if (onChangeSource != null) {
                MediumPlainButton(text = stringResource(R.string.change_origin), onClick = onChangeSource)
            }
        }
    }
}

/**
 * 采样系统栏与刘海的原始尺寸（px），供 [ReaderContentAvoidancePolicy] 做配置驱动避让。
 * 状态栏/导航栏走 getInsetsIgnoringVisibility——系统栏隐藏或显隐动画期间同样返回真实
 * 高度（对照 shutiao 的事件化采样），菜单开关不改变采样值；刘海取当前 dispatch 值。
 * GlobalLayout 采样 + data class 去重：稳态零重组，仅屏幕形状/配置变化写回。
 */
@Composable
private fun rememberReaderSystemBarInsets(): ReaderContentAvoidancePolicy.SystemBarInsets {
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    var barInsets by remember(configuration) {
        mutableStateOf(sampleReaderSystemBarInsets(view))
    }
    DisposableEffect(view, configuration) {
        val observer = ViewTreeObserver.OnGlobalLayoutListener {
            barInsets = sampleReaderSystemBarInsets(view)
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(observer)
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(observer) }
    }
    return barInsets
}

private fun sampleReaderSystemBarInsets(
    view: View,
): ReaderContentAvoidancePolicy.SystemBarInsets {
    val rootInsets = ViewCompat.getRootWindowInsets(view)
    val cutout = rootInsets?.getInsets(WindowInsetsCompat.Type.displayCutout())
    return ReaderContentAvoidancePolicy.SystemBarInsets(
        statusBarTopPx = rootInsets
            ?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars())?.top ?: 0,
        navigationBarBottomPx = rootInsets
            ?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0,
        cutoutLeftPx = cutout?.left ?: 0,
        cutoutTopPx = cutout?.top ?: 0,
        cutoutRightPx = cutout?.right ?: 0,
        cutoutBottomPx = cutout?.bottom ?: 0,
    )
}

@Composable
private fun ReaderTextSelectionOverlay(
    controller: ReadBookController,
    viewModel: ReadBookViewModel,
    expandTextMenu: Boolean,
    showSelectMenuIcon: Boolean,
    lastMarkingStyle: String,
    onOpenManage: () -> Unit,
) {
    val textMenuState by controller.textMenuState.collectAsStateWithLifecycle()
    val markingState by viewModel.markingState.collectAsStateWithLifecycle()
    val currentMenuState = textMenuState
    if (markingState.inlineMode && currentMenuState != null) {
        MarkingSelectionMenu(
            menuState = currentMenuState,
            state = markingState,
            lastMarkingStyle = lastMarkingStyle,
            onDismiss = controller::onMenuActionFinally,
            onApply = { style, note ->
                viewModel.onIntent(ReadBookIntent.ApplyQuickMarking(style, note))
            },
            onDelete = {
                viewModel.onIntent(ReadBookIntent.DeleteMarking)
                controller.onMenuActionFinally()
            },
        )
    } else {
        TextActionSelectionMenu(
            menuState = textMenuState,
            expandTextMenu = expandTextMenu,
            showSelectMenuIcon = showSelectMenuIcon,
            onDismiss = controller::dismissTextActionMenu,
            onItemClick = controller::onTextMenuItemClick,
            onOpenQuickMarking = controller::openQuickMarking,
            onOpenManage = {
                controller.dismissTextActionMenu()
                onOpenManage()
            },
        )
    }
}


@Composable
private fun AutoSuggestDayNightObserver(
    viewModel: ReadBookViewModel,
    autoSuggestDayNight: Boolean,
    lifecycleOwner: LifecycleOwner = LocalLifecycleOwner.current,
) {
    val context = LocalContext.current
    LaunchedEffect(autoSuggestDayNight) {
        if (!autoSuggestDayNight) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val lightSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)
            if (sensorManager != null && lightSensor != null) {
                while (isActive) {
                    if (!viewModel.isDayNightSwitchCoolingDown()) {
                        val finalLux = AtomicReference<Float?>(null)
                        val listener = object : SensorEventListener {
                            override fun onSensorChanged(event: SensorEvent?) {
                                event?.values?.firstOrNull()?.let { lux ->
                                    finalLux.set(lux)
                                }
                            }

                            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                        }
                        try {
                            sensorManager.registerListener(
                                listener,
                                lightSensor,
                                SensorManager.SENSOR_DELAY_NORMAL
                            )
                            delay(1.seconds)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            AppLog.put("lightSensor收集异常", e)
                        } finally {
                            sensorManager.unregisterListener(listener)
                        }

                        finalLux.get()?.let { lux ->
                            viewModel.onIntent(ReadBookIntent.CheckSwitchDayNight(lux))
                        }

                    }

                    delay(15.minutes)
                }
            }
        }
    }
}
