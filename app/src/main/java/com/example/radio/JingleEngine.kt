package com.example.radio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import com.example.model.JingleItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

data class JinglePlaybackState(
    val activeIds: Set<String> = emptySet(),
    val progressById: Map<String, Float> = emptyMap()
)

private class ActiveJingleVoice(
    val item: JingleItem,
    val samples: ShortArray,
    val gain: Float,
    var cursor: Int = 0
)

/**
 * Pure DSP synthesizer for built-in radio jingles (44.1 kHz 16-bit mono PCM).
 * Extracted as an object so it is unit-testable without Android runtime dependencies.
 */
object BuiltinJingleSynth {
    const val SAMPLE_RATE = 44100

    fun synthesize(effectId: String): ShortArray = when (effectId) {
        "TOP_HOUR" -> synthesizeTopHour()
        "INTRO_CHIME" -> synthesizeIntroChime()
        "TRANSITION_SWEEP" -> synthesizeTransitionSweep()
        "OUTRO_STING" -> synthesizeOutroSting()
        else -> synthesizeIntroChime()
    }

    /** Classic European radio time-signal pips: 3 short 1 kHz pips + 1 long 1 kHz tone. */
    private fun synthesizeTopHour(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 2.4).toInt()
        val out = ShortArray(totalSamples)
        val pipStarts = listOf(0.0, 0.5, 1.0)
        val pipLen = (SAMPLE_RATE * 0.14).toInt()
        for (startSec in pipStarts) {
            val startIdx = (startSec * SAMPLE_RATE).toInt()
            for (i in 0 until pipLen) {
                val idx = startIdx + i
                if (idx >= totalSamples) break
                val t = i.toDouble() / SAMPLE_RATE
                val env = fadeEnv(i, pipLen, 220)
                val valF = sin(2.0 * PI * 1000.0 * t) * 0.72 * env
                out[idx] = toPcm(valF)
            }
        }
        val finalStart = (1.5 * SAMPLE_RATE).toInt()
        val finalLen = (SAMPLE_RATE * 0.75).toInt()
        for (i in 0 until finalLen) {
            val idx = finalStart + i
            if (idx >= totalSamples) break
            val t = i.toDouble() / SAMPLE_RATE
            val env = fadeEnv(i, finalLen, 320) * exp(-t * 1.4)
            val valF = (sin(2.0 * PI * 1000.0 * t) * 0.65 + sin(2.0 * PI * 2000.0 * t) * 0.15) * env
            out[idx] = toPcm(valF)
        }
        return out
    }

    /** Warm rising studio triad chime (C5 - E5 - G5 - C6). */
    private fun synthesizeIntroChime(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 2.1).toInt()
        val acc = DoubleArray(totalSamples)
        val notes = listOf(
            0.00 to 523.25,
            0.16 to 659.25,
            0.32 to 783.99,
            0.48 to 1046.50
        )
        for ((startSec, freq) in notes) {
            val startIdx = (startSec * SAMPLE_RATE).toInt()
            val len = (SAMPLE_RATE * 1.45).toInt()
            for (i in 0 until len) {
                val idx = startIdx + i
                if (idx >= totalSamples) break
                val t = i.toDouble() / SAMPLE_RATE
                val attack = (i.toDouble() / 600.0).coerceAtMost(1.0)
                val env = attack * exp(-t * 2.8)
                val tone = sin(2.0 * PI * freq * t) * 0.42 +
                    sin(2.0 * PI * freq * 2.0 * t) * 0.12 +
                    sin(2.0 * PI * freq * 0.5 * t) * 0.08
                acc[idx] += tone * env
            }
        }
        return ShortArray(totalSamples) { i -> toPcm(acc[i].coerceIn(-0.95, 0.95)) }
    }

    /** Quick upward resonant transition sweep for segues between songs or talk breaks. */
    private fun synthesizeTransitionSweep(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 1.1).toInt()
        val out = ShortArray(totalSamples)
        var phase = 0.0
        for (i in 0 until totalSamples) {
            val norm = i.toDouble() / totalSamples
            val freq = 180.0 + norm * norm * 1450.0
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val env = sin(PI * norm) * sin(PI * norm)
            val shimmer = sin(phase * 1.5) * 0.18
            val noise = ((i * 1103515245 + 12345) and 0xFFFF).toDouble() / 32768.0 - 1.0
            val sample = (sin(phase) * 0.52 + shimmer + noise * 0.14 * norm) * env * 0.85
            out[i] = toPcm(sample)
        }
        return out
    }

    /** Punchy closing sting (G5 -> C5 + warm bass drop). */
    private fun synthesizeOutroSting(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 1.6).toInt()
        val acc = DoubleArray(totalSamples)
        val hits = listOf(
            Triple(0.0, 783.99, 0.55),
            Triple(0.18, 523.25, 1.35)
        )
        for ((startSec, freq, durSec) in hits) {
            val startIdx = (startSec * SAMPLE_RATE).toInt()
            val len = (durSec * SAMPLE_RATE).toInt()
            for (i in 0 until len) {
                val idx = startIdx + i
                if (idx >= totalSamples) break
                val t = i.toDouble() / SAMPLE_RATE
                val attack = (i.toDouble() / 350.0).coerceAtMost(1.0)
                val env = attack * exp(-t * 3.1)
                val tone = sin(2.0 * PI * freq * t) * 0.5 +
                    sin(2.0 * PI * (freq * 0.5) * t) * 0.3 +
                    sin(2.0 * PI * (freq * 2.0) * t) * 0.1
                acc[idx] += tone * env
            }
        }
        return ShortArray(totalSamples) { i -> toPcm(acc[i].coerceIn(-0.95, 0.95)) }
    }

    private fun fadeEnv(index: Int, total: Int, fadeSamples: Int): Double {
        val fadeIn = (index.toDouble() / fadeSamples).coerceIn(0.0, 1.0)
        val fadeOut = ((total - 1 - index).toDouble() / fadeSamples).coerceIn(0.0, 1.0)
        return minOf(fadeIn, fadeOut)
    }

    private fun toPcm(sample: Double): Short =
        (sample.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
}

