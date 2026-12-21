package com.example.radio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import com.example.model.TalkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

data class MicTelemetry(
    val isActive: Boolean = false,
    val levelNormalized: Float = 0f,
    val levelDb: Float = -60f,
    val elapsedMs: Long = 0L,
    val error: String? = null
)

/**
 * Pure state-transition rules for microphone talk-state so transitions are unit-testable
 * without Android hardware dependencies.
 */
object MicStateTransitions {
    fun afterStartAttempt(started: Boolean): TalkState =
        if (started) TalkState.LIVE_MIC else TalkState.IDLE

    fun afterCancelArmed(): TalkState = TalkState.IDLE

    fun afterStopMic(): TalkState = TalkState.RESUMING

    fun afterResumeComplete(): TalkState = TalkState.IDLE
}

/**
 * Real-time PCM microphone capture engine for live voice breaks ("Prise de parole").
 * Computes true RMS/dBFS levels, optionally monitors voice on the chosen output device,
 * and forwards raw PCM bytes to the Webradio/Local HTTP streaming engine.
 */
class MicrophoneEngine(
    private val onPcmFrame: (ByteArray, Int) -> Unit = { _, _ -> }
) {
    private val sampleRate = 44100
    private val channelConfigIn = AudioFormat.CHANNEL_IN_MONO
    private val channelConfigOut = AudioFormat.CHANNEL_OUT_MONO
    private val encoding = AudioFormat.ENCODING_PCM_16BIT

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = AtomicLong(0L)
    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var monitorTrack: AudioTrack? = null

    @Volatile
    private var gain: Float = 1.0f

    @Volatile
    private var muted: Boolean = false

    @Volatile
    private var monitorEnabled: Boolean = false

    private val _telemetry = MutableStateFlow(MicTelemetry())
    val telemetry: StateFlow<MicTelemetry> = _telemetry.asStateFlow()

    fun setGain(newGain: Float) {
        gain = newGain.coerceIn(0f, 2.5f)
    }

    fun setMuted(isMuted: Boolean) {
        muted = isMuted
    }

    fun setMonitorEnabled(enabled: Boolean) {
        monitorEnabled = enabled
    }

    /**
     * Attempts to initialize and start microphone capture.
     * Returns true ONLY once AudioRecord confirms RECORDSTATE_RECORDING.
     */
    @SuppressLint("MissingPermission")
    fun start(preferredOutput: AudioDeviceInfo? = null, preferredInput: AudioDeviceInfo? = null): Boolean {
        if (captureJob?.isActive == true && _telemetry.value.isActive) return true

        val myGen = generation.incrementAndGet()
        val minBufIn = AudioRecord.getMinBufferSize(sampleRate, channelConfigIn, encoding)
            .coerceAtLeast(4096)
        val bufferSize = max(minBufIn, 4096)

        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfigIn,
                encoding,
                bufferSize * 2
            )
        }.getOrNull()

        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record?.release() }
            _telemetry.value = MicTelemetry(
                isActive = false,
                error = "Impossible d'initialiser le microphone"
            )
            return false
        }

        preferredInput?.let { runCatching { record.preferredDevice = it } }
        audioRecord = record

        if (monitorEnabled) {
            runCatching {
                val minBufOut = AudioTrack.getMinBufferSize(sampleRate, channelConfigOut, encoding)
                    .coerceAtLeast(4096)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(encoding)
                            .setSampleRate(sampleRate)
                            .setChannelMask(channelConfigOut)
                            .build()
                    )
                    .setBufferSizeInBytes(max(minBufOut, bufferSize))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                preferredOutput?.let { track.preferredDevice = it }
                track.play()
                monitorTrack = track
            }
        }

        val startError = runCatching { record.startRecording() }.exceptionOrNull()
        val isRecording = startError == null && record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (!isRecording) {
            releaseHardware()
            _telemetry.value = MicTelemetry(
                isActive = false,
                error = startError?.localizedMessage
                    ?.let { "Microphone indisponible : $it" }
                    ?: "Impossible de démarrer l'enregistrement micro"
            )
            return false
        }

        val startedAt = SystemClock.elapsedRealtime()
        _telemetry.value = MicTelemetry(isActive = true, elapsedMs = 0L)

        captureJob = scope.launch {
            val buffer = ByteArray(bufferSize)
            try {
                while (isActive && myGen == generation.get() && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val read = runCatching { record.read(buffer, 0, buffer.size) }.getOrDefault(-1)
                    if (read > 0) {
                        var sumSquares = 0.0
                        val sampleCount = read / 2
                        val currentGain = if (muted) 0f else gain

                        var i = 0
                        while (i + 1 < read) {
                            val low = buffer[i].toInt() and 0xFF
                            val high = buffer[i + 1].toInt()
                            val sample = (high shl 8) or low
                            val boosted = (sample * currentGain).toInt()
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            if (currentGain != 1.0f) {
                                buffer[i] = (boosted and 0xFF).toByte()
                                buffer[i + 1] = ((boosted shr 8) and 0xFF).toByte()
                            }
                            val norm = boosted / 32768.0
                            sumSquares += norm * norm
                            i += 2
                        }

                        val rms = if (sampleCount > 0) sqrt(sumSquares / sampleCount) else 0.0
                        val db = if (rms > 1e-6) (20.0 * log10(rms)).toFloat().coerceIn(-60f, 0f) else -60f
                        val normalized = ((db + 54f) / 54f).coerceIn(0f, 1f)

                        if (myGen == generation.get()) {
                            _telemetry.value = MicTelemetry(
                                isActive = true,
                                levelNormalized = normalized,
                                levelDb = db,
                                elapsedMs = SystemClock.elapsedRealtime() - startedAt
                            )
                            onPcmFrame(buffer, read)
                        }

                        if (monitorEnabled) {
                            runCatching { monitorTrack?.write(buffer, 0, read) }
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            } finally {
                if (myGen == generation.get()) {
                    releaseHardware()
                    _telemetry.value = MicTelemetry(isActive = false, levelNormalized = 0f, levelDb = -60f)
                }
            }
        }
        return true
    }

    fun stop() {
        generation.incrementAndGet()
        captureJob?.cancel()
        captureJob = null
        releaseHardware()
        _telemetry.value = MicTelemetry(isActive = false, levelNormalized = 0f, levelDb = -60f)
    }

    fun getSampleRate(): Int = sampleRate

    private fun releaseHardware() {
        runCatching {
            audioRecord?.let {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    it.stop()
                }
                it.release()
            }
        }
        audioRecord = null

        runCatching {
            monitorTrack?.let {
                it.stop()
                it.release()
            }
        }
        monitorTrack = null
    }
}
