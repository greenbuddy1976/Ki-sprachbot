package com.example.ai

import android.content.Context
import android.util.Log
import com.example.core.ChatPersona
import com.example.data.local.ChatMessageEntity
import com.example.data.local.LocalModelEntity
import com.google.ai.edge.litertlm.Backend
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Uses LiteRT-LM for .litertlm files and MediaPipe for the older .task and .bin files. */
class LocalLlmEngine(private val context: Context) {
    private val mutex = Mutex()
    private var llmInference: LlmInference? = null
    private var liteRtLm: LiteRtLmChat? = null
    private var loadedModelPath: String? = null
    private val gpuPrefs = context.applicationContext.getSharedPreferences("llm_gpu", Context.MODE_PRIVATE)

    private val _loadedModelId = MutableStateFlow<Long?>(null)
    val loadedModelId: StateFlow<Long?> = _loadedModelId.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    /** The words the model wants to search for, or null if it can answer without the internet. */
    suspend fun researchQuery(
        model: LocalModelEntity,
        history: List<ChatMessageEntity>,
        userPrompt: String
    ): String? = generate(
        model = model,
        systemPrompt = ResearchDecision.systemPrompt(),
        history = emptyList(),
        userPrompt = ResearchDecision.question(history, userPrompt),
        precise = true,
        onStreamDelta = {}
    ).getOrNull()?.let(ResearchDecision::parse)

    suspend fun generateLocalReply(
        model: LocalModelEntity,
        persona: ChatPersona,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        precise: Boolean = false,
        onStreamDelta: (String) -> Unit = {}
    ): Result<String> = generate(model, persona.systemPrompt, history, userPrompt, precise, onStreamDelta)

    private suspend fun generate(
        model: LocalModelEntity,
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        precise: Boolean,
        onStreamDelta: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!File(model.filePath).exists()) {
                return@withContext Result.failure(
                    IllegalStateException("Modelldatei nicht gefunden. Bitte erneut importieren.")
                )
            }

            try {
                if (loadedModelPath != model.filePath) releaseInternal()
                val response = if (model.filePath.endsWith(".litertlm", ignoreCase = true)) {
                    replyWithLiteRtLm(model, systemPrompt, history, userPrompt, precise, onStreamDelta)
                } else {
                    replyWithMediaPipe(model, systemPrompt, history, userPrompt)
                }
                if (response.isBlank()) {
                    Result.failure(IllegalStateException("Lokales Modell hat keine Antwort erzeugt."))
                } else {
                    Result.success(response)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) { // Also a missing native library, e.g. on 32-bit devices.
                Log.e(TAG, "Local inference failed for ${model.displayName}", e)
                releaseInternal()
                Result.failure(
                    IllegalStateException(
                        "„${model.displayName}“ läuft auf diesem Gerät nicht. Probiere ein kleineres Modell.", e
                    )
                )
            } finally {
                _isLoading.value = false
            }
        }
    }

    private suspend fun replyWithLiteRtLm(
        model: LocalModelEntity,
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        precise: Boolean,
        onStreamDelta: (String) -> Unit
    ): String {
        suspend fun answer(chat: LiteRtLmChat) = chat.reply(
            systemPrompt = systemPrompt,
            history = history.takeLast(HISTORY_MESSAGES).dropWhile { it.role != "user" },
            userPrompt = userPrompt,
            precise = precise,
            onText = onStreamDelta
        )
        liteRtLm?.let { return answer(it) }

        // GPU drivers may crash the whole app. The mark is written before the first GPU answer and
        // only changed after it, so after a crash the model runs on the slower but safe CPU.
        val key = File(model.filePath).name
        if (gpuPrefs.getString(key, null) in setOf(null, GPU_OK)) {
            gpuPrefs.edit().putString(key, GPU_TRYING).commit()
            try {
                val text = answer(load(model, Backend.GPU()))
                gpuPrefs.edit().putString(key, GPU_OK).commit()
                return text
            } catch (e: CancellationException) {
                gpuPrefs.edit().remove(key).commit()
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "GPU does not work for ${model.displayName}, using the CPU", e)
                releaseInternal()
            }
        }
        return answer(load(model, Backend.CPU()))
    }

    private fun load(model: LocalModelEntity, backend: Backend): LiteRtLmChat {
        _isLoading.value = true
        return LiteRtLmChat(model.filePath, context.cacheDir.path, backend).also {
            liteRtLm = it
            markLoaded(model)
        }
    }

    private fun replyWithMediaPipe(
        model: LocalModelEntity,
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String
    ): String {
        val engine = llmInference ?: run {
            _isLoading.value = true
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(model.filePath)
                .setMaxTokens(1024)
                .build()
            LlmInference.createFromOptions(context.applicationContext, options).also {
                llmInference = it
                markLoaded(model)
            }
        }
        return engine.generateResponse(buildLocalPrompt(systemPrompt, history, userPrompt))?.trim().orEmpty()
    }

    private fun markLoaded(model: LocalModelEntity) {
        loadedModelPath = model.filePath
        _loadedModelId.value = model.id
        _isLoading.value = false
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        mutex.withLock {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        runCatching { llmInference?.close() }
        runCatching { liteRtLm?.close() }
        llmInference = null
        liteRtLm = null
        loadedModelPath = null
        _loadedModelId.value = null
    }

    private fun buildLocalPrompt(
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String
    ): String {
        val recent = history.takeLast(HISTORY_MESSAGES).joinToString("\n") { msg ->
            val label = if (msg.role == "user") "Nutzer" else "StimmKI"
            "$label: ${msg.content}"
        }
        return buildString {
            appendLine(systemPrompt)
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
        private const val HISTORY_MESSAGES = 6
        private const val GPU_TRYING = "trying"
        private const val GPU_OK = "ok"
    }
}
