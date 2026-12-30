package com.example.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.example.ai.HubModel
import com.example.ai.HuggingFaceModels
import com.example.core.AdultLock
import com.example.data.local.LocalModelEntity
import com.example.ui.screens.HubModelActions
import com.example.ui.screens.hubModelsSection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HubModelsSectionTest {
  @get:Rule val compose = createComposeRule()

  private val small = HuggingFaceModels.recommended[0]
  private val large = HuggingFaceModels.recommended[1]
  private val downloaded = mutableListOf<HubModel>()
  private val used = mutableListOf<HubModel>()
  private val searches = mutableListOf<String>()
  private val codes = mutableListOf<String>()
  private val actions = HubModelActions(
    onDownload = { downloaded += it },
    onUse = { used += it },
    onDelete = {},
    onCancelDownload = {},
    onSearch = { searches += it },
    onSearchUncensored = { searches += "uncensored" },
    onDismissError = {},
    onUnlock = { codes += it; AdultLock.Result.WRONG },
    onLock = {},
    onUseServer = {}
  )

  private fun show(state: StimmKiUiState) = compose.setContent {
    LazyColumn(Modifier.testTag("list")) { hubModelsSection(state, actions) }
  }

  private fun scrollTo(tag: String) =
    compose.onNodeWithTag("list").performScrollToNode(hasTestTag(tag)).let { compose.onNodeWithTag(tag) }

  @Test
  fun `large buttons download a model and search for more`() {
    show(StimmKiUiState(isAdult = true))
    scrollTo("download_${small.id}").assertHeightIsAtLeast(76.dp).performClick()
    scrollTo("hub_search_uncensored").assertHeightIsAtLeast(76.dp).performClick()
    scrollTo("hub_search_field").performTextInput("qwen")
    scrollTo("hub_search_button").performClick()
    assertEquals(listOf(small), downloaded)
    assertEquals(listOf("uncensored", "qwen"), searches)
  }

  @Test
  fun `a downloaded model can be chosen`() {
    show(
      StimmKiUiState(
        isAdult = true,
        activeModelId = 1,
        localModels = listOf(small, large).mapIndexed { i, model ->
          LocalModelEntity(i + 1L, model.displayName, model.localFileName, "/x", model.file.sizeBytes)
        }
      )
    )
    scrollTo("use_${large.id}").performClick()
    assertEquals(listOf(large), used)
  }

  @Test
  fun `without the secret code only normal models are shown`() {
    val normal = HuggingFaceModels.standard[0]
    show(StimmKiUiState(hasAdultCode = true))
    scrollTo("download_${normal.id}").performClick()
    scrollTo("adult_open").performClick()
    compose.onNodeWithText("Wie lautet der Geheimcode?").assertExists()
    scrollTo("adult_code").performTextInput("1234")
    scrollTo("adult_ok").performClick()
    compose.onNodeWithText("Der Geheimcode stimmt nicht.").assertExists()
    compose.onNodeWithTag("download_${small.id}").assertDoesNotExist()
    compose.onNodeWithTag("hub_search_uncensored").assertDoesNotExist()
    assertEquals(listOf(normal), downloaded)
    assertEquals(listOf("1234"), codes)
  }
}
