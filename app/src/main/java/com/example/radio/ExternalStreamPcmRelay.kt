package com.example.radio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import fr.galaxie.radio.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

data class ExternalRelayState(
    val isActive: Boolean = false,
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val stationHeader: String = "",
    val error: String? = null
)

/**
 * Single-connection HTTP/HTTPS external radio stream relay.
 *
 * - Sends `Icy-MetaData: 1`, cleanly strips inline Shoutcast/Icecast metadata blocks,
 *   and extracts live `StreamTitle='Artist - Title';` updates.
 * - Decodes MP3 / AAC / OGG audio to 44.1 kHz 16-bit mono PCM using MediaExtractor + MediaCodec
 *   (handling INFO_OUTPUT_FORMAT_CHANGED for HE-AAC/SBR streams).
 * - Feeds decoded PCM directly into WebradioStreamEngine so listeners on Icecast2 and the local
 *   Wi-Fi server hear the actual relayed stream (mixed with live mic & Voice-Over ducking).
 * - Optionally monitors the exact same decoded PCM on the phone's selected audio output device
 *   when local monitoring is enabled in the Mixer.
 */
class ExternalStreamPcmRelay(
    private val onPcmFrame: (ShortArray, Int) -> Unit,
    private val onMetadataUpdate: (title: String, artist: String) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        private const val TAG = "ExternalStreamRelay"
        private const val TARGET_RATE = 44100
        private const val MAX_REDIRECTS = 6
        private const val WINDOW_CAPACITY = 2 * 1024 * 1024 // 2 MB sliding window
        private const val PREBUFFER_BYTES = 24 * 1024 // ~1.5s at 128 kbps
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = AtomicLong(0L)
    private var readerJob: Job? = null
    private var decodeJob: Job? = null

    private val _state = MutableStateFlow(ExternalRelayState())
    val state: StateFlow<ExternalRelayState> = _state.asStateFlow()

    @Volatile
    private var currentUrl: String? = null
    @Volatile
    private var currentFallbackTitle: String = ""
    @Volatile
    private var currentFallbackArtist: String = ""

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var volume: Float = 1.0f

    @Volatile
    private var duckMultiplier: Float = 1.0f

    @Volatile
    private var localOutputEnabled: Boolean = true

    @Volatile
    private var preferredDevice: AudioDeviceInfo? = null

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    @Volatile
    private var activeDataSource: SlidingStreamDataSource? = null

    @Volatile
    private var monitorTrack: AudioTrack? = null

    fun setPaused(isPaused: Boolean) {
        if (isPaused == paused) return
        if (isPaused) {
            paused = true
            _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
        } else {
            // Rebuffer cleanly from the live edge rather than decoding overwritten ring-buffer bytes
            val url = currentUrl
            if (url != null && _state.value.isActive) {
                start(url, currentFallbackTitle, currentFallbackArtist)
            } else {
                paused = false
            }
        }
    }

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1.5f)
    }

    fun setDuckMultiplier(duck: Float) {
        duckMultiplier = duck.coerceIn(0.05f, 1.0f)
    }

    fun setLocalOutputEnabled(enabled: Boolean) {
        localOutputEnabled = enabled
    }

    fun setPreferredOutputDevice(device: AudioDeviceInfo?) {
        preferredDevice = device
        runCatching { monitorTrack?.preferredDevice = device }
    }

    fun start(url: String, fallbackTitle: String, fallbackArtist: String) {
        stop()
        val myGen = generation.incrementAndGet()
        currentUrl = url
        currentFallbackTitle = fallbackTitle
        currentFallbackArtist = fallbackArtist
        paused = false
        duckMultiplier = 1.0f
        _state.value = ExternalRelayState(
            isActive = true,
            isBuffering = true,
            isPlaying = false,
            title = fallbackTitle,
            artist = fallbackArtist
        )

        val dataSource = SlidingStreamDataSource(WINDOW_CAPACITY)
        activeDataSource = dataSource

        readerJob = scope.launch {
            runCatching {
                streamReaderLoop(url, dataSource, fallbackTitle, fallbackArtist, myGen)
            }.onFailure { err ->
                if (myGen == generation.get() && !dataSource.isClosed()) {
                    Log.w(TAG, "Reader error: ${err.message}")
                    val msg = "Flux externe interrompu : ${err.localizedMessage ?: "erreur réseau"}"
                    _state.value = _state.value.copy(isActive = false, isBuffering = false, isPlaying = false, error = msg)
                    onError(msg)
                }
            }.also {
                dataSource.markEof()
            }
        }

        decodeJob = scope.launch {
            runCatching {
                val ready = dataSource.awaitBytes(PREBUFFER_BYTES)
                if (!ready) {
                    if (myGen == generation.get() && !dataSource.isClosed()) {
                        val msg = "Impossible de recevoir le flux audio"
                        _state.value = _state.value.copy(isActive = false, isBuffering = false, isPlaying = false, error = msg)
                        onError(msg)
                    }
                    return@launch
                }
                decodeLoop(dataSource, myGen)
            }.onFailure { err ->
                if (myGen == generation.get() && !dataSource.isClosed()) {
                    Log.w(TAG, "Decode error: ${err.message}")
                    val msg = "Décodage du flux impossible : ${err.localizedMessage ?: "format non supporté"}"
                    _state.value = _state.value.copy(isActive = false, isBuffering = false, isPlaying = false, error = msg)
                    onError(msg)
                }
            }
        }
    }

    fun stop() {
        generation.incrementAndGet()
        currentUrl = null
        activeDataSource?.close()
        activeDataSource = null
        runCatching { activeConnection?.disconnect() }
        activeConnection = null
        readerJob?.cancel()
        readerJob = null
        decodeJob?.cancel()
        decodeJob = null
        releaseMonitorTrack()
        _state.value = ExternalRelayState()
    }

    private fun openStreamWithRedirects(initialUrl: String): HttpURLConnection {
        var current = initialUrl.trim()
        var redirects = 0
        while (redirects < MAX_REDIRECTS) {
            val parsedCurrent = URL(current)
            val conn = (parsedCurrent.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "OnAir/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Icy-MetaData", "1")
                setRequestProperty("Accept", "*/*")
            }
            conn.connect()
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("Redirection HTTP sans destination")
                val resolved = URL(parsedCurrent, location)
                // Refuse HTTPS -> HTTP downgrade redirects
                if (parsedCurrent.protocol.equals("https", ignoreCase = true) &&
                    resolved.protocol.equals("http", ignoreCase = true)
                ) {
                    throw SecurityException("Redirection HTTPS vers HTTP refusée par sécurité")
                }
                current = resolved.toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("Réponse HTTP $code")
            }
            return conn
        }
        throw IllegalStateException("Trop de redirections HTTP")
    }

    private fun streamReaderLoop(
        url: String,
        dataSource: SlidingStreamDataSource,
        fallbackTitle: String,
        fallbackArtist: String,
        myGen: Long
    ) {
        val conn = openStreamWithRedirects(url)
        if (myGen != generation.get()) {
            runCatching { conn.disconnect() }
            return
        }
        activeConnection = conn
        try {
            val icyMetaInt = conn.getHeaderField("icy-metaint")?.toIntOrNull() ?: 0
            val icyName = conn.getHeaderField("icy-name")?.trim().orEmpty()
            if (icyName.isNotBlank() && myGen == generation.get()) {
                _state.value = _state.value.copy(stationHeader = icyName)
            }

            val input: InputStream = conn.inputStream
            val audioChunk = ByteArray(8192)
            val metaBuf = ByteArrayOutputStream()
            var bytesUntilMeta = icyMetaInt

            while (!dataSource.isClosed()) {
                if (icyMetaInt <= 0) {
                    val read = input.read(audioChunk)
                    if (read <= 0) break
                    dataSource.append(audioChunk, 0, read)
                } else {
                    val toRead = minOf(audioChunk.size, bytesUntilMeta)
                    val read = input.read(audioChunk, 0, toRead)
                    if (read <= 0) break
                    dataSource.append(audioChunk, 0, read)
                    bytesUntilMeta -= read

                    if (bytesUntilMeta == 0) {
                        val lenByte = input.read()
                        if (lenByte < 0) break
                        val metaLen = lenByte * 16
                        if (metaLen > 0) {
                            metaBuf.reset()
                            var remaining = metaLen
                            val tmp = ByteArray(minOf(remaining, 4096))
                            while (remaining > 0) {
                                val r = input.read(tmp, 0, minOf(tmp.size, remaining))
                                if (r <= 0) break
                                metaBuf.write(tmp, 0, r)
                                remaining -= r
                            }
                            parseAndEmitIcyMetadata(
                                rawBytes = metaBuf.toByteArray(),
                                fallbackTitle = icyName.ifBlank { fallbackTitle },
                                fallbackArtist = fallbackArtist,
                                myGen = myGen
                            )
                        }
                        bytesUntilMeta = icyMetaInt
                    }
                }
            }
        } finally {
            runCatching { conn.disconnect() }
            if (activeConnection === conn) activeConnection = null
        }
    }

    private fun parseAndEmitIcyMetadata(
        rawBytes: ByteArray,
        fallbackTitle: String,
        fallbackArtist: String,
        myGen: Long
    ) {
        if (myGen != generation.get()) return
        val cleanedLen = rawBytes.indexOfFirst { it == 0.toByte() }.let { if (it < 0) rawBytes.size else it }
        if (cleanedLen <= 0) return
        val utf8 = String(rawBytes, 0, cleanedLen, Charsets.UTF_8)
        val raw = if (utf8.contains('\uFFFD')) {
            String(rawBytes, 0, cleanedLen, Charsets.ISO_8859_1)
        } else utf8

        val match = Regex("""StreamTitle='(.*?)';""", RegexOption.IGNORE_CASE).find(raw) ?: return
        val streamTitle = match.groupValues[1].trim()
        if (streamTitle.isBlank()) return

        val (artist, title) = if (streamTitle.contains(" - ")) {
            val parts = streamTitle.split(" - ", limit = 2)
            parts[0].trim().ifBlank { fallbackArtist } to parts[1].trim().ifBlank { fallbackTitle }
        } else {
            fallbackArtist to streamTitle
        }

        if (myGen == generation.get()) {
            _state.value = _state.value.copy(title = title, artist = artist)
            onMetadataUpdate(title, artist)
        }
    }

    private fun decodeLoop(dataSource: SlidingStreamDataSource, myGen: Long) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(dataSource)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val tf = extractor.getTrackFormat(i)
                val mime = tf.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = tf
                    break
                }
            }
            if (audioTrackIndex == -1 || format == null) {
                throw IllegalStateException("Aucune piste audio trouvée dans le flux")
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IllegalStateException("Format audio inconnu")
            var srcSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else TARGET_RATE
            var srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            if (myGen == generation.get()) {
                _state.value = _state.value.copy(isBuffering = false, isPlaying = !paused)
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var fracIndex = 0.0
            var pcmOutBytes = ByteArray(0)

            while (myGen == generation.get() && !dataSource.isClosed() && !outputDone) {
                if (paused) {
                    Thread.sleep(40L)
                    continue
                }

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        Log.d(TAG, "Output format changed: ${srcSampleRate}Hz, ${srcChannels}ch")
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)

                            val shortCount = bufferInfo.size / 2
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

                                val step = srcSampleRate.toDouble() / TARGET_RATE.toDouble()
                                val estimatedOut = ((frameCount / step).toInt() + 4).coerceAtLeast(1)
                                val resampled = ShortArray(estimatedOut)
                                var outCount = 0
                                val effVol = (volume * duckMultiplier).coerceIn(0f, 1.5f)
                                while (fracIndex < frameCount && outCount < resampled.size) {
                                    val idx = fracIndex.toInt()
                                    val scaled = (monoSrc[idx] * effVol).toInt()
                                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                    resampled[outCount++] = scaled.toShort()
                                    fracIndex += step
                                }
                                fracIndex -= frameCount

                                if (outCount > 0) {
                                    // 1. Always push decoded PCM to the radio broadcast engine (Icecast & Wi-Fi local)
                                    onPcmFrame(resampled, outCount)

                                    // 2. Optionally monitor on the phone's physical audio output if enabled
                                    if (localOutputEnabled) {
                                        val track = ensureMonitorTrack()
                                        val needed = outCount * 2
                                        if (pcmOutBytes.size < needed) pcmOutBytes = ByteArray(needed)
                                        var bi = 0
                                        for (i in 0 until outCount) {
                                            val s = resampled[i].toInt()
                                            pcmOutBytes[bi++] = (s and 0xFF).toByte()
                                            pcmOutBytes[bi++] = ((s shr 8) and 0xFF).toByte()
                                        }
                                        runCatching { track?.write(pcmOutBytes, 0, needed) }
                                    }
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            releaseMonitorTrack()
        }
    }

    private fun ensureMonitorTrack(): AudioTrack? {
        monitorTrack?.let { return it }
        return runCatching {
            val minBuf = AudioTrack.getMinBufferSize(
                TARGET_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(8192)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(TARGET_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuf, 16384))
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
}

/**
 * Thread-safe sliding window MediaDataSource backed by a circular byte buffer so
 * MediaExtractor can sniff the initial header and stream live HTTP radio bytes continuously.
 */
private class SlidingStreamDataSource(private val capacity: Int) : MediaDataSource() {
    private val lock = Object()
    private val buffer = ByteArray(capacity)
    private var totalWritten = 0L
    private var eof = false
    private var closed = false

    fun append(src: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        synchronized(lock) {
            for (i in 0 until length) {
                val idx = ((totalWritten + i) % capacity).toInt()
                buffer[idx] = src[offset + i]
            }
            totalWritten += length
            lock.notifyAll()
        }
    }

    fun awaitBytes(minBytes: Int): Boolean {
        synchronized(lock) {
            while (!closed && !eof && totalWritten < minBytes) {
                runCatching { lock.wait(250L) }
            }
            return totalWritten > 0L
        }
    }

    fun markEof() {
        synchronized(lock) {
            eof = true
            lock.notifyAll()
        }
    }

    fun isClosed(): Boolean = synchronized(lock) { closed }

    override fun readAt(position: Long, dest: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        synchronized(lock) {
            while (!closed && !eof && position >= totalWritten) {
                runCatching { lock.wait(200L) }
            }
            if (closed) return -1
            if (position >= totalWritten) return -1

            val oldestValid = (totalWritten - capacity).coerceAtLeast(0L)
            val safePos = if (position < oldestValid) oldestValid else position
            val available = (totalWritten - safePos).toInt()
            if (available <= 0) return -1

            val toCopy = minOf(size, available)
            for (i in 0 until toCopy) {
                val idx = ((safePos + i) % capacity).toInt()
                dest[offset + i] = buffer[idx]
            }
            return toCopy
        }
    }

    override fun getSize(): Long = -1L

    override fun close() {
        synchronized(lock) {
            closed = true
            lock.notifyAll()
        }
    }
}
