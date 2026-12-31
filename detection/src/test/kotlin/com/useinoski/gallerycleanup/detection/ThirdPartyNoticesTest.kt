package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.anime.AnimeVersions
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingVersions
import com.useinoski.gallerycleanup.detection.music.MusicDetector
import com.useinoski.gallerycleanup.detection.music.MusicInstrumentHead
import com.useinoski.gallerycleanup.detection.nsfw.NsfwVersions
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyNoticesTest {
    @Test
    fun assetMatchesTheComponentsTheAppCanShow() {
        val text = File("src/main/assets/${ThirdPartyNotices.ASSET_PATH}").readText()
        ThirdPartyNotices.components.forEach { component ->
            assertTrue(text.contains(component.name))
            assertTrue(text.contains(component.url))
            assertTrue(text.contains(component.license))
        }
        assertTrue(text.contains("Apache License"))
        assertTrue(text.contains("Version 2.0, January 2004"))
        assertTrue(text.contains(NsfwVersions.SHA256))
        assertTrue(text.contains(AnimeVersions.SHA256))
        assertTrue(text.contains(AnimeVersions.ASSET_NAME))
        assertTrue(text.contains("No face is identified"))
        assertTrue(text.contains(AlcoholGamblingVersions.MODEL_SHA256))
        assertTrue(text.contains(MusicDetector.SHA256))
        assertTrue(text.contains(MusicInstrumentHead.ASSET_NAME))
        assertEquals(7, ThirdPartyNotices.components.size)
    }
}
