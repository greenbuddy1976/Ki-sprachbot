package com.example.ai

import com.example.data.local.ChatMessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * AI Horde: free and without an account, for phones that are too weak for a model of their own.
 * Volunteers run the models. It is slow, and they could read along, so the user has to agree first.
 */
class VolunteerServer(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .callTimeout(80, TimeUnit.SECONDS)
        .build()
) {
    suspend fun reply(systemPrompt: String, history: List<ChatMessageEntity>, prompt: String): Result<HybridReply> =
        withContext(Dispatchers.IO) {
            var error = IOException("Gerade hat kein freiwilliger Rechner Zeit. Versuch es in ein paar Minuten nochmal.")
            try {
                for (model in pickModels(JSONArray(call(Request.Builder().url(STATUS_URL))))) {
                    currentCoroutineContext().ensureActive()
                    try {
                        val body = requestBody(model, systemPrompt, history, prompt).toRequestBody("application/json".toMediaType())
                        val answer = parseAnswer(JSONObject(call(Request.Builder().url(CHAT_URL).post(body))))
                        if (answer.isNotBlank()) {
                            return@withContext Result.success(HybridReply(answer, "server", model.substringAfterLast('/')))
                        }
                    } catch (e: java.io.InterruptedIOException) {
                        throw e // Waited long enough, do not start over with the next one.
                    } catch (_: IOException) {
                        // This volunteer just left, try the next one.
                    }
                }
            } catch (_: IOException) {
                error = IOException("Der Server antwortet nicht. Prüfe dein Internet oder versuch es später nochmal.")
            } catch (_: org.json.JSONException) {
                error = IOException("Der Server hat etwas Unverständliches geschickt. Versuch es nochmal.")
            }
            Result.failure(error)
        }

    private fun call(request: Request.Builder): String {
        request.header("Authorization", "Bearer $ANONYMOUS_KEY").header("Client-Agent", "StimmKI:1.0:unknown")
        return client.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body?.string() ?: throw IOException("Empty response")
        }
    }

    companion object {
        private const val STATUS_URL = "https://aihorde.net/api/v2/status/models?type=text"
        private const val CHAT_URL = "https://oai.aihorde.net/v1/chat/completions"
        /** The public key that AI Horde documents for use without an account. */
        private const val ANONYMOUS_KEY = "0000000000"

        // Best German first; the names are chosen by the volunteers.
        private val preferred = listOf("gemma-4", "gemma-3-(12|27)b", "mistral", "llama-3|L3-8B").map { Regex(it, RegexOption.IGNORE_CASE) }

        /** Up to three models that are online now, the good and quickly available ones first. */
        fun pickModels(status: JSONArray): List<String> =
            (0 until status.length()).map(status::getJSONObject)
                .filter { it.optDouble("count") >= 1 }
                .mapNotNull { model ->
                    val rank = preferred.indexOfFirst { it.containsMatchIn(model.getString("name")) }
                    if (rank < 0) null else Triple(model.getString("name"), rank, model.optDouble("eta", 0.0))
                }
                .sortedWith(compareBy({ it.second }, { it.third }))
                .map { it.first }
                .take(3)

        fun requestBody(model: String, systemPrompt: String, history: List<ChatMessageEntity>, prompt: String): String {
            val messages = JSONArray().put(message("system", systemPrompt))
            history.takeLast(6).forEach {
                messages.put(message(if (it.role == "user") "user" else "assistant", it.content.take(800)))
            }
            messages.put(message("user", prompt))
            return JSONObject().put("model", model).put("max_tokens", 300).put("messages", messages).toString()
        }

        private fun message(role: String, content: String) = JSONObject().put("role", role).put("content", content)

        fun parseAnswer(response: JSONObject): String =
            response.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
                .replace(Regex("(?s)<think>.*?(</think>|$)"), "").trim()
    }
}
