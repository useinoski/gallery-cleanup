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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.useinoski.gallerycleanup.R
import com.useinoski.gallerycleanup.media.category.OldItemMonths
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.settings.NudityStrictness
import com.useinoski.gallerycleanup.ui.home.categoryLabel
import com.useinoski.gallerycleanup.ui.home.homeTiles

/**
 * Which review lists Home shows, and how strict the nudity filter is.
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
    oldItemMonths: OldItemMonths = OldItemMonths.Six,
    onOldItemMonths: (OldItemMonths) -> Unit = {},
) {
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
            homeTiles.forEach { category ->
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
            SectionTitle(R.string.settings_nudity_title)
            Text(
                text = stringResource(R.string.settings_nudity_help),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Column(Modifier.selectableGroup()) {
                NudityStrictness.entries.forEach { level ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = level == nudityStrictness,
                                role = Role.RadioButton,
                                onClick = { onNudityStrictness(level) },
                            )
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = level == nudityStrictness, onClick = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(
                                text = stringResource(strictnessLabel(level)),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = stringResource(strictnessHelp(level)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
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
            SectionTitle(R.string.settings_old_items_title)
            Text(
                text = stringResource(R.string.settings_old_items_help),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Column(Modifier.selectableGroup()) {
                OldItemMonths.entries.forEach { window ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = window == oldItemMonths,
                                role = Role.RadioButton,
                                onClick = { onOldItemMonths(window) },
                            )
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = window == oldItemMonths, onClick = null)
                        Text(
                            text = stringResource(oldItemsLabel(window)),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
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

private fun oldItemsLabel(window: OldItemMonths): Int = when (window) {
    OldItemMonths.One -> R.string.old_items_1
    OldItemMonths.Three -> R.string.old_items_3
    OldItemMonths.Six -> R.string.old_items_6
    OldItemMonths.Twelve -> R.string.old_items_12
}

private fun strictnessHelp(level: NudityStrictness): Int = when (level) {
    NudityStrictness.Relaxed -> R.string.strictness_relaxed_help
    NudityStrictness.Balanced -> R.string.strictness_balanced_help
    NudityStrictness.Strict -> R.string.strictness_strict_help
}
