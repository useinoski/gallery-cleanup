package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.detection.MediaDetector

/**
 * Every `model_version` the current pipeline still writes.
 *
 * A detector row stores `detectorId|modelVersion`, the same text
 * [com.useinoski.gallerycleanup.detection.DetectionScoring.reviewIdentity]
 * builds. Audio rule rows store [FlagPolicy.AUDIO_RULE]. Videos are scored
 * by the detectors now, so the retired [FlagPolicy.VIDEO_RULE] is left out
 * and old video rows are scored once.
 * A clean photo stores [FlagPolicy.NONE]. A video listed only for its music
 * stores the music model's identity, passed in [otherIdentities].
 *
 * [com.useinoski.gallerycleanup.data.RoomScanResultStore.keysNeedingRescan]
 * returns a scored row whose version is missing from this set. Leaving out
 * [FlagPolicy.NONE] would classify every clean photo again on the next scan.
 * Rows from the retired screenshot rule are eligible for rescoring.
 * Failed rows are returned regardless of their version.
 */
internal fun pipelineModelVersions(
    detectors: Iterable<MediaDetector>,
    otherIdentities: Iterable<String> = emptyList(),
): Set<String> {
    val versions = LinkedHashSet<String>()
    for (detector in detectors) {
        require(detector.id.isNotBlank()) { "detectorId is blank" }
        require(detector.modelVersion.isNotBlank()) { "modelVersion is blank" }
        versions += detector.id + "|" + detector.modelVersion
    }
    // Detectors that are not MediaDetectors (the music model), as `id|version`.
    versions += otherIdentities
    versions += FlagPolicy.AUDIO_RULE
    versions += FlagPolicy.NONE
    return versions
}
