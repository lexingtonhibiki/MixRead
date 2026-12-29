package io.mixread.reader.view

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The 4 high-refresh-rate page-turn physics supported by [MixReadPageView].
 */
enum class PageTurnMode(val id: Int) {
    COVER(0),
    SLIDE(1),
    CURL(2),
    SCROLL(3);

    companion object {
        fun fromId(id: Int): PageTurnMode = entries.firstOrNull { it.id == id } ?: COVER
        fun fromName(name: String?): PageTurnMode =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: COVER
    }
}

enum class TurnDirection { PREVIOUS, NEXT }

enum class TapZone { PREVIOUS, MENU, NEXT }

enum class VerticalSwipeDirection { UP, DOWN }

enum class VerticalGestureMode { NONE, PAGE_NEXT, PAGE_PREV, BOOKMARK_TOGGLE, OPEN_MENU }

/**
 * Pure-Kotlin physics helpers for Qidian-style vertical swipe feedback
 * (rubber-band bookmark pull, boundary bounce, and vertical page-turn commit thresholds).
 */
object VerticalGesturePhysics {
    const val BOOKMARK_PULL_THRESHOLD_DP = 56f
    const val BOOKMARK_MAX_PULL_DP = 108f
    const val MENU_MAX_PULL_DP = 36f
    const val BOUNDARY_MAX_PULL_DP = 36f
    const val VERTICAL_TURN_COMMIT_FRACTION = 0.14f
    const val SPRING_BACK_DURATION_MS = 180
    const val VERTICAL_TURN_DURATION_MS = 220

    /** Smooth asymptotic rubber-band resistance: `sign * maxPull * (1 - 1 / (1 + |dy| / maxPull))`. */
    fun rubberBandOffset(rawDyPx: Float, maxPullPx: Float): Float {
        if (maxPullPx <= 0f || rawDyPx == 0f) return 0f
        val absDy = abs(rawDyPx)
        val damped = maxPullPx * (1f - 1f / (1f + absDy / maxPullPx))
        return if (rawDyPx < 0f) -damped else damped
    }

    fun bookmarkPullProgress(dampedOffsetPx: Float, thresholdPx: Float): Float {
        if (thresholdPx <= 0f) return 0f
        return (abs(dampedOffsetPx) / thresholdPx).coerceIn(0f, 1f)
    }

    fun shouldCommitBookmarkPull(
        dampedOffsetPx: Float,
        velocityYPxPerSec: Float,
        pullDown: Boolean,
        thresholdPx: Float,
        minFlingVelocityPx: Float,
    ): Boolean {
        val dirSign = if (pullDown) 1f else -1f
        val signedOffset = dampedOffsetPx * dirSign
        val signedVel = velocityYPxPerSec * dirSign
        if (signedOffset <= 0f) return false
        if (signedVel <= -minFlingVelocityPx * 0.5f) return false
        return signedOffset >= thresholdPx ||
            (signedOffset >= thresholdPx * 0.45f && signedVel >= minFlingVelocityPx)
    }

    fun shouldCommitVerticalTurn(
        offsetPx: Float,
        pageHeightPx: Float,
        velocityYPxPerSec: Float,
        direction: TurnDirection,
        minFlingVelocityPx: Float,
        canTurn: Boolean,
    ): Boolean {
        if (!canTurn || pageHeightPx <= 0f) return false
        val progress = when (direction) {
            TurnDirection.NEXT -> (-offsetPx / pageHeightPx).coerceIn(0f, 1f)
            TurnDirection.PREVIOUS -> (offsetPx / pageHeightPx).coerceIn(0f, 1f)
        }
        val velInDir = when (direction) {
            TurnDirection.NEXT -> -velocityYPxPerSec
            TurnDirection.PREVIOUS -> velocityYPxPerSec
        }
        if (velInDir <= -minFlingVelocityPx * 0.5f) return false
        return progress >= VERTICAL_TURN_COMMIT_FRACTION ||
            (progress > 0.02f && velInDir >= minFlingVelocityPx)
    }
}

