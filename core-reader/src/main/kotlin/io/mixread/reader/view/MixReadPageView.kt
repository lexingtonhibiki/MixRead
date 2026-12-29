package io.mixread.reader.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import io.mixread.reader.eyecare.EyeCareColorTemp
import io.mixread.reader.eyecare.EyeCareViewEffect
import io.mixread.reader.layout.MixReadPage
import io.mixread.reader.layout.MixReadRun
import io.mixread.reader.layout.MixReadTokenBox
import io.mixread.reader.layout.MixReadTokenRef
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 120Hz native hardware-accelerated reader canvas inspired by clean-room View-based reader design.
 *
 * Performance & fidelity invariants:
 * - Strictly zero object allocation on the `onDraw` hot path (all Paint / FontMetrics / RectF /
 *   Path / Matrix / GradientDrawable / curl frame buffers and flat-slot cache lookups are reused).
 * - Per-page [android.graphics.RenderNode] (API 29+) or reusable [android.graphics.Bitmap]
 *   (API 26-28) caching, automatically invalidated on any theme/font/night/hint/viewport change.
 * - 4 smooth page-turn physics: [PageTurnMode.COVER], [PageTurnMode.SLIDE], [PageTurnMode.CURL],
 *   and continuous cross-chapter [PageTurnMode.SCROLL].
 * - Draws strictly centered English tokens, luminance-aware superscript hints, and descender-safe
 *   underlines straight from `io.mixread.reader.layout`'s exact coordinates (no double alpha).
 * - Zero-overhead color-temperature eye-care via [EyeCareViewEffect] (OLED `#000000` preserved).
 * - 3-column tap zones (left prev / center menu / right next) with priority token tap hit-testing
 *   so tapping an English word never accidentally flips the page, plus long-press token selection.
 */
class MixReadPageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    // --- Callbacks ---
    var onTokenTapped: ((MixReadTokenRef) -> Unit)? = null
    var onTokenLongPressed: ((MixReadTokenRef) -> Unit)? = null
    var onMenuZoneTapped: (() -> Unit)? = null
    var onPageTurnRequested: ((TurnDirection) -> Unit)? = null
    var onVerticalSwipeUp: (() -> Unit)? = null
    var onVerticalSwipeDown: (() -> Unit)? = null
    var verticalSwipeUpMode: VerticalGestureMode = VerticalGestureMode.PAGE_NEXT
    var verticalSwipeDownMode: VerticalGestureMode = VerticalGestureMode.BOOKMARK_TOGGLE
    var leftHandMode: Boolean = false

    /** Allow dragging/tapping across chapter boundaries even before adjacent chapter pages finish loading. */
    var hasPreviousChapterPage: Boolean = false
    var hasNextChapterPage: Boolean = false

    // --- Page & style state ---
    private var pageTurnMode: PageTurnMode = PageTurnMode.COVER
    private var style: MixReadPageStyle = MixReadPageStyle.lightPaper()
    private var styleHash: Int = style.computeCacheHash()
    private var headerFooterHash: Int = 0

    private var previousPage: MixReadPage? = null
    private var currentPage: MixReadPage? = null
    private var nextPage: MixReadPage? = null
    private var chapterKey: String = ""
    private var contentRevision: Long = 0L

    private var chromeChapterTitle: String = ""
    private var chromeTruncatedTitle: String = ""
    private var chromeTruncatedMaxWidth: Float = -1f
    private var chromeProgressText: String = "0.0%"
    private var chromePageText: String = ""
    private var chromeBatteryPercent: Int = 100
    private var chromeClockText: String = ""
    private var chromeBookmarked: Boolean = false

    private var selectedTokenId: String? = null
    private var selectedOriginalStart: Int = -1
    private var selectedChapterIndex: Int = -1

    private var lastAppliedEyeCareKelvin: Int = UNSET_EYE_CARE_KELVIN

    // --- Helpers & caches ---
    private val backgroundRenderer = PageBackgroundRenderer(context)
    private val pageRenderCache = PageRenderCache(maxEntries = 6)
    private val scroller = OverScroller(context)

    private val density: Float = resources.displayMetrics.density
    private val touchSlop: Int = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeoutMs: Long = ViewConfiguration.getLongPressTimeout().toLong()
    private val minFlingVelocityPx: Float = PageTurnCommitPolicy.FLING_VELOCITY_DP_PER_SEC * density
    private val reverseCancelVelocityPx: Float = PageTurnCommitPolicy.REVERSE_CANCEL_VELOCITY_DP_PER_SEC * density
    private val verticalSwipeMinDistancePx: Float = PageTurnCommitPolicy.VERTICAL_SWIPE_MIN_DISTANCE_DP * density
    private val verticalSwipeFlingVelocityPx: Float = PageTurnCommitPolicy.VERTICAL_SWIPE_FLING_VELOCITY_DP_PER_SEC * density
    private val bookmarkPullThresholdPx: Float = VerticalGesturePhysics.BOOKMARK_PULL_THRESHOLD_DP * density
    private val bookmarkMaxPullPx: Float = VerticalGesturePhysics.BOOKMARK_MAX_PULL_DP * density
    private val menuMaxPullPx: Float = VerticalGesturePhysics.MENU_MAX_PULL_DP * density
    private val boundaryMaxPullPx: Float = VerticalGesturePhysics.BOUNDARY_MAX_PULL_DP * density
    private val coverShadowWidthPx: Float = CoverShadowPolicy.SHADOW_WIDTH_DP * density
    private val verticalShadowHeightPx: Float = 18f * density
    private val tokenTouchSlopPx: Float = 4f * density
    private val selectionCornerRadiusPx: Float = 4f * density

    // --- Pre-allocated draw objects (strictly zero allocation in onDraw) ---
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val tokenPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val underlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val chromePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val batteryPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dimPaint = Paint()
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val curlBackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bookmarkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val verticalTroughPaint = Paint()
    private val verticalHintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }
    private val bookmarkRibbonPath = Path()
    private val chromeFontMetrics = Paint.FontMetrics()
    private val verticalHintFontMetrics = Paint.FontMetrics()
    private val tempRectF = RectF()
    private val batteryBodyRect = RectF()
    private val batteryFillRect = RectF()
    private val batteryCapRect = RectF()

    // Curl geometry buffers (zero GC)
    private val curlFrame = MutablePageCurlFrame()
    private val curlPath = Path()
    private val curlBackPath = Path()
    private val curlMatrix = Matrix()
    private val curlMatrixValues = FloatArray(9)

    // Pre-allocated soft shadows (only bounds & alpha mutate during onDraw)
    private val coverShadowDrawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(CoverShadowPolicy.SHADOW_COLOR_ARGB, 0x00111111),
    )
    private val curlBackShadowDrawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(CurlVisualPolicy.BACK_SHADOW_DARK_ARGB, 0x00111111),
    )
    private val curlFrontShadowDrawable = GradientDrawable(
        GradientDrawable.Orientation.RIGHT_LEFT,
        intArrayOf(CurlVisualPolicy.FRONT_SHADOW_DARK_ARGB, 0x00111111),
    )
    private val curlFoldShadowDrawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(0x00333333, CurlVisualPolicy.FOLD_SHADOW_DARK_ARGB, 0x00333333),
    )
    private val verticalBottomShadowDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x2A111111, 0x00111111),
    )
    private val verticalTopShadowDrawable = GradientDrawable(
        GradientDrawable.Orientation.BOTTOM_TOP,
        intArrayOf(0x2A111111, 0x00111111),
    )

    // Reusable record callback capturing primitive state (zero lambda allocation in onDraw)
    private var recordingPage: MixReadPage? = null
    private var recordingIncludeBackground: Boolean = true
    private var recordingIncludeChrome: Boolean = true
    private val pageRecordLambda: (Canvas) -> Unit = { canvas ->
        val page = recordingPage
        if (page != null) {
            recordPageContent(canvas, page, recordingIncludeBackground, recordingIncludeChrome)
        }
    }

    // --- Interactive turn / scroll state ---
    private var velocityTracker: VelocityTracker? = null
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastTouchY: Float = 0f
    private var isDragging: Boolean = false
    private var isVerticalSwipe: Boolean = false
    private var longPressTriggered: Boolean = false
    private var dragOriginDeltaX: Float = 0f

    private var activeTurnDirection: TurnDirection? = null
    private var turnOffsetPx: Float = 0f
    private var scrollOffsetY: Float = 0f

    // Qidian-style vertical gesture physical state (zero allocation)
    private var activeVerticalDir: VerticalSwipeDirection? = null
    private var activeVerticalMode: VerticalGestureMode = VerticalGestureMode.NONE
    private var verticalOffsetPx: Float = 0f
    private var verticalThresholdCrossed: Boolean = false
    private var verticalAnimating: Boolean = false
    private var verticalAnimStartTimeMs: Long = 0L
    private var verticalAnimDurationMs: Int = 0
    private var verticalAnimStartOffset: Float = 0f
    private var verticalAnimTargetOffset: Float = 0f
    private var verticalAnimCommitTurnDir: TurnDirection? = null
    private var verticalAnimCommitCallback: VerticalSwipeDirection? = null

    // Curl drag tracking
    private var curlLockedCornerX: Float = 0f
    private var curlLockedCornerY: Float = 0f
    private var curlTouchX: Float = 0f
    private var curlTouchY: Float = 0f
    private var curlActive: Boolean = false

    // Monotonic VSync-paced settle animation state (zero ValueAnimator allocation)
    private var animating: Boolean = false
    private var animStartTimeMs: Long = 0L
    private var animDurationMs: Int = 0
    private var animStartOffset: Float = 0f
    private var animTargetOffset: Float = 0f
    private var animStartCurlY: Float = 0f
    private var animTargetCurlY: Float = 0f
    private var animCommit: Boolean = false
    private var scrollFlingActive: Boolean = false
    private var lastScrollFlingY: Int = 0

    private val longPressRunnable = Runnable {
        if (!isDragging && !animating && !longPressTriggered) {
            val hit = hitTestToken(downX, downY)
            if (hit != null) {
                longPressTriggered = true
                setSelectedToken(hit)
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onTokenLongPressed?.invoke(hit)
            }
        }
    }

    private val frameTickRunnable = Runnable {
        onAnimationTick()
    }

    init {
        isFocusable = true
        isClickable = true
        setWillNotDraw(false)
        // Enforce hardware layer pipeline where RenderNode & RenderEffect excel.
        setLayerType(LAYER_TYPE_NONE, null)
        applyStylePaints()
    }

    // --- Public API ---

    fun getPageTurnMode(): PageTurnMode = pageTurnMode

    fun setPageTurnMode(mode: PageTurnMode) {
        if (pageTurnMode == mode) return
        cancelAllAnimations()
        pageTurnMode = mode
        activeTurnDirection = null
        turnOffsetPx = 0f
        scrollOffsetY = 0f
        curlActive = false
        pageRenderCache.clear()
        invalidate()
    }

    fun getStyle(): MixReadPageStyle = style

    fun setStyle(newStyle: MixReadPageStyle) {
        val nextHash = newStyle.computeCacheHash()
        if (nextHash == styleHash && newStyle.selectionHighlightArgb == style.selectionHighlightArgb) return
        style = newStyle
        styleHash = nextHash
        applyStylePaints()
        if (width > 0 && height > 0) {
            backgroundRenderer.prepare(
                assetPath = if (style.hasAssetBackground) style.backgroundAsset else null,
                targetWidth = width,
                targetHeight = height,
            )
        }
        pageRenderCache.ensureEpoch(styleHash xor headerFooterHash, width, height, contentRevision)
        invalidate()
    }

    fun setPageWindow(
        previous: MixReadPage?,
        current: MixReadPage?,
        next: MixReadPage?,
        chapterKey: String = "",
        contentRevision: Long = this.contentRevision,
    ) {
        this.previousPage = previous
        this.currentPage = current
        this.nextPage = next
        this.chapterKey = chapterKey
        this.contentRevision = contentRevision
        pageRenderCache.ensureEpoch(styleHash xor headerFooterHash, width, height, contentRevision)
        if (!isDragging && !animating && !scrollFlingActive) {
            turnOffsetPx = 0f
            activeTurnDirection = null
            curlActive = false
        }
        invalidate()
    }

    fun setHeaderFooter(
        chapterTitle: String,
        progressPercent: Float,
        batteryPercent: Int,
        clockText: String,
        pageText: String = "",
        isBookmarked: Boolean = false,
    ) {
        val clampedBattery = batteryPercent.coerceIn(0, 100)
        val clampedProgress = if (progressPercent.isFinite()) progressPercent.coerceIn(0f, 100f) else 0f
        val formattedProgress = String.format(Locale.ROOT, "%.1f%%", clampedProgress)
        val nextHash = computeChromeHash(
            chapterTitle = chapterTitle,
            formattedProgress = formattedProgress,
            pageText = pageText,
            batteryPercent = clampedBattery,
            clockText = clockText,
            isBookmarked = isBookmarked,
        )
        if (nextHash == headerFooterHash) return
        if (chromeChapterTitle != chapterTitle) {
            chromeChapterTitle = chapterTitle
            chromeTruncatedMaxWidth = -1f
        }
        chromeProgressText = formattedProgress
        chromePageText = pageText
        chromeBatteryPercent = clampedBattery
        chromeClockText = clockText
        chromeBookmarked = isBookmarked
        headerFooterHash = nextHash
        invalidate()
    }

    fun setSelectedToken(tokenRef: MixReadTokenRef?) {
        val newId = tokenRef?.tokenId
        val newStart = tokenRef?.originalStart ?: -1
        val newChapter = tokenRef?.chapterIndex ?: -1
        if (selectedTokenId == newId &&
            selectedOriginalStart == newStart &&
            selectedChapterIndex == newChapter
        ) {
            return
        }
        selectedTokenId = newId
        selectedOriginalStart = newStart
        selectedChapterIndex = newChapter
        invalidate()
    }

    fun setEyeCare(enabled: Boolean, kelvin: Int) {
        val effective = EyeCareColorTemp.resolveEffectiveKelvinFromKelvin(enabled, kelvin)
        EyeCareViewEffect.updatePersistedKelvin(enabled, kelvin)
        applyEyeCareKelvin(effective)
    }

    fun applyEyeCareKelvin(effectiveKelvin: Int?) {
        val normalized = effectiveKelvin?.let(EyeCareColorTemp::clampKelvin)
            ?.takeUnless(EyeCareColorTemp::isIdentityKelvin)
        val key = normalized ?: 0
        if (key == lastAppliedEyeCareKelvin) return
        lastAppliedEyeCareKelvin = key
        EyeCareViewEffect.apply(this, normalized)
    }

    /** Programmatic / volume-key page turn; immediately finishes any in-flight turn so presses never drop. */
    fun turnNext() {
        performProgrammaticTurn(TurnDirection.NEXT)
    }

    /** Programmatic / volume-key page turn; immediately finishes any in-flight turn so presses never drop. */
    fun turnPrevious() {
        performProgrammaticTurn(TurnDirection.PREVIOUS)
    }

    fun clearCaches() {
        pageRenderCache.clear()
        invalidate()
    }

    fun release() {
        cancelAllAnimations()
        removeCallbacks(longPressRunnable)
        recycleVelocityTracker()
        pageRenderCache.clear()
        backgroundRenderer.release()
        EyeCareViewEffect.clear(this)
        lastAppliedEyeCareKelvin = UNSET_EYE_CARE_KELVIN
    }

    // --- Lifecycle ---

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            backgroundRenderer.prepare(
                assetPath = if (style.hasAssetBackground) style.backgroundAsset else null,
                targetWidth = w,
                targetHeight = h,
            )
            pageRenderCache.ensureEpoch(styleHash xor headerFooterHash, w, h, contentRevision)
        }
    }

    override fun onDetachedFromWindow() {
        cancelAllAnimations()
        removeCallbacks(longPressRunnable)
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    // --- Drawing (strictly zero object allocation) ---

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val wf = w.toFloat()
        val hf = h.toFloat()
        val mode = pageTurnMode

        // Keep Scroll background seamless across page boundaries.
        if (mode == PageTurnMode.SCROLL) {
            drawScrollMode(canvas, w, h, wf, hf)
            return
        }

        val current = currentPage
        if (current == null) {
            drawBackground(canvas, wf, hf)
            if (style.showHeader || style.showFooter) {
                drawChrome(canvas, wf, hf)
            }
            return
        }

        // Check active Qidian-style vertical gesture feedback (bookmark pull, menu bounce, or vertical page turn).
        if (abs(verticalOffsetPx) >= 0.5f || verticalAnimating) {
            drawVerticalGestureMode(canvas, current, w, h, wf, hf)
            return
        }

        val dir = activeTurnDirection
        if (dir == null || (mode != PageTurnMode.CURL && abs(turnOffsetPx) < 0.5f) ||
            (mode == PageTurnMode.CURL && !curlActive)
        ) {
            drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
            drawSelectedTokenOverlay(canvas, current, 0f, 0f)
            return
        }

        when (mode) {
            PageTurnMode.COVER -> drawCoverMode(canvas, dir, current, w, h, wf, hf)
            PageTurnMode.SLIDE -> drawSlideMode(canvas, dir, current, w, h, wf, hf)
            PageTurnMode.CURL -> drawCurlMode(canvas, dir, current, w, h, wf, hf)
            PageTurnMode.SCROLL -> Unit
        }
    }

    private fun drawCoverMode(
        canvas: Canvas,
        direction: TurnDirection,
        current: MixReadPage,
        w: Int,
        h: Int,
        wf: Float,
        hf: Float,
    ) {
        val progress = (abs(turnOffsetPx) / wf).coerceIn(0f, 1f)
        val dimAlpha = CoverShadowPolicy.underPageDimAlpha(progress)
        val shadowAlpha = (255f * CoverShadowPolicy.shadowAlphaScale(progress)).roundToInt().coerceIn(0, 255)

        if (direction == TurnDirection.NEXT) {
            val incoming = nextPage
            // Draw incoming page underneath.
            if (incoming != null) {
                drawFullPageSurface(canvas, incoming, w, h, includeBg = true, includeChrome = true)
            } else {
                drawBackground(canvas, wf, hf)
            }
            if (dimAlpha > 0.001f) {
                dimPaint.color = ((dimAlpha * 255f).roundToInt().coerceIn(0, 255) shl 24)
                canvas.drawRect(0f, 0f, wf, hf, dimPaint)
            }
            // Translate current page on top.
            canvas.save()
            canvas.translate(turnOffsetPx, 0f)
            drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
            drawSelectedTokenOverlay(canvas, current, 0f, 0f)
            canvas.restore()

            val shadowLeft = CoverShadowPolicy.edgePx(TurnDirection.NEXT, turnOffsetPx, wf).roundToInt()
            if (shadowAlpha > 0 && shadowLeft < w) {
                coverShadowDrawable.alpha = shadowAlpha
                coverShadowDrawable.setBounds(shadowLeft, 0, (shadowLeft + coverShadowWidthPx).roundToInt(), h)
                coverShadowDrawable.draw(canvas)
            }
        } else {
            val incoming = previousPage
            // Draw current page underneath.
            drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
            drawSelectedTokenOverlay(canvas, current, 0f, 0f)
            if (dimAlpha > 0.001f) {
                dimPaint.color = ((dimAlpha * 255f).roundToInt().coerceIn(0, 255) shl 24)
                canvas.drawRect(0f, 0f, wf, hf, dimPaint)
            }
            // Slide previous page over current from the left edge.
            if (incoming != null) {
                canvas.save()
                canvas.translate(-wf + turnOffsetPx, 0f)
                drawFullPageSurface(canvas, incoming, w, h, includeBg = true, includeChrome = true)
                canvas.restore()
            }
            val shadowLeft = CoverShadowPolicy.edgePx(TurnDirection.PREVIOUS, turnOffsetPx, wf).roundToInt()
            if (shadowAlpha > 0 && shadowLeft < w) {
                coverShadowDrawable.alpha = shadowAlpha
                coverShadowDrawable.setBounds(shadowLeft, 0, (shadowLeft + coverShadowWidthPx).roundToInt(), h)
                coverShadowDrawable.draw(canvas)
            }
        }
    }

    private fun drawSlideMode(
        canvas: Canvas,
        direction: TurnDirection,
        current: MixReadPage,
        w: Int,
        h: Int,
        wf: Float,
        hf: Float,
    ) {
        if (direction == TurnDirection.NEXT) {
            val incoming = nextPage
            if (incoming != null) {
                canvas.save()
                canvas.translate(wf + turnOffsetPx, 0f)
                drawFullPageSurface(canvas, incoming, w, h, includeBg = true, includeChrome = true)
                canvas.restore()
            } else {
                drawBackground(canvas, wf, hf)
            }
            canvas.save()
            canvas.translate(turnOffsetPx, 0f)
            drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
            drawSelectedTokenOverlay(canvas, current, 0f, 0f)
            canvas.restore()
        } else {
            val incoming = previousPage
            if (incoming != null) {
                canvas.save()
                canvas.translate(-wf + turnOffsetPx, 0f)
                drawFullPageSurface(canvas, incoming, w, h, includeBg = true, includeChrome = true)
                canvas.restore()
            } else {
                drawBackground(canvas, wf, hf)
            }
            canvas.save()
            canvas.translate(turnOffsetPx, 0f)
            drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
            drawSelectedTokenOverlay(canvas, current, 0f, 0f)
            canvas.restore()
        }
    }

    private fun drawCurlMode(
        canvas: Canvas,
        direction: TurnDirection,
        current: MixReadPage,
        w: Int,
        h: Int,
        wf: Float,
        hf: Float,
    ) {
        val valid = PageCurlGeometry.calculateInto(
            width = wf,
            height = hf,
            inputX = curlTouchX,
            inputY = curlTouchY,
            lockedCornerX = curlLockedCornerX,
            lockedCornerY = curlLockedCornerY,
            out = curlFrame,
        )
        if (!valid) {
            drawCoverMode(canvas, direction, current, w, h, wf, hf)
            return
        }

        val topPage: MixReadPage
        val bottomPage: MixReadPage?
        if (direction == TurnDirection.NEXT) {
            topPage = current
            bottomPage = nextPage
        } else {
            val prev = previousPage
            if (prev == null) {
                drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
                drawSelectedTokenOverlay(canvas, current, 0f, 0f)
                return
            }
            topPage = prev
            bottomPage = current
        }

        // Build closed curl flap polygon (matching R15 Bezier contour).
        curlPath.rewind()
        curlPath.moveTo(curlFrame.start1X, curlFrame.start1Y)
        curlPath.quadTo(curlFrame.control1X, curlFrame.control1Y, curlFrame.end1X, curlFrame.end1Y)
        curlPath.lineTo(curlFrame.touchX, curlFrame.touchY)
        curlPath.lineTo(curlFrame.end2X, curlFrame.end2Y)
        curlPath.quadTo(curlFrame.control2X, curlFrame.control2Y, curlFrame.start2X, curlFrame.start2Y)
        curlPath.lineTo(curlFrame.cornerX, curlFrame.cornerY)
        curlPath.close()

        // Inner crease region for back-of-page reflection.
        curlBackPath.rewind()
        curlBackPath.moveTo(curlFrame.vertex1X, curlFrame.vertex1Y)
        curlBackPath.lineTo(curlFrame.vertex2X, curlFrame.vertex2Y)
        curlBackPath.lineTo(curlFrame.end2X, curlFrame.end2Y)
        curlBackPath.lineTo(curlFrame.touchX, curlFrame.touchY)
        curlBackPath.lineTo(curlFrame.end1X, curlFrame.end1Y)
        curlBackPath.close()

        // 1. Draw the revealed underneath page clipped to the curl flap.
        val isRightCorner = curlFrame.cornerX >= wf * 0.5f
        if (bottomPage != null) {
            canvas.save()
            canvas.clipPath(curlPath)
            drawFullPageSurface(canvas, bottomPage, w, h, includeBg = true, includeChrome = true)
            // Cast soft back shadow from the crease outward across the revealed page.
            val diag = hypot(wf.toDouble(), hf.toDouble()).toFloat()
            val shadowSpan = (curlFrame.touchToCornerDistance * 0.25f).coerceIn(12f * density, 52f * density)
            canvas.rotate(curlFrame.degrees, curlFrame.control1X, curlFrame.control1Y)
            if (!isRightCorner) {
                canvas.scale(-1f, 1f, curlFrame.control1X, 0f)
            }
            curlBackShadowDrawable.setBounds(
                curlFrame.control1X.roundToInt(),
                (-diag).roundToInt(),
                (curlFrame.control1X + shadowSpan).roundToInt(),
                diag.roundToInt(),
            )
            curlBackShadowDrawable.draw(canvas)
            canvas.restore()
        } else {
            canvas.save()
            canvas.clipPath(curlPath)
            drawBackground(canvas, wf, hf)
            canvas.restore()
        }

        // 2. Draw the uncurled portion of topPage outside curlPath.
        canvas.save()
        canvas.clipOutPathCompat(curlPath)
        drawFullPageSurface(canvas, topPage, w, h, includeBg = true, includeChrome = true)
        drawSelectedTokenOverlay(canvas, topPage, 0f, 0f)
        // Subtle shadow hugging the outer crease fading away across the uncurled face.
        val creaseSpan = (curlFrame.touchToCornerDistance * 0.14f).coerceIn(8f * density, 32f * density)
        canvas.rotate(curlFrame.degrees, curlFrame.control1X, curlFrame.control1Y)
        if (!isRightCorner) {
            canvas.scale(-1f, 1f, curlFrame.control1X, 0f)
        }
        curlFrontShadowDrawable.setBounds(
            (curlFrame.control1X - creaseSpan).roundToInt(),
            (-hf).roundToInt(),
            curlFrame.control1X.roundToInt(),
            (hf * 2f).roundToInt(),
        )
        curlFrontShadowDrawable.draw(canvas)
        canvas.restore()

        // 3. Draw mirrored back face of the curling flap (pure GPU matrix, zero pixel readback).
        canvas.save()
        canvas.clipPath(curlBackPath)
        curlBackPaint.color = style.effectiveCurlBackColorArgb
        canvas.drawRect(0f, 0f, wf, hf, curlBackPaint)
        canvas.save()
        curlFrame.writeMirrorMatrixValues(curlMatrixValues)
        curlMatrix.setValues(curlMatrixValues)
        canvas.concat(curlMatrix)
        canvas.saveLayerAlpha(0f, 0f, wf, hf, BACK_PAGE_MIRROR_ALPHA)
        drawFullPageSurface(canvas, topPage, w, h, includeBg = false, includeChrome = true)
        canvas.restore()
        canvas.restore()
        // Fold ridge shadow across the turning flap.
        val foldSpan = (18f * density).roundToInt()
        canvas.rotate(curlFrame.degrees, curlFrame.control1X, curlFrame.control1Y)
        val foldCenter = curlFrame.control1X.roundToInt()
        curlFoldShadowDrawable.setBounds(foldCenter - foldSpan, (-hf).roundToInt(), foldCenter + foldSpan, (hf * 2f).roundToInt())
        curlFoldShadowDrawable.draw(canvas)
        canvas.restore()
    }

    private fun drawScrollMode(
        canvas: Canvas,
        w: Int,
        h: Int,
        wf: Float,
        hf: Float,
    ) {
        drawBackground(canvas, wf, hf)

        val current = currentPage
        val clipTop = if (style.showHeader) (style.headerPaddingTopPx + style.chromeTextSizePx * 1.4f).coerceAtLeast(0f) else 0f
        val clipBottom = if (style.showFooter) (hf - style.footerPaddingBottomPx - style.chromeTextSizePx * 1.4f).coerceAtLeast(clipTop + 1f) else hf

        canvas.save()
        canvas.clipRect(0f, clipTop, wf, clipBottom)
        if (current != null) {
            val prev = previousPage
            if (prev != null && scrollOffsetY > 0f) {
                val py = scrollOffsetY - hf
                canvas.save()
                canvas.translate(0f, py)
                drawFullPageSurface(canvas, prev, w, h, includeBg = false, includeChrome = false)
                drawSelectedTokenOverlay(canvas, prev, 0f, 0f)
                canvas.restore()
            }

            canvas.save()
            canvas.translate(0f, scrollOffsetY)
            drawFullPageSurface(canvas, current, w, h, includeBg = false, includeChrome = false)
            drawSelectedTokenOverlay(canvas, current, 0f, 0f)
            canvas.restore()

            val next = nextPage
            if (next != null && scrollOffsetY < 0f) {
                val ny = scrollOffsetY + hf
                canvas.save()
                canvas.translate(0f, ny)
                drawFullPageSurface(canvas, next, w, h, includeBg = false, includeChrome = false)
                drawSelectedTokenOverlay(canvas, next, 0f, 0f)
                canvas.restore()
            }
        }
        canvas.restore()

        if (style.showHeader || style.showFooter) {
            drawChrome(canvas, wf, hf)
        }
    }

    private fun drawFullPageSurface(
        canvas: Canvas,
        page: MixReadPage,
        w: Int,
        h: Int,
        includeBg: Boolean,
        includeChrome: Boolean,
    ) {
        val chromeFlag = if (includeChrome) headerFooterHash else 0
        val bgFlag = if (includeBg) 0x5A5A5A else 0
        val compositeStyleHash = styleHash xor chromeFlag xor bgFlag
        recordingPage = page
        recordingIncludeBackground = includeBg
        recordingIncludeChrome = includeChrome
        val drawn = pageRenderCache.drawPage(
            targetCanvas = canvas,
            chapterKey = chapterKey,
            chapterIndex = page.chapterIndex,
            pageIndex = page.pageIndexInChapter,
            contentRevision = contentRevision,
            styleHash = compositeStyleHash,
            widthPx = w,
            heightPx = h,
            recordPage = pageRecordLambda,
        )
        recordingPage = null
        if (!drawn) {
            recordPageContent(canvas, page, includeBg, includeChrome)
        }
    }

    private fun recordPageContent(
        canvas: Canvas,
        page: MixReadPage,
        includeBackground: Boolean,
        includeChrome: Boolean,
    ) {
        val wf = width.toFloat()
        val hf = height.toFloat()
        if (includeBackground) {
            drawBackground(canvas, wf, hf)
        }

        val lines = page.lines
        for (i in lines.indices) {
            val line = lines[i]
            val runs = line.runs
            for (j in runs.indices) {
                when (val run = runs[j]) {
                    is MixReadRun.TextRun -> drawTextRun(canvas, run)
                    is MixReadRun.TokenRun -> drawTokenRun(canvas, run.token)
                }
            }
        }

        if (includeChrome && (style.showHeader || style.showFooter)) {
            drawChrome(canvas, wf, hf)
        }
    }

    private fun drawBackground(canvas: Canvas, wf: Float, hf: Float) {
        backgroundRenderer.draw(
            canvas = canvas,
            width = wf,
            height = hf,
            backgroundColorArgb = style.effectiveBackgroundColorArgb,
            isOledBlack = style.isOledBlack,
            hasAssetBackground = style.hasAssetBackground,
        )
    }

    private fun drawTextRun(canvas: Canvas, run: MixReadRun.TextRun) {
        val text = run.text
        if (text.isEmpty()) return
        val size = run.textSizePx
        bodyPaint.textSize = size
        bodyPaint.color = run.colorArgb
        bodyPaint.isFakeBoldText = run.isBold
        if (run.letterSpacingPx > 0f && size > 0f) {
            bodyPaint.letterSpacing = run.letterSpacingPx / size
            // Compensate Android Minikin's centered half-spacing before glyph 0.
            canvas.drawText(text, run.x - run.letterSpacingPx * 0.5f, run.baselinePx, bodyPaint)
        } else {
            bodyPaint.letterSpacing = 0f
            canvas.drawText(text, run.x, run.baselinePx, bodyPaint)
        }
    }

    private fun drawTokenRun(canvas: Canvas, token: MixReadTokenBox) {
        // 1. Token target (English/foreign) word centered strictly on bodyCenterX.
        tokenPaint.textSize = token.tokenTextSizePx
        tokenPaint.textSkewX = token.tokenTextSkewX
        tokenPaint.color = style.textColorArgb
        canvas.drawText(token.displayText, token.bodyDrawX, token.baselinePx, tokenPaint)

        // 2. Descender-safe underline (token.underlineColorArgb already encodes direct WCAG alpha).
        if (token.showUnderline && token.underlineAlpha > 0f) {
            underlinePaint.color = token.underlineColorArgb
            underlinePaint.strokeWidth = token.underlineStrokeWidthPx.coerceAtLeast(1f)
            canvas.drawLine(
                token.underlineStartX,
                token.underlineY,
                token.underlineEndX,
                token.underlineY,
                underlinePaint,
            )
        }

        // 3. Luminance-aware superscript hint (token.hintColorArgb already encodes direct WCAG alpha; NEVER multiply twice).
        val hint = token.hintText
        if (hint != null && hint.isNotEmpty() && token.hintAlpha > 0f) {
            hintPaint.textSize = token.hintFontSizePx
            hintPaint.color = token.hintColorArgb
            canvas.drawText(hint, token.hintDrawX, token.hintBaselinePx, hintPaint)
        }
    }

    private fun drawSelectedTokenOverlay(
        canvas: Canvas,
        page: MixReadPage,
        offsetX: Float,
        offsetY: Float,
    ) {
        val selId = selectedTokenId ?: return
        if (selectedChapterIndex != page.chapterIndex) return
        val tokens = page.tokens
        for (i in tokens.indices) {
            val token = tokens[i]
            val ref = token.tokenRef
            if (ref.tokenId == selId && ref.originalStart == selectedOriginalStart) {
                highlightPaint.color = style.selectionHighlightArgb
                tempRectF.set(
                    token.tokenLeft + offsetX,
                    token.tokenTop + offsetY,
                    token.tokenRight + offsetX,
                    token.hitBottom + offsetY,
                )
                canvas.drawRoundRect(tempRectF, selectionCornerRadiusPx, selectionCornerRadiusPx, highlightPaint)
                return
            }
        }
    }

    private fun drawChrome(canvas: Canvas, wf: Float, hf: Float) {
        val padX = style.sidePaddingPx
        chromePaint.color = style.chromeTextColorArgb
        chromePaint.textSize = style.chromeTextSizePx
        chromePaint.getFontMetrics(chromeFontMetrics)
        val textHeight = chromeFontMetrics.descent - chromeFontMetrics.ascent

        if (style.showHeader) {
            val headerBaseline = style.headerPaddingTopPx - chromeFontMetrics.ascent
            var rightX = wf - padX

            // 1. Top-right bookmark ribbon indicator when current page is bookmarked
            if (chromeBookmarked) {
                val ribbonW = 10f * density
                val ribbonH = 15f * density
                val ribbonTop = style.headerPaddingTopPx + ((textHeight - ribbonH) * 0.5f).coerceAtLeast(0f)
                drawBookmarkRibbon(canvas, rightX - ribbonW, ribbonTop, ribbonW, ribbonH, filled = true, colorArgb = style.bookmarkAccentColorArgb)
                rightX -= ribbonW + 8f * density
            }

            // 2. Top-right clock
            if (chromeClockText.isNotEmpty()) {
                chromePaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(chromeClockText, rightX, headerBaseline, chromePaint)
                rightX -= chromePaint.measureText(chromeClockText) + 8f * density
            }

            // 3. Top-right battery indicator
            val batteryWidth = drawBatteryIndicator(canvas, rightX, headerBaseline, textHeight)
            rightX -= batteryWidth + 12f * density

            // 4. Top-left chapter title (cached truncation avoids allocation in onDraw)
            if (chromeChapterTitle.isNotEmpty()) {
                val availW = (rightX - padX).coerceAtLeast(0f)
                if (availW > 8f * density) {
                    if (abs(availW - chromeTruncatedMaxWidth) > 2f) {
                        val fitCount = chromePaint.breakText(chromeChapterTitle, true, availW, null)
                        chromeTruncatedTitle = if (fitCount < chromeChapterTitle.length && fitCount > 1) {
                            chromeChapterTitle.substring(0, (fitCount - 1).coerceAtLeast(1)) + "…"
                        } else {
                            chromeChapterTitle
                        }
                        chromeTruncatedMaxWidth = availW
                    }
                    chromePaint.textAlign = Paint.Align.LEFT
                    canvas.drawText(chromeTruncatedTitle, padX, headerBaseline, chromePaint)
                }
            }
        }

        if (style.showFooter) {
            val footerBaseline = hf - style.footerPaddingBottomPx - chromeFontMetrics.descent
            if (chromePageText.isNotEmpty()) {
                chromePaint.textAlign = Paint.Align.LEFT
                canvas.drawText(chromePageText, padX, footerBaseline, chromePaint)
            }
            chromePaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(chromeProgressText, wf - padX, footerBaseline, chromePaint)
        }
    }

    private fun drawBookmarkRibbon(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        filled: Boolean,
        colorArgb: Int,
    ) {
        val notchDepth = height * 0.24f
        bookmarkRibbonPath.rewind()
        bookmarkRibbonPath.moveTo(left, top)
        bookmarkRibbonPath.lineTo(left + width, top)
        bookmarkRibbonPath.lineTo(left + width, top + height)
        bookmarkRibbonPath.lineTo(left + width * 0.5f, top + height - notchDepth)
        bookmarkRibbonPath.lineTo(left, top + height)
        bookmarkRibbonPath.close()
        bookmarkPaint.color = colorArgb
        if (filled) {
            bookmarkPaint.style = Paint.Style.FILL
        } else {
            bookmarkPaint.style = Paint.Style.STROKE
            bookmarkPaint.strokeWidth = (1.3f * density).coerceAtLeast(1.2f)
        }
        canvas.drawPath(bookmarkRibbonPath, bookmarkPaint)
    }

    private fun drawVerticalGestureMode(
        canvas: Canvas,
        current: MixReadPage,
        w: Int,
        h: Int,
        wf: Float,
        hf: Float,
    ) {
        val offset = verticalOffsetPx
        when (activeVerticalMode) {
            VerticalGestureMode.PAGE_NEXT -> {
                val incoming = nextPage
                if (incoming != null && offset < 0f) {
                    val progress = (-offset / hf).coerceIn(0f, 1f)
                    val dimAlpha = CoverShadowPolicy.underPageDimAlpha(progress)
                    drawFullPageSurface(canvas, incoming, w, h, includeBg = true, includeChrome = true)
                    if (dimAlpha > 0.001f) {
                        dimPaint.color = ((dimAlpha * 255f).roundToInt().coerceIn(0, 255) shl 24)
                        canvas.drawRect(0f, 0f, wf, hf, dimPaint)
                    }
                    canvas.save()
                    canvas.translate(0f, offset)
                    drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
                    drawSelectedTokenOverlay(canvas, current, 0f, 0f)
                    canvas.restore()

                    val edgeY = (hf + offset).roundToInt()
                    if (edgeY < h) {
                        verticalBottomShadowDrawable.alpha = (255f * (1f - progress)).roundToInt().coerceIn(0, 255)
                        verticalBottomShadowDrawable.setBounds(0, edgeY, w, (edgeY + verticalShadowHeightPx).roundToInt())
                        verticalBottomShadowDrawable.draw(canvas)
                    }
                } else {
                    drawRubberBandReveal(canvas, current, w, h, wf, hf, offset, showBookmarkHint = false)
                }
            }
            VerticalGestureMode.PAGE_PREV -> {
                val incoming = previousPage
                if (incoming != null && offset > 0f) {
                    val progress = (offset / hf).coerceIn(0f, 1f)
                    val dimAlpha = CoverShadowPolicy.underPageDimAlpha(progress)
                    drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
                    drawSelectedTokenOverlay(canvas, current, 0f, 0f)
                    if (dimAlpha > 0.001f) {
                        dimPaint.color = ((dimAlpha * 255f).roundToInt().coerceIn(0, 255) shl 24)
                        canvas.drawRect(0f, 0f, wf, hf, dimPaint)
                    }
                    canvas.save()
                    canvas.translate(0f, -hf + offset)
                    drawFullPageSurface(canvas, incoming, w, h, includeBg = true, includeChrome = true)
                    canvas.restore()

                    val edgeY = offset.roundToInt()
                    if (edgeY > 0) {
                        verticalBottomShadowDrawable.alpha = (255f * (1f - progress)).roundToInt().coerceIn(0, 255)
                        verticalBottomShadowDrawable.setBounds(0, edgeY, w, (edgeY + verticalShadowHeightPx).roundToInt())
                        verticalBottomShadowDrawable.draw(canvas)
                    }
                } else {
                    drawRubberBandReveal(canvas, current, w, h, wf, hf, offset, showBookmarkHint = false)
                }
            }
            VerticalGestureMode.BOOKMARK_TOGGLE -> {
                drawRubberBandReveal(canvas, current, w, h, wf, hf, offset, showBookmarkHint = true)
            }
            VerticalGestureMode.OPEN_MENU,
            VerticalGestureMode.NONE,
            -> {
                drawRubberBandReveal(canvas, current, w, h, wf, hf, offset, showBookmarkHint = false)
            }
        }
    }

    private fun drawRubberBandReveal(
        canvas: Canvas,
        current: MixReadPage,
        w: Int,
        h: Int,
        wf: Float,
        hf: Float,
        offset: Float,
        showBookmarkHint: Boolean,
    ) {
        // Fill revealed trough behind the dragged page.
        canvas.drawRect(0f, 0f, wf, hf, verticalTroughPaint)
        if (showBookmarkHint && abs(offset) > 12f * density) {
            val pullingDown = offset > 0f
            val ready = abs(offset) >= bookmarkPullThresholdPx
            val ribbonW = 11f * density
            val ribbonH = 16f * density
            val label = when {
                chromeBookmarked && ready -> "松手取消书签"
                chromeBookmarked && pullingDown -> "下拉取消书签"
                chromeBookmarked -> "上拉取消书签"
                ready -> "松手添加书签"
                pullingDown -> "下拉添加书签"
                else -> "上拉添加书签"
            }
            val colorArgb = if (ready) style.bookmarkAccentColorArgb else style.chromeTextColorArgb
            verticalHintPaint.color = colorArgb
            verticalHintPaint.textSize = 13f * density
            verticalHintPaint.getFontMetrics(verticalHintFontMetrics)
            val textW = verticalHintPaint.measureText(label)
            val gap = 7f * density
            val totalW = ribbonW + gap + textW
            val centerY = if (pullingDown) {
                offset * 0.5f
            } else {
                hf + offset * 0.5f
            }
            val startX = (wf - totalW) * 0.5f
            val alphaFactor = VerticalGesturePhysics.bookmarkPullProgress(offset, bookmarkPullThresholdPx * 0.85f)
            val prevAlpha = verticalHintPaint.alpha
            verticalHintPaint.alpha = (prevAlpha * alphaFactor).roundToInt().coerceIn(0, 255)
            drawBookmarkRibbon(
                canvas = canvas,
                left = startX,
                top = centerY - ribbonH * 0.5f,
                width = ribbonW,
                height = ribbonH,
                filled = ready || chromeBookmarked,
                colorArgb = verticalHintPaint.color,
            )
            val textBaseline = centerY - (verticalHintFontMetrics.ascent + verticalHintFontMetrics.descent) * 0.5f
            canvas.drawText(label, startX + ribbonW + gap, textBaseline, verticalHintPaint)
            verticalHintPaint.alpha = prevAlpha
        }

        // Draw current page sheet translated with finger + subtle edge shadow.
        canvas.save()
        canvas.translate(0f, offset)
        drawFullPageSurface(canvas, current, w, h, includeBg = true, includeChrome = true)
        drawSelectedTokenOverlay(canvas, current, 0f, 0f)
        canvas.restore()

        val shadowAlpha = (255f * (abs(offset) / bookmarkMaxPullPx).coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        if (offset > 0f) {
            val edgeY = offset.roundToInt()
            verticalTopShadowDrawable.alpha = shadowAlpha
            verticalTopShadowDrawable.setBounds(0, (edgeY - verticalShadowHeightPx).roundToInt().coerceAtLeast(0), w, edgeY)
            verticalTopShadowDrawable.draw(canvas)
        } else if (offset < 0f) {
            val edgeY = (hf + offset).roundToInt()
            verticalBottomShadowDrawable.alpha = shadowAlpha
            verticalBottomShadowDrawable.setBounds(0, edgeY, w, (edgeY + verticalShadowHeightPx).roundToInt().coerceAtMost(h))
            verticalBottomShadowDrawable.draw(canvas)
        }
    }

    private fun drawBatteryIndicator(
        canvas: Canvas,
        rightEdgeX: Float,
        baselineY: Float,
        textHeight: Float,
    ): Float {
        val iconH = (textHeight * 0.62f).coerceAtLeast(10f * density)
        val iconW = iconH * 1.85f
        val capW = (1.8f * density).coerceAtLeast(2f)
        val capH = iconH * 0.44f
        val top = baselineY - iconH * 0.85f
        val left = rightEdgeX - iconW - capW
        val strokeW = (1.1f * density).coerceAtLeast(1f)
        val corner = 2f * density

        batteryPaint.color = style.chromeTextColorArgb
        batteryPaint.style = Paint.Style.STROKE
        batteryPaint.strokeWidth = strokeW
        batteryBodyRect.set(left, top, left + iconW, top + iconH)
        canvas.drawRoundRect(batteryBodyRect, corner, corner, batteryPaint)

        batteryPaint.style = Paint.Style.FILL
        val capTop = top + (iconH - capH) * 0.5f
        batteryCapRect.set(left + iconW, capTop, left + iconW + capW, capTop + capH)
        canvas.drawRoundRect(batteryCapRect, 1f * density, 1f * density, batteryPaint)

        val inset = strokeW + 1.2f * density
        val maxFillW = (iconW - inset * 2f).coerceAtLeast(0f)
        val fillW = maxFillW * (chromeBatteryPercent / 100f)
        if (fillW > 0.5f) {
            batteryFillRect.set(left + inset, top + inset, left + inset + fillW, top + iconH - inset)
            canvas.drawRoundRect(batteryFillRect, 1f * density, 1f * density, batteryPaint)
        }
        return iconW + capW
    }

    // --- Touch & Gestures ---

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (animating && pageTurnMode != PageTurnMode.SCROLL) {
                    finishSettleAnimationImmediately()
                }
                if (verticalAnimating) {
                    finishVerticalAnimationImmediately()
                }
                if (scrollFlingActive) {
                    scroller.forceFinished(true)
                    scrollFlingActive = false
                }
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastTouchY = event.y
                isDragging = false
                isVerticalSwipe = false
                activeVerticalDir = null
                activeVerticalMode = VerticalGestureMode.NONE
                verticalOffsetPx = 0f
                verticalThresholdCrossed = false
                longPressTriggered = false
                dragOriginDeltaX = 0f
                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                postDelayed(longPressRunnable, longPressTimeoutMs)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val ptrIndex = event.findPointerIndex(activePointerId)
                if (ptrIndex < 0) return true
                velocityTracker?.addMovement(event)
                val x = event.getX(ptrIndex)
                val y = event.getY(ptrIndex)
                val totalDx = x - downX
                val totalDy = y - downY

                if (!isDragging && !isVerticalSwipe) {
                    val dist = hypot(totalDx.toDouble(), totalDy.toDouble())
                    if (dist > touchSlop) {
                        removeCallbacks(longPressRunnable)
                        if (longPressTriggered) return true
                        if (pageTurnMode == PageTurnMode.SCROLL) {
                            if (abs(totalDy) >= abs(totalDx)) {
                                isDragging = true
                                lastTouchY = y
                            }
                        } else {
                            if (abs(totalDx) >= abs(totalDy) * 0.7f) {
                                isDragging = true
                                dragOriginDeltaX = totalDx
                                val dir = if (totalDx < 0f) TurnDirection.NEXT else TurnDirection.PREVIOUS
                                if (canTurn(dir)) {
                                    activeTurnDirection = dir
                                    if (pageTurnMode == PageTurnMode.CURL) {
                                        startCurlDrag(dir, x, y, w, h)
                                    }
                                } else {
                                    activeTurnDirection = null
                                }
                            } else {
                                // Track vertical swipe in COVER/SLIDE/CURL with Qidian-style physical feedback.
                                isVerticalSwipe = true
                                verticalThresholdCrossed = false
                            }
                        }
                    }
                }

                if (isDragging) {
                    if (pageTurnMode == PageTurnMode.SCROLL) {
                        val dy = y - lastTouchY
                        lastTouchY = y
                        applyScrollDelta(dy, h)
                        invalidate()
                    } else {
                        updateHorizontalDrag(x, y, totalDx, w, h)
                    }
                } else if (isVerticalSwipe) {
                    updateVerticalDrag(totalDy, h)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val vy = velocityTracker?.yVelocity ?: 0f
                recycleVelocityTracker()

                if (longPressTriggered) {
                    longPressTriggered = false
                    return true
                }
                if (isDragging) {
                    isDragging = false
                    if (pageTurnMode == PageTurnMode.SCROLL) {
                        startScrollFling(vy, h)
                    } else {
                        releaseHorizontalDrag(vx, w, h)
                    }
                    return true
                }
                if (isVerticalSwipe) {
                    isVerticalSwipe = false
                    releaseVerticalDrag(vy, h)
                    return true
                }

                // Pure tap: top/bottom chrome bands always open HUD even in dense mode.
                val topMenuBandPx = maxOf(
                    currentPage?.contentTopPx ?: style.headerPaddingTopPx,
                    TapZonePolicy.MIN_TOP_MENU_BAND_DP * density,
                )
                val bottomMenuBandPx = maxOf(
                    currentPage?.let { (h - it.contentBottomPx).coerceAtLeast(0f) } ?: style.footerPaddingBottomPx,
                    TapZonePolicy.MIN_BOTTOM_MENU_BAND_DP * density,
                )
                if (TapZonePolicy.isChromeMenuBand(event.y, h, topMenuBandPx, bottomMenuBandPx)) {
                    if (selectedTokenId != null) setSelectedToken(null)
                    onMenuZoneTapped?.invoke()
                    return true
                }

                // Token hit-test ALWAYS takes priority over 3-column page turn.
                val tappedToken = hitTestToken(event.x, event.y)
                if (tappedToken != null) {
                    setSelectedToken(tappedToken)
                    onTokenTapped?.invoke(tappedToken)
                    return true
                }
                if (selectedTokenId != null) {
                    setSelectedToken(null)
                }

                when (TapZonePolicy.classify(event.x, w, leftHandMode)) {
                    TapZone.PREVIOUS -> turnPrevious()
                    TapZone.MENU -> onMenuZoneTapped?.invoke()
                    TapZone.NEXT -> turnNext()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                recycleVelocityTracker()
                longPressTriggered = false
                isVerticalSwipe = false
                if (isDragging) {
                    isDragging = false
                    if (pageTurnMode != PageTurnMode.SCROLL && activeTurnDirection != null) {
                        releaseHorizontalDrag(0f, w, h, cancelled = true)
                    }
                }
                if (abs(verticalOffsetPx) >= 0.5f) {
                    startVerticalAnimation(
                        targetOffsetPx = 0f,
                        durationMs = VerticalGesturePhysics.SPRING_BACK_DURATION_MS,
                        commitTurnDir = null,
                        commitCallback = null,
                    )
                } else {
                    verticalOffsetPx = 0f
                    activeVerticalMode = VerticalGestureMode.NONE
                    activeVerticalDir = null
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitTestToken(x: Float, y: Float): MixReadTokenRef? {
        val current = currentPage ?: return null
        if (pageTurnMode != PageTurnMode.SCROLL) {
            return current.hitTest(x, y, tokenTouchSlopPx)
        }
        val hf = height.toFloat()
        val prev = previousPage
        if (prev != null && scrollOffsetY > 0f && y < scrollOffsetY) {
            return prev.hitTest(x, y - (scrollOffsetY - hf), tokenTouchSlopPx)
        }
        val next = nextPage
        if (next != null && scrollOffsetY < 0f && y >= scrollOffsetY + hf) {
            return next.hitTest(x, y - (scrollOffsetY + hf), tokenTouchSlopPx)
        }
        return current.hitTest(x, y - scrollOffsetY, tokenTouchSlopPx)
    }

    private fun canTurn(direction: TurnDirection): Boolean = when (direction) {
        TurnDirection.PREVIOUS -> previousPage != null || hasPreviousChapterPage
        TurnDirection.NEXT -> nextPage != null || hasNextChapterPage
    }

    private fun startCurlDrag(direction: TurnDirection, x: Float, y: Float, w: Float, h: Float) {
        curlActive = true
        curlLockedCornerX = if (direction == TurnDirection.NEXT) w else 0f
        curlLockedCornerY = PageCurlGeometry.cornerY(downY, h)
        curlTouchX = PageCurlGeometry.dragX(direction, x, w)
        curlTouchY = PageCurlGeometry.dragY(y, h)
    }

    private fun updateHorizontalDrag(x: Float, y: Float, totalDx: Float, w: Float, h: Float) {
        val relativeDx = totalDx - dragOriginDeltaX
        val desiredDir = when {
            relativeDx < 0f -> TurnDirection.NEXT
            relativeDx > 0f -> TurnDirection.PREVIOUS
            else -> activeTurnDirection
        } ?: return

        if (!canTurn(desiredDir)) {
            if (pageTurnMode != PageTurnMode.CURL) {
                turnOffsetPx = 0f
            }
            return
        }

        if (pageTurnMode == PageTurnMode.CURL) {
            val dir = activeTurnDirection ?: desiredDir.also {
                activeTurnDirection = it
                startCurlDrag(it, x, y, w, h)
            }
            curlActive = true
            curlTouchX = PageCurlGeometry.dragX(dir, x, w)
            curlTouchY = PageCurlGeometry.dragY(y, h)
            turnOffsetPx = when (dir) {
                TurnDirection.NEXT -> (curlTouchX - w).coerceIn(-w, 0f)
                TurnDirection.PREVIOUS -> curlTouchX.coerceIn(0f, w)
            }
        } else {
            activeTurnDirection = desiredDir
            turnOffsetPx = when (desiredDir) {
                TurnDirection.NEXT -> relativeDx.coerceIn(-w, 0f)
                TurnDirection.PREVIOUS -> relativeDx.coerceIn(0f, w)
            }
        }
        invalidate()
    }

    private fun releaseHorizontalDrag(
        velocityPxPerSec: Float,
        w: Float,
        h: Float,
        cancelled: Boolean = false,
    ) {
        val dir = activeTurnDirection ?: return
        val progress = (abs(turnOffsetPx) / w).coerceIn(0f, 1f)
        val commit = PageTurnCommitPolicy.shouldCommit(
            direction = dir,
            progress = progress,
            velocityPxPerSec = velocityPxPerSec,
            flingVelocityPxPerSec = minFlingVelocityPx,
            reverseCancelVelocityPxPerSec = reverseCancelVelocityPx,
            canTurn = canTurn(dir),
            cancelled = cancelled,
        )

        if (pageTurnMode == PageTurnMode.CURL) {
            val targetX = PageCurlGeometry.settledX(dir, commit, w)
            val targetY = PageCurlGeometry.settledY(curlLockedCornerY, h)
            startSettleAnimation(
                startOffset = curlTouchX,
                targetOffset = targetX,
                startCurlY = curlTouchY,
                targetCurlY = targetY,
                durationMs = PageTurnCommitPolicy.settleDurationMs(curlTouchX, targetX, w),
                commit = commit,
            )
        } else {
            val targetOffset = if (!commit) 0f else if (dir == TurnDirection.NEXT) -w else w
            startSettleAnimation(
                startOffset = turnOffsetPx,
                targetOffset = targetOffset,
                startCurlY = 0f,
                targetCurlY = 0f,
                durationMs = PageTurnCommitPolicy.settleDurationMs(turnOffsetPx, targetOffset, w),
                commit = commit,
            )
        }
    }

    private fun performProgrammaticTurn(direction: TurnDirection) {
        if (!canTurn(direction)) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) {
            commitPageTurn(direction)
            return
        }

        if (pageTurnMode == PageTurnMode.SCROLL) {
            val targetOffset = if (direction == TurnDirection.NEXT) -h else h
            val startY = scrollOffsetY.roundToInt()
            val dy = (targetOffset - scrollOffsetY).roundToInt()
            scroller.forceFinished(true)
            lastScrollFlingY = startY
            scroller.startScroll(0, startY, 0, dy, PageTurnCommitPolicy.BASE_DURATION_MS)
            scrollFlingActive = true
            removeCallbacks(frameTickRunnable)
            postOnAnimation(frameTickRunnable)
            return
        }

        // Rapid taps immediately finish the running turn before chaining the next one.
        if (animating) {
            finishSettleAnimationImmediately()
        }
        if (!canTurn(direction)) return

        activeTurnDirection = direction
        if (pageTurnMode == PageTurnMode.CURL) {
            curlActive = true
            curlLockedCornerX = if (direction == TurnDirection.NEXT) w else 0f
            curlLockedCornerY = PageCurlGeometry.cornerY(h * 0.85f, h)
            val startX = PageCurlGeometry.programmaticStartX(direction, w)
            val startY = PageCurlGeometry.programmaticStartY(h * 0.85f, h)
            val targetX = PageCurlGeometry.settledX(direction, committed = true, pageWidth = w)
            val targetY = PageCurlGeometry.settledY(curlLockedCornerY, h)
            curlTouchX = startX
            curlTouchY = startY
            startSettleAnimation(
                startOffset = startX,
                targetOffset = targetX,
                startCurlY = startY,
                targetCurlY = targetY,
                durationMs = PageTurnCommitPolicy.BASE_DURATION_MS,
                commit = true,
            )
        } else {
            val target = if (direction == TurnDirection.NEXT) -w else w
            turnOffsetPx = 0f
            startSettleAnimation(
                startOffset = 0f,
                targetOffset = target,
                startCurlY = 0f,
                targetCurlY = 0f,
                durationMs = PageTurnCommitPolicy.BASE_DURATION_MS,
                commit = true,
            )
        }
    }

    private fun startSettleAnimation(
        startOffset: Float,
        targetOffset: Float,
        startCurlY: Float,
        targetCurlY: Float,
        durationMs: Int,
        commit: Boolean,
    ) {
        if (durationMs <= 0) {
            val dir = activeTurnDirection
            turnOffsetPx = 0f
            activeTurnDirection = null
            curlActive = false
            if (commit && dir != null) {
                commitPageTurn(dir)
            }
            invalidate()
            return
        }
        animating = true
        animStartTimeMs = SystemClock.uptimeMillis()
        animDurationMs = durationMs
        animStartOffset = startOffset
        animTargetOffset = targetOffset
        animStartCurlY = startCurlY
        animTargetCurlY = targetCurlY
        animCommit = commit
        removeCallbacks(frameTickRunnable)
        postOnAnimation(frameTickRunnable)
    }

    private fun finishSettleAnimationImmediately() {
        removeCallbacks(frameTickRunnable)
        val dir = activeTurnDirection
        val shouldCommit = animating && animCommit
        animating = false
        turnOffsetPx = 0f
        activeTurnDirection = null
        curlActive = false
        if (shouldCommit && dir != null) {
            commitPageTurn(dir)
        }
    }

    private fun startScrollFling(velocityY: Float, h: Float) {
        scroller.forceFinished(true)
        lastScrollFlingY = scrollOffsetY.roundToInt()
        val maxExtent = (h * 4f).roundToInt()
        scroller.fling(0, lastScrollFlingY, 0, velocityY.roundToInt(), 0, 0, -maxExtent, maxExtent)
        scrollFlingActive = true
        removeCallbacks(frameTickRunnable)
        postOnAnimation(frameTickRunnable)
    }

    private fun applyScrollDelta(deltaY: Float, h: Float) {
        val raw = scrollOffsetY + deltaY
        val prevH = if (previousPage != null) h else null
        val nextH = if (nextPage != null) h else null
        val step = ScrollCarryOverPolicy.resolve(raw, h, prevH, nextH)
        scrollOffsetY = step.offsetY
        if (step.hitBoundary && scrollFlingActive) {
            scroller.forceFinished(true)
            scrollFlingActive = false
        }
        if (step.pageDelta > 0) {
            commitPageTurn(TurnDirection.NEXT)
        } else if (step.pageDelta < 0) {
            commitPageTurn(TurnDirection.PREVIOUS)
        }
    }

    private fun updateVerticalDrag(totalDy: Float, h: Float) {
        val dir = if (totalDy < 0f) VerticalSwipeDirection.UP else VerticalSwipeDirection.DOWN
        val mode = if (dir == VerticalSwipeDirection.UP) verticalSwipeUpMode else verticalSwipeDownMode
        activeVerticalDir = dir
        activeVerticalMode = mode
        when (mode) {
            VerticalGestureMode.NONE -> {
                verticalOffsetPx = 0f
            }
            VerticalGestureMode.BOOKMARK_TOGGLE -> {
                val damped = VerticalGesturePhysics.rubberBandOffset(totalDy, bookmarkMaxPullPx)
                verticalOffsetPx = damped
                val crossed = abs(damped) >= bookmarkPullThresholdPx
                if (crossed && !verticalThresholdCrossed) {
                    verticalThresholdCrossed = true
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } else if (!crossed && verticalThresholdCrossed) {
                    verticalThresholdCrossed = false
                }
                invalidate()
            }
            VerticalGestureMode.OPEN_MENU -> {
                val damped = VerticalGesturePhysics.rubberBandOffset(totalDy, menuMaxPullPx)
                verticalOffsetPx = damped
                val crossed = abs(damped) >= menuMaxPullPx * 0.48f
                if (crossed && !verticalThresholdCrossed) {
                    verticalThresholdCrossed = true
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } else if (!crossed && verticalThresholdCrossed) {
                    verticalThresholdCrossed = false
                }
                invalidate()
            }
            VerticalGestureMode.PAGE_NEXT -> {
                val canNext = canTurn(TurnDirection.NEXT)
                if (dir == VerticalSwipeDirection.UP && canNext) {
                    verticalOffsetPx = totalDy.coerceIn(-h, 0f)
                    val crossed = abs(verticalOffsetPx) >= h * VerticalGesturePhysics.VERTICAL_TURN_COMMIT_FRACTION
                    if (crossed && !verticalThresholdCrossed) {
                        verticalThresholdCrossed = true
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                } else {
                    verticalOffsetPx = VerticalGesturePhysics.rubberBandOffset(totalDy, boundaryMaxPullPx)
                }
                invalidate()
            }
            VerticalGestureMode.PAGE_PREV -> {
                val canPrev = canTurn(TurnDirection.PREVIOUS)
                if (dir == VerticalSwipeDirection.DOWN && canPrev) {
                    verticalOffsetPx = totalDy.coerceIn(0f, h)
                    val crossed = abs(verticalOffsetPx) >= h * VerticalGesturePhysics.VERTICAL_TURN_COMMIT_FRACTION
                    if (crossed && !verticalThresholdCrossed) {
                        verticalThresholdCrossed = true
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                } else {
                    verticalOffsetPx = VerticalGesturePhysics.rubberBandOffset(totalDy, boundaryMaxPullPx)
                }
                invalidate()
            }
        }
    }

    private fun releaseVerticalDrag(velocityYPxPerSec: Float, h: Float) {
        val dir = activeVerticalDir
        val mode = activeVerticalMode
        if (dir == null || mode == VerticalGestureMode.NONE) {
            verticalOffsetPx = 0f
            invalidate()
            return
        }
        when (mode) {
            VerticalGestureMode.NONE -> {
                verticalOffsetPx = 0f
                invalidate()
            }
            VerticalGestureMode.BOOKMARK_TOGGLE -> {
                val pullDown = dir == VerticalSwipeDirection.DOWN
                val commit = VerticalGesturePhysics.shouldCommitBookmarkPull(
                    dampedOffsetPx = verticalOffsetPx,
                    velocityYPxPerSec = velocityYPxPerSec,
                    pullDown = pullDown,
                    thresholdPx = bookmarkPullThresholdPx,
                    minFlingVelocityPx = verticalSwipeFlingVelocityPx,
                )
                if (commit) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (pullDown) onVerticalSwipeDown?.invoke() else onVerticalSwipeUp?.invoke()
                }
                startVerticalAnimation(
                    targetOffsetPx = 0f,
                    durationMs = VerticalGesturePhysics.SPRING_BACK_DURATION_MS,
                    commitTurnDir = null,
                    commitCallback = null,
                )
            }
            VerticalGestureMode.OPEN_MENU -> {
                val commit = abs(verticalOffsetPx) >= menuMaxPullPx * 0.42f ||
                    abs(velocityYPxPerSec) >= verticalSwipeFlingVelocityPx
                startVerticalAnimation(
                    targetOffsetPx = 0f,
                    durationMs = VerticalGesturePhysics.SPRING_BACK_DURATION_MS,
                    commitTurnDir = null,
                    commitCallback = if (commit) dir else null,
                )
            }
            VerticalGestureMode.PAGE_NEXT -> {
                val commit = dir == VerticalSwipeDirection.UP &&
                    VerticalGesturePhysics.shouldCommitVerticalTurn(
                        offsetPx = verticalOffsetPx,
                        pageHeightPx = h,
                        velocityYPxPerSec = velocityYPxPerSec,
                        direction = TurnDirection.NEXT,
                        minFlingVelocityPx = verticalSwipeFlingVelocityPx,
                        canTurn = canTurn(TurnDirection.NEXT),
                    )
                if (commit) {
                    startVerticalAnimation(
                        targetOffsetPx = -h,
                        durationMs = VerticalGesturePhysics.VERTICAL_TURN_DURATION_MS,
                        commitTurnDir = TurnDirection.NEXT,
                        commitCallback = null,
                    )
                } else {
                    startVerticalAnimation(
                        targetOffsetPx = 0f,
                        durationMs = VerticalGesturePhysics.SPRING_BACK_DURATION_MS,
                        commitTurnDir = null,
                        commitCallback = null,
                    )
                }
            }
            VerticalGestureMode.PAGE_PREV -> {
                val commit = dir == VerticalSwipeDirection.DOWN &&
                    VerticalGesturePhysics.shouldCommitVerticalTurn(
                        offsetPx = verticalOffsetPx,
                        pageHeightPx = h,
                        velocityYPxPerSec = velocityYPxPerSec,
                        direction = TurnDirection.PREVIOUS,
                        minFlingVelocityPx = verticalSwipeFlingVelocityPx,
                        canTurn = canTurn(TurnDirection.PREVIOUS),
                    )
                if (commit) {
                    startVerticalAnimation(
                        targetOffsetPx = h,
                        durationMs = VerticalGesturePhysics.VERTICAL_TURN_DURATION_MS,
                        commitTurnDir = TurnDirection.PREVIOUS,
                        commitCallback = null,
                    )
                } else {
                    startVerticalAnimation(
                        targetOffsetPx = 0f,
                        durationMs = VerticalGesturePhysics.SPRING_BACK_DURATION_MS,
                        commitTurnDir = null,
                        commitCallback = null,
                    )
                }
            }
        }
    }

    private fun startVerticalAnimation(
        targetOffsetPx: Float,
        durationMs: Int,
        commitTurnDir: TurnDirection?,
        commitCallback: VerticalSwipeDirection?,
    ) {
        if (durationMs <= 0 || abs(targetOffsetPx - verticalOffsetPx) < 0.5f) {
            verticalOffsetPx = 0f
            verticalAnimating = false
            activeVerticalMode = VerticalGestureMode.NONE
            activeVerticalDir = null
            if (commitTurnDir != null) commitPageTurn(commitTurnDir)
            if (commitCallback == VerticalSwipeDirection.UP) onVerticalSwipeUp?.invoke()
            if (commitCallback == VerticalSwipeDirection.DOWN) onVerticalSwipeDown?.invoke()
            invalidate()
            return
        }
        verticalAnimating = true
        verticalAnimStartTimeMs = SystemClock.uptimeMillis()
        verticalAnimDurationMs = durationMs
        verticalAnimStartOffset = verticalOffsetPx
        verticalAnimTargetOffset = targetOffsetPx
        verticalAnimCommitTurnDir = commitTurnDir
        verticalAnimCommitCallback = commitCallback
        removeCallbacks(frameTickRunnable)
        postOnAnimation(frameTickRunnable)
    }

    private fun finishVerticalAnimationImmediately() {
        removeCallbacks(frameTickRunnable)
        val turnDir = verticalAnimCommitTurnDir
        val cbDir = verticalAnimCommitCallback
        verticalAnimating = false
        verticalAnimCommitTurnDir = null
        verticalAnimCommitCallback = null
        verticalOffsetPx = 0f
        activeVerticalMode = VerticalGestureMode.NONE
        activeVerticalDir = null
        if (turnDir != null) commitPageTurn(turnDir)
        if (cbDir == VerticalSwipeDirection.UP) onVerticalSwipeUp?.invoke()
        if (cbDir == VerticalSwipeDirection.DOWN) onVerticalSwipeDown?.invoke()
    }

    private fun onAnimationTick() {
        if (verticalAnimating) {
            val elapsed = (SystemClock.uptimeMillis() - verticalAnimStartTimeMs).coerceAtLeast(0L)
            val rawT = if (verticalAnimDurationMs > 0) (elapsed.toFloat() / verticalAnimDurationMs.toFloat()).coerceIn(0f, 1f) else 1f
            val eased = PageTurnCommitPolicy.easeOutCubic(rawT)
            verticalOffsetPx = verticalAnimStartOffset + (verticalAnimTargetOffset - verticalAnimStartOffset) * eased
            if (rawT >= 1f) {
                val turnDir = verticalAnimCommitTurnDir
                val cbDir = verticalAnimCommitCallback
                verticalAnimating = false
                verticalAnimCommitTurnDir = null
                verticalAnimCommitCallback = null
                verticalOffsetPx = 0f
                activeVerticalMode = VerticalGestureMode.NONE
                activeVerticalDir = null
                if (turnDir != null) commitPageTurn(turnDir)
                if (cbDir == VerticalSwipeDirection.UP) onVerticalSwipeUp?.invoke()
                if (cbDir == VerticalSwipeDirection.DOWN) onVerticalSwipeDown?.invoke()
                invalidate()
            } else {
                invalidate()
                postOnAnimation(frameTickRunnable)
            }
            return
        }
        if (scrollFlingActive) {
            if (scroller.computeScrollOffset()) {
                val currY = scroller.currY
                val dy = (currY - lastScrollFlingY).toFloat()
                lastScrollFlingY = currY
                applyScrollDelta(dy, height.toFloat())
                invalidate()
                if (scrollFlingActive) {
                    postOnAnimation(frameTickRunnable)
                }
            } else {
                scrollFlingActive = false
            }
            return
        }

        if (!animating) return
        val elapsed = (SystemClock.uptimeMillis() - animStartTimeMs).coerceAtLeast(0L)
        val rawT = if (animDurationMs > 0) (elapsed.toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f) else 1f
        val eased = PageTurnCommitPolicy.easeOutCubic(rawT)

        if (pageTurnMode == PageTurnMode.CURL) {
            curlTouchX = animStartOffset + (animTargetOffset - animStartOffset) * eased
            curlTouchY = animStartCurlY + (animTargetCurlY - animStartCurlY) * eased
        } else {
            turnOffsetPx = animStartOffset + (animTargetOffset - animStartOffset) * eased
        }

        if (rawT >= 1f) {
            val dir = activeTurnDirection
            val shouldCommit = animCommit
            animating = false
            turnOffsetPx = 0f
            activeTurnDirection = null
            curlActive = false
            if (shouldCommit && dir != null) {
                commitPageTurn(dir)
            }
            invalidate()
        } else {
            invalidate()
            postOnAnimation(frameTickRunnable)
        }
    }

    private fun commitPageTurn(direction: TurnDirection) {
        // Optimistically shift local window slots when available to eliminate any 1-frame flash
        // even if the host advances the pipeline asynchronously.
        when (direction) {
            TurnDirection.NEXT -> {
                val incoming = nextPage
                if (incoming != null) {
                    previousPage = currentPage
                    currentPage = incoming
                    nextPage = null
                }
            }
            TurnDirection.PREVIOUS -> {
                val incoming = previousPage
                if (incoming != null) {
                    nextPage = currentPage
                    currentPage = incoming
                    previousPage = null
                }
            }
        }
        onPageTurnRequested?.invoke(direction)
    }

    private fun applyStylePaints() {
        val bodyFace = style.fontFamily ?: Typeface.DEFAULT
        val tokenFace = style.tokenFontFamily ?: style.fontFamily ?: Typeface.DEFAULT
        bodyPaint.typeface = bodyFace
        bodyPaint.textSize = style.bodyTextSizePx
        bodyPaint.color = style.textColorArgb

        tokenPaint.typeface = tokenFace
        tokenPaint.textSize = style.bodyTextSizePx
        tokenPaint.color = style.textColorArgb

        hintPaint.typeface = bodyFace
        chromePaint.typeface = bodyFace
        chromePaint.textSize = style.chromeTextSizePx
        chromePaint.color = style.chromeTextColorArgb

        highlightPaint.color = style.selectionHighlightArgb
        highlightPaint.style = Paint.Style.FILL
        verticalTroughPaint.color = if (style.isDark) 0xFF141414.toInt() else 0xFFEAE7DF.toInt()
        chromeTruncatedMaxWidth = -1f
    }

    private fun cancelAllAnimations() {
        removeCallbacks(frameTickRunnable)
        animating = false
        verticalAnimating = false
        verticalAnimCommitTurnDir = null
        verticalAnimCommitCallback = null
        verticalOffsetPx = 0f
        activeVerticalMode = VerticalGestureMode.NONE
        activeVerticalDir = null
        scrollFlingActive = false
        scroller.forceFinished(true)
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun computeChromeHash(
        chapterTitle: String,
        formattedProgress: String,
        pageText: String,
        batteryPercent: Int,
        clockText: String,
        isBookmarked: Boolean,
    ): Int {
        var h = chapterTitle.hashCode()
        h = 31 * h + formattedProgress.hashCode()
        h = 31 * h + pageText.hashCode()
        h = 31 * h + batteryPercent
        h = 31 * h + clockText.hashCode()
        h = 31 * h + if (isBookmarked) 1231 else 1237
        return h
    }

    private fun Canvas.clipOutPathCompat(path: Path) {
        clipOutPath(path)
    }

    private companion object {
        const val UNSET_EYE_CARE_KELVIN = -1
        const val BACK_PAGE_MIRROR_ALPHA = 72
    }
}
