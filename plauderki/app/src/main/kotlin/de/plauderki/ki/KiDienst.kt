package de.plauderki.ki

import android.app.Service
import android.content.Intent
import android.os.IBinder
import de.plauderki.IKi
import de.plauderki.IKiRueckruf
import de.plauderki.Protokoll
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors

/** Holds the language model in the process ":ki". Every call to the model runs on one thread. */
class KiDienst : Service() {
    private val faden = Executors.newSingleThreadExecutor()
    private var gestartet = false
    private var geladen: String? = null

    override fun onBind(intent: Intent): IBinder = binder

    private val binder = object : IKi.Stub() {
        override fun laden(modell: String, ruf: IKiRueckruf) = tue(ruf, 0) {
            val t = System.currentTimeMillis()
            var gemerkt = 0
            if (geladen != modell) {
                geladen = null
                if (!gestartet) { Llama.start(applicationInfo.nativeLibraryDir.toByteArray()); gestartet = true }
                // Phones have four fast cores at most; the slow ones would only hold them up.
                val faeden = if (Runtime.getRuntime().availableProcessors() >= 6) 4 else Runtime.getRuntime().availableProcessors()
                pruefe(Llama.laden(modell.toByteArray(), KONTEXT_TOKENS, faeden))
                geladen = modell
                Protokoll.schreib("KI geladen in ${System.currentTimeMillis() - t} ms, $faeden Faeden, ${String(Llama.info())}")
                val stand = stand(modell)
                if (stand.exists()) {
                    gemerkt = Llama.wiederholen(stand.path.toByteArray())
                    stand.delete() // if restoring it ever crashes, the next start works without it
                    Protokoll.schreib("Gedaechtnis: $gemerkt Tokens")
                }
            }
            ruf.geladen(System.currentTimeMillis() - t, gemerkt)
        }

        override fun vorlesen(nachrichten: String, ruf: IKiRueckruf) = tue(ruf, 0) {
            val t = System.currentTimeMillis()
            val (rollen, texte) = zerlege(nachrichten)
            // Only a head start: some models refuse a conversation without a question at the end.
            val f = String(Llama.vorlesen(rollen, texte))
            Protokoll.schreib("Vorgelesen in ${System.currentTimeMillis() - t} ms, ${rollen.size} Nachrichten $f")
            ruf.bereit()
        }

        override fun fragen(nr: Int, nachrichten: String, hoechstens: Int, hitze: Float, ruf: IKiRueckruf) = tue(ruf, nr) {
            val (rollen, texte) = zerlege(nachrichten)
            pruefe(Llama.antworte(rollen, texte, hoechstens, hitze) { ruf.stueck(nr, String(it)) })
            ruf.fertig(nr)
        }

        override fun abbrechen() = Llama.abbrechen()

        override fun sichern() {
            faden.execute {
                val m = geladen ?: return@execute
                val t = System.currentTimeMillis()
                val neu = File(filesDir, "gedaechtnis.neu")
                if (runCatching { Llama.sichern(neu.path.toByteArray()) }.getOrDefault(false)) neu.renameTo(stand(m)) else neu.delete()
                Protokoll.schreib("Gedaechtnis gesichert in ${System.currentTimeMillis() - t} ms")
            }
        }
    }

    private fun stand(modell: String) = File(modell).let { File(it.parentFile, it.name + ".gedaechtnis") }

    private fun pruefe(antwort: ByteArray) {
        if (antwort.isNotEmpty()) throw IllegalStateException(String(antwort))
    }

    private fun zerlege(json: String): Pair<Array<ByteArray>, Array<ByteArray>> {
        val a = JSONArray(json)
        return Array(a.length()) { a.getJSONObject(it).getString("rolle").toByteArray() } to
            Array(a.length()) { a.getJSONObject(it).getString("text").toByteArray() }
    }

    private fun tue(ruf: IKiRueckruf, nr: Int, block: () -> Unit) {
        faden.execute {
            try {
                block()
            } catch (e: Throwable) {
                Protokoll.schreib("KI-Fehler $e")
                runCatching { ruf.fehler(nr, e.message ?: e.toString()) }
            }
        }
    }

    private companion object {
        const val KONTEXT_TOKENS = 8192
    }
}