/**
 * Tap-zone classification for 3-column reading interaction.
 * Right-hand default: left prev / center menu / right next.
 * Left-hand mode mirrors left/right: left next / center menu / right prev.
 */
object TapZonePolicy {
    const val LEFT_FRACTION = 1f / 3f
    const val RIGHT_FRACTION = 2f / 3f
    const val MIN_TOP_MENU_BAND_DP = 48f
    const val MIN_BOTTOM_MENU_BAND_DP = 44f

    fun classify(x: Float, width: Float, leftHandMode: Boolean = false): TapZone {
        if (width <= 0f) return TapZone.MENU
        val ratio = x / width
        return when {
            ratio < LEFT_FRACTION -> if (leftHandMode) TapZone.NEXT else TapZone.PREVIOUS
            ratio > RIGHT_FRACTION -> if (leftHandMode) TapZone.PREVIOUS else TapZone.NEXT
            else -> TapZone.MENU
        }
    }

    /**
     * Safe top/bottom chrome bands free of English tokens so readers can always
     * open the HUD/settings reliably even under ultra-dense replacement settings.
     */
    fun isChromeMenuBand(
        y: Float,
        height: Float,
        topBandPx: Float,
        bottomBandPx: Float,
    ): Boolean {
        if (height <= 0f) return false
        val safeTop = topBandPx.coerceIn(0f, height * 0.25f)
        val safeBottom = bottomBandPx.coerceIn(0f, height * 0.25f)
        return y <= safeTop || y >= (height - safeBottom)
    }
}

/**
 * Velocity & displacement commit policy shared by Cover, Slide, and Curl transitions.
 */
object PageTurnCommitPolicy {
    const val BASE_DURATION_MS = 320
    const val MIN_SETTLE_MS = 80
    const val COMMIT_PROGRESS = 0.25f
    const val FLING_VELOCITY_DP_PER_SEC = 650f
    const val REVERSE_CANCEL_VELOCITY_DP_PER_SEC = 300f
    const val VERTICAL_SWIPE_MIN_DISTANCE_DP = 40f
    const val VERTICAL_SWIPE_FLING_VELOCITY_DP_PER_SEC = 450f

    /**
     * Resolves a vertical swipe gesture direction for non-SCROLL modes.
     * Returns `UP` / `DOWN`, or `null` for tiny jitters or gestures pulled back against the swipe direction.
     */
    fun resolveVerticalSwipeDirection(
        totalDyPx: Float,
        velocityYPxPerSec: Float,
        minDistancePx: Float,
        minFlingVelocityPxPerSec: Float,
    ): VerticalSwipeDirection? {
        if (abs(totalDyPx) < 1f && abs(velocityYPxPerSec) < minFlingVelocityPxPerSec) return null
        val upSwipe = totalDyPx < 0f
        if (upSwipe) {
            if (velocityYPxPerSec > minFlingVelocityPxPerSec * 0.5f) return null
            if (abs(totalDyPx) >= minDistancePx || -velocityYPxPerSec >= minFlingVelocityPxPerSec) {
                return VerticalSwipeDirection.UP
            }
        } else {
            if (velocityYPxPerSec < -minFlingVelocityPxPerSec * 0.5f) return null
            if (totalDyPx >= minDistancePx || velocityYPxPerSec >= minFlingVelocityPxPerSec) {
                return VerticalSwipeDirection.DOWN
            }
        }
        return null
    }

    fun shouldCommit(
        direction: TurnDirection,
        progress: Float,
        velocityPxPerSec: Float,
        flingVelocityPxPerSec: Float,
        reverseCancelVelocityPxPerSec: Float,
        canTurn: Boolean,
        cancelled: Boolean = false,
    ): Boolean {
        if (cancelled || !canTurn) return false
        val clampedProgress = progress.coerceIn(0f, 1f)
        val velocityInDir = when (direction) {
            TurnDirection.PREVIOUS -> velocityPxPerSec
            TurnDirection.NEXT -> -velocityPxPerSec
        }
        val velocityAgainst = -velocityInDir
        if (velocityInDir >= flingVelocityPxPerSec) return true
        return clampedProgress >= COMMIT_PROGRESS && velocityAgainst < reverseCancelVelocityPxPerSec
    }

