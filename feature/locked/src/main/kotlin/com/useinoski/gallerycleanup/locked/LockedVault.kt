package com.useinoski.gallerycleanup.locked

import com.useinoski.gallerycleanup.model.MediaType
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Properties
import java.util.UUID

/**
 * What the locked folder remembers about one file. The bytes are in
 * [LockedVault.dataFile]; this is the sidecar next to them.
 *
 * [relativePath], [displayName], [mimeType] and [dateTakenMillis] come from
 * the MediaStore row the file was copied from, so Move out can put it back
 * where it was. [sourceUri] is that row's URI. It only matters while the
 * entry is staged: recovery asks whether the original still exists.
 */
data class LockedEntry(
    val id: String,
    val mediaType: MediaType,
    val displayName: String,
    val mimeType: String?,
    val relativePath: String?,
    val dateTakenMillis: Long?,
    val sizeBytes: Long,
    val lockedAtMillis: Long,
    val sourceUri: String?,
)

/** The MediaStore facts read before a copy. See [LockedEntry]. */
data class LockSource(
    val mediaType: MediaType,
    val displayName: String,
    val mimeType: String?,
    val relativePath: String?,
    val dateTakenMillis: Long?,
    val sourceUri: String,
)

/**
 * The locked folder on disk. Plain files under [root], which the app passes
 * as `noBackupFilesDir/locked_folder`: app-private storage that no other app
 * can read, that Android's file-based encryption protects while the phone is
 * locked, and that is never backed up (the backup rules exclude every
 * domain, and `noBackupFilesDir` is excluded on top of that).
 *
 * Layout: `items/<id>.data` holds the bytes and `items/<id>.meta` the
 * [LockedEntry] as a `java.util.Properties` file. An item counts only when
 * both exist. `staging/` has the same two files for a copy whose original
 * the system has not deleted yet.
 *
 * Moving a file in is two steps, because the original can only be deleted
 * through the system's own dialog:
 * 1. [stage] copies the bytes into `staging/` and syncs them to disk.
 * 2. After the user allowed the delete, [commit] renames both files into
 *    `items/`. A rename inside one folder tree is atomic, so a crash leaves
 *    either the staged copy or the committed one, never half a file.
 *    If the user cancelled, [discard] removes the staged copy.
 *
 * A crash between the two steps leaves staged entries. [recoverStaged]
 * settles them: original gone, commit; original still there, discard.
 *
 * Not thread-safe. Callers run it on one IO dispatcher at a time (the
 * review coordinator and the locked folder screen never run at once).
 * Java's `File` API is used on purpose: this class needs no Android SDK,
 * so its tests run on the plain JVM.
 */
