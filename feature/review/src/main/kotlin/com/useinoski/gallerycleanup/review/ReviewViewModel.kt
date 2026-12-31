package com.useinoski.gallerycleanup.review

import android.content.IntentSender
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.useinoski.gallerycleanup.model.MediaKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Keep, undo and trash bookkeeping. [RoomScanResultStore][com.useinoski.gallerycleanup.data.RoomScanResultStore]
 * implements all of them. This screen never deletes a file: [markTrashed] is
 * called only after the system's own trash dialog returned OK.
 *
 * [markKept] and [markPending] each run as one Room transaction: the store
 * wraps the chunked updates in `withTransaction`. A `@Transaction` DAO method
 * is the same promise when the work is a single DAO call. The store uses
 * `withTransaction` because a large selection is several SQL statements that
 * have to commit together.
 */
internal interface ReviewDecisions {
    suspend fun markKept(keys: Collection<MediaKey>)
    suspend fun markPending(keys: Collection<MediaKey>)
    suspend fun markTrashed(keys: Collection<MediaKey>)
}

/**
 * What the snackbar is showing.
 *
 * [Kept] and [PutBack] are the only cases with an Undo action. [KeepFailed],
 * [PutBackFailed] and [UndoFailed] are the database-error messages. A new
 * [Kept] replaces the previous one: Undo applies only to the latest one.
 */
internal sealed interface ReviewNotice {
    data class Kept(val keys: List<MediaKey>) : ReviewNotice {
        val count: Int get() = keys.size
    }

    /** Kept items that went back to their lists. */
    data class PutBack(val keys: List<MediaKey>) : ReviewNotice {
        val count: Int get() = keys.size
    }

    /** Putting kept items back threw. They are still kept. */
    data object PutBackFailed : ReviewNotice

    /** [ReviewDecisions.markKept] threw. The selection was not cleared. */
    data object KeepFailed : ReviewNotice

    /** Undo threw. The rows stay as the notice before it said. */
    data object UndoFailed : ReviewNotice

    /**
     * Building the trash request, or [ReviewDecisions.markTrashed], threw.
     * The selection stays and the chain of batches stopped.
     */
    data object TrashFailed : ReviewNotice
}

/**
 * What the user decided since opening the list, for the screen at its end.
 * Sets, so the same file is never counted twice.
 */
internal data class Visit(
    val removed: Set<MediaKey> = emptySet(),
    val kept: Set<MediaKey> = emptySet(),
)

/**
 * Holds the grid for one category, plus the selection and the keep action.
 *
 * [states] is [com.useinoski.gallerycleanup.data.RoomScanResultStore.observePending]
 * as [ReviewUiState], or the kept items for [keptCategory].
 * That flow is cold: nothing is queried until a collector starts. A Java
 * listener would be registered in `onStart` and forgotten on rotation.
 * A [StateFlow] always has a current value, so a new collector (the screen
 * after rotation) receives the latest list immediately.
 *
 * [stateIn] turns the Room [Flow] into that [StateFlow]. [SharingStarted.WhileSubscribed] starts the query when
 * the screen collects [uiState], and stops it [STOP_TIMEOUT_MILLIS] after
 * the last collector leaves. [ReviewUiState.Loading] is the value until the
 * first list arrives. [viewModelScope] cancels this when the ViewModel is
 * cleared, so there is no listener to unregister in `onDestroy`.
 *
 * Selection is the set of [ReviewItem.stableKey] strings (`Image:5`). That
 * string is a [MediaKey] without making the key [android.os.Parcelable].
 * [SavedStateHandle] is the ViewModel's saved bundle, the same bundle a Java
 * Activity writes in `onSaveInstanceState`. Rotation keeps this ViewModel, so
 * the [StateFlow] is enough for a turn of the phone. Process death builds a
 * new ViewModel and the handle is filled from that bundle. A
 * `rememberSaveable` in the composable writes the same bundle; the handle is
 * used here so selection can be tested without a screen.
 *
 * [keepSelected] writes [ReviewDecisions.markKept] and does not delete.
 *
 * [trashSelected] hands the selection to a [TrashCoordinator]. It publishes
 * [trashLaunch], the screen launches that system dialog once and calls
 * [onTrashLaunched], and the dialog's result comes back through
 * [onTrashResult]. The in-flight batches are kept in [savedState] as
 * `ArrayList<String>` of stable keys, so a result delivered after process
 * death still marks the right rows.
 */
