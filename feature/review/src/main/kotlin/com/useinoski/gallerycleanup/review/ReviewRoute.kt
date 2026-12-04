package com.useinoski.gallerycleanup.review

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.useinoski.gallerycleanup.data.RoomScanResultStore
import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.data.ScanResult
import com.useinoski.gallerycleanup.data.roomScanResultStore
import com.useinoski.gallerycleanup.locked.LockedFolderImporter
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow

/**
 * Pending items in [category], newest scan first. The real entry point.
 *
 * Membership is a row in `item_category` ([RoomScanResultStore.observePending]
 * with a [MediaCategory]). An empty list means "not in any list", never
 * "clean": the scanner has to write those rows (see the module README).
 *
 * The grid, the ViewModel, and the thumbnail loader stay inside this module.
 * Keep writes [RoomScanResultStore.markKept]. Trash asks the system with
 * `MediaStore.createTrashRequest` and marks rows only after the user agreed.
 * Nothing here deletes a file directly.
 *
 * [onBack] is the caller's job. The first back while something is selected
 * clears that selection. The next back calls [onBack].
 *
 * Entering this composable sets [WindowManager.LayoutParams.FLAG_SECURE] on
 * the host window and clears it on dispose, so Home stays screenshot-able.
 */
@Composable
fun ReviewRoute(
    category: MediaCategory,
    onBack: () -> Unit,
) {
    val appContext = LocalContext.current.applicationContext
    val store = remember(appContext) { roomScanResultStore(appContext) }
    // observePending is cold. remember keeps one flow for this category so
    // recomposition does not start a second query. The ViewModel collects it.
    val pending = remember(store, category) { store.observePending(category) }
    ReviewRouteBody(category.toReviewCategory(), pending, store, onBack)
}

/**
 * Adapter for callers that still hold a [ScanCategory]. `:app` has moved to
 * the [MediaCategory] overload, so nothing calls this now; delete it in a
 * later cleanup.
 *
 * Categories with a [MediaCategory] twin ([toMediaCategoryOrNull]) call the
 * overload above. Audio (a scan bucket row cannot say Music or OtherAudio;
 * open those two lists with the [MediaCategory] overload) and Unflagged keep
 * the old query on the scan bucket, unblurred. As above,
 * an empty list is "not in any list", not "clean".
 *
 * Kotlin lets two functions share a name when the parameter types differ,
 * the same as Java overloading.
 */
@Composable
fun ReviewRoute(
    category: ScanCategory,
    onBack: () -> Unit,
) {
    val media = category.toMediaCategoryOrNull()
    if (media != null) {
        ReviewRoute(category = media, onBack = onBack)
        return
    }
    val appContext = LocalContext.current.applicationContext
    val store = remember(appContext) { roomScanResultStore(appContext) }
    val pending = remember(store, category) { store.observePending(category) }
    val reviewCategory = remember(category) { category.legacyReviewCategory() }
    ReviewRouteBody(reviewCategory, pending, store, onBack)
}

/**
 * ScanCategory to its MediaCategory twin. Null means no twin: Audio (it
 * would be Music or OtherAudio, which the scan row cannot tell apart) and
 * Unflagged (no category at all).
 */
internal fun ScanCategory.toMediaCategoryOrNull(): MediaCategory? = when (this) {
    ScanCategory.Sensitive -> MediaCategory.Sensitive
    ScanCategory.Immodest -> MediaCategory.Immodest
    // Not a list any more: this still maps so the route uses the
    // item_category query, which returns nothing for Screenshots.
    ScanCategory.Screenshot -> MediaCategory.Screenshots
    ScanCategory.People -> MediaCategory.People
    ScanCategory.Video -> MediaCategory.Videos
    ScanCategory.AlcoholGambling -> MediaCategory.Experimental
    ScanCategory.Audio -> null
    ScanCategory.Unflagged -> null
}

// Only the two categories with no twin reach here. Neither is blurred.
private fun ScanCategory.legacyReviewCategory(): ReviewCategory = when (this) {
    ScanCategory.Unflagged -> ReviewCategory("unflagged", R.string.review_category_unflagged, sensitive = false)
    else -> ReviewCategory("audio", R.string.review_category_audio, sensitive = false)
}

