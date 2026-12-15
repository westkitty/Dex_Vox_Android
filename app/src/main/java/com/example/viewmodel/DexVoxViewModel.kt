package com.example.viewmodel

import androidx.lifecycle.ViewModel
import com.example.security.Base64Util
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audio.AndroidVoiceAudioController
import com.example.audio.VoiceAudioController
import com.example.data.CastCharacter
import com.example.data.ConnectionState
import com.example.data.DemoDexVoxTransport
import com.example.data.DexVoxHostException
import com.example.data.DexVoxTransport
import com.example.data.LiveEvent
import com.example.data.LivePhase
import com.example.data.ModelPreloadState
import com.example.data.OkHttpDexVoxTransport
import com.example.data.TranscriptMessage
import com.example.data.VoiceBinding
import com.example.data.VoiceProfile
import com.example.data.VoiceReadiness
import com.example.security.DeviceCredentialVault
import com.example.security.HostPairingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class DexVoxUiState(
    val pairingConfig: HostPairingConfig? = null,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val isDemoMode: Boolean = false,
    val showConnectionSheet: Boolean = false,
    val showQuickSettingsSheet: Boolean = false,

    // Live catalog & Quick Settings
    val characters: List<CastCharacter> = emptyList(),
    val selectedCharacterId: String? = null,
    val approvedVoices: List<VoiceProfile> = emptyList(),
    val voiceBindings: Map<String, VoiceBinding> = emptyMap(),
    val voiceReadiness: VoiceReadiness = VoiceReadiness.Unassigned,
    val installedModels: List<String> = emptyList(),
    val selectedModel: String? = null,
    val modelPreloadState: ModelPreloadState = ModelPreloadState.Idle,
    val catalogLoading: Boolean = false,

    // Session & conversation
    val activeSessionToken: String? = null,
    val isLiveVoiceSession: Boolean = false,
    val livePhase: LivePhase = LivePhase.IDLE,
    val isMuted: Boolean = false,
    val isSendingText: Boolean = false,
    val draftText: String = "",
    val failedDraftNotice: String? = null,
    val transcript: List<TranscriptMessage> = emptyList(),
    val waveformBars: List<Float> = List(WAVEFORM_BAR_COUNT) { 0.06f },
    val statusBanner: String? = null,
    val micPermissionDeniedMessage: String? = null
) {
    val selectedCharacter: CastCharacter?
        get() = characters.firstOrNull { it.id == selectedCharacterId }

    val isReadyForText: Boolean
        get() = isDemoMode || connectionState is ConnectionState.Connected

    val canStartLiveTalk: Boolean
        get() = isReadyForText &&
            selectedCharacter != null &&
            voiceReadiness is VoiceReadiness.Ready &&
            !isLiveVoiceSession

    val boundVoiceNameForSelected: String?
        get() {
            val readiness = voiceReadiness
            if (readiness is VoiceReadiness.Ready) return readiness.voiceName
            val speaker = selectedCharacterId ?: return null
            val binding = voiceBindings[speaker] ?: return null
            return approvedVoices.firstOrNull { it.id == binding.profileId }?.name
        }

    companion object {
        const val WAVEFORM_BAR_COUNT = 28
    }
}

