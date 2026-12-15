package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class DecodedWav(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val pcmBytes: ByteArray
) {
    val sampleCount: Int
        get() = if (channels > 0 && bitsPerSample > 0) {
            pcmBytes.size / (channels * (bitsPerSample / 8))
        } else 0
}

interface VoiceAudioController {
    val isMicrophoneActive: Boolean
    fun startListening(
        scope: CoroutineScope,
        onLevel: (Float) -> Unit,
        onUtteranceReady: (ByteArray) -> Unit,
        onError: (String) -> Unit
    )

    fun setMuted(muted: Boolean)
    fun finishTurnNow()
    fun releaseMicrophone()
    suspend fun playWavChunk(
        wavBytes: ByteArray,
        expectedSamples: Int,
        onLevel: (Float) -> Unit
    ): Int

    fun stopPlayback()
}

/**
 * Native Android 16 kHz mono PCM microphone capture + 24 kHz WAV reply playback
 * matching cast_desk/live.py (MIC_RATE = 16000, MAX_MIC = 15s) and cast_desk/live.js
 * adaptive end-of-speech pause detection.
 *
 * Strictly releases AudioRecord on Stop, screen backgrounding, mute/teardown,
 * or error — never runs a background mic service.
 */
class AndroidVoiceAudioController : VoiceAudioController {

    private val micActive = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val sealRequested = AtomicBoolean(false)
    private val playbackCancelled = AtomicBoolean(false)

    private var recordJob: Job? = null
    @Volatile
    private var activeRecord: AudioRecord? = null
    @Volatile
    private var activeTrack: AudioTrack? = null

    override val isMicrophoneActive: Boolean
        get() = micActive.get()