internal class ReviewViewModel(
    private val category: ReviewCategory,
    states: Flow<ReviewUiState>,
    private val decisions: ReviewDecisions,
    trashRequests: TrashRequestFactory<IntentSender>,
    uriExists: UriExists = UriExists { uris -> uris.toSet() },
    private val savedState: SavedStateHandle = SavedStateHandle(),
    started: SharingStarted = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
) : ViewModel() {

    val uiState: StateFlow<ReviewUiState> = states
        .stateIn(
            scope = viewModelScope,
            started = started,
            initialValue = ReviewUiState.Loading,
        )

    private val _selection = MutableStateFlow(readSelection())

    /** Stored keys, including any the latest grid emission has not dropped yet. */
    val selection: StateFlow<Set<String>> = _selection.asStateFlow()

    private val _keepNotice = MutableStateFlow<ReviewNotice?>(null)
    val keepNotice: StateFlow<ReviewNotice?> = _keepNotice.asStateFlow()

    private val _visit = MutableStateFlow(Visit())
    val visit: StateFlow<Visit> = _visit.asStateFlow()

    private var keepInFlight = false

    private var trashStarting = false

    private val trash = TrashCoordinator(
        factory = trashRequests,
        decisions = object : ReviewDecisions by decisions {
            override suspend fun markTrashed(keys: Collection<MediaKey>) {
                decisions.markTrashed(keys)
                _visit.update { visit -> Visit(visit.removed + keys, visit.kept - keys.toSet()) }
            }
        },
        onAllTrashed = { write(emptySet()) },
        onFailed = { _keepNotice.value = ReviewNotice.TrashFailed },
        onProgress = ::saveTrashProgress,
        restored = readTrashProgress(),
        uriFor = ::uriForKey,
        exists = uriExists,
        awaitGrid = { uiState.first { it !is ReviewUiState.Loading } },
        readable = ::isMediaStoreUri,
    )

    /** The next system trash dialog to show, or null. See [TrashCoordinator.launch]. */
    val trashLaunch: StateFlow<TrashLaunch<IntentSender>?> = trash.launch

    /** True while a trash chain runs. The screen disables Keep and Trash. */
    val trashRunning: StateFlow<Boolean> = trash.active

    /** Long-press. Adds [item] and enters selection. Does not toggle it off. */
    fun startSelection(item: ReviewItem) {
        write(visibleNow() + item.stableKey)
    }

    /** Tap while selection is active. Adds [item], or removes it. */
    fun toggleSelection(item: ReviewItem) {
        val current = visibleNow()
        val key = item.stableKey
        write(if (key in current) current - key else current + key)
    }

    /** Every pending cell in this category. Other categories are not in [uiState]. */
    fun selectAll() {
        val items = (uiState.value as? ReviewUiState.Items)?.items ?: return
        write(items.map { item -> item.stableKey }.toSet())
    }

    fun clearSelection() {
        write(emptySet())
    }

    /**
     * Back and the system back gesture.
     *
     * Returns true when a selection was cleared. The caller leaves the screen
     * only when this returns false, so the first back exits selection and the
     * next back returns home.
     */
    fun consumeBack(): Boolean {
        if (visibleNow().isEmpty()) return false
        clearSelection()
        return true
    }

    /**
     * Marks the visible selection kept, in one [ReviewDecisions.markKept] call.
     * The grid drops the rows when [uiState] emits the pending list without them.
     *
     * A successful Keep replaces the snackbar, so Undo covers only this batch
     * and not an earlier one. A failed write leaves the selection in place and
     * shows [ReviewNotice.KeepFailed] instead of "N kept".
     *
     * On the page of kept items this is Put back: the rows go back to pending.
     */
    fun keepSelected() {
        keep(selectedMediaKeys()) { write(emptySet()) }
    }

    /**
     * Keep (or Put back) for just [item], from the card or the full view,
     * without touching the selection (which holds the items picked to clear).
     * The snackbar and Undo work the same as for [keepSelected].
     */
    fun keepOne(item: ReviewItem) {
        keep(listOf(MediaKey(item.mediaType, item.id)))
    }

    private fun keep(keys: List<MediaKey>, onSaved: () -> Unit = {}) {
        if (keepInFlight || trashStarting || trash.active.value) return
        if (keys.isEmpty()) return
        keepInFlight = true
        viewModelScope.launch {
            try {
                if (category.kept) decisions.markPending(keys) else decisions.markKept(keys)
                onSaved()
                if (category.kept) {
                    _keepNotice.value = ReviewNotice.PutBack(keys)
                } else {
                    _keepNotice.value = ReviewNotice.Kept(keys)
                    _visit.update { visit -> visit.copy(kept = visit.kept + keys) }
                }
            } catch (cancelled: CancellationException) {
                // CancellationException extends Exception. Treating it as a
                // database failure would swallow a coroutine cancel, the same
                // mistake as a Java catch (Exception) that also catches the
                // interrupt used to stop a thread. Rethrow so the job stops.
                throw cancelled
            } catch (_: Exception) {
                _keepNotice.value = if (category.kept) ReviewNotice.PutBackFailed else ReviewNotice.KeepFailed
            } finally {
                keepInFlight = false
            }
        }
    }

    /**
     * Asks the system to move the visible selection to trash, in batches of
     * [MAX_TRASH_BATCH]. Nothing is marked until the system returns OK for a
     * batch. Cancel keeps the selection; so does a failure, which also shows
     * [ReviewNotice.TrashFailed]. The selection is cleared only after the
     * last batch succeeded.
     */
    fun trashSelected() {
        if (keepInFlight || trashStarting || trash.active.value) return
        val selected = visibleNow()
        val items = (uiState.value as? ReviewUiState.Items)?.items.orEmpty()
            .filter { item -> item.stableKey in selected }
            .map { item -> TrashItem(MediaKey(item.mediaType, item.id), item.contentUri) }
        if (items.isEmpty()) return
        // start() is suspend (the existence check runs off the main thread).
        // trashStarting covers the gap before the coordinator turns active.
        trashStarting = true
        viewModelScope.launch {
            try {
                trash.start(items)
            } finally {
                trashStarting = false
            }
        }
    }

    /** The screen launched batch [id]; clear it so it is never launched twice. */
    fun onTrashLaunched(id: Int) {
        trash.acknowledge(id)
    }

    /** The system dialog returned. [ok] is `resultCode == Activity.RESULT_OK`. */
    fun onTrashResult(ok: Boolean) {
        viewModelScope.launch { trash.onResult(ok) }
    }

    private fun saveTrashProgress(progress: TrashProgress?) {
        savedState[TRASH_CURRENT] = progress?.current?.mapTo(ArrayList()) { it.toStableKey() }
        savedState[TRASH_REMAINING] = progress?.remaining?.mapTo(ArrayList()) { it.toStableKey() }
    }

    private fun readTrashProgress(): TrashProgress? {
        val current = savedState.get<ArrayList<String>>(TRASH_CURRENT)?.mapNotNull(::parseStableKey)
        if (current.isNullOrEmpty()) return null
        val remaining = savedState.get<ArrayList<String>>(TRASH_REMAINING)?.mapNotNull(::parseStableKey)
        return TrashProgress(current, remaining.orEmpty())
    }

    /** After a restore the URIs are gone; read them from the grid by key. */
    private fun uriForKey(key: MediaKey): String? {
        val items = (uiState.value as? ReviewUiState.Items)?.items ?: return null
        return items.firstOrNull { it.mediaType == key.type && it.id == key.id }?.contentUri
    }

    /** The user left the list. The next visit counts from zero. */
    fun endVisit() {
        _visit.value = Visit()
    }

    /**
     * Snackbar action. Puts the most recent successful Keep back to pending,
     * or keeps again what was just put back.
     *
     * Undo covers only that latest Keep. A new Keep replaces this snackbar,
     * so the previous batch can no longer be restored from here.
     *
     * A failed write leaves those rows kept and shows [ReviewNotice.UndoFailed]
     * instead of clearing the snackbar.
     */
    fun undoKeep() {
        val notice = _keepNotice.value
        viewModelScope.launch {
            try {
                when (notice) {
                    is ReviewNotice.Kept -> {
                        decisions.markPending(notice.keys)
                        _visit.update { visit -> visit.copy(kept = visit.kept - notice.keys.toSet()) }
                    }
                    is ReviewNotice.PutBack -> decisions.markKept(notice.keys)
                    else -> return@launch
                }
                if (_keepNotice.value == notice) {
                    _keepNotice.value = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _keepNotice.value = ReviewNotice.UndoFailed
            }
        }
    }

    /** The snackbar was swiped away. The kept rows stay kept. */
    fun dismissKeepNotice() {
        _keepNotice.value = null
    }

    private fun selectedMediaKeys(): List<MediaKey> {
        val selected = visibleNow()
        val items = (uiState.value as? ReviewUiState.Items)?.items.orEmpty()
        return items.filter { item -> item.stableKey in selected }.map { item ->
            MediaKey(type = item.mediaType, id = item.id)
        }
    }

    private fun visibleNow(): Set<String> = visibleSelection(uiState.value, _selection.value)

    private fun write(keys: Set<String>) {
        _selection.value = keys
        // ArrayList<String> is one of the types a Bundle can store. A Kotlin
        // Set is not. The copy is so a later edit of the set cannot change
        // the value already sitting in the handle.
        savedState[SELECTED_KEYS] = ArrayList(keys)
    }

    private fun readSelection(): Set<String> {
        return savedState.get<ArrayList<String>>(SELECTED_KEYS)?.toSet() ?: emptySet()
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val SELECTED_KEYS = "review.selectedKeys"
        const val TRASH_CURRENT = "review.trashCurrent"
        const val TRASH_REMAINING = "review.trashRemaining"
    }
}

/**
 * Keys the grid should draw as selected.
 *
 * While [ReviewUiState.Loading], the saved set is shown as-is: the list has
 * not arrived, and intersecting with an empty grid would wipe a restored
 * selection. After that, keys that are not on screen are hidden. The stored
 * set is what survives rotation; this function is the set the top bar counts.
 */
internal fun visibleSelection(state: ReviewUiState, stored: Set<String>): Set<String> {
    if (state is ReviewUiState.Loading) return stored
    val visible = (state as? ReviewUiState.Items)?.items?.map { item -> item.stableKey }?.toSet().orEmpty()
    return stored.intersect(visible)
}

internal fun reviewViewModelFactory(
    category: ReviewCategory,
    states: Flow<ReviewUiState>,
    decisions: ReviewDecisions,
    trashRequests: TrashRequestFactory<IntentSender>,
    uriExists: UriExists,
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        if (modelClass.isAssignableFrom(ReviewViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return ReviewViewModel(
                category = category,
                states = states,
                decisions = decisions,
                trashRequests = trashRequests,
                uriExists = uriExists,
                // createSavedStateHandle reads the Activity's SavedStateRegistry
                // out of [extras]. The compose viewModel() call puts that
                // registry there. A Java factory would take the same registry
                // in its constructor.
                savedState = extras.createSavedStateHandle(),
            ) as T
        }
        error("Unknown ViewModel: $modelClass")
    }
}
