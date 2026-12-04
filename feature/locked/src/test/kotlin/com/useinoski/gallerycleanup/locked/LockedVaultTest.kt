package com.useinoski.gallerycleanup.locked

import com.useinoski.gallerycleanup.model.MediaType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Plain JVM: [LockedVault] uses only java.io. */
class LockedVaultTest {
    @get:Rule
    val temp = TemporaryFolder()

    private var now = 1_000L
    private var nextId = 0

    private fun vault(root: File = temp.root) = LockedVault(
        root = root,
        clock = { now },
        newId = { "id${nextId++}" },
    )

    private fun source(name: String = "a.jpg", uri: String = "content://media/external/images/media/1") = LockSource(
        mediaType = MediaType.Image,
        displayName = name,
        mimeType = "image/jpeg",
        relativePath = "DCIM/Camera/",
        dateTakenMillis = 42L,
        sourceUri = uri,
    )

    @Test
    fun stagedEntryIsNotListedUntilCommitted() {
        val v = vault()
        val entry = v.stage(source()) { it.write(byteArrayOf(1, 2, 3)) }
        assertTrue(v.list().isEmpty())
        assertEquals(listOf(entry.id), v.staged().map { it.id })

        v.commit(listOf(entry.id))

        val listed = v.list().single()
        assertEquals(entry, listed)
        assertTrue(v.staged().isEmpty())
        assertArrayEquals(byteArrayOf(1, 2, 3), v.dataFile(listed).readBytes())
    }

    @Test
    fun metadataSurvivesARoundTripThroughANewVault() {
        val v = vault()
        val entry = v.stage(source(name = "weird = name: ü.jpg")) { it.write(ByteArray(10)) }
        v.commit(listOf(entry.id))

        val read = vault().list().single()
        assertEquals("weird = name: ü.jpg", read.displayName)
        assertEquals(MediaType.Image, read.mediaType)
        assertEquals("image/jpeg", read.mimeType)
        assertEquals("DCIM/Camera/", read.relativePath)
        assertEquals(42L, read.dateTakenMillis)
        assertEquals(10L, read.sizeBytes)
        assertEquals(1_000L, read.lockedAtMillis)
    }

    @Test
    fun discardRemovesTheStagedCopyAndLeavesCommittedOnesAlone() {
        val v = vault()
        val kept = v.stage(source()) { it.write(1) }
        v.commit(listOf(kept.id))
        val dropped = v.stage(source()) { it.write(2) }

        v.discard(listOf(dropped.id, kept.id))

        assertTrue(v.staged().isEmpty())
        assertEquals(listOf(kept.id), v.list().map { it.id })
        assertFalse(File(temp.root, "staging/${dropped.id}.data").exists())
    }

