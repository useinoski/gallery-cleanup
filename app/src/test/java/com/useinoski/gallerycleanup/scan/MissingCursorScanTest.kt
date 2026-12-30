package com.useinoski.gallerycleanup.scan

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.useinoski.gallerycleanup.media.LibraryScanner
import com.useinoski.gallerycleanup.media.MediaStoreMediaRepository
import com.useinoski.gallerycleanup.media.ReadableMedia
import com.useinoski.gallerycleanup.media.VolumeStamp
import com.useinoski.gallerycleanup.media.VolumeStamps
import com.useinoski.gallerycleanup.model.InMemoryScanStore
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.model.ScanPhase
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** MediaStore answering with no cursor, as when its process dies. */
class NullProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MissingCursorScanTest {
    @Test
    fun aMissingCursorDoesNotEmptyTheLists() = runTest {
        Robolectric.setupContentProvider(NullProvider::class.java, "media")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = InMemoryScanStore()
        store.upsertBatch(listOf(testItem(1), testItem(2)))
        val scanner = LibraryScanner(
            repository = MediaStoreMediaRepository(context.contentResolver),
            store = store,
            readable = { ReadableMedia(images = true, videos = false, audio = false) },
            stamps = VolumeStamps { VolumeStamp("v1", 1, true) },
        )
        assertTrue(runCatching { scanner.scan() }.isFailure)
        assertEquals(ScanPhase.Failed, store.readRun().phase)
        assertEquals(2, store.presentKeys(MediaType.Image).size)
    }
}
