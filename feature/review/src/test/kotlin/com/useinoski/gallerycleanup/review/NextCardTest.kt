package com.useinoski.gallerycleanup.review

import com.useinoski.gallerycleanup.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextCardTest {
    private val items = (1L..3L).map { id ->
        ReviewItem(id = id, mediaType = MediaType.Image, contentUri = "content://$id", sensitive = false)
    }

    @Test
    fun theFirstUndecidedItemIsNext() {
        assertEquals(1L, nextCard(items, emptySet(), emptySet())?.id)
        assertEquals(2L, nextCard(items, setOf("Image:1"), emptySet())?.id)
        assertEquals(3L, nextCard(items, setOf("Image:1"), setOf("Image:2"))?.id)
    }

    @Test
    fun nothingIsNextWhenEveryItemIsDecided() {
        assertNull(nextCard(items, setOf("Image:1", "Image:3"), setOf("Image:2")))
    }
}
