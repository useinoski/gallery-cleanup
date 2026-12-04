package com.useinoski.gallerycleanup.ui.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.useinoski.gallerycleanup.R
import com.useinoski.gallerycleanup.detection.ThirdPartyNotices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the notices file that :detection merges into the app's assets, off the
 * main thread, and shows it. The model's Apache-2.0 licence and the ML Kit
 * terms ask for these notices to be available to the user.
 */
@Composable
fun NoticesRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val text by produceState<String?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) { ThirdPartyNotices.readAsset(context) }
    }
    NoticesScreen(text = text, onBack = onBack)
}

/** [text] is null while the file is loading. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoticesScreen(text: String?, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.notices_title),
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
        Text(
            text = text ?: stringResource(R.string.notices_loading),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        )
    }
}
