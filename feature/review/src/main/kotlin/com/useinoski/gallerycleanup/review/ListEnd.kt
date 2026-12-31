package com.useinoski.gallerycleanup.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * An empty list. After the user decided on something in this [visit] it says
 * what they did, and offers the [next] list with items or says there is none.
 */
@Composable
internal fun ListEnd(
    category: ReviewCategory,
    visit: Visit,
    next: ReviewCategory?,
    onOpenNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val decided = !category.kept && (visit.removed.isNotEmpty() || visit.kept.isNotEmpty())
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (!decided) {
            Line(stringResource(if (category.kept) R.string.review_kept_empty else R.string.review_empty))
        } else {
            Text(
                text = stringResource(R.string.review_end_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            val removed = visit.removed.size
            val kept = visit.kept.size
            if (removed > 0) Line(pluralStringResource(R.plurals.review_end_removed, removed, removed))
            if (kept > 0) Line(pluralStringResource(R.plurals.review_end_kept, kept, kept))
            if (removed > 0) {
                Text(
                    text = stringResource(R.string.review_end_trash),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            if (next == null) Line(stringResource(R.string.review_end_last))
        }
        NextListButton(next, onOpenNext)
    }
}

/** Opens the next list that has items. Nothing when there is none. */
@Composable
internal fun NextListButton(next: ReviewCategory?, onOpenNext: () -> Unit) {
    if (next == null) return
    Button(
        onClick = onOpenNext,
        shape = CircleShape,
        modifier = Modifier.padding(top = 24.dp).height(52.dp),
    ) {
        Text(stringResource(R.string.review_end_next, stringResource(next.titleRes)))
    }
}

@Composable
private fun Line(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 8.dp),
    )
}
