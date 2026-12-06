package com.useinoski.gallerycleanup.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.useinoski.gallerycleanup.R
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.settings.NudityStrictness
import com.useinoski.gallerycleanup.settings.optInCategories
import com.useinoski.gallerycleanup.ui.home.categoryLabel
import com.useinoski.gallerycleanup.ui.home.homeTiles

/**
 * Which review lists Home shows, the People filter (Women or Men list),
 * and how strict the nudity filter is.
 *
 * Every event is a parameter, like [com.useinoski.gallerycleanup.ui.home.HomeScreen],
 * so a test can render it without a ViewModel or preferences.
 *
 * The switch and the radio button are drawn inside a row that handles the
 * click, and their own `onCheckedChange` / `onClick` are null. TalkBack then
 * reads the label and the state as one item, and a tap anywhere on the row
 * changes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewSettingsScreen(
    hiddenCategories: Set<MediaCategory>,
    nudityStrictness: NudityStrictness,
    rescorePending: Boolean,
    onCategoryShown: (MediaCategory, Boolean) -> Unit,
    onNudityStrictness: (NudityStrictness) -> Unit,
    onBack: () -> Unit,
    onOpenNotices: () -> Unit = {},
    scanRunning: Boolean = false,
    onRescanEverything: (includeKept: Boolean) -> Unit = {},
) {
    var confirmRescan by rememberSaveable { mutableStateOf(false) }
    if (confirmRescan) {
        RescanEverythingDialog(
            onConfirm = { includeKept ->
                confirmRescan = false
                onRescanEverything(includeKept)
            },
            onDismiss = { confirmRescan = false },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(stringResource(R.string.settings_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            SectionTitle(R.string.settings_lists_title)
            Text(
                text = stringResource(R.string.settings_lists_help),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            homeTiles.filter { tile -> tile !in optInCategories }.forEach { category ->
                val shown = category !in hiddenCategories
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = shown,
                            role = Role.Switch,
                            onValueChange = { checked -> onCategoryShown(category, checked) },
                        )
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(categoryLabel(category)),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = shown, onCheckedChange = null)
                }
            }

            Spacer(Modifier.height(24.dp))
            SectionTitle(R.string.settings_people_title)
            Text(
                text = stringResource(R.string.settings_people_help),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            val peopleChoice = peopleFilterChoice(hiddenCategories)
            Column(Modifier.selectableGroup()) {
                PeopleChoice.entries.forEach { choice ->
                    ChoiceRow(
                        selected = choice == peopleChoice,
                        label = choice.label,
                        help = choice.help,
                        onClick = {
                            optInCategories.forEach { category ->
                                onCategoryShown(category, category == choice.shows)
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            SectionTitle(R.string.settings_nudity_title)
            Text(
                text = stringResource(R.string.settings_nudity_help),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Column(Modifier.selectableGroup()) {
                NudityStrictness.entries.forEach { level ->
                    ChoiceRow(
                        selected = level == nudityStrictness,
                        label = strictnessLabel(level),
                        help = strictnessHelp(level),
                        onClick = { onNudityStrictness(level) },
                    )
                }
            }
            if (rescorePending) {
                Spacer(Modifier.height(12.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.settings_nudity_pending),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            SectionTitle(R.string.settings_rescan_title)
            Text(
                text = stringResource(
                    if (scanRunning) R.string.settings_rescan_busy else R.string.settings_rescan_help,
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { confirmRescan = true },
                enabled = !scanRunning,
            ) {
                Text(stringResource(R.string.settings_rescan_button))
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.settings_footer),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onOpenNotices) {
                Text(stringResource(R.string.settings_notices))
            }
        }
    }
}

/**
 * Confirms "Rescan everything". Kept items stay kept unless the box is
 * ticked; trashed items are not touched either way.
 */
@Composable
private fun RescanEverythingDialog(
    onConfirm: (includeKept: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var includeKept by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_rescan_dialog_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.settings_rescan_dialog_body),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = includeKept,
                            role = Role.Checkbox,
                            onValueChange = { checked -> includeKept = checked },
                        )
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = includeKept, onCheckedChange = null)
                    Text(
                        text = stringResource(R.string.settings_rescan_include_kept),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(includeKept) }) {
                Text(stringResource(R.string.settings_rescan_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_rescan_cancel))
            }
        },
    )
}

/** One radio row: the whole row is the click target, so TalkBack reads it as one item. */
@Composable
private fun ChoiceRow(
    selected: Boolean,
    @StringRes label: Int,
    @StringRes help: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(help),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The People filter's three choices. The choice is not stored on its own:
 * it is which of [optInCategories] is shown, so Home and this screen read
 * the same hidden-list setting.
 */
internal enum class PeopleChoice(val shows: MediaCategory?, @StringRes val label: Int, @StringRes val help: Int) {
    Off(null, R.string.people_filter_off, R.string.people_filter_off_help),
    Women(MediaCategory.Women, R.string.people_filter_women, R.string.people_filter_women_help),
    Men(MediaCategory.Men, R.string.people_filter_men, R.string.people_filter_men_help),
}

/** Women or Men when exactly that list is shown, otherwise Off. */
internal fun peopleFilterChoice(hidden: Set<MediaCategory>): PeopleChoice {
    val shown = optInCategories - hidden
    return PeopleChoice.entries.firstOrNull { choice -> choice.shows != null && shown == setOf(choice.shows) }
        ?: PeopleChoice.Off
}

@Composable
private fun SectionTitle(@StringRes text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier
            .padding(bottom = 4.dp)
            .semantics { heading() },
    )
}

private fun strictnessLabel(level: NudityStrictness): Int = when (level) {
    NudityStrictness.Relaxed -> R.string.strictness_relaxed
    NudityStrictness.Balanced -> R.string.strictness_balanced
    NudityStrictness.Strict -> R.string.strictness_strict
}

private fun strictnessHelp(level: NudityStrictness): Int = when (level) {
    NudityStrictness.Relaxed -> R.string.strictness_relaxed_help
    NudityStrictness.Balanced -> R.string.strictness_balanced_help
    NudityStrictness.Strict -> R.string.strictness_strict_help
}
