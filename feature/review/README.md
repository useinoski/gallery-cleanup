# :feature:review

Owned by developer 2.

The per-item review grid. Public entries:

```kotlin
@Composable
fun ReviewRoute(category: MediaCategory, onBack: () -> Unit)   // the real one
@Composable
fun ReviewRoute(category: ScanCategory, onBack: () -> Unit)    // adapter for :app
```

The `MediaCategory` overload lists `RoomScanResultStore.observePending(MediaCategory)`, which reads the `item_category` table: still pending, scored, and not removed. Kept, trashed, failed, and removed rows are absent. An empty list means "not in any list", never "clean". `MediaCategory.toReviewCategory()` is the one mapping to a key, title, and blur flag; the grid does not switch on the enum. `reviewCategoryOrder` is `MediaCategory.entries`: Sensitive (nudity), then Immodest (suggestive) as its own list right after it.

Sensitive and Immodest thumbnails start blurred, both through `MediaCategory.sensitive`, on a plain cell and a selected cell. API 30, where `Modifier.blur` is a no-op, draws a heavily downscaled bitmap, or an opaque placeholder when the thumbnail did not load. Tap-to-reveal is remembered only while the screen is open. A selected Sensitive or Immodest cell stays blurred.

**ScanCategory adapter.** `:app` still calls the `ScanCategory` overload. `ScanCategory.toMediaCategoryOrNull()` maps Sensitive, Immodest, Screenshot, People, Video, and AlcoholGambling (to Experimental) onto the `MediaCategory` overload. Audio and Unflagged have no twin, so they take a legacy path: `observePending(ScanCategory)` on the scan bucket, not blurred. (The scanner writes no `item_category` rows for Audio.) Move `:app` to the `MediaCategory` overload, then delete the adapter and the legacy path.

**The scanner must write `item_category`.** Newly scanned items only appear here once the scanner calls `RoomScanResultStore.replaceCategories`. On main today the app's scanner does not call it. Only the v3 to v4 migration backfill populated `item_category`, so items scanned after the upgrade are missing from these lists until the scanner is wired up.

Long-press starts multi-select. Tap then toggles a cell. The top bar shows the count, Select all for this category, Clear, and Keep. Back clears the selection before it leaves the screen. The selected keys are stored in the ViewModel `SavedStateHandle` (`Image:5` style strings), so a rotation keeps them. Keep calls `RoomScanResultStore.markKept` once for the whole selection. Those rows leave the grid through `observePending`. A snackbar says "N kept" and Undo calls `markPending`. Undo covers only the most recent Keep. A new Keep replaces the previous Undo. If the keep write fails, the selection stays and the snackbar says "Couldn't keep items. Try again." If the undo write fails, the rows stay kept and the snackbar says "Couldn't undo." A later scan upsert does not turn a kept row back into pending.

Trash sits next to Keep in the selection bar. It never deletes a file: the app asks the system with `MediaStore.createTrashRequest(contentResolver, uris, true)` and the user confirms in the system dialog (no new permission, no `ContentResolver.delete`). `TrashCoordinator` splits the visible selection into batches of at most 2000 URIs (`MAX_TRASH_BATCH`) and runs one dialog at a time. The ViewModel publishes the next request as `trashLaunch`; the screen launches it once with `StartIntentSenderForResult` and acknowledges it, so recomposition or rotation never launches the same batch twice. On `RESULT_OK` for a batch, only that batch is marked with `RoomScanResultStore.markTrashed` (those rows leave the grid through `observePending`), then the next batch starts. After the last batch the selection is cleared. Any other result (cancel) stops the chain and keeps the selection; batches already trashed stay trashed, and their keys drop out of the visible selection. If building a request throws (for example `SecurityException`) or `markTrashed` throws, nothing more is marked, the chain stops, the selection stays, and the snackbar says "Couldn't move items to trash. Try again." Keep and Trash are disabled while a trash chain runs.

Rotation: the ViewModel survives, so the chain continues. Process death: the current batch keys and the remaining keys are saved in the `SavedStateHandle` as `ArrayList<String>` (`Image:5` style), so a result delivered after restore still marks the right rows; URIs for the remaining batches are looked up from the grid by key (a file no longer listed is skipped). Limitation: if the process died and the system never delivers the result, nothing is marked and the user has to trash again; the restored state does not show the buttons as disabled.

`ReviewRoute` sets `FLAG_SECURE` on the host window while it is composed and clears the flag on dispose. Home is screenshot-able.

Trash and the locked folder are not in this module. Do not request `MANAGE_EXTERNAL_STORAGE` or `MANAGE_MEDIA`. Do not add `INTERNET`.
