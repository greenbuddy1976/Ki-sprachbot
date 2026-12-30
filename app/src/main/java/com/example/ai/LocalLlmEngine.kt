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

    /** The CPU is several times slower; shown to the user to explain slow answers. */
    @Volatile
    var usesGpu = false
        private set
    private val gpuPrefs = context.applicationContext.getSharedPreferences("llm_gpu_tries", Context.MODE_PRIVATE)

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
        onText = { true }
    ).getOrNull()?.let(ResearchDecision::parse)

    /**
     * With [mayAskToSearch] the answer can also be one line that [ResearchDecision.parseAnswer]
     * understands; that line is not passed to [onStreamDelta].
     */
    suspend fun generateLocalReply(
        model: LocalModelEntity,
        persona: ChatPersona,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        precise: Boolean = false,
        mayAskToSearch: Boolean = false,
        onStreamDelta: (String) -> Unit = {}
    ): Result<String> = generate(
        model, ResearchDecision.chatPrompt(persona, mayAskToSearch), history, userPrompt, precise
    ) { text ->
        if (mayAskToSearch && ResearchDecision.mayBecomeSearch(text)) {
            '\n' !in text.trimStart()
        } else {
            onStreamDelta(text)
            true
        }
    }

    /** Loads the model before the first question, so that nobody has to wait for it then. */
    suspend fun warmUp(model: LocalModelEntity) {
        if (loadedModelPath == model.filePath || !model.filePath.endsWith(".litertlm", ignoreCase = true)) return
        // Loading can fail so badly that Android ends the app. Then the next start must not load again
        // by itself, or the app could never be opened.
        if (gpuPrefs.getBoolean(WARMING_UP, false)) return
        gpuPrefs.edit().putBoolean(WARMING_UP, true).commit()
        try {
            generate(model, "Antworte nur mit: Ja", emptyList(), "Bereit?", precise = true) { false }
        } finally {
            gpuPrefs.edit().remove(WARMING_UP).commit()
        }
    }

    private suspend fun generate(
        model: LocalModelEntity,
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        precise: Boolean,
        onText: (String) -> Boolean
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
                    replyWithLiteRtLm(model, systemPrompt, history, userPrompt, precise, onText)
                } else {
                    replyWithMediaPipe(model, systemPrompt, history, userPrompt)
                }
                if (response.isBlank()) {
                    Result.failure(IllegalStateException("Lokales Modell hat keine Antwort erzeugt."))
                } else {
                    if (gpuPrefs.contains(WARMING_UP)) gpuPrefs.edit().remove(WARMING_UP).apply()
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
        onText: (String) -> Boolean
    ): String {
        suspend fun answer(chat: LiteRtLmChat) = chat.reply(
            systemPrompt = systemPrompt,
            history = history,
            userPrompt = userPrompt,
            precise = precise,
            onText = onText
        )
        liteRtLm?.let { return answer(it) }

        // GPU drivers may crash the whole app. The count goes up before the first GPU answer and is
        // cleared after it, so after two crashes the model runs on the slower but safe CPU. One
        // unfinished try is forgiven, because the app may simply have been closed while loading.
        val key = File(model.filePath).name
        val tries = gpuPrefs.getInt(key, 0)
        if (tries < MAX_GPU_TRIES) {
            gpuPrefs.edit().putInt(key, tries + 1).commit()
            try {
                val text = answer(load(model, Backend.GPU()))
                gpuPrefs.edit().remove(key).commit()
                usesGpu = true
                return text
            } catch (e: CancellationException) {
                gpuPrefs.edit().putInt(key, tries).commit()
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "GPU does not work for ${model.displayName}, using the CPU", e)
                releaseInternal()
            }
        }
        usesGpu = false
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
        private const val WARMING_UP = "warming_up"
        private const val MAX_GPU_TRIES = 2
    }
}
