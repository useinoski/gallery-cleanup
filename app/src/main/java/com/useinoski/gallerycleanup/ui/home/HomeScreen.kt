package com.useinoski.gallerycleanup.ui.home

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.useinoski.gallerycleanup.R
import com.useinoski.gallerycleanup.media.AudioScanRequest
import com.useinoski.gallerycleanup.media.MediaCounts
import com.useinoski.gallerycleanup.media.audioScanRequest
import com.useinoski.gallerycleanup.model.LibraryAccess
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.model.MediaType
import com.useinoski.gallerycleanup.model.PermissionState
import com.useinoski.gallerycleanup.model.ScanPhase
import com.useinoski.gallerycleanup.model.ScanProgress
import com.useinoski.gallerycleanup.scan.scanAppearsRunning
import java.text.NumberFormat
import kotlin.random.Random

/**
 * Counts for whatever the user has allowed. Every event is a parameter, so a
 * test can render a partial grant or a blocked audio grant without a device
 * and without MediaStore. The ViewModel is not referenced from here.
 */
@Composable
fun HomeScreen(
    access: LibraryAccess,
    counts: MediaCounts,
    audioScanningEnabled: Boolean,
    loading: Boolean,
    failed: Boolean,
    sdkInt: Int,
    onSelectMore: () -> Unit,
    onAllowAll: () -> Unit,
    onAllowImages: () -> Unit,
    onAllowVideos: () -> Unit,
    onTurnOnAudio: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    scan: ScanProgress,
    workActive: Boolean = false,
    onStartScan: () -> Unit,
    onCancelScan: () -> Unit,
    flaggedCounts: HomeTileCounts = emptyHomeTileCounts(),
    onOpenReview: (MediaCategory) -> Unit = {},
    hiddenCategories: Set<MediaCategory> = emptySet(),
    onOpenReviewSettings: () -> Unit = {},
    videoScanningEnabled: Boolean = true,
    onVideoScanningChange: (Boolean) -> Unit = {},
    onStartClearing: (MediaCategory) -> Unit = onOpenReview,
    now: () -> Long = SystemClock::uptimeMillis,
    keptCount: Int = 0,
    onOpenKept: () -> Unit = {},
) {
    val visibleTiles = homeTiles.filter { tile -> tile !in hiddenCategories }
    val tilesToClear = visibleTiles.toClear()
    val left = flaggedCounts.totalIn(tilesToClear)
    val running = scanAppearsRunning(scan.phase, workActive)
    val canScan = access.images.canRead || access.videos.canRead || (access.audio.canRead && audioScanningEnabled)
    // Everything that moves when the scan starts or stops goes through the guard.
    val guard = remember { TapGuard(now) }
    SideEffect { guard.onLayout(running) }
    val firstToClear = tilesToClear.firstOrNull { tile -> flaggedCounts[tile] > 0 }
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        WaterHeader(
            left = left,
            // With every list turned off, a zero would read as "all clear"
            // although items may be waiting in the lists that are hidden.
            showCount = visibleTiles.isNotEmpty() && (running || scan.phase != ScanPhase.Idle || left > 0),
            message = when {
                running -> R.string.scan_running
                scan.phase == ScanPhase.AccessRevoked && accessIsBack(scan, access, canScan) -> R.string.scan_access_back
                else -> scanMessage(scan.phase)
            },
            scan = scan,
            running = running,
            loading = loading,
            onOpenReviewSettings = onOpenReviewSettings,
        )
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            if (loading && counts.images == null && counts.videos == null && counts.music == null) {
                Text(
                    text = stringResource(R.string.counting),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (failed) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.read_error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyLarge,
                )
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.try_again))
                }
            }
            if (scan.phase != ScanPhase.Idle || flaggedCounts.totalIn(visibleTiles) > 0) {
                CategoryRows(flaggedCounts, visibleTiles) { category -> guard.tap { onOpenReview(category) } }
            }
            if (keptCount > 0) KeptRow(keptCount) { guard.tap(onOpenKept) }
            if (firstToClear != null && !running) {
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { guard.tap { onStartClearing(firstToClear) } },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary,
                    ),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(stringResource(R.string.home_start_clearing), style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = stringResource(R.string.home_start_clearing_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            ScanControls(
                running = running,
                canScan = canScan,
                prominent = firstToClear == null,
                completed = scan.phase == ScanPhase.Completed,
                showVideoSwitch = access.videos.canRead,
                videoScanningEnabled = videoScanningEnabled,
                onVideoScanningChange = { enabled -> guard.tap { onVideoScanningChange(enabled) } },
                onStartScan = { guard.tap(onStartScan) },
                onCancelScan = { guard.tap(onCancelScan) },
            )
            SectionTitle(stringResource(R.string.home_library_title))
            CountCards(
                access = access,
                counts = counts,
                onAllowImages = onAllowImages,
                onAllowVideos = onAllowVideos,
                onOpenSettings = onOpenSettings,
            )
            if (access.visualIsPartial) {
                Spacer(Modifier.height(12.dp))
                PartialBanner(onSelectMore = onSelectMore, onAllowAll = onAllowAll)
            }
            Spacer(Modifier.height(12.dp))
            AudioCard(
                access = access,
                counts = counts,
                audioScanningEnabled = audioScanningEnabled,
                sdkInt = sdkInt,
                onTurnOnAudio = onTurnOnAudio,
                onOpenSettings = onOpenSettings,
            )
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.home_footer),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))
        }
    }
}

