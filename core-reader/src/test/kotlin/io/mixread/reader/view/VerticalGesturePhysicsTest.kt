package io.mixread.reader.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VerticalGesturePhysicsTest {

    @Test
    fun rubberBandOffsetIsMonotonicAndAsymptoticallyBounded() {
        val maxPull = 100f
        val small = VerticalGesturePhysics.rubberBandOffset(30f, maxPull)
        val medium = VerticalGesturePhysics.rubberBandOffset(120f, maxPull)
        val huge = VerticalGesturePhysics.rubberBandOffset(5_000f, maxPull)

        assertTrue(small > 0f && medium > small && huge > medium)
        assertTrue(huge < maxPull)
        assertEquals(-medium, VerticalGesturePhysics.rubberBandOffset(-120f, maxPull), 0.001f)
        assertEquals(0f, VerticalGesturePhysics.rubberBandOffset(0f, maxPull), 0.001f)
    }

    @Test
    fun shouldCommitBookmarkPullHonorsThresholdAndFling() {
        assertFalse(
            VerticalGesturePhysics.shouldCommitBookmarkPull(
                dampedOffsetPx = 30f,
                velocityYPxPerSec = 100f,
                pullDown = true,
                thresholdPx = 100f,
                minFlingVelocityPx = 600f,
            ),
        )
        assertTrue(
            VerticalGesturePhysics.shouldCommitBookmarkPull(
                dampedOffsetPx = 102f,
                velocityYPxPerSec = 0f,
                pullDown = true,
                thresholdPx = 100f,
                minFlingVelocityPx = 600f,
            ),
        )
        assertTrue(
            VerticalGesturePhysics.shouldCommitBookmarkPull(
                dampedOffsetPx = 50f,
                velocityYPxPerSec = 700f,
                pullDown = true,
                thresholdPx = 100f,
                minFlingVelocityPx = 600f,
            ),
        )
        // Reverse velocity cancels even past threshold
        assertFalse(
            VerticalGesturePhysics.shouldCommitBookmarkPull(
                dampedOffsetPx = 105f,
                velocityYPxPerSec = -500f,
                pullDown = true,
                thresholdPx = 100f,
                minFlingVelocityPx = 600f,
            ),
        )
        // Upward bookmark pull
        assertTrue(
            VerticalGesturePhysics.shouldCommitBookmarkPull(
                dampedOffsetPx = -102f,
                velocityYPxPerSec = -100f,
                pullDown = false,
                thresholdPx = 100f,
                minFlingVelocityPx = 600f,
            ),
        )
    }

    @Test
    fun shouldCommitVerticalTurnHandlesForwardBackwardAndBoundaries() {
        assertTrue(
            VerticalGesturePhysics.shouldCommitVerticalTurn(
                offsetPx = -400f,
                pageHeightPx = 2000f,
                velocityYPxPerSec = 0f,
                direction = TurnDirection.NEXT,
                minFlingVelocityPx = 600f,
                canTurn = true,
            ),
        )
        assertFalse(
            VerticalGesturePhysics.shouldCommitVerticalTurn(
                offsetPx = -400f,
                pageHeightPx = 2000f,
                velocityYPxPerSec = 0f,
                direction = TurnDirection.NEXT,
                minFlingVelocityPx = 600f,
                canTurn = false,
            ),
        )
        assertTrue(
            VerticalGesturePhysics.shouldCommitVerticalTurn(
                offsetPx = 80f,
                pageHeightPx = 2000f,
                velocityYPxPerSec = 900f,
                direction = TurnDirection.PREVIOUS,
                minFlingVelocityPx = 600f,
                canTurn = true,
            ),
        )
        assertTrue(abs(VerticalGesturePhysics.bookmarkPullProgress(50f, 100f) - 0.5f) < 0.001f)
    }

    @Test
    fun pageStyleCacheHashChangesWhenBookmarkAccentChanges() {
        val base = MixReadPageStyle.lightPaper()
        val changed = base.copy(bookmarkAccentColorArgb = 0xFF336699.toInt())
        assertNotEquals(base.computeCacheHash(), changed.computeCacheHash())
    }
}
