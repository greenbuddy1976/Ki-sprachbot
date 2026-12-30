package com.example.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.example.core.VoiceEngineMode
import com.example.ui.screens.OfflineSpeechActions
import com.example.ui.screens.offlineSpeechSections
import com.example.voice.OfflineModelsState
import com.example.voice.PiperVoice
import com.example.voice.WhisperModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineSpeechSectionsTest {
  @get:Rule val compose = createComposeRule()

  private val downloadedVoices = mutableListOf<PiperVoice>()
  private val downloadedModels = mutableListOf<WhisperModel>()
  private val actions = OfflineSpeechActions(
    onDownloadVoice = { downloadedVoices += it },
    onSelectVoice = {},
    onPreviewVoice = {},
    onDeleteVoice = {},
    onDownloadWhisper = { downloadedModels += it },
    onSelectWhisper = {},
    onDeleteWhisper = {},
    onCancelDownload = {},
    onDismissError = {}
  )

  private fun show(state: StimmKiUiState) = compose.setContent {
    var open by remember { mutableStateOf(false) }
    LazyColumn(Modifier.testTag("list")) {
      offlineSpeechSections(state, actions, showMoreVoices = open, onToggleMoreVoices = { open = !open })
    }
  }

  private fun scrollTo(tag: String) =
    compose.onNodeWithTag("list").performScrollToNode(hasTestTag(tag)).let { compose.onNodeWithTag(tag) }

  @Test
  fun `large download buttons start the matching download`() {
    show(StimmKiUiState())
    compose.onNodeWithTag("download_kerstin-low").assertDoesNotExist()
    scrollTo("more_voices_toggle").performClick()
    scrollTo("download_kerstin-low").assertHeightIsAtLeast(76.dp).performClick()
    scrollTo("download_large-v3-turbo-german").assertHeightIsAtLeast(76.dp).performClick()
    assertEquals(listOf("kerstin-low"), downloadedVoices.map { it.id })
    assertEquals(listOf("large-v3-turbo-german"), downloadedModels.map { it.id })
  }

  @Test
  fun `installed active voice is marked instead of offered for download`() {
    show(
      StimmKiUiState(
        voiceEngineMode = VoiceEngineMode.PIPER,
        offlineModels = OfflineModelsState(installed = setOf("klara", "jonas"))
      )
    )
    scrollTo("preview_klara")
    compose.onNodeWithText("Wird benutzt").assertExists()
    compose.onNodeWithTag("download_klara").assertDoesNotExist()
    compose.onNodeWithTag("delete_klara").assertDoesNotExist()
  }
}
