package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/** Records one utterance and turns it into text with an installed Whisper model. */
class WhisperSpeechRecognizer {
    private val executor = Executors.newSingleThreadExecutor()
    private val dispatcher = executor.asCoroutineDispatcher()

    // Only touched on the executor thread.
    private var recognizer: OfflineRecognizer? = null
    private var recognizerDir: File? = null

    /** Returns the recognized text, or null if nothing was said. */
    suspend fun listen(
        model: WhisperModel,
        modelDir: File,
        isFinishRequested: () -> Boolean,
        onLevel: (Float) -> Unit,
        onTranscribing: () -> Unit
    ): String? {
        // Loading takes seconds, so start it while the user is already talking. A failure here
        // is not lost: load() runs again below and then reports it.
        executor.execute { runCatching { load(model, modelDir) } }
        val samples = withContext(Dispatchers.IO) {
            record(File(modelDir, model.vad.name), isFinishRequested, onLevel)
        } ?: return null
        onTranscribing()
        return withContext(dispatcher) {
            coroutineContext.ensureActive()
            load(model, modelDir)
            transcribe(samples)
        }
    }

    /** Frees the native model, e.g. before its files are deleted. */
    fun unload() {
        executor.execute(::freeRecognizer)
    }

    fun release() {
        unload()
        executor.shutdown()
    }

    private fun freeRecognizer() {
        recognizer?.release()
        recognizer = null
        recognizerDir = null
    }

    private fun load(model: WhisperModel, dir: File) {
        if (recognizer != null && recognizerDir == dir) return
        freeRecognizer()
        recognizer = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = File(dir, model.encoder.name).path,
                        decoder = File(dir, model.decoder.name).path,
                        language = "de",
                        task = "transcribe"
                    ),
                    tokens = File(dir, model.tokens.name).path,
                    numThreads = 4
                )
            )
        )
        recognizerDir = dir
    }

    private fun transcribe(samples: FloatArray): String? {
        val engine = checkNotNull(recognizer)
        val stream = engine.createStream()
        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            engine.decode(stream)
            cleanTranscript(engine.getResult(stream).text)
        } finally {
            stream.release()
        }
    }

    @SuppressLint("MissingPermission") // The UI asks for RECORD_AUDIO before listening starts.
    private suspend fun record(
        vadFile: File,
        isFinishRequested: () -> Boolean,
        onLevel: (Float) -> Unit
    ): FloatArray? {
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBytes, SAMPLE_RATE * 2) // one second, so a slow VAD start loses nothing
        )
        var vad: Vad? = null
        try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException("Microphone not available")
            recorder.startRecording()
            vad = Vad(
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(model = vadFile.path, windowSize = WINDOW)
                )
            )
            val endpointer = SpeechEndpointer(windowMs = WINDOW * 1000 / SAMPLE_RATE)
            val windows = ArrayList<FloatArray>()
            val pcm = ShortArray(WINDOW)
            while (true) {
                coroutineContext.ensureActive()
                if (isFinishRequested()) break
                var filled = 0
                while (filled < WINDOW) {
                    val n = recorder.read(pcm, filled, WINDOW - filled)
                    if (n <= 0) throw IOException("Microphone read failed: $n")
                    filled += n
                }
                val window = FloatArray(WINDOW) { pcm[it] / 32768f }
                windows += window
                onLevel(level(window))
                when (endpointer.accept(vad.compute(window))) {
                    SpeechEndpointer.Decision.CONTINUE -> Unit
                    SpeechEndpointer.Decision.END_OF_SPEECH -> break
                    SpeechEndpointer.Decision.NO_SPEECH -> return null
                }
            }
            // Pressing stop also transcribes speech that was too quiet for the detector.
            val first = endpointer.firstSpeechWindow?.let { (it - LEAD_IN_WINDOWS).coerceAtLeast(0) } ?: 0
            val spoken = windows.subList(first, windows.size)
            if (spoken.size < MIN_WINDOWS) return null
            val result = FloatArray(spoken.size * WINDOW)
            spoken.forEachIndexed { i, w -> w.copyInto(result, i * WINDOW) }
            return result
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
            vad?.release()
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val WINDOW = 512
        private const val LEAD_IN_WINDOWS = 16 // about 0.5 s
        private const val MIN_WINDOWS = 10 // about 0.3 s

        private fun level(window: FloatArray): Float {
            var sum = 0f
            for (s in window) sum += s * s
            return (sqrt(sum / window.size) * 12f).coerceIn(0f, 1f)
        }

        /** Whisper invents these subtitle credits and sound tags when it hears only noise. */
        fun cleanTranscript(raw: String): String? {
            val text = raw.replace(Regex("[\\[(*][^\\])*]*[\\])*]"), " ").replace(Regex("\\s+"), " ").trim()
            val isCredit = text.startsWith("Untertitel", ignoreCase = true) &&
                listOf("Amara", "ZDF", "SWR", "WDR", "im Auftrag", "von").any { text.contains(it, ignoreCase = true) }
            return text.takeIf { t -> !isCredit && t.any(Char::isLetterOrDigit) }
        }
    }
}
