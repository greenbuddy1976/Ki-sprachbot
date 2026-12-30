package com.example.voice

import com.example.voice.SpeechEndpointer.Decision
import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class OfflineSpeechTest {
  @get:Rule val tmp = TemporaryFolder()

  private val voice = OfflineSpeechCatalog.voice("kerstin-low")!!

  private fun SpeechEndpointer.feed(probability: Float, ms: Int): Decision {
    var last = Decision.CONTINUE
    repeat(ms / 32) {
      last = accept(probability)
      if (last != Decision.CONTINUE) return last
    }
    return last
  }

  @Test
  fun `a thinking pause does not end the recording but a long silence does`() {
    val endpointer = SpeechEndpointer(windowMs = 32)
    assertEquals(Decision.CONTINUE, endpointer.feed(0.0f, 640))
    assertEquals(Decision.CONTINUE, endpointer.feed(0.5f, 1_000))
    assertEquals(Decision.CONTINUE, endpointer.feed(0.0f, 1_200))
    assertEquals(Decision.CONTINUE, endpointer.feed(0.3f, 500))
    assertEquals(Decision.END_OF_SPEECH, endpointer.feed(0.0f, 1_600))
    assertEquals(20, endpointer.firstSpeechWindow)
  }

  @Test
  fun `silence times out without speech`() {
    val endpointer = SpeechEndpointer(windowMs = 32)
    assertEquals(Decision.NO_SPEECH, endpointer.feed(0.1f, 11_000))
    assertNull(endpointer.firstSpeechWindow)
  }

  @Test
  fun `endless speech is cut before the whisper limit`() {
    val endpointer = SpeechEndpointer(windowMs = 32)
    assertEquals(Decision.CONTINUE, endpointer.feed(0.9f, 27_900))
    assertEquals(Decision.END_OF_SPEECH, endpointer.feed(0.9f, 200))
  }

  @Test
  fun `whisper noise artefacts are dropped but speech is kept`() {
    assertNull(WhisperSpeechRecognizer.cleanTranscript(" Untertitel der Amara.org-Community"))
    assertNull(WhisperSpeechRecognizer.cleanTranscript("[Musik] ..."))
    assertEquals(
      "Wie wird das Wetter?",
      WhisperSpeechRecognizer.cleanTranscript("  Wie wird  das Wetter? ")
    )
  }

  @Test
  fun `voice archive is unpacked completely`() = runTest {
    val names = listOf(voice.onnxFileName, "tokens.txt", "espeak-ng-data/phontab", "espeak-ng-data/de_dict")
    val archive = archive(names.map { "${voice.folderName}/$it" })
    val target = File(tmp.root, "out")
    OfflineModelStore.unpackTarBz2(archive, target)
    val dir = File(target, voice.folderName)
    assertTrue(OfflineModelStore.isCompleteVoice(dir, voice))
    File(dir, "espeak-ng-data/phontab").delete()
    assertFalse(OfflineModelStore.isCompleteVoice(dir, voice))
  }

  @Test
  fun `archive entries cannot escape the target folder`() {
    val archive = archive(listOf("../evil.txt"))
    assertThrows(IOException::class.java) {
      runTest { OfflineModelStore.unpackTarBz2(archive, File(tmp.root, "out")) }
    }
    assertFalse(File(tmp.root, "evil.txt").exists())
  }

  @Test
  fun `the built-in voices are ready without a download and are copied only once`() = runTest {
    var opened = 0
    val store = OfflineModelStore(tmp.root, this, { opened++; File("src/main/assets", it).inputStream() })
    val klara = OfflineSpeechCatalog.voice(OfflineSpeechCatalog.DEFAULT_VOICE_ID)!!
    val jonas = OfflineSpeechCatalog.voice("jonas")!!
    assertTrue(store.isInstalled(klara))
    val dir = store.prepare(klara)
    assertTrue(OfflineModelStore.isCompleteVoice(dir, klara))
    assertEquals(OfflineSpeechCatalog.builtInFiles.size, opened)
    assertEquals(dir, store.prepare(jonas))
    assertEquals(OfflineSpeechCatalog.builtInFiles.size, opened)
  }

  @Test
  fun `dates times and abbreviations are written out for the voice`() {
    assertEquals("Am 24. Dezember 2026 um 14 Uhr 30.", SpeechText.clean("Am 24.12.2026 um 14:30 Uhr."))
    assertEquals("Um 9 Uhr sind es 4 Grad.", SpeechText.clean("Um **09:00** sind es 4 °C."))
    assertEquals("zum Beispiel Tee, das heißt warm", SpeechText.clean("z. B. [Tee](https://a.de), d.h. warm"))
    assertEquals("Schön!", SpeechText.clean("Schön! \uD83D\uDE0A\u2764\uFE0F"))
    assertEquals("", SpeechText.clean("\uD83D\uDC4D\uD83C\uDFFB"))
    assertEquals("Version 1.13.8 kostet 3,50 Euro", SpeechText.clean("Version 1.13.8 kostet 3,50 Euro"))
  }

  @Test
  fun `finished sentences are split off while the answer is still written`() {
    val text = "Servus! Am 24. Dezember um 14:30 Uhr, z. B. in Rosenheim, schneit es. Das wird sch"
    val (sentences, length) = SpeechText.finishedSentences(text)
    assertEquals(listOf("Servus!", "Am 24. Dezember um 14:30 Uhr, z. B. in Rosenheim, schneit es."), sentences)
    assertEquals("Das wird sch", text.substring(length))
    assertEquals(listOf("Das ist Nr. 5"), SpeechText.finishedSentences("Das ist Nr. 5\n").first)
    assertEquals(emptyList<String>(), SpeechText.finishedSentences("Noch nicht fertig.").first)
  }

  private fun archive(names: List<String>): File {
    val file = File(tmp.root, "voice.tar.bz2")
    TarArchiveOutputStream(BZip2CompressorOutputStream(file.outputStream())).use { tar ->
      for (name in names) {
        val bytes = name.toByteArray()
        tar.putArchiveEntry(TarArchiveEntry(name, true).apply { size = bytes.size.toLong() })
        tar.write(bytes)
        tar.closeArchiveEntry()
      }
    }
    return file
  }
}