    fun settleDurationMs(
        currentOffsetPx: Float,
        targetOffsetPx: Float,
        pageWidthPx: Float,
        baseDurationMs: Int = BASE_DURATION_MS,
    ): Int {
        if (pageWidthPx <= 0f || baseDurationMs <= 0) return 0
        val distance = abs(targetOffsetPx - currentOffsetPx)
        if (distance < 0.5f) return 0
        val minMs = minOf(MIN_SETTLE_MS, baseDurationMs)
        return (baseDurationMs * distance / pageWidthPx).toInt().coerceIn(minMs, baseDurationMs)
    }

    /**
     * Smooth cubic ease-out curve for finger-release settle animations at 120Hz.
     */
    fun easeOutCubic(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv
    }
}

/**
 * Broad, translucent soft shadow metrics for Cover page-turn physics.
 */
object CoverShadowPolicy {
    const val SHADOW_COLOR_ARGB: Int = 0x30111111
    const val SHADOW_WIDTH_DP: Float = 32f
    const val MAX_UNDER_PAGE_DIM_ALPHA: Float = 0.06f

    fun edgePx(direction: TurnDirection, offsetPx: Float, pageWidthPx: Float): Float =
        when (direction) {
            TurnDirection.PREVIOUS -> offsetPx
            TurnDirection.NEXT -> pageWidthPx + offsetPx
        }

    fun shadowAlphaScale(progress: Float): Float =
        (1f - progress.coerceIn(0f, 1f)).coerceIn(0f, 1f)

    fun underPageDimAlpha(progress: Float): Float =
        shadowAlphaScale(progress) * MAX_UNDER_PAGE_DIM_ALPHA
}

/**
 * Visual shadow peak colors for lightweight GPU-only simulated page curl (zero readback).
 */
object CurlVisualPolicy {
    const val BACK_SHADOW_DARK_ARGB: Int = 0x99111111.toInt()
    const val FRONT_SHADOW_DARK_ARGB: Int = 0x4D111111.toInt()
    const val FOLD_SHADOW_DARK_ARGB: Int = 0x73333333.toInt()
}

/**
 * Mutable, pre-allocated curl frame buffer so 120Hz `onDraw` performs strictly zero allocations.
 */
class MutablePageCurlFrame {
    var valid: Boolean = false
    var touchX: Float = 0f
    var touchY: Float = 0f
    var cornerX: Float = 0f
    var cornerY: Float = 0f
    var control1X: Float = 0f
    var control1Y: Float = 0f
    var control2X: Float = 0f
    var control2Y: Float = 0f
    var start1X: Float = 0f
    var start1Y: Float = 0f
    var start2X: Float = 0f
    var start2Y: Float = 0f
    var end1X: Float = 0f
    var end1Y: Float = 0f
    var end2X: Float = 0f
    var end2Y: Float = 0f
    var vertex1X: Float = 0f
    var vertex1Y: Float = 0f
    var vertex2X: Float = 0f
    var vertex2Y: Float = 0f
    var degrees: Float = 0f
    var touchToCornerDistance: Float = 0f
    var mirrorScaleX: Float = 1f
    var mirrorSkewX: Float = 0f
    var mirrorSkewY: Float = 0f
    var mirrorScaleY: Float = 1f
    var mirrorTranslateX: Float = 0f
    var mirrorTranslateY: Float = 0f

