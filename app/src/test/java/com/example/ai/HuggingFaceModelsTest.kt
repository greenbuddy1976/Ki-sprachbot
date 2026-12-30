package com.example.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HuggingFaceModelsTest {
  private fun repo(vararg files: String, gated: String = "false", size: Long = 2_000_000_000L) = JSONObject(
    """{"id":"someone/gemma-abliterated","sha":"abc","gated":$gated,"siblings":[${
      files.joinToString { """{"rfilename":"$it","size":$size,"lfs":{"sha256":"hash-$it"}}""" }
    }]}"""
  )

  @Test
  fun `only files that run on a phone are offered`() {
    val found = HuggingFaceModels.parseRepo(
      repo("model.litertlm", "model.gguf", "model-web.litertlm", "model_Google_Tensor_G5.litertlm", "qwen3-asr-0.6b.litertlm")
    )
    assertEquals(listOf("model.litertlm"), found.map { it.file.name })
    val model = found.single()
    assertEquals("https://huggingface.co/someone/gemma-abliterated/resolve/abc/model.litertlm", model.file.url)
    assertEquals("someone_gemma-abliterated_model.litertlm", model.localFileName)
    assertEquals("gemma abliterated", model.displayName)
    assertTrue(model.isUncensored)
  }

  @Test
  fun `models that need a login or are too large are left out`() {
    assertTrue(HuggingFaceModels.parseRepo(repo("model.litertlm", gated = "\"manual\"")).isEmpty())
    assertTrue(HuggingFaceModels.parseRepo(repo("model.litertlm", size = 16_000_000_000L)).isEmpty())
  }

  @Test
  fun `recommended models have a full checksum and a fixed version`() {
    (HuggingFaceModels.recommended + HuggingFaceModels.standard).forEach {
      assertEquals(64, it.file.sha256.length)
      assertTrue(it.file.url.matches(Regex(".*/resolve/[0-9a-f]{40}/.*\\.litertlm")))
    }
    assertTrue(HuggingFaceModels.recommended.all { it.isUncensored && !HuggingFaceModels.isStandard(it.localFileName) })
    assertTrue(HuggingFaceModels.standard.none { it.isUncensored })
  }
}
