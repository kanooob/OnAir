package com.example.radio

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Base64
import com.example.model.ConnectionState
import com.example.model.IcecastConfig
import com.example.model.LocalServerConfig
import fr.galaxie.radio.BuildConfig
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
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.log10
import kotlin.math.sqrt

data class MetadataDeliveryStatus(
    val status: String = "En attente de diffusion",
    val isError: Boolean = false,
    val sentAt: String = ""
)

private class LocalStreamClient(
    val socket: Socket,
    val out: OutputStream,
    val icyMetaInt: Int,
    queueCapacity: Int = 32
) {
    val queue = ArrayBlockingQueue<ByteArray>(queueCapacity)
    val closed = AtomicBoolean(false)
    val droppedFrames = AtomicInteger(0)
    var writerJob: Job? = null
    var bytesSinceMeta: Int = 0
    var lastSentMetadata: String = ""

    fun close() {
        if (closed.compareAndSet(false, true)) {
            writerJob?.cancel()
            queue.clear()
            runCatching { out.close() }
            runCatching { socket.close() }
        }
    }
}

/**
 * Dual online streaming engine with a REAL-TIME 44.1 kHz 16-bit mono PCM audio mixer pump.
 *
 * - Mixes live music PCM (from LocalPcmDecoder OR ExternalStreamPcmRelay) + live microphone PCM
 *   (from MicrophoneEngine) into a single continuous stream (with silent keepalive frames if idle).
 * - Sends real Icecast2 metadata updates via HTTP/1.1 `/admin/metadata` with proper Host:port,
 *   User-Agent, %20 URL encoding, charset=UTF-8, and full HTTP response verification.
 * - Supports inline ICY metadata (`icy-metaint: 16000`) on the local Wi-Fi HTTP `/stream` server
 *   so radio players (VLC, Winamp, downstream relays) receive real-time `StreamTitle` updates.
 */
class WebradioStreamEngine(private val context: Context) {

