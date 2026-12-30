package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.DeviceCheck
import com.example.core.VoiceEngineMode
import com.example.ui.StimmKiUiState
import com.example.voice.DownloadProgress
import com.example.voice.OfflineSpeechCatalog
import com.example.voice.PiperVoice
import com.example.voice.WhisperModel

data class OfflineSpeechActions(
    val onDownloadVoice: (PiperVoice) -> Unit,
    val onSelectVoice: (PiperVoice) -> Unit,
    val onPreviewVoice: (PiperVoice) -> Unit,
    val onDeleteVoice: (PiperVoice) -> Unit,
    val onDownloadWhisper: (WhisperModel) -> Unit,
    val onSelectWhisper: (WhisperModel?) -> Unit,
    val onDeleteWhisper: (WhisperModel) -> Unit,
    val onCancelDownload: (String) -> Unit,
    val onDismissError: () -> Unit
)

// Deliberately larger than the app theme: these sections are made for users with low vision.
internal val BigTitle = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
internal val BigText = TextStyle(fontSize = 20.sp, lineHeight = 28.sp)
internal val BigButtonText = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)

/** [moreVoices] are further voices that only show while the user has opened them. */
fun LazyListScope.offlineSpeechSections(
    state: StimmKiUiState,
    actions: OfflineSpeechActions,
    showMoreVoices: Boolean,
    onToggleMoreVoices: () -> Unit,
    moreVoices: LazyListScope.() -> Unit = {}
) {
    val models = state.offlineModels

    item(key = "offline_voices_header") {
        if (models.downloads.isNotEmpty()) KeepScreenOn()
        SectionHeader(
            title = stringResource(R.string.offline_voices_title),
            hint = stringResource(R.string.offline_voices_hint)
        )
    }
    if (models.error != null) {
        item(key = "offline_models_error") { ErrorCard(models.error, actions.onDismissError) }
    }
    voiceCards(OfflineSpeechCatalog.builtInVoices, state, actions)

    item(key = "more_voices_toggle") {
        BigOutlinedButton(
            text = stringResource(if (showMoreVoices) R.string.offline_voices_less else R.string.offline_voices_more),
            icon = if (showMoreVoices) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            onClick = onToggleMoreVoices,
            testTag = "more_voices_toggle"
        )
    }
    if (showMoreVoices) {
        voiceCards(OfflineSpeechCatalog.piperVoices, state, actions)
        moreVoices()
    }

    item(key = "whisper_header") {
        SectionHeader(
            title = stringResource(R.string.whisper_title),
            hint = stringResource(R.string.whisper_hint)
        )
    }
    items(OfflineSpeechCatalog.whisperModels, key = { "whisper_${it.id}" }) { model ->
        val ramGb = deviceRamGb()
        ModelCard(
            id = model.id,
            title = model.displayName,
            description = model.description,
            downloadBytes = model.downloadBytes,
            isInstalled = model.id in models.installed,
            isActive = state.selectedWhisperModelId == model.id && model.id in models.installed,
            progress = models.downloads[model.id],
            warning = if (ramGb < model.recommendedRamGb) {
                stringResource(R.string.whisper_low_memory, ramGb, model.recommendedRamGb)
            } else null,
            onDownload = { actions.onDownloadWhisper(model) },
            onCancel = { actions.onCancelDownload(model.id) },
            onSelect = { actions.onSelectWhisper(model) },
            onDelete = { actions.onDeleteWhisper(model) }
        ) {
            if (state.selectedWhisperModelId == model.id) {
                BigOutlinedButton(
                    text = stringResource(R.string.whisper_use_android),
                    onClick = { actions.onSelectWhisper(null) },
                    testTag = "whisper_off_${model.id}"
                )
            }
        }
    }
}

private fun LazyListScope.voiceCards(
    voices: List<PiperVoice>,
    state: StimmKiUiState,
    actions: OfflineSpeechActions
) {
    val models = state.offlineModels
    items(voices, key = { "piper_${it.id}" }) { voice ->
        val previewKey = "piper:${voice.id}"
        ModelCard(
            id = voice.id,
            title = voice.displayName,
            description = voice.description,
            downloadBytes = voice.downloadBytes,
            isInstalled = voice.id in models.installed,
            isActive = state.voiceEngineMode == VoiceEngineMode.PIPER && state.selectedPiperVoiceId == voice.id,
            progress = models.downloads[voice.id],
            onDownload = { actions.onDownloadVoice(voice) },
            onCancel = { actions.onCancelDownload(voice.id) },
            onSelect = { actions.onSelectVoice(voice) },
            onDelete = if (voice.isBuiltIn) null else ({ actions.onDeleteVoice(voice) })
        ) {
            val isPlaying = state.previewingVoiceKey == previewKey || state.loadingVoiceKey == previewKey
            BigOutlinedButton(
                text = stringResource(if (isPlaying) R.string.voices_stop else R.string.voices_preview),
                icon = if (isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                onClick = { actions.onPreviewVoice(voice) },
                testTag = "preview_${voice.id}"
            )
        }
    }
}

@Composable
internal fun SectionHeader(title: String, hint: String) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(title, style = BigTitle, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(4.dp))
        Text(hint, style = BigText)
    }
}