    private fun finiteAll(): Boolean =
        touchX.isFinite() && touchY.isFinite() &&
            cornerX.isFinite() && cornerY.isFinite() &&
            control1X.isFinite() && control1Y.isFinite() &&
            control2X.isFinite() && control2Y.isFinite() &&
            start1X.isFinite() && start1Y.isFinite() &&
            start2X.isFinite() && start2Y.isFinite() &&
            end1X.isFinite() && end1Y.isFinite() &&
            end2X.isFinite() && end2Y.isFinite() &&
            vertex1X.isFinite() && vertex1Y.isFinite() &&
            vertex2X.isFinite() && vertex2Y.isFinite() &&
            degrees.isFinite() && touchToCornerDistance.isFinite() &&
            mirrorScaleX.isFinite() && mirrorSkewX.isFinite() &&
            mirrorSkewY.isFinite() && mirrorScaleY.isFinite() &&
            mirrorTranslateX.isFinite() && mirrorTranslateY.isFinite()

    /**
     * Writes the 9-element 3x3 Android [android.graphics.Matrix] values for back-page reflection.
     */
    fun writeMirrorMatrixValues(out: FloatArray) {
        out[0] = mirrorScaleX
        out[1] = mirrorSkewX
        out[2] = mirrorTranslateX
        out[3] = mirrorSkewY
        out[4] = mirrorScaleY
        out[5] = mirrorTranslateY
        out[6] = 0f
        out[7] = 0f
        out[8] = 1f
    }

    internal fun finalizeValidity(): Boolean {
        valid = finiteAll()
        return valid
    }
}

/**
 * Zero-allocation Bezier page-curl geometry calculator (ported from mature R15 simulation math).
 */
object PageCurlGeometry {
    fun dragX(
        direction: TurnDirection,
        rawX: Float,
        pageWidth: Float,
        snapFraction: Float = 0.04f,
    ): Float {
        if (pageWidth <= 0f) return rawX
        val inset = (pageWidth * snapFraction).coerceAtLeast(1f)
        return when (direction) {
            TurnDirection.PREVIOUS -> rawX.coerceIn(inset, pageWidth)
            TurnDirection.NEXT -> rawX.coerceIn(0f, pageWidth - inset)
        }
    }

    fun dragY(currentY: Float, pageHeight: Float): Float {
        if (pageHeight <= 0f) return currentY
        val minY = (pageHeight * 0.08f).coerceAtLeast(1f)
        val maxY = (pageHeight * 0.92f).coerceAtMost((pageHeight - 1f).coerceAtLeast(1f))
        return if (minY >= maxY) {
            currentY.coerceIn(1f, (pageHeight - 1f).coerceAtLeast(1f))
        } else {
            currentY.coerceIn(minY, maxY)
        }
    }

    fun cornerY(capturedY: Float, pageHeight: Float): Float =
        if (capturedY <= pageHeight * 0.5f) 0f else pageHeight

    fun settledX(direction: TurnDirection, committed: Boolean, pageWidth: Float): Float =
        when (direction) {
            TurnDirection.PREVIOUS -> if (committed) pageWidth else -pageWidth
            TurnDirection.NEXT -> if (committed) -pageWidth else pageWidth
        }

    fun settledY(cornerY: Float, pageHeight: Float): Float =
        if (cornerY <= pageHeight * 0.5f) 1f else (pageHeight - 1f).coerceAtLeast(1f)

    fun programmaticStartX(direction: TurnDirection, pageWidth: Float): Float =
        when (direction) {
            TurnDirection.PREVIOUS -> pageWidth * 0.06f
            TurnDirection.NEXT -> pageWidth * 0.92f
        }

    fun programmaticStartY(sourceY: Float, pageHeight: Float): Float =
        if (sourceY <= pageHeight * 0.5f) {
            (pageHeight * 0.12f).coerceAtLeast(1f)
        } else {
            (pageHeight * 0.88f).coerceAtMost((pageHeight - 1f).coerceAtLeast(1f))
        }

