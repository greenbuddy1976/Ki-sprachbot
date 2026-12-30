package de.plauderki

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Notes times and errors, never what was said. Each process writes its own file. */
object Protokoll {
    private var datei: File? = null

    fun start(context: Context, name: String) {
        datei = File(context.filesDir, "protokoll-$name.txt")
    }

    @Synchronized
    fun schreib(text: String) {
        Log.i("PlauderKI", text)
        val d = datei ?: return
        runCatching {
            if (d.length() > 60_000) d.writeText(d.readText().takeLast(30_000))
            d.appendText(SimpleDateFormat("dd.MM. HH:mm:ss.SSS", Locale.GERMANY).format(Date()) + "  $text\n")
        }
    }

    fun alles(context: Context): String = listOf("app", "ki").joinToString("\n") { name ->
        "== $name ==\n" + runCatching { File(context.filesDir, "protokoll-$name.txt").readText().takeLast(12_000) }.getOrDefault("")
    }
}