@Composable
internal fun ErrorCard(message: String, onDismiss: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = message,
                style = BigText,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
            )
            BigButton(text = "OK", onClick = onDismiss, testTag = "offline_error_ok")
        }
    }
}

@Composable
internal fun ModelCard(
    id: String,
    title: String,
    description: String,
    downloadBytes: Long,
    isInstalled: Boolean,
    isActive: Boolean,
    progress: DownloadProgress?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)?,
    warning: String? = null,
    extraButtons: @Composable () -> Unit
) {
    var confirmDelete by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.large,
        border = if (isActive) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(title, style = BigTitle, color = MaterialTheme.colorScheme.primary)
                Text(description, style = BigText)
            }
            if (warning != null && !isInstalled) {
                Text(warning, style = BigText, color = MaterialTheme.colorScheme.error)
            }
            when {
                progress != null -> DownloadStatus(id, progress, onCancel)
                !isInstalled -> BigButton(
                    text = stringResource(R.string.offline_download, megabytes(downloadBytes)),
                    icon = Icons.Filled.Download,
                    onClick = onDownload,
                    testTag = "download_$id"
                )
                else -> {
                    if (isActive) {
                        BigStatus(stringResource(R.string.offline_active))
                    } else {
                        BigButton(
                            text = stringResource(R.string.offline_use),
                            onClick = onSelect,
                            testTag = "use_$id"
                        )
                    }
                    extraButtons()
                    if (onDelete != null) {
                        BigOutlinedButton(
                            text = stringResource(R.string.offline_delete),
                            icon = Icons.Filled.Delete,
                            onClick = { confirmDelete = true },
                            testTag = "delete_$id"
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.offline_delete_question, title), style = BigTitle, color = MaterialTheme.colorScheme.primary) },
            text = { Text(stringResource(R.string.offline_delete_hint), style = BigText) },
            confirmButton = {
                BigButton(
                    text = stringResource(R.string.offline_delete),
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                    testTag = "confirm_delete_$id"
                )
            },
            dismissButton = {
                BigOutlinedButton(
                    text = stringResource(R.string.settings_cancel),
                    onClick = { confirmDelete = false },
                    testTag = "keep_$id"
                )
            }
        )
    }
}

@Composable
internal fun DownloadStatus(id: String, progress: DownloadProgress, onCancel: () -> Unit) {
    if (progress.isUnpacking) {
        Text(stringResource(R.string.offline_unpacking), style = BigText)
        LinearProgressIndicator(Modifier.fillMaxWidth().height(16.dp))
    } else {
        Text(
            text = stringResource(
                R.string.offline_progress,
                (progress.fraction * 100).toInt(),
                megabytes(progress.doneBytes),
                megabytes(progress.totalBytes)
            ),
            style = BigText
        )
        LinearProgressIndicator(
            progress = { progress.fraction },
            modifier = Modifier.fillMaxWidth().height(16.dp)
        )
    }
    Text(stringResource(R.string.offline_keep_open), style = BigText)
    BigOutlinedButton(
        text = stringResource(R.string.settings_cancel),
        icon = Icons.Filled.Close,
        onClick = onCancel,
        testTag = "cancel_$id"
    )
}

@Composable
private fun BigStatus(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(32.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(text, style = BigButtonText, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun BigButton(text: String, onClick: () -> Unit, testTag: String, icon: ImageVector? = null) {
    Button(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp).testTag(testTag)
    ) { BigButtonContent(text, icon) }
}

@Composable
internal fun BigOutlinedButton(text: String, onClick: () -> Unit, testTag: String, icon: ImageVector? = null) {
    OutlinedButton(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp).testTag(testTag)
    ) { BigButtonContent(text, icon) }
}

@Composable
private fun BigButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(12.dp))
    }
    Text(text, style = BigButtonText)
}

/** Android may freeze the app when the screen turns off, which would interrupt a long download. */
@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
internal fun deviceRamGb(): Int {
    val context = LocalContext.current
    return remember(context) { DeviceCheck.of(context).ramGb }
}

private fun megabytes(bytes: Long): Int = (bytes / 1_000_000L).toInt()
