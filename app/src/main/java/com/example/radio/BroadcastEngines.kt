package com.example.radio

import android.content.Context
import com.example.model.ConnectionState
import com.example.model.PrompterConfig
import com.example.model.PrompterNetworkState
import com.example.model.PrompterQueueItem
import com.example.model.PrompterSourceMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Service-scoped container owning all live audio, decoder, microphone, transcription,
 * prompter networking/queue, routing, and streaming engines.
 * Surviving Activity/ViewModel recreation guarantees background and screen-off continuity
 * and allows RadioBroadcastService's Stop notification action to halt everything directly.
 */
class BroadcastEngines(context: Context) {

    private val appContext = context.applicationContext
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val routingManager = AudioRoutingManager(appContext)
    val streamEngine = WebradioStreamEngine(appContext)
    val speechEngine = SpeechTranscriptionEngine(appContext)

    val micEngine = MicrophoneEngine { data, len ->
        streamEngine.pushMicPcmBytes(data, len)
    }

    val localPcmDecoder = LocalPcmDecoder(appContext) { samples, count ->
        streamEngine.pushMusicPcmShorts(samples, count)
    }

    val jingleEngine = JingleEngine(appContext) { samples, count ->
        streamEngine.pushJinglePcmShorts(samples, count)
    }

    @Volatile
    var phoneBroadcastActive: Boolean = false

    @Volatile
    var onExternalRelayMetadata: ((title: String, artist: String) -> Unit)? = null

    @Volatile
    var onExternalRelayError: ((String) -> Unit)? = null

    @Volatile
    var onLocalTrackCompleted: (() -> Unit)? = null

    @Volatile
    var onPlaybackError: ((String) -> Unit)? = null

    @Volatile
    var onPrompterMessageEnqueued: ((time: String) -> Unit)? = null

    // Service-owned prompter state & polling so background / screen-off keeps queuing messages
    private val _prompterNetworkState = MutableStateFlow(PrompterNetworkState())
    val prompterNetworkState: StateFlow<PrompterNetworkState> = _prompterNetworkState.asStateFlow()

    @Volatile
    private var prompterConfig: PrompterConfig = PrompterConfig()
    private val prompterMsgId = AtomicLong(1L)
    @Volatile
    private var lastPolledRawPrompterText: String? = null
    private var prompterPollJob: Job? = null

    init {
        micEngine.onVoicePcmForTranscription = { data, len ->
            speechEngine.feedAudioPcm44k(data, len)
        }
        streamEngine.onPrompterTextReceived = { text ->
            val time = enqueuePrompterMessage(text, "Wi-Fi local (/prompter)")
            if (time != null) {
                onPrompterMessageEnqueued?.invoke(time)
            }
        }
    }

    val externalStreamRelay = ExternalStreamPcmRelay(
        onPcmFrame = { samples, count ->
            streamEngine.pushMusicPcmShorts(samples, count)
        },
        onMetadataUpdate = { title, artist ->
            onExternalRelayMetadata?.invoke(title, artist)
        },
        onError = { msg ->
            onExternalRelayError?.invoke(msg)
        }
    )

    val playerEngine = RadioPlayerEngine(
        context = appContext,
        onTrackCompleted = { onLocalTrackCompleted?.invoke() },
        onPlaybackError = { msg -> onPlaybackError?.invoke(msg) }
    )

    @Volatile
    private var routingStarted = false

    fun ensureRoutingStarted() {
        if (!routingStarted) {
            routingStarted = true
            routingManager.start()
        }
    }

    fun applyPrompterConfig(config: PrompterConfig, forceRestartPolling: Boolean = false) {
        val prev = prompterConfig
        prompterConfig = config
        streamEngine.setPrompterEnabled(config.enabled)
        streamEngine.setPrompterSecurity(config.requireAuth, config.authToken)
        if (config.sourceMode == PrompterSourceMode.LOCAL) {
            streamEngine.updatePrompterText(config.localText)
        } else {
            val combined = _prompterNetworkState.value.messages.joinToString("\n\n") { it.text }
            streamEngine.updatePrompterText(combined)
        }

        val pollChanged = forceRestartPolling ||
            prev.enabled != config.enabled ||
            prev.sourceMode != config.sourceMode ||
            prev.networkUrl != config.networkUrl ||
            prev.networkPollSeconds != config.networkPollSeconds ||
            prev.requireAuth != config.requireAuth ||
            prev.authToken != config.authToken

        if (prev.networkUrl != config.networkUrl) {
            lastPolledRawPrompterText = null
        }
        if (pollChanged) {
            restartPrompterPolling()
        }
    }

    fun refreshPrompterFromNetwork(
        manual: Boolean = false,
        onManualResult: ((String) -> Unit)? = null
    ) {
        val cfg = prompterConfig
        val url = cfg.networkUrl.trim()
        if (url.isBlank()) {
            if (manual) onManualResult?.invoke("Saisissez une URL réseau pour le prompteur")
            return
        }
        val bearerToken = cfg.authToken.takeIf { cfg.requireAuth && it.isNotBlank() }
        serviceScope.launch {
            _prompterNetworkState.update { it.copy(isFetching = true, errorMessage = null) }
            val result = PrompterNetworkClient.fetch(url, authToken = bearerToken)
            result.onSuccess { text ->
                val cleaned = text.trim()
                val shouldEnqueue = cleaned.isNotBlank() && (manual || cleaned != lastPolledRawPrompterText)
                if (shouldEnqueue) {
                    val time = enqueuePrompterMessage(cleaned, "URL distante")
                    lastPolledRawPrompterText = cleaned
                    if (manual && time != null) {
                        onManualResult?.invoke("Message ajouté au prompteur ($time)")
                    }
                } else {
                    val time = formatNowTime()
                    _prompterNetworkState.update {
                        it.copy(
                            isFetching = false,
                            lastSyncedAt = time,
                            errorMessage = null
                        )
                    }
                    if (manual) onManualResult?.invoke("Aucun nouveau texte à ajouter")
                }
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Échec de récupération du prompteur"
                _prompterNetworkState.update {
                    it.copy(
                        isFetching = false,
                        errorMessage = msg
                    )
                }
                if (manual) onManualResult?.invoke(msg)
            }
        }
    }

