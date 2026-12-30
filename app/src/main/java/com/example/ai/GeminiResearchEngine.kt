package com.example.ai

import android.util.Log
import com.example.core.ChatPersona
import com.example.data.local.ChatMessageEntity
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiResearchEngine"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class GeminiResearchEngine {
    private val primaryCache = mutableMapOf<ChatPersona, GenerativeModel>()
    private val fallbackCache = mutableMapOf<ChatPersona, GenerativeModel>()

    private fun buildModel(
        modelName: String,
        level: ThinkingLevel,
        persona: ChatPersona
    ): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content {
                text(persona.systemPrompt)
            }
        )

    private fun primaryModel(persona: ChatPersona): GenerativeModel =
        primaryCache.getOrPut(persona) {
            // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL; LOW minimizes latency safely.
            buildModel("gemini-4-hydrogen", ThinkingLevel.LOW, persona)
        }

    private fun fallbackModel(persona: ChatPersona): GenerativeModel =
        fallbackCache.getOrPut(persona) {
            buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, persona)
        }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        persona: ChatPersona,
        block: suspend (GenerativeModel) -> T
    ): T {
        val primary = primaryModel(persona)
        val fallback = fallbackModel(persona)
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun streamReply(
        persona: ChatPersona,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        researchSnippets: List<ResearchSnippet>,
        onDelta: (String) -> Unit
    ): String {
        val geminiHistory: List<Content> = history
            .takeLast(12)
            .filter { it.content.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .map { msg ->
                val role = if (msg.role == "user") "user" else "model"
                content(role) { text(msg.content) }
            }

        val enrichedPrompt = if (researchSnippets.isNotEmpty()) {
            val contextBlock = researchSnippets.joinToString("\n\n") { snippet ->
                "Quelle: Wikipedia – ${snippet.title}\n${snippet.summary}"
            }
            """
            Nutze bei Bedarf diesen aktuellen Recherche-Kontext (auf Deutsch), ohne ihn wörtlich abzutippen:
            $contextBlock

            Frage des Nutzers:
            $userPrompt
            """.trimIndent()
        } else {
            userPrompt
        }

        return runWithFallback(persona) { model ->
            val chat = model.startChat(history = geminiHistory)
            val buffer = StringBuilder()
            chat.sendMessageStream(enrichedPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onDelta(buffer.toString())
                }
            }
            val finalText = buffer.toString().trim()
            if (finalText.isBlank()) {
                throw IllegalStateException("Das Modell hat eine leere Antwort zurückgegeben.")
            }
            finalText
        }
    }
}
