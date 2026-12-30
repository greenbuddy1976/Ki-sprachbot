package com.example.ai

import com.example.data.local.ChatMessageEntity
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.flow.firstOrNull

/** Runs .litertlm models, including Gemma 4 and Qwen, with LiteRT-LM. */
class LiteRtLmChat(modelPath: String, cacheDir: String?, backend: Backend) : AutoCloseable {
    /** A chat the model still remembers, so that it only has to read the newest message. */
    private class OpenChat(val systemPrompt: String, val messages: List<String>, val conversation: Conversation)

    private var openChat: OpenChat? = null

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

    /**
     * [onText] receives the whole answer so far and returns false to end it there. [history] is the
     * whole chat; the model only reads the last messages of it.
     */
    suspend fun reply(
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        precise: Boolean,
        onText: (String) -> Boolean
    ): String {
        val before = history.map { it.content }
        val remembered = openChat?.takeIf {
            !precise && it.systemPrompt == systemPrompt && it.messages == before &&
                it.conversation.getTokenCount() < REMEMBER_TOKENS
        }
        if (remembered == null) closeOpenChat()
        openChat = null
        val conversation = remembered?.conversation
            ?: engine.createConversation(config(systemPrompt, history, precise))

        var keep = false
        try {
            val answer = StringBuilder()
            val stopped = conversation.sendMessageStream(userPrompt).firstOrNull { part ->
                answer.append(part.toString())
                !onText(answer.toString())
            } != null
            val text = answer.toString().trim()
            keep = !precise && !stopped
            if (keep) openChat = OpenChat(systemPrompt, before + userPrompt + text, conversation)
            if (stopped) conversation.cancelProcess()
            return text
        } catch (e: Throwable) {
            runCatching { conversation.cancelProcess() }
            throw e
        } finally {
            if (!keep) runCatching { conversation.close() }
        }
    }

    private fun config(systemPrompt: String, history: List<ChatMessageEntity>, precise: Boolean) = ConversationConfig(
        systemInstruction = Contents.of(systemPrompt),
        initialMessages = history.takeLast(HISTORY_MESSAGES).dropWhile { it.role != "user" }.map {
            val text = it.content.take(MAX_HISTORY_CHARS)
            if (it.role == "user") Message.user(text) else Message.model(text)
        },
        // For facts always take the most likely word; otherwise keep the lively model defaults.
        samplerConfig = if (precise) SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0) else null
    )

    private fun closeOpenChat() {
        runCatching { openChat?.conversation?.close() }
        openChat = null
    }

    override fun close() {
        closeOpenChat()
        engine.close()
    }

    companion object {
        private const val MAX_TOKENS = 4096
        private const val REMEMBER_TOKENS = 2500
        private const val HISTORY_MESSAGES = 6
        private const val MAX_HISTORY_CHARS = 1200
    }
}
