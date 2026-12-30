package com.example.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.ui.components.ResearchQuestionCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class ResearchQuestionCardTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun `the user decides with two large buttons`() {
    val answers = mutableListOf<Boolean>()
    compose.setContent { ResearchQuestionCard("Wetter Rosenheim", onAnswer = { answers += it }) }
    compose.onNodeWithTag("research_yes").assertHeightIsAtLeast(76.dp).performClick()
    compose.onNodeWithTag("research_no").assertHeightIsAtLeast(68.dp).performClick()
    assertEquals(listOf(true, false), answers)
  }
}
