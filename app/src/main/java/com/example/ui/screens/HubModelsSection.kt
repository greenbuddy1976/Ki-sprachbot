package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.HubModel
import com.example.ai.HuggingFaceModels
import com.example.core.AdultLock
import com.example.ui.StimmKiUiState

data class HubModelActions(
    val onDownload: (HubModel) -> Unit,
    val onUse: (HubModel) -> Unit,
    val onDelete: (HubModel) -> Unit,
    val onCancelDownload: (String) -> Unit,
    val onSearch: (String) -> Unit,
    val onSearchUncensored: () -> Unit,
    val onUnlock: (String) -> AdultLock.Result,
    val onLock: () -> Unit,
    val onUseServer: (Boolean) -> Unit,
    val onDismissError: () -> Unit
)

fun LazyListScope.hubModelsSection(state: StimmKiUiState, actions: HubModelActions) {
    val recommended = HuggingFaceModels.recommended

    item(key = "device_check") {
        if (state.offlineModels.downloads.isNotEmpty()) KeepScreenOn()
        DeviceCheckCard(state, actions)
    }
    item(key = "standard_header") {
        SectionHeader(stringResource(R.string.standard_title), stringResource(R.string.standard_hint))
    }
    state.offlineModels.error?.let { error ->
        item(key = "hub_error") { ErrorCard(error, actions.onDismissError) }
    }
    items(HuggingFaceModels.standard, key = { it.id }) { HubModelCard(it, state, actions) }

    if (!state.isAdult) {
        item(key = "adult_lock") { AdultLockCard(state.hasAdultCode, actions.onUnlock) }
        return
    }
    item(key = "hub_header") {
        SectionHeader(stringResource(R.string.hub_title), stringResource(R.string.hub_hint))
        BigOutlinedButton(
            text = stringResource(R.string.adult_lock_again),
            icon = Icons.Filled.Lock,
            onClick = actions.onLock,
            testTag = "adult_lock_again"
        )
    }
    items(recommended, key = { it.id }) { HubModelCard(it, state, actions) }

    item(key = "hub_search") { HubSearch(actions) }
    val search = state.hubSearch
    if (search.isLoading) {
        item(key = "hub_loading") { LinearProgressIndicator(Modifier.fillMaxWidth().height(16.dp)) }
    }
    if (search.error != null || search.results?.isEmpty() == true) {
        item(key = "hub_message") {
            Text(search.error ?: stringResource(R.string.hub_search_empty), style = BigText)
        }
    }
    val recommendedIds = (HuggingFaceModels.standard + recommended).map { it.id }.toSet()
    items(search.results.orEmpty().filter { it.id !in recommendedIds }, key = { it.id }) {
        HubModelCard(it, state, actions)
    }
}

@Composable
private fun HubSearch(actions: HubModelActions) {
    var query by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(stringResource(R.string.hub_search_title), stringResource(R.string.hub_search_hint))
        BigButton(
            text = stringResource(R.string.hub_search_uncensored),
            icon = Icons.Filled.Search,
            onClick = actions.onSearchUncensored,
            testTag = "hub_search_uncensored"
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            textStyle = BigText,
            label = { Text(stringResource(R.string.hub_search_label), style = BigText) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { actions.onSearch(query) }),
            modifier = Modifier.fillMaxWidth().testTag("hub_search_field")
        )
        BigOutlinedButton(
            text = stringResource(R.string.hub_search_button),
            icon = Icons.Filled.Search,
            onClick = { actions.onSearch(query) },
            testTag = "hub_search_button"
        )
    }
}

@Composable
private fun HubModelCard(model: HubModel, state: StimmKiUiState, actions: HubModelActions) {
    val installed = state.localModels.firstOrNull { it.fileName == model.localFileName }
    val ramGb = deviceRamGb()
    ModelCard(
        id = model.id,
        title = model.displayName,
        description = model.description,
        downloadBytes = model.file.sizeBytes,
        isInstalled = installed != null,
        isActive = installed != null && installed.id == state.activeModelId,
        progress = state.offlineModels.downloads[model.id],
        warning = if (ramGb < model.recommendedRamGb) {
            stringResource(R.string.whisper_low_memory, ramGb, model.recommendedRamGb)
        } else null,
        onDownload = { actions.onDownload(model) },
        onCancel = { actions.onCancelDownload(model.id) },
        onSelect = { actions.onUse(model) },
        onDelete = { actions.onDelete(model) },
        extraButtons = {}
    )
}
