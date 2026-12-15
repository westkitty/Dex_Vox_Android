package com.example.data

data class HealthIdentity(
    val app: String,
    val protocol: String,
    val build: String?,
    val diagnosticsSchema: Int,
    val synthetic: Boolean
)

data class ServiceReadiness(
    val ollamaState: String,
    val asrState: String,
    val voiceShelfState: String,
    val voiceBindings: Map<String, String>
) {
    val isTextReady: Boolean
        get() = ollamaState == "available"

    val isSpeechReady: Boolean
        get() = ollamaState == "available" && asrState == "configured" && voiceShelfState == "available"

    fun summaryLine(): String =
        "Ollama: $ollamaState · ASR: $asrState · Voice Shelf: $voiceShelfState"
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(
        val hostLabel: String,
        val deviceName: String,
        val identity: HealthIdentity,
        val readiness: ServiceReadiness
    ) : ConnectionState

    data class Unreachable(val hostLabel: String, val detail: String) : ConnectionState
    data class WrongHostIdentity(
        val hostLabel: String,
        val expectedPin: String,
        val observedPin: String
    ) : ConnectionState

    data class Unpaired(val hostLabel: String, val detail: String) : ConnectionState
    data class BackendNotReady(
        val hostLabel: String,
        val detail: String,
        val readiness: ServiceReadiness? = null
    ) : ConnectionState
}

data class CastCharacter(
    val id: String,
    val name: String,
    val role: String
) {
    val isTiger: Boolean get() = id == TIGER_ID

    companion object {
        const val TIGER_ID = "tiger"
    }
}

data class VoiceBinding(
    val profileId: String,
    val fingerprint: String,
    val engine: String,
    val reviewed: Boolean
)

data class VoiceProfile(
    val id: String,
    val name: String,
    val engine: String,
    val fingerprint: String,
    val approval: String,
    val ready: Boolean
) {
    val isApprovedAndReady: Boolean
        get() = approval == "approved" && ready
}

sealed interface VoiceReadiness {
    data object Checking : VoiceReadiness
    data class Ready(val voiceName: String) : VoiceReadiness
    data object Unassigned : VoiceReadiness
    data class Unavailable(val reason: String) : VoiceReadiness
}

data class CastCatalog(
    val characters: List<CastCharacter>,
    val talkEnabled: Boolean,
    val micEnabled: Boolean,
    val liveEnabled: Boolean,
    val shelfEnabled: Boolean,
    val bindings: Map<String, VoiceBinding>
)

data class ModelCatalog(
    val installed: List<String>,
    val defaultModel: String?
)

data class VoiceLibraryResult(
    val profiles: List<VoiceProfile>,
    val bindings: Map<String, VoiceBinding>,
    val readinessBySpeaker: Map<String, VoiceReadiness>
)

sealed interface ModelPreloadState {
    data object Idle : ModelPreloadState
    data class Loading(val sequenceId: Long, val modelName: String) : ModelPreloadState
    data class Ready(val modelName: String, val idleSeconds: Int, val reused: Boolean) : ModelPreloadState
    data class Failed(val modelName: String, val detail: String) : ModelPreloadState
}

data class PrepareModelResult(
    val loadedModel: String,
    val idleSeconds: Int,
    val reused: Boolean
)

data class LiveSessionInfo(
    val sessionToken: String,
    val model: String?,
    val textOnly: Boolean,
    val noHistory: Boolean,
    val idleSeconds: Int
)

sealed interface LiveEvent {
    val turn: Int
    val seq: Int

    data class Transcribing(override val turn: Int, override val seq: Int) : LiveEvent
    data class Thinking(override val turn: Int, override val seq: Int) : LiveEvent
    data class AudioChunk(
        override val turn: Int,
        override val seq: Int,
        val wavBase64: String,
        val samples: Int,
        val firstMs: Int?
    ) : LiveEvent

    data class Drained(
        override val turn: Int,
        override val seq: Int,
        val samples: Int
    ) : LiveEvent

    data class Transcript(
        override val turn: Int,
        override val seq: Int,
        val input: String,
        val reply: String
    ) : LiveEvent

    data class Review(
        override val turn: Int,
        override val seq: Int,
        val text: String
    ) : LiveEvent

    data class Empty(override val turn: Int, override val seq: Int) : LiveEvent
    data class Error(
        override val turn: Int,
        override val seq: Int,
        val detail: String
    ) : LiveEvent
}

data class LivePollResult(
    val turn: Int,
    val cursor: Int,
    val closed: Boolean,
    val events: List<LiveEvent>
)

data class HeardAckResult(
    val heard: Boolean,
    val input: String?,
    val reply: String?
)

enum class LivePhase {
    IDLE,
    LISTENING,
    MUTED,
    TRANSCRIBING,
    THINKING,
    SPEAKING
}

data class TranscriptMessage(
    val key: String,
    val turn: Int,
    val speakerLabel: String,
    val isUser: Boolean,
    val text: String,
    val isVoiceTurn: Boolean
)

class DexVoxHostException(
    val code: String,
    override val message: String,
    val httpStatus: Int? = null
) : Exception(message)

/**
 * Formats installed Ollama model tags (e.g. "qwen2.5:3b" or "llama3.2:latest")
 * into readable display labels without altering the canonical tag sent to Big Mac.
 */
object ReadableLabelFormatter {
    fun formatModelName(rawTag: String): String {
        val parts = rawTag.split(":", limit = 2)
        val base = parts[0]
            .replace('-', ' ')
            .replace('_', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { token ->
                token.replaceFirstChar { ch -> ch.uppercaseChar() }
            }
        val tag = parts.getOrNull(1)?.takeIf { it.isNotBlank() && it != "latest" }
        return if (tag != null) "$base ($tag)" else base
    }
}
