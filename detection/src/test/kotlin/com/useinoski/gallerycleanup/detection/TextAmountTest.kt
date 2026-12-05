package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.text.TextAmount
import org.junit.Assert.assertEquals
import org.junit.Test

class TextAmountTest {
    @Test
    fun areaIsTheShareOfThePictureCoveredByTextBlocks() {
        val boxes = listOf(TextAmount.Box(0, 0, 50, 20), TextAmount.Box(0, 50, 100, 60))
        assertEquals(0.2f, TextAmount.areaShare(boxes, 100, 100), 1e-6f)
    }

    @Test
    fun boxesAreClippedAndTheTotalIsCapped() {
        assertEquals(0.5f, TextAmount.areaShare(listOf(TextAmount.Box(-50, 0, 50, 100)), 100, 100), 1e-6f)
        val many = List(5) { TextAmount.Box(0, 0, 100, 100) }
        assertEquals(1f, TextAmount.areaShare(many, 100, 100), 0f)
        assertEquals(0f, TextAmount.areaShare(listOf(TextAmount.Box(10, 10, 5, 5)), 100, 100), 0f)
    }

    @Test
    fun onlyLettersAndDigitsCountAndTheCountIsCapped() {
        assertEquals(6, TextAmount.letterCount("Hi! 1234 ..."))
        assertEquals(TextAmount.MAX_CHARS, TextAmount.letterCount("a".repeat(5_000)))
    }

    @Test
    fun scoresCarryBothKeys() {
        val scores = TextAmount.scores(emptyList(), "", 10, 10)
        assertEquals(setOf(TextAmount.TEXT_AREA, TextAmount.TEXT_CHARS), scores.keys)
        assertEquals(TextAmount.version(1280), "mlkit-text-recognition-latin-16.0.1-bundled-amount-v1-long1280")
    }
}
