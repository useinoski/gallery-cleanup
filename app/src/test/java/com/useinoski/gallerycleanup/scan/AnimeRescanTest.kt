package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.detection.anime.AnimeStyleDetector
import com.useinoski.gallerycleanup.model.InMemoryScanStore
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.prefs.AnimeScanStore
import com.useinoski.gallerycleanup.settings.MemoryReviewSettings
import com.useinoski.gallerycleanup.settings.NudityStrictness
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnimeRescanTest {
    private val pipeline = setOf(
        "marqo-nsfw-384|marqo-v1",
        "mlkit-face-count|face-v1",
        "anime-real-cls|anime-v1",
        FlagPolicy.VIDEO_RULE,
        FlagPolicy.AUDIO_RULE,
        FlagPolicy.NONE,
    )

    private class MemoryAnimeStore(var scored: String? = null) : AnimeScanStore {
        override fun scoredAnimeModel(): String? = scored
        override fun markAnimeModelScored(model: String) {
            scored = model
        }
    }

    @Test
    fun rowsFromBeforeTheAnimeCheckAreAllScoredOnceAndThenRecorded() = runTest {
        val store = MemoryAnimeStore(scored = null)
        val rescan = AnimeRescan(store)
        assertEquals(setOf(FlagPolicy.VIDEO_RULE, FlagPolicy.AUDIO_RULE), rescan.rescanVersions(pipeline))

        val runs = InMemoryScanStore()
        runs.saveRun(runs.readRun().copy(phase = ScanPhase.Completed))
        rescan.afterRescan(runs)
        assertEquals(AnimeRescan.CURRENT, store.scored)
        assertEquals(pipeline, AnimeRescan(store).rescanVersions(pipeline))
    }

    @Test
    fun rowsCheckedWithTheOldAnimeRulesAreCheckedAgain() {
        // The first anime build stored the bare model version.
        val store = MemoryAnimeStore(scored = AnimeStyleDetector.MODEL_VERSION)
        assertEquals(setOf(FlagPolicy.VIDEO_RULE, FlagPolicy.AUDIO_RULE), AnimeRescan(store).rescanVersions(pipeline))
    }

    @Test
    fun theCurrentModelKeepsTheNormalRescan() {
        val store = MemoryAnimeStore(scored = AnimeRescan.CURRENT)
        assertEquals(pipeline, AnimeRescan(store).rescanVersions(pipeline))
    }

    @Test
    fun anUnfinishedPassLeavesTheOldModelSoTheNextScanTriesAgain() = runTest {
        for (phase in listOf(ScanPhase.Cancelled, ScanPhase.Failed, ScanPhase.AccessRevoked, ScanPhase.Running)) {
            val store = MemoryAnimeStore(scored = null)
            val runs = InMemoryScanStore()
            runs.saveRun(runs.readRun().copy(phase = phase))
            AnimeRescan(store).afterRescan(runs)
            assertNull(phase.name, store.scored)
        }
    }

    @Test
    fun itKeepsOnlyTheRulesTheCallerStillCountsAsCurrent() {
        val rescan = AnimeRescan(MemoryAnimeStore(scored = "older-anime-model"))
        // A pipeline that no longer writes the video rule keeps only audio.
        assertEquals(setOf(FlagPolicy.AUDIO_RULE), rescan.rescanVersions(pipeline - FlagPolicy.VIDEO_RULE))
        // Composes with a nudity rescore in either order.
        val nudity = NudityRescore(MemoryReviewSettings(strictness = NudityStrictness.Strict))
        assertEquals(
            rescan.rescanVersions(nudity.rescanVersions(pipeline)),
            nudity.rescanVersions(rescan.rescanVersions(pipeline)),
        )
        assertEquals(setOf(FlagPolicy.AUDIO_RULE), rescan.rescanVersions(nudity.rescanVersions(pipeline)))
    }
}
