package com.example.voice

import android.util.Log
import com.example.core.ChatPersona
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveAudioConversationConfig
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(PublicPreviewAPI::class)
class GeminiLiveCallManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var liveSession: LiveSession? = null
    private var connectJob: Job? = null

    fun startCall(
        persona: ChatPersona,
        voiceName: String,
        onConnected: () -> Unit,
        onTranscript: (userText: String?, modelText: String?) -> Unit,
        onError: (String) -> Unit,
        onEnded: () -> Unit
    ) {
        stopCall()
        connectJob = scope.launch {
            try {
                val model = Firebase.ai.liveModel(
                    modelName = LIVE_MODEL_NAME,
                    generationConfig = liveGenerationConfig {
                        responseModality = ResponseModality.AUDIO
                        speechConfig = SpeechConfig(
                            voice = Voice(voiceName.uppercase(Locale.ROOT)),
                            languageCode = "de-DE"
                        )
                        inputAudioTranscription = AudioTranscriptionConfig()
                        outputAudioTranscription = AudioTranscriptionConfig()
                    },
                    systemInstruction = content {
                        text(
                            """
                            ${persona.systemPrompt}
                            Du befindest dich gerade in einem direkten Sprach-Telefonat auf Deutsch.
                            Antworte natürlich, locker, flüssig und eher kurz (wie in einem echten Gespräch), ohne Aufzählungszeichen oder Markdown.
                            """.trimIndent()
                        )
                    }
                )

                val session = model.connect()
                liveSession = session
                onConnected()

                val audioConfig = liveAudioConversationConfig {
                    enableInterruptions = true
                    transcriptHandler = { input, output ->
                        val userLine = input?.text?.takeIf { it.isNotBlank() }
                        val modelLine = output?.text?.takeIf { it.isNotBlank() }
                        if (userLine != null || modelLine != null) {
                            onTranscript(userLine, modelLine)
                        }
                    }
                    goAwayHandler = {
                        Log.w(TAG, "Gemini Live server requested goAway")
                        onEnded()
                    }
                }

                session.startAudioConversation(liveAudioConversationConfig = audioConfig)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini Live call failed", e)
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Echtzeit-Verbindung konnte nicht aufgebaut werden."
                onError(msg)
            } finally {
                closeSessionInternal()
            }
        }
    }

    fun stopCall() {
        connectJob?.cancel()
        connectJob = null
        scope.launch {
            closeSessionInternal()
        }
    }

    private suspend fun closeSessionInternal() {
        val session = liveSession
        liveSession = null
        if (session != null) {
            runCatching { session.stopAudioConversation() }
            runCatching { session.close() }
        }
    }

    fun release() {
        val session = liveSession
        liveSession = null
        connectJob?.cancel()
        connectJob = null
        if (session != null) {
            runCatching { session.stopAudioConversation() }
        }
        scope.cancel()
    }

    companion object {
        private const val TAG = "GeminiLiveCall"
        private const val LIVE_MODEL_NAME = "gemini-4-live"
    }
}
