package com.example.radio

import android.content.Context
import com.example.model.ConnectionState

/**
 * Service-scoped container owning all live audio, decoder, microphone, routing, and streaming engines.
 * Surviving Activity/ViewModel recreation guarantees background broadcast continuity and allows
 * RadioBroadcastService's Stop notification action to always halt hardware & sockets directly.
 */
class BroadcastEngines(context: Context) {

    private val appContext = context.applicationContext

    val routingManager = AudioRoutingManager(appContext)
    val streamEngine = WebradioStreamEngine(appContext)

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
    var onExternalRelayMetadata: ((title: String, artist: String) -> Unit)? = null

    @Volatile
    var onExternalRelayError: ((String) -> Unit)? = null

    @Volatile
    var onLocalTrackCompleted: (() -> Unit)? = null

    @Volatile
    var onPlaybackError: ((String) -> Unit)? = null

    @Volatile
    var onPrompterTextReceived: ((String) -> Unit)? = null
        set(value) {
            field = value
            streamEngine.onPrompterTextReceived = value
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

    /**
     * Returns true ONLY when an actual broadcast socket, local server, or microphone capture is live.
     */
    fun isActuallyLive(): Boolean {
        val iceLive = streamEngine.icecastState.value is ConnectionState.Live
        val localLive = streamEngine.localServerState.value is ConnectionState.Live
        val micLive = micEngine.telemetry.value.isActive
        return iceLive || localLive || micLive
    }

    /**
     * Returns true when a broadcast socket, local server, or microphone capture is live or connecting.
     */
    fun isActuallyBroadcasting(): Boolean {
        val iceLive = streamEngine.icecastState.value is ConnectionState.Live ||
            streamEngine.icecastState.value is ConnectionState.Connecting
        val localLive = streamEngine.localServerState.value is ConnectionState.Live ||
            streamEngine.localServerState.value is ConnectionState.Connecting
        val micLive = micEngine.telemetry.value.isActive
        return iceLive || localLive || micLive
    }

    fun stopAllBroadcast() {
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
        playerEngine.release()
        routingManager.stop()
        routingStarted = false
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
