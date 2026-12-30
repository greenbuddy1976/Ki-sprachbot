package com.example.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private const val TAG = "SpeechOutputManager"

class SpeechOutputManager(
    context: Context,
    private val modelStore: OfflineModelStore
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val piperPlayer = PiperTtsPlayer()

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
        systemVoiceName: String? = null,
        piperVoiceId: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        stop()
        _voiceError.value = null
        pendingOnComplete = onFinished

        val piperVoice = OfflineSpeechCatalog.voice(piperVoiceId)?.takeIf(modelStore::isInstalled)
        if (piperVoice != null) {
            speakWithPiper(
                voice = piperVoice,
                sentences = Channel<String>(1).apply { trySend(SpeechText.clean(text)); close() },
                text = text,
                rate = rate,
                pitch = pitch,
                messageId = messageId,
                previewKey = null,
                loadingKey = "msg_${messageId ?: -1}"
            )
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

    fun previewPiperVoice(voice: PiperVoice, sampleText: String, rate: Float, pitch: Float) {
        val key = "piper:${voice.id}"
        if (_previewingVoiceKey.value == key || _loadingVoiceKey.value == key) {
            stop()
            return
        }
        stop()
        _voiceError.value = null
        if (!modelStore.isInstalled(voice)) return
        speakWithPiper(
            voice = voice,
            sentences = Channel<String>(1).apply { trySend(SpeechText.clean(sampleText)); close() },
            text = sampleText,
            rate = rate,
            pitch = pitch,
            messageId = null,
            previewKey = key,
            loadingKey = key
        )
    }

    /** Loads the chosen voice early. */
    fun preload(piperVoiceId: String?) {
        val voice = OfflineSpeechCatalog.voice(piperVoiceId)?.takeIf(modelStore::isInstalled) ?: return
        piperPlayer.preload(voice) { modelStore.prepare(voice) }
    }

    /**
     * Reads an answer aloud while the model is still writing it. Only the app's own voices can do
     * that; a voice of the phone speaks when the answer is complete.
     */
    inner class AnswerSpeech(
        private val rate: Float,
        private val pitch: Float,
        private val piperVoiceId: String?,
        private val systemVoiceName: String?
    ) {
        private val sentences = Channel<String>(Channel.UNLIMITED)
        private var spokenUpTo = 0
        private var job: Job? = null
        private var isFinished = false
        private var hasFailed = false

        /** [text] is the whole answer so far. May be called from any thread. */
        fun onText(text: String) {
            scope.launch { if (!isFinished) queue(text) }
        }

        private fun queue(text: String) {
            if (text.length < spokenUpTo) return
            val (finished, length) = SpeechText.finishedSentences(text.substring(spokenUpTo))
            spokenUpTo += length
            finished.map(SpeechText::clean).filter { it.isNotBlank() }.forEach {
                if (job == null) start()
                sentences.trySend(it)
            }
        }

        private fun start() {
            val voice = OfflineSpeechCatalog.voice(piperVoiceId)?.takeIf(modelStore::isInstalled) ?: run {
                hasFailed = true
                job = Job().apply { complete() }
                return
            }
            stop()
            _voiceError.value = null
            job = scope.launch {
                try {
                    piperPlayer.speak(
                        voice = voice,
                        prepareVoice = { modelStore.prepare(voice) },
                        sentences = sentences,
                        rate = rate.coerceIn(0.7f, 1.5f),
                        pitch = pitch.coerceIn(0.8f, 1.3f),
                        onPlaybackStart = { launch { _isSpeaking.value = true } }
                    )
                    _isSpeaking.value = false
                    _speakingMessageId.value = null
                    finishWithoutSpeech()
                } catch (e: CancellationException) {
                    throw e // stop() has already reset the state.
                } catch (e: Exception) {
                    Log.e(TAG, "Piper voice ${voice.id} failed", e)
                    hasFailed = true
                    _isSpeaking.value = false
                    // finish() was already called, so nobody else will read the answer aloud.
                    if (isFinished) finalText?.let { speakWithSystemTts(it, rate, pitch, null, null, null) }
                }
            }
            activeSpeechJob = job
        }

        private var finalText: String? = null

        /** The answer is complete. If the user stopped the voice meanwhile, it stays silent. */
        fun finish(text: String, messageId: Long?, onFinished: (() -> Unit)? = null) {
            if (isFinished) return
            finalText = text
            if (!hasFailed && job != null) {
                if (job?.isCancelled == true) {
                    isFinished = true
                    return
                }
                pendingOnComplete = onFinished
                _speakingMessageId.value = messageId
                queue("$text\n")
                isFinished = true
                sentences.close()
            } else {
                isFinished = true
                speak(text, rate, pitch, messageId, systemVoiceName, piperVoiceId, onFinished)
            }
        }
    }

    /** Stops playback and frees the Piper model, e.g. before a voice is deleted. */
    fun unloadPiper() {
        stop()
        piperPlayer.unload()
    }

    private fun speakWithPiper(
        voice: PiperVoice,
        sentences: ReceiveChannel<String>,
        text: String,
        rate: Float,
        pitch: Float,
        messageId: Long?,
        previewKey: String?,
        loadingKey: String
    ) {
        val cleanText = SpeechText.clean(text)
        if (cleanText.isBlank()) return finishWithoutSpeech()
        activeSpeechJob = scope.launch {
            _isSpeaking.value = true
            _speakingMessageId.value = messageId
            _loadingVoiceKey.value = loadingKey
            try {
                piperPlayer.speak(
                    voice = voice,
                    prepareVoice = { modelStore.prepare(voice) },
                    sentences = sentences,
                    rate = rate.coerceIn(0.7f, 1.5f),
                    pitch = pitch.coerceIn(0.8f, 1.3f),
                    onPlaybackStart = {
                        launch {
                            _loadingVoiceKey.value = null
                            _previewingVoiceKey.value = previewKey
                        }
                    }
                )
                _isSpeaking.value = false
                _speakingMessageId.value = null
                _previewingVoiceKey.value = null
                val cb = pendingOnComplete
                pendingOnComplete = null
                cb?.let { scope.launch { it() } }
            } catch (e: CancellationException) {
                // stop() has already reset the state, and a new playback may own it by now.
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Piper voice ${voice.id} failed", e)
                _loadingVoiceKey.value = null
                if (previewKey != null) {
                    _isSpeaking.value = false
                    _previewingVoiceKey.value = null
                    _voiceError.value = "Die Stimme „${voice.displayName}“ konnte nicht abgespielt werden. " +
                        if (voice.isBuiltIn) "Bitte prüfe, ob dein Handy noch freien Speicher hat."
                        else "Lösche sie und lade sie noch einmal herunter."
                } else {
                    // Keep replies audible with the voice of the device.
                    speakWithSystemTts(text, rate, pitch, messageId, voiceName = null, previewKey = null)
                }
            }
        }
    }

    /** E.g. an answer that is only an emoji. A voice call waits for the end before it listens again. */
    private fun finishWithoutSpeech() {
        val cb = pendingOnComplete
        pendingOnComplete = null
        cb?.let { scope.launch { it() } }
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

        val cleanText = SpeechText.clean(text)
        if (cleanText.isBlank()) return finishWithoutSpeech()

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
        piperPlayer.stop()
        runCatching { tts?.stop() }
        _isSpeaking.value = false
        _speakingMessageId.value = null
        _previewingVoiceKey.value = null
        _loadingVoiceKey.value = null
    }

    fun release() {
        stop()
        scope.cancel()
        piperPlayer.release()
        runCatching { tts?.shutdown() }
        tts = null
    }
}
