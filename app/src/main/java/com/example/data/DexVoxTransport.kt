package com.example.data

import com.example.security.Base64Util
import com.example.security.HostPairingConfig
import com.example.security.PinnedHostTlsFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

interface DexVoxTransport {
    val isDemo: Boolean
    suspend fun probeConnection(): ConnectionState
    suspend fun fetchCast(): CastCatalog
    suspend fun fetchModels(): ModelCatalog
    suspend fun fetchVoiceLibrary(): VoiceLibraryResult
    suspend fun checkVoiceReadiness(speakerId: String): VoiceReadiness
    suspend fun bindVoice(speakerId: String, profile: VoiceProfile, reviewed: Boolean): Boolean
    suspend fun prepareModel(modelName: String): PrepareModelResult
    suspend fun startSession(
        speakerId: String,
        model: String?,
        textOnly: Boolean,
        noHistory: Boolean = false,
        warm: Boolean = false
    ): LiveSessionInfo

    suspend fun sendText(sessionToken: String, text: String): Int
    suspend fun sendUtterance(sessionToken: String, pcm16kLe: ByteArray): Int
    suspend fun poll(sessionToken: String, cursor: Int): LivePollResult
    suspend fun ackHeard(sessionToken: String, turn: Int, samples: Int): HeardAckResult
    suspend fun interrupt(sessionToken: String)
    suspend fun closeSession(sessionToken: String)
}

/**
 * Real HTTPS client for Big Mac's opt-in Dex Vox bridge.
 *
 * Verified against westkitty/Dex_Vox main @ 7b22ad9ab18e1bf71730db13bb5335ce86b15e28:
 * - GET  /api/health, /api/readiness, /api/cast
 * - POST /api/shelf/library, /api/shelf/bind, /api/shelf/tiger-bind
 * - POST /api/live/models, /api/live/voice-readiness, /api/live/prepare-model
 * - POST /api/live/start, /api/live/text, /api/live/utterance, /api/live/poll,
 *        /api/live/heard, /api/live/interrupt, /api/live/close
 *
 * Security:
 * - Enforces SHA-256 SPKI host pin before transmitting any bearer token.
 * - Sends X-Dex-Vox: desk and Authorization: Bearer <token>.
 * - Never logs secrets, prompts, or transcript payloads.
 */