class LockedVault(
    private val root: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val itemsDir = File(root, ITEMS)
    private val stagingDir = File(root, STAGING)

    /**
     * Copies one file into `staging/`. [copy] writes the bytes to the stream
     * it is given; the stream is closed here. The data is synced to disk
     * before this returns, so the system delete that follows can never run
     * ahead of a copy that is still in a write cache.
     *
     * Throws [IOException] for an empty copy or a full disk. Nothing is left
     * behind when it throws.
     */
    fun stage(source: LockSource, copy: (OutputStream) -> Unit): LockedEntry {
        ensureDir(stagingDir)
        val id = newId()
        val data = dataIn(stagingDir, id)
        val meta = metaIn(stagingDir, id)
        try {
            FileOutputStream(data).use { out ->
                copy(out)
                out.flush()
                out.fd.sync()
            }
            val size = data.length()
            if (size <= 0L) throw IOException("Copy of ${source.displayName} is empty")
            val entry = LockedEntry(
                id = id,
                mediaType = source.mediaType,
                displayName = source.displayName,
                mimeType = source.mimeType,
                relativePath = source.relativePath,
                dateTakenMillis = source.dateTakenMillis,
                sizeBytes = size,
                lockedAtMillis = clock(),
                sourceUri = source.sourceUri,
            )
            writeMeta(meta, entry)
            return entry
        } catch (failure: Throwable) {
            meta.delete()
            data.delete()
            throw failure
        }
    }

    /**
     * Moves staged entries into the folder. Data first, then the sidecar:
     * an entry is listed only once its sidecar is in `items/`. An id that is
     * already committed is skipped.
     *
     * Every id is tried. Afterwards, [IOException] is thrown if any of them
     * could not be moved (those stay staged for [recoverStaged]) or had no
     * copy at all (staged copy missing and not committed either). The
     * caller has already let the system delete the originals, so a silent
     * skip would hide a lost file.
     */
    fun commit(ids: Collection<String>) {
        if (ids.isEmpty()) return
        ensureDir(itemsDir)
        val failed = ArrayList<String>()
        for (id in ids) {
            val stagedMeta = metaIn(stagingDir, id)
            val meta = metaIn(itemsDir, id)
            if (!stagedMeta.isFile) {
                if (!meta.isFile) failed += id
                continue
            }
            val stagedData = dataIn(stagingDir, id)
            val data = dataIn(itemsDir, id)
            // A crash after the data rename leaves the data in items/ and
            // the sidecar in staging/. Only the sidecar is left to move.
            if (stagedData.isFile && !stagedData.renameTo(data)) {
                failed += id
                continue
            }
            if (!data.isFile || !stagedMeta.renameTo(meta)) {
                failed += id
            }
        }
        if (failed.isNotEmpty()) {
            throw IOException("Could not move ${failed.size} items into the locked folder")
        }
    }

    /**
     * Deletes staged copies. Use only when the original still exists (the
     * user cancelled the system dialog). A committed id is not touched.
     */
    fun discard(ids: Collection<String>) {
        for (id in ids) {
            val stagedMeta = metaIn(stagingDir, id)
            if (!stagedMeta.isFile && !dataIn(stagingDir, id).isFile) continue
            stagedMeta.delete()
            dataIn(stagingDir, id).delete()
            // Half a commit: the data already moved, its sidecar did not.
            if (!metaIn(itemsDir, id).isFile) dataIn(itemsDir, id).delete()
        }
    }

    /** Entries in the folder, most recently locked first. Unreadable sidecars are skipped, not deleted. */
    fun list(): List<LockedEntry> = readEntries(itemsDir)
        .filter { entry -> dataIn(itemsDir, entry.id).isFile }
        .sortedWith(compareByDescending<LockedEntry> { it.lockedAtMillis }.thenBy { it.id })

    /** Staged entries, waiting for [commit] or [discard]. */
    fun staged(): List<LockedEntry> = readEntries(stagingDir)

    /** The bytes of a committed [entry]. */
    fun dataFile(entry: LockedEntry): File = dataIn(itemsDir, entry.id)

    /**
     * Deletes committed entries for good. The sidecar goes first, so a crash
     * in between leaves an unlisted data file, never a listed entry without
     * bytes. [sweepOrphans] removes such leftovers.
     */
    fun delete(ids: Collection<String>) {
        for (id in ids) {
            metaIn(itemsDir, id).delete()
            dataIn(itemsDir, id).delete()
        }
    }

    /**
     * Removes `items/` data files that have no sidecar and no staged sidecar
     * either (left by a crash inside [delete]). Run after [recoverStaged].
     */
    fun sweepOrphans() {
        val files = itemsDir.listFiles() ?: return
        for (file in files) {
            val name = file.name
            if (!name.endsWith(DATA_SUFFIX)) continue
            val id = name.removeSuffix(DATA_SUFFIX)
            if (!metaIn(itemsDir, id).isFile && !metaIn(stagingDir, id).isFile) {
                file.delete()
            }
        }
    }

    private fun readEntries(dir: File): List<LockedEntry> {
        val files = dir.listFiles() ?: return emptyList()
        return files
            .filter { file -> file.isFile && file.name.endsWith(META_SUFFIX) }
            .mapNotNull { file -> readMeta(file) }
    }

    private fun ensureDir(dir: File) {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("Could not create ${dir.name}")
        }
    }

    private fun writeMeta(target: File, entry: LockedEntry) {
        val props = Properties()
        props[KEY_ID] = entry.id
        props[KEY_TYPE] = entry.mediaType.name
        props[KEY_NAME] = entry.displayName
        entry.mimeType?.let { props[KEY_MIME] = it }
        entry.relativePath?.let { props[KEY_PATH] = it }
        entry.dateTakenMillis?.let { props[KEY_TAKEN] = it.toString() }
        props[KEY_SIZE] = entry.sizeBytes.toString()
        props[KEY_LOCKED_AT] = entry.lockedAtMillis.toString()
        entry.sourceUri?.let { props[KEY_SOURCE] = it }
        val temp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(temp).use { out ->
            props.store(out, null)
            out.flush()
            out.fd.sync()
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            throw IOException("Could not write ${target.name}")
        }
    }

    private fun readMeta(file: File): LockedEntry? = try {
        val props = Properties()
        file.inputStream().use { input -> props.load(input) }
        val id = file.name.removeSuffix(META_SUFFIX)
        LockedEntry(
            id = id,
            mediaType = MediaType.valueOf(props.getProperty(KEY_TYPE)),
            displayName = props.getProperty(KEY_NAME) ?: id,
            mimeType = props.getProperty(KEY_MIME),
            relativePath = props.getProperty(KEY_PATH),
            dateTakenMillis = props.getProperty(KEY_TAKEN)?.toLongOrNull(),
            sizeBytes = props.getProperty(KEY_SIZE)?.toLongOrNull() ?: 0L,
            lockedAtMillis = props.getProperty(KEY_LOCKED_AT)?.toLongOrNull() ?: 0L,
            sourceUri = props.getProperty(KEY_SOURCE),
        )
    } catch (_: Exception) {
        // IOException, or a missing or unknown type. Skip the entry and
        // leave its files alone, so nothing is lost by a bad read.
        null
    }

    private fun dataIn(dir: File, id: String) = File(dir, id + DATA_SUFFIX)

    private fun metaIn(dir: File, id: String) = File(dir, id + META_SUFFIX)

    private companion object {
        const val ITEMS = "items"
        const val STAGING = "staging"
        const val DATA_SUFFIX = ".data"
        const val META_SUFFIX = ".meta"
        const val KEY_ID = "id"
        const val KEY_TYPE = "mediaType"
        const val KEY_NAME = "displayName"
        const val KEY_MIME = "mimeType"
        const val KEY_PATH = "relativePath"
        const val KEY_TAKEN = "dateTakenMillis"
        const val KEY_SIZE = "sizeBytes"
        const val KEY_LOCKED_AT = "lockedAtMillis"
        const val KEY_SOURCE = "sourceUri"
    }
}

