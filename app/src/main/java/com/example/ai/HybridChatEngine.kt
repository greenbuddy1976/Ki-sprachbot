package com.example.ai

import com.example.core.ChatPersona
import com.example.core.NetworkMode
import com.example.data.local.ChatMessageEntity
import com.example.data.local.LocalModelEntity

data class HybridReply(
    val text: String,
    val source: String, // "local", "online", "wikipedia"
    val sourceDetail: String? = null
)

class HybridChatEngine(
    private val localEngine: LocalLlmEngine,
    private val geminiEngine: GeminiResearchEngine,
    private val wikipediaClient: WikipediaResearchClient
) {
    private val freshQuestionRegex = Regex(
        "\\b(aktuell|heute|gestern|morgen|news|nachrichten|wetter|preis|kurs|ergebnis|2025|2026|2027|neueste|aktuelle|release|wann erscheint|wer ist aktuell)\\b",
        RegexOption.IGNORE_CASE
    )
    private val uncertaintyRegex = Regex(
        "(\\[SUCHE_NOETIG]|ich bin mir nicht sicher|ich weiß es nicht|keine aktuellen informationen|dazu habe ich keine verlässlichen|mein wissensstand)",
        RegexOption.IGNORE_CASE
    )

    fun shouldAutoResearch(prompt: String): Boolean = freshQuestionRegex.containsMatchIn(prompt)

    suspend fun generateReply(
        prompt: String,
        history: List<ChatMessageEntity>,
        persona: ChatPersona,
        networkMode: NetworkMode,
        autoResearch: Boolean,
        isOnline: Boolean,
        activeModel: LocalModelEntity?,
        forceOnlineResearch: Boolean,
        onStatus: (String) -> Unit,
        onStreamDelta: (String) -> Unit
    ): Result<HybridReply> {
        // 1. Local only: strict offline mode, or the open style, which must not be handed over to
        // Gemini with its filters unless the user explicitly asks for online answers.
        val staysOpen = persona == ChatPersona.OPEN && activeModel != null &&
            networkMode != NetworkMode.ONLINE && !forceOnlineResearch
        if (networkMode == NetworkMode.OFFLINE_ONLY || staysOpen) {
            if (activeModel == null) {
                return Result.failure(
                    IllegalStateException(
                        "Du bist im Modus „Nur Offline“, aber es ist noch kein lokales Modell importiert. Importiere eine kompatible .task-/.bin-Datei im Tab „Modelle“ oder wechsle auf „Hybrid“."
                    )
                )
            }
            onStatus("Denkt lokal nach…")
            return localEngine.generateLocalReply(activeModel, persona, history, prompt, onStreamDelta).map { text ->
                HybridReply(
                    text = text.replace("[SUCHE_NOETIG]", "").trim(),
                    source = "local",
                    sourceDetail = activeModel.displayName
                )
            }
        }

        // 2. Hybrid mode: try local model first unless online research is requested/triggered
        val needsOnlineFirst = forceOnlineResearch ||
            (autoResearch && shouldAutoResearch(prompt)) ||
            networkMode == NetworkMode.ONLINE

        if (!needsOnlineFirst && activeModel != null) {
            onStatus("Denkt lokal nach…")
            val localResult = localEngine.generateLocalReply(activeModel, persona, history, prompt, onStreamDelta)
            if (localResult.isSuccess) {
                val localText = localResult.getOrThrow()
                val localUnsure = uncertaintyRegex.containsMatchIn(localText)
                if (!localUnsure || !autoResearch || !isOnline) {
                    return Result.success(
                        HybridReply(
                            text = localText.replace("[SUCHE_NOETIG]", "").trim(),
                            source = "local",
                            sourceDetail = activeModel.displayName
                        )
                    )
                }
            }
        }

        // 3. Online research step (Wikipedia context + Gemini via Firebase AI Logic)
        if (!isOnline) {
            return if (activeModel != null) {
                onStatus("Offline · Lokales Modell…")
                localEngine.generateLocalReply(activeModel, persona, history, prompt, onStreamDelta).map { text ->
                    HybridReply(
                        text = text.replace("[SUCHE_NOETIG]", "").trim(),
                        source = "local",
                        sourceDetail = "${activeModel.displayName} (Fallback offline)"
                    )
                }
            } else {
                Result.failure(
                    IllegalStateException(
                        "Keine Internetverbindung verfügbar. Verbinde dich kurz für die Online-Recherche oder importiere im Tab „Modelle“ ein lokales Modell."
                    )
                )
            }
        }

        return try {
            val useWiki = forceOnlineResearch || shouldAutoResearch(prompt) || autoResearch
            val snippets = if (useWiki) {
                onStatus("Recherchiert online…")
                wikipediaClient.searchGerman(prompt, limit = 2)
            } else {
                emptyList()
            }

            onStatus(if (snippets.isNotEmpty()) "Wertet Recherche aus…" else "Online · Gemini…")
            val replyText = geminiEngine.streamReply(
                persona = persona,
                history = history,
                userPrompt = prompt,
                researchSnippets = snippets,
                onDelta = onStreamDelta
            )

            val source = if (snippets.isNotEmpty()) "wikipedia" else "online"
            val detail = if (snippets.isNotEmpty()) {
                "Gemini + Wikipedia (${snippets.joinToString(", ") { it.title }})"
            } else {
                "Gemini (Firebase AI Logic)"
            }
            Result.success(HybridReply(text = replyText, source = source, sourceDetail = detail))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
