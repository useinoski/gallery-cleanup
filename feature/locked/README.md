# :feature:locked

The locked folder. Public entries:

```kotlin
@Composable
fun LockedFolderRoute(onBack: () -> Unit)          // the screen, opened from Home
class LockedFolderImporter(context: Context)        // used by :feature:review's Lock action
```

**Where the files live.** `noBackupFilesDir/locked_folder/`, in the app's private storage. No other app can read it, Android's file-based encryption protects it while the phone is locked, and it is never backed up (the backup rules exclude every domain, and `noBackupFilesDir` is excluded on top of that). Files are stored as they were, not encrypted by the app. Uninstalling the app or clearing its storage deletes them; the Lock dialog and the locked screen both say so.

Layout (`LockedVault`): `items/<id>.data` holds the bytes and `items/<id>.meta` a `java.util.Properties` sidecar with the display name, MIME type, original folder (`RELATIVE_PATH`), date taken, size, and lock time. An item is listed only when both files exist. `staging/` holds the same pair for a copy whose original the system has not deleted yet. `LockedVault` uses only `java.io`, so its tests run on the plain JVM.

**Moving in (from a review list).** `LockCoordinator` in `:feature:review`, batches of at most 100:

1. `LockedFolderImporter.stage` copies each file into `staging/` and fsyncs it.
2. The system's own delete dialog (`MediaStore.createDeleteRequest`) asks to delete the originals. Delete, not trash: a trashed file stays visible in Files and gallery trash views for 30 days.
3. OK: `commit` renames the pair into `items/` (atomic within one folder tree), and the review rows are removed. Cancel: `discard` drops the copies; the originals are untouched.

A copy failure or a failed request discards that batch's copies and deletes nothing. A failed commit after OK keeps the copies staged, because the originals are already gone.

**Recovery.** Each time the folder opens, `recoverStaged` settles staged copies a crash left behind: original gone (the delete went through), commit; original still there, discard; query failed, leave it. Ids whose delete dialog is still pending in this process (`LockedFolderStorage.inFlight`) are skipped, so a copy is never thrown away right before the user allows the delete. All folder access goes through one coroutine `Mutex` (`LockedFolderStorage.withVault`).

**Opening.** The phone's own screen lock: framework `BiometricPrompt` with `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` (fingerprint, face, PIN, pattern, or password). No app PIN, and no androidx.biometric dependency: minSdk 30 supports that combination directly. Needs `USE_BIOMETRIC`, a normal permission declared in this module's manifest. A phone without a screen lock gets an explanation and a link to the security settings. The sheet opens by itself once on entry; after a cancel the Unlock button opens it again.

The folder locks again on `ON_STOP` (not on rotation), and `lock()` drops the list, selection, and viewer from memory. Process death starts locked. `FLAG_SECURE` is set while the screen is composed.

**Inside.** Grid newest-locked first; thumbnails are decoded from the app's own files (`ImageDecoder` for photos, `ThumbnailUtils` for video and audio art), never through MediaStore. Tap opens a full-screen viewer (photos decoded to 2048 px; video and audio in a `VideoView` reading the private file). Long-press selects. **Move out** inserts a new MediaStore file in the original folder, or `Pictures/`, `Movies/`, `Music/` `Gallery Cleanup/` when Android refuses that folder (for example another app's folder), with `IS_PENDING` until the bytes are written, then deletes the locked copy. A moved-out file has a new MediaStore id, so the next scan sees it as new and it may appear in a review list again. **Delete** asks first and removes the files for good.