    @SuppressLint("MissingPermission")
    override fun startListening(
        scope: CoroutineScope,
        onLevel: (Float) -> Unit,
        onUtteranceReady: (ByteArray) -> Unit,
        onError: (String) -> Unit
    ) {
        releaseMicrophone()
        muted.set(false)
        sealRequested.set(false)

        recordJob = scope.launch(Dispatchers.IO) {
            val minBuf = AudioRecord.getMinBufferSize(
                MIC_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                onError("This device's 16 kHz microphone configuration is unavailable.")
                return@launch
            }
            val bufferBytes = max(minBuf * 2, FRAME_BYTES * 8)
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    MIC_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
            } catch (se: SecurityException) {
                onError("Microphone permission is required for Live Talk.")
                return@launch
            } catch (e: Exception) {
                onError("Could not initialize microphone capture.")
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                onError("Microphone failed to initialize.")
                return@launch
            }

            activeRecord = recorder
            micActive.set(true)

            val pcmOut = ByteArrayOutputStream()
            val frameShorts = ShortArray(FRAME_SAMPLES)
            var speechStarted = false
            var quietFrames = 0
            var longestPause = 0
            var resumePause = 0
            var resumeVoice = 0

            try {
                recorder.startRecording()
                while (isActive && micActive.get()) {
                    val read = recorder.read(frameShorts, 0, frameShorts.size)
                    if (read <= 0) continue

                    if (muted.get()) {
                        onLevel(0f)
                        continue
                    }

                    val rms = computeRmsNormalized(frameShorts, read)
                    onLevel(rms)

                    val isVoice = rms >= VOICE_RMS_THRESHOLD
                    if (isVoice) {
                        if (!speechStarted) {
                            speechStarted = true
                        }
                        if (quietFrames > 0) {
                            resumePause = quietFrames
                            resumeVoice = 0
                        }
                        quietFrames = 0
                        if (resumePause > 0 && ++resumeVoice >= 3) {
                            // Mirrors cast_desk/live.js adaptive pause learning within the turn
                            longestPause = max(longestPause, resumePause)
                            resumePause = 0
                        }
                    } else if (speechStarted) {
                        quietFrames += 1
                        resumePause = 0
                        resumeVoice = 0
                    }

                    if (speechStarted || pcmOut.size() < PRE_ROLL_BYTES) {
                        appendLittleEndian(pcmOut, frameShorts, read)
                        if (!speechStarted && pcmOut.size() > PRE_ROLL_BYTES) {
                            val current = pcmOut.toByteArray()
                            pcmOut.reset()
                            pcmOut.write(current, current.size - PRE_ROLL_BYTES, PRE_ROLL_BYTES)
                        }
                    }

                    val adaptiveSilenceLimit = min(
                        ADAPTIVE_MAX_FRAMES,
                        max(ADAPTIVE_MIN_FRAMES, longestPause + PAUSE_MARGIN_FRAMES)
                    )
                    val reachedSilence = speechStarted && quietFrames >= adaptiveSilenceLimit
                    val reachedCap = pcmOut.size() >= MAX_MIC_BYTES
                    val manualFinish = sealRequested.getAndSet(false)

                    if ((reachedSilence || reachedCap || manualFinish) && pcmOut.size() >= MIN_MIC_BYTES) {
                        val payload = pcmOut.toByteArray()
                        pcmOut.reset()
                        speechStarted = false
                        quietFrames = 0
                        longestPause = 0
                        onLevel(0f)
                        onUtteranceReady(payload)
                        // Pause local mic loop while Big Mac transcribes/replies (turn-taking contract)
                        break
                    } else if (manualFinish) {
                        // User tapped Finish Turn before 0.5s of audio accumulated
                        pcmOut.reset()
                        speechStarted = false
                        quietFrames = 0
                    }
                }
            } catch (_: Exception) {
                // Clean teardown handled in finally
            } finally {
                micActive.set(false)
                onLevel(0f)
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                }
                runCatching { recorder.release() }
                if (activeRecord === recorder) {
                    activeRecord = null
                }
            }
        }
    }

    override fun setMuted(muted: Boolean) {
        this.muted.set(muted)
    }

    override fun finishTurnNow() {
        sealRequested.set(true)
    }

    override fun releaseMicrophone() {
        micActive.set(false)
        sealRequested.set(false)
        recordJob?.cancel()
        recordJob = null
        val rec = activeRecord
        activeRecord = null
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
    }

    override suspend fun playWavChunk(
        wavBytes: ByteArray,
        expectedSamples: Int,
        onLevel: (Float) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val decoded = WavDecoder.decode(wavBytes)
            ?: throw IllegalArgumentException("Unverified or malformed reply WAV audio.")

        // Verify duration against Big Mac's declared sample count (mirrors cast_desk/live.js 0.03s gate)
        val expectedDuration = expectedSamples / 24000.0
        val actualDuration = decoded.sampleCount.toDouble() / decoded.sampleRate.toDouble()
        if (expectedSamples > 0 && abs(actualDuration - expectedDuration) > 0.05) {
            throw IllegalArgumentException("Unverified reply audio duration mismatch.")
        }

        playbackCancelled.set(false)
        val channelMask = if (decoded.channels == 2) {
            AudioFormat.CHANNEL_OUT_STEREO
        } else {
            AudioFormat.CHANNEL_OUT_MONO
        }
        val minBuf = AudioTrack.getMinBufferSize(
            decoded.sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(decoded.sampleRate)
                    .setChannelMask(channelMask)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        try {
            track.play()
            val pcm = decoded.pcmBytes
            val chunkSize = 1920 // ~40ms at 24kHz mono 16-bit
            var offset = 0
            while (offset < pcm.size && !playbackCancelled.get()) {
                val len = min(chunkSize, pcm.size - offset)
                val written = track.write(pcm, offset, len)
                if (written <= 0) break
                onLevel(computeBytePcmRms(pcm, offset, written))
                offset += written
            }
            if (!playbackCancelled.get()) {
                // Allow AudioTrack drain to complete before returning
                val waitMs = ((minBuf.toDouble() / (decoded.sampleRate * 2.0)) * 1000.0).toLong().coerceIn(40L, 250L)
                kotlinx.coroutines.delay(waitMs)
            }
            decoded.sampleCount
        } finally {
            onLevel(0f)
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
            if (activeTrack === track) {
                activeTrack = null
            }
        }
    }

    override fun stopPlayback() {
        playbackCancelled.set(true)
        val track = activeTrack
        activeTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun appendLittleEndian(out: ByteArrayOutputStream, samples: ShortArray, count: Int) {
        val bytes = ByteArray(count * 2)
        for (i in 0 until count) {
            val s = samples[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        out.write(bytes)
    }

    private fun computeRmsNormalized(samples: ShortArray, count: Int): Float {
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = samples[i].toDouble() / 32768.0
            sumSq += v * v
        }
        return (sqrt(sumSq / count) * 4.5).toFloat().coerceIn(0f, 1f)
    }

    private fun computeBytePcmRms(pcm: ByteArray, offset: Int, len: Int): Float {
        val samples = len / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until samples) {
            val idx = offset + i * 2
            val lo = pcm[idx].toInt() and 0xFF
            val hi = pcm[idx + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort()
            val v = sample.toDouble() / 32768.0
            sumSq += v * v
        }
        return (sqrt(sumSq / samples) * 3.8).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        const val MIC_RATE = 16000
        const val FRAME_SAMPLES = 320 // 20ms at 16 kHz
        const val FRAME_BYTES = FRAME_SAMPLES * 2
        const val MIN_MIC_BYTES = MIC_RATE // 0.5 seconds (MIC_RATE // 2 samples * 2 bytes)
        const val MAX_MIC_BYTES = MIC_RATE * 2 * 15 // 15 seconds (matches cast_desk/live.py MAX_MIC)
        private const val PRE_ROLL_BYTES = MIC_RATE * 2 / 4 // 250ms pre-roll
        private const val VOICE_RMS_THRESHOLD = 0.075f
        private const val ADAPTIVE_MIN_FRAMES = 38 // ~760ms
        private const val ADAPTIVE_MAX_FRAMES = 62 // ~1.24s
        private const val PAUSE_MARGIN_FRAMES = 10
    }
}

object WavDecoder {
    fun decode(bytes: ByteArray): DecodedWav? {
        if (bytes.size < 44) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (readTag(bytes, 0) != "RIFF" || readTag(bytes, 8) != "WAVE") return null

        var offset = 12
        var sampleRate = 24000
        var channels = 1
        var bitsPerSample = 16
        var pcm: ByteArray? = null

        while (offset + 8 <= bytes.size) {
            val chunkId = readTag(bytes, offset)
            val chunkSize = buf.getInt(offset + 4)
            val dataStart = offset + 8
            if (chunkSize < 0 || dataStart + chunkSize > bytes.size) break
            when (chunkId) {
                "fmt " -> if (chunkSize >= 16) {
                    val audioFormat = buf.getShort(dataStart).toInt() and 0xFFFF
                    if (audioFormat != 1) return null // PCM only
                    channels = buf.getShort(dataStart + 2).toInt() and 0xFFFF
                    sampleRate = buf.getInt(dataStart + 4)
                    bitsPerSample = buf.getShort(dataStart + 14).toInt() and 0xFFFF
                }

                "data" -> {
                    pcm = bytes.copyOfRange(dataStart, dataStart + chunkSize)
                }
            }
            offset = dataStart + chunkSize + (chunkSize % 2)
        }
        val data = pcm ?: return null
        if (bitsPerSample != 16 || sampleRate < 8000) return null
        return DecodedWav(sampleRate, channels, bitsPerSample, data)
    }

    private fun readTag(bytes: ByteArray, offset: Int): String =
        String(bytes, offset, 4, Charsets.US_ASCII)
}