    fun enqueuePrompterMessage(rawText: String, sourceLabel: String): String? {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return null
        val time = formatNowTime()
        val item = PrompterQueueItem(
            id = prompterMsgId.getAndIncrement(),
            text = cleaned,
            receivedAt = time,
            sourceLabel = sourceLabel
        )
        var combinedForServer = ""
        _prompterNetworkState.update { cur ->
            val nextMessages = (cur.messages + item).takeLast(50)
            val combined = nextMessages.joinToString("\n\n") { it.text }
            combinedForServer = combined
            cur.copy(
                receivedText = combined,
                messages = nextMessages,
                isFetching = false,
                lastSyncedAt = time,
                lastSourceLabel = sourceLabel,
                errorMessage = null
            )
        }
        if (prompterConfig.sourceMode == PrompterSourceMode.NETWORK) {
            streamEngine.updatePrompterText(combinedForServer)
        }
        return time
    }

    fun advancePrompterQueue() {
        var combinedForServer = ""
        var changed = false
        _prompterNetworkState.update { cur ->
            val current = cur.messages
            if (current.isEmpty()) return@update cur
            val next = current.drop(1)
            val combined = next.joinToString("\n\n") { it.text }
            combinedForServer = combined
            changed = true
            cur.copy(
                receivedText = combined,
                messages = next
            )
        }
        if (changed && prompterConfig.sourceMode == PrompterSourceMode.NETWORK) {
            streamEngine.updatePrompterText(combinedForServer)
        }
    }

    fun clearPrompterQueue() {
        lastPolledRawPrompterText = null
        _prompterNetworkState.update {
            it.copy(
                receivedText = "",
                messages = emptyList(),
                errorMessage = null
            )
        }
        if (prompterConfig.sourceMode == PrompterSourceMode.NETWORK) {
            streamEngine.updatePrompterText("")
        }
    }

    private fun restartPrompterPolling() {
        prompterPollJob?.cancel()
        prompterPollJob = null
        val cfg = prompterConfig
        if (!cfg.enabled || cfg.sourceMode != PrompterSourceMode.NETWORK) return
        val url = cfg.networkUrl.trim()
        if (url.isBlank()) return

        prompterPollJob = serviceScope.launch {
            refreshPrompterFromNetwork(manual = false)
            val interval = cfg.networkPollSeconds
            if (interval > 0) {
                while (true) {
                    delay(interval * 1000L)
                    val cur = prompterConfig
                    if (!cur.enabled || cur.sourceMode != PrompterSourceMode.NETWORK || cur.networkUrl.isBlank()) break
                    refreshPrompterFromNetwork(manual = false)
                }
            }
        }
    }

    private fun formatNowTime(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    /**
     * Returns true ONLY when an actual broadcast socket, local server, phone broadcast, or microphone capture is live.
     */
    fun isActuallyLive(): Boolean {
        val iceLive = streamEngine.icecastState.value is ConnectionState.Live
        val localLive = streamEngine.localServerState.value is ConnectionState.Live
        val micLive = micEngine.telemetry.value.isActive
        return iceLive || localLive || micLive || phoneBroadcastActive
    }

    /**
     * Returns true when a broadcast socket, local server, phone broadcast, or microphone capture is live or connecting.
     */
    fun isActuallyBroadcasting(): Boolean {
        val iceLive = streamEngine.icecastState.value is ConnectionState.Live ||
            streamEngine.icecastState.value is ConnectionState.Connecting
        val localLive = streamEngine.localServerState.value is ConnectionState.Live ||
            streamEngine.localServerState.value is ConnectionState.Connecting
        val micLive = micEngine.telemetry.value.isActive
        return iceLive || localLive || micLive || phoneBroadcastActive
    }

    fun stopAllBroadcast() {
        phoneBroadcastActive = false
        speechEngine.stop()
        micEngine.stop()
        jingleEngine.stopAll()
        localPcmDecoder.stop()
        externalStreamRelay.stop()
        playerEngine.stop()
        streamEngine.clearJingleBuffer()
        streamEngine.stopAll()
    }

    fun releaseAll() {
        stopAllBroadcast()
        prompterPollJob?.cancel()
        prompterPollJob = null
        speechEngine.release()
        playerEngine.release()
        routingManager.stop()
        routingStarted = false
        serviceScope.cancel()
    }
}

/**
 * Process-scoped holder bound to RadioBroadcastService lifecycle so engines never die when the
 * ViewModel is cleared during configuration changes or backgrounding.
 */
object BroadcastServiceHost {
    private val lock = Any()
    @Volatile
    private var instance: BroadcastEngines? = null

    fun getOrCreate(context: Context): BroadcastEngines = synchronized(lock) {
        instance ?: BroadcastEngines(context.applicationContext).also {
            instance = it
        }
    }

    fun getExisting(): BroadcastEngines? = instance

    fun stopAllAndReleaseIfIdle() = synchronized(lock) {
        instance?.stopAllBroadcast()
    }
}

