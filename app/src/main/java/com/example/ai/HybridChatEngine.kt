package com.example.ai

import com.example.core.ChatPersona
import com.example.core.NetworkMode
import com.example.data.local.ChatMessageEntity
import com.example.data.local.LocalModelEntity
import java.util.Locale

data class HybridReply(
    val text: String,
    val source: String, // "local", "web", "online", "wikipedia"
    val sourceDetail: String? = null
)

/**
 * With a local model everything is answered on the device. The model itself decides when it has to
 * look something up, and nothing is searched before the user has agreed. Gemini only answers when
 * there is no local model or the user chose the online mode, and only if Firebase is set up.
 */
class HybridChatEngine(
    private val localEngine: LocalLlmEngine,
    private val geminiEngine: GeminiResearchEngine,
    private val wikipediaClient: WikipediaResearchClient,
    private val webResearch: WebResearch,
    private val volunteerServer: VolunteerServer,
    private val isGeminiAvailable: () -> Boolean
) {
    suspend fun generateReply(
        prompt: String,
        history: List<ChatMessageEntity>,
        persona: ChatPersona,
        networkMode: NetworkMode,
        autoResearch: Boolean,
        isOnline: Boolean,
        activeModel: LocalModelEntity?,
        forceOnlineResearch: Boolean,
        isAdult: Boolean,
        useVolunteerServer: Boolean,
        askForResearch: suspend (query: String) -> Boolean,
        onStatus: (String) -> Unit,
        onStreamDelta: (String) -> Unit
    ): Result<HybridReply> {
        val useGemini = isAdult && isGeminiAvailable() && isOnline && networkMode != NetworkMode.OFFLINE_ONLY &&
            (activeModel == null || networkMode == NetworkMode.ONLINE)
        if (useGemini) {
            return askGemini(prompt, history, persona, autoResearch || forceOnlineResearch, onStatus, onStreamDelta)
        }
        if (activeModel == null && isAdult && useVolunteerServer) {
            if (!isOnline || networkMode == NetworkMode.OFFLINE_ONLY) {
                return Result.failure(IllegalStateException("Ohne eigenes Modell brauchst du Internet und den Modus „Hybrid“."))
            }
            onStatus("Wartet auf einen freien Server…")
            return volunteerServer.reply(persona.systemPrompt, history, prompt)
        }
        if (activeModel == null) {
            return Result.failure(
                IllegalStateException("Es ist noch kein Modell geladen. Lade im Tab „Modelle“ zuerst eines herunter.")
            )
        }

        onStatus("Denkt nach…")
        val started = System.nanoTime()
        var firstWords: Long? = null
        val onText = { text: String ->
            if (firstWords == null) firstWords = System.nanoTime()
            onStreamDelta(text)
        }
        // Tells the user, and whoever helps them, why an answer was fast or slow.
        fun modelDetail(): String {
            val seconds = ((firstWords ?: System.nanoTime()) - started) / 1e9
            val chip = if (localEngine.usesGpu) "Grafikchip" else "Hauptprozessor"
            return "${"%.1f".format(Locale.GERMAN, seconds)} s · $chip · ${activeModel.displayName}"
        }

        val maySearch = isOnline && networkMode != NetworkMode.OFFLINE_ONLY && (autoResearch || forceOnlineResearch)
        val checkFirst = maySearch && (forceOnlineResearch || ResearchDecision.isFactQuestion(prompt))
        var query = if (checkFirst) localEngine.researchQuery(activeModel, history, prompt) else null
        if (maySearch && !checkFirst) {
            // One pass is enough for chatting: the model answers at once or asks to search.
            val reply = localEngine.generateLocalReply(
                activeModel, persona, history, prompt, mayAskToSearch = true, onStreamDelta = onText
            ).getOrElse { return Result.failure(it) }
            query = ResearchDecision.parseAnswer(reply, prompt)
                ?: return Result.success(HybridReply(reply, "local", modelDetail()))
        }
        if (forceOnlineResearch && maySearch) {
            query = query ?: prompt // The user already agreed with the "Online suchen" button.
        } else if (query != null && !askForResearch(query)) {
            query = null
        }

        val snippets = if (query != null) {
            onStatus("Schaut im Internet nach…")
            webResearch.research(query, forTeens = !isAdult)
        } else {
            emptyList()
        }
        val question = when {
            snippets.isNotEmpty() -> ResearchDecision.promptWithResults(prompt, snippets)
            query != null -> "$prompt\n(Du hast im Internet nachgeschaut, aber nichts gefunden. Sag das kurz dazu.)"
            else -> prompt
        }

        onStatus("Antwortet…")
        return localEngine.generateLocalReply(
            activeModel, persona, history, question, precise = snippets.isNotEmpty(), onStreamDelta = onText
        ).map { text ->
            if (snippets.isEmpty()) {
                HybridReply(text, "local", if (query == null) modelDetail() else activeModel.displayName)
            } else {
                HybridReply(text, "web", snippets.map { hostOf(it.url) }.distinct().joinToString(", "))
            }
        }
    }

    private suspend fun askGemini(
        prompt: String,
        history: List<ChatMessageEntity>,
        persona: ChatPersona,
        useWiki: Boolean,
        onStatus: (String) -> Unit,
        onStreamDelta: (String) -> Unit
    ): Result<HybridReply> = try {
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
        val detail = if (snippets.isNotEmpty()) {
            "Gemini + Wikipedia (${snippets.joinToString(", ") { it.title }})"
        } else {
            "Gemini (Firebase AI Logic)"
        }
        Result.success(HybridReply(replyText, if (snippets.isNotEmpty()) "wikipedia" else "online", detail))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/').removePrefix("www.")
}