/** What a presence check knows about one original. */
enum class OriginalPresence {
    /** MediaStore still lists it. */
    Present,

    /** The query ran and did not find it. */
    Gone,

    /** The query failed. Nothing is decided for this entry. */
    Unknown,
}

/** What [recoverStaged] did. */
data class RecoveryResult(val committed: List<LockedEntry>, val discarded: List<LockedEntry>)

/**
 * Settles copies left in staging by a crash or a killed process.
 *
 * - Original [OriginalPresence.Gone] (the system deleted it): commit, so the
 *   only copy is kept.
 * - Original [OriginalPresence.Present] (the user cancelled, or the delete
 *   never ran): discard the copy; the original is still in the gallery.
 * - [OriginalPresence.Unknown]: leave it staged for the next run.
 * - No source URI recorded: commit. Keeping a copy is always the safe side.
 *
 * [inFlight] ids are skipped: their system delete dialog may still be
 * waiting to be shown or answered. Their originals are present at that
 * moment, so recovery would discard the copy right before the user allows
 * the delete. [LockedFolderStorage] tracks those ids for this process.
 */
fun recoverStaged(
    vault: LockedVault,
    inFlight: Set<String> = emptySet(),
    presence: (List<String>) -> Map<String, OriginalPresence>,
): RecoveryResult {
    val staged = vault.staged().filter { entry -> entry.id !in inFlight }
    if (staged.isEmpty()) return RecoveryResult(emptyList(), emptyList())
    val uris = staged.mapNotNull { entry -> entry.sourceUri }.distinct()
    val found = if (uris.isEmpty()) emptyMap() else presence(uris)
    val committed = ArrayList<LockedEntry>()
    val discarded = ArrayList<LockedEntry>()
    for (entry in staged) {
        val uri = entry.sourceUri
        when (if (uri == null) OriginalPresence.Gone else found[uri] ?: OriginalPresence.Unknown) {
            OriginalPresence.Gone -> committed += entry
            OriginalPresence.Present -> discarded += entry
            OriginalPresence.Unknown -> Unit
        }
    }
    vault.discard(discarded.map { entry -> entry.id })
    vault.commit(committed.map { entry -> entry.id })
    return RecoveryResult(committed, discarded)
}
