package com.example.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

class SpeechOutputManager(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val geminiPlayer = GeminiTtsPlayer(appContext)

    private var tts: TextToSpeech? = null
    private var isReady = false
    private var activeSpeechJob: Job? = null
    private var pendingOnComplete: (() -> Unit)? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _speakingMessageId = MutableStateFlow<Long?>(null)
    val speakingMessageId: StateFlow<Long?> = _speakingMessageId.asStateFlow()

    private val _previewingVoiceKey = MutableStateFlow<String?>(null)
    val previewingVoiceKey: StateFlow<String?> = _previewingVoiceKey.asStateFlow()

    private val _loadingVoiceKey = MutableStateFlow<String?>(null)
    val loadingVoiceKey: StateFlow<String?> = _loadingVoiceKey.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    private val _availableGermanVoices = MutableStateFlow<List<DeviceVoiceInfo>>(emptyList())
    val availableGermanVoices: StateFlow<List<DeviceVoiceInfo>> = _availableGermanVoices.asStateFlow()

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val langResult = tts?.setLanguage(Locale.GERMAN)
                isReady = langResult != TextToSpeech.LANG_MISSING_DATA &&
                    langResult != TextToSpeech.LANG_NOT_SUPPORTED
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        _isSpeaking.value = false
                        _speakingMessageId.value = null
                        _previewingVoiceKey.value = null
                        val cb = pendingOnComplete
                        pendingOnComplete = null
                        cb?.let { scope.launch { it() } }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _isSpeaking.value = false
                        _speakingMessageId.value = null
                        _previewingVoiceKey.value = null
                        val cb = pendingOnComplete
                        pendingOnComplete = null
                        cb?.let { scope.launch { it() } }
                    }
                })
                refreshDeviceVoices()
            }
        }
    }

    fun refreshDeviceVoices() {
        val engine = tts ?: return
        val voices = runCatching { engine.voices }.getOrNull().orEmpty()
        val german = voices
            .filter { voice ->
                voice.locale.language.equals("de", ignoreCase = true)
            }
            .sortedWith(
                compareByDescending<Voice> { it.quality }
                    .thenBy { it.isNetworkConnectionRequired }
                    .thenBy { it.name }
            )
            .mapIndexed { idx, voice ->
                val qualityLabel = when {
                    voice.quality >= Voice.QUALITY_VERY_HIGH -> "Sehr hoch"
                    voice.quality >= Voice.QUALITY_HIGH -> "Hoch"
                    voice.quality >= Voice.QUALITY_NORMAL -> "Normal"
                    else -> "Basis"
                }
                val region = when (voice.locale.country.uppercase(Locale.ROOT)) {
                    "AT" -> "Österreich"
                    "CH" -> "Schweiz"
                    else -> "Deutschland"
                }
                val offlineTag = if (voice.isNetworkConnectionRequired) "Netzwerk" else "Offline"
                DeviceVoiceInfo(
                    name = voice.name,
                    friendlyLabel = "Stimme ${idx + 1} · $region",
                    qualityLabel = "$qualityLabel · $offlineTag",
                    qualityScore = voice.quality,
                    isOffline = !voice.isNetworkConnectionRequired,
                    localeTag = voice.locale.toLanguageTag()
                )
            }
        _availableGermanVoices.value = german
    }

    fun speak(
        text: String,
        rate: Float = 1.0f,
        pitch: Float = 1.0f,
        messageId: Long? = null,
        useGeminiVoice: Boolean = false,
        geminiVoiceName: String = "Aoede",
        systemVoiceName: String? = null,
        isOnline: Boolean = false,
        onFinished: (() -> Unit)? = null
    ) {
        stop()
        _voiceError.value = null
        pendingOnComplete = onFinished

        if (useGeminiVoice && isOnline) {
            activeSpeechJob = scope.launch {
                _isSpeaking.value = true
                _speakingMessageId.value = messageId
                _loadingVoiceKey.value = "msg_${messageId ?: -1}"
                try {
                    val result = geminiPlayer.synthesize(text = text, voiceName = geminiVoiceName)
                    _loadingVoiceKey.value = null
                    result.fold(
                        onSuccess = { audio ->
                            geminiPlayer.play(audio) {
                                _isSpeaking.value = false
                                _speakingMessageId.value = null
                                val cb = pendingOnComplete
                                pendingOnComplete = null
                                cb?.let { scope.launch { it() } }
                            }
                        },
                        onFailure = {
                            // Graceful fallback to offline system voice so replies stay audible.
                            _loadingVoiceKey.value = null
                            speakWithSystemTts(
                                text = text,
                                rate = rate,
                                pitch = pitch,
                                messageId = messageId,
                                voiceName = systemVoiceName,
                                previewKey = null
                            )
                        }
                    )
                } catch (e: CancellationException) {
                    _loadingVoiceKey.value = null
                    throw e
                }
            }
        } else {
            speakWithSystemTts(
                text = text,
                rate = rate,
                pitch = pitch,
                messageId = messageId,
                voiceName = systemVoiceName,
                previewKey = null
            )
        }
    }

    fun previewGeminiVoice(
        preset: GeminiVoicePreset,
        isOnline: Boolean
    ) {
        val key = "gemini:${preset.voiceName}"
        if (_previewingVoiceKey.value == key || _loadingVoiceKey.value == key) {
            stop()
            return
        }
        stop()
        _voiceError.value = null

        if (!isOnline) {
            _voiceError.value = "Für die Vorschau einer Gemini-KI-Stimme brauchst du kurz Internet. Offline kannst du direkt alle Stimmen auf deinem Gerät probehören."
            return
        }

        activeSpeechJob = scope.launch {
            _loadingVoiceKey.value = key
            try {
                val result = geminiPlayer.synthesize(
                    text = preset.sampleText,
                    voiceName = preset.voiceName,
                    cachePreviewKey = "preview_de_${preset.voiceName.lowercase(Locale.ROOT)}"
                )
                _loadingVoiceKey.value = null
                result.fold(
                    onSuccess = { audio ->
                        _previewingVoiceKey.value = key
                        _isSpeaking.value = true
                        geminiPlayer.play(audio) {
                            _isSpeaking.value = false
                            if (_previewingVoiceKey.value == key) {
                                _previewingVoiceKey.value = null
                            }
                        }
                    },
                    onFailure = { error ->
                        _previewingVoiceKey.value = null
                        _isSpeaking.value = false
                        _voiceError.value = error.localizedMessage
                            ?: "Vorschau für „${preset.displayName}“ konnte nicht geladen werden."
                    }
                )
            } catch (e: CancellationException) {
                _loadingVoiceKey.value = null
                _previewingVoiceKey.value = null
                throw e
            }
        }
    }

    fun previewSystemVoice(
        voiceName: String?,
        sampleText: String,
        rate: Float,
        pitch: Float
    ) {
        val key = "system:${voiceName ?: "default"}"
        if (_previewingVoiceKey.value == key) {
            stop()
            return
        }
        stop()
        _voiceError.value = null
        speakWithSystemTts(
            text = sampleText,
            rate = rate,
            pitch = pitch,
            messageId = null,
            voiceName = voiceName,
            previewKey = key
        )
    }

    private fun speakWithSystemTts(
        text: String,
        rate: Float,
        pitch: Float,
        messageId: Long?,
        voiceName: String?,
        previewKey: String?
    ) {
        val engine = tts ?: return
        if (!isReady) {
            engine.language = Locale.GERMAN
        }
        if (voiceName != null) {
            val chosen = runCatching {
                engine.voices?.firstOrNull { it.name == voiceName }
            }.getOrNull()
            if (chosen != null) {
                runCatching { engine.voice = chosen }
            } else {
                engine.language = Locale.GERMAN
            }
        } else {
            engine.language = Locale.GERMAN
        }

        val cleanText = text
            .replace(Regex("[*_#`]+"), "")
            .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
            .trim()
        if (cleanText.isBlank()) return

        engine.setSpeechRate(rate.coerceIn(0.7f, 1.5f))
        engine.setPitch(pitch.coerceIn(0.8f, 1.3f))
        _speakingMessageId.value = messageId
        _previewingVoiceKey.value = previewKey
        _isSpeaking.value = true
        engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    fun clearVoiceError() {
        _voiceError.value = null
    }

    fun stop() {
        pendingOnComplete = null
        activeSpeechJob?.cancel()
        activeSpeechJob = null
        geminiPlayer.stop()
        runCatching { tts?.stop() }
        _isSpeaking.value = false
        _speakingMessageId.value = null
        _previewingVoiceKey.value = null
        _loadingVoiceKey.value = null
    }

    fun release() {
        stop()
        scope.cancel()
        runCatching { tts?.shutdown() }
        tts = null
    }
}
