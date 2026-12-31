package com.useinoski.gallerycleanup.review

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomTest {
    private val view = Size(1000f, 2000f)

    /** Fits at 1000 x 500, with black above and below. */
    private val wide = Size(2000f, 1000f)

    @Test
    fun aPhotoThatIsNotZoomedCannotBeMoved() {
        val moved = Zoom().by(1f, Offset(300f, -200f), Offset.Zero, view, wide)
        assertEquals(1f, moved.scale)
        // The distance, because -0 and 0 are not equal.
        assertEquals(0f, moved.offset.getDistance())
    }

    @Test
    fun zoomStaysBetweenTheWholePhotoAndFiveTimes() {
        assertEquals(1f, Zoom().by(0.2f, Offset.Zero, Offset.Zero, view, wide).scale)
        assertEquals(5f, Zoom().by(50f, Offset.Zero, Offset.Zero, view, wide).scale)
    }

    @Test
    fun thePointUnderTheFingersStaysUnderThem() {
        val at = Offset(100f, 0f)
        val zoomed = Zoom().by(2f, Offset.Zero, at, view, wide)
        // The photo point that was at `at` is drawn at point * scale + offset.
        assertEquals(at.x, at.x * zoomed.scale + zoomed.offset.x, 0.01f)
    }

    @Test
    fun aZoomedPhotoStopsAtItsOwnEdge() {
        val far = Zoom().by(2f, Offset(9000f, 9000f), Offset.Zero, view, wide)
        // 2000 wide in a 1000 view: 500 each way. 1000 high in 2000: no room.
        assertEquals(Offset(500f, 0f), far.offset)
        // Zooming back out brings it back to the middle.
        assertEquals(Zoom(), far.by(0.1f, Offset.Zero, Offset.Zero, view, wide))
    }

    @Test
    fun nothingHappensBeforeTheSizesAreKnown() {
        assertEquals(Zoom(), Zoom().by(2f, Offset.Zero, Offset.Zero, Size.Zero, wide))
        assertEquals(Zoom(), Zoom().by(2f, Offset.Zero, Offset.Zero, view, Size.Zero))
    }
}