    companion object {
        private const val SAMPLE_RATE = 44100
        private const val FRAME_SAMPLES = 1764 // 40 ms at 44.1 kHz
        private const val FRAME_MS = 40L
        private const val RING_CAPACITY = SAMPLE_RATE * 3 // 3 seconds ring buffer
        private const val ICY_META_INTERVAL = 16000
        private const val MAX_HEADER_LINES = 64
        private const val MAX_HEADER_LINE_LENGTH = 2048
        private const val MAX_TOTAL_HEADER_BYTES = 16384
        private const val HEADER_READ_TIMEOUT_MS = 5000
        private const val CLIENT_QUEUE_CAPACITY = 48
        private const val MAX_CONSECUTIVE_DROPS = 25
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _icecastState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val icecastState: StateFlow<ConnectionState> = _icecastState.asStateFlow()

    private val _localServerState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val localServerState: StateFlow<ConnectionState> = _localServerState.asStateFlow()

    private val _bytesSent = MutableStateFlow(0L)
    val bytesSent: StateFlow<Long> = _bytesSent.asStateFlow()

    private val _listenersCount = MutableStateFlow(0)
    val listenersCount: StateFlow<Int> = _listenersCount.asStateFlow()

    private val _streamLog = MutableStateFlow("Prêt à diffuser")
    val streamLog: StateFlow<String> = _streamLog.asStateFlow()

    private val _localIp = MutableStateFlow<String?>(null)
    val localIp: StateFlow<String?> = _localIp.asStateFlow()

    private val _metadataStatus = MutableStateFlow(MetadataDeliveryStatus())
    val metadataStatus: StateFlow<MetadataDeliveryStatus> = _metadataStatus.asStateFlow()

    private val _musicLevelNormalized = MutableStateFlow(0f)
    val musicLevelNormalized: StateFlow<Float> = _musicLevelNormalized.asStateFlow()

    private val _musicDb = MutableStateFlow(-60f)
    val musicDb: StateFlow<Float> = _musicDb.asStateFlow()

    private val _activeCodecLabel = MutableStateFlow("AAC 128 kbps")
    val activeCodecLabel: StateFlow<String> = _activeCodecLabel.asStateFlow()

    @Volatile
    private var lastMusicMeterMs: Long = 0L

    @Volatile
    var onPrompterTextReceived: ((String) -> Unit)? = null

    private val prompterTextLock = Any()
    private val prompterAuthLimiter = AuthRateLimiter()
    private val localServerAuthLimiter = AuthRateLimiter()

    @Volatile
    private var prompterEnabled: Boolean = false

    @Volatile
    private var currentPrompterText: String = ""

    @Volatile
    private var currentPrompterUpdatedAtMs: Long = 0L

    @Volatile
    private var prompterRequireAuth: Boolean = false

    @Volatile
    private var prompterAuthToken: String = ""

    fun setPrompterEnabled(enabled: Boolean) {
        prompterEnabled = enabled
    }

    fun isPrompterEnabled(): Boolean = prompterEnabled

    fun updatePrompterText(text: String) {
        synchronized(prompterTextLock) {
            currentPrompterText = PrompterTextParser.truncateStartUtf8(
                text = text,
                maxBytes = PrompterTextParser.MAX_ACCUMULATED_TEXT_BYTES
            )
            currentPrompterUpdatedAtMs = System.currentTimeMillis()
        }
    }

    fun setPrompterSecurity(requireAuth: Boolean, token: String) {
        prompterRequireAuth = requireAuth
        prompterAuthToken = token.trim()
    }

    // Shared real-time AAC-LC ADTS encoder (fallback to WAV PCM only if MediaCodec fails)
    private val encoderLock = Any()
    private var aacEncoder: AacAdtsEncoder? = null
    @Volatile
    private var useAacOutput: Boolean = true
    @Volatile
    private var activeBitrateKbps: Int = 128
    @Volatile
    private var activeContentType: String = AacAdtsEncoder.CONTENT_TYPE_AAC

    // Ring buffers for live mixing (music + mic)
    private val micLock = Any()
    private val micBuffer = ShortArray(RING_CAPACITY)
    private var micRead = 0
    private var micWrite = 0
    private var micAvailable = 0

    private val musicLock = Any()
    private val musicBuffer = ShortArray(RING_CAPACITY)
    private var musicRead = 0
    private var musicWrite = 0
    private var musicAvailable = 0

    private val jingleLock = Any()
    private val jingleBuffer = ShortArray(RING_CAPACITY)
    private var jingleRead = 0
    private var jingleWrite = 0
    private var jingleAvailable = 0

    // Mixer pump job
    private var pumpJob: Job? = null

    // Icecast source socket
    private val icecastGen = AtomicLong(0L)
    private var icecastSocket: Socket? = null
    private var icecastOutput: OutputStream? = null
    private var icecastConfig: IcecastConfig? = null
    private var icecastJob: Job? = null
    private var metadataJob: Job? = null
    private val metadataDeduplicator = MetadataDeduplicator()

    // Local HTTP Server
    private val serverGen = AtomicLong(0L)
    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var localServerConfig: LocalServerConfig = LocalServerConfig()
    private val activeClients = CopyOnWriteArrayList<LocalStreamClient>()

    @Volatile
    private var currentFormattedMetadata: String = "OnAir — En direct"
    @Volatile
    private var currentTitle: String = "OnAir — En direct"
    @Volatile
    private var currentArtist: String = ""
    @Volatile
    private var currentMicLive: Boolean = false
    @Volatile
    private var currentStationName: String = "OnAir"

    fun refreshLocalIp(): String? {
        val ip = detectWifiOrLanIpv4()
        _localIp.value = ip
        return ip
    }

    fun clearMusicBuffer() {
        synchronized(musicLock) {
            musicRead = 0
            musicWrite = 0
            musicAvailable = 0
        }
        _musicLevelNormalized.value = 0f
        _musicDb.value = -60f
        lastMusicMeterMs = 0L
    }

    fun clearJingleBuffer() {
        synchronized(jingleLock) {
            jingleRead = 0
            jingleWrite = 0
            jingleAvailable = 0
        }
    }

    /** Push decoded mono 44.1 kHz PCM shorts from JingleEngine into the live overlay mix queue. */
    fun pushJinglePcmShorts(samples: ShortArray, count: Int) {
        if (count <= 0) return
        synchronized(jingleLock) {
            for (i in 0 until count) {
                jingleBuffer[jingleWrite] = samples[i]
                jingleWrite = (jingleWrite + 1) % RING_CAPACITY
                if (jingleAvailable < RING_CAPACITY) {
                    jingleAvailable++
                } else {
                    jingleRead = (jingleRead + 1) % RING_CAPACITY
                }
            }
        }
    }

    fun updateMetadata(
        formatted: String,
        title: String,
        artist: String,
        isMicLive: Boolean,
        sendToIcecast: Boolean,
        forcePush: Boolean = false
    ) {
        val safeFormatted = formatted.ifBlank { "OnAir" }
        currentFormattedMetadata = safeFormatted
        currentTitle = title
        currentArtist = artist
        currentMicLive = isMicLive

        val cfg = icecastConfig
        val iceLive = _icecastState.value is ConnectionState.Live
        val localLive = _localServerState.value is ConnectionState.Live

        if (sendToIcecast && cfg != null && iceLive) {
            if (metadataDeduplicator.shouldSend(safeFormatted, force = forcePush)) {
                metadataJob?.cancel()
                metadataJob = scope.launch {
                    pushIcecastMetadata(cfg, safeFormatted)
                }
            }
        } else if (localLive && (forcePush || !iceLive)) {
            val icyClients = activeClients.count { it.icyMetaInt > 0 }
            val timeStr = nowTimestamp()
            _metadataStatus.value = MetadataDeliveryStatus(
                status = if (icyClients > 0) {
                    "Diffusée sur Wi-Fi local (ICY · $icyClients auditeur(s))"
                } else {
                    "Prête sur Wi-Fi local (/status & ICY)"
                },
                isError = false,
                sentAt = timeStr
            )
        } else if (!iceLive && !localLive) {
            _metadataStatus.value = MetadataDeliveryStatus(
                status = "En attente de diffusion (Icecast ou Wi-Fi local)",
                isError = false,
                sentAt = ""
            )
        }
    }

    fun forceSendCurrentMetadata(sendToIcecast: Boolean) {
        val cfg = icecastConfig
        val iceLive = _icecastState.value is ConnectionState.Live
        val localLive = _localServerState.value is ConnectionState.Live
        if (iceLive && cfg != null && sendToIcecast) {
            metadataJob?.cancel()
            metadataJob = scope.launch {
                pushIcecastMetadata(cfg, currentFormattedMetadata)
            }
        } else if (localLive) {
            _metadataStatus.value = MetadataDeliveryStatus(
                status = "Mise à jour locale envoyée (/status & ICY)",
                isError = false,
                sentAt = nowTimestamp()
            )
        } else {
            _metadataStatus.value = MetadataDeliveryStatus(
                status = "Aucune diffusion active pour envoyer les métadonnées",
                isError = true,
                sentAt = ""
            )
        }
    }

    /** Push raw 16-bit LE mono PCM bytes from MicrophoneEngine into the live mic mix queue. */
    fun pushMicPcmBytes(data: ByteArray, length: Int) {
        val samples = length / 2
        if (samples <= 0) return
        synchronized(micLock) {
            var i = 0
            while (i + 1 < length) {
                val low = data[i].toInt() and 0xFF
                val high = data[i + 1].toInt()
                val s = ((high shl 8) or low).toShort()
                micBuffer[micWrite] = s
                micWrite = (micWrite + 1) % RING_CAPACITY
                if (micAvailable < RING_CAPACITY) {
                    micAvailable++
                } else {
                    micRead = (micRead + 1) % RING_CAPACITY
                }
                i += 2
            }
        }
    }

    /** Push decoded mono 44.1 kHz PCM shorts from LocalPcmDecoder / ExternalStreamPcmRelay into the live music mix queue. */
    fun pushMusicPcmShorts(samples: ShortArray, count: Int) {
        if (count <= 0) return
        var sumSquares = 0.0
        synchronized(musicLock) {
            for (i in 0 until count) {
                val sample = samples[i]
                val norm = sample / 32768.0
                sumSquares += norm * norm
                musicBuffer[musicWrite] = sample
                musicWrite = (musicWrite + 1) % RING_CAPACITY
                if (musicAvailable < RING_CAPACITY) {
                    musicAvailable++
                } else {
                    musicRead = (musicRead + 1) % RING_CAPACITY
                }
            }
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastMusicMeterMs >= 80L) {
            lastMusicMeterMs = now
            val rms = sqrt(sumSquares / count)
            val db = if (rms > 1e-6) (20.0 * log10(rms)).toFloat().coerceIn(-60f, 0f) else -60f
            val normalized = ((db + 54f) / 54f).coerceIn(0f, 1f)
            _musicDb.value = db
            _musicLevelNormalized.value = normalized
        }
    }

    fun decayMusicMeterIfIdle() {
        val now = SystemClock.elapsedRealtime()
        if (lastMusicMeterMs == 0L || now - lastMusicMeterMs > 300L) {
            if (_musicLevelNormalized.value != 0f) {
                _musicLevelNormalized.value = 0f
                _musicDb.value = -60f
            }
        }
    }

    fun startIcecast(config: IcecastConfig, sendInitialMetadata: Boolean = true) {
        stopIcecast()
        if (config.host.isBlank()) {
            _icecastState.value = ConnectionState.Error("Adresse du serveur Icecast manquante")
            _streamLog.value = "Erreur : hôte Icecast vide"
            return
        }
        icecastConfig = config
        currentStationName = config.stationName.ifBlank { "OnAir" }
        _icecastState.value = ConnectionState.Connecting
        _streamLog.value = "Connexion à ${config.host}:${config.port}${config.mountPoint}..."

        val myGen = icecastGen.incrementAndGet()
        icecastJob = scope.launch {
            var openedSocket: Socket? = null
            runCatching {
                val safeHost = HttpSecurityUtils.sanitizeHttpHeaderValue(config.host, maxLength = 253)
                val safeMount = HttpSecurityUtils.sanitizeMountPath(config.mountPoint)
                val safeUser = HttpSecurityUtils.sanitizeHttpHeaderValue(config.username, maxLength = 128)
                val safeName = HttpSecurityUtils.sanitizeHttpHeaderValue(config.stationName, maxLength = 128).ifBlank { "OnAir" }
                val safeDesc = HttpSecurityUtils.sanitizeHttpHeaderValue(config.stationDescription, maxLength = 256)
                val safeGenre = HttpSecurityUtils.sanitizeHttpHeaderValue(config.stationGenre, maxLength = 128)

                val socket = createSocketWithOptionalTls(
                    host = safeHost,
                    port = config.port,
                    useSsl = config.useSsl,
                    connectTimeoutMs = 8000,
                    readTimeoutMs = 8000
                )
                openedSocket = socket
                val out = socket.getOutputStream()
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

                val credentials = "$safeUser:${config.password}"
                val authHeader = Base64.encodeToString(credentials.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

                // Start/reconfigure the shared AAC encoder before sending Content-Type to Icecast
                val isAac = ensureEncoderStarted(config.bitrateKbps)
                val contentType = if (isAac) AacAdtsEncoder.CONTENT_TYPE_AAC else AacAdtsEncoder.CONTENT_TYPE_WAV
                val realBitrate = if (isAac) activeBitrateKbps else (SAMPLE_RATE * 16 / 1000)

                val request = buildString {
                    append("PUT $safeMount HTTP/1.1\r\n")
                    append("Host: $safeHost:${config.port}\r\n")
                    append("Authorization: Basic $authHeader\r\n")
                    append("User-Agent: OnAir/${BuildConfig.VERSION_NAME}\r\n")
                    append("Content-Type: $contentType\r\n")
                    append("Ice-Public: ${if (config.isPublic) "1" else "0"}\r\n")
                    append("Ice-Name: $safeName\r\n")
                    append("Ice-Description: $safeDesc\r\n")
                    append("Ice-Genre: $safeGenre\r\n")
                    append("Ice-Bitrate: $realBitrate\r\n")
                    append("Ice-Audio-Info: samplerate=$SAMPLE_RATE;channels=1;bitrate=$realBitrate\r\n")
                    append("Expect: 100-continue\r\n")
                    append("\r\n")
                }

                out.write(request.toByteArray(Charsets.UTF_8))
                out.flush()

                val statusLine = reader.readLine().orEmpty()
                if (!statusLine.contains("200") && !statusLine.contains("100") && !statusLine.contains("OK")) {
                    socket.close()
                    throw IllegalStateException(
                        if (statusLine.isBlank()) "Réponse vide du serveur Icecast"
                        else "Refus serveur : $statusLine"
                    )
                }
                // Drain remaining handshake headers before streaming audio bytes
                var hLines = 0
                while (hLines < 32) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) break
                    hLines++
                }

                if (!isAac) {
                    val header = createStreamingWavHeader(SAMPLE_RATE, 1, 16)
                    out.write(header)
                    out.flush()
                    _bytesSent.value += header.size
                }

                if (myGen != icecastGen.get()) {
                    runCatching { socket.close() }
                    return@runCatching
                }

                icecastSocket = socket
                icecastOutput = out
                metadataDeduplicator.reset()
                val scheme = if (config.useSsl) "https" else "http"
                val endpoint = "$scheme://$safeHost:${config.port}$safeMount"
                _icecastState.value = ConnectionState.Live(endpoint, SystemClock.elapsedRealtime())
                _streamLog.value = "Flux Icecast EN DIRECT (${_activeCodecLabel.value}) → $endpoint"
                ensurePumpRunning()

                // Send initial track metadata immediately after stream mount is ready
                if (sendInitialMetadata) {
                    metadataJob?.cancel()
                    metadataJob = launch {
                        delay(450L)
                        if (myGen == icecastGen.get()) {
                            pushIcecastMetadata(config, currentFormattedMetadata)
                        }
                    }
                }
            }.onFailure { err ->
                runCatching { openedSocket?.close() }
                if (myGen != icecastGen.get()) return@onFailure
                if (openedSocket == null || icecastSocket === openedSocket) {
                    icecastSocket = null
                    icecastOutput = null
                }
                val msg = err.localizedMessage ?: "Échec de connexion Icecast"
                _icecastState.value = ConnectionState.Error(msg)
                _streamLog.value = "Erreur Icecast : $msg"
                stopPumpIfIdle()
            }
        }
    }

