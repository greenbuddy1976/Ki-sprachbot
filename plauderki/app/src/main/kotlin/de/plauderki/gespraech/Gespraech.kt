package de.plauderki.gespraech

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.plauderki.Protokoll
import de.plauderki.ki.KiFehler
import de.plauderki.ki.KiKlient
import de.plauderki.laden.Lader
import de.plauderki.laden.Modell
import de.plauderki.laden.Modelle
import de.plauderki.ton.Mund
import de.plauderki.ton.Ohr
import de.plauderki.ton.OhrFehler
import de.plauderki.ton.Sprachdateien
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

enum class Phase { BRAUCHT_MODELL, STARTET, BEREIT, HOERT, VERSTEHT, DENKT, SPRICHT, STEHT }

data class Stand(
    val phase: Phase = Phase.STARTET,
    val zeilen: List<Zeile> = emptyList(),
    val antwort: String = "",
    val pegel: Float = 0f,
    val meldung: String? = null,
    val seit: Long = SystemClock.elapsedRealtime(),
    val modelle: List<File> = emptyList(),
    val modell: String? = null,
    val rolle: String = "",
    val eigeneRolle: String = "",
    val sprecher: Int = 0,
    val tempo: Float = 1f,
    val weiterhoeren: Boolean = true,
    val letzteZeiten: String = ""
)

/** Runs the conversation. Whatever goes wrong ends in a message and a working button. */
class Gespraech(app: Application) : AndroidViewModel(app) {
    private val speicher = Speicher(app)
    private val ki = KiKlient(app)
    private val ohr = Ohr(app)
    private val mund = Mund(app)
    private var arbeit: Job? = null
    private var bereitesModell: String? = null

    private val _stand = MutableStateFlow(
        Stand(
            zeilen = speicher.lies(), modell = speicher.modell, rolle = speicher.rolle, eigeneRolle = speicher.eigeneRolle,
            sprecher = speicher.sprecher, tempo = speicher.tempo, weiterhoeren = speicher.weiterhoeren
        )
    )
    val stand: StateFlow<Stand> = _stand

    init { starte() }

    private fun phase(p: Phase, meldung: String? = null) {
        Protokoll.schreib("PHASE $p ${meldung.orEmpty()}")
        _stand.update { it.copy(phase = p, meldung = meldung, seit = SystemClock.elapsedRealtime(), pegel = 0f) }
    }

    // ---- Starting ----

    /** Loads model, ear and voice, or asks for a download when something is missing. */
    fun starte() = neueArbeit { bereiteAllesVor(); phase(Phase.BEREIT, _stand.value.meldung) }

    private suspend fun bereiteAllesVor() {
        val app = getApplication<Application>()
        val vorhanden = Modelle.vorhanden(app)
        val datei = vorhanden.firstOrNull { it.name == speicher.modell } ?: vorhanden.firstOrNull()
        _stand.update { it.copy(modelle = vorhanden, modell = datei?.name) }
        if (datei == null || !Sprachdateien.fertig(app)) {
            phase(Phase.BRAUCHT_MODELL)
            throw CancellationException("Es fehlen Dateien")
        }
        speicher.modell = datei.name
        if (bereitesModell == datei.name && ki.laeuft) return
        phase(Phase.STARTET)
        val t = SystemClock.elapsedRealtime()
        frist(40_000, "Spracherkennung und Stimme ließen sich nicht laden.") { ohr.lade(); mund.lade() }
        val gemerkt = try {
            ki.lade(datei.path)
        } catch (e: KiFehler) {
            // A freely chosen file may be anything; go back to the model that worked.
            val bewaehrt = vorhanden.firstOrNull { it.name == speicher.bewaehrt && it.name != datei.name } ?: throw e
            Protokoll.schreib("Modell ${datei.name} geht nicht: ${e.message}")
            speicher.modell = bewaehrt.name
            _stand.update { it.copy(modell = bewaehrt.name) }
            phase(Phase.STARTET, "${Modelle.anzeigeName(datei)} läuft hier nicht. Ich nehme wieder ${Modelle.anzeigeName(bewaehrt)}.")
            ki.lade(bewaehrt.path)
        }
        if (gemerkt == 0) speicher.ab = kuerzeAb(_stand.value.zeilen, speicher.ab, 2500)
        ki.liesVor(fuerModell())
        bereitesModell = speicher.modell
        speicher.bewaehrt = speicher.modell
        Protokoll.schreib("ALLES BEREIT nach ${SystemClock.elapsedRealtime() - t} ms")
    }

    private fun fuerModell(zeilen: List<Zeile> = _stand.value.zeilen): String =
        nachrichten(Rollen.anweisung(speicher.rollenText(), speicher.bisher), zeilen.drop(speicher.ab))

    // ---- The big button ----

    fun knopf() {
        when (_stand.value.phase) {
            Phase.BEREIT, Phase.STEHT -> rede()
            Phase.HOERT -> ohr.genug()
            Phase.VERSTEHT, Phase.DENKT, Phase.SPRICHT -> stopp()
            Phase.STARTET, Phase.BRAUCHT_MODELL -> Unit
        }
    }