/**
 * Low-latency real-time jingle & soundboard engine.
 * - Pre-caches decoded 44.1 kHz mono PCM for instant 1-tap playback.
 * - Mixes active jingles simultaneously over music and microphone into WebradioStreamEngine
 *   (Icecast + Wi-Fi local) AND monitors them on the selected physical audio output.
 */
class JingleEngine(
    private val context: Context,
    private val onPcmFrame: (ShortArray, Int) -> Unit
) {
    companion object {
        private const val TAG = "JingleEngine"
        private const val SAMPLE_RATE = 44100
        private const val FRAME_SAMPLES = 882 // 20 ms at 44.1 kHz
        private const val FRAME_MS = 20L
        private const val MAX_JINGLE_DURATION_SECONDS = 60
        private const val MAX_CACHED_SAMPLES = SAMPLE_RATE * MAX_JINGLE_DURATION_SECONDS
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sampleCache = ConcurrentHashMap<String, ShortArray>()
    private val activeVoices = CopyOnWriteArrayList<ActiveJingleVoice>()
    private var pumpJob: Job? = null

    @Volatile
    private var masterJingleVolume: Float = 1.0f

    @Volatile
    private var localOutputEnabled: Boolean = true

    @Volatile
    private var preferredDevice: AudioDeviceInfo? = null

    @Volatile
    private var monitorTrack: AudioTrack? = null

    private val _playbackState = MutableStateFlow(JinglePlaybackState())
    val playbackState: StateFlow<JinglePlaybackState> = _playbackState.asStateFlow()

    fun setMasterJingleVolume(volume: Float) {
        masterJingleVolume = volume.coerceIn(0f, 1.5f)
    }

    fun setLocalOutputEnabled(enabled: Boolean) {
        localOutputEnabled = enabled
    }

    fun setPreferredOutputDevice(device: AudioDeviceInfo?) {
        preferredDevice = device
        runCatching { monitorTrack?.preferredDevice = device }
    }

    /**
     * Plays or stops a jingle immediately. If the same jingle is currently playing, stops it
     * for clean rapid broadcast control; otherwise starts it right away.
     */
    fun triggerOrStop(item: JingleItem, onError: (String) -> Unit = {}) {
        val existing = activeVoices.firstOrNull { it.item.id == item.id }
        if (existing != null) {
            activeVoices.remove(existing)
            emitState()
            return
        }

        val cached = sampleCache[item.id]
        if (cached != null) {
            enqueueVoice(item, cached)
            return
        }

        scope.launch {
            val loaded = runCatching { loadPcm(item) }.getOrNull()
            if (loaded == null || loaded.isEmpty()) {
                withContext(Dispatchers.Main) {
                    onError("Impossible de lire le jingle « ${item.name} »")
                }
                return@launch
            }
            sampleCache[item.id] = loaded
            enqueueVoice(item, loaded)
        }
    }

    /** Stops every currently playing jingle instantaneously. */
    fun stopAll() {
        activeVoices.clear()
        emitState()
        releaseMonitorTrack()
    }

    /** Removes a jingle's cached audio when deleted by the user. */
    fun evict(jingleId: String) {
        activeVoices.removeAll { it.item.id == jingleId }
        sampleCache.remove(jingleId)
        emitState()
    }

    suspend fun extractJingleMetadata(uri: Uri): Pair<String, Long> = withContext(Dispatchers.IO) {
        var displayName = "Jingle"
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) displayName = cursor.getString(idx) ?: displayName
                    }
                }
        }
        val cleanName = displayName.substringBeforeLast('.')
            .replace('_', ' ')
            .replace('-', ' ')
            .trim()
            .ifBlank { "Jingle" }
            .take(28)

        var durationMs = 0L
        runCatching {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { durationMs = it }
            } finally {
                retriever.release()
            }
        }
        cleanName to durationMs
    }

    private fun enqueueVoice(item: JingleItem, samples: ShortArray) {
        activeVoices.removeAll { it.item.id == item.id }
        activeVoices.add(ActiveJingleVoice(item = item, samples = samples, gain = item.volume))
        emitState()
        ensurePumpRunning()
    }

    private fun ensurePumpRunning() {
        if (pumpJob?.isActive == true) return
        pumpJob = scope.launch {
            val mixShorts = ShortArray(FRAME_SAMPLES)
            val pcmBytes = ByteArray(FRAME_SAMPLES * 2)
            var nextTickMs = SystemClock.elapsedRealtime()
            var lastUiEmitMs = 0L

            try {
                while (isActive && activeVoices.isNotEmpty()) {
                    val masterVol = masterJingleVolume
                    val finished = mutableListOf<ActiveJingleVoice>()

                    for (i in 0 until FRAME_SAMPLES) {
                        var sum = 0
                        for (voice in activeVoices) {
                            if (voice.cursor < voice.samples.size) {
                                val s = voice.samples[voice.cursor++]
                                sum += (s * voice.gain * masterVol).toInt()
                            } else {
                                if (!finished.contains(voice)) finished.add(voice)
                            }
                        }
                        val clamped = sum.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        mixShorts[i] = clamped.toShort()
                        val bi = i * 2
                        pcmBytes[bi] = (clamped and 0xFF).toByte()
                        pcmBytes[bi + 1] = ((clamped shr 8) and 0xFF).toByte()
                    }

                    // 1. Always push into broadcast mixer (Wi-Fi local + Icecast)
                    onPcmFrame(mixShorts, FRAME_SAMPLES)

                    // 2. Monitor on the phone's selected output device for instant feedback
                    if (localOutputEnabled) {
                        val track = ensureMonitorTrack()
                        runCatching { track?.write(pcmBytes, 0, pcmBytes.size) }
                    }

                    if (finished.isNotEmpty()) {
                        activeVoices.removeAll(finished.toSet())
                        emitState()
                    } else {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastUiEmitMs >= 60L) {
                            lastUiEmitMs = now
                            emitState()
                        }
                    }

                    nextTickMs += FRAME_MS
                    val sleepMs = nextTickMs - SystemClock.elapsedRealtime()
                    if (sleepMs > 0L) delay(sleepMs) else nextTickMs = SystemClock.elapsedRealtime()
                }
            } finally {
                emitState()
                releaseMonitorTrack()
            }
        }
    }

    private fun emitState() {
        val ids = activeVoices.map { it.item.id }.toSet()
        val progress = activeVoices.associate { v ->
            val p = if (v.samples.isNotEmpty()) (v.cursor.toFloat() / v.samples.size.toFloat()).coerceIn(0f, 1f) else 0f
            v.item.id to p
        }
        _playbackState.value = JinglePlaybackState(activeIds = ids, progressById = progress)
    }

    private fun loadPcm(item: JingleItem): ShortArray? {
        if (item.isBuiltin) {
            return BuiltinJingleSynth.synthesize(item.builtinEffect)
        }
        if (item.uriString.isBlank()) return null
        return decodeUriToMono44k(Uri.parse(item.uriString))
    }

    private fun decodeUriToMono44k(uri: Uri): ShortArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(context, uri, null)
            var audioIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val tf = extractor.getTrackFormat(i)
                val mime = tf.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioIdx = i
                    format = tf
                    break
                }
            }
            if (audioIdx == -1 || format == null) return null

            extractor.selectTrack(audioIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var srcRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else SAMPLE_RATE
            var srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            val collected = ShortCollector(initialCapacity = SAMPLE_RATE * 4, maxCapacity = MAX_CACHED_SAMPLES)
            var inputDone = false
            var outputDone = false
            var fracIndex = 0.0

            while (!outputDone && collected.size < MAX_CACHED_SAMPLES) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val read = extractor.readSampleData(inBuf, 0)
                            if (read < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = codec.outputFormat
                    if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        srcRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                    }
                    if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        srcChannels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)

                        val shortCount = info.size / 2
                        val frameCount = shortCount / srcChannels
                        if (frameCount > 0) {
                            val monoSrc = ShortArray(frameCount)
                            for (f in 0 until frameCount) {
                                var sum = 0
                                for (c in 0 until srcChannels) {
                                    sum += outBuf.short.toInt()
                                }
                                monoSrc[f] = (sum / srcChannels).toShort()
                            }
                            val step = srcRate.toDouble() / SAMPLE_RATE.toDouble()
                            while (fracIndex < frameCount && collected.size < MAX_CACHED_SAMPLES) {
                                collected.add(monoSrc[fracIndex.toInt()])
                                fracIndex += step
                            }
                            fracIndex -= frameCount
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }
            collected.toShortArray()
        } catch (err: Exception) {
            Log.w(TAG, "Failed to decode jingle: ${err.message}")
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun ensureMonitorTrack(): AudioTrack? {
        monitorTrack?.let { return it }
        return runCatching {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuf, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            preferredDevice?.let { runCatching { track.preferredDevice = it } }
            track.play()
            monitorTrack = track
            track
        }.getOrNull()
    }

    private fun releaseMonitorTrack() {
        runCatching {
            monitorTrack?.let {
                it.stop()
                it.release()
            }
        }
        monitorTrack = null
    }

    private class ShortCollector(initialCapacity: Int, private val maxCapacity: Int) {
        private var data = ShortArray(initialCapacity.coerceAtMost(maxCapacity))
        var size: Int = 0
            private set

        fun add(value: Short) {
            if (size >= maxCapacity) return
            if (size == data.size) {
                val nextSize = (data.size * 2).coerceAtMost(maxCapacity)
                data = data.copyOf(nextSize)
            }
            data[size++] = value
        }

        fun toShortArray(): ShortArray = data.copyOf(size)
    }
}
