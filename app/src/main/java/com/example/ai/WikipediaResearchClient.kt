package com.example.ai

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ResearchSnippet(
    val title: String,
    val summary: String,
    val url: String
)

class WikipediaResearchClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun searchGerman(query: String, limit: Int = 2): List<ResearchSnippet> =
        withContext(Dispatchers.IO) {
            val cleaned = query
                .replace(Regex("[^\\p{L}\\p{N}\\s-]"), " ")
                .trim()
                .take(120)
            if (cleaned.length < 3) return@withContext emptyList()

            try {
                val encoded = URLEncoder.encode(cleaned, "UTF-8")
                val searchUrl =
                    "https://de.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=$limit&format=json&utf8=1"
                val request = Request.Builder()
                    .url(searchUrl)
                    .header("User-Agent", "StimmKI-Android/1.0 (offline-first-voice-assistant)")
                    .build()

                val body = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext emptyList()
                    response.body?.string().orEmpty()
                }

                val searchArray = JSONObject(body)
                    .optJSONObject("query")
                    ?.optJSONArray("search")
                    ?: return@withContext emptyList()

                val results = mutableListOf<ResearchSnippet>()
                for (i in 0 until searchArray.length()) {
                    val item = searchArray.optJSONObject(i) ?: continue
                    val title = item.optString("title").trim()
                    if (title.isBlank()) continue
                    val summary = fetchSummary(title) ?: item.optString("snippet")
                        .replace(Regex("<[^>]+>"), "")
                        .replace("&quot;", "\"")
                        .replace("&amp;", "&")
                        .trim()
                    if (summary.isNotBlank()) {
                        val slug = URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
                        results.add(
                            ResearchSnippet(
                                title = title,
                                summary = summary.take(1000),
                                url = "https://de.wikipedia.org/wiki/$slug"
                            )
                        )
                    }
                }
                results
            } catch (e: Exception) {
                Log.w(TAG, "Wikipedia lookup failed", e)
                emptyList()
            }
        }

    private fun fetchSummary(title: String): String? {
        return try {
            val encodedTitle = URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
            val url = "https://de.wikipedia.org/api/rest_v1/page/summary/$encodedTitle"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "StimmKI-Android/1.0 (offline-first-voice-assistant)")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val json = JSONObject(response.body?.string().orEmpty())
                json.optString("extract").trim().takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val TAG = "WikiResearch"
    }
}