    fun stopIcecast() {
        icecastGen.incrementAndGet()
        metadataJob?.cancel()
        metadataJob = null
        icecastJob?.cancel()
        icecastJob = null
        runCatching { icecastOutput?.close() }
        runCatching { icecastSocket?.close() }
        icecastOutput = null
        icecastSocket = null
        metadataDeduplicator.reset()
        if (_icecastState.value !is ConnectionState.Error) {
            _icecastState.value = ConnectionState.Disconnected
        }
        stopPumpIfIdle()
    }

    fun startLocalServer(config: LocalServerConfig) {
        stopLocalServer()
        localServerConfig = config
        currentStationName = config.stationName.ifBlank { "OnAir Local" }
        _localServerState.value = ConnectionState.Connecting
        val ip = refreshLocalIp() ?: "127.0.0.1"
        _streamLog.value = "Démarrage serveur Wi-Fi sur $ip:${config.port}..."

        val myGen = serverGen.incrementAndGet()
        serverJob = scope.launch {
            var openedServer: ServerSocket? = null
            runCatching {
                ensureEncoderStarted(icecastConfig?.bitrateKbps ?: activeBitrateKbps)
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), config.port), 16)
                openedServer = ss
                if (myGen != serverGen.get()) {
                    runCatching { ss.close() }
                    return@runCatching
                }
                serverSocket = ss
                val url = "http://$ip:${config.port}"

                // Start the accept loop immediately and warm the server with a self-probe so
                // external LAN clients can connect right away without opening the link on the phone.
                val acceptJob = launch(Dispatchers.IO) {
                    while (isActive && myGen == serverGen.get() && !ss.isClosed) {
                        val client = runCatching { ss.accept() }.getOrNull() ?: continue
                        launch(Dispatchers.IO) { handleLocalClient(client) }
                    }
                }

                runCatching {
                    Socket().use { probe ->
                        probe.soTimeout = 1000
                        probe.connect(InetSocketAddress("127.0.0.1", config.port), 1000)
                        val req = "GET /status HTTP/1.1\r\nHost: 127.0.0.1:${config.port}\r\nConnection: close\r\n\r\n"
                        probe.getOutputStream().write(req.toByteArray(Charsets.UTF_8))
                        probe.getOutputStream().flush()
                        probe.getInputStream().read()
                    }
                }

                if (myGen != serverGen.get()) {
                    acceptJob.cancel()
                    runCatching { ss.close() }
                    return@runCatching
                }