    @Test
    fun aFailedCopyLeavesNothingBehind() {
        val v = vault()
        try {
            v.stage(source()) { out ->
                out.write(1)
                throw IOException("disk full")
            }
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertTrue(v.staged().isEmpty())
        assertTrue(File(temp.root, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun anEmptyCopyIsRefused() {
        val v = vault()
        try {
            v.stage(source()) { }
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertTrue(v.staged().isEmpty())
    }

    @Test
    fun commitFinishesAHalfDoneCommit() {
        val v = vault()
        val entry = v.stage(source()) { it.write(7) }
        // Crash after the data rename, before the sidecar rename.
        File(temp.root, "items").mkdirs()
        assertTrue(File(temp.root, "staging/${entry.id}.data").renameTo(File(temp.root, "items/${entry.id}.data")))
        assertTrue(v.list().isEmpty())

        v.commit(listOf(entry.id))

        assertEquals(listOf(entry.id), v.list().map { it.id })
    }

    @Test
    fun commitThrowsForACopyThatIsGoneButStillCommitsTheRest() {
        val v = vault()
        val lost = v.stage(source()) { it.write(1) }
        val fine = v.stage(source()) { it.write(2) }
        v.discard(listOf(lost.id))
        try {
            v.commit(listOf(lost.id, fine.id))
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertEquals(listOf(fine.id), v.list().map { it.id })
    }

    @Test
    fun committingTwiceIsFine() {
        val v = vault()
        val entry = v.stage(source()) { it.write(1) }
        v.commit(listOf(entry.id))
        v.commit(listOf(entry.id))
        assertEquals(listOf(entry.id), v.list().map { it.id })
    }

    @Test
    fun recoveryLeavesInFlightCopiesAlone() {
        val v = vault()
        val waiting = v.stage(source(uri = "content://a")) { it.write(1) }
        val leftover = v.stage(source(uri = "content://b")) { it.write(2) }
        val asked = mutableListOf<String>()

        recoverStaged(v, inFlight = setOf(waiting.id)) { uris ->
            asked += uris
            uris.associateWith { OriginalPresence.Present }
        }

        assertEquals(listOf("content://b"), asked)
        assertEquals(listOf(waiting.id), v.staged().map { it.id })
        assertTrue(v.list().isEmpty())
        assertFalse(leftover.id in v.staged().map { it.id })
    }

    @Test
    fun deleteRemovesTheEntryAndSweepRemovesOrphans() {
        val v = vault()
        val a = v.stage(source()) { it.write(1) }
        val b = v.stage(source()) { it.write(2) }
        v.commit(listOf(a.id, b.id))

        v.delete(listOf(a.id))
        assertEquals(listOf(b.id), v.list().map { it.id })

        // A crash inside delete: sidecar gone, data left.
        File(temp.root, "items/${b.id}.meta").delete()
        assertTrue(v.list().isEmpty())
        v.sweepOrphans()
        assertFalse(File(temp.root, "items/${b.id}.data").exists())
    }

    @Test
    fun listIsNewestFirstAndSkipsAnUnreadableSidecar() {
        val v = vault()
        val old = v.stage(source()) { it.write(1) }
        now = 5_000L
        val new = v.stage(source()) { it.write(2) }
        v.commit(listOf(old.id, new.id))
        File(temp.root, "items/broken.meta").writeText("mediaType=Spaceship\n")
        File(temp.root, "items/broken.data").writeBytes(byteArrayOf(1))

        assertEquals(listOf(new.id, old.id), v.list().map { it.id })
        // Skipped, not deleted.
        assertTrue(File(temp.root, "items/broken.meta").exists())
    }

    @Test
    fun recoveryCommitsGoneOriginalsDiscardsPresentOnesAndWaitsOnUnknown() {
        val v = vault()
        val gone = v.stage(source(uri = "content://gone")) { it.write(1) }
        val present = v.stage(source(uri = "content://present")) { it.write(2) }
        val unknown = v.stage(source(uri = "content://unknown")) { it.write(3) }
        val asked = mutableListOf<List<String>>()

        val result = recoverStaged(v) { uris ->
            asked += uris
            mapOf(
                "content://gone" to OriginalPresence.Gone,
                "content://present" to OriginalPresence.Present,
                "content://unknown" to OriginalPresence.Unknown,
            )
        }

        assertEquals(1, asked.size)
        assertEquals(listOf(gone.id), result.committed.map { it.id })
        assertEquals(listOf(present.id), result.discarded.map { it.id })
        assertEquals(listOf(gone.id), v.list().map { it.id })
        assertEquals(listOf(unknown.id), v.staged().map { it.id })
    }

    @Test
    fun recoveryWithNothingStagedAsksNothing() {
        val v = vault()
        var asked = false
        val result = recoverStaged(v) { asked = true; emptyMap() }
        assertFalse(asked)
        assertTrue(result.committed.isEmpty() && result.discarded.isEmpty())
    }

    @Test
    fun aMissingAnswerCountsAsUnknown() {
        val v = vault()
        val entry = v.stage(source(uri = "content://x")) { it.write(1) }
        recoverStaged(v) { emptyMap() }
        assertEquals(listOf(entry.id), v.staged().map { it.id })
        assertTrue(v.list().isEmpty())
    }

    @Test
    fun sampleSizeKeepsTheLongSideAtOrAboveTheTarget() {
        assertEquals(1, sampleSizeFor(100, 50, 160))
        assertEquals(1, sampleSizeFor(319, 200, 160))
        assertEquals(2, sampleSizeFor(320, 200, 160))
        assertEquals(16, sampleSizeFor(4000, 3000, 160))
        assertEquals(1, sampleSizeFor(0, 0, 160))
    }
}
