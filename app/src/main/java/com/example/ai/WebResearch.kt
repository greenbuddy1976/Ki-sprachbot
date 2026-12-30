package com.example.ai

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Looks things up for the local model. None of the services needs an account or a key, and the web
 * search runs without an adult filter. Only the search words leave the device.
 */
class WebResearch(
    private val wikipedia: WikipediaResearchClient,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS)
        .build()
) {
    private val teenFilter = TeenFilter(client)
    private val teenClient = client.newBuilder().dns(teenFilter).build()

    /** With [forTeens] adult websites are left out. Empty if nothing was found or the services cannot be reached. */
    suspend fun research(query: String, forTeens: Boolean): List<ResearchSnippet> = withContext(Dispatchers.IO) {
        weatherPlace(query)?.let { place -> attempt { weather(place) } }
            ?: (if (isGeneralNews(query)) attempt { headlines() } else null)
            ?: attempt { searchWeb(query, forTeens) }
            ?: wikipedia.searchGerman(query, limit = 2)
    }

    private suspend fun attempt(block: suspend () -> List<ResearchSnippet>): List<ResearchSnippet>? =
        try {
            block().takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Lookup failed", e)
            null
        }

    private suspend fun searchWeb(query: String, forTeens: Boolean): List<ResearchSnippet> = coroutineScope {
        val url = "https://search.scaff.dev/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query.take(200))
            .addQueryParameter("num", "8")
            .addQueryParameter("lang", "de")
            .addQueryParameter("safe", "0")
            .build().toString()
        val results = JSONObject(get(url)).getJSONArray("results")
        val found = (0 until results.length()).map { results.getJSONObject(it) }
            .map { ResearchSnippet(it.optString("title"), it.optString("snippet"), it.getString("url")) }
            .filter { isRelevant(query, it) }
            .sortedByDescending { matches(query, it) }
        val hits = found
            .map { hit -> async { hit.takeIf { !forTeens || teenFilter.isAllowed(hit.url.toHttpUrl().host) } } }
            .awaitAll().filterNotNull().take(MAX_PAGES)
        val pageClient = if (forTeens) teenClient else client
        // A search hit has only one or two sentences, too little for an answer.
        hits.map { hit ->
            async {
                val page = runCatching { relevantText(query, get(hit.url, pageClient)) }.getOrDefault("")
                hit.copy(summary = "${hit.summary} $page".trim().take(MAX_PAGE_CHARS))
            }
        }.awaitAll().filter { it.summary.isNotBlank() }
    }

    private fun headlines(): List<ResearchSnippet> {
        val news = JSONObject(get("https://www.tagesschau.de/api2u/news/")).getJSONArray("news")
        return (0 until news.length()).map { news.getJSONObject(it) }
            .filter { it.optString("firstSentence").isNotBlank() }
            .take(6)
            .map {
                ResearchSnippet(
                    title = it.optString("title"),
                    summary = "${it.optString("date").take(10)}: ${it.optString("firstSentence")}",
                    url = it.optString("detailsweb")
                )
            }
    }

    private fun weather(place: String): List<ResearchSnippet> {
        val placeUrl = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", place)
            .addQueryParameter("count", "1")
            .addQueryParameter("language", "de")
            .build().toString()
        val found = JSONObject(get(placeUrl)).optJSONArray("results")?.optJSONObject(0) ?: return emptyList()
        val forecast = JSONObject(
            get(
                "https://api.open-meteo.com/v1/forecast?latitude=${found.getDouble("latitude")}" +
                    "&longitude=${found.getDouble("longitude")}&timezone=auto&forecast_days=4" +
                    "&current=temperature_2m,weather_code" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
            )
        )
        return listOf(ResearchSnippet("Wetter ${found.getString("name")}", describeWeather(forecast), "https://open-meteo.com"))
    }

    private fun get(url: String, client: OkHttpClient = this.client): String {
        val request = Request.Builder().url(url).header("User-Agent", "StimmKI-Android/1.0").build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty response")
            val type = body.contentType()
            if (type != null && type.subtype !in setOf("json", "html", "plain", "xhtml+xml")) {
                throw IOException("Not a text page: $type")
            }
            // Pages can be huge, so only the beginning is read.
            body.source().request(MAX_BYTES)
            body.source().buffer.let { it.readString(minOf(it.size, MAX_BYTES), type?.charset() ?: Charsets.UTF_8) }
        }
    }

    companion object {
        private const val TAG = "WebResearch"
        private const val MAX_PAGES = 3
        private const val MAX_PAGE_CHARS = 1300
        private const val MAX_BYTES = 1_500_000L

        private val weatherWords = Regex("wetter\\w*|temperatur\\w*|regen\\w*|schnee\\w*", RegexOption.IGNORE_CASE)
        private val fillerWords = Regex(
            "\\b(heute|morgen|übermorgen|aktuell\\w*|jetzt|gerade|wochenende|montag|dienstag|mittwoch|donnerstag|" +
                "freitag|samstag|sonntag|in|im|am|ort|für|der|die|das|wie|wird|ist|es|bei|uns|und|vorhersage|prognose|\\d+)\\b",
            RegexOption.IGNORE_CASE
        )

        /** The place of a weather question, or null for anything else. */
        fun weatherPlace(query: String): String? {
            if (!weatherWords.containsMatchIn(query)) return null
            return query.replace(weatherWords, " ").replace(fillerWords, " ")
                .replace(Regex("[^\\p{L} -]"), " ").replace(Regex("\\s+"), " ").trim(' ', '-')
                .takeIf { it.length > 2 && it.split(' ').size <= 3 }
        }

        fun isGeneralNews(query: String): Boolean {
            val rest = query.replace(fillerWords, " ")
                .replace(Regex("\\b(nachrichten|news|neuigkeiten|schlagzeilen|neueste\\w*|deutschland|welt)\\b", RegexOption.IGNORE_CASE), " ")
            return rest != query && rest.none { it.isLetter() } &&
                Regex("nachricht|news|neuigkeit|schlagzeil", RegexOption.IGNORE_CASE).containsMatchIn(query)
        }

        private fun keywords(query: String): List<String> =
            Regex("[\\p{L}\\p{N}]{3,}").findAll(query.lowercase()).map { it.value }
                .filterNot { fillerWords.matches(it) }.toList()

        /** The search sometimes mixes in pages that have nothing to do with the question. */
        fun isRelevant(query: String, hit: ResearchSnippet): Boolean {
            return keywords(query).isEmpty() || matches(query, hit) > 0
        }

        private fun matches(query: String, hit: ResearchSnippet): Int {
            val text = "${hit.title} ${hit.summary} ${hit.url}".lowercase()
            return keywords(query).count { it in text }
        }

        /** The passages of a web page that contain most words of the question. */
        fun relevantText(query: String, html: String): String {
            val text = html
                .replace(Regex("(?is)<(script|style|noscript|nav|footer|header|svg|form)\\b.*?</\\1>"), " ")
                .replace(Regex("(?i)</?(p|div|li|h[1-6]|br|tr|td|section|article)\\b[^>]*>"), "\n")
                .replace(Regex("(?s)<[^>]*>"), "")
            val words = keywords(query)
            val passages = text.lines()
                .map { decodeEntities(it).replace(Regex("\\s+"), " ").trim() }
                // Tables and leftover markup are of no use to the model.
                .filter { line -> line.length > 60 && line.count { it.isLetter() || it == ' ' } > line.length * 0.8 }
                .distinct()
                .filter { line -> words.any { it in line.lowercase() } }
            // The first passage usually is the summary of the page.
            val best = passages.drop(1).sortedByDescending { line -> words.count { it in line.lowercase() } }.take(3)
            return (passages.take(1) + best).joinToString(" ") { it.take(420) }
        }

        private fun decodeEntities(text: String): String =
            if ('&' !in text) text
            else androidx.core.text.HtmlCompat.fromHtml(text, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString()

        internal fun describeWeather(forecast: JSONObject): String {
            val current = forecast.getJSONObject("current")
            val daily = forecast.getJSONObject("daily")
            val names = listOf("Heute", "Morgen", "Übermorgen")
            val days = (0 until daily.getJSONArray("time").length()).joinToString(" ") { day ->
                fun value(key: String) = daily.getJSONArray(key).optDouble(day, 0.0).let(Math::round)
                val name = names.getOrNull(day) ?: "Am ${daily.getJSONArray("time").getString(day)}"
                "$name: ${sky(value("weather_code").toInt())}, ${value("temperature_2m_min")} bis " +
                    "${value("temperature_2m_max")} Grad, Regenwahrscheinlichkeit ${value("precipitation_probability_max")} Prozent."
            }
            return "Jetzt ${Math.round(current.getDouble("temperature_2m"))} Grad, ${sky(current.getInt("weather_code"))}. $days"
        }

        /** WMO weather codes. */
        private fun sky(code: Int): String = when (code) {
            0 -> "klar"
            1, 2 -> "teils bewölkt"
            3 -> "bedeckt"
            45, 48 -> "Nebel"
            in 51..67, in 80..82 -> "Regen"
            in 71..77, 85, 86 -> "Schnee"
            in 95..99 -> "Gewitter"
            else -> "wechselhaft"
        }
    }
}
