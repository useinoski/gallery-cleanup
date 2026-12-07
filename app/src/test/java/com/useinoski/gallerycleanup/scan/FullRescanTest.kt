package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.model.InMemoryScanStore
import com.useinoski.gallerycleanup.model.MediaKey
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.model.ScanCheckpoint
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.prefs.FullRescanState
import com.useinoski.gallerycleanup.prefs.MemoryFullRescanStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings > Rescan everything: the next scan walks the whole library again,
 * even when MediaStore says nothing changed, and every file that is not
 * kept is classified again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FullRescanTest {
    private val pipeline = TEST_MODEL_VERSIONS
    private val reduced = setOf(FlagPolicy.AUDIO_RULE)

    @Test
    fun aRequestedRescanWalksAnUnchangedLibraryAgainAndChecksEveryFile() = runTest {
        val library = ScanMemoryLibrary(
            listOf(
                scannedRow(id = 1, generation = 4),
                scannedRow(id = 2, generation = 4),
                scannedRow(id = 3, generation = 4),
            ),
        )
        val scanStore = InMemoryScanStore()
        val analysis = FakeAnalysisRecords()
        val imageCalls = mutableListOf<Long>()
        val observer = DetectionBatchObserver(analysis, parallelism = 1) { item ->
            imageCalls += item.id
            ImageSignals()
        }
        val requests = MemoryFullRescanStore()
        val scan = LibraryScan {
            val full = FullRescan(requests)
            val rescan = PendingRescan(
                records = analysis,
                runs = scanStore,
                currentModelVersions = full.rescanVersions(pipeline, pipeline),
                resolvePresent = { keys -> keys.mapNotNull { key -> scanStore.storedItem(key) } },
                observer = observer,
            )
            LibraryScan.Pass(
                scanner = testScanner(library, scanStore, observer, generation = 4),
                afterPass = {
                    rescan.afterPass()
                    full.afterPass(scanStore)
                },
                runs = scanStore,
                beforeScan = { full.beforePass(scanStore) },
            )
        }

        scan.run()
        // The library pages newest first, so compare as sets.
        assertEquals(setOf(1L, 2L, 3L), imageCalls.toSet())

        // Nothing changed, so a normal scan opens nothing.
        imageCalls.clear()
        library.scanRequests.clear()
        scan.run()
        assertTrue(library.scanRequests.isEmpty())
        assertTrue(imageCalls.isEmpty())

        // The user kept photo 2, then asked to rescan everything. That
        // empties every list, kept choices included.
        analysis.rows[MediaKey(MediaType.Image, 2)] =
            analysis.rows.getValue(MediaKey(MediaType.Image, 2)).copy(kept = true)
        requestFullRescan(requests, clearResults = { analysis.rows.clear() })
        assertTrue(analysis.rows.isEmpty())
        scan.run()
        assertTrue("the walk starts from the beginning", library.scanRequests.isNotEmpty())
        assertEquals("every file is classified again", setOf(1L, 2L, 3L), imageCalls.toSet())
        assertEquals("each once", 3, imageCalls.size)
        assertEquals(setOf(1L, 2L, 3L), analysis.rows.keys.map { key -> key.id }.toSet())
        assertEquals(ScanPhase.Completed, scanStore.readRun().phase)
        assertEquals(4L, scanStore.readRun().completedVolumeGeneration)
        assertEquals(FullRescanState.None, requests.fullRescanState())

        // Done: the next scan is a normal one again.
        imageCalls.clear()
        library.scanRequests.clear()
        scan.run()
        assertTrue(library.scanRequests.isEmpty())
        assertTrue(imageCalls.isEmpty())
    }

    @Test
    fun beforePassDropsTheCheckpointAndTheCompletedGenerationOnce() = runTest {
        val runs = InMemoryScanStore()
        runs.saveRun(
            runs.readRun().copy(
                phase = ScanPhase.Completed,
                mediaStoreVersion = "v1",
                completedVolumeGeneration = 4,
            ),
        )
        runs.saveCheckpoint(checkpoint())
        val requests = MemoryFullRescanStore(FullRescanState.Requested)

        FullRescan(requests).beforePass(runs)
        assertNull(runs.readCheckpoint())
        assertNull(runs.readRun().completedVolumeGeneration)
        assertEquals("v1", runs.readRun().mediaStoreVersion)
        assertEquals(FullRescanState.Walking, requests.fullRescanState())

        // A pass resumed after a stop keeps its place.
        runs.saveCheckpoint(checkpoint())
        FullRescan(requests).beforePass(runs)
        assertNotNull(runs.readCheckpoint())
    }

    @Test
    fun noRequestLeavesTheWalkAndTheRescanSetAlone() = runTest {
        val runs = InMemoryScanStore()
        runs.saveRun(
            runs.readRun().copy(
                phase = ScanPhase.Completed,
                mediaStoreVersion = "v1",
                completedVolumeGeneration = 4,
            ),
        )
        runs.saveCheckpoint(checkpoint())
        val full = FullRescan(MemoryFullRescanStore())
        full.beforePass(runs)
        assertFalse(full.active)
        assertNotNull(runs.readCheckpoint())
        assertEquals(4L, runs.readRun().completedVolumeGeneration)
        assertEquals(reduced, full.rescanVersions(pipeline, reduced))
    }

    @Test
    fun whileActiveTheRescanPassOnlyRetriesFailures() {
        // The walk already used the new cutoffs and models; a nudity or anime
        // rescore must not classify every photo a second time.
        for (state in listOf(FullRescanState.Requested, FullRescanState.Walking)) {
            assertEquals(pipeline, FullRescan(MemoryFullRescanStore(state)).rescanVersions(pipeline, reduced))
        }
    }

    @Test
    fun anUnfinishedPassKeepsTheRequestSoTheNextScanFinishesIt() = runTest {
        for (phase in listOf(ScanPhase.Cancelled, ScanPhase.Failed, ScanPhase.AccessRevoked, ScanPhase.Running)) {
            val runs = InMemoryScanStore()
            runs.saveRun(runs.readRun().copy(phase = phase))
            val requests = MemoryFullRescanStore(FullRescanState.Walking)
            FullRescan(requests).afterPass(runs)
            assertEquals(phase.name, FullRescanState.Walking, requests.fullRescanState())
        }
    }

    @Test
    fun theListsAreEmptiedBeforeTheRequestIsRecorded() = runTest {
        val requests = MemoryFullRescanStore()
        val order = mutableListOf<String>()
        requestFullRescan(
            requests,
            clearResults = {
                order += "clear:" + requests.fullRescanState().name
            },
        )
        assertEquals(listOf("clear:None"), order)
        assertEquals(FullRescanState.Requested, requests.fullRescanState())
    }

    private fun checkpoint() = ScanCheckpoint(
        type = MediaType.Image,
        dateModified = 10,
        id = 1,
        scanned = 1,
        generationModifiedAfter = null,
        generationModifiedAtMost = 4,
        mediaStoreVersion = "v1",
    )
}
