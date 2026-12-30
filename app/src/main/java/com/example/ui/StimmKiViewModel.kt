package com.example.ui

import kotlinx.coroutines.flow.first
import android.os.SystemClock
import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.GeminiResearchEngine
import com.example.ai.HubModel
import com.example.ai.HubSearchState
import com.example.ai.HuggingFaceModels
import com.example.ai.HybridChatEngine
import com.example.ai.LocalLlmEngine
import com.example.ai.ResearchDecision
import com.example.ai.VolunteerServer
import com.example.ai.WebResearch
import com.example.ai.WikipediaResearchClient
import com.example.core.AppPreferences
import com.example.core.AdultLock
import com.example.core.ChatPersona
import com.example.core.NetworkMode
import com.example.core.NetworkMonitor
import com.example.core.ThemeMode
import com.example.core.VoiceEngineMode
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelImportResult
import com.example.data.local.StimmKiDatabase
import com.example.data.local.StimmKiRepository
import com.example.voice.DeviceVoiceInfo
import com.example.voice.GeminiLiveCallManager
import com.example.voice.OfflineModelStore
import com.example.voice.OfflineModelsState
import com.example.voice.OfflineSpeechCatalog
import com.example.voice.PiperVoice
import com.example.voice.SpeechInputManager
import com.example.voice.SpeechInputState
import com.example.voice.SpeechOutputManager
import com.example.voice.WhisperModel
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppDestination {
    CHAT,
    VOICES,
    MODELS,
    SETTINGS
}

enum class CallPhase {
    IDLE,
    CONNECTING,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR
}

data class CallUiState(
    val isActive: Boolean = false,
    val isLiveMode: Boolean = false,
    val phase: CallPhase = CallPhase.IDLE,
    val isMuted: Boolean = false,
    val showSubtitles: Boolean = true,
    val userTranscript: String = "",
    val assistantTranscript: String = "",
    val rmsLevel: Float = 0f,
    val durationSeconds: Int = 0,
    val errorMessage: String? = null
)