    /**
     * Populates [out] with curl geometry without allocating any temporary objects.
     * Returns `true` when [out] contains a valid drawable fold.
     */
    fun calculateInto(
        width: Float,
        height: Float,
        inputX: Float,
        inputY: Float,
        lockedCornerX: Float,
        lockedCornerY: Float,
        out: MutablePageCurlFrame,
    ): Boolean {
        out.valid = false
        if (width <= 0f || height <= 0f) return false

        val cornerX = lockedCornerX
        val cornerY = lockedCornerY

        val minMarginY = minOf(1f, height * 0.01f).coerceAtLeast(0.1f)
        var clampedY = inputY.coerceIn(minMarginY, (height - minMarginY).coerceAtLeast(minMarginY))
        if (abs(clampedY - cornerY) < minMarginY) {
            clampedY = if (cornerY <= height * 0.5f) {
                minMarginY
            } else {
                (height - minMarginY).coerceAtLeast(minMarginY)
            }
        }
        var touchX = if (inputX < 0f || inputX > width) inputX else inputX.coerceIn(0.1f, width - 0.1f)
        var touchY = clampedY

        fun computeControl1X(tx: Float, ty: Float): Float {
            val midX = (tx + cornerX) * 0.5f
            val midY = (ty + cornerY) * 0.5f
            val rawDx = cornerX - midX
            val dx = if (abs(rawDx) < 0.0001f) 0.0001f else rawDx
            val dy = cornerY - midY
            return midX - dy * dy / dx
        }

        fun computeControl2Y(tx: Float, ty: Float): Float {
            val midX = (tx + cornerX) * 0.5f
            val midY = (ty + cornerY) * 0.5f
            val rawDy = cornerY - midY
            val dy = if (abs(rawDy) < 0.0001f) 0.1f else rawDy
            val dx = cornerX - midX
            return midY - dx * dx / dy
        }

        var c1x = computeControl1X(touchX, touchY)
        var c2y = computeControl2Y(touchX, touchY)
        var s1x = c1x - (cornerX - c1x) * 0.5f

        if (touchX > 0f && touchX < width && (s1x < 0f || s1x > width)) {
            if (s1x < 0f) s1x = width - s1x
            val f1 = abs(cornerX - touchX).coerceAtLeast(0.1f)
            val f2 = width * f1 / s1x
            val adjustedX = abs(cornerX - f2)
            val f3 = abs(cornerX - adjustedX) * abs(cornerY - touchY) / f1
            touchX = adjustedX
            touchY = abs(cornerY - f3)
            c1x = computeControl1X(touchX, touchY)
            c2y = computeControl2Y(touchX, touchY)
            s1x = c1x - (cornerX - c1x) * 0.5f
        }

        val c1y = cornerY
        val c2x = cornerX
        val s1y = cornerY
        val s2x = cornerX
        val s2y = c2y - (cornerY - c2y) * 0.5f

        val e1 = intersect(touchX, touchY, c1x, c1y, s1x, s1y, s2x, s2y) ?: return false
        val e1x = e1.first
        val e1y = e1.second
        val e2 = intersect(touchX, touchY, c2x, c2y, s1x, s1y, s2x, s2y) ?: return false
        val e2x = e2.first
        val e2y = e2.second

        out.touchX = touchX
        out.touchY = touchY
        out.cornerX = cornerX
        out.cornerY = cornerY
        out.control1X = c1x
        out.control1Y = c1y
        out.control2X = c2x
        out.control2Y = c2y
        out.start1X = s1x
        out.start1Y = s1y
        out.start2X = s2x
        out.start2Y = s2y
        out.end1X = e1x
        out.end1Y = e1y
        out.end2X = e2x
        out.end2Y = e2y
        out.vertex1X = (s1x + 2f * c1x + e1x) * 0.25f
        out.vertex1Y = (2f * c1y + s1y + e1y) * 0.25f
        out.vertex2X = (s2x + 2f * c2x + e2x) * 0.25f
        out.vertex2Y = (2f * c2y + s2y + e2y) * 0.25f
        out.touchToCornerDistance = hypot((touchX - cornerX).toDouble(), (touchY - cornerY).toDouble()).toFloat()
        out.degrees = (atan2((c1x - cornerX).toDouble(), (c2y - cornerY).toDouble()) * 180.0 / PI).toFloat()

        val dist = hypot((cornerX - c1x).toDouble(), (c2y - cornerY).toDouble()).toFloat().coerceAtLeast(0.0001f)
        val f8 = (cornerX - c1x) / dist
        val f9 = (c2y - cornerY) / dist
        val sx = 1f - 2f * f9 * f9
        val skew = 2f * f8 * f9
        val sy = 1f - 2f * f8 * f8
        out.mirrorScaleX = sx
        out.mirrorSkewX = skew
        out.mirrorSkewY = skew
        out.mirrorScaleY = sy
        out.mirrorTranslateX = c1x - (sx * c1x + skew * c1y)
        out.mirrorTranslateY = c1y - (skew * c1x + sy * c1y)

        return out.finalizeValidity()
    }