class OkHttpDexVoxTransport(
    private val config: HostPairingConfig,
    private val client: OkHttpClient = PinnedHostTlsFactory.createPinnedClient(
        expectedPin = config.hostFingerprint,
        expectedHost = config.host
    )
) : DexVoxTransport {

    override val isDemo: Boolean = false

    private val baseUrl = config.baseUrl()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun probeConnection(): ConnectionState = withContext(Dispatchers.IO) {
        val hostLabel = "${config.host}:${config.port}"
        try {
            val healthObj = executeJson("GET", "/api/health", body = null, timeoutSeconds = 8)
            val appName = healthObj.optString("app", "")
            if (appName != "Dex Vox") {
                return@withContext ConnectionState.BackendNotReady(
                    hostLabel = hostLabel,
                    detail = "Host responded, but service is not Dex Vox (got '$appName')."
                )
            }
            val identity = HealthIdentity(
                app = appName,
                protocol = healthObj.optString("protocol", "unknown"),
                build = healthObj.optString("build", "").ifBlank { null },
                diagnosticsSchema = healthObj.optInt("diagnostics_schema", 0),
                synthetic = healthObj.optBoolean("synthetic", false)
            )
            var readiness = parseReadiness(executeJson("GET", "/api/readiness", body = null, timeoutSeconds = 10))
            var attempts = 0
            while (attempts < 4 && (readiness.ollamaState == "checking" || readiness.asrState == "checking" || readiness.voiceShelfState == "checking")) {
                kotlinx.coroutines.delay(450)
                readiness = parseReadiness(executeJson("GET", "/api/readiness", body = null, timeoutSeconds = 10))
                attempts += 1
            }
            if (readiness.ollamaState != "available") {
                return@withContext ConnectionState.BackendNotReady(
                    hostLabel = hostLabel,
                    detail = "Big Mac verified, but Dex Vox model backend is ${readiness.ollamaState}.",
                    readiness = readiness
                )
            }
            ConnectionState.Connected(
                hostLabel = hostLabel,
                deviceName = config.deviceName,
                identity = identity,
                readiness = readiness
            )
        } catch (t: Throwable) {
            classifyConnectionError(hostLabel, t)
        }
    }

    override suspend fun fetchCast(): CastCatalog = withContext(Dispatchers.IO) {
        val obj = executeJson("GET", "/api/cast", body = null, timeoutSeconds = 10)
        val castArray = obj.optJSONArray("cast") ?: JSONArray()
        val characters = buildList {
            for (i in 0 until castArray.length()) {
                val row = castArray.optJSONObject(i) ?: continue
                add(
                    CastCharacter(
                        id = row.getString("id"),
                        name = row.optString("name", row.getString("id")),
                        role = row.optString("role", "")
                    )
                )
            }
        }
        val bindings = parseBindings(obj.optJSONObject("bound"))
        CastCatalog(
            characters = characters,
            talkEnabled = obj.optBoolean("talk_enabled", false),
            micEnabled = obj.optBoolean("mic_enabled", false),
            liveEnabled = obj.optBoolean("live_enabled", false),
            shelfEnabled = obj.optBoolean("shelf_enabled", false),
            bindings = bindings
        )
    }

    override suspend fun fetchModels(): ModelCatalog = withContext(Dispatchers.IO) {
        val obj = executeJson("POST", "/api/live/models", body = JSONObject(), timeoutSeconds = 10)
        val arr = obj.optJSONArray("installed") ?: JSONArray()
        val installed = buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty()) add(item)
            }
        }
        val defaultModel = obj.optString("default", "").ifBlank { null }
        ModelCatalog(installed = installed, defaultModel = defaultModel)
    }

    override suspend fun fetchVoiceLibrary(): VoiceLibraryResult = withContext(Dispatchers.IO) {
        val obj = executeJson("POST", "/api/shelf/library", body = JSONObject(), timeoutSeconds = 14)
        val arr = obj.optJSONArray("profiles") ?: JSONArray()
        val profiles = buildList {
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                add(
                    VoiceProfile(
                        id = row.getString("id"),
                        name = row.optString("name", row.getString("id")),
                        engine = row.optString("engine", ""),
                        fingerprint = row.optString("fingerprint", ""),
                        approval = row.optString("approval", "draft"),
                        ready = row.optBoolean("ready", false)
                    )
                )
            }
        }
        val bindings = parseBindings(obj.optJSONObject("bindings"))
        val readinessMap = mutableMapOf<String, VoiceReadiness>()
        val readinessJson = obj.optJSONObject("readiness")
        if (readinessJson != null) {
            val keys = readinessJson.keys()
            while (keys.hasNext()) {
                val speaker = keys.next()
                val item = readinessJson.optJSONObject(speaker) ?: continue
                readinessMap[speaker] = parseVoiceReadiness(item)
            }
        }
        VoiceLibraryResult(
            profiles = profiles,
            bindings = bindings,
            readinessBySpeaker = readinessMap
        )
    }

    override suspend fun checkVoiceReadiness(speakerId: String): VoiceReadiness = withContext(Dispatchers.IO) {
        val obj = executeJson(
            method = "POST",
            path = "/api/live/voice-readiness",
            body = JSONObject().put("speaker", speakerId),
            timeoutSeconds = 14
        )
        parseVoiceReadiness(obj)
    }

    override suspend fun bindVoice(
        speakerId: String,
        profile: VoiceProfile,
        reviewed: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        if (speakerId == CastCharacter.TIGER_ID) {
            // Tiger uses its dedicated exclusive endpoint on cast_desk/server.py
            val payload = JSONObject()
                .put("profile_id", profile.id)
                .put("fingerprint", profile.fingerprint)
                .put("reviewed", reviewed)
            executeJson("POST", "/api/shelf/tiger-bind", body = payload, timeoutSeconds = 12)
        } else {
            val payload = JSONObject()
                .put("speaker", speakerId)
                .put("profile_id", profile.id)
                .put("fingerprint", profile.fingerprint)
                .put("reviewed", reviewed)
            executeJson("POST", "/api/shelf/bind", body = payload, timeoutSeconds = 12)
        }
        true
    }

    override suspend fun prepareModel(modelName: String): PrepareModelResult = withContext(Dispatchers.IO) {
        val obj = executeJson(
            method = "POST",
            path = "/api/live/prepare-model",
            body = JSONObject().put("model", modelName),
            timeoutSeconds = 90
        )
        PrepareModelResult(
            loadedModel = obj.optString("loaded", modelName),
            idleSeconds = obj.optInt("idle_seconds", 90),
            reused = obj.optBoolean("reused", false)
        )
    }

    override suspend fun startSession(
        speakerId: String,
        model: String?,
        textOnly: Boolean,
        noHistory: Boolean,
        warm: Boolean
    ): LiveSessionInfo = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("speaker", speakerId)
            .put("text_only", textOnly)
            .put("no_history", noHistory)
            .put("warm", warm)
        if (!model.isNullOrBlank()) {
            payload.put("model", model)
        }
        val obj = executeJson("POST", "/api/live/start", body = payload, timeoutSeconds = 25)
        LiveSessionInfo(
            sessionToken = obj.getString("session"),
            model = obj.optString("model", "").ifBlank { model },
            textOnly = obj.optBoolean("text_only", textOnly),
            noHistory = obj.optBoolean("no_history", noHistory),
            idleSeconds = obj.optInt("idle_seconds", 90)
        )
    }

    override suspend fun sendText(sessionToken: String, text: String): Int = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("session", sessionToken)
            .put("text", text)
        val obj = executeJson("POST", "/api/live/text", body = payload, timeoutSeconds = 12)
        obj.optInt("turn", 1)
    }

    override suspend fun sendUtterance(sessionToken: String, pcm16kLe: ByteArray): Int = withContext(Dispatchers.IO) {
        val encoded = Base64Util.encode(pcm16kLe)
        val payload = JSONObject()
            .put("session", sessionToken)
            .put("pcm", encoded)
            .put("review", false)
        val obj = executeJson("POST", "/api/live/utterance", body = payload, timeoutSeconds = 15)
        obj.optInt("turn", 1)
    }

    override suspend fun poll(sessionToken: String, cursor: Int): LivePollResult = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("session", sessionToken)
            .put("cursor", cursor)
        val obj = executeJson("POST", "/api/live/poll", body = payload, timeoutSeconds = 18)
        val eventsArr = obj.optJSONArray("events") ?: JSONArray()
        val events = buildList {
            for (i in 0 until eventsArr.length()) {
                val ev = eventsArr.optJSONObject(i) ?: continue
                parseLiveEvent(ev)?.let(::add)
            }
        }
        LivePollResult(
            turn = obj.optInt("turn", 0),
            cursor = obj.optInt("cursor", cursor),
            closed = obj.optBoolean("closed", false),
            events = events
        )
    }

    override suspend fun ackHeard(sessionToken: String, turn: Int, samples: Int): HeardAckResult =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("session", sessionToken)
                .put("turn", turn)
                .put("samples", samples)
                .put("display_dialogue", true)
            val obj = executeJson("POST", "/api/live/heard", body = payload, timeoutSeconds = 10)
            val dialogue = obj.optJSONObject("dialogue")
            HeardAckResult(
                heard = obj.optBoolean("heard", false),
                input = dialogue?.optString("input"),
                reply = dialogue?.optString("reply")
            )
        }

    override suspend fun interrupt(sessionToken: String) = withContext(Dispatchers.IO) {
        executeJson(
            method = "POST",
            path = "/api/live/interrupt",
            body = JSONObject().put("session", sessionToken),
            timeoutSeconds = 8
        )
        Unit
    }

    override suspend fun closeSession(sessionToken: String) = withContext(Dispatchers.IO) {
        runCatching {
            executeJson(
                method = "POST",
                path = "/api/live/close",
                body = JSONObject().put("session", sessionToken),
                timeoutSeconds = 6
            )
        }
        Unit
    }

    private fun executeJson(
        method: String,
        path: String,
        body: JSONObject?,
        timeoutSeconds: Long
    ): JSONObject {
        val reqBuilder = Request.Builder()
            .url(baseUrl + path)
            .header("Authorization", "Bearer ${config.deviceToken}")
            .header("Accept", "application/json")

        if (method == "POST") {
            val payload = (body ?: JSONObject()).toString()
            reqBuilder
                .header("X-Dex-Vox", "desk")
                .post(payload.toRequestBody(jsonMediaType))
        } else {
            reqBuilder.get()
        }

        val timedClient = client.newBuilder()
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()

        timedClient.newCall(reqBuilder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            if (!response.isSuccessful) {
                val errCode = parsed?.optString("code", "").orEmpty()
                val errMsg = parsed?.optString("error", "").orEmpty()
                    .ifBlank { "Big Mac returned HTTP ${response.code}." }
                val normalizedCode = when {
                    response.code == 401 || errCode == "unpaired" -> "unpaired"
                    response.code == 503 || errCode == "backend_not_ready" -> "backend_not_ready"
                    errCode == "voice_not_ready" -> "voice_not_ready"
                    else -> "http_${response.code}"
                }
                throw DexVoxHostException(normalizedCode, errMsg, response.code)
            }
            return parsed ?: JSONObject()
        }
    }

    private fun classifyConnectionError(hostLabel: String, error: Throwable): ConnectionState {
        val wrongHost = PinnedHostTlsFactory.unwrapWrongHostIdentity(error)
        if (wrongHost != null) {
            return ConnectionState.WrongHostIdentity(
                hostLabel = hostLabel,
                expectedPin = wrongHost.expectedPin,
                observedPin = wrongHost.observedPin
            )
        }
        if (error is DexVoxHostException) {
            return when (error.code) {
                "unpaired" -> ConnectionState.Unpaired(hostLabel, error.message)
                "backend_not_ready" -> ConnectionState.BackendNotReady(hostLabel, error.message)
                else -> ConnectionState.BackendNotReady(hostLabel, error.message)
            }
        }
        val detail = when (error) {
            is IOException -> error.message ?: "Network unreachable. Confirm Tailscale/WireGuard is active and Big Mac bridge is running."
            else -> error.message ?: "Unable to reach Big Mac."
        }
        return ConnectionState.Unreachable(hostLabel, detail)
    }

    private fun parseReadiness(obj: JSONObject): ServiceReadiness {
        val services = obj.optJSONObject("services") ?: JSONObject()
        val ollama = services.optJSONObject("ollama")?.optString("state", "unavailable") ?: "unavailable"
        val asr = services.optJSONObject("asr")?.optString("state", "unavailable") ?: "unavailable"
        val shelfObj = services.optJSONObject("voice_shelf")
        val shelf = shelfObj?.optString("state", "unavailable") ?: "unavailable"
        val bindingsObj = shelfObj?.optJSONObject("bindings")
        val bindings = mutableMapOf<String, String>()
        if (bindingsObj != null) {
            val keys = bindingsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                bindings[k] = bindingsObj.optString(k, "unavailable")
            }
        }
        return ServiceReadiness(
            ollamaState = ollama,
            asrState = asr,
            voiceShelfState = shelf,
            voiceBindings = bindings
        )
    }

    private fun parseBindings(obj: JSONObject?): Map<String, VoiceBinding> {
        if (obj == null) return emptyMap()
        val out = mutableMapOf<String, VoiceBinding>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val speaker = keys.next()
            val row = obj.optJSONObject(speaker) ?: continue
            out[speaker] = VoiceBinding(
                profileId = row.optString("profile", ""),
                fingerprint = row.optString("fingerprint", ""),
                engine = row.optString("engine", ""),
                reviewed = row.optInt("reviewed", 0) == 1 || row.optBoolean("reviewed", false)
            )
        }
        return out
    }

    private fun parseVoiceReadiness(obj: JSONObject): VoiceReadiness {
        return when (obj.optString("state", "unassigned")) {
            "ready" -> VoiceReadiness.Ready(obj.optString("name", "Approved Voice"))
            "unassigned" -> VoiceReadiness.Unassigned
            else -> {
                val reason = if (obj.optString("reason") == "voice_service") {
                    "Voice Shelf service is unreachable on Big Mac."
                } else {
                    "Assigned saved voice is unavailable or changed on Big Mac."
                }
                VoiceReadiness.Unavailable(reason)
            }
        }
    }

    private fun parseLiveEvent(obj: JSONObject): LiveEvent? {
        val type = obj.optString("type", "")
        val turn = obj.optInt("turn", 0)
        val seq = obj.optInt("seq", 0)
        return when (type) {
            "transcribing" -> LiveEvent.Transcribing(turn, seq)
            "thinking" -> LiveEvent.Thinking(turn, seq)
            "audio" -> LiveEvent.AudioChunk(
                turn = turn,
                seq = seq,
                wavBase64 = obj.optString("wav", ""),
                samples = obj.optInt("samples", 0),
                firstMs = if (obj.has("first_ms") && !obj.isNull("first_ms")) obj.optInt("first_ms") else null
            )

            "drained" -> LiveEvent.Drained(turn, seq, obj.optInt("samples", 0))
            "transcript" -> LiveEvent.Transcript(
                turn = turn,
                seq = seq,
                input = obj.optString("input", ""),
                reply = obj.optString("reply", "")
            )

            "review" -> LiveEvent.Review(turn, seq, obj.optString("text", ""))
            "empty" -> LiveEvent.Empty(turn, seq)
            "error" -> LiveEvent.Error(turn, seq, obj.optString("detail", "Unknown Big Mac error."))
            else -> null
        }
    }
}
