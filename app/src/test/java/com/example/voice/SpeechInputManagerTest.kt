package com.example.voice

import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class SpeechInputManagerTest {
  @get:Rule val tmp = TemporaryFolder()

  private val app = ApplicationProvider.getApplicationContext<Application>()
  private var online = true
  private val heard = mutableListOf<String>()
  private lateinit var input: SpeechInputManager

  @Before
  fun setUp() {
    val service = ComponentName("com.android.recognizer", "Recognizer")
    shadowOf(app.packageManager).addServiceIfNotPresent(service)
    shadowOf(app.packageManager).addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    val store = OfflineModelStore(tmp.root, CoroutineScope(Dispatchers.Unconfined), { error("unused") })
    input = SpeechInputManager(app, store, allowOnline = { online })
  }

  private fun start() {
    input.startListening { heard += it }
    ShadowLooper.idleMainLooper()
  }

  private fun recognizer() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

  private fun passSeconds(seconds: Long) = ShadowLooper.idleMainLooper(seconds, TimeUnit.SECONDS)

  private fun words(text: String) = Bundle().apply {
    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
  }

  @Test
  fun `stop keeps what was said even if the phone never sends a result`() {
    start()
    recognizer().triggerOnReadyForSpeech(Bundle())
    recognizer().triggerOnPartialResults(words("Wie wird das Wetter"))
    input.finishListening()
    assertTrue(input.state.value.isTranscribing)
    passSeconds(7)
    assertEquals(listOf("Wie wird das Wetter"), heard)
    assertFalse(input.state.value.isListening)
  }

  @Test
  fun `a missing offline package falls back to the online recognizer`() {
    start()
    val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
    recognizer().triggerOnError(13)
    ShadowLooper.idleMainLooper()
    assertNotSame(first, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    recognizer().triggerOnReadyForSpeech(Bundle())
    recognizer().triggerOnResults(words("Hallo"))
    assertEquals(listOf("Hallo"), heard)
  }

  @Test
  fun `without internet permission every failure is shown with the own recognition`() {
    online = false
    start()
    recognizer().triggerOnError(13)
    val state = input.state.value
    assertEquals("Deinem Handy fehlt die deutsche Spracherkennung.", state.errorMessage)
    assertTrue(state.offerOwnRecognition)
    assertFalse(state.isListening)
  }

  @Test
  fun `a recognizer that never answers does not hang`() {
    start()
    assertTrue(input.state.value.isStarting)
    passSeconds(5)
    passSeconds(5)
    assertEquals("Die Spracherkennung deines Handys antwortet nicht.", input.state.value.errorMessage)
    assertTrue(input.state.value.offerOwnRecognition)
  }
}
