package com.example.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VolunteerServerTest {
  @Test
  fun `good models that are online come first`() {
    val status = JSONArray(
      """[{"name":"a/Qwen3-0.6B","count":3,"eta":0},{"name":"a/L3-8B-Lunaris","count":2,"eta":0},
        {"name":"a/gemma-4-E4B-it","count":4,"eta":53},{"name":"a/gemma-4-31B-it","count":4,"eta":0},
        {"name":"a/gemma-4-gone","count":0,"eta":0}]"""
    )
    assertEquals(listOf("a/gemma-4-31B-it", "a/gemma-4-E4B-it", "a/L3-8B-Lunaris"), VolunteerServer.pickModels(status))
  }

  @Test
  fun `thoughts of the model are not read aloud`() {
    val response = """{"choices":[{"message":{"content":"<think>hm</think>\nServus!"}}]}"""
    assertEquals("Servus!", VolunteerServer.parseAnswer(JSONObject(response)))
  }
}
