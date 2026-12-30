package de.plauderki.ki

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import de.plauderki.IKi
import de.plauderki.IKiRueckruf
import de.plauderki.Protokoll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

class KiFehler(message: String) : Exception(message)

/** Talks to the model process. Every wait has a limit; past the limit the process is ended. */
class KiKlient(private val context: Context) {
    private sealed interface Ereignis {
        data class Geladen(val millis: Long) : Ereignis
        data class Zusammengefasst(val text: String) : Ereignis
        data object Bereit : Ereignis
        data class Stueck(val nr: Int, val text: String) : Ereignis
        data class Fertig(val nr: Int) : Ereignis
        data class Fehler(val nr: Int, val text: String) : Ereignis
        data object Tot : Ereignis
    }

    private var ki: IKi? = null
    private var verbindung: ServiceConnection? = null
    private var post = Channel<Ereignis>(Channel.UNLIMITED)
    private var nummer = 0

    val laeuft: Boolean get() = ki?.asBinder()?.isBinderAlive == true

    private fun ruf(post: Channel<Ereignis>) = object : IKiRueckruf.Stub() {
        override fun geladen(millis: Long) { post.trySend(Ereignis.Geladen(millis)) }
        override fun zusammengefasst(text: String) { post.trySend(Ereignis.Zusammengefasst(text)) }
        override fun bereit() { post.trySend(Ereignis.Bereit) }
        override fun stueck(nr: Int, text: String) { post.trySend(Ereignis.Stueck(nr, text)) }
        override fun fertig(nr: Int) { post.trySend(Ereignis.Fertig(nr)) }
        override fun fehler(nr: Int, text: String) { post.trySend(Ereignis.Fehler(nr, text)) }
    }

    private suspend fun verbinde(): IKi {
        ki?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
        trenne()
        val neu = Channel<Ereignis>(Channel.UNLIMITED)
        post = neu
        val da = CompletableDeferred<IKi>()
        val v = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) { da.complete(IKi.Stub.asInterface(binder)) }
            override fun onServiceDisconnected(name: ComponentName) { neu.trySend(Ereignis.Tot) }
        }
        verbindung = v
        context.bindService(Intent(context, KiDienst::class.java), v, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        return try {
            withTimeout(15_000) { da.await() }.also { ki = it }
        } catch (_: TimeoutCancellationException) {
            beende()
            throw KiFehler("Die KI ließ sich nicht starten.")
        }
    }

    /** Loads the model and prepares the conversation. Returns a summary of [alt], if there is one. */
    suspend fun starte(modell: String, grafikchip: Boolean, anweisung: String, verlaufJson: String, alt: String): String? {
        val k = verbinde()
        leere()
        k.laden(modell, grafikchip, ruf(post))
        // Compiling for the graphics chip took up to 25 s on other phones.
        warte(if (grafikchip) 90_000 else 60_000, "Das Laden der KI hat zu lange gedauert.") { it is Ereignis.Geladen }
        return bereiteVor(anweisung, verlaufJson, alt)
    }

    suspend fun bereiteVor(anweisung: String, verlaufJson: String, alt: String): String? {
        val k = ki ?: throw KiFehler("Die KI läuft nicht.")
        leere()
        k.gespraech(anweisung, verlaufJson, alt, ruf(post))
        var kurz: String? = null
        warte(90_000, "Das Vorbereiten des Gesprächs hat zu lange gedauert.") {
            if (it is Ereignis.Zusammengefasst) kurz = it.text
            it is Ereignis.Bereit
        }
        return kurz
    }

    /** The answer, piece by piece. */
    fun frage(text: String): Flow<String> = flow {
        val k = ki ?: throw KiFehler("Die KI läuft nicht.")
        leere()
        val nr = ++nummer
        k.fragen(nr, text, ruf(post))
        var grenze = ERSTES_WORT_MS
        while (true) {
            val e = naechstes(grenze, "Die KI hat nicht rechtzeitig geantwortet.")
            when {
                e is Ereignis.Stueck && e.nr == nr -> { emit(e.text); grenze = NAECHSTES_WORT_MS }
                e is Ereignis.Fertig && e.nr == nr -> return@flow
                e is Ereignis.Fehler && e.nr == nr -> throw KiFehler("Die KI meldet einen Fehler.").also { Protokoll.schreib("Antwortfehler ${e.text}") }
                e is Ereignis.Tot -> { trenne(); throw KiFehler("Die KI ist abgestürzt.") }
            }
        }
    }

    fun brichAb() {
        runCatching { ki?.abbrechen() }
    }

    private fun leere() {
        while (true) {
            val e = post.tryReceive().getOrNull() ?: return
            if (e is Ereignis.Tot) { post.trySend(e); return }
        }
    }

    private suspend fun warte(ms: Long, meldung: String, passt: (Ereignis) -> Boolean) {
        while (true) {
            val e = naechstes(ms, meldung)
            if (e is Ereignis.Tot) { trenne(); throw KiFehler("Die KI ist beim Laden abgestürzt.") }
            if (e is Ereignis.Fehler) throw KiFehler("Die KI konnte nicht laden.").also { Protokoll.schreib("Ladefehler ${e.text}") }
            if (passt(e)) return
        }
    }

    private suspend fun naechstes(ms: Long, meldung: String): Ereignis = try {
        withTimeout(ms) { post.receive() }
    } catch (_: TimeoutCancellationException) {
        Protokoll.schreib("ZEIT ABGELAUFEN nach $ms ms: $meldung")
        beende()
        throw KiFehler(meldung)
    }

    /** Ends the model process, whatever it is doing. */
    fun beende() {
        trenne()
        val prozess = context.packageName + ":ki"
        context.getSystemService(ActivityManager::class.java).runningAppProcesses
            ?.filter { it.processName == prozess }?.forEach { Process.killProcess(it.pid) }
    }

    private fun trenne() {
        verbindung?.let { runCatching { context.unbindService(it) } }
        verbindung = null
        ki = null
    }

    private companion object {
        const val ERSTES_WORT_MS = 45_000L
        const val NAECHSTES_WORT_MS = 20_000L
    }
}
