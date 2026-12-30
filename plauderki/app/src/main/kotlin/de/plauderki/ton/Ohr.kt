package de.plauderki.ton

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import de.plauderki.Protokoll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

class OhrFehler(message: String) : Exception(message)

/** Records until the speaker pauses, then turns the recording into text. */
class Ohr(private val context: Context) {
    private val faden = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var erkenner: OfflineRecognizer? = null
    private var vad: Vad? = null

    @Volatile private var genug = false

    /** Ends the recording and uses what was said so far. */
    fun genug() { genug = true }

    suspend fun lade() = withContext(faden) {
        if (vad == null) {
            vad = Vad(context.assets, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = "silero_vad.onnx"), sampleRate = RATE, numThreads = 1))
        }
        if (erkenner == null) {
            val t = System.currentTimeMillis()
            val o = Sprachdateien.ordner(context)
            erkenner = OfflineRecognizer(
                config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = File(o, "encoder.onnx").path, decoder = File(o, "decoder.onnx").path, joiner = File(o, "joiner.onnx").path
                        ),
                        tokens = File(o, "tokens.txt").path,
                        modelType = "nemo_transducer",
                        numThreads = 4
                    )
                )
            )
            Protokoll.schreib("Spracherkennung geladen in ${System.currentTimeMillis() - t} ms")
        }
    }

    /** Returns the recording, or null when nobody spoke. [pegel] gets the loudness from 0 to 1. */
    @SuppressLint("MissingPermission")
    suspend fun hoere(pegel: (Float) -> Unit): FloatArray? = withContext(Dispatchers.IO) {
        genug = false
        val v = vad ?: throw OhrFehler("Die Spracherkennung ist noch nicht geladen.")
        val puffer = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE)
        val mikro = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, puffer)
        }.getOrElse { throw OhrFehler("Das Mikrofon ist nicht erreichbar.") }
        try {
            if (mikro.state != AudioRecord.STATE_INITIALIZED) throw OhrFehler("Das Mikrofon ist belegt. Bitte andere Apps schließen.")
            mikro.startRecording()
            if (mikro.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw OhrFehler("Das Mikrofon ist belegt. Bitte andere Apps schließen.")
            v.reset()
            val ende = Redepause()
            var ton = FloatArray(RATE * 20)
            var n = 0
            var groesster = 0
            val stueck = ShortArray(FENSTER)
            val fenster = FloatArray(FENSTER)
            val beginn = SystemClock.elapsedRealtime()
            var voll = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                // Never wait inside read(): a stalled microphone would hold up the app for minutes.
                val gelesen = mikro.read(stueck, voll, FENSTER - voll, AudioRecord.READ_NON_BLOCKING)
                if (gelesen < 0) throw OhrFehler("Das Mikrofon wurde unterbrochen.")
                voll += gelesen
                val hinterher = SystemClock.elapsedRealtime() - beginn - n / (RATE / 1000)
                if (hinterher > 4_000) throw OhrFehler("Das Mikrofon reagiert nicht. Bitte andere Apps schließen, die es benutzen.")
                if (voll < FENSTER) {
                    if (genug) break
                    delay(8)
                    continue
                }
                voll = 0
                if (n + FENSTER > ton.size) ton = ton.copyOf(ton.size * 2)
                var laut = 0
                for (i in 0 until FENSTER) {
                    laut = maxOf(laut, abs(stueck[i].toInt()))
                    fenster[i] = stueck[i] / 32768f
                    ton[n + i] = fenster[i]
                }
                n += FENSTER
                groesster = maxOf(groesster, laut)
                pegel(laut / 32768f)
                ende.nimm(v.compute(fenster) > 0.5f)
                if (genug || ende.fertig) break
            }
            Protokoll.schreib("Aufnahme ${n / 16} ms, lautester Wert $groesster, gesprochen=${ende.gesprochen}")
            when {
                groesster == 0 -> throw OhrFehler("Vom Mikrofon kommt kein Ton. Bitte den Mikrofon-Zugriff in den Schnelleinstellungen prüfen.")
                !ende.gesprochen -> null
                else -> ton.copyOf(n)
            }
        } finally {
            runCatching { mikro.stop() }
            mikro.release()
            pegel(0f)
        }
    }

    suspend fun verstehe(ton: FloatArray): String = withContext(faden) {
        val t = System.currentTimeMillis()
        val e = erkenner ?: throw OhrFehler("Die Spracherkennung ist noch nicht geladen.")
        val s = e.createStream()
        try {
            s.acceptWaveform(ton, RATE)
            e.decode(s)
            e.getResult(s).text.trim().also { Protokoll.schreib("Verstanden in ${System.currentTimeMillis() - t} ms, ${it.length} Zeichen") }
        } finally {
            s.release()
        }
    }

    companion object {
        const val RATE = 16_000
        const val FENSTER = 512
    }
}

/** Decides from 32 ms steps when the speaker is done. */
class Redepause(private val pauseMs: Int = 1100, private val stilleMs: Int = 8000, private val hoechstensMs: Int = 60_000) {
    var gesprochen = false
        private set
    var fertig = false
        private set
    private var zeit = 0
    private var stimme = 0
    private var stille = 0

    fun nimm(spricht: Boolean) {
        zeit += SCHRITT
        if (spricht) { stimme += SCHRITT; stille = 0 } else stille += SCHRITT
        if (stimme >= 150) gesprochen = true
        fertig = if (gesprochen) stille >= pauseMs || zeit >= hoechstensMs else zeit >= stilleMs
    }

    private companion object { const val SCHRITT = 32 }
}
