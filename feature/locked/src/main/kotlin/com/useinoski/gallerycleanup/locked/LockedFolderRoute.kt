package com.useinoski.gallerycleanup.locked

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The locked folder. Opens with the phone's screen lock and locks again
 * when the app goes to the background.
 *
 * - The window gets [WindowManager.LayoutParams.FLAG_SECURE] while this is
 *   composed: no screenshots, and a blank card in Recents.
 * - On entry the unlock sheet opens by itself, once. After a cancel the
 *   Unlock button opens it again; it does not reopen on its own, which
 *   would trap the user in a loop of sheets.
 * - `ON_STOP` that is not a rotation calls [LockedFolderViewModel.lock].
 *   Opening the PIN screen also stops this activity, but the folder is
 *   still locked at that point, so nothing changes.
 * - Without a screen lock on the phone the screen explains that one is
 *   needed and links to the security settings.
 *
 * Back closes the viewer, then clears a selection, then calls [onBack].
 */
@Composable
fun LockedFolderRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current ?: context.findHostActivity()
    SecureWindow(activity)
    val appContext = context.applicationContext
    val ops = remember(appContext) { AndroidLockedFolderOps(appContext) }
    val viewModel: LockedFolderViewModel = viewModel(
        key = "locked-folder",
        factory = lockedFolderViewModelFactory(ops),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val viewing by viewModel.viewing.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()

    var secure by remember { mutableStateOf(isDeviceSecure(context)) }
    var prompting by remember { mutableStateOf(false) }
    val title = stringResource(R.string.locked_unlock_title)
    val subtitle = stringResource(R.string.locked_unlock_subtitle)

    fun unlock() {
        val host = activity ?: return
        if (prompting || viewModel.unlocked) return
        secure = isDeviceSecure(context)
        if (!secure) return
        prompting = true
        try {
            // Cancel and lockout both come back as false. The sheet itself
            // tells the user about a lockout, so the screen just stays
            // locked with its Unlock button.
            promptDeviceUnlock(host, title, subtitle) { ok ->
                prompting = false
                if (ok) viewModel.onUnlocked()
            }
        } catch (_: RuntimeException) {
            // The sheet could not be shown. Stay locked.
            prompting = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (activity?.isChangingConfigurations != true) viewModel.lock()
                }
                Lifecycle.Event.ON_START -> secure = isDeviceSecure(context)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Once per entry into the screen. Rotation recomposes and asks again only
    // while still locked.
    LaunchedEffect(Unit) {
        if (!viewModel.unlocked) unlock()
    }

    BackHandler {
        if (!viewModel.consumeBack()) onBack()
    }

    val thumbnails = remember(appContext) {
        LockedThumbnailLoader { entry, sizePx ->
            withContext(Dispatchers.IO) {
                decodeLocked(LockedFolderStorage.dataFile(appContext, entry), entry.mediaType, sizePx)
            }
        }
    }
    LockedFolderScreen(
        state = state,
        secure = secure,
        selection = selection,
        viewing = viewing,
        busy = busy,
        notice = notice,
        thumbnails = thumbnails,
        fileFor = { entry -> LockedFolderStorage.dataFile(appContext, entry) },
        onBack = { if (!viewModel.consumeBack()) onBack() },
        onUnlock = ::unlock,
        onOpenSecuritySettings = { context.openSecuritySettings() },
        onOpen = viewModel::open,
        onCloseViewer = viewModel::closeViewer,
        onStartSelection = viewModel::startSelection,
        onToggleSelection = viewModel::toggleSelection,
        onSelectAll = viewModel::selectAll,
        onClearSelection = viewModel::clearSelection,
        onMoveOut = viewModel::moveOutSelected,
        onDelete = viewModel::deleteSelected,
        onDismissNotice = viewModel::dismissNotice,
    )
}

/** Loads one grid cell. A `fun interface` so tests can pass a lambda. */
internal fun interface LockedThumbnailLoader {
    suspend fun load(entry: LockedEntry, sizePx: Int): Bitmap?
}

/** Same pattern as the review screen: secure while composed, cleared on dispose. */
@Composable
private fun SecureWindow(activity: Activity?) {
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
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

private fun Context.openSecuritySettings() {
    fun open(action: String) {
        val intent = Intent(action)
        if (this !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }
    try {
        open(Settings.ACTION_SECURITY_SETTINGS)
    } catch (_: ActivityNotFoundException) {
        open(Settings.ACTION_SETTINGS)
    }
}
