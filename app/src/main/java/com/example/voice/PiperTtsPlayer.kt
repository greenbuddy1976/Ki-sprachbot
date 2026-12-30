package com.example.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext

/** Speaks with an installed Piper voice. All native calls run on one thread. */
class PiperTtsPlayer {
    private val executor = Executors.newSingleThreadExecutor()
    private val dispatcher = executor.asCoroutineDispatcher()

    // Only touched on the executor thread.
    private var engine: OfflineTts? = null
    private var engineDir: File? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    /** Loads the voice in the background, so that the first sentence starts at once. */
    fun preload(voice: PiperVoice, prepareVoice: () -> File) {
        executor.execute { runCatching { loadEngine(voice, prepareVoice()) } }
    }

    /** Speaks the [sentences] as they arrive and returns after the last word was played. */
    suspend fun speak(
        voice: PiperVoice,
        prepareVoice: () -> File,
        sentences: ReceiveChannel<String>,
        rate: Float,
        pitch: Float,
        onPlaybackStart: () -> Unit
    ) = withContext(dispatcher) {
        val job = coroutineContext.job
        val tts = loadEngine(voice, prepareVoice())
        job.ensureActive()
        val sampleRate = tts.sampleRate()
        val track = createTrack(sampleRate, pitch)
        activeTrack = track
        try {
            track.play()
            var written = 0L
            // Called once per sentence, so long answers start playing quickly. 0 stops synthesis.
            for (text in sentences) tts.generateWithCallback(text = text, sid = voice.speakerId, speed = rate) { samples ->
                if (written == 0L) onPlaybackStart()
                var offset = 0
                while (offset < samples.size && job.isActive) {
                    val chunk = minOf(samples.size - offset, sampleRate / 10)
                    val n = track.write(samples, offset, chunk, AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) break
                    offset += n
                }
                written += offset
                if (job.isActive && offset == samples.size) 1 else 0
            }
            job.ensureActive()
            if (written == 0L) throw IOException("Piper produced no audio")
            val remaining = written - (track.playbackHeadPosition.toLong() and 0xffffffffL)
            track.stop() // In stream mode this plays what is still buffered.
            delay(remaining.coerceAtLeast(0) * 1000 / sampleRate + 150)
        } finally {
            activeTrack = null
            runCatching { track.release() }
        }
    }

    /** Silences the current playback at once; the caller also cancels the speaking coroutine. */
    fun stop() {
        activeTrack?.let { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
        }
    }

    /** Frees the native model, e.g. before its files are deleted. */
    fun unload() {
        executor.execute(::freeEngine)
    }

    fun release() {
        stop()
        unload()
        executor.shutdown()
    }

    private fun freeEngine() {
        engine?.release()
        engine = null
        engineDir = null
    }

    private fun loadEngine(voice: PiperVoice, dir: File): OfflineTts {
        engine?.takeIf { engineDir == dir }?.let { return it }
        freeEngine()
        return OfflineTts(
            config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = File(dir, voice.onnxFileName).path,
                        tokens = File(dir, "tokens.txt").path,
                        dataDir = File(dir, "espeak-ng-data").path
                    ),
                    numThreads = 2
                )
            )
        ).also {
            engine = it
            engineDir = dir
        }
    }

    private fun createTrack(sampleRate: Int, pitch: Float): AudioTrack {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBytes, sampleRate * 4 / 4)) // at least 250 ms of floats
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (pitch != 1.0f) {
            runCatching { track.playbackParams = PlaybackParams().setSpeed(1f).setPitch(pitch) }
        }
        return track
    }
}
