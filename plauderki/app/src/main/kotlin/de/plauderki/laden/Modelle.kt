package de.plauderki.laden

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One GGUF file on Hugging Face. */
data class Modell(val repo: String, val datei: String, val groesse: Long, val sha256: String?, val name: String = datei.removeSuffix(".gguf"), val text: String = "", val stand: String = "main") {
    /** Unique and safe as a file name. */
    val schluessel: String get() = "${repo.replace('/', '~')}~${datei.replace('/', '~')}"
}

data class Treffer(val repo: String, val downloads: Int)

object Modelle {
    fun ordner(context: Context) = File(context.filesDir, "modelle")

    fun datei(context: Context, m: Modell) = Datei(
        "https://huggingface.co/${m.repo}/resolve/${m.stand}/" + m.datei.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") },
        File(ordner(context), m.schluessel), m.groesse, m.sha256
    )

    /** Every finished model file, also ones the user picked freely. */
    fun vorhanden(context: Context): List<File> =
        ordner(context).listFiles { f -> f.name.endsWith(".gguf") }?.sortedBy { it.name } ?: emptyList()

    fun anzeigeName(datei: File): String =
        Empfehlungen.liste.firstOrNull { it.schluessel == datei.name }?.name ?: datei.name.substringAfterLast('~').removeSuffix(".gguf")

    fun loesche(datei: File) {
        datei.delete()
        File(datei.path + ".gedaechtnis").delete()
    }

    /** Searches Hugging Face, or takes a pasted link apart. */
    fun suche(eingabe: String): List<Treffer> {
        val text = eingabe.trim()
        Regex("""(?:huggingface\.co/|hf\.co/)([\w.\-]+/[\w.\-]+)""").find(text)?.let { return listOf(Treffer(it.groupValues[1], 0)) }
        val a = JSONArray(hole("https://huggingface.co/api/models?filter=gguf&sort=downloads&limit=60&search=" + URLEncoder.encode(text, "UTF-8")))
        return List(a.length()) { a.getJSONObject(it) }.map { Treffer(it.getString("id"), it.optInt("downloads")) }
    }

    fun dateien(repo: String): List<Modell> = leseDateien(repo, hole("https://huggingface.co/api/models/$repo?blobs=true"))

    /** Leaves out what cannot chat: parts of split files, image parts and draft models. */
    fun leseDateien(repo: String, json: String): List<Modell> {
        val o = JSONObject(json)
        val s = o.getJSONArray("siblings")
        return List(s.length()) { s.getJSONObject(it) }.filter {
            val n = it.getString("rfilename").lowercase()
            n.endsWith(".gguf") && "mmproj" !in n && "mtp-" !in n && "imatrix" !in n && "lora" !in n && "adapter" !in n && !Regex("""-\d{5}-of-\d{5}""").containsMatchIn(n)
        }.map {
            Modell(repo, it.getString("rfilename"), it.optLong("size"), it.optJSONObject("lfs")?.optString("sha256")?.takeIf { h -> h.length == 64 }, stand = o.optString("sha", "main"))
        }.filter { it.groesse > 50_000_000 }.sortedBy { it.groesse }
    }

    private fun hole(url: String): String {
        val v = URL(url).openConnection() as HttpURLConnection
        try {
            v.connectTimeout = 15_000
            v.readTimeout = 20_000
            when (v.responseCode) {
                200 -> return v.inputStream.bufferedReader().readText()
                401, 403, 404 -> throw IOException("Dieses Modell gibt es nicht oder es ist gesperrt.")
                else -> throw IOException("Hugging Face antwortet gerade nicht (${v.responseCode}).")
            }
        } finally {
            v.disconnect()
        }
    }
}
