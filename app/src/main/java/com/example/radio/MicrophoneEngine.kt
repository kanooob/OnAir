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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

data class MicTelemetry(
    val isActive: Boolean = false,
    val levelNormalized: Float = 0f,
    val levelDb: Float = -60f,
    val elapsedMs: Long = 0L,
    val activeMicCount: Int = 0,
    val warning: String? = null,
    val error: String? = null
)

object MicStateTransitions {
    fun afterStartAttempt(started: Boolean): TalkState =
        if (started) TalkState.LIVE_MIC else TalkState.IDLE

    fun afterCancelArmed(): TalkState = TalkState.IDLE

    fun afterStopMic(): TalkState = TalkState.RESUMING

    fun afterResumeComplete(): TalkState = TalkState.IDLE
}

/**
 * Pure PCM helpers for mixing multiple microphone streams and resampling 44.1kHz -> 16kHz.
 */
object MicPcmUtils {
    fun mixSamples(primary: ByteArray, primaryLen: Int, extras: List<ShortArray>, gain: Float): Float {
        val sampleCount = primaryLen / 2
        if (sampleCount <= 0) return -60f
        var sumSquares = 0.0
        var i = 0
        var sIdx = 0
        while (i + 1 < primaryLen) {
            val low = primary[i].toInt() and 0xFF
            val high = primary[i + 1].toInt()
            var sum = (high shl 8) or low
            for (extra in extras) {
                if (sIdx < extra.size) {
                    sum += extra[sIdx].toInt()
                }
            }
            val boosted = (sum * gain).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            primary[i] = (boosted and 0xFF).toByte()
            primary[i + 1] = ((boosted shr 8) and 0xFF).toByte()
            val norm = boosted / 32768.0
            sumSquares += norm * norm
            i += 2
            sIdx++
        }
        val rms = sqrt(sumSquares / sampleCount)
        return if (rms > 1e-6) (20.0 * log10(rms)).toFloat().coerceIn(-60f, 0f) else -60f
    }

    fun resamplePcm16To16k(
        input: ByteArray,
        inputLen: Int,
        inputSampleRate: Int = 44100,
        targetSampleRate: Int = 16000
    ): ByteArray {
        val inSamples = inputLen / 2
        if (inSamples <= 0) return ByteArray(0)
        if (inputSampleRate == targetSampleRate) return input.copyOf(inputLen)
        val ratio = inputSampleRate.toDouble() / targetSampleRate.toDouble()
        val outSamples = (inSamples / ratio).toInt().coerceAtLeast(1)
        val out = ByteArray(outSamples * 2)
        for (o in 0 until outSamples) {
            val srcPos = o * ratio
            val i0 = srcPos.toInt().coerceIn(0, inSamples - 1)
            val i1 = (i0 + 1).coerceIn(0, inSamples - 1)
            val frac = srcPos - i0
            val s0 = ((input[i0 * 2 + 1].toInt() shl 8) or (input[i0 * 2].toInt() and 0xFF)).toShort().toDouble()
            val s1 = ((input[i1 * 2 + 1].toInt() shl 8) or (input[i1 * 2].toInt() and 0xFF)).toShort().toDouble()
            val interp = (s0 + (s1 - s0) * frac).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[o * 2] = (interp and 0xFF).toByte()
            out[o * 2 + 1] = ((interp shr 8) and 0xFF).toByte()
        }
        return out
    }
}

private class SecondaryMicBuffer(capacityShorts: Int = 32768) {
    private val ring = ShortArray(capacityShorts)
    private var readPos = 0
    private var writePos = 0
    private var count = 0
    private val lock = Any()

    fun writeBytes(bytes: ByteArray, len: Int) = synchronized(lock) {
        var i = 0
        while (i + 1 < len) {
            val s = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()
            ring[writePos] = s
            writePos = (writePos + 1) % ring.size
            if (count < ring.size) {
                count++
            } else {
                readPos = (readPos + 1) % ring.size
            }
            i += 2
        }
    }

