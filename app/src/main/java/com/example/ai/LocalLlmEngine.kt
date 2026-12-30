package com.example.ai

import android.content.Context
import android.util.Log
import com.example.core.ChatPersona
import com.example.data.local.ChatMessageEntity
import com.example.data.local.LocalModelEntity
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class LocalLlmEngine(private val context: Context) {
    private val mutex = Mutex()
    private var llmInference: LlmInference? = null
    private var loadedModelPath: String? = null

    private val _loadedModelId = MutableStateFlow<Long?>(null)
    val loadedModelId: StateFlow<Long?> = _loadedModelId.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    suspend fun generateLocalReply(
        model: LocalModelEntity,
        persona: ChatPersona,
        history: List<ChatMessageEntity>,
        userPrompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = File(model.filePath)
            if (!file.exists()) {
                return@withContext Result.failure(
                    IllegalStateException("Modelldatei nicht gefunden. Bitte erneut importieren.")
                )
            }

            try {
                if (llmInference == null || loadedModelPath != model.filePath) {
                    _isLoading.value = true
                    releaseInternal()
                    val options = LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(model.filePath)
                        .setMaxTokens(1024)
                        .build()
                    llmInference = LlmInference.createFromOptions(context.applicationContext, options)
                    loadedModelPath = model.filePath
                    _loadedModelId.value = model.id
                    _isLoading.value = false
                }

                val prompt = buildLocalPrompt(persona, history, userPrompt)
                val response = llmInference?.generateResponse(prompt)?.trim().orEmpty()
                if (response.isBlank()) {
                    Result.failure(IllegalStateException("Lokales Modell hat keine Antwort erzeugt."))
                } else {
                    Result.success(response)
                }
            } catch (e: Exception) {
                _isLoading.value = false
                Log.e(TAG, "Local MediaPipe inference failed for ${model.displayName}", e)
                Result.failure(e)
            }
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        mutex.withLock {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        runCatching { llmInference?.close() }
        llmInference = null
        loadedModelPath = null
        _loadedModelId.value = null
    }

    private fun buildLocalPrompt(
        persona: ChatPersona,
        history: List<ChatMessageEntity>,
        userPrompt: String
    ): String {
        val recent = history.takeLast(6).joinToString("\n") { msg ->
            val label = if (msg.role == "user") "Nutzer" else "StimmKI"
            "$label: ${msg.content}"
        }
        return buildString {
            appendLine(persona.systemPrompt)
            appendLine("Falls du dir bei einem aktuellen Fakt nicht sicher bist, beginne mit [SUCHE_NOETIG].")
            appendLine()
            if (recent.isNotBlank()) {
                appendLine(recent)
            }
            appendLine("Nutzer: $userPrompt")
            append("StimmKI:")
        }
    }

    companion object {
        private const val TAG = "LocalLlmEngine"
    }
}
