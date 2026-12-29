package io.mixread.reader.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTurnPhysicsTest {

    @Test
    fun `tap zone splits viewport into left previous, center menu, right next`() {
        assertEquals(TapZone.PREVIOUS, TapZonePolicy.classify(100f, 1080f))
        assertEquals(TapZone.MENU, TapZonePolicy.classify(540f, 1080f))
        assertEquals(TapZone.NEXT, TapZonePolicy.classify(980f, 1080f))
        assertEquals(TapZone.MENU, TapZonePolicy.classify(0f, 0f))

        // Left-hand mode mirrors left/right while keeping center menu and zero-width guard
        assertEquals(TapZone.NEXT, TapZonePolicy.classify(100f, 1080f, leftHandMode = true))
        assertEquals(TapZone.MENU, TapZonePolicy.classify(540f, 1080f, leftHandMode = true))
        assertEquals(TapZone.PREVIOUS, TapZonePolicy.classify(980f, 1080f, leftHandMode = true))
        assertEquals(TapZone.MENU, TapZonePolicy.classify(0f, 0f, leftHandMode = true))
    }

    @Test
    fun `chrome menu band detects top bottom edges and clamps on tiny screens`() {
        assertTrue(TapZonePolicy.isChromeMenuBand(0f, 2400f, 144f, 132f))
        assertTrue(TapZonePolicy.isChromeMenuBand(144f, 2400f, 144f, 132f))
        assertFalse(TapZonePolicy.isChromeMenuBand(145f, 2400f, 144f, 132f))
        assertFalse(TapZonePolicy.isChromeMenuBand(1200f, 2400f, 144f, 132f))
        assertFalse(TapZonePolicy.isChromeMenuBand(2267f, 2400f, 144f, 132f))
        assertTrue(TapZonePolicy.isChromeMenuBand(2268f, 2400f, 144f, 132f))
        assertTrue(TapZonePolicy.isChromeMenuBand(2400f, 2400f, 144f, 132f))

        // Tiny screen clamps each band to 25% of height
        assertTrue(TapZonePolicy.isChromeMenuBand(50f, 200f, 180f, 180f))
        assertFalse(TapZonePolicy.isChromeMenuBand(100f, 200f, 180f, 180f))
        assertTrue(TapZonePolicy.isChromeMenuBand(150f, 200f, 180f, 180f))

        // Zero height safely returns false
        assertFalse(TapZonePolicy.isChromeMenuBand(0f, 0f, 144f, 132f))
    }

    @Test
    fun `vertical swipe resolves up down fling jitter and reverse cancel`() {
        assertEquals(
            VerticalSwipeDirection.UP,
            PageTurnCommitPolicy.resolveVerticalSwipeDirection(-150f, -200f, 120f, 1350f),
        )
        assertEquals(
            VerticalSwipeDirection.DOWN,
            PageTurnCommitPolicy.resolveVerticalSwipeDirection(150f, 200f, 120f, 1350f),
        )
        // Quick short flick commits by velocity
        assertEquals(
            VerticalSwipeDirection.UP,
            PageTurnCommitPolicy.resolveVerticalSwipeDirection(-60f, -1500f, 120f, 1350f),
        )
        assertEquals(
            VerticalSwipeDirection.DOWN,
            PageTurnCommitPolicy.resolveVerticalSwipeDirection(60f, 1500f, 120f, 1350f),
        )
        // Small jitter ignored
        assertEquals(
            null,
            PageTurnCommitPolicy.resolveVerticalSwipeDirection(-30f, -200f, 120f, 1350f),
        )
        // Reversed velocity cancels turn
        assertEquals(
            null,
            PageTurnCommitPolicy.resolveVerticalSwipeDirection(-160f, 800f, 120f, 1350f),
        )
        assertEquals(
            null,
            PageTurnCommitPolicy.resolveVerticalSwipeDirection(160f, -800f, 120f, 1350f),
        )
    }

    @Test
    fun `cover shadow policy computes edges and smooth fade to zero`() {
        assertEquals(720f, CoverShadowPolicy.edgePx(TurnDirection.NEXT, -360f, 1080f), 0f)
        assertEquals(360f, CoverShadowPolicy.edgePx(TurnDirection.PREVIOUS, 360f, 1080f), 0f)
        assertEquals(1f, CoverShadowPolicy.shadowAlphaScale(0f), 0.001f)
        assertEquals(0.5f, CoverShadowPolicy.shadowAlphaScale(0.5f), 0.001f)
        assertEquals(0f, CoverShadowPolicy.shadowAlphaScale(1f), 0.001f)
        assertEquals(0.06f, CoverShadowPolicy.underPageDimAlpha(0f), 0.001f)
        assertEquals(0f, CoverShadowPolicy.underPageDimAlpha(1f), 0.001f)
    }

    @Test
    fun `commit policy handles fling velocity, progress threshold, and reverse cancel`() {
        // Fast fling commits even with small drag progress
        assertTrue(
            PageTurnCommitPolicy.shouldCommit(
                direction = TurnDirection.NEXT,
                progress = 0.05f,
                velocityPxPerSec = -2500f,
                flingVelocityPxPerSec = 1500f,
                reverseCancelVelocityPxPerSec = 800f,
                canTurn = true,
            ),
        )
        // Reverse swipe cancels even past 25% threshold
        assertFalse(
            PageTurnCommitPolicy.shouldCommit(
                direction = TurnDirection.NEXT,
                progress = 0.5f,
                velocityPxPerSec = 1200f,
                flingVelocityPxPerSec = 1500f,
                reverseCancelVelocityPxPerSec = 800f,
                canTurn = true,
            ),
        )
        // Blocked at book boundary
        assertFalse(
            PageTurnCommitPolicy.shouldCommit(
                direction = TurnDirection.PREVIOUS,
                progress = 0.9f,
                velocityPxPerSec = 3000f,
                flingVelocityPxPerSec = 1500f,
                reverseCancelVelocityPxPerSec = 800f,
                canTurn = false,
            ),
        )
    }

    @Test
    fun `curl geometry writes valid finite frame without throwing across corners`() {
        val frame = MutablePageCurlFrame()
        val okNext = PageCurlGeometry.calculateInto(
            width = 1080f,
            height = 2400f,
            inputX = 720f,
            inputY = 1800f,
            lockedCornerX = 1080f,
            lockedCornerY = 2400f,
            out = frame,
        )
        assertTrue(okNext)
        assertTrue(frame.valid)
        assertTrue(frame.touchToCornerDistance > 0f)

        val mirror = FloatArray(9)
        frame.writeMirrorMatrixValues(mirror)
        assertTrue(mirror.all(Float::isFinite))
        assertEquals(1f, mirror[8], 0f)

        // Degenerate zero-size viewport safely returns false
        assertFalse(
            PageCurlGeometry.calculateInto(0f, 2400f, 100f, 100f, 0f, 2400f, frame),
        )
        assertFalse(frame.valid)
    }

    @Test
    fun `scroll carry-over advances to next page or clamps cleanly at end`() {
        val next = ScrollCarryOverPolicy.resolve(
            rawOffsetY = -2500f,
            currentHeightPx = 2400f,
            prevHeightPx = 2400f,
            nextHeightPx = 2400f,
        )
        assertEquals(1, next.pageDelta)
        assertEquals(-100f, next.offsetY, 0.001f)
        assertFalse(next.hitBoundary)

        val endClamped = ScrollCarryOverPolicy.resolve(
            rawOffsetY = -2500f,
            currentHeightPx = 2400f,
            prevHeightPx = 2400f,
            nextHeightPx = null,
        )
        assertEquals(0, endClamped.pageDelta)
        assertEquals(0f, endClamped.offsetY, 0.001f)
        assertTrue(endClamped.hitBoundary)

        val startClamped = ScrollCarryOverPolicy.resolve(
            rawOffsetY = 120f,
            currentHeightPx = 2400f,
            prevHeightPx = null,
            nextHeightPx = 2400f,
        )
        assertEquals(0, startClamped.pageDelta)
        assertEquals(0f, startClamped.offsetY, 0.001f)
        assertTrue(startClamped.hitBoundary)
    }
}
