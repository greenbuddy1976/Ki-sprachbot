package de.plauderki.gespraech

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Zeile(val ich: Boolean, val text: String)

/** Settings and the conversation, kept on the device only. */
class Speicher(context: Context) {
    private val p = context.getSharedPreferences("plauderki", Context.MODE_PRIVATE)
    private val datei = File(context.filesDir, "gespraech.json")

    var modell: String? get() = p.getString("modell", null); set(v) = p.edit().putString("modell", v).apply()
    /** The last model that started. */
    var bewaehrt: String? get() = p.getString("bewaehrt", null); set(v) = p.edit().putString("bewaehrt", v).apply()
    var rolle: String get() = p.getString("rolle", Rollen.liste[0].name)!!; set(v) = p.edit().putString("rolle", v).apply()
    var eigeneRolle: String get() = p.getString("eigen", "")!!; set(v) = p.edit().putString("eigen", v).apply()
    var sprecher: Int get() = p.getInt("sprecher", 0); set(v) = p.edit().putInt("sprecher", v).apply()
    var tempo: Float get() = p.getFloat("tempo", 1f); set(v) = p.edit().putFloat("tempo", v).apply()
    var weiterhoeren: Boolean get() = p.getBoolean("weiter", true); set(v) = p.edit().putBoolean("weiter", v).apply()
    /** What the oldest, no longer remembered part was about. */
    var bisher: String get() = p.getString("bisher", "")!!; set(v) = p.edit().putString("bisher", v).apply()
    /** The model sees the conversation from this line on. */
    var ab: Int get() = p.getInt("ab", 0); set(v) = p.edit().putInt("ab", v).apply()

    fun rollenText(): String =
        if (rolle == Rollen.EIGENE && eigeneRolle.isNotBlank()) eigeneRolle
        else (Rollen.liste.firstOrNull { it.name == rolle } ?: Rollen.liste[0]).text

    fun lies(): List<Zeile> = runCatching {
        val a = JSONArray(datei.readText())
        List(a.length()) { a.getJSONObject(it).let { o -> Zeile(o.getBoolean("ich"), o.getString("text")) } }
    }.getOrDefault(emptyList())

    fun schreib(z: List<Zeile>) {
        val a = JSONArray()
        z.forEach { a.put(JSONObject().put("ich", it.ich).put("text", it.text)) }
        val neu = File(datei.path + ".neu")
        neu.writeText(a.toString())
        neu.renameTo(datei)
    }
}

/** The JSON list of messages the model gets. */
fun nachrichten(anweisung: String, zeilen: List<Zeile>): String {
    val a = JSONArray()
    a.put(JSONObject().put("rolle", "system").put("text", anweisung))
    // Chat templates insist on user and model taking turns, beginning with the user.
    var zuletzt: JSONObject? = null
    for (z in zeilen) {
        val r = if (z.ich) "user" else "assistant"
        if (zuletzt == null && !z.ich) continue
        if (zuletzt?.getString("rolle") == r) zuletzt.put("text", zuletzt.getString("text") + "\n" + z.text)
        else zuletzt = JSONObject().put("rolle", r).put("text", z.text).also(a::put)
    }
    return a.toString()
}

/** First line to keep, so that about [zeichen] characters remain and the user speaks first. */
fun kuerzeAb(zeilen: List<Zeile>, ab: Int, zeichen: Int): Int {
    var summe = 0
    var i = zeilen.size
    while (i > ab && summe + zeilen[i - 1].text.length <= zeichen) summe += zeilen[--i].text.length
    while (i < zeilen.size && !zeilen[i].ich) i++
    return i
}
