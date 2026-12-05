package com.useinoski.gallerycleanup.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubblePositionsTest {
    @Test
    fun oneBubblePerItemAndTheSamePictureEveryTime() {
        assertEquals(0, bubblePositions(0).size)
        assertEquals(5, bubblePositions(5).size)
        assertEquals(bubblePositions(5), bubblePositions(5))
    }

    @Test
    fun bubblesStayInTheRightPartOfTheHeader() {
        bubblePositions(18).forEach { bubble ->
            assertTrue(bubble.x in 0.6f..0.95f)
            assertTrue(bubble.y in 0.18f..0.73f)
        }
    }
}
