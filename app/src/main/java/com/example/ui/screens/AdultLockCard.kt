package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.AdultLock
import com.example.core.DeviceCheck
import com.example.ui.StimmKiUiState

@Composable
private fun InfoCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/** The door to everything uncensored. */
@Composable
internal fun AdultLockCard(hasCode: Boolean, onUnlock: (String) -> AdultLock.Result) {
    var isAsking by remember { mutableStateOf(false) }
    var isReadable by remember { mutableStateOf(!hasCode) }
    var code by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<AdultLock.Result?>(null) }
    InfoCard {
        if (!isAsking) {
            Text(stringResource(R.string.adult_title), style = BigTitle, color = MaterialTheme.colorScheme.primary)
            BigOutlinedButton(
                text = stringResource(R.string.adult_open),
                icon = Icons.Filled.Lock,
                onClick = { isAsking = true },
                testTag = "adult_open"
            )
            return@InfoCard
        }
        Text(
            stringResource(if (hasCode) R.string.adult_question else R.string.adult_create),
            style = BigTitle,
            color = MaterialTheme.colorScheme.primary
        )
        Text(stringResource(if (hasCode) R.string.adult_only else R.string.adult_create_hint), style = BigText)
        OutlinedTextField(
            value = code,
            onValueChange = { text ->
                code = text.take(60)
                result = null
            },
            textStyle = BigTitle,
            label = { Text(stringResource(R.string.adult_code), style = BigText) },
            singleLine = true,
            visualTransformation = if (isReadable) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                IconButton(onClick = { isReadable = !isReadable }, modifier = Modifier.size(56.dp).testTag("adult_eye")) {
                    Icon(
                        if (isReadable) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = stringResource(if (isReadable) R.string.adult_hide else R.string.adult_show),
                        modifier = Modifier.size(36.dp)
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("adult_code")
        )
        val message = when (result) {
            AdultLock.Result.WRONG -> R.string.adult_wrong
            AdultLock.Result.TOO_SHORT -> R.string.adult_short
            AdultLock.Result.WAIT -> R.string.adult_wait
            else -> null
        }
        message?.let { Text(stringResource(it), style = BigText, color = MaterialTheme.colorScheme.error) }
        BigButton(
            text = stringResource(R.string.adult_ok),
            icon = Icons.Filled.Lock,
            onClick = {
                result = onUnlock(code)
                code = ""
            },
            testTag = "adult_ok"
        )
        BigOutlinedButton(
            text = stringResource(R.string.adult_back),
            icon = Icons.Filled.Close,
            onClick = {
                isAsking = false
                code = ""
                result = null
            },
            testTag = "adult_back"
        )
    }
}

/** Tells the user what this phone can do before several gigabytes are downloaded. */
@Composable
internal fun DeviceCheckCard(state: StimmKiUiState, actions: HubModelActions) {
    val context = LocalContext.current
    val device = remember(context, state.localModels.size) { DeviceCheck.of(context) }
    InfoCard {
        Text(stringResource(R.string.check_title), style = BigTitle, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.check_facts, device.ramGb, device.freeGb), style = BigText)
        Text(
            stringResource(
                when (device.fit) {
                    DeviceCheck.Fit.LARGE -> R.string.check_large
                    DeviceCheck.Fit.SMALL -> R.string.check_small
                    DeviceCheck.Fit.NONE -> R.string.check_none
                }
            ),
            style = BigText
        )
        if (device.fit != DeviceCheck.Fit.NONE && device.freeGb < 3 && state.localModels.isEmpty()) {
            Text(stringResource(R.string.check_space), style = BigText, color = MaterialTheme.colorScheme.error)
        }
        if (state.useVolunteerServer) {
            BigOutlinedButton(
                text = stringResource(R.string.server_off),
                icon = Icons.Filled.Close,
                onClick = { actions.onUseServer(false) },
                testTag = "server_off"
            )
        } else if (device.fit == DeviceCheck.Fit.NONE) {
            Text(stringResource(if (state.isAdult) R.string.server_offer else R.string.server_locked), style = BigText)
            if (state.isAdult) {
                BigButton(
                    text = stringResource(R.string.server_on),
                    icon = Icons.Filled.Cloud,
                    onClick = { actions.onUseServer(true) },
                    testTag = "server_on"
                )
            }
        }
    }
}
