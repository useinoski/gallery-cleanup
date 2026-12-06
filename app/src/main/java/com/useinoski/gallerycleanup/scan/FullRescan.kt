package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.model.ScanStore
import com.useinoski.gallerycleanup.prefs.FullRescanState
import com.useinoski.gallerycleanup.prefs.FullRescanStore

/**
 * "Rescan everything" from Settings: every list is emptied (kept and trashed
 * choices too, see [requestFullRescan]) and the next scan checks every photo,
 * video and audio file again, from the beginning, with the current models
 * and cutoffs.
 *
 * Normally the walk only pages files MediaStore changed since the last
 * completed pass, and a pass whose library did not change opens nothing.
 * [beforePass] forgets that: it drops the checkpoint and the stored
 * `completedVolumeGeneration`, so [com.useinoski.gallerycleanup.media.LibraryScanner]
 * pages the whole library. Every file goes through [DetectionBatchObserver]
 * again, which replaces each pending row with a fresh result.
 *
 * The review rows were deleted when the user confirmed
 * ([com.useinoski.gallerycleanup.data.RoomScanResultStore.clearResults]), so
 * nothing is kept any more and every file the walk returns gets a new row.
 * Files in the system trash are not returned by MediaStore and get no row;
 * one the user restores later is found as a new file.
 *
 * The walk already classified every file with the current models, so while
 * this is [active] the rescan pass after it should only retry failures.
 * [rescanVersions] then returns the full pipeline set and ignores the
 * reduced set [NudityRescore] or [AnimeRescan] would pass. Those two still
 * record their new level after a completed pass, which is right: the walk
 * used it.
 *
 * The request survives a stop. [beforePass] moves it from
 * [FullRescanState.Requested] to [FullRescanState.Walking] once it has reset
 * the walk, so a pass WorkManager resumes continues from its checkpoint and
 * does not start over. [afterPass] clears it only after a pass reached
 * [ScanPhase.Completed]. A user cancel leaves it set, and the next Scan
 * finishes the job.
 *
 * Read once when the pass opens, like [NudityRescore].
 */
internal class FullRescan(private val store: FullRescanStore) {
    private val state: FullRescanState = store.fullRescanState()

    val active: Boolean = state != FullRescanState.None

    suspend fun beforePass(runs: ScanStore) {
        if (state != FullRescanState.Requested) return
        runs.clearCheckpoint()
        val run = runs.readRun()
        runs.saveRun(run.copy(completedVolumeGeneration = null))
        store.setFullRescanState(FullRescanState.Walking)
    }

    fun rescanVersions(pipeline: Set<String>, reduced: Set<String>): Set<String> =
        if (active) pipeline else reduced

    suspend fun afterPass(runs: ScanStore) {
        if (active && runs.readRun().phase == ScanPhase.Completed) {
            store.setFullRescanState(FullRescanState.None)
        }
    }
}