    /** Stops listening, thinking and speaking at once. */
    fun stopp() {
        mund.still()
        val alte = arbeit
        phase(Phase.BEREIT)
        arbeit = viewModelScope.launch { alte?.cancelAndJoin() }
    }

    private fun rede() = neueArbeit {
        bereiteAllesVor()
        do {
            val gesagt = hoereZu() ?: break
            antworteAuf(gesagt)
        } while (speicher.weiterhoeren)
        phase(Phase.BEREIT, _stand.value.meldung)
    }

    fun schreibe(text: String) {
        if (text.isBlank()) return
        mund.still()
        neueArbeit { bereiteAllesVor(); antworteAuf(text.trim()); phase(Phase.BEREIT, _stand.value.meldung) }
    }

    private fun tonHinweis() = if (mund.stumm) "Der Ton ist aus. Bitte lauter stellen." else null

    /** Null when nobody spoke. */
    private suspend fun hoereZu(): String? {
        phase(Phase.HOERT, tonHinweis())
        val ton = ohr.hoere { p -> _stand.update { it.copy(pegel = p) } }
        if (ton == null) {
            _stand.update { it.copy(meldung = "Ich habe nichts gehört. Tippe auf den Knopf und sprich.") }
            return null
        }
        phase(Phase.VERSTEHT)
        val text = frist(20_000, "Das Verstehen hat zu lange gedauert.") { ohr.verstehe(ton) }
        if (text.isBlank()) {
            _stand.update { it.copy(meldung = "Ich habe dich nicht verstanden. Bitte noch einmal.") }
            return null
        }
        return text
    }

    private suspend fun antworteAuf(gesagt: String) = coroutineScope {
        rollenwunsch(gesagt)?.let {
            speicher.eigeneRolle = it
            speicher.rolle = Rollen.EIGENE
            vergissGespraech()
            _stand.update { s -> s.copy(rolle = Rollen.EIGENE, eigeneRolle = it) }
        }
        val start = SystemClock.elapsedRealtime()
        phase(Phase.DENKT)
        neueZeile(Zeile(true, gesagt))
        val saetze = Channel<String>(Channel.UNLIMITED)
        var ersterTon = 0L
        val sprechen = launch {
            mund.sprich(saetze, speicher.sprecher, speicher.tempo) {
                ersterTon = SystemClock.elapsedRealtime() - start
                if (isActive) phase(Phase.SPRICHT, tonHinweis())
            }
        }
        val filter = OhneDenken()
        val schneider = Satzschneider()
        var antwort = ""
        var erstesWort = 0L
        fun nimm(s: String) {
            val t = ohneEmojis(s)
            if (erstesWort == 0L && t.isNotBlank()) erstesWort = SystemClock.elapsedRealtime() - start
            antwort += t
            _stand.update { it.copy(antwort = antwort.trim()) }
            schneider.nimm(t).forEach { saetze.trySend(it) }
        }
        try {
            ki.frage(fuerModell(), 600, 0.8f).collect { nimm(filter.nimm(it)) }
            nimm(filter.rest())
            schneider.rest().forEach { saetze.trySend(it) }
        } finally {
            saetze.close()
            _stand.update { it.copy(antwort = "") }
            if (antwort.isNotBlank()) neueZeile(Zeile(false, antwort.trim()))
        }
        val fertig = SystemClock.elapsedRealtime() - start
        if (antwort.isBlank()) throw KiFehler("Die KI hat nichts geantwortet. Bitte noch einmal.")
        sprechen.join()
        val zeiten = "erstes Wort nach %.1f s, Stimme nach %.1f s, fertig nach %.1f s".format(erstesWort / 1000f, ersterTon / 1000f, fertig / 1000f)
        Protokoll.schreib("ANTWORT $zeiten, ${antwort.length} Zeichen")
        _stand.update { it.copy(letzteZeiten = zeiten) }
        fasseZusammen()
    }

    private fun neueZeile(z: Zeile) {
        _stand.update { it.copy(zeilen = it.zeilen + z) }
        val alle = _stand.value.zeilen
        viewModelScope.launch(Dispatchers.IO.limitedParallelism(1)) { speicher.schreib(alle) }
    }

    /** Long conversations: shortens the oldest part before the model's memory is full. */
    private suspend fun fasseZusammen() {
        val zeilen = _stand.value.zeilen
        if (zeilen.drop(speicher.ab).sumOf { it.text.length } < 17_000) return
        phase(Phase.DENKT, "Ich merke mir unser Gespräch …")
        val bitte = Zeile(true, "Fasse unser ganzes bisheriges Gespräch in höchstens acht kurzen Sätzen zusammen: Namen, Vorlieben, Abmachungen und was zuletzt geschah. Schreib nur die Zusammenfassung.")
        val filter = OhneDenken()
        var kurz = ""
        try {
            ki.frage(fuerModell(zeilen + bitte), 350, 0.2f).collect { kurz += filter.nimm(it) }
        } catch (e: KiFehler) {
            Protokoll.schreib("Zusammenfassen ging nicht: ${e.message}")
        }
        if (kurz.isNotBlank()) speicher.bisher = kurz.trim()
        speicher.ab = kuerzeAb(zeilen, speicher.ab, 2500)
        if (ki.laeuft) ki.liesVor(fuerModell())
    }

