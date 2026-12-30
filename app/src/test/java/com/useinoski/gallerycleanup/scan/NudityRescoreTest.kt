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
        // Only the audio rule stays current, so every photo and video row is outdated.
        assertEquals(setOf(FlagPolicy.AUDIO_RULE), rescore.rescanVersions(pipeline))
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
            setOf(FlagPolicy.AUDIO_RULE),
            NudityRescore(settings).rescanVersions(pipeline),
        )
    }

    @Test
    fun aPhotoRulesBumpRescoresEveryPhotoOnceAndIsRecordedOnCompletion() = runTest {
        val settings = MemoryReviewSettings(scoredPhotoRules = FlagPolicy.PHOTO_RULES_VERSION - 1)
        val rescore = NudityRescore(settings)
        assertEquals(setOf(FlagPolicy.AUDIO_RULE), rescore.rescanVersions(pipeline))
        assertEquals(FlagPolicy.BALANCED, rescore.thresholds)

        val cancelled = InMemoryScanStore()
        cancelled.saveRun(cancelled.readRun().copy(phase = ScanPhase.Cancelled))
        rescore.afterRescan(cancelled)
        assertEquals(FlagPolicy.PHOTO_RULES_VERSION - 1, settings.scoredPhotoRulesVersion())

        val runs = InMemoryScanStore()
        runs.saveRun(runs.readRun().copy(phase = ScanPhase.Completed))
        rescore.afterRescan(runs)
        assertEquals(FlagPolicy.PHOTO_RULES_VERSION, settings.scoredPhotoRulesVersion())
        assertEquals(pipeline, NudityRescore(settings).rescanVersions(pipeline))
    }

    @Test
    fun theFirstScanScoresNothingTwice() = runTest {
        // What a fresh install reports: rules version 1, and a level the user
        // may already have changed in Settings before the first scan.
        val settings = MemoryReviewSettings(strictness = NudityStrictness.Strict, scoredPhotoRules = 1)
        NudityRescore.recordCurrentLevels(settings)
        val rescore = NudityRescore(settings)
        assertEquals(pipeline, rescore.rescanVersions(pipeline))
        assertEquals(FlagPolicy.thresholds(NudityStrictness.Strict), rescore.thresholds)
    }

    @Test
    fun aChangeWhileTheFirstScanIsStoppedStillRescores() = runTest {
        val settings = MemoryReviewSettings(scoredPhotoRules = 1)
        NudityRescore.recordCurrentLevels(settings)
        // The first scan stored some rows and was cancelled. Then the user picks Strict.
        settings.setNudityStrictness(NudityStrictness.Strict)
        assertEquals(setOf(FlagPolicy.AUDIO_RULE), NudityRescore(settings).rescanVersions(pipeline))
    }
}
