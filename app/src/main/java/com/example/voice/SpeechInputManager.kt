package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

private const val TAG = "SpeechInputManager"

data class SpeechInputState(
    val isListening: Boolean = false,
    val partialText: String = "",
    val rmsLevel: Float = 0f,
    /** Recording is over and Whisper is working; [isListening] stays true meanwhile. */
    val isTranscribing: Boolean = false,
    val errorMessage: String? = null
)

class SpeechInputManager(
    private val context: Context,
    private val modelStore: OfflineModelStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val whisper = WhisperSpeechRecognizer()
    private var whisperJob: Job? = null

    @Volatile
    private var finishRequested = false

    /** Whisper model to use when it is installed; null uses the Android recognizer. */
    var whisperModelId: String? = null
        set(value) {
            if (field != value) whisper.unload()
            field = value
        }

    private var recognizer: SpeechRecognizer? = null

    private val _state = MutableStateFlow(SpeechInputState())
    val state: StateFlow<SpeechInputState> = _state.asStateFlow()

    private var onFinalResult: ((String) -> Unit)? = null

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    /** [onNothingHeard] is only reported by Whisper. */
    fun startListening(onNothingHeard: (() -> Unit)? = null, onResult: (String) -> Unit) {
        val whisperModel = OfflineSpeechCatalog.whisper(whisperModelId)?.takeIf(modelStore::isInstalled)
        if (whisperModel != null) {
            startWhisper(whisperModel, onNothingHeard, onResult)
            return
        }

        if (!isAvailable()) {
            _state.value = SpeechInputState(
                isListening = false,
                errorMessage = "Spracherkennung ist auf diesem Gerät nicht verfügbar."
            )
            return
        }

        stopListening()
        onFinalResult = onResult

        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.value = SpeechInputState(isListening = true, partialText = "")
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                _state.value = _state.value.copy(rmsLevel = normalized)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                _state.value = _state.value.copy(isListening = false, rmsLevel = 0f)
            }

            override fun onError(error: Int) {
                val msg = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Mikrofon-Aufnahmefehler."
                    SpeechRecognizer.ERROR_NO_MATCH -> "Ich habe nichts verstanden. Versuch es nochmal."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Keine Sprache erkannt."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mikrofon-Berechtigung fehlt."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Spracherkennung ist gerade beschäftigt."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Spracherkennung benötigt ggf. ein Offline-Sprachpaket oder kurz Internet."
                    else -> null
                }
                val nothingHeard = error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if (nothingHeard && onNothingHeard != null) {
                    // In a hands-free call silence is normal, so simply listen again.
                    _state.value = SpeechInputState()
                    onNothingHeard()
                } else {
                    _state.value = SpeechInputState(isListening = false, errorMessage = msg)
                }
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val spoken = matches?.firstOrNull()?.trim().orEmpty()
                _state.value = SpeechInputState(isListening = false, partialText = "")
                if (spoken.isNotBlank()) {
                    onFinalResult?.invoke(spoken)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                _state.value = _state.value.copy(partialText = partial)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.GERMAN.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "de-DE")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Prefer on-device recognition when supported for offline voice chat.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

        try {
            sr.startListening(intent)
            _state.value = SpeechInputState(isListening = true)
        } catch (e: Exception) {
            _state.value = SpeechInputState(
                isListening = false,
                errorMessage = e.localizedMessage ?: "Spracherkennung konnte nicht gestartet werden."
            )
        }
    }

    private fun startWhisper(
        model: WhisperModel,
        onNothingHeard: (() -> Unit)?,
        onResult: (String) -> Unit
    ) {
        stopListening()
        finishRequested = false
        _state.value = SpeechInputState(isListening = true)
        whisperJob = scope.launch {
            try {
                val text = whisper.listen(
                    model = model,
                    modelDir = modelStore.whisperDir(model),
                    isFinishRequested = { finishRequested },
                    onLevel = { level ->
                        if (isActive) _state.update { it.copy(rmsLevel = level) }
                    },
                    onTranscribing = {
                        _state.value = SpeechInputState(
                            isListening = true,
                            isTranscribing = true,
                            partialText = "Einen Moment, ich schreibe mit …"
                        )
                    }
                )
                if (text != null) {
                    _state.value = SpeechInputState()
                    onResult(text)
                } else if (onNothingHeard != null) {
                    _state.value = SpeechInputState()
                    onNothingHeard()
                } else {
                    _state.value = SpeechInputState(
                        errorMessage = "Ich habe nichts verstanden. Versuch es nochmal."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Whisper recognition failed", e)
                _state.value = SpeechInputState(
                    errorMessage = "Die Offline-Spracherkennung hat nicht funktioniert. " +
                        "Prüfe die Mikrofon-Berechtigung oder wähle im Reiter „Stimmen“ die Android-Erkennung."
                )
            }
        }
    }

    /** The user is done talking: Whisper transcribes what it has, Android's recognizer just stops. */
    fun finishListening() {
        if (whisperJob?.isActive == true && !_state.value.isTranscribing) {
            finishRequested = true
        } else {
            stopListening()
        }
    }

    /** Frees the Whisper model, e.g. before its files are deleted. */
    fun unloadWhisper() {
        stopListening()
        whisper.unload()
    }

    fun stopListening() {
        whisperJob?.cancel()
        whisperJob = null
        runCatching { recognizer?.stopListening() }
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
        _state.value = _state.value.copy(
            isListening = false,
            isTranscribing = false,
            rmsLevel = 0f,
            partialText = ""
        )
    }

    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    fun release() {
        stopListening()
        onFinalResult = null
        scope.cancel()
        whisper.release()
    }
}
