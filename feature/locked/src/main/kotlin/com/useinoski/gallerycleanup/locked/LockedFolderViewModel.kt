package com.useinoski.gallerycleanup.locked

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the locked folder screen needs from storage. [AndroidLockedFolderOps]
 * is the real one; tests pass a fake, so the ViewModel is tested without
 * files or MediaStore.
 */
internal interface LockedFolderOps {
    /** Settles leftover staged copies, then lists the folder, newest first. */
    suspend fun load(): List<LockedEntry>

    /** Deletes these entries for good. */
    suspend fun delete(ids: Collection<String>)

    /** Puts [entry] back in the gallery and removes it here. Throws on failure. */
    suspend fun moveOut(entry: LockedEntry)
}

internal sealed interface LockedUiState {
    /** Not unlocked. Nothing about the folder is in memory, not even a count. */
    data object Locked : LockedUiState

    data object Loading : LockedUiState

    data object Empty : LockedUiState

    data class Items(val entries: List<LockedEntry>) : LockedUiState
}

internal sealed interface LockedNotice {
    data class MovedOut(val count: Int) : LockedNotice

    /** [moved] went back to the gallery, [failed] are still here. */
    data class MoveOutFailed(val moved: Int, val failed: Int) : LockedNotice

    data class Deleted(val count: Int) : LockedNotice

    data object DeleteFailed : LockedNotice

    data object LoadFailed : LockedNotice
}

/**
 * The locked folder: unlock state, the list, selection, and the two
 * actions (Move out and Delete).
 *
 * [lock] wipes everything the screen knows, so a locked screen holds no
 * names, thumbnails or counts. The route calls it when the app goes to the
 * background (`ON_STOP` that is not a rotation). Rotation keeps this
 * ViewModel, so a turn of the phone does not ask for the screen lock again;
 * process death builds a new one, which starts locked.
 *
 * Selection is plain memory, not a SavedStateHandle: after process death
 * the folder is locked anyway, and a restored selection would be
 * information about the folder kept outside it.
 */
