package de.plauderki.ton

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import de.plauderki.Protokoll
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/** Speaks sentences as they arrive, with the built-in voice. */
class Mund(private val context: Context) {
    private val faden = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var tts: OfflineTts? = null
    private val audio = context.getSystemService(AudioManager::class.java)

    @Volatile private var spur: AudioTrack? = null

    /** True when the user would hear nothing. */
    val stumm: Boolean get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0

    suspend fun lade() = withContext(faden) {
        if (tts == null) {
            val t = System.currentTimeMillis()
            val o = Sprachdateien.stimme(context)
            tts = OfflineTts(
                config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = File(o, "model.onnx").path, tokens = File(o, "tokens.txt").path, dataDir = File(o, "espeak-ng-data").path
                        ),
                        numThreads = 2
                    )
                )
            )
            Protokoll.schreib("Stimme geladen in ${System.currentTimeMillis() - t} ms")
        }
    }

    suspend fun sprich(saetze: ReceiveChannel<String>, sprecher: Int, tempo: Float, beginn: () -> Unit) = withContext(faden) {
        val stimme = tts ?: return@withContext
        val arbeit = currentCoroutineContext().job
        val rate = stimme.sampleRate()
        val merkmale = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val vorrang = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(merkmale).build()
        var t: AudioTrack? = null
        var geschrieben = 0L
        try {
            for (satz in saetze) {
                currentCoroutineContext().ensureActive()
                val ton = stimme.generate(text = satz, sid = sprecher, speed = tempo).samples
                if (ton.isEmpty()) continue
                val s = t ?: AudioTrack.Builder()
                    .setAudioAttributes(merkmale)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(rate * 4 / 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build().also { t = it; spur = it; audio.requestAudioFocus(vorrang); it.play(); beginn() }
                val mitPause = ton + FloatArray(rate / 6)
                var ab = 0
                while (ab < mitPause.size && arbeit.isActive) {
                    val n = s.write(mitPause, ab, minOf(rate / 10, mitPause.size - ab), AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) break
                    ab += n
                }
                geschrieben += ab
            }
            t?.let {
                val rest = geschrieben - (it.playbackHeadPosition.toLong() and 0xffffffffL)
                it.stop() // plays what is still buffered
                delay(rest.coerceAtLeast(0) * 1000 / rate + 100)
            }
        } finally {
            spur = null
            t?.release()
            audio.abandonAudioFocusRequest(vorrang)
        }
    }

    /** Silences at once; the caller also cancels the speaking coroutine. */
    fun still() {
        spur?.let { runCatching { it.pause(); it.flush() } }
    }
}