                _localServerState.value = ConnectionState.Live(url, SystemClock.elapsedRealtime())
                _streamLog.value = "Serveur Wi-Fi EN DIRECT (${_activeCodecLabel.value}) → $url"
                ensurePumpRunning()
                acceptJob.join()
            }.onFailure { err ->
                runCatching { openedServer?.close() }
                if (myGen != serverGen.get()) return@onFailure
                val msg = err.localizedMessage ?: "Impossible d'ouvrir le port ${config.port}"
                _localServerState.value = ConnectionState.Error(msg)
                _streamLog.value = "Erreur serveur Wi-Fi : $msg"
            }
        }
    }

    fun stopLocalServer() {
        serverGen.incrementAndGet()
        serverJob?.cancel()
        serverJob = null
        activeClients.forEach { it.close() }
        activeClients.clear()
        _listenersCount.value = 0
        runCatching { serverSocket?.close() }
        serverSocket = null
        _localServerState.value = ConnectionState.Disconnected
        stopPumpIfIdle()
    }

    fun stopAll() {
        stopIcecast()
        stopLocalServer()
        pumpJob?.cancel()
        pumpJob = null
        releaseEncoder()
    }

    private fun ensureEncoderStarted(bitrateKbps: Int): Boolean {
        val targetKbps = bitrateKbps.coerceIn(32, 320)
        synchronized(encoderLock) {
            val existing = aacEncoder
            if (existing != null && existing.isStarted && existing.targetBitrateKbps == targetKbps) {
                return true
            }
            existing?.release()
            val candidate = AacAdtsEncoder(
                sampleRate = SAMPLE_RATE,
                channelCount = 1,
                bitrateKbps = targetKbps
            )
            return if (candidate.start()) {
                aacEncoder = candidate
                useAacOutput = true
                activeBitrateKbps = targetKbps
                activeContentType = AacAdtsEncoder.CONTENT_TYPE_AAC
                _activeCodecLabel.value = "AAC $targetKbps kbps"
                true
            } else {
                aacEncoder = null
                useAacOutput = false
                activeContentType = AacAdtsEncoder.CONTENT_TYPE_WAV
                _activeCodecLabel.value = "WAV PCM 705 kbps (fallback)"
                false
            }
        }
    }

    private fun releaseEncoder() {
        synchronized(encoderLock) {
            aacEncoder?.release()
            aacEncoder = null
        }
    }

    private fun ensurePumpRunning() {
        if (pumpJob?.isActive == true) return
        pumpJob = scope.launch {
            val mixedBytes = ByteArray(FRAME_SAMPLES * 2)
            var nextTickMs = SystemClock.elapsedRealtime()
            while (isActive &&
                (_icecastState.value is ConnectionState.Live || _localServerState.value is ConnectionState.Live)
            ) {
                var byteIdx = 0
                for (i in 0 until FRAME_SAMPLES) {
                    val m = popMicSample().toInt()
                    val mu = popMusicSample().toInt()
                    val j = popJingleSample().toInt()
                    val mixed = (m + mu + j).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    mixedBytes[byteIdx++] = (mixed and 0xFF).toByte()
                    mixedBytes[byteIdx++] = ((mixed shr 8) and 0xFF).toByte()
                }

                // Encode once and share the exact same byte stream between Icecast and local clients
                val encodedChunk = if (useAacOutput) {
                    synchronized(encoderLock) {
                        val enc = aacEncoder
                        if (enc != null && enc.isStarted) enc.encodePcm(mixedBytes, mixedBytes.size) else ByteArray(0)
                    }
                } else {
                    mixedBytes
                }

                if (encodedChunk.isNotEmpty()) {
                    // Write frame to Icecast
                    val icOut = icecastOutput
                    val activeIceGen = icecastGen.get()
                    if (icOut != null && _icecastState.value is ConnectionState.Live) {
                        runCatching {
                            icOut.write(encodedChunk)
                            icOut.flush()
                            _bytesSent.value += encodedChunk.size
                        }.onFailure {
                            if (activeIceGen == icecastGen.get()) {
                                _icecastState.value = ConnectionState.Error("Connexion Icecast interrompue")
                                _streamLog.value = "Connexion Icecast perdue"
                                stopIcecast()
                            }
                        }
                    }

                    // Non-blocking enqueue to each local listener's bounded queue so slow clients never block others or Icecast
                    if (activeClients.isNotEmpty()) {
                        val stale = mutableListOf<LocalStreamClient>()
                        for (client in activeClients) {
                            if (client.closed.get()) {
                                stale.add(client)
                                continue
                            }
                            if (client.queue.offer(encodedChunk)) {
                                client.droppedFrames.set(0)
                            } else {
                                if (client.droppedFrames.incrementAndGet() >= MAX_CONSECUTIVE_DROPS) {
                                    stale.add(client)
                                }
                            }
                        }
                        if (stale.isNotEmpty()) {
                            stale.forEach { it.close() }
                            activeClients.removeAll(stale.toSet())
                            _listenersCount.value = activeClients.size
                        }
                    }
                }

                nextTickMs += FRAME_MS
                val sleepMs = nextTickMs - SystemClock.elapsedRealtime()
                if (sleepMs > 0L) {
                    delay(sleepMs)
                } else {
                    nextTickMs = SystemClock.elapsedRealtime()
                }
            }
        }
    }

    private fun startClientWriter(client: LocalStreamClient) {
        client.writerJob = scope.launch {
            try {
                while (isActive && !client.closed.get()) {
                    val chunk = client.queue.poll(500L, TimeUnit.MILLISECONDS) ?: continue
                    writeAudioToLocalClient(client, chunk, currentFormattedMetadata)
                    client.out.flush()
                    _bytesSent.value += chunk.size
                }
            } catch (_: Exception) {
                // Client disconnected or write failed
            } finally {
                client.close()
                if (activeClients.remove(client)) {
                    _listenersCount.value = activeClients.size
                }
            }
        }
    }

    private fun writeAudioToLocalClient(
        client: LocalStreamClient,
        audio: ByteArray,
        metaSnapshot: String
    ) {
        val interval = client.icyMetaInt
        if (interval <= 0) {
            client.out.write(audio)
            return
        }
        var offset = 0
        while (offset < audio.size) {
            val remainingUntilMeta = interval - client.bytesSinceMeta
            val toWrite = minOf(audio.size - offset, remainingUntilMeta)
            client.out.write(audio, offset, toWrite)
            offset += toWrite
            client.bytesSinceMeta += toWrite
            if (client.bytesSinceMeta >= interval) {
                if (metaSnapshot != client.lastSentMetadata) {
                    val block = buildIcyMetadataBlock(metaSnapshot)
                    client.out.write(block)
                    client.lastSentMetadata = metaSnapshot
                } else {
                    client.out.write(0)
                }
                client.bytesSinceMeta = 0
            }
        }
    }

    private fun buildIcyMetadataBlock(streamTitle: String): ByteArray {
        val sanitized = HttpSecurityUtils.sanitizeIcyTitle(streamTitle)
        val raw = "StreamTitle='$sanitized';".toByteArray(Charsets.UTF_8)
        val paddedUnits = ((raw.size + 15) / 16).coerceIn(1, 255)
        val maxLen = paddedUnits * 16
        val block = ByteArray(1 + maxLen)
        block[0] = paddedUnits.toByte()
        val copyLen = minOf(raw.size, maxLen)
        System.arraycopy(raw, 0, block, 1, copyLen)
        return block
    }

    private fun stopPumpIfIdle() {
        if (_icecastState.value !is ConnectionState.Live && _localServerState.value !is ConnectionState.Live) {
            pumpJob?.cancel()
            pumpJob = null
            releaseEncoder()
        }
    }

    private fun popMicSample(): Short = synchronized(micLock) {
        if (micAvailable <= 0) return 0
        val v = micBuffer[micRead]
        micRead = (micRead + 1) % RING_CAPACITY
        micAvailable--
        return v
    }

    private fun popMusicSample(): Short = synchronized(musicLock) {
        if (musicAvailable <= 0) return 0
        val v = musicBuffer[musicRead]
        musicRead = (musicRead + 1) % RING_CAPACITY
        musicAvailable--
        return v
    }

    private fun popJingleSample(): Short = synchronized(jingleLock) {
        if (jingleAvailable <= 0) return 0
        val v = jingleBuffer[jingleRead]
        jingleRead = (jingleRead + 1) % RING_CAPACITY
        jingleAvailable--
        return v
    }

    private fun isLocalNetworkAddress(addr: InetAddress?): Boolean {
        if (addr == null) return false
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress) return true
        val bytes = addr.address ?: return false
        // Handle IPv4-mapped IPv6 addresses (::ffff:a.b.c.d)
        if (bytes.size == 16 &&
            bytes.copyOfRange(0, 10).all { it == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
        ) {
            val mapped = runCatching { InetAddress.getByAddress(bytes.copyOfRange(12, 16)) }.getOrNull()
            return mapped != null && (mapped.isLoopbackAddress || mapped.isSiteLocalAddress || mapped.isLinkLocalAddress)
        }
        // Handle IPv6 Unique Local Addresses (fc00::/7)
        if (bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC) {
            return true
        }
        return false
    }

    private fun readBoundedHttpHeaders(input: InputStream): List<String>? {
        val lines = mutableListOf<String>()
        var totalBytes = 0
        val lineBuf = StringBuilder()

        while (lines.size < MAX_HEADER_LINES) {
            lineBuf.setLength(0)
            var prevCr = false
            while (true) {
                val b = input.read()
                if (b < 0) return if (lines.isEmpty()) null else lines
                totalBytes++
                if (totalBytes > MAX_TOTAL_HEADER_BYTES || lineBuf.length >= MAX_HEADER_LINE_LENGTH) {
                    return null
                }
                if (b == '\n'.code) break
                if (b == '\r'.code) {
                    prevCr = true
                    continue
                }
                if (prevCr) {
                    lineBuf.append('\r')
                    prevCr = false
                }
                lineBuf.append(b.toChar())
            }
            val line = lineBuf.toString()
            if (line.isEmpty()) break
            lines.add(line)
        }
        return if (lines.isEmpty()) null else lines
    }

    private fun extractQueryParam(rawTarget: String, key: String): String? {
        val query = rawTarget.substringAfter('?', "")
        if (query.isBlank()) return null
        for (pair in query.split('&')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val k = pair.substring(0, eqIdx)
            if (k == key) {
                return runCatching { URLDecoder.decode(pair.substring(eqIdx + 1), "UTF-8") }.getOrNull()
            }
        }
        return null
    }

    private fun sendHttpResponse(
        out: OutputStream,
        status: String,
        contentType: String,
        body: ByteArray,
        includeBody: Boolean = true,
        extraHeaders: List<Pair<String, String>> = emptyList()
    ) {
        val resp = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            extraHeaders.forEach { (k, v) ->
                append("$k: $v\r\n")
            }
            append("Connection: close\r\n")
            append("\r\n")
        }
        runCatching {
            out.write(resp.toByteArray(Charsets.UTF_8))
            if (includeBody && body.isNotEmpty()) {
                out.write(body)
            }
            out.flush()
        }
    }

    private fun sendSimpleHttpError(
        out: OutputStream,
        status: String,
        message: String,
        extraHeaders: List<Pair<String, String>> = emptyList()
    ) {
        sendHttpResponse(
            out = out,
            status = status,
            contentType = "text/plain; charset=utf-8",
            body = message.toByteArray(Charsets.UTF_8),
            includeBody = true,
            extraHeaders = extraHeaders
        )
    }

    private fun closeGracefully(socket: Socket, out: OutputStream?) {
        runCatching { out?.flush() }
        runCatching { socket.shutdownOutput() }
        runCatching { socket.close() }
    }

    private fun drainUnreadBodyQuietly(
        input: InputStream,
        contentLength: Long,
        isChunked: Boolean
    ) {
        if (isChunked) {
            runCatching { readBoundedChunkedBody(input, PrompterTextParser.MAX_TEXT_BYTES) }
            return
        }
        if (contentLength <= 0L) return
        val toSkip = minOf(contentLength, PrompterTextParser.MAX_TEXT_BYTES.toLong())
        val buf = ByteArray(1024)
        var remaining = toSkip
        runCatching {
            while (remaining > 0L) {
                val read = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun readBoundedFixedBody(input: InputStream, length: Int): ByteArray {
        val rawBody = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(rawBody, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == rawBody.size) rawBody else rawBody.copyOf(offset)
    }

    /**
     * Reads a Transfer-Encoding: chunked request body up to [maxBytes].
     * Returns null if malformed or exceeding [maxBytes].
     */
    private fun readBoundedChunkedBody(input: InputStream, maxBytes: Int): ByteArray? {
        val result = java.io.ByteArrayOutputStream()
        val lineBuf = StringBuilder()
        var total = 0
        while (true) {
            lineBuf.setLength(0)
            while (true) {
                val b = input.read()
                if (b < 0) return null
                if (b == '\n'.code) break
                if (b != '\r'.code) {
                    if (lineBuf.length > 64) return null
                    lineBuf.append(b.toChar())
                }
            }
            val sizeToken = lineBuf.toString().substringBefore(';').trim()
            val chunkSize = sizeToken.toIntOrNull(16) ?: return null
            if (chunkSize < 0) return null
            if (chunkSize == 0) {
                // Consume trailing headers until blank line
                while (true) {
                    lineBuf.setLength(0)
                    while (true) {
                        val b = input.read()
                        if (b < 0) break
                        if (b == '\n'.code) break
                        if (b != '\r'.code && lineBuf.length < 512) lineBuf.append(b.toChar())
                    }
                    if (lineBuf.isEmpty()) break
                }
                return result.toByteArray()
            }
            if (total + chunkSize > maxBytes) return null
            val chunk = readBoundedFixedBody(input, chunkSize)
            if (chunk.size != chunkSize) return null
            result.write(chunk)
            total += chunkSize
            // Consume CRLF after chunk data
            val cr = input.read()
            if (cr == '\r'.code) {
                input.read() // LF
            } else if (cr != '\n'.code && cr < 0) {
                return null
            }
        }
    }

    private fun buildPrompterHtml(path: String, isSecured: Boolean, prefilledKey: String = ""): ByteArray {
        val textSnapshot = synchronized(prompterTextLock) { currentPrompterText }
        val safeStation = HttpSecurityUtils.escapeHtml(currentStationName)
        val safeText = HttpSecurityUtils.escapeHtml(textSnapshot)
        val jsPath = JSONObject.quote(path)
        val jsPrefilledKey = JSONObject.quote(prefilledKey)
        val lockButtonHtml = if (isSecured) {
            """<button type="button" class="lock-btn" id="lockBtn" title="Verrouiller">Verrouiller</button>"""
        } else ""
        return """
            <!DOCTYPE html>
            <html lang="fr">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>$safeStation — Prompteur</title>
              <style>
                :root { color-scheme: dark; }
                body { margin:0; font-family: system-ui, -apple-system, sans-serif; background:#0E100C; color:#F3F4EE; min-height:100vh; display:flex; flex-direction:column; }
                header { background:#141711; border-bottom:1px solid #33392D; padding:12px 16px; display:flex; align-items:center; justify-content:space-between; gap:12px; flex-wrap:wrap; }
                .brand { display:flex; align-items:center; gap:10px; }
                .badge { background:#282C1B; color:#8C935D; border:1px solid rgba(140,147,93,0.45); padding:4px 10px; border-radius:99px; font-size:11px; font-weight:700; letter-spacing:0.6px; }
                .right { display:flex; align-items:center; gap:10px; }
                .meta { color:#A7AD9C; font-size:12px; }
                .lock-btn { background:transparent; color:#A7AD9C; border:1px solid #33392D; border-radius:8px; padding:6px 10px; font-size:12px; cursor:pointer; }
                .lock-btn:hover { border-color:#8C935D; color:#F3F4EE; }
                main { flex:1; max-width:920px; width:100%; margin:0 auto; padding:24px 18px 156px; box-sizing:border-box; }
                .screen { background:#1B1F17; border:1px solid #33392D; border-radius:20px; padding:28px 24px; min-height:220px; font-size:clamp(22px, 4vw, 38px); line-height:1.48; white-space:pre-wrap; word-wrap:break-word; }
                .empty { color:#767D6A; font-style:italic; font-size:18px; }
                .composer-wrap { position:fixed; bottom:0; left:0; right:0; background:#141711; border-top:1px solid #33392D; padding:10px 16px 12px; }
                .composer { display:flex; gap:10px; align-items:flex-end; max-width:920px; margin:0 auto; }
                .hint { max-width:920px; margin:6px auto 0; color:#767D6A; font-size:11px; }
                textarea { flex:1; min-height:44px; max-height:120px; resize:vertical; background:#0E100C; color:#F3F4EE; border:1px solid #33392D; border-radius:12px; padding:10px 12px; font-family:inherit; font-size:14px; }
                textarea:focus { outline:none; border-color:#8C935D; }
                button.send { background:#8C935D; color:#0E100C; border:none; border-radius:12px; padding:12px 18px; font-weight:700; font-size:14px; cursor:pointer; min-height:44px; }
                button.send:hover { background:#B5BC85; }
              </style>
            </head>
            <body>
              <header>
                <div class="brand">
                  <span class="badge">${if (isSecured) "PROMPTEUR SÉCURISÉ" else "PROMPTEUR"}</span>
                  <strong>$safeStation</strong>
                </div>
                <div class="right">
                  <div class="meta" id="status">Synchro en cours…</div>
                  $lockButtonHtml
                </div>
              </header>
              <main>
                <div class="screen" id="text">$safeText</div>
              </main>
              <div class="composer-wrap">
                <form class="composer" id="form">
                  <textarea id="input" placeholder="Écrivez un message pour le prompteur…"></textarea>
                  <button class="send" type="submit">Envoyer</button>
                </form>
                <div class="hint">Entrée : envoyer · Maj+Entrée : saut de ligne</div>
              </div>
              <script>
                const qs = window.location.search || '';
                const apiPath = $jsPath;
                const params = new URLSearchParams(qs);
                const keyStorage = 'onair_prompter_key';
                let authKey = $jsPrefilledKey || params.get('key') || params.get('token') || sessionStorage.getItem(keyStorage) || '';
                if (authKey) sessionStorage.setItem(keyStorage, authKey);

                const apiUrl = apiPath + (qs ? qs + '&format=json' : '?format=json');
                const postUrl = apiPath + qs;
                const textEl = document.getElementById('text');
                const statusEl = document.getElementById('status');
                const formEl = document.getElementById('form');
                const inputEl = document.getElementById('input');
                const lockBtn = document.getElementById('lockBtn');
                let lastUpdated = -1;

                function authHeaders(extra) {
                  const h = Object.assign({}, extra || {});
                  if (authKey) h['X-Prompter-Key'] = authKey;
                  return h;
                }

                if (lockBtn) {
                  lockBtn.addEventListener('click', () => {
                    sessionStorage.removeItem(keyStorage);
                    window.location.href = apiPath;
                  });
                }

                function renderText(t) {
                  if (!t || !t.trim()) {
                    textEl.classList.add('empty');
                    textEl.textContent = 'En attente de texte…';
                  } else {
                    textEl.classList.remove('empty');
                    textEl.textContent = t;
                  }
                }
                renderText(textEl.textContent);

                async function poll() {
                  try {
                    const r = await fetch(apiUrl, { cache: 'no-store', headers: authHeaders() });
                    if (r.status === 401) {
                      sessionStorage.removeItem(keyStorage);
                      window.location.reload();
                      return;
                    }
                    if (r.status === 429) {
                      const retry = r.headers.get('Retry-After') || 'quelques';
                      statusEl.textContent = 'Bloqué temporairement (' + retry + ' s)';
                      return;
                    }
                    if (!r.ok) { statusEl.textContent = 'Erreur HTTP ' + r.status; return; }
                    const j = await r.json();
                    if (j.updatedAt !== lastUpdated) {
                      lastUpdated = j.updatedAt;
                      renderText(j.text || '');
                    }
                    const d = new Date();
                    statusEl.textContent = 'En ligne · ' + d.toLocaleTimeString();
                  } catch (e) {
                    statusEl.textContent = 'Hors ligne…';
                  }
                }
                poll();
                setInterval(poll, 1500);

                async function sendCurrentText() {
                  const val = inputEl.value;
                  if (!val || !val.trim()) return;
                  try {
                    const r = await fetch(postUrl, {
                      method: 'POST',
                      headers: authHeaders({ 'Content-Type': 'application/json' }),
                      body: JSON.stringify({ text: val })
                    });
                    if (r.status === 401) {
                      sessionStorage.removeItem(keyStorage);
                      window.location.reload();
                      return;
                    }
                    if (r.status === 429) {
                      const retry = r.headers.get('Retry-After') || 'quelques';
                      statusEl.textContent = 'Trop de tentatives. Réessayez dans ' + retry + ' s.';
                      return;
                    }
                    if (r.ok) {
                      inputEl.value = '';
                      lastUpdated = -1;
                      poll();
                    } else {
                      statusEl.textContent = 'Envoi refusé (' + r.status + ')';
                    }
                  } catch (err) {
                    statusEl.textContent = 'Erreur d\'envoi';
                  }
                }

                inputEl.addEventListener('keydown', (e) => {
                  if (e.key === 'Enter' && !e.shiftKey) {
                    e.preventDefault();
                    sendCurrentText();
                  }
                });

                formEl.addEventListener('submit', (e) => {
                  e.preventDefault();
                  sendCurrentText();
                });
              </script>
            </body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
    }

    private fun buildPrompterAuthHtml(path: String): ByteArray {
        val safeStation = HttpSecurityUtils.escapeHtml(currentStationName)
        val jsPath = JSONObject.quote(path)
        return """
            <!DOCTYPE html>
            <html lang="fr">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>$safeStation — Accès prompteur</title>
              <style>
                :root { color-scheme: dark; }
                body { margin:0; font-family: system-ui, -apple-system, sans-serif; background:#0E100C; color:#F3F4EE; min-height:100vh; display:flex; align-items:center; justify-content:center; padding:16px; box-sizing:border-box; }
                .card { background:#1B1F17; border:1px solid #33392D; border-radius:22px; padding:28px 24px; width:100%; max-width:380px; }
                .badge { display:inline-block; background:#282C1B; color:#8C935D; border:1px solid rgba(140,147,93,0.45); padding:4px 10px; border-radius:99px; font-size:11px; font-weight:700; letter-spacing:0.6px; }
                h1 { font-size:20px; margin:14px 0 6px; }
                p { color:#A7AD9C; font-size:13px; margin:0 0 18px; line-height:1.45; }
                input { width:100%; box-sizing:border-box; background:#0E100C; color:#F3F4EE; border:1px solid #33392D; border-radius:12px; padding:12px 14px; font-size:15px; margin-bottom:12px; }
                input:focus { outline:none; border-color:#8C935D; }
                button { width:100%; background:#8C935D; color:#0E100C; border:none; border-radius:12px; padding:12px; font-weight:700; font-size:14px; cursor:pointer; min-height:46px; }
                .err { color:#EF7A76; font-size:12px; margin-top:10px; min-height:16px; }
              </style>
            </head>
            <body>
              <div class="card">
                <span class="badge">PROMPTEUR SÉCURISÉ</span>
                <h1>$safeStation</h1>
                <p>Entrez le code ou jeton d'accès pour lire et envoyer des messages sur le prompteur.</p>
                <form id="authForm">
                  <input type="password" id="code" placeholder="Code / jeton d'accès" autocomplete="current-password" required />
                  <button type="submit">Déverrouiller</button>
                  <div class="err" id="err"></div>
                </form>
              </div>
              <script>
                const path = $jsPath;
                const errEl = document.getElementById('err');
                const codeEl = document.getElementById('code');
                const saved = sessionStorage.getItem('onair_prompter_key');
                if (saved) {
                  fetch(path + '?format=json', { headers: { 'X-Prompter-Key': saved } })
                    .then(r => { if (r.ok) window.location.replace(path + '?key=' + encodeURIComponent(saved)); else sessionStorage.removeItem('onair_prompter_key'); })
                    .catch(() => {});
                }
                document.getElementById('authForm').addEventListener('submit', async (e) => {
                  e.preventDefault();
                  errEl.textContent = '';
                  const key = codeEl.value.trim();
                  if (!key) return;
                  try {
                    const r = await fetch(path + '?format=json', {
                      headers: { 'X-Prompter-Key': key },
                      cache: 'no-store'
                    });
                    if (r.ok) {
                      sessionStorage.setItem('onair_prompter_key', key);
                      window.location.replace(path + '?key=' + encodeURIComponent(key));
                    } else if (r.status === 429) {
                      const retry = r.headers.get('Retry-After') || 'quelques';
                      errEl.textContent = 'Trop de tentatives. Réessayez dans ' + retry + ' s.';
                    } else {
                      errEl.textContent = 'Code d\'accès incorrect.';
                    }
                  } catch (ex) {
                    errEl.textContent = 'Serveur injoignable.';
                  }
                });
              </script>
            </body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
    }

    private suspend fun handleLocalClient(socket: Socket) {
        var out: OutputStream? = null
        var streamingHandoff = false
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = HEADER_READ_TIMEOUT_MS
            val cfg = localServerConfig
            val input = socket.getInputStream()
            out = socket.getOutputStream()
            val clientIp = socket.inetAddress?.hostAddress ?: "unknown"

            if (cfg.localNetworkOnly && !isLocalNetworkAddress(socket.inetAddress)) {
                sendSimpleHttpError(out, "403 Forbidden", "Accès réservé au réseau local.")
                return
            }

            val headerLines = readBoundedHttpHeaders(input)
            if (headerLines == null) {
                sendSimpleHttpError(out, "400 Bad Request", "Requête invalide ou en-têtes trop volumineux.")
                return
            }

            val requestLine = headerLines.first()
            var wantsIcyMetadata = false
            var bearerToken: String? = null
            var prompterKeyHeader: String? = null
            var contentLength = -1L
            var contentTypeHeader: String? = null
            var acceptHeader = ""
            var isChunked = false
            var expectContinue = false

            for (i in 1 until headerLines.size) {
                val line = headerLines[i]
                when {
                    line.startsWith("Icy-MetaData:", ignoreCase = true) && line.contains("1") -> {
                        wantsIcyMetadata = true
                    }
                    line.startsWith("Authorization:", ignoreCase = true) -> {
                        val value = line.substringAfter(':', "").trim()
                        if (value.startsWith("Bearer ", ignoreCase = true)) {
                            bearerToken = value.substring(7).trim()
                        }
                    }
                    line.startsWith("X-Prompter-Key:", ignoreCase = true) -> {
                        prompterKeyHeader = line.substringAfter(':', "").trim()
                    }
                    line.startsWith("Content-Length:", ignoreCase = true) -> {
                        contentLength = line.substringAfter(':', "").trim().toLongOrNull() ?: -1L
                    }
                    line.startsWith("Content-Type:", ignoreCase = true) -> {
                        contentTypeHeader = line.substringAfter(':', "").trim()
                    }
                    line.startsWith("Accept:", ignoreCase = true) -> {
                        acceptHeader = line.substringAfter(':', "").trim()
                    }
                    line.startsWith("Transfer-Encoding:", ignoreCase = true) -> {
                        isChunked = line.substringAfter(':', "").contains("chunked", ignoreCase = true)
                    }
                    line.startsWith("Expect:", ignoreCase = true) -> {
                        expectContinue = line.substringAfter(':', "").contains("100-continue", ignoreCase = true)
                    }
                }
            }

            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty().uppercase()
            val rawTarget = parts.getOrNull(1).orEmpty()
            val rawPath = rawTarget.substringBefore('?')
            val path = if (rawPath.length > 1) rawPath.trimEnd('/') else rawPath.ifEmpty { "/" }

            if (path == "/favicon.ico") {
                sendHttpResponse(out, "204 No Content", "image/x-icon", ByteArray(0), includeBody = false)
                return
            }

            if (cfg.requireAuth && cfg.authToken.isNotBlank()) {
                val lockedSeconds = localServerAuthLimiter.retryAfterSeconds(clientIp)
                if (lockedSeconds > 0L) {
                    drainUnreadBodyQuietly(input, contentLength, isChunked)
                    sendSimpleHttpError(
                        out = out,
                        status = "429 Too Many Requests",
                        message = "Trop de tentatives. Réessayez dans $lockedSeconds s.",
                        extraHeaders = listOf("Retry-After" to lockedSeconds.toString())
                    )
                    return
                }
                val queryToken = extractQueryParam(rawTarget, "token").orEmpty()
                val provided = if (queryToken.isNotBlank()) queryToken else bearerToken.orEmpty()
                if (!HttpSecurityUtils.constantTimeEquals(provided, cfg.authToken)) {
                    drainUnreadBodyQuietly(input, contentLength, isChunked)
                    val newLockSeconds = localServerAuthLimiter.recordFailure(clientIp)
                    if (newLockSeconds > 0L) {
                        sendSimpleHttpError(
                            out = out,
                            status = "429 Too Many Requests",
                            message = "Trop de tentatives. Réessayez dans $newLockSeconds s.",
                            extraHeaders = listOf("Retry-After" to newLockSeconds.toString())
                        )
                    } else {
                        delay(localServerAuthLimiter.suggestedDelayMs(clientIp))
                        sendSimpleHttpError(out, "401 Unauthorized", "Jeton d'accès requis (?token=...).")
                    }
                    return
                }
                localServerAuthLimiter.recordSuccess(clientIp)
            }

            when (path) {
                "/stream" -> {
                    if (method != "GET" && method != "HEAD") {
                        drainUnreadBodyQuietly(input, contentLength, isChunked)
                        sendSimpleHttpError(
                            out,
                            "405 Method Not Allowed",
                            "Méthode non supportée. Utilisez GET ou HEAD.",
                            extraHeaders = listOf("Allow" to "GET, HEAD")
                        )
                        return
                    }
                    if (activeClients.size >= cfg.maxClients.coerceIn(1, 32)) {
                        sendSimpleHttpError(out, "503 Service Unavailable", "Limite maximale de clients atteinte.")
                        return
                    }
                    val safeName = HttpSecurityUtils.sanitizeHttpHeaderValue(currentStationName, 128)
                    val safeMeta = HttpSecurityUtils.sanitizeHttpHeaderValue(currentFormattedMetadata, 256)
                    val metaInt = if (wantsIcyMetadata) ICY_META_INTERVAL else 0
                    val contentType = activeContentType
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: $contentType\r\n")
                        append("Cache-Control: no-cache, no-store, must-revalidate\r\n")
                        append("Pragma: no-cache\r\n")
                        append("Accept-Ranges: none\r\n")
                        append("Connection: close\r\n")
                        append("icy-name: $safeName\r\n")
                        append("icy-description: $safeMeta\r\n")
                        if (metaInt > 0) {
                            append("icy-metaint: $metaInt\r\n")
                        }
                        append("\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.UTF_8))
                    out.flush()
                    if (method == "HEAD") return

                    // Disable read timeout once streaming starts; write timeout/drops handled via bounded queue
                    socket.soTimeout = 0
                    val client = LocalStreamClient(
                        socket = socket,
                        out = out,
                        icyMetaInt = metaInt,
                        queueCapacity = CLIENT_QUEUE_CAPACITY
                    )
                    if (!useAacOutput) {
                        val wavHeader = createStreamingWavHeader(SAMPLE_RATE, 1, 16)
                        client.queue.offer(wavHeader)
                    }
                    activeClients.add(client)
                    _listenersCount.value = activeClients.size
                    streamingHandoff = true
                    startClientWriter(client)
                    ensurePumpRunning()
                }

                "/status" -> {
                    if (method != "GET" && method != "HEAD") {
                        drainUnreadBodyQuietly(input, contentLength, isChunked)
                        sendSimpleHttpError(
                            out,
                            "405 Method Not Allowed",
                            "Méthode non supportée. Utilisez GET ou HEAD.",
                            extraHeaders = listOf("Allow" to "GET, HEAD")
                        )
                        return
                    }
                    val body = JSONObject()
                        .put("station", currentStationName)
                        .put("formatted", currentFormattedMetadata)
                        .put("title", currentTitle)
                        .put("artist", currentArtist)
                        .put("micLive", currentMicLive)
                        .put("listeners", activeClients.size)
                        .put("maxClients", cfg.maxClients)
                        .put("codec", _activeCodecLabel.value)
                        .put("metadataStatus", _metadataStatus.value.status)
                        .put("version", BuildConfig.VERSION_NAME)
                        .toString()
                        .toByteArray(Charsets.UTF_8)
                    sendHttpResponse(
                        out = out,
                        status = "200 OK",
                        contentType = "application/json; charset=utf-8",
                        body = body,
                        includeBody = method == "GET"
                    )
                }

                "/prompter", "/promter" -> {
                    if (!prompterEnabled) {
                        drainUnreadBodyQuietly(input, contentLength, isChunked)
                        sendSimpleHttpError(out, "404 Not Found", "Prompteur désactivé.")
                        return
                    }

                    val formatParam = extractQueryParam(rawTarget, "format").orEmpty().lowercase()
                    val wantsJson = formatParam == "json" ||
                        acceptHeader.contains("application/json", ignoreCase = true) ||
                        (acceptHeader.contains("text/plain", ignoreCase = true) && !acceptHeader.contains("text/html", ignoreCase = true))

                    val isPrompterSecured = prompterRequireAuth && prompterAuthToken.isNotBlank()
                    val providedPrompterKey = prompterKeyHeader
                        ?.takeIf { it.isNotBlank() }
                        ?: extractQueryParam(rawTarget, "key")?.takeIf { it.isNotBlank() }
                        ?: extractQueryParam(rawTarget, "token")?.takeIf { it.isNotBlank() }
                        ?: bearerToken.orEmpty()

                    if (isPrompterSecured) {
                        val lockedSeconds = prompterAuthLimiter.retryAfterSeconds(clientIp)
                        if (lockedSeconds > 0L) {
                            drainUnreadBodyQuietly(input, contentLength, isChunked)
                            sendSimpleHttpError(
                                out = out,
                                status = "429 Too Many Requests",
                                message = "Trop de tentatives. Réessayez dans $lockedSeconds s.",
                                extraHeaders = listOf("Retry-After" to lockedSeconds.toString())
                            )
                            return
                        }
                        if (!HttpSecurityUtils.constantTimeEquals(providedPrompterKey, prompterAuthToken)) {
                            drainUnreadBodyQuietly(input, contentLength, isChunked)
                            val isAuthAttempt = providedPrompterKey.isNotBlank() ||
                                wantsJson ||
                                (method != "GET" && method != "HEAD")
                            if (isAuthAttempt) {
                                val newLockSeconds = prompterAuthLimiter.recordFailure(clientIp)
                                if (newLockSeconds > 0L) {
                                    sendSimpleHttpError(
                                        out = out,
                                        status = "429 Too Many Requests",
                                        message = "Trop de tentatives. Réessayez dans $newLockSeconds s.",
                                        extraHeaders = listOf("Retry-After" to newLockSeconds.toString())
                                    )
                                    return
                                }
                                delay(prompterAuthLimiter.suggestedDelayMs(clientIp))
                            }
                            if ((method == "GET" || method == "HEAD") && !wantsJson) {
                                sendHttpResponse(
                                    out = out,
                                    status = "200 OK",
                                    contentType = "text/html; charset=utf-8",
                                    body = buildPrompterAuthHtml(path),
                                    includeBody = method == "GET"
                                )
                            } else {
                                sendSimpleHttpError(
                                    out = out,
                                    status = "401 Unauthorized",
                                    message = "Code d'accès prompteur requis (X-Prompter-Key, Bearer ou ?key=...).",
                                    extraHeaders = listOf("WWW-Authenticate" to "Bearer realm=\"OnAir Prompter\"")
                                )
                            }
                            return
                        }
                        prompterAuthLimiter.recordSuccess(clientIp)
                    }

                    when (method) {
                        "POST", "PUT" -> {
                            if (expectContinue) {
                                runCatching {
                                    out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.UTF_8))
                                    out.flush()
                                }
                            }

                            val rawBody: ByteArray = when {
                                isChunked -> {
                                    readBoundedChunkedBody(input, PrompterTextParser.MAX_TEXT_BYTES) ?: run {
                                        sendSimpleHttpError(out, "413 Payload Too Large", "Corps chunked invalide ou supérieur à 64 Ko.")
                                        return
                                    }
                                }
                                contentLength > PrompterTextParser.MAX_TEXT_BYTES -> {
                                    sendSimpleHttpError(out, "413 Payload Too Large", "Taille du texte prompteur invalide (max 64 Ko).")
                                    return
                                }
                                contentLength < 0L -> {
                                    sendSimpleHttpError(out, "411 Length Required", "En-tête Content-Length requis (ou Transfer-Encoding: chunked).")
                                    return
                                }
                                contentLength == 0L -> ByteArray(0)
                                else -> readBoundedFixedBody(input, contentLength.toInt())
                            }

                            val extracted = PrompterTextParser.extractText(
                                rawBody = rawBody.toString(Charsets.UTF_8),
                                contentType = contentTypeHeader
                            )
                            val updatedText: String
                            val updatedAt: Long
                            synchronized(prompterTextLock) {
                                updatedAt = System.currentTimeMillis()
                                currentPrompterUpdatedAtMs = updatedAt
                                if (extracted.isNotBlank()) {
                                    currentPrompterText = PrompterTextParser.appendBounded(
                                        existing = currentPrompterText,
                                        incoming = extracted,
                                        maxBytes = PrompterTextParser.MAX_ACCUMULATED_TEXT_BYTES
                                    )
                                }
                                updatedText = currentPrompterText
                            }
                            if (extracted.isNotBlank()) {
                                onPrompterTextReceived?.invoke(extracted)
                            }

                            val body = JSONObject()
                                .put("ok", true)
                                .put("text", updatedText)
                                .put("length", extracted.length)
                                .put("totalBytes", updatedText.toByteArray(Charsets.UTF_8).size)
                                .put("updatedAt", updatedAt)
                                .toString()
                                .toByteArray(Charsets.UTF_8)
                            sendHttpResponse(
                                out = out,
                                status = "200 OK",
                                contentType = "application/json; charset=utf-8",
                                body = body,
                                includeBody = true
                            )
                        }

                        "GET", "HEAD" -> {
                            if (wantsJson) {
                                val textSnapshot: String
                                val updatedSnapshot: Long
                                synchronized(prompterTextLock) {
                                    textSnapshot = currentPrompterText
                                    updatedSnapshot = currentPrompterUpdatedAtMs
                                }
                                val body = JSONObject()
                                    .put("text", textSnapshot)
                                    .put("updatedAt", updatedSnapshot)
                                    .toString()
                                    .toByteArray(Charsets.UTF_8)
                                sendHttpResponse(
                                    out = out,
                                    status = "200 OK",
                                    contentType = "application/json; charset=utf-8",
                                    body = body,
                                    includeBody = method == "GET"
                                )
                            } else {
                                val html = buildPrompterHtml(
                                    path = path,
                                    isSecured = isPrompterSecured,
                                    prefilledKey = if (isPrompterSecured) providedPrompterKey else ""
                                )
                                sendHttpResponse(
                                    out = out,
                                    status = "200 OK",
                                    contentType = "text/html; charset=utf-8",
                                    body = html,
                                    includeBody = method == "GET"
                                )
                            }
                        }

                        else -> {
                            drainUnreadBodyQuietly(input, contentLength, isChunked)
                            sendSimpleHttpError(
                                out,
                                "405 Method Not Allowed",
                                "Méthode non supportée. Utilisez GET, HEAD, POST ou PUT.",
                                extraHeaders = listOf("Allow" to "GET, HEAD, POST, PUT")
                            )
                        }
                    }
                }

                "/", "/index.html" -> {
                    if (method != "GET" && method != "HEAD") {
                        drainUnreadBodyQuietly(input, contentLength, isChunked)
                        sendSimpleHttpError(
                            out,
                            "405 Method Not Allowed",
                            "Méthode non supportée. Utilisez GET ou HEAD.",
                            extraHeaders = listOf("Allow" to "GET, HEAD")
                        )
                        return
                    }
                    val safeStation = HttpSecurityUtils.escapeHtml(currentStationName)
                    val safeMeta = HttpSecurityUtils.escapeHtml(currentFormattedMetadata)
                    val safeCodec = HttpSecurityUtils.escapeHtml(_activeCodecLabel.value)
                    val html = """
                        <!DOCTYPE html>
                        <html lang="fr">
                        <head>
                          <meta charset="utf-8" />
                          <meta name="viewport" content="width=device-width, initial-scale=1" />
                          <title>$safeStation — En direct</title>
                          <style>
                            body { margin:0; font-family: system-ui, -apple-system, sans-serif; background:#0E100C; color:#F3F4EE; display:flex; align-items:center; justify-content:center; min-height:100vh; padding:16px; box-sizing:border-box; }
                            .card { background:#1B1F17; border:1px solid #33392D; border-radius:24px; padding:28px 24px; width:100%; max-width:420px; text-align:center; }
                            .badge { display:inline-block; background:#282C1B; color:#B5BC85; padding:6px 14px; border-radius:99px; font-size:12px; font-weight:700; letter-spacing:0.6px; }
                            h1 { font-size:24px; margin:16px 0 6px; }
                            .meta { color:#8C935D; font-size:14px; margin:8px 0 18px; min-height:20px; }
                            .sub { color:#A7AD9C; font-size:12px; margin-top:14px; }
                            audio { width:100%; margin-top:6px; border-radius:12px; }
                            .btn { display:inline-block; margin-top:14px; padding:10px 18px; background:#8C935D; color:#0E100C; text-decoration:none; border-radius:12px; font-weight:600; font-size:14px; border:none; cursor:pointer; }
                          </style>
                        </head>
                        <body>
                          <div class="card">
                            <span class="badge" id="badge">● EN DIRECT — ONAIR</span>
                            <h1>$safeStation</h1>
                            <div class="meta" id="np">$safeMeta</div>
                            <audio id="player" controls autoplay playsinline></audio>
                            <div>
                              <button class="btn" onclick="restart()">Relancer le direct</button>
                            </div>
                            <div class="sub" id="info">Flux local · $safeCodec · v${BuildConfig.VERSION_NAME}</div>
                          </div>
                          <script>
                            const qs = window.location.search || '';
                            const player = document.getElementById('player');
                            player.src = '/stream' + qs;
                            function restart() {
                              const sep = qs ? '&' : '?';
                              player.src = '/stream' + qs + sep + 't=' + Date.now();
                              player.play().catch(()=>{});
                            }
                            setInterval(async () => {
                              try {
                                const r = await fetch('/status' + qs);
                                if (!r.ok) return;
                                const j = await r.json();
                                document.getElementById('np').textContent = j.formatted || j.title;
                                document.getElementById('badge').textContent = j.micLive ? 'MICRO EN DIRECT' : '● EN DIRECT — ' + (j.station || '').toUpperCase();
                                document.getElementById('info').textContent = j.listeners + '/' + j.maxClients + ' auditeur(s) · ' + (j.codec || '');
                              } catch(e) {}
                            }, 1500);
                          </script>
                        </body>
                        </html>
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    sendHttpResponse(
                        out = out,
                        status = "200 OK",
                        contentType = "text/html; charset=utf-8",
                        body = html,
                        includeBody = method == "GET"
                    )
                }

                else -> {
                    drainUnreadBodyQuietly(input, contentLength, isChunked)
                    sendSimpleHttpError(out, "404 Not Found", "Route introuvable : $path")
                }
            }
        } catch (_: Exception) {
            if (!streamingHandoff && out != null) {
                sendSimpleHttpError(out, "500 Internal Server Error", "Erreur interne du serveur.")
            }
        } finally {
            if (!streamingHandoff) {
                closeGracefully(socket, out)
            }
        }
    }

    private fun pushIcecastMetadata(config: IcecastConfig, song: String) {
        val result = sendMetadataHttpRequest(config, song, encodeSlash = false)
        val finalResult = if (result.code == 404) {
            sendMetadataHttpRequest(config, song, encodeSlash = true)
        } else result

        val timeStr = nowTimestamp()
        if (finalResult.code in 200..299) {
            metadataDeduplicator.markSent(song)
            _metadataStatus.value = MetadataDeliveryStatus(
                status = "Envoyée à Icecast (${finalResult.statusLine.ifBlank { "200 OK" }})",
                isError = false,
                sentAt = timeStr
            )
            _streamLog.value = "Métadonnées envoyées → $song"
        } else {
            val detail = finalResult.error ?: finalResult.statusLine.ifBlank { "Erreur inconnue" }
            _metadataStatus.value = MetadataDeliveryStatus(
                status = "Échec envoi Icecast : $detail",
                isError = true,
                sentAt = timeStr
            )
            _streamLog.value = "Erreur métadonnées Icecast : $detail"
        }
    }

    private data class HttpMetaResult(val code: Int, val statusLine: String, val error: String? = null)

    private fun createSocketWithOptionalTls(
        host: String,
        port: Int,
        useSsl: Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Socket {
        val tcpSocket = Socket()
        tcpSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        tcpSocket.soTimeout = readTimeoutMs
        tcpSocket.tcpNoDelay = true
        if (!useSsl) return tcpSocket

        val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val sslSocket = sslFactory.createSocket(tcpSocket, host, port, true) as SSLSocket
        sslSocket.soTimeout = readTimeoutMs
        sslSocket.tcpNoDelay = true
        val params = sslSocket.sslParameters
        // Enforce standard TLS hostname verification against certificate SAN/CN
        params.endpointIdentificationAlgorithm = "HTTPS"
        if (host.any { it.isLetter() }) {
            params.serverNames = listOf(SNIHostName(host))
        }
        sslSocket.sslParameters = params
        sslSocket.startHandshake()
        return sslSocket
    }

    private fun sendMetadataHttpRequest(
        config: IcecastConfig,
        song: String,
        encodeSlash: Boolean
    ): HttpMetaResult {
        var socket: Socket? = null
        return runCatching {
            val host = HttpSecurityUtils.sanitizeHttpHeaderValue(config.host, maxLength = 253)
            val cleanSong = HttpSecurityUtils.sanitizeHttpHeaderValue(song, maxLength = 512)
            val encodedSong = URLEncoder.encode(cleanSong, "UTF-8").replace("+", "%20")
            val normalizedMount = HttpSecurityUtils.sanitizeMountPath(config.mountPoint)
            val encodedMount = if (encodeSlash) {
                URLEncoder.encode(normalizedMount, "UTF-8").replace("+", "%20")
            } else {
                normalizedMount.split("/").joinToString("/") { seg ->
                    URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }
            }

            val path = "/admin/metadata?mount=$encodedMount&mode=updinfo&charset=UTF-8&song=$encodedSong"
            val safeUser = HttpSecurityUtils.sanitizeHttpHeaderValue(config.username, maxLength = 128)
            val creds = Base64.encodeToString(
                "$safeUser:${config.password}".toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP
            )

            socket = createSocketWithOptionalTls(
                host = host,
                port = config.port,
                useSsl = config.useSsl,
                connectTimeoutMs = 5000,
                readTimeoutMs = 5000
            )

            val req = buildString {
                append("GET $path HTTP/1.1\r\n")
                append("Host: $host:${config.port}\r\n")
                append("User-Agent: OnAir/${BuildConfig.VERSION_NAME}\r\n")
                append("Authorization: Basic $creds\r\n")
                append("Accept: */*\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            val out = socket!!.getOutputStream()
            out.write(req.toByteArray(Charsets.UTF_8))
            out.flush()

            val reader = BufferedReader(InputStreamReader(socket!!.getInputStream()))
            val statusLine = reader.readLine().orEmpty()
            // Drain headers briefly so Icecast completes handling cleanly
            var lines = 0
            while (lines < 32) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) break
                lines++
            }
            val code = Regex("""HTTP/\d\.\d\s+(\d{3})""").find(statusLine)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            HttpMetaResult(code = code, statusLine = statusLine.trim())
        }.getOrElse { err ->
            HttpMetaResult(code = 0, statusLine = "", error = err.localizedMessage ?: "Connexion impossible")
        }.also {
            runCatching { socket?.close() }
        }
    }

    private fun nowTimestamp(): String =
        SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(Date())

    private fun createStreamingWavHeader(sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val unknownSize = 0x7FFFFFFF
        val buf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(unknownSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(unknownSize)
        return buf.array()
    }

    private fun detectWifiOrLanIpv4(): String? {
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val active = cm.activeNetwork
            val caps = cm.getNetworkCapabilities(active)
            val isLan = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            if (active != null && isLan) {
                val linkProps = cm.getLinkProperties(active)
                val lanAddr = linkProps?.linkAddresses
                    ?.mapNotNull { it.address }
                    ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                if (lanAddr != null) return lanAddr.hostAddress
            }
        }

        return runCatching {
            val list = NetworkInterface.getNetworkInterfaces().toList()
            val preferred = list.filter { iface ->
                val n = iface.name.lowercase()
                iface.isUp && !iface.isLoopback && (
                    n.startsWith("wlan") || n.startsWith("eth") || n.startsWith("ap") ||
                        n.startsWith("swlan") || n.startsWith("softap") || n.startsWith("rndis")
                    )
            }
            for (iface in preferred + list.filter { it.isUp && !it.isLoopback }) {
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        }.getOrNull()
    }
}