    private fun intersect(
        p1x: Float,
        p1y: Float,
        p2x: Float,
        p2y: Float,
        p3x: Float,
        p3y: Float,
        p4x: Float,
        p4y: Float,
    ): FloatPair? {
        val dx1 = p2x - p1x
        val dx2 = p4x - p3x
        if (abs(dx1) < 0.0001f || abs(dx2) < 0.0001f) return null
        val a1 = (p2y - p1y) / dx1
        val b1 = p1y - a1 * p1x
        val a2 = (p4y - p3y) / dx2
        val b2 = p3y - a2 * p3x
        if (abs(a1 - a2) < 0.0001f) return null
        val x = (b2 - b1) / (a1 - a2)
        // Return packed pair via thread-local scratch to guarantee zero GC in onDraw.
        val scratch = INTERSECT_SCRATCH
        scratch.first = x
        scratch.second = a1 * x + b1
        return scratch
    }

    private class FloatPair(var first: Float = 0f, var second: Float = 0f)

    // Note: calculateInto is strictly called on the UI main thread inside MixReadPageView.
    private val INTERSECT_SCRATCH = FloatPair()
}

/**
 * Scroll offset resolver that carries overflow smoothly across page/chapter boundaries.
 * Pure Kotlin for deterministic unit testing.
 */
data class ScrollStepResult(
    val pageDelta: Int,
    val offsetY: Float,
    val hitBoundary: Boolean,
)

object ScrollCarryOverPolicy {
    /**
     * Resolves a continuous vertical [rawOffsetY] relative to the current page of height [currentHeightPx].
     * Negative offset means scrolled down past the top of current page (revealing [nextHeightPx]).
     * Positive offset means pulled down past the top of current page (revealing [prevHeightPx]).
     */
    fun resolve(
        rawOffsetY: Float,
        currentHeightPx: Float,
        prevHeightPx: Float?,
        nextHeightPx: Float?,
    ): ScrollStepResult {
        if (currentHeightPx <= 0f) return ScrollStepResult(0, 0f, hitBoundary = true)
        var offset = rawOffsetY
        if (offset <= -currentHeightPx) {
            return if (nextHeightPx != null && nextHeightPx > 0f) {
                ScrollStepResult(pageDelta = +1, offsetY = offset + currentHeightPx, hitBoundary = false)
            } else {
                ScrollStepResult(pageDelta = 0, offsetY = -currentHeightPx * 0.0f, hitBoundary = true)
            }
        }
        if (offset > 0f) {
            return if (prevHeightPx != null && prevHeightPx > 0f) {
                ScrollStepResult(pageDelta = -1, offsetY = offset - prevHeightPx, hitBoundary = false)
            } else {
                ScrollStepResult(pageDelta = 0, offsetY = 0f, hitBoundary = true)
            }
        }
        return ScrollStepResult(pageDelta = 0, offsetY = offset, hitBoundary = false)
    }
}
