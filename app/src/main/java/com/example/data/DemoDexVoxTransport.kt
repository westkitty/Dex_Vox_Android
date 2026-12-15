package com.example.data

import com.example.security.Base64Util
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Explicitly separated Offline Demo transport.
 * Never reported as a real Big Mac connection: UI displays a persistent
 * "OFFLINE DEMO — NOT CONNECTED TO BIG MAC" banner whenever this is active.
 */
class DemoDexVoxTransport : DexVoxTransport {

    override val isDemo: Boolean = true

    private var turnCounter = 0
    private var seqCounter = 0
    private var activeSpeaker = "dexgpt"
    private val pendingEvents = ArrayDeque<LiveEvent>()
    private var lastVoiceDialogue: Pair<String, String>? = null

    private val demoCharacters = listOf(
        CastCharacter("tiger", "Shard-God Tiger", "Starsilk · separate character and voice"),
        CastCharacter("dexgpt", "DexGPT", "Dexter-inspired working companion"),
        CastCharacter("codec", "Codec", "Witness and archivist"),
        CastCharacter("projector", "Projector Narrator", "Educational Division"),
        CastCharacter("mabel", "Mabel", "Station desk")
    )

    private val demoProfiles = listOf(
        VoiceProfile("vp_dexgpt", "DexGPT Studio Warm", "dexdiffusion", "fp_dexgpt_demo", "approved", true),
        VoiceProfile("vp_codec", "Codec Archivist", "dexdiffusion", "fp_codec_demo", "approved", true),
        VoiceProfile("vp_projector", "Mid-Century Projector", "dexdiffusion", "fp_proj_demo", "approved", true)
        // Intentionally NO approved Tiger voice in Demo Mode so Tiger's fail-closed voice guard is immediately demonstrable!
    )

    private val demoBindings = mutableMapOf(
        "dexgpt" to VoiceBinding("vp_dexgpt", "fp_dexgpt_demo", "dexdiffusion", reviewed = true),
        "codec" to VoiceBinding("vp_codec", "fp_codec_demo", "dexdiffusion", reviewed = true),
        "projector" to VoiceBinding("vp_projector", "fp_proj_demo", "dexdiffusion", reviewed = true)
    )

    override suspend fun probeConnection(): ConnectionState {
        return ConnectionState.Disconnected
    }

    override suspend fun fetchCast(): CastCatalog {
        return CastCatalog(
            characters = demoCharacters,
            talkEnabled = true,
            micEnabled = true,
            liveEnabled = true,
            shelfEnabled = true,
            bindings = demoBindings.toMap()
        )
    }

    override suspend fun fetchModels(): ModelCatalog {
        return ModelCatalog(
            installed = listOf("qwen2.5:3b", "llama3.2:3b", "mistral:7b-instruct"),
            defaultModel = "qwen2.5:3b"
        )
    }

    override suspend fun fetchVoiceLibrary(): VoiceLibraryResult {
        val readiness = demoCharacters.associate { c ->
            val bound = demoBindings[c.id]
            val profile = demoProfiles.firstOrNull { it.id == bound?.profileId }
            c.id to when {
                c.isTiger -> VoiceReadiness.Unassigned
                profile != null && profile.isApprovedAndReady -> VoiceReadiness.Ready(profile.name)
                else -> VoiceReadiness.Unassigned
            }
        }
        return VoiceLibraryResult(
            profiles = demoProfiles,
            bindings = demoBindings.toMap(),
            readinessBySpeaker = readiness
        )
    }

    override suspend fun checkVoiceReadiness(speakerId: String): VoiceReadiness {
        if (speakerId == CastCharacter.TIGER_ID) {
            return VoiceReadiness.Unavailable(
                "No exact saved Tiger voice is present in Offline Demo. Shard-God Tiger never uses a substitute voice."
            )
        }
        val bound = demoBindings[speakerId] ?: return VoiceReadiness.Unassigned
        val profile = demoProfiles.firstOrNull { it.id == bound.profileId }
        return if (profile != null && profile.isApprovedAndReady) {
            VoiceReadiness.Ready(profile.name)
        } else {
            VoiceReadiness.Unassigned
        }
    }

    override suspend fun bindVoice(speakerId: String, profile: VoiceProfile, reviewed: Boolean): Boolean {
        if (speakerId == CastCharacter.TIGER_ID) {
            throw DexVoxHostException(
                "voice_not_ready",
                "Tiger requires an exact approved Tiger voice on Big Mac and never accepts substitute voices."
            )
        }
        demoBindings[speakerId] = VoiceBinding(profile.id, profile.fingerprint, profile.engine, reviewed)
        return true
    }

    override suspend fun prepareModel(modelName: String): PrepareModelResult {
        delay(550)
        return PrepareModelResult(loadedModel = modelName, idleSeconds = 90, reused = false)
    }

