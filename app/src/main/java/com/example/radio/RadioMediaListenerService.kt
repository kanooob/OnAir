package com.example.radio

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.model.AudioSourceType
import com.example.model.NowPlayingInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared bridge between RadioMediaListenerService and the UI / ViewModel.
 */
object ExternalMediaBridge {

    private val _nowPlaying = MutableStateFlow(NowPlayingInfo(sourceType = AudioSourceType.DEVICE_MEDIA))
    val nowPlaying: StateFlow<NowPlayingInfo> = _nowPlaying.asStateFlow()

    private val _isServiceBound = MutableStateFlow(false)
    val isServiceBound: StateFlow<Boolean> = _isServiceBound.asStateFlow()

    @Volatile
    private var activeController: MediaController? = null

    fun setServiceBound(bound: Boolean) {
        _isServiceBound.value = bound
    }

    fun updateController(controller: MediaController?) {
        activeController = controller
    }

    fun updateNowPlaying(info: NowPlayingInfo) {
        _nowPlaying.value = info
    }

    fun pauseExternal(): Boolean {
        val controller = activeController ?: return false
        return runCatching {
            controller.transportControls.pause()
            true
        }.getOrDefault(false)
    }

    fun playExternal(): Boolean {
        val controller = activeController ?: return false
        return runCatching {
            controller.transportControls.play()
            true
        }.getOrDefault(false)
    }

    fun skipNextExternal(): Boolean {
        val controller = activeController ?: return false
        return runCatching {
            controller.transportControls.skipToNext()
            true
        }.getOrDefault(false)
    }

    fun skipPreviousExternal(): Boolean {
        val controller = activeController ?: return false
        return runCatching {
            controller.transportControls.skipToPrevious()
            true
        }.getOrDefault(false)
    }

    fun hasNotificationListenerPermission(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?: return false
        val expected = ComponentName(context, RadioMediaListenerService::class.java).flattenToString()
        val expectedShort = ComponentName(context, RadioMediaListenerService::class.java).flattenToShortString()
        return flat.contains(expected) || flat.contains(expectedShort)
    }
}

/**
 * Listens to active MediaSessions on the device (Spotify, Deezer, YouTube Music, VLC, etc.)
 * to display the currently playing track and enable automatic end-of-track voice breaks.
 */
class RadioMediaListenerService : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private var currentController: MediaController? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastPlaybackState: PlaybackState? = null
    private var lastMetadata: MediaMetadata? = null

    private val positionTicker = object : Runnable {
        override fun run() {
            publishCurrentState()
            handler.postDelayed(this, 500L)
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        attachBestController(controllers)
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            lastPlaybackState = state
            publishCurrentState()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            lastMetadata = metadata
            publishCurrentState()
        }

        override fun onSessionDestroyed() {
            refreshSessions()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        ExternalMediaBridge.setServiceBound(true)
        sessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        val component = ComponentName(this, RadioMediaListenerService::class.java)
        runCatching {
            sessionManager?.addOnActiveSessionsChangedListener(sessionsListener, component)
        }
        refreshSessions()
        handler.removeCallbacks(positionTicker)
        handler.post(positionTicker)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        ExternalMediaBridge.setServiceBound(false)
        handler.removeCallbacks(positionTicker)
        detachController()
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Keep session selection fresh when a media app posts/updates its player notification
        if (currentController == null) {
            refreshSessions()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(positionTicker)
        detachController()
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
        ExternalMediaBridge.setServiceBound(false)
        super.onDestroy()
    }

    private fun refreshSessions() {
        val component = ComponentName(this, RadioMediaListenerService::class.java)
        val controllers = runCatching {
            sessionManager?.getActiveSessions(component)
        }.getOrNull()
        attachBestController(controllers)
    }

    private fun attachBestController(controllers: List<MediaController>?) {
        if (controllers.isNullOrEmpty()) {
            detachController()
            ExternalMediaBridge.updateController(null)
            ExternalMediaBridge.updateNowPlaying(
                NowPlayingInfo(
                    title = "Aucune musique détectée",
                    artist = "Lancez un lecteur audio (Spotify, Deezer, VLC...)",
                    sourceType = AudioSourceType.DEVICE_MEDIA
                )
            )
            return
        }

        val preferred = controllers.firstOrNull { controller ->
            controller.playbackState?.state == PlaybackState.STATE_PLAYING &&
                controller.packageName != packageName
        } ?: controllers.firstOrNull { it.packageName != packageName }

        if (preferred == null) return

        if (currentController?.sessionToken == preferred.sessionToken) {
            lastPlaybackState = preferred.playbackState
            lastMetadata = preferred.metadata
            publishCurrentState()
            return
        }

        detachController()
        currentController = preferred
        ExternalMediaBridge.updateController(preferred)
        preferred.registerCallback(controllerCallback, handler)
        lastPlaybackState = preferred.playbackState
        lastMetadata = preferred.metadata
        publishCurrentState()
    }

    private fun detachController() {
        currentController?.let { runCatching { it.unregisterCallback(controllerCallback) } }
        currentController = null
    }

    private fun publishCurrentState() {
        val controller = currentController ?: return
        val metadata = lastMetadata ?: controller.metadata
        val state = lastPlaybackState ?: controller.playbackState

        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: "Lecture en cours"
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: "Artiste inconnu"
        val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val art: Bitmap? = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)

        val isPlaying = state?.state == PlaybackState.STATE_PLAYING
        val isBuffering = state?.state == PlaybackState.STATE_BUFFERING
        val rawPos = state?.position ?: 0L
        val computedPos = if (isPlaying && state != null && state.lastPositionUpdateTime > 0L) {
            val delta = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed
            (rawPos + delta.toLong()).coerceAtLeast(0L)
        } else {
            rawPos.coerceAtLeast(0L)
        }
        val clampedPos = if (duration > 0L) computedPos.coerceAtMost(duration) else computedPos

        val appLabel = resolveAppName(controller.packageName)

        ExternalMediaBridge.updateNowPlaying(
            NowPlayingInfo(
                title = title,
                artist = artist,
                album = album,
                sourceApp = appLabel,
                durationMs = duration.coerceAtLeast(0L),
                positionMs = clampedPos,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                sourceType = AudioSourceType.DEVICE_MEDIA,
                artworkBitmap = art,
                trackId = "${controller.packageName}|$title|$artist"
            )
        )
    }

    private fun resolveAppName(pkg: String): String {
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() })
    }
}
