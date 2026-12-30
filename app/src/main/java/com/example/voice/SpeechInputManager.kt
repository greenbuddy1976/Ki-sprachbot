package com.example.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "SpeechInputManager"

data class SpeechInputState(
    val isListening: Boolean = false,
    val partialText: String = "",
    val rmsLevel: Float = 0f,
    /** Recording is over and Whisper is working; [isListening] stays true meanwhile. */
    val isTranscribing: Boolean = false,
    /** The recognizer is not ready yet, so words spoken now would be lost. */
    val isStarting: Boolean = false,
    val errorMessage: String? = null,
    /** The recognizer of the phone does not work, so the app offers its own. */
    val offerOwnRecognition: Boolean = false
)

class SpeechInputManager(
    private val context: Context,
    private val modelStore: OfflineModelStore,
    /** Whether speech may go to the recognizer's server when the phone cannot do it offline. */
    private val allowOnline: () -> Boolean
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
    private var watchdog: Job? = null
    private var finishAndroid: (() -> Unit)? = null

    /** Tried first the next time, so a failed attempt costs time only once. */
    private var workingAttempt: Attempt? = null

    private val _state = MutableStateFlow(SpeechInputState())
    val state: StateFlow<SpeechInputState> = _state.asStateFlow()

    private var onFinalResult: ((String) -> Unit)? = null

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    /** Without [onNothingHeard], silence is reported as an error message. */
    fun startListening(onNothingHeard: (() -> Unit)? = null, onResult: (String) -> Unit) {
        val whisperModel = OfflineSpeechCatalog.whisper(whisperModelId)?.takeIf(modelStore::isInstalled)
        if (whisperModel != null) {
            startWhisper(whisperModel, onNothingHeard, onResult)
            return
        }

        if (!isAvailable()) {
            _state.value = SpeechInputState(
                isListening = false,
                errorMessage = "Dein Handy hat keine eigene Spracherkennung.",
                offerOwnRecognition = true
            )
            return
        }

        stopListening()
        onFinalResult = onResult
        val attempts = androidAttempts()
        startAndroid(attempts, attempts.indexOf(workingAttempt).coerceAtLeast(0), onNothingHeard)
    }

    /** One way to reach a recognizer of the phone; a null [service] is the one chosen in Android's settings. */
    private data class Attempt(val service: ComponentName?, val preferOffline: Boolean)

    /** Phones often lack the German offline package or have a preset recognizer that never answers. */
    private fun androidAttempts(): List<Attempt> {
        val google = context.packageManager
            .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .mapNotNull { it.serviceInfo }
            .filter { it.packageName.startsWith("com.google.android.") }
            .map { ComponentName(it.packageName, it.name) }
        val services = listOf<ComponentName?>(null) + google
        val offline = services.map { Attempt(it, preferOffline = true) }
        return if (allowOnline()) offline + services.map { Attempt(it, preferOffline = false) } else offline
    }

    private fun startAndroid(attempts: List<Attempt>, index: Int, onNothingHeard: (() -> Unit)?) {
        val attempt = attempts[index]
        val sr = SpeechRecognizer.createSpeechRecognizer(context, attempt.service)
        recognizer = sr
        var isReady = false

        fun fail(error: Int) {
            Log.w(TAG, "Android recognizer failed with $error: $attempt")
            closeRecognizer()
            if (index < attempts.lastIndex) {
                startAndroid(attempts, index + 1, onNothingHeard)
            } else {
                workingAttempt = null
                _state.value = SpeechInputState(errorMessage = errorText(error), offerOwnRecognition = true)
            }
        }

        fun finish(text: String) {
            closeRecognizer()
            if (text.isNotBlank()) {
                _state.value = SpeechInputState()
                onFinalResult?.invoke(text)
            } else if (onNothingHeard != null) {
                // In a hands-free call silence is normal, so simply listen again.
                _state.value = SpeechInputState()
                onNothingHeard()
            } else {
                _state.value = SpeechInputState(errorMessage = "Ich habe nichts gehört. Tippe noch einmal und sprich dann.")
            }
        }

        finishAndroid = { finish(_state.value.partialText.trim()) }
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (recognizer !== sr) return
                isReady = true
                watchdog?.cancel()
                workingAttempt = attempt
                _state.value = SpeechInputState(isListening = true)
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                if (recognizer !== sr) return
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                _state.update { it.copy(rmsLevel = normalized) }
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (recognizer === sr) awaitAndroidResult()
            }

            override fun onError(error: Int) {
                if (recognizer !== sr) return
                val nothingHeard = error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                val partial = _state.value.partialText.trim()
                if (isReady && (nothingHeard || partial.isNotEmpty())) finish(partial) else fail(error)
            }

            override fun onResults(results: Bundle?) {
                if (recognizer === sr) finish(firstResult(results).ifEmpty { _state.value.partialText.trim() })
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = firstResult(partialResults)
                if (recognizer === sr && partial.isNotEmpty()) _state.update { it.copy(partialText = partial) }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // Offline packages are listed by region, a plain "de" is not found.
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "de-DE")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "de-DE")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, attempt.preferOffline)
        }
        _state.value = SpeechInputState(isListening = true, isStarting = true)
        watchdog = scope.launch {
            delay(START_TIMEOUT_MS)
            if (recognizer === sr && !isReady) fail(NO_ANSWER)
        }
        try {
            sr.startListening(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Android recognizer did not start", e)
            if (recognizer === sr) fail(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    /** Recording is over; some recognizers then never report a result. */
    private fun awaitAndroidResult() {
        val sr = recognizer ?: return
        _state.update { it.copy(isListening = true, isStarting = false, isTranscribing = true, rmsLevel = 0f) }
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(RESULT_TIMEOUT_MS)
            if (recognizer === sr) finishAndroid?.invoke()
        }
    }

    private fun closeRecognizer() {
        watchdog?.cancel()
        watchdog = null
        finishAndroid = null
        val old = recognizer
        recognizer = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }

    private fun firstResult(bundle: Bundle?): String = bundle
        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        ?.firstOrNull()?.trim().orEmpty()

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

    /** The user is done talking: what was said so far is turned into text. */
    fun finishListening() {
        if (whisperJob?.isActive == true && !_state.value.isTranscribing) {
            finishRequested = true
        } else if (recognizer != null && !_state.value.isStarting && !_state.value.isTranscribing) {
            awaitAndroidResult()
            runCatching { recognizer?.stopListening() }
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
        closeRecognizer()
        _state.value = _state.value.copy(
            isListening = false,
            isTranscribing = false,
            isStarting = false,
            rmsLevel = 0f,
            partialText = ""
        )
    }

    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null, offerOwnRecognition = false)
    }

    fun release() {
        stopListening()
        onFinalResult = null
        scope.cancel()
        whisper.release()
    }

    companion object {
        private const val START_TIMEOUT_MS = 4_000L
        private const val RESULT_TIMEOUT_MS = 6_000L
        private const val NO_ANSWER = -1

        private fun errorText(error: Int): String = when (error) {
            NO_ANSWER -> "Die Spracherkennung deines Handys antwortet nicht."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                "Die Spracherkennung deines Handys darf das Mikrofon nicht benutzen."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                "Die Spracherkennung deines Handys kommt nicht ins Internet."
            12, 13 -> "Deinem Handy fehlt die deutsche Spracherkennung." // language not supported / not installed
            else -> "Die Spracherkennung deines Handys geht nicht (Fehler $error)."
        }
    }
}
