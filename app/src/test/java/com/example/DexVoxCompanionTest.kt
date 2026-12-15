package com.example

import com.example.audio.VoiceAudioController
import com.example.audio.WavDecoder
import com.example.data.CastCatalog
import com.example.data.CastCharacter
import com.example.data.ConnectionState
import com.example.data.DemoDexVoxTransport
import com.example.data.DexVoxHostException
import com.example.data.DexVoxTransport
import com.example.data.HealthIdentity
import com.example.data.HeardAckResult
import com.example.data.LiveEvent
import com.example.data.LivePhase
import com.example.data.LivePollResult
import com.example.data.LiveSessionInfo
import com.example.data.ModelCatalog
import com.example.data.ModelPreloadState
import com.example.data.PrepareModelResult
import com.example.data.ReadableLabelFormatter
import com.example.data.ServiceReadiness
import com.example.data.VoiceBinding
import com.example.data.VoiceLibraryResult
import com.example.data.VoiceProfile
import com.example.data.VoiceReadiness
import com.example.security.Base64Util
import com.example.security.HostPairingConfig
import com.example.security.InMemoryCredentialVault
import com.example.security.WrongHostIdentityException
import com.example.viewmodel.DexVoxViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DexVoxCompanionTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val samplePin = "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
    private val sampleConfig = HostPairingConfig(
        host = "100.64.10.2",
        port = 4299,
        hostFingerprint = samplePin,
        deviceId = "dev-a1b2c3",
        deviceName = "Galaxy S21+",
        deviceToken = "secret_revocable_token_1234567890"
    )

    @Test
    fun `pairing bundle parser extracts host, pin, and token cleanly and recognizes private routes`() {
        val json = """
            {"host":"100.64.10.2","port":4299,"fingerprint":"$samplePin","device_id":"dev-1","device_name":"Tab S9 Ultra","token":"tok_1234567890abcdef"}
        """.trimIndent()
        val parsed = HostPairingConfig.parsePairingBundle(json).getOrThrow()
        assertEquals("100.64.10.2", parsed.host)
        assertEquals(4299, parsed.port)
        assertEquals(samplePin, parsed.hostFingerprint)
        assertEquals("Tab S9 Ultra", parsed.deviceName)
        assertEquals("https://100.64.10.2:4299", parsed.baseUrl())
        assertTrue(HostPairingConfig.isTailscaleOrPrivateHost("100.64.10.2"))
        assertTrue(HostPairingConfig.isTailscaleOrPrivateHost("big-mac.tailnet-abc.ts.net"))
        assertFalse(HostPairingConfig.isTailscaleOrPrivateHost("8.8.8.8"))
    }

    @Test
    fun `wav decoder parses 24kHz mono WAV and readable model formatter cleans tags`() {
        val wav = DemoDexVoxTransport.generateDemoToneWav24k(durationSeconds = 0.5)
        val decoded = WavDecoder.decode(wav)
        assertNotNull(decoded)
        assertEquals(24000, decoded!!.sampleRate)
        assertEquals(1, decoded.channels)
        assertEquals(12000, decoded.sampleCount)
        assertEquals("Qwen2.5 (3b)", ReadableLabelFormatter.formatModelName("qwen2.5:3b"))
        assertEquals("Llama3.2", ReadableLabelFormatter.formatModelName("llama3.2:latest"))
    }

    @Test
    fun `connection setup distinguishes unreachable, wrong identity, unpaired, backend not ready, and demo mode`() =
        runTest(testDispatcher) {
            val fakeTransport = FakeDexVoxTransport()
            val vm = DexVoxViewModel(
                credentialVault = InMemoryCredentialVault(),
                audioController = FakeVoiceAudioController(),
                transportFactory = { fakeTransport }
            )

            // 1. Wrong host identity
            fakeTransport.probeResult = ConnectionState.WrongHostIdentity(
                hostLabel = "100.64.10.2:4299",
                expectedPin = samplePin,
                observedPin = "sha256/BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB="
            )
            vm.saveAndConnect(sampleConfig)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.connectionState is ConnectionState.WrongHostIdentity)

            // 2. Unpaired / revoked
            fakeTransport.probeResult = ConnectionState.Unpaired("100.64.10.2:4299", "Revoked")
            vm.reconnect()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.connectionState is ConnectionState.Unpaired)

            // 3. Backend not ready
            fakeTransport.probeResult = ConnectionState.BackendNotReady("100.64.10.2:4299", "Ollama starting")
            vm.reconnect()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.connectionState is ConnectionState.BackendNotReady)

            // 4. Unreachable
            fakeTransport.probeResult = ConnectionState.Unreachable("100.64.10.2:4299", "Timed out")
            vm.reconnect()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.connectionState is ConnectionState.Unreachable)

            // 5. Demo Mode is visibly separate and NEVER reported as Connected
            vm.enterDemoMode()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isDemoMode)
            assertFalse(vm.uiState.value.connectionState is ConnectionState.Connected)
        }

    @Test
    fun `stale model preload result is ignored when user selects a newer model`() =
        runTest(testDispatcher) {
            val fakeTransport = FakeDexVoxTransport()
            val firstGate = CompletableDeferred<PrepareModelResult>()
            val secondGate = CompletableDeferred<PrepareModelResult>()
            fakeTransport.preloadGates["qwen2.5:3b"] = firstGate
            fakeTransport.preloadGates["llama3.2:3b"] = secondGate

            val vm = DexVoxViewModel(
                credentialVault = InMemoryCredentialVault(),
                audioController = FakeVoiceAudioController(),
                transportFactory = { fakeTransport }
            )
            vm.saveAndConnect(sampleConfig)
            advanceUntilIdle()

            vm.selectModel("qwen2.5:3b")
            assertTrue(vm.uiState.value.modelPreloadState is ModelPreloadState.Loading)

            // Rapidly switch before first finishes
            vm.selectModel("llama3.2:3b")
            secondGate.complete(PrepareModelResult("llama3.2:3b", 90, false))
            advanceUntilIdle()

            // First (stale) preload finishes later and MUST be ignored
            firstGate.complete(PrepareModelResult("qwen2.5:3b", 90, false))
            advanceUntilIdle()

            val finalPreload = vm.uiState.value.modelPreloadState as ModelPreloadState.Ready
            assertEquals("llama3.2:3b", finalPreload.modelName)
        }

    @Test
    fun `shard-god tiger blocks live talk without exact saved tiger voice while keeping text chat usable`() =
        runTest(testDispatcher) {
            val fakeTransport = FakeDexVoxTransport()
            fakeTransport.voiceReadinessBySpeaker["tiger"] =
                VoiceReadiness.Unavailable("Exact saved Tiger voice not installed")
            val fakeAudio = FakeVoiceAudioController()

            val vm = DexVoxViewModel(
                credentialVault = InMemoryCredentialVault(),
                audioController = fakeAudio,
                transportFactory = { fakeTransport }
            )
            vm.saveAndConnect(sampleConfig)
            advanceUntilIdle()

            vm.selectCharacter("tiger")
            advanceUntilIdle()
            assertFalse(vm.uiState.value.canStartLiveTalk)

            // Attempting Live Talk fails closed with clear explanation and zero mic activation
            vm.startLiveTalk()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isLiveVoiceSession)
            assertFalse(fakeAudio.isMicrophoneActive)
            assertTrue(vm.uiState.value.statusBanner.orEmpty().contains("Tiger"))

            // Text chat works cleanly with mic off
            vm.updateDraftText("Hello Tiger")
            vm.sendTextMessage()
            advanceTimeBy(300)
            runCurrent()
            assertEquals("", vm.uiState.value.draftText)
            assertEquals(2, vm.uiState.value.transcript.size)
            assertEquals("Shard-God Tiger", vm.uiState.value.transcript[1].speakerLabel)
            assertFalse(fakeAudio.isMicrophoneActive)
            vm.forgetSavedCredentials()
            advanceUntilIdle()
        }

    @Test
    fun `two text turns work with mic off, failed send retains draft, and reconnect never resends or duplicates`() =
        runTest(testDispatcher) {
            val fakeTransport = FakeDexVoxTransport()
            val fakeAudio = FakeVoiceAudioController()
            val vm = DexVoxViewModel(
                credentialVault = InMemoryCredentialVault(),
                audioController = fakeAudio,
                transportFactory = { fakeTransport }
            )
            vm.saveAndConnect(sampleConfig)
            advanceUntilIdle()

            // Two text turns without touching mic
            vm.updateDraftText("First check")
            vm.sendTextMessage()
            advanceTimeBy(300)
            runCurrent()
            vm.updateDraftText("Second check")
            vm.sendTextMessage()
            advanceTimeBy(300)
            runCurrent()

            assertEquals(4, vm.uiState.value.transcript.size)
            assertEquals(2, fakeTransport.textSendCount)
            assertFalse(fakeAudio.isMicrophoneActive)

            // Dropped connection on third send retains draft
            fakeTransport.failNextSend = true
            vm.updateDraftText("Unsent draft during outage")
            vm.sendTextMessage()
            advanceTimeBy(300)
            runCurrent()

            assertEquals("Unsent draft during outage", vm.uiState.value.draftText)
            assertTrue(vm.uiState.value.failedDraftNotice != null)

            // Reconnect must NOT auto-resend the draft or duplicate earlier turns
            fakeTransport.failNextSend = false
            vm.reconnect()
            advanceUntilIdle()

            assertEquals("Unsent draft during outage", vm.uiState.value.draftText)
            assertEquals(2, fakeTransport.textSendCount)
            assertEquals(4, vm.uiState.value.transcript.size)
        }

    @Test
    fun `live talk plays host audio, appends speaker-labeled transcript, and releases mic on mute, stop, and background`() =
        runTest(testDispatcher) {
            val fakeTransport = FakeDexVoxTransport()
            val fakeAudio = FakeVoiceAudioController()
            val vm = DexVoxViewModel(
                credentialVault = InMemoryCredentialVault(),
                audioController = fakeAudio,
                transportFactory = { fakeTransport }
            )
            vm.saveAndConnect(sampleConfig)
            advanceUntilIdle()

            vm.selectCharacter("dexgpt")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.canStartLiveTalk)

            vm.startLiveTalk()
            advanceTimeBy(200)
            runCurrent()
            assertTrue(vm.uiState.value.isLiveVoiceSession)
            assertTrue(fakeAudio.isMicrophoneActive)
            assertEquals(LivePhase.LISTENING, vm.uiState.value.livePhase)

            // Simulate captured 16 kHz utterance
            fakeAudio.emitFakeUtterance(ByteArray(16000))
            advanceTimeBy(400)
            runCurrent()

            assertEquals(1, fakeAudio.playedChunkCount)
            assertEquals(1, fakeTransport.heardAckCount)
            assertEquals(2, vm.uiState.value.transcript.size)
            assertEquals("You", vm.uiState.value.transcript[0].speakerLabel)
            assertEquals("DexGPT", vm.uiState.value.transcript[1].speakerLabel)

            // Mute releases mic immediately
            vm.toggleMute()
            advanceTimeBy(200)
            runCurrent()
            assertTrue(vm.uiState.value.isMuted)
            assertFalse(fakeAudio.isMicrophoneActive)
            assertEquals(LivePhase.MUTED, vm.uiState.value.livePhase)

            // Unmute then Stop releases mic and ends session
            vm.toggleMute()
            advanceTimeBy(200)
            runCurrent()
            assertTrue(fakeAudio.isMicrophoneActive)

            vm.stopLiveTalk()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isLiveVoiceSession)
            assertFalse(fakeAudio.isMicrophoneActive)
            assertEquals(LivePhase.IDLE, vm.uiState.value.livePhase)

            // Start again and verify ON_STOP backgrounding also releases mic
            vm.startLiveTalk()
            advanceTimeBy(200)
            runCurrent()
            assertTrue(fakeAudio.isMicrophoneActive)
            vm.onAppBackgrounded()
            advanceUntilIdle()
            assertFalse(fakeAudio.isMicrophoneActive)
            assertFalse(vm.uiState.value.isLiveVoiceSession)
        }

    @Test
    fun `wrong host identity error during active transport call maps cleanly to WrongHostIdentity`() =
        runTest(testDispatcher) {
            val fakeTransport = FakeDexVoxTransport()
            val vm = DexVoxViewModel(
                credentialVault = InMemoryCredentialVault(),
                audioController = FakeVoiceAudioController(),
                transportFactory = { fakeTransport }
            )
            vm.saveAndConnect(sampleConfig)
            advanceUntilIdle()

            fakeTransport.customSendError = WrongHostIdentityException(samplePin, "sha256/WRONGPIN")
            vm.updateDraftText("Check identity")
            vm.sendTextMessage()
            advanceTimeBy(300)
            runCurrent()

            assertTrue(vm.uiState.value.connectionState is ConnectionState.WrongHostIdentity)
            assertEquals("Check identity", vm.uiState.value.draftText)
            vm.forgetSavedCredentials()
            advanceUntilIdle()
        }

    private class FakeVoiceAudioController : VoiceAudioController {
        override var isMicrophoneActive: Boolean = false
            private set

        var playedChunkCount: Int = 0
        private var utteranceCallback: ((ByteArray) -> Unit)? = null

        override fun startListening(
            scope: CoroutineScope,
            onLevel: (Float) -> Unit,
            onUtteranceReady: (ByteArray) -> Unit,
            onError: (String) -> Unit
        ) {
            isMicrophoneActive = true
            utteranceCallback = onUtteranceReady
        }

        fun emitFakeUtterance(pcm: ByteArray) {
            utteranceCallback?.invoke(pcm)
        }

        override fun setMuted(muted: Boolean) {
            if (muted) isMicrophoneActive = false
        }

        override fun finishTurnNow() {}

        override fun releaseMicrophone() {
            isMicrophoneActive = false
        }

        override suspend fun playWavChunk(
            wavBytes: ByteArray,
            expectedSamples: Int,
            onLevel: (Float) -> Unit
        ): Int {
            playedChunkCount += 1
            return expectedSamples
        }

        override fun stopPlayback() {}
    }

    private class FakeDexVoxTransport : DexVoxTransport {
        override val isDemo: Boolean = false

        var probeResult: ConnectionState = ConnectionState.Connected(
            hostLabel = "100.64.10.2:4299",
            deviceName = "Galaxy S21+",
            identity = HealthIdentity("Dex Vox", "2", "7b22ad9ab18e", 1, false),
            readiness = ServiceReadiness("available", "configured", "available", mapOf("dexgpt" to "ready"))
        )

        val voiceReadinessBySpeaker = mutableMapOf<String, VoiceReadiness>(
            "dexgpt" to VoiceReadiness.Ready("DexGPT Approved"),
            "tiger" to VoiceReadiness.Unassigned
        )

        val preloadGates = mutableMapOf<String, CompletableDeferred<PrepareModelResult>>()
        var failNextSend: Boolean = false
        var customSendError: Throwable? = null
        var textSendCount: Int = 0
        var heardAckCount: Int = 0

        private var turn = 0
        private var seq = 0
        private val queue = ArrayDeque<LiveEvent>()

        override suspend fun probeConnection(): ConnectionState = probeResult

        override suspend fun fetchCast(): CastCatalog = CastCatalog(
            characters = listOf(
                CastCharacter("tiger", "Shard-God Tiger", "Starsilk"),
                CastCharacter("dexgpt", "DexGPT", "Working companion")
            ),
            talkEnabled = true,
            micEnabled = true,
            liveEnabled = true,
            shelfEnabled = true,
            bindings = mapOf("dexgpt" to VoiceBinding("vp1", "fp1", "dexdiffusion", true))
        )

        override suspend fun fetchModels(): ModelCatalog = ModelCatalog(
            installed = listOf("qwen2.5:3b", "llama3.2:3b"),
            defaultModel = "qwen2.5:3b"
        )

        override suspend fun fetchVoiceLibrary(): VoiceLibraryResult = VoiceLibraryResult(
            profiles = listOf(VoiceProfile("vp1", "DexGPT Approved", "dexdiffusion", "fp1", "approved", true)),
            bindings = mapOf("dexgpt" to VoiceBinding("vp1", "fp1", "dexdiffusion", true)),
            readinessBySpeaker = voiceReadinessBySpeaker
        )

        override suspend fun checkVoiceReadiness(speakerId: String): VoiceReadiness =
            voiceReadinessBySpeaker[speakerId] ?: VoiceReadiness.Unassigned

        override suspend fun bindVoice(speakerId: String, profile: VoiceProfile, reviewed: Boolean): Boolean = true

        override suspend fun prepareModel(modelName: String): PrepareModelResult {
            val gate = preloadGates[modelName]
            if (gate != null) return gate.await()
            return PrepareModelResult(modelName, 90, false)
        }

        override suspend fun startSession(
            speakerId: String,
            model: String?,
            textOnly: Boolean,
            noHistory: Boolean,
            warm: Boolean
        ): LiveSessionInfo {
            customSendError?.let { throw it }
            if (failNextSend) throw DexVoxHostException("unreachable", "Dropped connection")
            return LiveSessionInfo("sess-1", model, textOnly, noHistory, 90)
        }

        override suspend fun sendText(sessionToken: String, text: String): Int {
            customSendError?.let { throw it }
            if (failNextSend) throw DexVoxHostException("unreachable", "Dropped connection")
            textSendCount += 1
            turn += 1
            queue.addLast(LiveEvent.Transcript(turn, ++seq, text, "Reply to: $text"))
            return turn
        }

        override suspend fun sendUtterance(sessionToken: String, pcm16kLe: ByteArray): Int {
            turn += 1
            val wav = DemoDexVoxTransport.generateDemoToneWav24k(0.25)
            val samples = 6000
            queue.addLast(LiveEvent.Transcribing(turn, ++seq))
            queue.addLast(LiveEvent.Thinking(turn, ++seq))
            queue.addLast(LiveEvent.AudioChunk(turn, ++seq, Base64Util.encode(wav), samples, 120))
            queue.addLast(LiveEvent.Drained(turn, ++seq, samples))
            return turn
        }

        override suspend fun poll(sessionToken: String, cursor: Int): LivePollResult {
            val items = buildList {
                while (queue.isNotEmpty()) add(queue.removeFirst())
            }
            return LivePollResult(turn, seq, false, items)
        }

        override suspend fun ackHeard(sessionToken: String, turn: Int, samples: Int): HeardAckResult {
            heardAckCount += 1
            return HeardAckResult(true, "Spoken test turn", "Big Mac spoken reply")
        }

        override suspend fun interrupt(sessionToken: String) {}
        override suspend fun closeSession(sessionToken: String) {}
    }
}
