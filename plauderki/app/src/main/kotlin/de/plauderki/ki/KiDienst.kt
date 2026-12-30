package de.plauderki.ki

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import de.plauderki.IKi
import de.plauderki.IKiRueckruf
import de.plauderki.Protokoll
import org.json.JSONArray
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** Holds the language model in the process ":ki". Every call to the model runs on one thread. */
class KiDienst : Service() {
    private val faden = Executors.newSingleThreadExecutor()
    private var motor: Engine? = null
    private var geladen: String? = null

    @Volatile
    private var gespraech: Conversation? = null

    override fun onBind(intent: Intent): IBinder = binder

    private val binder = object : IKi.Stub() {
        override fun laden(modell: String, grafikchip: Boolean, ruf: IKiRueckruf) = tue(ruf, 0) {
            val t = System.currentTimeMillis()
            val wunsch = "$modell|$grafikchip"
            if (geladen != wunsch) {
                gespraech?.close(); gespraech = null
                motor?.close(); motor = null
                geladen = null
                val kerne = Runtime.getRuntime().availableProcessors()
                motor = Engine(
                    EngineConfig(
                        modelPath = modell,
                        backend = if (grafikchip) Backend.GPU() else Backend.CPU(threadCount = if (kerne >= 8) 4 else maxOf(2, kerne)),
                        maxNumTokens = KONTEXT_TOKENS,
                        cacheDir = cacheDir.path
                    )
                ).also { it.initialize() }
                geladen = wunsch
                Protokoll.schreib("KI geladen in ${System.currentTimeMillis() - t} ms, Grafikchip=$grafikchip, Kerne=$kerne")
            }
            ruf.geladen(System.currentTimeMillis() - t)
        }

        override fun gespraech(anweisung: String, verlaufJson: String, alt: String, ruf: IKiRueckruf) = tue(ruf, 0) {
            val t = System.currentTimeMillis()
            val m = motor ?: error("Das Modell ist nicht geladen")
            gespraech?.close(); gespraech = null
            var system = anweisung
            if (alt.isNotBlank()) {
                val kurz = runCatching { fasseZusammen(m, alt) }
                    .onFailure { Protokoll.schreib("Zusammenfassen ging nicht: $it") }.getOrDefault("")
                if (kurz.isNotBlank()) {
                    system += "\n\nWas bisher geschah: $kurz"
                    ruf.zusammengefasst(kurz)
                }
            }
            val bisher = JSONArray(verlaufJson).let { a ->
                List(a.length()) { i ->
                    val z = a.getJSONObject(i)
                    if (z.getBoolean("ich")) Message.user(z.getString("text")) else Message.model(z.getString("text"))
                }
            }
            gespraech = m.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    initialMessages = bisher,
                    samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.8),
                    prefillPrefaceOnInit = true,
                    maxOutputToken = 500
                )
            )
            Protokoll.schreib("Gespraech bereit in ${System.currentTimeMillis() - t} ms, ${bisher.size} Zeilen")
            ruf.bereit()
        }

        override fun fragen(nr: Int, text: String, ruf: IKiRueckruf) = tue(ruf, nr) {
            val g = gespraech ?: error("Das Gespräch ist nicht bereit")
            val ende = CountDownLatch(1)
            g.sendMessageStream(text, object : MessageCallback {
                override fun onMessage(message: Message) {
                    val stueck = message.contents.toString()
                    if (stueck.isNotEmpty()) runCatching { ruf.stueck(nr, stueck) }
                }
                override fun onDone() {
                    runCatching { ruf.fertig(nr) }
                    ende.countDown()
                }
                override fun onError(throwable: Throwable) {
                    runCatching { ruf.fehler(nr, throwable.toString()) }
                    ende.countDown()
                }
            })
            ende.await()
        }

        override fun abbrechen() {
            runCatching { gespraech?.cancelProcess() }
        }
    }

    private fun fasseZusammen(m: Engine, alt: String): String = m.createConversation(
        ConversationConfig(
            systemInstruction = Contents.of(
                "Fasse das Gespräch auf Deutsch in höchstens sechs kurzen Sätzen zusammen. Behalte Namen, " +
                    "Vorlieben, Abmachungen und was zuletzt geschah. Schreib nur die Zusammenfassung."
            ),
            samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.1),
            maxOutputToken = 220
        )
    ).use { it.sendMessage(alt).contents.toString().trim() }

    private fun tue(ruf: IKiRueckruf, nr: Int, block: () -> Unit) {
        faden.execute {
            try {
                block()
            } catch (e: Throwable) {
                Protokoll.schreib("KI-Fehler $e")
                runCatching { ruf.fehler(nr, e.toString()) }
            }
        }
    }

    private companion object {
        const val KONTEXT_TOKENS = 4096
    }
}
