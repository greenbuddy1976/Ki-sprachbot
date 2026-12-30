package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.screens.BigButton
import com.example.ui.screens.BigText
import com.example.ui.screens.DownloadStatus
import com.example.ui.screens.KeepScreenOn
import com.example.voice.DownloadProgress
import com.example.voice.WhisperModel

/** Shown when the recognizer of the phone fails: one tap loads the app's own one. */
@Composable
fun OwnRecognitionCard(
    model: WhisperModel,
    progress: DownloadProgress?,
    error: String?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.own_recognition_hint), style = BigText)
            if (error != null) Text(error, style = BigText, color = MaterialTheme.colorScheme.error)
            if (progress != null) {
                KeepScreenOn()
                DownloadStatus(model.id, progress, onCancel)
            } else {
                BigButton(
                    text = stringResource(R.string.offline_download, (model.downloadBytes / 1_000_000L).toInt()),
                    icon = Icons.Filled.Download,
                    onClick = onDownload,
                    testTag = "download_own_recognition"
                )
            }
        }
    }
}
