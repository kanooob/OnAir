package com.example.radio

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Base64
import com.example.model.ConnectionState
import com.example.model.IcecastConfig
import com.example.model.LocalServerConfig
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
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLSocketFactory

data class MetadataDeliveryStatus(
    val status: String = "En attente de diffusion",
    val isError: Boolean = false,
    val sentAt: String = ""
)

private class LocalStreamClient(
    val out: OutputStream,
    val icyMetaInt: Int
) {
    var bytesSinceMeta: Int = 0
    var lastSentMetadata: String = ""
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

    // Mixer pump job
    private var pumpJob: Job? = null

    // Icecast source socket
    private var icecastSocket: Socket? = null
    private var icecastOutput: OutputStream? = null
    private var icecastConfig: IcecastConfig? = null
    private var icecastJob: Job? = null

    // Local HTTP Server
    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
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
            scope.launch {
                pushIcecastMetadata(cfg, safeFormatted)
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
            scope.launch {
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
        synchronized(musicLock) {
            for (i in 0 until count) {
                musicBuffer[musicWrite] = samples[i]
                musicWrite = (musicWrite + 1) % RING_CAPACITY
                if (musicAvailable < RING_CAPACITY) {
                    musicAvailable++
                } else {
                    musicRead = (musicRead + 1) % RING_CAPACITY
                }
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

        icecastJob = scope.launch {
            runCatching {
                val socket = if (config.useSsl) {
                    SSLSocketFactory.getDefault().createSocket()
                } else {
                    Socket()
                }
                socket.connect(InetSocketAddress(config.host.trim(), config.port), 8000)
                socket.soTimeout = 8000
                socket.tcpNoDelay = true
                val out = socket.getOutputStream()
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

                val normalizedMount = if (config.mountPoint.startsWith("/")) config.mountPoint else "/${config.mountPoint}"
                val credentials = "${config.username}:${config.password}"
                val authHeader = Base64.encodeToString(credentials.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

                val request = buildString {
                    append("PUT $normalizedMount HTTP/1.1\r\n")
                    append("Host: ${config.host.trim()}:${config.port}\r\n")
                    append("Authorization: Basic $authHeader\r\n")
                    append("User-Agent: OnAir/1.3.0\r\n")
                    append("Content-Type: audio/wav\r\n")
                    append("Ice-Public: ${if (config.isPublic) "1" else "0"}\r\n")
                    append("Ice-Name: ${config.stationName}\r\n")
                    append("Ice-Description: ${config.stationDescription}\r\n")
                    append("Ice-Genre: ${config.stationGenre}\r\n")
                    append("Ice-Audio-Info: samplerate=$SAMPLE_RATE;channels=1;bitrate=${config.bitrateKbps}\r\n")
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

                val header = createStreamingWavHeader(SAMPLE_RATE, 1, 16)
                out.write(header)
                out.flush()
                _bytesSent.value += header.size

                icecastSocket = socket
                icecastOutput = out
                val scheme = if (config.useSsl) "https" else "http"
                val endpoint = "$scheme://${config.host.trim()}:${config.port}$normalizedMount"
                _icecastState.value = ConnectionState.Live(endpoint, SystemClock.elapsedRealtime())
                _streamLog.value = "Flux Icecast EN DIRECT → $endpoint"
                ensurePumpRunning()

                // Send initial track metadata immediately after stream mount is ready
                if (sendInitialMetadata) {
                    launch {
                        delay(450L)
                        pushIcecastMetadata(config, currentFormattedMetadata)
                    }
                }
            }.onFailure { err ->
                stopIcecast()
                val msg = err.localizedMessage ?: "Échec de connexion Icecast"
                _icecastState.value = ConnectionState.Error(msg)
                _streamLog.value = "Erreur Icecast : $msg"
            }
        }
    }

    fun stopIcecast() {
        icecastJob?.cancel()
        icecastJob = null
        runCatching { icecastOutput?.close() }
        runCatching { icecastSocket?.close() }
        icecastOutput = null
        icecastSocket = null
        if (_icecastState.value !is ConnectionState.Error) {
            _icecastState.value = ConnectionState.Disconnected
        }
        stopPumpIfIdle()
    }

    fun startLocalServer(config: LocalServerConfig) {
        stopLocalServer()
        currentStationName = config.stationName.ifBlank { "OnAir Local" }
        _localServerState.value = ConnectionState.Connecting
        val ip = refreshLocalIp() ?: "127.0.0.1"
        _streamLog.value = "Démarrage serveur Wi-Fi sur $ip:${config.port}..."

        serverJob = scope.launch {
            runCatching {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), config.port))
                serverSocket = ss
                val url = "http://$ip:${config.port}"
                _localServerState.value = ConnectionState.Live(url, SystemClock.elapsedRealtime())
                _streamLog.value = "Serveur Wi-Fi prêt → $url"
                ensurePumpRunning()

                while (isActive && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: continue
                    launch(Dispatchers.IO) { handleLocalClient(client) }
                }
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Impossible d'ouvrir le port ${config.port}"
                _localServerState.value = ConnectionState.Error(msg)
                _streamLog.value = "Erreur serveur Wi-Fi : $msg"
            }
        }
    }

    fun stopLocalServer() {
        serverJob?.cancel()
        serverJob = null
        activeClients.forEach { runCatching { it.out.close() } }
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
                    val mixed = (m + mu).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    mixedBytes[byteIdx++] = (mixed and 0xFF).toByte()
                    mixedBytes[byteIdx++] = ((mixed shr 8) and 0xFF).toByte()
                }

                // Write frame to Icecast
                val icOut = icecastOutput
                if (icOut != null && _icecastState.value is ConnectionState.Live) {
                    runCatching {
                        icOut.write(mixedBytes)
                        icOut.flush()
                        _bytesSent.value += mixedBytes.size
                    }.onFailure {
                        _icecastState.value = ConnectionState.Error("Connexion Icecast interrompue")
                        _streamLog.value = "Connexion Icecast perdue"
                        stopIcecast()
                    }
                }

                // Write frame to all local HTTP listeners (with optional ICY inline metadata)
                if (activeClients.isNotEmpty()) {
                    val metaSnapshot = currentFormattedMetadata
                    val dead = mutableListOf<LocalStreamClient>()
                    for (client in activeClients) {
                        runCatching {
                            writeAudioToLocalClient(client, mixedBytes, metaSnapshot)
                            client.out.flush()
                            _bytesSent.value += mixedBytes.size
                        }.onFailure {
                            dead.add(client)
                        }
                    }
                    if (dead.isNotEmpty()) {
                        dead.forEach { runCatching { it.out.close() } }
                        activeClients.removeAll(dead.toSet())
                        _listenersCount.value = activeClients.size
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
        val sanitized = streamTitle.replace("'", "’").replace("\r", " ").replace("\n", " ").trim()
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

    private fun handleLocalClient(socket: Socket) {
        runCatching {
            socket.tcpNoDelay = true
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine().orEmpty()
            var wantsIcyMetadata = false
            while (true) {
                val line = reader.readLine()
                if (line.isNullOrBlank()) break
                if (line.startsWith("Icy-MetaData:", ignoreCase = true) && line.contains("1")) {
                    wantsIcyMetadata = true
                }
            }

            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty().uppercase()
            val path = parts.getOrNull(1).orEmpty()
            val out = socket.getOutputStream()

            when {
                path.startsWith("/favicon.ico") -> {
                    out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                    out.flush()
                    socket.close()
                }
                path.startsWith("/stream") -> {
                    val safeName = currentStationName.replace("\r", " ").replace("\n", " ")
                    val safeMeta = currentFormattedMetadata.replace("\r", " ").replace("\n", " ")
                    val metaInt = if (wantsIcyMetadata) ICY_META_INTERVAL else 0
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: audio/wav\r\n")
                        append("Cache-Control: no-cache, no-store, must-revalidate\r\n")
                        append("Pragma: no-cache\r\n")
                        append("Accept-Ranges: none\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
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
                    if (method == "HEAD") {
                        socket.close()
                        return
                    }
                    val wavHeader = createStreamingWavHeader(SAMPLE_RATE, 1, 16)
                    val client = LocalStreamClient(out = out, icyMetaInt = metaInt)
                    writeAudioToLocalClient(client, wavHeader, currentFormattedMetadata)
                    out.flush()
                    activeClients.add(client)
                    _listenersCount.value = activeClients.size
                    ensurePumpRunning()
                }
                path.startsWith("/status") -> {
                    val json = JSONObject()
                        .put("station", currentStationName)
                        .put("formatted", currentFormattedMetadata)
                        .put("title", currentTitle)
                        .put("artist", currentArtist)
                        .put("micLive", currentMicLive)
                        .put("listeners", activeClients.size)
                        .put("metadataStatus", _metadataStatus.value.status)
                        .put("version", "1.3.0")
                        .toString()
                    val body = json.toByteArray(Charsets.UTF_8)
                    val response = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: application/json; charset=utf-8\r\n")
                        append("Content-Length: ${body.size}\r\n")
                        append("Cache-Control: no-store\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Connection: close\r\n")
                        append("\r\n")
                    }
                    out.write(response.toByteArray(Charsets.UTF_8))
                    out.write(body)
                    out.flush()
                    socket.close()
                }
                else -> {
                    val safeStation = currentStationName
                    val safeMeta = currentFormattedMetadata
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
                            <audio id="player" controls autoplay playsinline src="/stream"></audio>
                            <div>
                              <button class="btn" onclick="restart()">Relancer le direct</button>
                            </div>
                            <div class="sub" id="info">Flux audio local 44.1 kHz · v1.3.0</div>
                          </div>
                          <script>
                            function restart() {
                              const p = document.getElementById('player');
                              p.src = '/stream?t=' + Date.now();
                              p.play().catch(()=>{});
                            }
                            setInterval(async () => {
                              try {
                                const r = await fetch('/status');
                                const j = await r.json();
                                document.getElementById('np').textContent = j.formatted || j.title;
                                document.getElementById('badge').textContent = j.micLive ? 'MICRO EN DIRECT' : '● EN DIRECT — ' + j.station.toUpperCase();
                                document.getElementById('info').textContent = j.listeners + ' auditeur(s) · Flux audio local 44.1 kHz';
                              } catch(e) {}
                            }, 1500);
                          </script>
                        </body>
                        </html>
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    val response = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: text/html; charset=utf-8\r\n")
                        append("Content-Length: ${html.size}\r\n")
                        append("Cache-Control: no-store\r\n")
                        append("Connection: close\r\n")
                        append("\r\n")
                    }
                    out.write(response.toByteArray(Charsets.UTF_8))
                    out.write(html)
                    out.flush()
                    socket.close()
                }
            }
        }.onFailure {
            runCatching { socket.close() }
        }
    }

    private fun pushIcecastMetadata(config: IcecastConfig, song: String) {
        val result = sendMetadataHttpRequest(config, song, encodeSlash = false)
        val finalResult = if (result.code == 404) {
            sendMetadataHttpRequest(config, song, encodeSlash = true)
        } else result

        val timeStr = nowTimestamp()
        if (finalResult.code in 200..299) {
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

    private fun sendMetadataHttpRequest(
        config: IcecastConfig,
        song: String,
        encodeSlash: Boolean
    ): HttpMetaResult {
        var socket: Socket? = null
        return runCatching {
            val host = config.host.trim()
            val encodedSong = URLEncoder.encode(song, "UTF-8").replace("+", "%20")
            val normalizedMount = if (config.mountPoint.startsWith("/")) config.mountPoint else "/${config.mountPoint}"
            val encodedMount = if (encodeSlash) {
                URLEncoder.encode(normalizedMount, "UTF-8").replace("+", "%20")
            } else {
                normalizedMount.split("/").joinToString("/") { seg ->
                    URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }
            }

            val path = "/admin/metadata?mount=$encodedMount&mode=updinfo&charset=UTF-8&song=$encodedSong"
            val creds = Base64.encodeToString(
                "${config.username}:${config.password}".toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP
            )

            socket = if (config.useSsl) SSLSocketFactory.getDefault().createSocket() else Socket()
            socket!!.connect(InetSocketAddress(host, config.port), 5000)
            socket!!.soTimeout = 5000

            val req = buildString {
                append("GET $path HTTP/1.1\r\n")
                append("Host: $host:${config.port}\r\n")
                append("User-Agent: OnAir/1.3.0\r\n")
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
                iface.isUp && !iface.isLoopback && (n.startsWith("wlan") || n.startsWith("eth") || n.startsWith("ap"))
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