data class StimmKiUiState(
    val selectedTab: AppDestination = AppDestination.CHAT,
    val sessions: List<ChatSessionEntity> = emptyList(),
    val currentSessionId: Long? = null,
    val messages: List<ChatMessageEntity> = emptyList(),
    val localModels: List<LocalModelEntity> = emptyList(),
    val activeModelId: Long? = null,
    val loadedEngineModelId: Long? = null,
    val isEngineLoading: Boolean = false,
    val isImportingModel: Boolean = false,
    val importFeedback: String? = null,
    val isOnline: Boolean = false,
    val networkMode: NetworkMode = NetworkMode.HYBRID,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val largeTextMode: Boolean = false,
    val activePersona: ChatPersona = ChatPersona.LISTENER,
    val autoSpeak: Boolean = true,
    val autoResearch: Boolean = true,
    val speechRate: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val voiceEngineMode: VoiceEngineMode = VoiceEngineMode.PIPER,
    val selectedSystemVoiceName: String? = null,
    val selectedPiperVoiceId: String = OfflineSpeechCatalog.DEFAULT_VOICE_ID,
    val selectedWhisperModelId: String? = null,
    val offlineModels: OfflineModelsState = OfflineModelsState(),
    val hubSearch: HubSearchState = HubSearchState(),
    val availableGermanVoices: List<DeviceVoiceInfo> = emptyList(),
    val previewingVoiceKey: String? = null,
    val loadingVoiceKey: String? = null,
    val voiceError: String? = null,
    val isGenerating: Boolean = false,
    val streamingText: String = "",
    val engineStatusLabel: String? = null,
    val transientStatusBanner: String? = null,
    val errorMessage: String? = null,
    val speechInput: SpeechInputState = SpeechInputState(),
    val isSpeaking: Boolean = false,
    val speakingMessageId: Long? = null,
    val composerText: String = "",
    val forceNextOnlineResearch: Boolean = false,
    val callState: CallUiState = CallUiState(),
    /** Search words that wait for the permission of the user. */
    val researchQuestion: String? = null,
    /** Uncensored models, the open search and the server are only available after the secret code. */
    val isAdult: Boolean = false,
    val hasAdultCode: Boolean = false,
    val useVolunteerServer: Boolean = false
) {
    val activeModel: LocalModelEntity?
        get() = localModels.firstOrNull { it.id == activeModelId }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StimmKiViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = AppPreferences(application).apply { useBuiltInVoiceOnce() }
    private val adultLock = AdultLock(application)
    private val _access = MutableStateFlow(currentAccess())
    private val db = StimmKiDatabase.getInstance(application)
    private val repository = StimmKiRepository(application, db.chatDao(), db.localModelDao())
    private val networkMonitor = NetworkMonitor(application)
    private val localEngine = LocalLlmEngine(application)
    private val geminiEngine = GeminiResearchEngine()
    private val wikipediaClient = WikipediaResearchClient()
    private val hybridEngine = HybridChatEngine(
        localEngine, geminiEngine, wikipediaClient, WebResearch(wikipediaClient), VolunteerServer(), ::isGeminiAvailable
    )
    private val modelStore = OfflineModelStore(application.filesDir, viewModelScope, application.assets::open)
    private val speechInput = SpeechInputManager(
        application, modelStore, allowOnline = { prefs.networkMode != NetworkMode.OFFLINE_ONLY }
    ).apply {
        whisperModelId = prefs.selectedWhisperModelId
    }
    private val speechOutput = SpeechOutputManager(application, modelStore)
    private val liveCallManager = GeminiLiveCallManager()

    private val _selectedTab = MutableStateFlow(AppDestination.CHAT)
    private val _currentSessionId = MutableStateFlow<Long?>(null)
    private val _composerText = MutableStateFlow("")
    private val _forceNextOnlineResearch = MutableStateFlow(false)
    private val _networkMode = MutableStateFlow(prefs.networkMode)
    private val _themeMode = MutableStateFlow(prefs.themeMode)
    private val _largeTextMode = MutableStateFlow(prefs.largeTextMode)
    private val _activePersona = MutableStateFlow(prefs.activePersona)
    private val _autoSpeak = MutableStateFlow(prefs.autoSpeak)
    private val _autoResearch = MutableStateFlow(prefs.autoResearch)
    private val _speechRate = MutableStateFlow(prefs.speechRate)
    private val _speechPitch = MutableStateFlow(prefs.speechPitch)
    private val _voiceEngineMode = MutableStateFlow(prefs.voiceEngineMode)
    private val _selectedSystemVoiceName = MutableStateFlow(prefs.selectedSystemVoiceName)
    private val _selectedPiperVoiceId = MutableStateFlow(prefs.selectedPiperVoiceId)
    private val _selectedWhisperModelId = MutableStateFlow(prefs.selectedWhisperModelId)
    private val _researchQuestion = MutableStateFlow<String?>(null)
    private var researchAnswer: CompletableDeferred<Boolean>? = null
    private val _hubSearch = MutableStateFlow(HubSearchState())
    private val _activeModelId = MutableStateFlow(prefs.activeModelId)
    private val _isImportingModel = MutableStateFlow(false)
    private val _importFeedback = MutableStateFlow<String?>(null)
    private val _isGenerating = MutableStateFlow(false)
    private val _streamingText = MutableStateFlow("")
    private val _engineStatusLabel = MutableStateFlow<String?>(null)
    private val _transientStatusBanner = MutableStateFlow<String?>(null)
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _callState = MutableStateFlow(CallUiState())

    private val hubModels = HuggingFaceModels()
    private var hubSearchJob: Job? = null
    private var generationJob: Job? = null
    private var bannerJob: Job? = null
    private var callTimerJob: Job? = null
    private var offlineRestartJob: Job? = null

    private val sessionsFlow = repository.sessions
    private val modelsFlow = repository.localModels
    private val onlineFlow = networkMonitor.onlineFlow
    private val messagesFlow = _currentSessionId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
    }

    private val corePrefsFlow = combine(
        combine(_networkMode, _themeMode, _largeTextMode) { mode, theme, large -> Triple(mode, theme, large) },
        _activePersona,
        _autoSpeak,
        _autoResearch
    ) { coreTriple, persona, speak, research ->
        PrefsBundle(coreTriple.first, coreTriple.second, coreTriple.third, persona, speak, research)
    }

    private val voicePrefsFlow = combine(
        _speechRate,
        _speechPitch,
        speechInput.state,
        speechOutput.isSpeaking,
        speechOutput.speakingMessageId
    ) { rate, pitch, inputState, speaking, msgId ->
        VoiceBundle(rate, pitch, inputState, speaking, msgId)
    }

    private val voiceSelectionFlow = combine(
        combine(_voiceEngineMode, _selectedSystemVoiceName, ::Pair),
        combine(
            speechOutput.availableGermanVoices,
            speechOutput.previewingVoiceKey,
            speechOutput.loadingVoiceKey,
            speechOutput.voiceError
        ) { voices, previewKey, loadKey, err ->
            VoiceLibraryBundle(voices, previewKey, loadKey, err)
        }
    ) { selection, library ->
        selection to library
    }

    private val genFlow = combine(
        _isGenerating,
        _streamingText,
        _engineStatusLabel,
        _transientStatusBanner,
        _errorMessage
    ) { generating, stream, status, banner, err ->
        GenBundle(generating, stream, status, banner, err)
    }

    private val modelFlow = combine(
        modelsFlow,
        _activeModelId,
        localEngine.loadedModelId,
        localEngine.isLoading,
        _isImportingModel
    ) { models, activeId, loadedId, loading, importing ->
        ModelBundle(models, activeId, loadedId, loading, importing)
    }

    private val offlineSpeechFlow = combine(
        _selectedPiperVoiceId,
        _selectedWhisperModelId,
        modelStore.state
    ) { voiceId, whisperId, models -> Triple(voiceId, whisperId, models) }

    val uiState: StateFlow<StimmKiUiState> = combine(
        combine(
            combine(_selectedTab, sessionsFlow, _currentSessionId, messagesFlow, _composerText) { tab, sessions, sessionId, messages, composer ->
                NavChatBundle(tab, sessions, sessionId, messages, composer)
            },
            _callState
        ) { nav, call -> nav to call },
        combine(_importFeedback, _forceNextOnlineResearch, onlineFlow) { feedback, forceOnline, online ->
            Triple(feedback, forceOnline, online)
        },
        corePrefsFlow,
        combine(voicePrefsFlow, voiceSelectionFlow) { voice, sel -> voice to sel },
        combine(genFlow, modelFlow) { gen, model -> gen to model }
    ) { navPair, extra, core, voicePair, genAndModel ->
        val (navChat, call) = navPair
        val (voice, voiceSelPair) = voicePair
        val (voiceSel, voiceLib) = voiceSelPair
        val (gen, model) = genAndModel
        val resolvedActiveId = model.activeId?.takeIf { id -> model.models.any { it.id == id } }
        StimmKiUiState(
            selectedTab = navChat.tab,
            sessions = navChat.sessions,
            currentSessionId = navChat.sessionId,
            messages = navChat.messages,
            localModels = model.models,
            activeModelId = resolvedActiveId,
            loadedEngineModelId = model.loadedId,
            isEngineLoading = model.loading,
            isImportingModel = model.importing,
            importFeedback = extra.first,
            isOnline = extra.third,
            networkMode = core.networkMode,
            themeMode = core.themeMode,
            largeTextMode = core.largeTextMode,
            activePersona = core.persona,
            autoSpeak = core.autoSpeak,
            autoResearch = core.autoResearch,
            speechRate = voice.rate,
            speechPitch = voice.pitch,
            voiceEngineMode = voiceSel.first,
            selectedSystemVoiceName = voiceSel.second,
            availableGermanVoices = voiceLib.voices,
            previewingVoiceKey = voiceLib.previewKey,
            loadingVoiceKey = voiceLib.loadKey,
            voiceError = voiceLib.error,
            isGenerating = gen.isGenerating,
            streamingText = gen.streamingText,
            engineStatusLabel = gen.engineStatus,
            transientStatusBanner = gen.banner,
            errorMessage = gen.error,
            speechInput = voice.inputState,
            isSpeaking = voice.isSpeaking,
            speakingMessageId = voice.speakingMessageId,
            composerText = navChat.composer,
            forceNextOnlineResearch = extra.second,
            callState = call.copy(
                rmsLevel = if (call.isActive && !call.isLiveMode) voice.inputState.rmsLevel else call.rmsLevel
            )
        )
    }.combine(offlineSpeechFlow) { state, (voiceId, whisperId, models) ->
        state.copy(
            selectedPiperVoiceId = voiceId,
            selectedWhisperModelId = whisperId,
            offlineModels = models
        )
    }.combine(_hubSearch) { state, search ->
        state.copy(hubSearch = search)
    }.combine(_researchQuestion) { state, query ->
        state.copy(researchQuestion = query)
    }.combine(_access) { state, access ->
        state.copy(
            isAdult = access.isAdult,
            hasAdultCode = access.hasCode,
            useVolunteerServer = access.useVolunteerServer
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = StimmKiUiState()
    )

    init {
        if (adultLock.closesItself) adultLock.lock()
        _access.value = currentAccess()
        if (!adultLock.isUnlocked) viewModelScope.launch { leaveAdultArea() }
        viewModelScope.launch {
            sessionsFlow.collect { list ->
                if (_currentSessionId.value == null && list.isNotEmpty()) {
                    _currentSessionId.value = list.first().id
                }
            }
        }
        speechOutput.preload(activePiperVoiceId())
        viewModelScope.launch {
            _activeModelId.collectLatest { id ->
                val model = id?.let { repository.getModelById(it) }?.takeIf(::isAllowed)
                if (model != null) localEngine.warmUp(model)
            }
        }
        // While Whisper works, the hands-free call must not claim to be listening.
        viewModelScope.launch {
            speechInput.state.collect { input ->
                val call = _callState.value
                if (!call.isActive || call.isLiveMode) return@collect
                if (input.isTranscribing) {
                    _callState.value = call.copy(phase = CallPhase.THINKING)
                } else if (input.errorMessage != null) {
                    _callState.value = call.copy(
                        phase = CallPhase.ERROR,
                        errorMessage = input.errorMessage +
                            if (input.offerOwnRecognition) " Leg auf, dann zeige ich dir die Lösung." else ""
                    )
                }
            }
        }
    }

    fun selectTab(tab: AppDestination) {
        _selectedTab.value = tab
        if (tab == AppDestination.VOICES) {
            speechOutput.refreshDeviceVoices()
        }
    }

    fun updateComposerText(text: String) {
        _composerText.value = text
    }

    fun toggleForceOnlineResearch() {
        _forceNextOnlineResearch.value = !_forceNextOnlineResearch.value
    }

    fun startNewChat() {
        answerResearchQuestion(false)
        speechOutput.stop()
        _currentSessionId.value = null
        _composerText.value = ""
        _errorMessage.value = null
        _streamingText.value = ""
        _selectedTab.value = AppDestination.CHAT
    }

    fun selectSession(session: ChatSessionEntity) {
        answerResearchQuestion(false)
        speechOutput.stop()
        _currentSessionId.value = session.id
        _activePersona.value = ChatPersona.fromId(session.personaId)
            .takeIf { it != ChatPersona.OPEN || adultLock.isUnlocked } ?: ChatPersona.LISTENER
        _errorMessage.value = null
        _streamingText.value = ""
        _selectedTab.value = AppDestination.CHAT
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            repository.deleteSession(sessionId)
            if (_currentSessionId.value == sessionId) {
                _currentSessionId.value = null
            }
        }
    }

    fun clearAllSessions() {
        viewModelScope.launch {
            speechOutput.stop()
            repository.clearAllSessions()
            _currentSessionId.value = null
            showTransientBanner("Lokaler Verlauf gelöscht")
        }
    }

    fun selectPersona(persona: ChatPersona) {
        if (persona == ChatPersona.OPEN && !adultLock.isUnlocked) return
        _activePersona.value = persona
        prefs.activePersona = persona
        val sid = _currentSessionId.value
        if (sid != null) {
            viewModelScope.launch {
                repository.updateSessionPersona(sid, persona.id)
            }
        }
    }

    fun setNetworkMode(mode: NetworkMode) {
        _networkMode.value = mode
        prefs.networkMode = mode
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.themeMode = mode
    }

    fun setLargeTextMode(enabled: Boolean) {
        _largeTextMode.value = enabled
        prefs.largeTextMode = enabled
    }

    fun setAutoSpeak(enabled: Boolean) {
        _autoSpeak.value = enabled
        prefs.autoSpeak = enabled
        if (!enabled) speechOutput.stop()
    }

    fun setAutoResearch(enabled: Boolean) {
        _autoResearch.value = enabled
        prefs.autoResearch = enabled
    }

    fun setSpeechRate(rate: Float) {
        _speechRate.value = rate
        prefs.speechRate = rate
    }

    fun setSpeechPitch(pitch: Float) {
        _speechPitch.value = pitch
        prefs.speechPitch = pitch
    }

    fun selectSystemVoice(voiceName: String?) {
        _voiceEngineMode.value = VoiceEngineMode.SYSTEM
        _selectedSystemVoiceName.value = voiceName
        prefs.voiceEngineMode = VoiceEngineMode.SYSTEM
        prefs.selectedSystemVoiceName = voiceName
        showTransientBanner("Offline-Stimme aktiviert")
    }

    fun previewSystemVoice(voiceName: String?) {
        speechOutput.previewSystemVoice(
            voiceName = voiceName,
            sampleText = "Hallo! Ich bin StimmKI und lese dir deine Antworten jetzt offline vor.",
            rate = _speechRate.value,
            pitch = _speechPitch.value
        )
    }

    fun selectPiperVoice(voice: PiperVoice) {
        _voiceEngineMode.value = VoiceEngineMode.PIPER
        _selectedPiperVoiceId.value = voice.id
        prefs.voiceEngineMode = VoiceEngineMode.PIPER
        prefs.selectedPiperVoiceId = voice.id
        showTransientBanner("Stimme aktiv: ${voice.displayName}")
    }

    fun downloadPiperVoice(voice: PiperVoice) {
        modelStore.download(voice) { selectPiperVoice(voice) }
    }

    fun previewPiperVoice(voice: PiperVoice) {
        speechOutput.previewPiperVoice(
            voice = voice,
            sampleText = "Hallo! Ich bin ${voice.displayName} und lese dir deine Antworten ohne Internet vor.",
            rate = _speechRate.value,
            pitch = _speechPitch.value
        )
    }

    fun deletePiperVoice(voice: PiperVoice) {
        speechOutput.unloadPiper()
        modelStore.delete(voice)
        if (_voiceEngineMode.value == VoiceEngineMode.PIPER && _selectedPiperVoiceId.value == voice.id) {
            OfflineSpeechCatalog.voice(OfflineSpeechCatalog.DEFAULT_VOICE_ID)?.let(::selectPiperVoice)
        }
    }

    /** null switches back to the Android recognizer. */
    fun selectWhisperModel(model: WhisperModel?) {
        speechInput.stopListening()
        speechInput.clearError()
        speechInput.whisperModelId = model?.id
        _selectedWhisperModelId.value = model?.id
        prefs.selectedWhisperModelId = model?.id
        showTransientBanner(
            if (model == null) "Spracherkennung: Android" else "Spracherkennung: ${model.displayName}"
        )
    }

    fun downloadWhisperModel(model: WhisperModel) {
        modelStore.download(model) { selectWhisperModel(model) }
    }

    fun deleteWhisperModel(model: WhisperModel) {
        if (_selectedWhisperModelId.value == model.id) selectWhisperModel(null)
        speechInput.unloadWhisper()
        modelStore.delete(model)
    }

    fun cancelModelDownload(id: String) = modelStore.cancelDownload(id)

    fun dismissModelError() = modelStore.clearError()

    fun refreshDeviceVoices() {
        speechOutput.refreshDeviceVoices()
    }

    fun dismissVoiceError() {
        speechOutput.clearVoiceError()
    }

    fun testVoice(sampleText: String) {
        speakText(sampleText, messageId = null)
    }

    fun speakMessage(message: ChatMessageEntity) {
        if (speechOutput.speakingMessageId.value == message.id && speechOutput.isSpeaking.value) {
            speechOutput.stop()
        } else {
            speakText(message.content, messageId = message.id)
        }
    }

    private fun speakText(text: String, messageId: Long?, onFinished: (() -> Unit)? = null) {
        speechOutput.speak(
            text = text,
            rate = _speechRate.value,
            pitch = _speechPitch.value,
            messageId = messageId,
            systemVoiceName = _selectedSystemVoiceName.value,
            piperVoiceId = activePiperVoiceId(),
            onFinished = onFinished
        )
    }

    private fun activePiperVoiceId(): String? =
        _selectedPiperVoiceId.value.takeIf { _voiceEngineMode.value == VoiceEngineMode.PIPER }

    private fun answerSpeech() = speechOutput.AnswerSpeech(
        rate = _speechRate.value,
        pitch = _speechPitch.value,
        piperVoiceId = activePiperVoiceId(),
        systemVoiceName = _selectedSystemVoiceName.value
    )

    fun stopSpeaking() = speechOutput.stop()

    fun startVoiceInput() {
        speechOutput.stop()
        speechOutput.preload(activePiperVoiceId())
        speechInput.clearError()
        speechInput.startListening { spoken ->
            _composerText.value = spoken
            sendMessage(spoken)
        }
    }

    fun stopVoiceInput() {
        speechInput.finishListening()
    }

    /** Needs a google-services.json at build time; the app works without it. */
    fun isGeminiAvailable(): Boolean = adultLock.isUnlocked && FirebaseApp.getApps(getApplication()).isNotEmpty()

    /** Shows the question and suspends until the user has pressed a button or answered aloud. */
    private suspend fun askForResearch(query: String, inCall: Boolean): Boolean {
        val answer = CompletableDeferred<Boolean>()
        researchAnswer = answer
        _researchQuestion.value = query
        try {
            if (inCall) {
                _callState.value = _callState.value.copy(phase = CallPhase.SPEAKING)
                speakText(RESEARCH_QUESTION, messageId = null, onFinished = ::listenForConsent)
            } else if (_autoSpeak.value) {
                speakText(RESEARCH_QUESTION, messageId = null)
            }
            val agreed = answer.await()
            if (inCall && _callState.value.isActive) {
                _callState.value = _callState.value.copy(phase = CallPhase.THINKING)
                if (agreed) speakText(RESEARCH_STARTED, messageId = null)
            }
            return agreed
        } finally {
            researchAnswer = null
            _researchQuestion.value = null
        }
    }

    fun answerResearchQuestion(agreed: Boolean) {
        val answer = researchAnswer ?: return
        offlineRestartJob?.cancel()
        speechInput.stopListening()
        speechOutput.stop()
        answer.complete(agreed)
    }

    private fun listenForConsent() {
        val call = _callState.value
        if (researchAnswer == null || !call.isActive || call.isMuted) return
        _callState.value = call.copy(phase = CallPhase.LISTENING, errorMessage = null)
        val listenAgain = {
            offlineRestartJob?.cancel()
            offlineRestartJob = viewModelScope.launch {
                delay(350L)
                listenForConsent()
            }
        }
        speechInput.startListening(onNothingHeard = listenAgain) { spoken ->
            val agreed = ResearchDecision.parseConsent(spoken)
            if (agreed == null) listenAgain() else answerResearchQuestion(agreed)
        }
    }

    fun startVoiceCall(preferLive: Boolean = true) {
        speechOutput.stop()
        speechInput.stopListening()
        liveCallManager.stopCall()
        offlineRestartJob?.cancel()

        val canLive = networkMonitor.isOnline() && _networkMode.value != NetworkMode.OFFLINE_ONLY
        // A live call talks to Gemini all the time, so with a local model the call stays local.
        val useLive = preferLive && canLive && isGeminiAvailable() &&
            (_activeModelId.value == null || _networkMode.value == NetworkMode.ONLINE)

        _callState.value = CallUiState(
            isActive = true,
            isLiveMode = useLive,
            phase = if (useLive) CallPhase.CONNECTING else CallPhase.LISTENING,
            isMuted = false,
            showSubtitles = _callState.value.showSubtitles,
            durationSeconds = 0
        )

        callTimerJob?.cancel()
        callTimerJob = viewModelScope.launch {
            while (_callState.value.isActive) {
                delay(1000L)
                if (_callState.value.isActive) {
                    _callState.value = _callState.value.copy(
                        durationSeconds = _callState.value.durationSeconds + 1
                    )
                }
            }
        }

        if (useLive) {
            startGeminiLiveSession()
        } else {
            startOfflineCallListenLoop()
        }
    }

    private fun startGeminiLiveSession() {
        liveCallManager.startCall(
            persona = _activePersona.value,
            voiceName = "Aoede",
            onConnected = {
                viewModelScope.launch {
                    if (_callState.value.isActive && _callState.value.isLiveMode) {
                        _callState.value = _callState.value.copy(
                            phase = CallPhase.LISTENING,
                            errorMessage = null
                        )
                    }
                }
            },
            onTranscript = { userText, modelText ->
                viewModelScope.launch {
                    if (!_callState.value.isActive) return@launch
                    val current = _callState.value
                    _callState.value = current.copy(
                        phase = if (modelText != null) CallPhase.SPEAKING else CallPhase.LISTENING,
                        userTranscript = userText ?: current.userTranscript,
                        assistantTranscript = modelText ?: current.assistantTranscript
                    )
                }
            },
            onError = { msg ->
                viewModelScope.launch {
                    if (_callState.value.isActive && _callState.value.isLiveMode) {
                        _callState.value = _callState.value.copy(
                            phase = CallPhase.ERROR,
                            errorMessage = msg
                        )
                    }
                }
            },
            onEnded = {
                viewModelScope.launch {
                    if (_callState.value.isActive && _callState.value.isLiveMode) {
                        endVoiceCall()
                    }
                }
            }
        )
    }

    private fun startOfflineCallListenLoop() {
        if (!_callState.value.isActive || _callState.value.isLiveMode || _callState.value.isMuted) {
            return
        }
        _callState.value = _callState.value.copy(
            phase = CallPhase.LISTENING,
            errorMessage = null
        )
        speechInput.startListening(onNothingHeard = ::scheduleOfflineCallListening) { spoken ->
            if (!_callState.value.isActive || _callState.value.isLiveMode) return@startListening
            _callState.value = _callState.value.copy(
                phase = CallPhase.THINKING,
                userTranscript = spoken,
                assistantTranscript = ""
            )
            handleOfflineCallTurn(spoken)
        }
    }

    private fun scheduleOfflineCallListening() {
        val call = _callState.value
        if (!call.isActive || call.isLiveMode || call.isMuted) return
        offlineRestartJob?.cancel()
        offlineRestartJob = viewModelScope.launch {
            delay(350L)
            startOfflineCallListenLoop()
        }
    }

    private fun handleOfflineCallTurn(spokenText: String) {
        generationJob?.cancel()
        generationJob = viewModelScope.launch {
            try {
                val persona = _activePersona.value
                val mode = _networkMode.value
                val autoResearch = _autoResearch.value
                val isOnline = networkMonitor.isOnline()

                val sessionId = _currentSessionId.value ?: run {
                    val created = repository.createSession(
                        title = spokenText.take(48),
                        personaId = persona.id
                    )
                    _currentSessionId.value = created
                    created
                }
                val history = repository.getMessagesOnce(sessionId)
                val speech = answerSpeech()
                repository.addMessage(sessionId, "user", spokenText, "user")
                val activeModel = _activeModelId.value?.let { repository.getModelById(it) }?.takeIf(::isAllowed)

                val result = hybridEngine.generateReply(
                    prompt = spokenText,
                    history = history,
                    persona = persona,
                    networkMode = mode,
                    autoResearch = autoResearch,
                    isOnline = isOnline,
                    activeModel = activeModel,
                    forceOnlineResearch = false,
                    isAdult = adultLock.isUnlocked,
                    useVolunteerServer = prefs.useVolunteerServer,
                    askForResearch = { query -> askForResearch(query, inCall = true) },
                    onStatus = { _ -> },
                    onStreamDelta = { delta ->
                        if (_callState.value.isActive && !_callState.value.isLiveMode) {
                            _callState.value = _callState.value.copy(
                                phase = CallPhase.SPEAKING,
                                assistantTranscript = delta
                            )
                            if (!_callState.value.isMuted) speech.onText(delta)
                        }
                    }
                )

                result.fold(
                    onSuccess = { reply ->
                        val msgId = repository.addMessage(
                            sessionId = sessionId,
                            role = "assistant",
                            content = reply.text,
                            source = reply.source,
                            sourceDetail = reply.sourceDetail
                        )
                        if (!_callState.value.isActive || _callState.value.isLiveMode) return@fold
                        _callState.value = _callState.value.copy(
                            phase = CallPhase.SPEAKING,
                            assistantTranscript = reply.text
                        )
                        speech.finish(reply.text, msgId, onFinished = ::scheduleOfflineCallListening)
                    },
                    onFailure = { error ->
                        if (!_callState.value.isActive) return@fold
                        _callState.value = _callState.value.copy(
                            phase = CallPhase.ERROR,
                            errorMessage = error.localizedMessage ?: "Antwort konnte nicht erstellt werden."
                        )
                    }
                )
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun toggleCallMute() {
        val current = _callState.value
        if (!current.isActive) return
        val nextMuted = !current.isMuted
        _callState.value = current.copy(isMuted = nextMuted)
        if (!current.isLiveMode) {
            if (nextMuted) {
                offlineRestartJob?.cancel()
                speechInput.stopListening()
                speechOutput.stop()
            } else if (researchAnswer != null) {
                listenForConsent()
            } else {
                startOfflineCallListenLoop()
            }
        }
    }

    fun toggleCallSubtitles() {
        val current = _callState.value
        _callState.value = current.copy(showSubtitles = !current.showSubtitles)
    }

    fun switchCallMode(useLive: Boolean) {
        if (!_callState.value.isActive) return
        startVoiceCall(preferLive = useLive)
    }

    fun endVoiceCall() {
        answerResearchQuestion(false)
        callTimerJob?.cancel()
        callTimerJob = null
        offlineRestartJob?.cancel()
        offlineRestartJob = null
        liveCallManager.stopCall()
        speechInput.stopListening()
        speechOutput.stop()
        _callState.value = CallUiState(
            isActive = false,
            showSubtitles = _callState.value.showSubtitles
        )
    }

    fun dismissError() {
        _errorMessage.value = null
        speechInput.clearError()
    }

    fun dismissImportFeedback() {
        _importFeedback.value = null
    }

    fun sendMessage(rawText: String = _composerText.value, forceOnline: Boolean = _forceNextOnlineResearch.value) {
        val text = rawText.trim()
        if (text.isBlank() || _isGenerating.value) return

        speechOutput.stop()
        _composerText.value = ""
        _forceNextOnlineResearch.value = false
        _errorMessage.value = null
        _isGenerating.value = true
        _streamingText.value = ""
        _engineStatusLabel.value = "Denkt nach…"

        val persona = _activePersona.value
        val mode = _networkMode.value
        val autoResearch = _autoResearch.value
        val isOnline = networkMonitor.isOnline()

        generationJob?.cancel()
        generationJob = viewModelScope.launch {
            try {
                val sessionId = _currentSessionId.value ?: run {
                    val created = repository.createSession(
                        title = text.take(48),
                        personaId = persona.id
                    )
                    _currentSessionId.value = created
                    created
                }

                val existingHistory = repository.getMessagesOnce(sessionId)
                val speech = if (_autoSpeak.value) answerSpeech() else null
                repository.addMessage(
                    sessionId = sessionId,
                    role = "user",
                    content = text,
                    source = "user"
                )
                if (existingHistory.isEmpty()) {
                    repository.updateSessionTitle(sessionId, text.take(48))
                }

                val activeModel = _activeModelId.value?.let { repository.getModelById(it) }?.takeIf(::isAllowed)

                val result = hybridEngine.generateReply(
                    prompt = text,
                    history = existingHistory,
                    persona = persona,
                    networkMode = mode,
                    autoResearch = autoResearch,
                    isOnline = isOnline,
                    activeModel = activeModel,
                    forceOnlineResearch = forceOnline,
                    isAdult = adultLock.isUnlocked,
                    useVolunteerServer = prefs.useVolunteerServer,
                    askForResearch = { query -> askForResearch(query, inCall = false) },
                    onStatus = { status -> _engineStatusLabel.value = status },
                    onStreamDelta = { delta ->
                        _streamingText.value = delta
                        speech?.onText(delta)
                    }
                )

                result.fold(
                    onSuccess = { reply ->
                        val msgId = repository.addMessage(
                            sessionId = sessionId,
                            role = "assistant",
                            content = reply.text,
                            source = reply.source,
                            sourceDetail = reply.sourceDetail
                        )
                        _streamingText.value = ""
                        if (reply.source == "server") {
                            showTransientBanner("Antwort vom Server")
                        } else if (reply.source != "local") {
                            showTransientBanner("Recherche fertig · Wieder offline")
                        }
                        if (_autoSpeak.value) {
                            speech?.finish(reply.text, msgId) ?: speakText(reply.text, messageId = msgId)
                        }
                    },
                    onFailure = { error ->
                        Log.e(TAG, "Hybrid generation failed", error)
                        _errorMessage.value = error.localizedMessage
                            ?: "Es ist ein Fehler bei der Antwort-Erstellung aufgetreten."
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected chat error", e)
                _errorMessage.value = e.localizedMessage ?: "Unbekannter Fehler."
            } finally {
                _isGenerating.value = false
                _engineStatusLabel.value = null
            }
        }
    }

    private fun currentAccess() = Access(adultLock.isUnlocked, adultLock.hasCode, prefs.useVolunteerServer)

    private fun isAllowed(model: LocalModelEntity): Boolean =
        adultLock.isUnlocked || HuggingFaceModels.isStandard(model.fileName)

    /** Sets the secret code on first use, later checks it. */
    fun unlockAdultArea(code: String): AdultLock.Result =
        adultLock.unlock(code).also { _access.value = currentAccess() }

    fun lockAdultArea() {
        adultLock.lock()
        prefs.useVolunteerServer = false
        _access.value = currentAccess()
        viewModelScope.launch { leaveAdultArea() }
        showTransientBanner("Bereich für Erwachsene ist zu")
    }

    private var leftAppAt: Long? = null

    fun onAppLeft() {
        leftAppAt = SystemClock.elapsedRealtime()
    }

    /** Short trips to other apps, such as the file picker, keep the area open. */
    fun onAppReturned() {
        val away = SystemClock.elapsedRealtime() - (leftAppAt ?: return)
        leftAppAt = null
        if (adultLock.closesItself && adultLock.isUnlocked && away >= CLOSE_AFTER_MILLIS) lockAdultArea()
    }

    /** Stops everything that is only allowed in the unlocked area. */
    private suspend fun leaveAdultArea() {
        hubSearchJob?.cancel()
        _hubSearch.value = HubSearchState()
        if (_activePersona.value == ChatPersona.OPEN) selectPersona(ChatPersona.LISTENER)
        val model = _activeModelId.value?.let { repository.getModelById(it) } ?: return
        if (!isAllowed(model)) {
            generationJob?.cancel()
            // Go back to a normal model if there is one, so that the app keeps working.
            val normal = repository.localModels.first().firstOrNull(::isAllowed)
            _activeModelId.value = normal?.id
            prefs.activeModelId = normal?.id
            localEngine.unload()
        }
    }

    fun setUseVolunteerServer(enabled: Boolean) {
        prefs.useVolunteerServer = enabled && adultLock.isUnlocked
        _access.value = currentAccess()
    }

    fun importLocalModel(uri: Uri) {
        if (_isImportingModel.value || !adultLock.isUnlocked) return
        _isImportingModel.value = true
        _importFeedback.value = null
        viewModelScope.launch {
            when (val res = repository.importModelFromUri(uri)) {
                is ModelImportResult.Success -> {
                    _activeModelId.value = res.model.id
                    prefs.activeModelId = res.model.id
                    _importFeedback.value = "Modell „${res.model.displayName}“ importiert und aktiviert."
                }
                is ModelImportResult.Error -> {
                    _importFeedback.value = res.message
                }
            }
            _isImportingModel.value = false
        }
    }

    fun searchHubModels(query: String) = runHubSearch { hubModels.search(query) }

    fun searchUncensoredHubModels() = runHubSearch { hubModels.searchUncensored() }

    private fun runHubSearch(search: suspend () -> List<HubModel>) {
        if (!adultLock.isUnlocked) return
        hubSearchJob?.cancel()
        hubSearchJob = viewModelScope.launch {
            _hubSearch.value = HubSearchState(isLoading = true)
            _hubSearch.value = try {
                HubSearchState(results = search())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Hugging Face search failed", e)
                HubSearchState(error = "Hugging Face ist gerade nicht erreichbar. Bitte prüfe dein Internet.")
            }
        }
    }

    private fun isAllowed(model: HubModel): Boolean =
        adultLock.isUnlocked || HuggingFaceModels.isStandard(model.localFileName)

    fun downloadHubModel(model: HubModel) {
        if (!isAllowed(model)) return
        val target = repository.downloadTarget(model.localFileName)
        modelStore.download(model.id, model.file, target) { useHubModel(model) }
    }

    /** Activates a downloaded model and, for uncensored ones, the matching open style. */
    fun useHubModel(model: HubModel) {
        viewModelScope.launch {
            val file = repository.downloadTarget(model.localFileName)
            val entity = repository.registerDownloadedModel(file, model.displayName)
            if (!isAllowed(model)) return@launch
            _activeModelId.value = entity.id
            prefs.activeModelId = entity.id
            if (model.isUncensored) selectPersona(ChatPersona.OPEN)
            showTransientBanner("Aktiv: ${model.displayName}")
        }
    }

    fun deleteHubModel(model: HubModel) {
        viewModelScope.launch {
            repository.registerDownloadedModel(
                repository.downloadTarget(model.localFileName), model.displayName
            ).let(::deleteModel)
        }
    }

    fun toggleActiveModel(model: LocalModelEntity) {
        if (_activeModelId.value == model.id) {
            _activeModelId.value = null
            prefs.activeModelId = null
            viewModelScope.launch { localEngine.unload() }
        } else if (isAllowed(model)) {
            _activeModelId.value = model.id
            prefs.activeModelId = model.id
            showTransientBanner("Aktiv: ${model.displayName}")
        }
    }

    fun unloadLocalEngine() {
        viewModelScope.launch {
            localEngine.unload()
            showTransientBanner("Arbeitsspeicher freigegeben")
        }
    }

    fun deleteModel(model: LocalModelEntity) {
        viewModelScope.launch {
            if (_activeModelId.value == model.id) {
                localEngine.unload()
                _activeModelId.value = null
                prefs.activeModelId = null
            }
            repository.deleteModel(model)
            _importFeedback.value = "Modell „${model.displayName}“ entfernt."
        }
    }

    private fun showTransientBanner(message: String) {
        bannerJob?.cancel()
        bannerJob = viewModelScope.launch {
            _transientStatusBanner.value = message
            delay(3000L)
            _transientStatusBanner.value = null
        }
    }

    override fun onCleared() {
        generationJob?.cancel()
        bannerJob?.cancel()
        callTimerJob?.cancel()
        offlineRestartJob?.cancel()
        liveCallManager.release()
        speechInput.release()
        speechOutput.release()
        viewModelScope.launch { localEngine.unload() }
        super.onCleared()
    }

    private data class Access(val isAdult: Boolean, val hasCode: Boolean, val useVolunteerServer: Boolean)

    private data class NavChatBundle(
        val tab: AppDestination,
        val sessions: List<ChatSessionEntity>,
        val sessionId: Long?,
        val messages: List<ChatMessageEntity>,
        val composer: String
    )

    private data class PrefsBundle(
        val networkMode: NetworkMode,
        val themeMode: ThemeMode,
        val largeTextMode: Boolean,
        val persona: ChatPersona,
        val autoSpeak: Boolean,
        val autoResearch: Boolean
    )

    private data class VoiceBundle(
        val rate: Float,
        val pitch: Float,
        val inputState: SpeechInputState,
        val isSpeaking: Boolean,
        val speakingMessageId: Long?
    )

    private data class VoiceLibraryBundle(
        val voices: List<DeviceVoiceInfo>,
        val previewKey: String?,
        val loadKey: String?,
        val error: String?
    )

    private data class GenBundle(
        val isGenerating: Boolean,
        val streamingText: String,
        val engineStatus: String?,
        val banner: String?,
        val error: String?
    )

    private data class ModelBundle(
        val models: List<LocalModelEntity>,
        val activeId: Long?,
        val loadedId: Long?,
        val loading: Boolean,
        val importing: Boolean
    )

    companion object {
        private const val CLOSE_AFTER_MILLIS = 2 * 60_000L
        private const val RESEARCH_QUESTION = "Dazu müsste ich im Internet nachschauen. Soll ich?"
        private const val RESEARCH_STARTED = "Moment, ich schaue nach."
        private const val TAG = "StimmKiViewModel"
    }
}