    fun readShorts(sampleCount: Int): ShortArray = synchronized(lock) {
        val out = ShortArray(sampleCount)
        val toRead = minOf(sampleCount, count)
        for (i in 0 until toRead) {
            out[i] = ring[readPos]
            readPos = (readPos + 1) % ring.size
        }
        count -= toRead
        out
    }
}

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
    private val secondaryJobs = CopyOnWriteArrayList<Job>()
    private val activeRecords = CopyOnWriteArrayList<AudioRecord>()
    private var monitorTrack: AudioTrack? = null

    @Volatile
    private var gain: Float = 1.0f

    @Volatile
    private var muted: Boolean = false

    @Volatile
    private var monitorEnabled: Boolean = false

    @Volatile
    var onVoicePcmForTranscription: ((ByteArray, Int) -> Unit)? = null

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

    fun start(preferredOutput: AudioDeviceInfo? = null, preferredInput: AudioDeviceInfo? = null): Boolean =
        start(preferredOutput = preferredOutput, preferredInputs = listOfNotNull(preferredInput))

    @SuppressLint("MissingPermission")
    fun start(
        preferredOutput: AudioDeviceInfo? = null,
        preferredInputs: List<AudioDeviceInfo> = emptyList()
    ): Boolean {
        if (captureJob?.isActive == true && _telemetry.value.isActive) return true

        val myGen = generation.incrementAndGet()
        val minBufIn = AudioRecord.getMinBufferSize(sampleRate, channelConfigIn, encoding)
            .coerceAtLeast(4096)
        val bufferSize = max(minBufIn, 4096)

        val targets: List<AudioDeviceInfo?> = if (preferredInputs.isEmpty()) listOf(null) else preferredInputs
        val opened = mutableListOf<Pair<AudioRecord, AudioDeviceInfo?>>()

        for (target in targets) {
            val rec = createAndStartRecord(bufferSize, target)
            if (rec != null) {
                opened.add(rec to target)
            }
        }

        if (opened.isEmpty()) {
            _telemetry.value = MicTelemetry(
                isActive = false,
                error = "Impossible d'initialiser le microphone"
            )
            return false
        }

        val warningMsg = if (preferredInputs.size > 1 && opened.size < preferredInputs.size) {
            "${opened.size}/${preferredInputs.size} micro(s) actif(s) (limite système)"
        } else {
            null
        }

        activeRecords.clear()
        opened.forEach { activeRecords.add(it.first) }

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

        val primaryRecord = opened.first().first
        val secondaryBuffers = mutableListOf<SecondaryMicBuffer>()
        secondaryJobs.clear()

        for (idx in 1 until opened.size) {
            val secRecord = opened[idx].first
            val ring = SecondaryMicBuffer()
            secondaryBuffers.add(ring)
            val secJob = scope.launch {
                val secBuf = ByteArray(bufferSize)
                while (isActive && myGen == generation.get() && secRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val read = runCatching { secRecord.read(secBuf, 0, secBuf.size) }.getOrDefault(-1)
                    if (read > 0) {
                        ring.writeBytes(secBuf, read)
                    } else if (read < 0) {
                        break
                    }
                }
            }
            secondaryJobs.add(secJob)
        }

        val startedAt = SystemClock.elapsedRealtime()
        _telemetry.value = MicTelemetry(
            isActive = true,
            elapsedMs = 0L,
            activeMicCount = opened.size,
            warning = warningMsg
        )

        captureJob = scope.launch {
            val buffer = ByteArray(bufferSize)
            try {
                while (isActive && myGen == generation.get() && primaryRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val read = runCatching { primaryRecord.read(buffer, 0, buffer.size) }.getOrDefault(-1)
                    if (read > 0) {
                        val currentGain = if (muted) 0f else gain
                        val sampleCount = read / 2
                        val extras = if (secondaryBuffers.isNotEmpty()) {
                            secondaryBuffers.map { it.readShorts(sampleCount) }
                        } else {
                            emptyList()
                        }
                        val db = MicPcmUtils.mixSamples(buffer, read, extras, currentGain)
                        val normalized = ((db + 54f) / 54f).coerceIn(0f, 1f)

                        if (myGen == generation.get()) {
                            _telemetry.value = MicTelemetry(
                                isActive = true,
                                levelNormalized = normalized,
                                levelDb = db,
                                elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                                activeMicCount = opened.size,
                                warning = warningMsg
                            )
                            onPcmFrame(buffer, read)
                            if (!muted) {
                                onVoicePcmForTranscription?.invoke(buffer, read)
                            }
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

    @SuppressLint("MissingPermission")
    private fun createAndStartRecord(bufferSize: Int, preferredInput: AudioDeviceInfo?): AudioRecord? {
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfigIn,
                encoding,
                bufferSize * 2
            )
        }.getOrNull() ?: return null

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            return null
        }

        preferredInput?.let { runCatching { record.preferredDevice = it } }
        val started = runCatching {
            record.startRecording()
            record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrDefault(false)

        if (!started) {
            runCatching { record.release() }
            return null
        }
        return record
    }

    fun stop() {
        generation.incrementAndGet()
        captureJob?.cancel()
        captureJob = null
        secondaryJobs.forEach { it.cancel() }
        secondaryJobs.clear()
        releaseHardware()
        _telemetry.value = MicTelemetry(isActive = false, levelNormalized = 0f, levelDb = -60f)
    }

    fun getSampleRate(): Int = sampleRate

    private fun releaseHardware() {
        activeRecords.forEach { rec ->
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            }
        }
        activeRecords.clear()

        runCatching {
            monitorTrack?.let {
                it.stop()
                it.release()
            }
        }
        monitorTrack = null
    }
}