/** The screen both overloads share, so nothing is written twice. */
@Composable
private fun ReviewRouteBody(
    reviewCategory: ReviewCategory,
    pending: Flow<List<ScanResult>>,
    store: RoomScanResultStore,
    onBack: () -> Unit,
) {
    SecureReviewWindow()
    val appContext = LocalContext.current.applicationContext
    val decisions = remember(store) { StoreReviewDecisions(store) }
    val trashRequests = remember(appContext) {
        TrashRequestFactory { uris ->
            MediaStore.createTrashRequest(appContext.contentResolver, uris.map(Uri::parse), true).intentSender
        }
    }
    // Real check: one `_ID IN (...)` query per collection and 900 ids, on
    // Dispatchers.IO. A query that throws or returns no cursor counts as
    // "still present" (see batchedUriExists), so a file that may exist is never
    // skipped; the trash request or the error snackbar then deals with it.
    val uriExists = remember(appContext) {
        batchedUriExists(Dispatchers.IO) { collection, ids ->
            val base = when (collection) {
                MediaCollection.Images -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                MediaCollection.Video -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                MediaCollection.Audio -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            val idColumn = MediaStore.MediaColumns._ID
            val (selection, args) = idInSelection(idColumn, ids)
            appContext.contentResolver
                .query(base, arrayOf(idColumn), selection, args, null)
                ?.use { cursor ->
                    buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
                }
        }
    }
    // Lock: copy into the locked folder, then the system's own delete
    // dialog for the originals (createDeleteRequest, not trash; see
    // LockCoordinator).
    val lockRequests = remember(appContext) {
        TrashRequestFactory { uris ->
            MediaStore.createDeleteRequest(appContext.contentResolver, uris.map(Uri::parse)).intentSender
        }
    }
    val lockVault = remember(appContext) { ImporterLockVault(LockedFolderImporter(appContext)) }
    val viewModel: ReviewViewModel = viewModel(
        key = "review-${reviewCategory.key}",
        factory = reviewViewModelFactory(
            reviewCategory,
            pending,
            decisions,
            trashRequests,
            uriExists,
            lockRequests = lockRequests,
            lockVault = lockVault,
        ),
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val storedSelection by viewModel.selection.collectAsStateWithLifecycle()
    val notice by viewModel.keepNotice.collectAsStateWithLifecycle()
    val trashRunning by viewModel.trashRunning.collectAsStateWithLifecycle()
    val trashLaunch by viewModel.trashLaunch.collectAsStateWithLifecycle()
    // The system dialog's result comes back here. Any code other than
    // RESULT_OK (cancel included) changes nothing.
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result -> viewModel.onTrashResult(result.resultCode == Activity.RESULT_OK) }
    LaunchedEffect(trashLaunch) {
        val launch = trashLaunch ?: return@LaunchedEffect
        trashLauncher.launch(IntentSenderRequest.Builder(launch.request).build())
        viewModel.onTrashLaunched(launch.id)
    }
    val lockRunning by viewModel.lockRunning.collectAsStateWithLifecycle()
    val lockLaunch by viewModel.lockLaunch.collectAsStateWithLifecycle()
    val lockCopying by viewModel.lockCopying.collectAsStateWithLifecycle()
    // A separate launcher, so a delete result can never be read as a trash
    // result or the other way round.
    val lockLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result -> viewModel.onLockResult(result.resultCode == Activity.RESULT_OK) }
    LaunchedEffect(lockLaunch) {
        val launch = lockLaunch ?: return@LaunchedEffect
        lockLauncher.launch(IntentSenderRequest.Builder(launch.request).build())
        viewModel.onLockLaunched(launch.id)
    }
    val selectedKeys = visibleSelection(state, storedSelection)
    // The review screen is not its own activity. The system back gesture and
    // the on-screen Back button both call this. Selection is cleared first.
    val onLeave = {
        if (!viewModel.consumeBack()) onBack()
    }
    BackHandler(onBack = onLeave)
    val loader = remember(appContext) {
        ContentResolverThumbnailLoader(appContext.contentResolver)
    }
    ReviewScreen(
        category = reviewCategory,
        state = state,
        onBack = onLeave,
        thumbnails = loader,
        selectedKeys = selectedKeys,
        onStartSelection = viewModel::startSelection,
        onToggleSelection = viewModel::toggleSelection,
        onSelectAll = viewModel::selectAll,
        onClearSelection = viewModel::clearSelection,
        onKeep = viewModel::keepSelected,
        onTrash = viewModel::trashSelected,
        onLock = if (viewModel.lockAvailable) viewModel::lockSelected else null,
        lockCopying = lockCopying,
        actionsEnabled = !trashRunning && !lockRunning,
        keepNotice = notice,
        onUndoKeep = viewModel::undoKeep,
        onDismissKeepNotice = viewModel::dismissKeepNotice,
    )
}

/**
 * Blocks screenshots and the recents thumbnail while the review grid is open.
 *
 * [DisposableEffect] is the Compose form of a `try/finally` tied to the
 * composition. The block runs when this composable enters the tree. `onDispose`
 * runs when [ReviewRoute] leaves the tree (the user goes back to Home) or
 * when [activity] changes. A Java view would do the same pair of calls in
 * `onStart` and `onStop`. Home is a different composition, so its window is
 * screenshot-able again once this effect disposes.
 *
 * [LocalActivity] is the Activity hosting the composable. When that local is
 * empty, [findHostActivity] walks [ContextWrapper] the way Java code finds
 * the Activity from a `View`'s context.
 */
@Composable
private fun SecureReviewWindow() {
    val activity = LocalActivity.current ?: LocalContext.current.findHostActivity()
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

private fun Context.findHostActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** [RoomScanResultStore.markKept], [markPending][RoomScanResultStore.markPending] and [markTrashed][RoomScanResultStore.markTrashed]. */
private class StoreReviewDecisions(
    private val store: RoomScanResultStore,
) : ReviewDecisions {
    override suspend fun markKept(keys: Collection<MediaKey>) {
        store.markKept(keys)
    }

    override suspend fun markPending(keys: Collection<MediaKey>) {
        store.markPending(keys)
    }

    override suspend fun markTrashed(keys: Collection<MediaKey>) {
        store.markTrashed(keys)
    }

    override suspend fun removeLocked(keys: Collection<MediaKey>) {
        store.remove(keys)
    }
}

/** [LockVault] over the locked folder module's importer. */
private class ImporterLockVault(
    private val importer: LockedFolderImporter,
) : LockVault {
    override suspend fun stage(item: TrashItem): String = importer.stage(item.uri, item.key.type)

    override suspend fun commit(ids: List<String>) {
        importer.commit(ids)
    }

    override suspend fun discard(ids: List<String>) {
        importer.discard(ids)
    }
}