class DexVoxViewModel(
    private val credentialVault: DeviceCredentialVault,
    private val audioController: VoiceAudioController = AndroidVoiceAudioController(),
    private val transportFactory: (HostPairingConfig) -> DexVoxTransport = { OkHttpDexVoxTransport(it) },
    private val demoTransportFactory: () -> DexVoxTransport = { DemoDexVoxTransport() }
) : ViewModel() {

    private val _uiState = MutableStateFlow(DexVoxUiState())
    val uiState: StateFlow<DexVoxUiState> = _uiState.asStateFlow()

    private var activeTransport: DexVoxTransport? = null
    private var pollJob: Job? = null
    private var preloadJob: Job? = null
    private val preloadSeq = AtomicLong(0L)
    private val recordedTurnKeys = LinkedHashSet<String>()
    private var currentCursor: Int = 0
    private var pendingPlayedSamples: Int = 0
    private var pendingAudioTurn: Int = 0

    init {
        val saved = credentialVault.load()
        if (saved != null) {
            _uiState.update { it.copy(pairingConfig = saved) }
            connectWithConfig(saved, persist = false)
        }
    }

    fun openConnectionSheet() {
        _uiState.update { it.copy(showConnectionSheet = true) }
    }

    fun closeConnectionSheet() {
        _uiState.update { it.copy(showConnectionSheet = false) }
    }

    fun openQuickSettingsSheet() {
        _uiState.update { it.copy(showQuickSettingsSheet = true) }
    }

    fun closeQuickSettingsSheet() {
        _uiState.update { it.copy(showQuickSettingsSheet = false) }
    }

    fun dismissStatusBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun saveAndConnect(config: HostPairingConfig) {
        connectWithConfig(config, persist = true)
    }

    fun reconnect() {
        val config = _uiState.value.pairingConfig ?: credentialVault.load()
        if (config == null) {
            _uiState.update { it.copy(showConnectionSheet = true) }
            return
        }
        // Reconnect NEVER automatically resends failed drafts or duplicates turns.
        connectWithConfig(config, persist = false)
    }

    fun forgetSavedCredentials() {
        stopLiveTalkInternal(notifyText = null)
        closeActiveSessionAsync()
        credentialVault.clear()
        activeTransport = null
        _uiState.update {
            it.copy(
                pairingConfig = null,
                connectionState = ConnectionState.Disconnected,
                isDemoMode = false,
                characters = emptyList(),
                selectedCharacterId = null,
                approvedVoices = emptyList(),
                voiceBindings = emptyMap(),
                voiceReadiness = VoiceReadiness.Unassigned,
                installedModels = emptyList(),
                selectedModel = null,
                modelPreloadState = ModelPreloadState.Idle,
                statusBanner = "Saved Big Mac credentials removed from Android Keystore."
            )
        }
    }

    fun enterDemoMode() {
        stopLiveTalkInternal(notifyText = null)
        closeActiveSessionAsync()
        val demo = demoTransportFactory()
        activeTransport = demo
        _uiState.update {
            it.copy(
                isDemoMode = true,
                // Demo mode is NEVER reported as ConnectionState.Connected!
                connectionState = ConnectionState.Disconnected,
                showConnectionSheet = false,
                statusBanner = "Offline Demo active — simulated locally, not connected to Big Mac."
            )
        }
        refreshLiveCatalog(demo)
    }

    fun exitDemoMode() {
        stopLiveTalkInternal(notifyText = null)
        closeActiveSessionAsync()
        activeTransport = null
        val saved = credentialVault.load()
        _uiState.update {
            it.copy(
                isDemoMode = false,
                pairingConfig = saved,
                connectionState = ConnectionState.Disconnected,
                characters = emptyList(),
                selectedCharacterId = null,
                approvedVoices = emptyList(),
                voiceBindings = emptyMap(),
                voiceReadiness = VoiceReadiness.Unassigned,
                installedModels = emptyList(),
                selectedModel = null,
                modelPreloadState = ModelPreloadState.Idle,
                transcript = emptyList(),
                statusBanner = "Exited Offline Demo."
            )
        }
        recordedTurnKeys.clear()
        if (saved != null) {
            connectWithConfig(saved, persist = false)
        }
    }

    private fun connectWithConfig(config: HostPairingConfig, persist: Boolean) {
        stopLiveTalkInternal(notifyText = null)
        closeActiveSessionAsync()
        if (persist) {
            credentialVault.save(config)
        }
        val transport = transportFactory(config)
        activeTransport = transport
        _uiState.update {
            it.copy(
                pairingConfig = config,
                isDemoMode = false,
                connectionState = ConnectionState.Connecting,
                statusBanner = null
            )
        }

        viewModelScope.launch {
            val state = transport.probeConnection()
            _uiState.update {
                it.copy(
                    connectionState = state,
                    showConnectionSheet = if (state is ConnectionState.Connected) false else it.showConnectionSheet
                )
            }
            if (state is ConnectionState.Connected) {
                refreshLiveCatalog(transport)
            }
        }
    }

    fun refreshCatalog() {
        val transport = activeTransport ?: return
        if (!_uiState.value.isReadyForText) return
        refreshLiveCatalog(transport)
    }

    private fun refreshLiveCatalog(transport: DexVoxTransport) {
        viewModelScope.launch {
            _uiState.update { it.copy(catalogLoading = true) }
            try {
                val cast = transport.fetchCast()
                val models = runCatching { transport.fetchModels() }.getOrNull()
                val shelf = if (cast.shelfEnabled) {
                    runCatching { transport.fetchVoiceLibrary() }.getOrNull()
                } else {
                    null
                }

                val currentState = _uiState.value
                val stableCharId = currentState.selectedCharacterId
                    ?.takeIf { id -> cast.characters.any { it.id == id } }
                    ?: cast.characters.firstOrNull { it.id == "dexgpt" }?.id
                    ?: cast.characters.firstOrNull()?.id

                val installed = models?.installed.orEmpty()
                val stableModel = currentState.selectedModel
                    ?.takeIf { it in installed }
                    ?: models?.defaultModel?.takeIf { it in installed }
                    ?: installed.firstOrNull()

                val approvedOnly = shelf?.profiles.orEmpty().filter { it.isApprovedAndReady }
                val mergedBindings = shelf?.bindings ?: cast.bindings

                _uiState.update {
                    it.copy(
                        catalogLoading = false,
                        characters = cast.characters,
                        selectedCharacterId = stableCharId,
                        approvedVoices = approvedOnly,
                        voiceBindings = mergedBindings,
                        installedModels = installed,
                        selectedModel = stableModel
                    )
                }

                if (stableCharId != null) {
                    refreshVoiceReadiness(stableCharId)
                }
            } catch (e: Exception) {
                handleTransportFailure(e, fallbackMessage = "Could not load live catalog from Big Mac.")
                _uiState.update { it.copy(catalogLoading = false) }
            }
        }
    }

    fun selectCharacter(characterId: String) {
        val current = _uiState.value
        if (current.selectedCharacterId == characterId) return
        if (current.isLiveVoiceSession) {
            stopLiveTalkInternal(notifyText = "Ended previous live call before switching character.")
        } else {
            closeActiveSessionAsync()
        }
        _uiState.update {
            it.copy(
                selectedCharacterId = characterId,
                voiceReadiness = VoiceReadiness.Checking
            )
        }
        refreshVoiceReadiness(characterId)
    }

    private fun refreshVoiceReadiness(characterId: String) {
        val transport = activeTransport ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(voiceReadiness = VoiceReadiness.Checking) }
            val readiness = try {
                transport.checkVoiceReadiness(characterId)
            } catch (e: Exception) {
                VoiceReadiness.Unavailable(e.message ?: "Voice readiness check failed.")
            }
            if (_uiState.value.selectedCharacterId == characterId) {
                _uiState.update { it.copy(voiceReadiness = readiness) }
            }
        }
    }

    fun assignApprovedVoice(profile: VoiceProfile, confirmedByEar: Boolean = true) {
        val transport = activeTransport ?: return
        val speaker = _uiState.value.selectedCharacter ?: return
        if (!profile.isApprovedAndReady) {
            _uiState.update {
                it.copy(statusBanner = "Only reviewed, approved saved voices can be assigned.")
            }
            return
        }
        if (speaker.isTiger && !confirmedByEar) {
            _uiState.update {
                it.copy(statusBanner = "Shard-God Tiger requires explicit approval of the exact saved Tiger voice.")
            }
            return
        }
        viewModelScope.launch {
            try {
                transport.bindVoice(speaker.id, profile, reviewed = confirmedByEar)
                refreshVoiceReadiness(speaker.id)
                val shelf = runCatching { transport.fetchVoiceLibrary() }.getOrNull()
                if (shelf != null) {
                    _uiState.update {
                        it.copy(
                            approvedVoices = shelf.profiles.filter { p -> p.isApprovedAndReady },
                            voiceBindings = shelf.bindings,
                            statusBanner = "Assigned '${profile.name}' to ${speaker.name}."
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(statusBanner = e.message ?: "Voice assignment was rejected by Big Mac.")
                }
                refreshVoiceReadiness(speaker.id)
            }
        }
    }

    /**
     * Selects an installed model from the live catalog and triggers preload
     * (`POST /api/live/prepare-model`). Uses a strictly monotonic sequence ID
     * so out-of-order or stale preload responses are always ignored.
     */
    fun selectModel(modelName: String) {
        val current = _uiState.value
        if (modelName !in current.installedModels) return
        if (current.isLiveVoiceSession) {
            stopLiveTalkInternal(notifyText = "Ended live call before switching local model.")
        } else {
            closeActiveSessionAsync()
        }

        val seq = preloadSeq.incrementAndGet()
        preloadJob?.cancel()
        _uiState.update {
            it.copy(
                selectedModel = modelName,
                modelPreloadState = ModelPreloadState.Loading(seq, modelName)
            )
        }

        val transport = activeTransport ?: return
        preloadJob = viewModelScope.launch {
            try {
                val result = transport.prepareModel(modelName)
                // Ignore stale preload result if user already selected another model
                if (preloadSeq.get() != seq) return@launch
                _uiState.update {
                    it.copy(
                        modelPreloadState = ModelPreloadState.Ready(
                            modelName = result.loadedModel,
                            idleSeconds = result.idleSeconds,
                            reused = result.reused
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (preloadSeq.get() != seq) return@launch
                _uiState.update {
                    it.copy(
                        modelPreloadState = ModelPreloadState.Failed(
                            modelName = modelName,
                            detail = e.message ?: "Model preload failed on Big Mac."
                        )
                    )
                }
            }
        }
    }

    fun updateDraftText(text: String) {
        _uiState.update {
            it.copy(
                draftText = text,
                failedDraftNotice = if (text.isBlank()) null else it.failedDraftNotice
            )
        }
    }

    /**
     * Sends a text turn without requiring microphone permission or an approved voice.
     * On failure, preserves the draft in the composer and never auto-resends on reconnect.
     */
    fun sendTextMessage() {
        val state = _uiState.value
        val draft = state.draftText.trim()
        if (draft.isEmpty() || state.isSendingText) return

        val transport = activeTransport
        if (transport == null || !state.isReadyForText) {
            _uiState.update {
                it.copy(failedDraftNotice = "Big Mac is not connected. Draft preserved — reconnect and tap Send when ready.")
            }
            return
        }

        val speaker = state.selectedCharacter ?: CastCharacter("dexgpt", "DexGPT", "")
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSendingText = true,
                    failedDraftNotice = null,
                    livePhase = if (it.isLiveVoiceSession) it.livePhase else LivePhase.THINKING
                )
            }

            try {
                var token = _uiState.value.activeSessionToken
                if (token == null) {
                    val session = transport.startSession(
                        speakerId = speaker.id,
                        model = _uiState.value.selectedModel,
                        textOnly = true
                    )
                    token = session.sessionToken
                    currentCursor = 0
                    _uiState.update {
                        it.copy(
                            activeSessionToken = token,
                            isLiveVoiceSession = false
                        )
                    }
                    startPollingLoop(transport, token, isVoiceSession = false)
                }

                transport.sendText(token, draft)
                // Clear draft ONLY after Big Mac accepted the turn
                _uiState.update {
                    it.copy(
                        draftText = "",
                        isSendingText = false,
                        failedDraftNotice = null
                    )
                }
            } catch (e: Exception) {
                // Retain draft untouched on failure!
                handleTransportFailure(e, fallbackMessage = "Send failed — draft preserved.")
                _uiState.update {
                    it.copy(
                        isSendingText = false,
                        livePhase = if (it.isLiveVoiceSession) it.livePhase else LivePhase.IDLE,
                        failedDraftNotice = e.message
                            ?: "Send failed. Your draft is preserved and will not resend automatically."
                    )
                }
            }
        }
    }

    fun onMicPermissionDenied() {
        _uiState.update {
            it.copy(
                micPermissionDeniedMessage = "Microphone permission denied. Live Talk stays off, and Text Chat continues working without the mic."
            )
        }
    }

    fun clearMicPermissionDeniedMessage() {
        _uiState.update { it.copy(micPermissionDeniedMessage = null) }
    }

    /**
     * Explicitly starts Live Talk after microphone permission is confirmed and the
     * character's exact approved voice passes host readiness (enforcing Tiger's rule).
     */
    fun startLiveTalk() {
        val state = _uiState.value
        val transport = activeTransport
        if (transport == null || !state.isReadyForText) {
            _uiState.update { it.copy(statusBanner = "Connect to Big Mac before starting Live Talk.") }
            return
        }
        val speaker = state.selectedCharacter
        if (speaker == null) {
            _uiState.update { it.copy(statusBanner = "Choose a character in Quick Settings first.") }
            return
        }
        if (state.voiceReadiness !is VoiceReadiness.Ready) {
            val msg = if (speaker.isTiger) {
                "Shard-God Tiger speaks only with the exact saved Tiger voice. Text chat remains usable."
            } else {
                "Assign an approved saved voice for ${speaker.name} before starting Live Talk. Text chat remains usable."
            }
            _uiState.update { it.copy(statusBanner = msg) }
            return
        }

        viewModelScope.launch {
            closeActiveSessionSync()
            _uiState.update {
                it.copy(
                    statusBanner = null,
                    micPermissionDeniedMessage = null,
                    isMuted = false
                )
            }
            try {
                val session = transport.startSession(
                    speakerId = speaker.id,
                    model = _uiState.value.selectedModel,
                    textOnly = false
                )
                currentCursor = 0
                pendingPlayedSamples = 0
                pendingAudioTurn = 0
                _uiState.update {
                    it.copy(
                        activeSessionToken = session.sessionToken,
                        isLiveVoiceSession = true,
                        livePhase = LivePhase.LISTENING,
                        isMuted = false
                    )
                }
                startPollingLoop(transport, session.sessionToken, isVoiceSession = true)
                beginMicCapture(transport, session.sessionToken)
            } catch (e: Exception) {
                audioController.releaseMicrophone()
                handleTransportFailure(e, fallbackMessage = "Could not start Live Talk on Big Mac.")
                _uiState.update {
                    it.copy(
                        isLiveVoiceSession = false,
                        livePhase = LivePhase.IDLE,
                        statusBanner = e.message ?: "Live Talk could not start. Text chat remains usable."
                    )
                }
            }
        }
    }

    private fun beginMicCapture(transport: DexVoxTransport, sessionToken: String) {
        if (!_uiState.value.isLiveVoiceSession || _uiState.value.isMuted) return
        _uiState.update { it.copy(livePhase = LivePhase.LISTENING) }
        audioController.startListening(
            scope = viewModelScope,
            onLevel = { level -> pushWaveformLevel(level) },
            onUtteranceReady = { pcm16k ->
                submitCapturedUtterance(transport, sessionToken, pcm16k)
            },
            onError = { err ->
                viewModelScope.launch {
                    stopLiveTalkInternal(notifyText = err)
                }
            }
        )
    }

    private fun submitCapturedUtterance(
        transport: DexVoxTransport,
        sessionToken: String,
        pcm16k: ByteArray
    ) {
        viewModelScope.launch {
            if (_uiState.value.activeSessionToken != sessionToken || !_uiState.value.isLiveVoiceSession) {
                return@launch
            }
            audioController.releaseMicrophone()
            _uiState.update { it.copy(livePhase = LivePhase.TRANSCRIBING) }
            try {
                transport.sendUtterance(sessionToken, pcm16k)
            } catch (e: Exception) {
                handleTransportFailure(e, fallbackMessage = "Voice turn failed to reach Big Mac.")
                if (_uiState.value.isLiveVoiceSession && !_uiState.value.isMuted) {
                    beginMicCapture(transport, sessionToken)
                }
            }
        }
    }

    fun finishTurnNow() {
        if (_uiState.value.isLiveVoiceSession && _uiState.value.livePhase == LivePhase.LISTENING) {
            audioController.finishTurnNow()
        }
    }

    fun toggleMute() {
        val state = _uiState.value
        if (!state.isLiveVoiceSession) return
        val nextMuted = !state.isMuted
        if (nextMuted) {
            audioController.setMuted(true)
            audioController.releaseMicrophone()
            _uiState.update {
                it.copy(
                    isMuted = true,
                    livePhase = if (it.livePhase == LivePhase.LISTENING) LivePhase.MUTED else it.livePhase,
                    waveformBars = List(DexVoxUiState.WAVEFORM_BAR_COUNT) { 0.06f }
                )
            }
        } else {
            audioController.setMuted(false)
            _uiState.update { it.copy(isMuted = false) }
            val transport = activeTransport
            val token = state.activeSessionToken
            if (transport != null && token != null && state.livePhase == LivePhase.MUTED) {
                beginMicCapture(transport, token)
            }
        }
    }

    fun interruptSpeaking() {
        val transport = activeTransport ?: return
        val token = _uiState.value.activeSessionToken ?: return
        audioController.stopPlayback()
        viewModelScope.launch {
            runCatching { transport.interrupt(token) }
            if (_uiState.value.isLiveVoiceSession && !_uiState.value.isMuted) {
                beginMicCapture(transport, token)
            } else {
                _uiState.update { it.copy(livePhase = if (it.isMuted) LivePhase.MUTED else LivePhase.IDLE) }
            }
        }
    }

    fun stopLiveTalk() {
        stopLiveTalkInternal(notifyText = "Live Talk stopped. Microphone released.")
    }

    /**
     * Invoked from MainActivity ON_STOP lifecycle event. Strictly releases the
     * microphone on screen backgrounding so no background capture ever occurs.
     */
    fun onAppBackgrounded() {
        if (_uiState.value.isLiveVoiceSession || audioController.isMicrophoneActive) {
            stopLiveTalkInternal(notifyText = "Live Talk paused and microphone released on backgrounding.")
        }
    }

    private fun stopLiveTalkInternal(notifyText: String?) {
        audioController.releaseMicrophone()
        audioController.stopPlayback()
        val wasVoice = _uiState.value.isLiveVoiceSession
        if (wasVoice) {
            pollJob?.cancel()
            pollJob = null
            closeActiveSessionAsync()
        }
        _uiState.update {
            it.copy(
                isLiveVoiceSession = false,
                livePhase = LivePhase.IDLE,
                isMuted = false,
                waveformBars = List(DexVoxUiState.WAVEFORM_BAR_COUNT) { 0.06f },
                statusBanner = notifyText ?: it.statusBanner
            )
        }
    }

    private fun startPollingLoop(
        transport: DexVoxTransport,
        sessionToken: String,
        isVoiceSession: Boolean
    ) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (isActive && _uiState.value.activeSessionToken == sessionToken) {
                try {
                    val result = transport.poll(sessionToken, currentCursor)
                    currentCursor = result.cursor
                    for (event in result.events) {
                        handleLiveEvent(transport, sessionToken, event, isVoiceSession)
                    }
                    if (result.closed) {
                        audioController.releaseMicrophone()
                        audioController.stopPlayback()
                        _uiState.update {
                            it.copy(
                                activeSessionToken = null,
                                isLiveVoiceSession = false,
                                livePhase = LivePhase.IDLE,
                                statusBanner = "Session closed by Big Mac."
                            )
                        }
                        break
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    handleTransportFailure(e, fallbackMessage = "Connection to Big Mac dropped.")
                    audioController.releaseMicrophone()
                    audioController.stopPlayback()
                    _uiState.update {
                        it.copy(
                            activeSessionToken = null,
                            isLiveVoiceSession = false,
                            livePhase = LivePhase.IDLE
                        )
                    }
                    break
                }
                delay(120)
            }
        }
    }

    private suspend fun handleLiveEvent(
        transport: DexVoxTransport,
        sessionToken: String,
        event: LiveEvent,
        isVoiceSession: Boolean
    ) {
        val speakerName = _uiState.value.selectedCharacter?.name ?: "Dex Vox"
        when (event) {
            is LiveEvent.Transcribing -> {
                _uiState.update { it.copy(livePhase = LivePhase.TRANSCRIBING) }
            }

            is LiveEvent.Thinking -> {
                _uiState.update { it.copy(livePhase = LivePhase.THINKING) }
            }

            is LiveEvent.AudioChunk -> {
                if (pendingAudioTurn != event.turn) {
                    pendingAudioTurn = event.turn
                    pendingPlayedSamples = 0
                }
                _uiState.update { it.copy(livePhase = LivePhase.SPEAKING) }
                val wavBytes = runCatching { Base64Util.decode(event.wavBase64) }.getOrNull()
                if (wavBytes != null && wavBytes.isNotEmpty()) {
                    val played = runCatching {
                        audioController.playWavChunk(wavBytes, event.samples) { level ->
                            pushWaveformLevel(level)
                        }
                    }.getOrElse { err ->
                        _uiState.update { it.copy(statusBanner = err.message ?: "Unverified reply audio.") }
                        0
                    }
                    pendingPlayedSamples += played
                }
            }

            is LiveEvent.Drained -> {
                val samplesToAck = if (pendingPlayedSamples > 0) pendingPlayedSamples else event.samples
                val ack = runCatching {
                    transport.ackHeard(sessionToken, event.turn, samplesToAck)
                }.getOrNull()
                pendingPlayedSamples = 0
                if (ack?.heard == true) {
                    appendTurnIfNew(
                        sessionToken = sessionToken,
                        turn = event.turn,
                        speakerName = speakerName,
                        userInput = ack.input.orEmpty(),
                        replyText = ack.reply.orEmpty(),
                        isVoiceTurn = true
                    )
                }
                if (isVoiceSession && _uiState.value.isLiveVoiceSession) {
                    if (_uiState.value.isMuted) {
                        _uiState.update { it.copy(livePhase = LivePhase.MUTED) }
                    } else {
                        beginMicCapture(transport, sessionToken)
                    }
                } else {
                    _uiState.update { it.copy(livePhase = LivePhase.IDLE) }
                }
            }

            is LiveEvent.Transcript -> {
                appendTurnIfNew(
                    sessionToken = sessionToken,
                    turn = event.turn,
                    speakerName = speakerName,
                    userInput = event.input,
                    replyText = event.reply,
                    isVoiceTurn = false
                )
                if (!_uiState.value.isLiveVoiceSession) {
                    _uiState.update { it.copy(livePhase = LivePhase.IDLE) }
                }
            }

            is LiveEvent.Review -> {
                _uiState.update { it.copy(statusBanner = "Big Mac heard: ${event.text}") }
            }

            is LiveEvent.Empty -> {
                _uiState.update { it.copy(statusBanner = "No speech recognized in that turn.") }
                if (isVoiceSession && _uiState.value.isLiveVoiceSession && !_uiState.value.isMuted) {
                    beginMicCapture(transport, sessionToken)
                }
            }

            is LiveEvent.Error -> {
                _uiState.update {
                    it.copy(
                        statusBanner = event.detail,
                        livePhase = if (it.isLiveVoiceSession && !it.isMuted) LivePhase.LISTENING else LivePhase.IDLE
                    )
                }
                if (isVoiceSession && _uiState.value.isLiveVoiceSession && !_uiState.value.isMuted) {
                    beginMicCapture(transport, sessionToken)
                }
            }
        }
    }

    private fun appendTurnIfNew(
        sessionToken: String,
        turn: Int,
        speakerName: String,
        userInput: String,
        replyText: String,
        isVoiceTurn: Boolean
    ) {
        val userKey = "$sessionToken:$turn:u"
        val replyKey = "$sessionToken:$turn:r"
        val additions = mutableListOf<TranscriptMessage>()
        if (userInput.isNotBlank() && recordedTurnKeys.add(userKey)) {
            additions.add(
                TranscriptMessage(
                    key = userKey,
                    turn = turn,
                    speakerLabel = "You",
                    isUser = true,
                    text = userInput,
                    isVoiceTurn = isVoiceTurn
                )
            )
        }
        if (replyText.isNotBlank() && recordedTurnKeys.add(replyKey)) {
            additions.add(
                TranscriptMessage(
                    key = replyKey,
                    turn = turn,
                    speakerLabel = speakerName,
                    isUser = false,
                    text = replyText,
                    isVoiceTurn = isVoiceTurn
                )
            )
        }
        if (additions.isNotEmpty()) {
            _uiState.update { it.copy(transcript = it.transcript + additions) }
        }
    }

    private fun pushWaveformLevel(level: Float) {
        val clamped = level.coerceIn(0.05f, 1.0f)
        _uiState.update { state ->
            val shifted = state.waveformBars.drop(1) + clamped
            state.copy(waveformBars = shifted)
        }
    }

    private fun handleTransportFailure(error: Throwable, fallbackMessage: String) {
        val hostLabel = _uiState.value.pairingConfig?.let { "${it.host}:${it.port}" } ?: "Big Mac"
        if (_uiState.value.isDemoMode) {
            _uiState.update { it.copy(statusBanner = error.message ?: fallbackMessage) }
            return
        }
        val wrongHost = com.example.security.PinnedHostTlsFactory.unwrapWrongHostIdentity(error)
        if (wrongHost != null) {
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.WrongHostIdentity(
                        hostLabel = hostLabel,
                        expectedPin = wrongHost.expectedPin,
                        observedPin = wrongHost.observedPin
                    ),
                    statusBanner = "Host identity mismatch — connection blocked."
                )
            }
            return
        }
        if (error is DexVoxHostException) {
            when (error.code) {
                "unpaired" -> _uiState.update {
                    it.copy(
                        connectionState = ConnectionState.Unpaired(hostLabel, error.message),
                        statusBanner = error.message
                    )
                }

                "backend_not_ready" -> _uiState.update {
                    it.copy(
                        connectionState = ConnectionState.BackendNotReady(hostLabel, error.message),
                        statusBanner = error.message
                    )
                }

                else -> _uiState.update { it.copy(statusBanner = error.message) }
            }
            return
        }
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Unreachable(
                    hostLabel = hostLabel,
                    detail = error.message ?: fallbackMessage
                ),
                statusBanner = error.message ?: fallbackMessage
            )
        }
    }

    private fun closeActiveSessionAsync() {
        val transport = activeTransport
        val token = _uiState.value.activeSessionToken
        pollJob?.cancel()
        pollJob = null
        _uiState.update { it.copy(activeSessionToken = null, isLiveVoiceSession = false) }
        if (transport != null && token != null) {
            viewModelScope.launch {
                runCatching { transport.closeSession(token) }
            }
        }
    }

    private suspend fun closeActiveSessionSync() {
        val transport = activeTransport
        val token = _uiState.value.activeSessionToken
        pollJob?.cancel()
        pollJob = null
        _uiState.update { it.copy(activeSessionToken = null, isLiveVoiceSession = false) }
        if (transport != null && token != null) {
            runCatching { transport.closeSession(token) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioController.releaseMicrophone()
        audioController.stopPlayback()
        pollJob?.cancel()
        preloadJob?.cancel()
    }

    class Factory(
        private val vault: DeviceCredentialVault
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DexVoxViewModel(credentialVault = vault) as T
        }
    }
}