internal class LockedFolderViewModel(
    private val ops: LockedFolderOps,
) : ViewModel() {
    private val _state = MutableStateFlow<LockedUiState>(LockedUiState.Locked)
    val state: StateFlow<LockedUiState> = _state.asStateFlow()

    private val _selection = MutableStateFlow<Set<String>>(emptySet())
    val selection: StateFlow<Set<String>> = _selection.asStateFlow()

    /** The entry open in the full-screen viewer, or null. */
    private val _viewing = MutableStateFlow<LockedEntry?>(null)
    val viewing: StateFlow<LockedEntry?> = _viewing.asStateFlow()

    /** True while Move out or Delete runs. The screen disables both. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _notice = MutableStateFlow<LockedNotice?>(null)
    val notice: StateFlow<LockedNotice?> = _notice.asStateFlow()

    private var loadJob: Job? = null

    val unlocked: Boolean get() = _state.value != LockedUiState.Locked

    /** The screen lock prompt succeeded. */
    fun onUnlocked() {
        if (unlocked) return
        _state.value = LockedUiState.Loading
        reload()
    }

    /** Back to the locked state. Drops the list, selection, viewer and notice. */
    fun lock() {
        loadJob?.cancel()
        loadJob = null
        _state.value = LockedUiState.Locked
        _selection.value = emptySet()
        _viewing.value = null
        _notice.value = null
    }

    fun startSelection(entry: LockedEntry) {
        _selection.value = visibleSelection() + entry.id
    }

    fun toggleSelection(entry: LockedEntry) {
        val current = visibleSelection()
        _selection.value = if (entry.id in current) current - entry.id else current + entry.id
    }

    fun selectAll() {
        val items = (_state.value as? LockedUiState.Items)?.entries ?: return
        _selection.value = items.map { it.id }.toSet()
    }

    fun clearSelection() {
        _selection.value = emptySet()
    }

    fun open(entry: LockedEntry) {
        if (unlocked) _viewing.value = entry
    }

    fun closeViewer() {
        _viewing.value = null
    }

    /** Back: viewer first, then selection. False means leave the screen. */
    fun consumeBack(): Boolean {
        if (_viewing.value != null) {
            _viewing.value = null
            return true
        }
        if (visibleSelection().isNotEmpty()) {
            clearSelection()
            return true
        }
        return false
    }

    fun dismissNotice() {
        _notice.value = null
    }

    /**
     * Moves the selection back to the gallery one file at a time. A file that
     * fails stays here and stays selected; the others leave.
     */
    fun moveOutSelected() {
        val entries = selectedEntries()
        if (entries.isEmpty() || _busy.value) return
        _busy.value = true
        viewModelScope.launch {
            var moved = 0
            val failed = LinkedHashSet<String>()
            try {
                for (entry in entries) {
                    try {
                        ops.moveOut(entry)
                        moved++
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed += entry.id
                    }
                }
            } finally {
                _busy.value = false
            }
            // lock() may have run meanwhile; a locked screen shows nothing.
            if (!unlocked) return@launch
            _selection.value = failed
            _notice.value = if (failed.isEmpty()) {
                LockedNotice.MovedOut(moved)
            } else {
                LockedNotice.MoveOutFailed(moved, failed.size)
            }
            reload()
        }
    }

    /** Deletes the selection for good. The screen asks first; there is no undo. */
    fun deleteSelected() {
        val ids = selectedEntries().map { it.id }
        if (ids.isEmpty() || _busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val notice = try {
                ops.delete(ids)
                LockedNotice.Deleted(ids.size)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                LockedNotice.DeleteFailed
            } finally {
                _busy.value = false
            }
            if (!unlocked) return@launch
            if (notice is LockedNotice.Deleted) _selection.value = emptySet()
            _notice.value = notice
            reload()
        }
    }

    private fun reload() {
        if (!unlocked) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val result = try {
                ops.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            // lock() may have run while the folder was read.
            if (!unlocked) return@launch
            if (result == null) {
                _notice.value = LockedNotice.LoadFailed
                if (_state.value == LockedUiState.Loading) _state.value = LockedUiState.Empty
                return@launch
            }
            _state.value = if (result.isEmpty()) LockedUiState.Empty else LockedUiState.Items(result)
            val ids = result.map { it.id }.toSet()
            _selection.value = _selection.value.intersect(ids)
            if (_viewing.value?.id !in ids) _viewing.value = null
        }
    }

    private fun selectedEntries(): List<LockedEntry> {
        val items = (_state.value as? LockedUiState.Items)?.entries.orEmpty()
        val selected = _selection.value
        return items.filter { it.id in selected }
    }

    private fun visibleSelection(): Set<String> {
        val items = (_state.value as? LockedUiState.Items)?.entries ?: return emptySet()
        return _selection.value.intersect(items.map { it.id }.toSet())
    }
}

internal fun lockedFolderViewModelFactory(ops: LockedFolderOps): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            if (modelClass.isAssignableFrom(LockedFolderViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return LockedFolderViewModel(ops) as T
            }
            error("Unknown ViewModel: $modelClass")
        }
    }

/** The real [LockedFolderOps]: [LockedFolderStorage] plus MediaStore. */
internal class AndroidLockedFolderOps(context: android.content.Context) : LockedFolderOps {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    override suspend fun load(): List<LockedEntry> = LockedFolderStorage.withVault(appContext) { vault ->
        recoverStaged(vault, LockedFolderStorage.inFlight.toSet()) { uris -> originalPresence(resolver, uris) }
        vault.sweepOrphans()
        vault.list()
    }

    override suspend fun delete(ids: Collection<String>) {
        LockedFolderStorage.withVault(appContext) { vault -> vault.delete(ids) }
    }

    override suspend fun moveOut(entry: LockedEntry) {
        LockedFolderStorage.withVault(appContext) { vault -> moveOutToGallery(resolver, vault, entry) }
    }
}