/**
 * The block of water at the top of Home. The big number is what is still
 * waiting in the lists that are turned on, without the lists that nothing
 * flagged ([toClear]). Each waiting item is drawn as a bubble (up to
 * [MAX_BUBBLES]), so the water calms down as the user clears items and is
 * still when nothing is left.
 *
 * Before the first scan there is nothing to count, so the header shows the
 * title instead of a zero.
 */
@Composable
private fun WaterHeader(
    left: Int,
    showCount: Boolean,
    message: Int,
    scan: ScanProgress,
    running: Boolean,
    loading: Boolean,
    onOpenReviewSettings: () -> Unit,
) {
    val top = MaterialTheme.colorScheme.tertiary
    val bottom = MaterialTheme.colorScheme.tertiaryContainer
    val onWater = MaterialTheme.colorScheme.onTertiary
    val ground = MaterialTheme.colorScheme.background
    val bubbles = remember(left) { bubblePositions(left.coerceAtMost(MAX_BUBBLES)) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(top, bottom))),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            bubbles.forEach { bubble ->
                drawCircle(
                    color = onWater.copy(alpha = 0.5f),
                    radius = bubble.radius.dp.toPx(),
                    center = Offset(size.width * bubble.x, size.height * bubble.y),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            val waveTop = size.height - WAVE_HEIGHT.dp.toPx()
            val wave = Path().apply {
                moveTo(0f, waveTop + 14.dp.toPx())
                cubicTo(
                    size.width * 0.25f, waveTop - 6.dp.toPx(),
                    size.width * 0.45f, waveTop + 2.dp.toPx(),
                    size.width * 0.6f, waveTop + 16.dp.toPx(),
                )
                cubicTo(
                    size.width * 0.75f, waveTop + 28.dp.toPx(),
                    size.width * 0.9f, waveTop + 6.dp.toPx(),
                    size.width, waveTop + 8.dp.toPx(),
                )
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(wave, ground)
        }
        Column(
            modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = (WAVE_HEIGHT + 12).dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = onWater,
                )
                Text(
                    text = stringResource(R.string.app_name_arabic),
                    style = MaterialTheme.typography.titleLarge,
                    color = onWater,
                    modifier = Modifier.padding(start = 10.dp).weight(1f),
                )
                // onOpenSettings is the system app-info page for permissions.
                // This one is the app's own review settings screen.
                TextButton(
                    onClick = onOpenReviewSettings,
                    colors = ButtonDefaults.textButtonColors(contentColor = onWater),
                ) {
                    Text(stringResource(R.string.settings_open))
                }
            }
            Spacer(Modifier.height(12.dp))
            if (showCount) {
                Text(
                    text = NumberFormat.getIntegerInstance().format(left),
                    style = MaterialTheme.typography.displayLarge,
                    color = onWater,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = if (left == 0 && !running && scan.phase == ScanPhase.Completed) {
                        stringResource(R.string.home_all_clear)
                    } else {
                        pluralStringResource(R.plurals.home_left_to_clear, left)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = onWater,
                )
            } else {
                Text(
                    text = stringResource(R.string.home_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = onWater,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Column(modifier = Modifier.padding(end = 12.dp)) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = onWater.copy(alpha = 0.9f),
                )
                if (running || loading) {
                    Spacer(Modifier.height(10.dp))
                    if (running && scan.total > 0) {
                        val fraction = (scan.scanned.toFloat() / scan.total.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { fraction },
                            color = onWater,
                            trackColor = onWater.copy(alpha = 0.25f),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(R.string.scan_progress, scan.scanned, scan.total),
                            style = MaterialTheme.typography.titleMedium,
                            color = onWater,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    } else {
                        LinearProgressIndicator(
                            color = onWater,
                            trackColor = onWater.copy(alpha = 0.25f),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (running) {
                    scan.byType.forEach { progress ->
                        Text(
                            text = stringResource(
                                R.string.scan_type_progress,
                                stringResource(typeLabel(progress.type)),
                                progress.scanned,
                                progress.total,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = onWater.copy(alpha = 0.9f),
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

private const val MAX_BUBBLES = 18
private const val WAVE_HEIGHT = 36

/** One bubble: [x] and [y] are fractions of the header, [radius] is in dp. */
internal data class Bubble(val x: Float, val y: Float, val radius: Float)

/**
 * Where the bubbles go. Seeded, so the same count always draws the same
 * picture and the water does not jump on every recomposition. They stay in
 * the right part of the header, away from the number.
 */
internal fun bubblePositions(count: Int): List<Bubble> {
    val random = Random(BUBBLE_SEED)
    return List(count.coerceAtLeast(0)) {
        Bubble(
            x = 0.6f + random.nextFloat() * 0.35f,
            y = 0.18f + random.nextFloat() * 0.55f,
            radius = 2.5f + random.nextFloat() * 7f,
        )
    }
}

private const val BUBBLE_SEED = 7

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 20.dp, bottom = 6.dp),
    )
}

/**
 * One row per list: name, count, and a thin bar sized against the biggest
 * list. A row with items opens that list; an empty row is not clickable.
 * The row's description ("Nudity: 2") is what TalkBack reads and what tests
 * look up.
 */
@Composable
private fun CategoryRows(
    counts: HomeTileCounts,
    visibleTiles: List<MediaCategory>,
    onOpenReview: (MediaCategory) -> Unit,
) {
    SectionTitle(stringResource(R.string.home_lists_title))
    if (visibleTiles.isEmpty()) {
        Text(
            text = stringResource(R.string.flagged_all_hidden),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val biggest = visibleTiles.maxOf { tile -> counts[tile] }.coerceAtLeast(1)
    visibleTiles.forEach { category ->
        val count = counts[category]
        val label = stringResource(categoryLabel(category))
        val summary = stringResource(R.string.flagged_count, label, count)
        val action = stringResource(R.string.review_open, label)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .then(
                    if (count > 0) {
                        Modifier.clickable(onClickLabel = action, role = Role.Button) { onOpenReview(category) }
                    } else {
                        Modifier
                    },
                )
                .semantics(mergeDescendants = true) { contentDescription = summary }
                .padding(horizontal = 4.dp, vertical = 9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (count > 0) {
                        MaterialTheme.colorScheme.onBackground
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = NumberFormat.getIntegerInstance().format(count),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (count > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                if (count > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((count.toFloat() / biggest).coerceIn(0.03f, 1f))
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}

/** Opens the page of kept items. No bar: these are decided, not waiting. */
@Composable
private fun KeptRow(count: Int, onOpen: () -> Unit) {
    val label = stringResource(R.string.home_kept)
    val summary = stringResource(R.string.flagged_count, label, count)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = stringResource(R.string.review_open, label), role = Role.Button, onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = summary }
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = NumberFormat.getIntegerInstance().format(count),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Start or cancel a scan. [prominent] is true when there is nothing to clear,
 * so scanning is the main action; otherwise Start clearing is, and this is
 * the quieter outlined button under it.
 */
@Composable
private fun ScanControls(
    running: Boolean,
    canScan: Boolean,
    prominent: Boolean,
    completed: Boolean,
    showVideoSwitch: Boolean,
    videoScanningEnabled: Boolean,
    onVideoScanningChange: (Boolean) -> Unit,
    onStartScan: () -> Unit,
    onCancelScan: () -> Unit,
) {
    if (running) {
        OutlinedButton(onClick = onCancelScan, shape = CircleShape, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text(stringResource(R.string.scan_cancel))
        }
        return
    }
    if (showVideoSwitch) {
        VideoScanSwitch(videoScanningEnabled, onVideoScanningChange)
        Spacer(Modifier.height(8.dp))
    }
    val label = stringResource(if (completed) R.string.scan_again else R.string.scan_start)
    if (prominent) {
        Button(onClick = onStartScan, enabled = canScan, shape = CircleShape, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    } else {
        OutlinedButton(onClick = onStartScan, enabled = canScan, shape = CircleShape, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text(label)
        }
    }
    if (!canScan) {
        Text(
            text = stringResource(R.string.scan_need_access),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/**
 * Chosen before a scan starts; hidden while one runs, because the running
 * scan already read it. Off is faster: videos are listed but not decoded.
 */
@Composable
private fun VideoScanSwitch(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = stringResource(R.string.scan_videos_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(
                    if (enabled) R.string.scan_videos_on_help else R.string.scan_videos_off_help,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
}

@Suppress("DEPRECATION")
internal fun categoryLabel(category: MediaCategory): Int = when (category) {
    MediaCategory.Sensitive -> R.string.category_nudity
    MediaCategory.Immodest -> R.string.category_suggestive
    MediaCategory.Experimental -> R.string.category_alcohol_gambling
    MediaCategory.Anime -> R.string.category_anime
    MediaCategory.People -> R.string.category_people
    MediaCategory.Women -> R.string.category_women
    MediaCategory.Men -> R.string.category_men
    MediaCategory.Videos -> R.string.label_videos
    MediaCategory.Music -> R.string.category_music
    MediaCategory.OtherAudio -> R.string.category_other_audio
    MediaCategory.Screenshots,
    MediaCategory.ChatImages,
    MediaCategory.OldItems,
    -> error("No Home tile for ${category.name}")
}

/**
 * True when everything the stopped scan was reading can be read again. A scan
 * that found no access at all has no types; then any access is enough.
 */
private fun accessIsBack(scan: ScanProgress, access: LibraryAccess, canScan: Boolean): Boolean =
    canScan && scan.byType.all { progress ->
        when (progress.type) {
            MediaType.Image -> access.images.canRead
            MediaType.Video -> access.videos.canRead
            MediaType.Audio -> access.audio.canRead
        }
    }

private fun scanMessage(phase: ScanPhase): Int = when (phase) {
    ScanPhase.Idle -> R.string.scan_idle
    ScanPhase.Running -> R.string.scan_running
    ScanPhase.Completed -> R.string.scan_done
    ScanPhase.Cancelled -> R.string.scan_cancelled
    ScanPhase.AccessRevoked -> R.string.scan_revoked
    ScanPhase.Failed -> R.string.scan_failed
}

private fun typeLabel(type: MediaType): Int = when (type) {
    MediaType.Image -> R.string.label_photos
    MediaType.Video -> R.string.label_videos
    MediaType.Audio -> R.string.label_audio
}

@Composable
private fun CountCards(
    access: LibraryAccess,
    counts: MediaCounts,
    onAllowImages: () -> Unit,
    onAllowVideos: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    BoxWithConstraints {
        if (maxWidth >= 640.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CountCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.label_photos),
                    state = access.images,
                    count = counts.images,
                    allowLabel = stringResource(R.string.allow_photos),
                    onAllow = onAllowImages,
                    onOpenSettings = onOpenSettings,
                )
                CountCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.label_videos),
                    state = access.videos,
                    count = counts.videos,
                    allowLabel = stringResource(R.string.allow_videos),
                    onAllow = onAllowVideos,
                    onOpenSettings = onOpenSettings,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CountCard(
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.label_photos),
                    state = access.images,
                    count = counts.images,
                    allowLabel = stringResource(R.string.allow_photos),
                    onAllow = onAllowImages,
                    onOpenSettings = onOpenSettings,
                )
                CountCard(
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.label_videos),
                    state = access.videos,
                    count = counts.videos,
                    allowLabel = stringResource(R.string.allow_videos),
                    onAllow = onAllowVideos,
                    onOpenSettings = onOpenSettings,
                )
            }
        }
    }
}

@Composable
private fun CountCard(
    label: String,
    state: PermissionState,
    count: Int?,
    allowLabel: String,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(18.dp)) {
            Text(text = label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            if (state.canRead && count != null) {
                Text(text = NumberFormat.getIntegerInstance().format(count), style = MaterialTheme.typography.headlineLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        count == 0 && state is PermissionState.Partial -> stringResource(R.string.empty_partial)
                        count == 0 -> stringResource(R.string.empty_full)
                        state is PermissionState.Partial -> stringResource(R.string.caption_partial)
                        else -> stringResource(R.string.caption_full)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (state is PermissionState.PermanentlyDenied) {
                Text(text = stringResource(R.string.caption_blocked), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.open_settings)) }
            } else {
                Text(text = stringResource(R.string.caption_denied), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onAllow) { Text(allowLabel) }
            }
        }
    }
}

@Composable
private fun PartialBanner(onSelectMore: () -> Unit, onAllowAll: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(18.dp)) {
            Text(
                text = stringResource(R.string.partial_banner),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onSelectMore, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.select_more))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onAllowAll, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.allow_all))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.allow_all_help),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun AudioCard(
    access: LibraryAccess,
    counts: MediaCounts,
    audioScanningEnabled: Boolean,
    sdkInt: Int,
    onTurnOnAudio: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(
                text = stringResource(R.string.label_audio),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            // Only the total. Before the scan has listened to a file, music or
            // not is a guess from its tags, and the lists would contradict it.
            val total = counts.audio
            if (audioScanningEnabled && access.audio.canRead && total != null) {
                Text(
                    text = pluralStringResource(R.plurals.audio_files, total, total),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = stringResource(R.string.caption_full),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            } else if (access.audio is PermissionState.PermanentlyDenied) {
                Text(text = stringResource(R.string.audio_blocked), style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.open_settings)) }
            } else {
                Text(
                    text = stringResource(R.string.audio_help),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                when (audioScanRequest(sdkInt, access)) {
                    AudioScanRequest.NeedPhotoAccessFirst -> {
                        Text(
                            text = stringResource(R.string.audio_need_photos),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    else -> {
                        Button(onClick = onTurnOnAudio, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.audio_prompt))
                        }
                    }
                }
            }
        }
    }
}