    override suspend fun startSession(
        speakerId: String,
        model: String?,
        textOnly: Boolean,
        noHistory: Boolean,
        warm: Boolean
    ): LiveSessionInfo {
        if (!textOnly && speakerId == CastCharacter.TIGER_ID) {
            throw DexVoxHostException(
                "voice_not_ready",
                "Shard-God Tiger speaks only with the exact saved Tiger voice. Text chat remains usable."
            )
        }
        activeSpeaker = speakerId
        turnCounter = 0
        seqCounter = 0
        pendingEvents.clear()
        return LiveSessionInfo(
            sessionToken = "offline-demo-session",
            model = model ?: "qwen2.5:3b",
            textOnly = textOnly,
            noHistory = noHistory,
            idleSeconds = 90
        )
    }

    override suspend fun sendText(sessionToken: String, text: String): Int {
        turnCounter += 1
        val turn = turnCounter
        pendingEvents.addLast(LiveEvent.Thinking(turn, ++seqCounter))
        val reply = buildDemoReply(activeSpeaker, text)
        pendingEvents.addLast(LiveEvent.Transcript(turn, ++seqCounter, text, reply))
        return turn
    }

    override suspend fun sendUtterance(sessionToken: String, pcm16kLe: ByteArray): Int {
        turnCounter += 1
        val turn = turnCounter
        val durationSec = pcm16kLe.size / (16000.0 * 2.0)
        val heardText = "Spoken demo utterance (${String.format("%.1f", durationSec)}s captured locally)"
        val reply = buildDemoReply(activeSpeaker, heardText)
        lastVoiceDialogue = heardText to reply
        val wavBytes = generateDemoToneWav24k(durationSeconds = 0.85)
        val samples = 20400
        pendingEvents.addLast(LiveEvent.Transcribing(turn, ++seqCounter))
        pendingEvents.addLast(LiveEvent.Thinking(turn, ++seqCounter))
        pendingEvents.addLast(
            LiveEvent.AudioChunk(
                turn = turn,
                seq = ++seqCounter,
                wavBase64 = Base64Util.encode(wavBytes),
                samples = samples,
                firstMs = 180
            )
        )
        pendingEvents.addLast(LiveEvent.Drained(turn, ++seqCounter, samples))
        return turn
    }

    override suspend fun poll(sessionToken: String, cursor: Int): LivePollResult {
        delay(220)
        val batch = buildList {
            if (pendingEvents.isNotEmpty()) {
                add(pendingEvents.removeFirst())
            }
        }
        return LivePollResult(
            turn = turnCounter,
            cursor = seqCounter,
            closed = false,
            events = batch
        )
    }

    override suspend fun ackHeard(sessionToken: String, turn: Int, samples: Int): HeardAckResult {
        val pair = lastVoiceDialogue
        return HeardAckResult(heard = true, input = pair?.first, reply = pair?.second)
    }

    override suspend fun interrupt(sessionToken: String) {
        pendingEvents.clear()
    }

    override suspend fun closeSession(sessionToken: String) {
        pendingEvents.clear()
    }

    private fun buildDemoReply(speakerId: String, userText: String): String {
        return when (speakerId) {
            "tiger" -> "[Offline Demo · Shard-God Tiger] Text-only demo reply received: \"$userText\". Connect Big Mac for live Ollama inference and the exact saved Tiger voice."
            "codec" -> "[Offline Demo · Codec] Logged locally without Big Mac: \"$userText\". Pair over Tailscale or WireGuard to run local models on Big Mac."
            "projector" -> "[Offline Demo · Projector Narrator] Demonstration channel active. Real synthesis runs exclusively on Big Mac."
            "mabel" -> "[Offline Demo · Mabel] Stamped and filed in demo mode. Pair Big Mac for the real desk."
            else -> "[Offline Demo · DexGPT] Received \"$userText\" in offline simulation. Pair Big Mac over your private network for live local inference."
        }
    }

    companion object {
        /** Generates a gentle 24 kHz mono 16-bit PCM WAV chime for Offline Demo audio testing. */
        fun generateDemoToneWav24k(durationSeconds: Double = 0.85): ByteArray {
            val sampleRate = 24000
            val numSamples = (sampleRate * durationSeconds).toInt()
            val pcmBytes = ByteArray(numSamples * 2)
            val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until numSamples) {
                val t = i.toDouble() / sampleRate
                val env = when {
                    t < 0.05 -> t / 0.05
                    t > durationSeconds - 0.15 -> ((durationSeconds - t) / 0.15).coerceAtLeast(0.0)
                    else -> 1.0
                }
                val wave = 0.55 * sin(2.0 * PI * 392.0 * t) + 0.30 * sin(2.0 * PI * 587.33 * t)
                val sample = (wave * env * 9000.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                buf.putShort(sample.toShort())
            }
            return wrapPcmAsWav(pcmBytes, sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
        }

        fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
            val byteRate = sampleRate * channels * bitsPerSample / 8
            val blockAlign = channels * bitsPerSample / 8
            val out = ByteArrayOutputStream(44 + pcm.size)
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + pcm.size)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1) // PCM
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(blockAlign.toShort())
            header.putShort(bitsPerSample.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(pcm.size)
            out.write(header.array())
            out.write(pcm)
            return out.toByteArray()
        }
    }
}