    // ---- Settings ----

    fun waehleRolle(name: String, eigene: String? = null) {
        if (eigene != null) speicher.eigeneRolle = eigene.trim()
        if (name == speicher.rolle && eigene == null) return
        speicher.rolle = name
        _stand.update { it.copy(rolle = name, eigeneRolle = speicher.eigeneRolle) }
        neuesGespraech()
    }

    fun neuesGespraech() {
        mund.still()
        neueArbeit(vorher = { vergissGespraech(); bereitesModell = null }) { bereiteAllesVor(); phase(Phase.BEREIT, _stand.value.meldung) }
    }

    private fun vergissGespraech() {
        speicher.bisher = ""
        speicher.ab = 0
        speicher.schreib(emptyList())
        _stand.update { it.copy(zeilen = emptyList(), antwort = "", meldung = null) }
    }

    fun waehleModell(name: String) {
        mund.still()
        neueArbeit(vorher = { speicher.modell = name; bereitesModell = null }) { bereiteAllesVor(); phase(Phase.BEREIT, _stand.value.meldung) }
    }

    fun loescheModell(datei: File) {
        mund.still()
        neueArbeit(vorher = {
            if (datei.name == speicher.modell) { ki.beende(); speicher.modell = null; bereitesModell = null }
            Modelle.loesche(datei)
        }) { bereiteAllesVor(); phase(Phase.BEREIT, _stand.value.meldung) }
    }

    /** Downloads the model and, the first time, the speech recognition with it. */
    fun lade(m: Modell) {
        val app = getApplication<Application>()
        Lader.lade(app, m.name, Sprachdateien.dateien(app) + Modelle.datei(app, m)) { viewModelScope.launch { waehleModell(m.schluessel) } }
    }

    fun setzeSprecher(v: Int) { speicher.sprecher = v; _stand.update { it.copy(sprecher = v) } }
    fun setzeTempo(v: Float) { speicher.tempo = v; _stand.update { it.copy(tempo = v) } }
    fun setzeWeiter(v: Boolean) { speicher.weiterhoeren = v; _stand.update { it.copy(weiterhoeren = v) } }
    fun meldung(text: String?) = _stand.update { it.copy(meldung = text) }

    fun probeHoeren() = neueArbeit {
        frist(40_000, "Die Stimme ließ sich nicht laden.") { mund.lade() }
        val k = Channel<String>(1)
        k.trySend("Hallo, schön, dass du da bist. So klinge ich, wenn wir uns unterhalten.")
        k.close()
        mund.sprich(k, speicher.sprecher, speicher.tempo) {}
        tonHinweis()?.let(::meldung)
    }

    /** Dictates the text for an own role. */
    fun diktiere(fertig: (String) -> Unit) = neueArbeit {
        bereiteAllesVor()
        hoereZu()?.let(fertig)
        phase(Phase.BEREIT, _stand.value.meldung)
    }

    /** The app went into the background: be quiet and keep what was talked about. */
    fun hintergrund() {
        if (_stand.value.phase in listOf(Phase.HOERT, Phase.VERSTEHT, Phase.DENKT, Phase.SPRICHT)) stopp()
        if (bereitesModell != null) ki.sichere()
    }

    fun vordergrund() {
        val s = _stand.value
        // Android may have ended the model process to free memory.
        if (s.phase == Phase.BEREIT && bereitesModell != null && !ki.laeuft) { bereitesModell = null; starte() }
    }

    override fun onCleared() { ki.beende() }

    // ---- One task at a time ----

    private fun neueArbeit(vorher: suspend () -> Unit = {}, block: suspend () -> Unit): Job {
        val alte = arbeit
        return viewModelScope.launch {
            alte?.cancelAndJoin()
            try {
                withContext(NonCancellable) { vorher() }
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Protokoll.schreib("FEHLER $e")
                if (e is KiFehler && !ki.laeuft) bereitesModell = null
                val text = if (e is KiFehler || e is OhrFehler) e.message!! else "Es ist ein Fehler aufgetreten."
                phase(Phase.STEHT, "$text Tippe auf den Knopf, dann versuche ich es neu.")
            }
        }.also { arbeit = it }
    }

    /** A native call cannot be cancelled, so past the limit it is left behind. */
    private suspend fun <T> frist(ms: Long, meldung: String, block: suspend () -> T): T {
        val d = viewModelScope.async { block() }
        try {
            return withTimeout(ms) { d.await() }
        } catch (e: TimeoutCancellationException) {
            throw KiFehler(meldung)
        } finally {
            d.cancel()
        }
    }
}
