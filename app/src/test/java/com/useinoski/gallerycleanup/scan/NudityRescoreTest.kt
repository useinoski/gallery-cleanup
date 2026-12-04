package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.model.InMemoryScanStore
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.settings.MemoryReviewSettings
import com.useinoski.gallerycleanup.settings.NudityStrictness
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class NudityRescoreTest {
    private val pipeline = setOf(
        "marqo-nsfw-384|marqo-v1",
        "mlkit-face-count|face-v1",
        FlagPolicy.VIDEO_RULE,
        FlagPolicy.AUDIO_RULE,
        FlagPolicy.NONE,
    )

    @Test
    fun anUnchangedSettingKeepsTheNormalRescan() = runTest {
        val settings = MemoryReviewSettings()
        val rescore = NudityRescore(settings)
        assertEquals(pipeline, rescore.rescanVersions(pipeline))
        assertEquals(FlagPolicy.BALANCED, rescore.thresholds)
    }

    @Test
    fun aChangedSettingRescoresEveryPhotoAndRecordsTheLevelOnCompletion() = runTest {
        val settings = MemoryReviewSettings(strictness = NudityStrictness.Strict)
        val rescore = NudityRescore(settings)
        // Only the video and audio rules stay current, so every image row is outdated.
        assertEquals(setOf(FlagPolicy.VIDEO_RULE, FlagPolicy.AUDIO_RULE), rescore.rescanVersions(pipeline))
        assertEquals(FlagPolicy.thresholds(NudityStrictness.Strict), rescore.thresholds)

        val runs = InMemoryScanStore()
        runs.saveRun(runs.readRun().copy(phase = ScanPhase.Completed))
        rescore.afterRescan(runs)
        assertEquals(NudityStrictness.Strict, settings.scoredNudityStrictness())
        assertEquals(pipeline, NudityRescore(settings).rescanVersions(pipeline))
    }

    @Test
    fun anUnfinishedPassKeepsTheOldLevelSoTheNextScanTriesAgain() = runTest {
        for (phase in listOf(ScanPhase.Cancelled, ScanPhase.Failed, ScanPhase.AccessRevoked, ScanPhase.Running)) {
            val settings = MemoryReviewSettings(strictness = NudityStrictness.Relaxed)
            val runs = InMemoryScanStore()
            runs.saveRun(runs.readRun().copy(phase = phase))
            NudityRescore(settings).afterRescan(runs)
            assertEquals(phase.name, NudityStrictness.Balanced, settings.scoredNudityStrictness())
        }
    }

    @Test
    fun aChangeDuringAPassRecordsTheLevelThatPassUsed() = runTest {
        val settings = MemoryReviewSettings(strictness = NudityStrictness.Strict)
        val rescore = NudityRescore(settings)
        settings.setNudityStrictness(NudityStrictness.Relaxed)
        val runs = InMemoryScanStore()
        runs.saveRun(runs.readRun().copy(phase = ScanPhase.Completed))
        rescore.afterRescan(runs)
        assertEquals(NudityStrictness.Strict, settings.scoredNudityStrictness())
        // The next pass sees Relaxed != Strict and rescans again.
        assertEquals(
            setOf(FlagPolicy.VIDEO_RULE, FlagPolicy.AUDIO_RULE),
            NudityRescore(settings).rescanVersions(pipeline),
        )
    }
}
