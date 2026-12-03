package com.useinoski.gallerycleanup.data

/**
 * What the user has decided for one scanned item.
 *
 * Room stores the constant name (`Pending`, not `0`). Renaming a constant is
 * a schema change.
 */
enum class ReviewStatus {
    /** Waiting for a decision. The review lists show only these rows. */
    Pending,

    /** The user chose keep. A later scan must not replace the row. */
    Kept,

    /**
     * The user chose trash. A cancelled dialog can put the row back with
     * [RoomScanResultStore.markPending]. A scan that finds the file again
     * returns the row to pending with [RoomScanResultStore.restoreTrashed].
     */
    Trashed,
}
