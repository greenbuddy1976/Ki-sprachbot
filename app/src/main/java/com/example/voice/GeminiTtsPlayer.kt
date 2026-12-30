package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileOutputStream

private const val TAG = "GeminiTtsPlayer"
private const val TTS_MODEL_NAME = "gemini-3.1-flash-tts-preview"
private const val TTS_TIMEOUT_MS = 25_000L

data class SynthesizedAudio(
    val bytes: ByteArray,
    val mimeType: String
)

class GeminiTtsPlayer(private val context: Context) {
    private val modelCache = mutableMapOf<String, GenerativeModel>()
    private var activeMediaPlayer: MediaPlayer? = null
    private var activeAudioTrack: AudioTrack? = null

    @OptIn(PublicPreviewAPI::class)
    private fun getModel(voiceName: String): GenerativeModel =
        modelCache.getOrPut(voiceName) {
            Firebase.ai.generativeModel(
                modelName = TTS_MODEL_NAME,
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(
                        voice = Voice(voiceName),
                        languageCode = "de-DE"
                    )
                }
            )
        }

    suspend fun synthesize(
        text: String,
        voiceName: String,
        cachePreviewKey: String? = null
    ): Result<SynthesizedAudio> = withContext(Dispatchers.IO) {
        val cleanText = cleanForSpeech(text)
        if (cleanText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Kein Text zum Vorlesen."))
        }

        if (cachePreviewKey != null) {
            val cached = readCachedPreview(cachePreviewKey)
            if (cached != null) {
                return@withContext Result.success(cached)
            }
        }

        try {
            val response = withTimeout(TTS_TIMEOUT_MS) {
                getModel(voiceName).generateContent(
                    "Lies den folgenden deutschen Text natürlich, warm und ohne zusätzliche Kommentare vor:\n$cleanText"
                )
            }

            val audioPart = response.candidates
                .firstOrNull()
                ?.content
                ?.parts
                ?.filterIsInstance<InlineDataPart>()
                ?.firstOrNull { it.mimeType.startsWith("audio/", ignoreCase = true) }
                ?: return@withContext Result.failure(
                    IllegalStateException("Das Stimmmodell hat keine Audiodaten geliefert.")
                )

            val audio = SynthesizedAudio(
                bytes = audioPart.inlineData,
                mimeType = audioPart.mimeType
            )

            if (cachePreviewKey != null && audio.bytes.isNotEmpty()) {
                writeCachedPreview(cachePreviewKey, audio)
            }

            Result.success(audio)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini TTS failed for voice=$voiceName", e)
            Result.failure(e)
        }
    }

    suspend fun play(
        audio: SynthesizedAudio,
        onComplete: () -> Unit
    ) = withContext(Dispatchers.IO) {
        stop()
        val mimeLower = audio.mimeType.lowercase()
        val isRawPcm = mimeLower.contains("pcm") || mimeLower.contains("l16")

        if (isRawPcm) {
            val sampleRate = parseSampleRate(mimeLower)
            playPcm(audio.bytes, sampleRate, onComplete)
        } else {
            playEncoded(audio.bytes, mimeLower, onComplete)
        }
    }

    private fun playPcm(pcmBytes: ByteArray, sampleRate: Int, onComplete: () -> Unit) {
        try {
            val minBuffer = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(pcmBytes.size)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuffer)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            activeAudioTrack = track
            track.write(pcmBytes, 0, pcmBytes.size)
            track.play()

            val durationMs = ((pcmBytes.size / 2.0) / sampleRate * 1000.0).toLong().coerceAtLeast(150L)
            val endTime = System.currentTimeMillis() + durationMs + 150L
            while (activeAudioTrack === track && System.currentTimeMillis() < endTime) {
                try {
                    Thread.sleep(60L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            if (activeAudioTrack === track) {
                stop()
                onComplete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "PCM playback failed", e)
            stop()
            onComplete()
        }
    }

    private fun playEncoded(bytes: ByteArray, mimeLower: String, onComplete: () -> Unit) {
        val ext = when {
            mimeLower.contains("wav") -> "wav"
            mimeLower.contains("mp3") || mimeLower.contains("mpeg") -> "mp3"
            mimeLower.contains("ogg") -> "ogg"
            else -> "wav"
        }
        val tempFile = File(context.cacheDir, "gemini_tts_play.$ext")
        try {
            FileOutputStream(tempFile).use { it.write(bytes) }
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(tempFile.absolutePath)
                setOnCompletionListener {
                    if (activeMediaPlayer === it) {
                        stop()
                        onComplete()
                    }
                }
                setOnErrorListener { player, _, _ ->
                    if (activeMediaPlayer === player) {
                        stop()
                        onComplete()
                    }
                    true
                }
                prepare()
                start()
            }
            activeMediaPlayer = mp
        } catch (e: Exception) {
            Log.e(TAG, "Encoded audio playback failed", e)
            stop()
            onComplete()
        }
    }

    fun stop() {
        runCatching { activeMediaPlayer?.stop() }
        runCatching { activeMediaPlayer?.release() }
        activeMediaPlayer = null

        val track = activeAudioTrack
        activeAudioTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun parseSampleRate(mimeLower: String): Int {
        val match = Regex("rate=(\\d+)").find(mimeLower)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8000, 48000) ?: 24000
    }

    private fun cleanForSpeech(text: String): String = text
        .replace(Regex("[*_#`]+"), "")
        .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
        .trim()
        .take(1800)

    private fun previewDir(): File =
        File(context.cacheDir, "voice_previews").apply { if (!exists()) mkdirs() }

    private fun readCachedPreview(key: String): SynthesizedAudio? {
        return runCatching {
            val dataFile = File(previewDir(), "$key.bin")
            val mimeFile = File(previewDir(), "$key.mime")
            if (dataFile.exists() && mimeFile.exists() && dataFile.length() > 0) {
                SynthesizedAudio(dataFile.readBytes(), mimeFile.readText().trim())
            } else null
        }.getOrNull()
    }

    private fun writeCachedPreview(key: String, audio: SynthesizedAudio) {
        runCatching {
            File(previewDir(), "$key.bin").writeBytes(audio.bytes)
            File(previewDir(), "$key.mime").writeText(audio.mimeType)
        }
    }
}
