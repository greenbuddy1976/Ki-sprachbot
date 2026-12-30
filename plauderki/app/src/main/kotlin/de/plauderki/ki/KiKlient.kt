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
        data class Geladen(val gemerkt: Int) : Ereignis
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
        override fun geladen(millis: Long, gemerkt: Int) { post.trySend(Ereignis.Geladen(gemerkt)) }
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

    /** Loads the model. Returns how many tokens of the last conversation it still knows. */
    suspend fun lade(modell: String): Int {
        val k = verbinde()
        leere()
        k.laden(modell, ruf(post))
        return (warte(90_000, "Das Laden der KI hat zu lange gedauert.") { it is Ereignis.Geladen } as Ereignis.Geladen).gemerkt
    }

    suspend fun liesVor(nachrichten: String) {
        val k = ki ?: throw KiFehler("Die KI läuft nicht.")
        leere()
        k.vorlesen(nachrichten, ruf(post))
        warte(120_000, "Das Vorbereiten des Gesprächs hat zu lange gedauert.") { it is Ereignis.Bereit }
    }

    /** The answer, piece by piece. Ends the model's work when the collector stops early. */
    fun frage(nachrichten: String, hoechstens: Int, hitze: Float): Flow<String> = flow {
        val k = ki ?: throw KiFehler("Die KI läuft nicht.")
        leere()
        val nr = ++nummer
        k.fragen(nr, nachrichten, hoechstens, hitze, ruf(post))
        var grenze = ERSTES_WORT_MS
        var zuEnde = false
        try {
            while (true) {
                val e = naechstes(grenze, "Die KI hat nicht rechtzeitig geantwortet.")
                when {
                    e is Ereignis.Stueck && e.nr == nr -> { emit(e.text); grenze = NAECHSTES_WORT_MS }
                    e is Ereignis.Fertig && e.nr == nr -> { zuEnde = true; return@flow }
                    e is Ereignis.Fehler && e.nr == nr -> { zuEnde = true; throw KiFehler("Die KI meldet: ${e.text}") }
                    e is Ereignis.Tot -> { zuEnde = true; trenne(); throw KiFehler("Die KI ist abgestürzt. Vielleicht ist das Modell zu groß für dieses Gerät.") }
                }
            }
        } finally {
            if (!zuEnde) brichAb()
        }
    }

    fun sichere() {
        runCatching { ki?.sichern() }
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

    private suspend fun warte(ms: Long, meldung: String, passt: (Ereignis) -> Boolean): Ereignis {
        while (true) {
            val e = naechstes(ms, meldung)
            if (e is Ereignis.Tot) { trenne(); throw KiFehler("Die KI ist beim Laden abgestürzt. Vielleicht ist das Modell zu groß für dieses Gerät.") }
            if (e is Ereignis.Fehler) throw KiFehler(e.text)
            if (passt(e)) return e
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
        const val ERSTES_WORT_MS = 60_000L
        const val NAECHSTES_WORT_MS = 20_000L
    }
}
