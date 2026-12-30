package de.plauderki

import android.app.ActivityManager
import android.app.Application
import android.os.Build

class PlauderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Protokoll.start(this, getProcessName().substringAfter(':', "app"))
        val vorher = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            Protokoll.schreib("ABSTURZ ${e.stackTraceToString().take(3000)}")
            vorher?.uncaughtException(t, e)
        }
        if (':' in getProcessName()) return
        val am = getSystemService(ActivityManager::class.java)
        val speicher = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val chip = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else ""
        Protokoll.schreib(
            "START ${BuildConfig.VERSION_NAME} ${Build.MANUFACTURER} ${Build.MODEL} $chip " +
                "Android ${Build.VERSION.RELEASE} RAM ${speicher.totalMem / 1_000_000} MB, frei ${speicher.availMem / 1_000_000} MB"
        )
        // Tells why the app or the model process ended last time, e.g. because memory ran out.
        runCatching {
            am.getHistoricalProcessExitReasons(packageName, 0, 4).forEach {
                Protokoll.schreib("FRUEHERES ENDE ${it.processName} Grund ${it.reason} Status ${it.status} ${it.description}")
            }
        }
    }
}
