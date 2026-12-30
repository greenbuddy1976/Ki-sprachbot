package de.plauderki.laden

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import de.plauderki.Protokoll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Datei(val url: String, val ziel: File, val groesse: Long, val sha256: String? = null) {
    val fertig: Boolean get() = ziel.exists() && ziel.length() == groesse
    val teil: File get() = File(ziel.path + ".teil")
}

data class LadeStand(
    val name: String,
    val geladen: Long,
    val gesamt: Long,
    val proSekunde: Long = 0,
    val meldung: String? = null,
    val fehler: String? = null,
    val laeuft: Boolean = true
)

/** Downloads one set of files at a time. A broken connection continues where it stopped. */
object Lader {
    private val bereich = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _stand = MutableStateFlow<LadeStand?>(null)
    val stand: StateFlow<LadeStand?> = _stand
    private var arbeit: Job? = null

    /** True when the current network costs data volume. */
    fun kostetVolumen(context: Context): Boolean =
        context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    @Synchronized
    fun lade(context: Context, name: String, dateien: List<Datei>, fertig: () -> Unit) {
        if (_stand.value?.laeuft == true) return
        val app = context.applicationContext
        val offen = dateien.filterNot { it.fertig }
        val gesamt = dateien.sumOf { it.groesse }
        _stand.value = LadeStand(name, gesamt - offen.sumOf { it.groesse - it.teil.length() }, gesamt)
        runCatching { app.startForegroundService(Intent(app, LadeDienst::class.java)) }
            .onFailure { Protokoll.schreib("Ladedienst: $it") }
        arbeit = bereich.launch {
            Protokoll.schreib("LADEN $name, ${offen.size} Dateien, ${gesamt / 1_000_000} MB")
            try {
                val brauche = offen.sumOf { it.groesse - it.teil.length() } + 300_000_000
                val frei = app.filesDir.usableSpace
                if (frei < brauche) {
                    throw LadeFehler("Zu wenig Speicherplatz. Es fehlen ${(brauche - frei) / 1_000_000_000 + 1} GB. Bitte etwas löschen.")
                }
                offen.forEach { holeMitGeduld(it) }
                _stand.value = null
                Protokoll.schreib("LADEN fertig $name")
                fertig()
            } catch (e: LadeFehler) {
                Protokoll.schreib("LADEN gescheitert ${e.message}")
                _stand.update { it?.copy(fehler = e.message, laeuft = false, meldung = null) }
            } finally {
                if (_stand.value?.laeuft == true) _stand.value = null // stopped by the user
                app.stopService(Intent(app, LadeDienst::class.java))
            }
        }
    }

    fun halt() { arbeit?.cancel() }
    fun vergissFehler() { if (_stand.value?.laeuft == false) _stand.value = null }

    private class LadeFehler(message: String) : Exception(message)

    private suspend fun holeMitGeduld(d: Datei) {
        var letzterFortschritt = SystemClock.elapsedRealtime()
        var versuche = 0
        while (true) {
            val vorher = d.teil.length()
            try {
                hole(d)
                return
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                Protokoll.schreib("LADEN unterbrochen bei ${d.teil.length() / 1_000_000} MB: $e")
                if (d.teil.length() > vorher) { letzterFortschritt = SystemClock.elapsedRealtime(); versuche = 0 }
                if (SystemClock.elapsedRealtime() - letzterFortschritt > 10 * 60_000) {
                    throw LadeFehler("Seit 10 Minuten keine Verbindung. Tippe später auf Weiterladen, das Geladene bleibt erhalten.")
                }
                _stand.update { it?.copy(meldung = "Keine Verbindung. Ich versuche es weiter …", proSekunde = 0) }
                delay(minOf(30_000L, 2_000L shl minOf(versuche++, 4)))
            }
        }
    }

    private suspend fun hole(d: Datei) {
        val kontext = currentCoroutineContext()
        d.ziel.parentFile?.mkdirs()
        if (d.teil.length() > d.groesse) d.teil.delete()
        if (d.teil.length() < d.groesse) {
            val ab = d.teil.length()
            val v = URL(d.url).openConnection() as HttpURLConnection
            try {
                v.connectTimeout = 20_000
                v.readTimeout = 30_000
                v.setRequestProperty("Accept-Encoding", "identity")
                if (ab > 0) v.setRequestProperty("Range", "bytes=$ab-")
                when (val code = v.responseCode) {
                    200, 206 -> Unit
                    401, 403 -> throw LadeFehler("Dieses Modell ist gesperrt. Dafür braucht man eine Anmeldung bei Hugging Face.")
                    404 -> throw LadeFehler("Diese Datei gibt es nicht mehr.")
                    else -> throw IOException("Antwort $code")
                }
                val weiter = v.responseCode == 206
                val basis = (_stand.value?.geladen ?: 0) - if (weiter) 0 else ab
                var neu = 0L
                var takt = SystemClock.elapsedRealtime()
                var beiTakt = 0L
                FileOutputStream(d.teil, weiter).use { aus ->
                    v.inputStream.use { ein ->
                        val puffer = ByteArray(1 shl 18)
                        while (true) {
                            kontext.ensureActive()
                            val n = ein.read(puffer)
                            if (n < 0) break
                            aus.write(puffer, 0, n)
                            neu += n
                            val jetzt = SystemClock.elapsedRealtime()
                            if (jetzt - takt >= 500) {
                                val tempo = (neu - beiTakt) * 1000 / (jetzt - takt)
                                _stand.update { it?.copy(geladen = basis + neu, proSekunde = tempo, meldung = null) }
                                takt = jetzt
                                beiTakt = neu
                            }
                        }
                    }
                }
                _stand.update { it?.copy(geladen = basis + neu) }
            } finally {
                v.disconnect()
            }
            if (d.teil.length() != d.groesse) throw IOException("Datei unvollständig")
        }
        if (d.sha256 != null) {
            _stand.update { it?.copy(meldung = "Wird geprüft …", proSekunde = 0) }
            val pruefer = MessageDigest.getInstance("SHA-256")
            d.teil.inputStream().use { ein ->
                val puffer = ByteArray(1 shl 20)
                while (true) {
                    kontext.ensureActive()
                    val n = ein.read(puffer)
                    if (n < 0) break
                    pruefer.update(puffer, 0, n)
                }
            }
            if (pruefer.digest().joinToString("") { "%02x".format(it) } != d.sha256) {
                d.teil.delete()
                throw LadeFehler("Die Datei kam beschädigt an. Bitte noch einmal laden.")
            }
            _stand.update { it?.copy(meldung = null) }
        }
        if (!d.teil.renameTo(d.ziel)) throw LadeFehler("Die Datei konnte nicht gespeichert werden.")
    }
}

/** Keeps the download alive while the screen is off. */
class LadeDienst : Service() {
    private var wach: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("laden", "Herunterladen", NotificationManager.IMPORTANCE_LOW))
        startForeground(
            1,
            Notification.Builder(this, "laden").setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Die KI wird heruntergeladen").build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        if (wach == null) {
            wach = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "plauderki:laden").also { it.acquire(6 * 60 * 60_000L) }
        }
        if (Lader.stand.value?.laeuft != true) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wach?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }
}
