package com.example.ai

import com.example.data.local.ChatMessageEntity
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig

/** Runs .litertlm models, including Gemma 4 and Qwen, with LiteRT-LM. */
class LiteRtLmChat(modelPath: String, cacheDir: String?, backend: Backend) : AutoCloseable {
    private val engine = Engine(
        EngineConfig(
            modelPath = modelPath,
            backend = backend,
            maxNumTokens = MAX_TOKENS,
            cacheDir = cacheDir
        )
    )

    init {
        try {
            engine.initialize()
        } catch (e: Throwable) {
            runCatching { engine.close() }
            throw e
        }
    }

    /** [onText] receives the whole answer so far. */
    suspend fun reply(
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        precise: Boolean,
        onText: (String) -> Unit
    ): String {
        val config = ConversationConfig(
            systemInstruction = Contents.of(systemPrompt),
            initialMessages = history.map {
                val text = it.content.take(MAX_HISTORY_CHARS)
                if (it.role == "user") Message.user(text) else Message.model(text)
            },
            // For facts always take the most likely word; otherwise keep the lively model defaults.
            samplerConfig = if (precise) SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0) else null
        )
        val answer = StringBuilder()
        engine.createConversation(config).use { conversation ->
            conversation.sendMessageStream(userPrompt).collect { part ->
                answer.append(part.toString())
                onText(answer.toString())
            }
        }
        return answer.toString().trim()
    }

    override fun close() = engine.close()

    companion object {
        private const val MAX_TOKENS = 4096
        private const val MAX_HISTORY_CHARS = 1200
    }
}
