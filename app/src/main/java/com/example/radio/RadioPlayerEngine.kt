package com.example.radio

import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.PowerManager
import android.provider.OpenableColumns
import com.example.model.AudioSourceType
import com.example.model.AudioTrackItem
import com.example.model.NowPlayingInfo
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

/**
 * Plays local SAF audio files and external HTTP/HTTPS webradio streams using MediaPlayer,
 * supporting preferred output routing (Bluetooth / wired / USB / speaker), smooth ducking,
 * and automatic completion callbacks for end-of-track voice break triggering.
 */
class RadioPlayerEngine(
    private val context: Context,
    private val onTrackCompleted: () -> Unit,
    private val onPlaybackError: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var pollJob: Job? = null
    private var fadeJob: Job? = null
    private var currentTrack: AudioTrackItem? = null
    private var preferredDevice: AudioDeviceInfo? = null
    private var isPrepared: Boolean = false
    private var isPausedForMic: Boolean = false
    private var baseVolume: Float = 1.0f
    private var localOutputEnabled: Boolean = true

    private val _nowPlaying = MutableStateFlow(NowPlayingInfo(sourceType = AudioSourceType.LOCAL_FILES))
    val nowPlaying: StateFlow<NowPlayingInfo> = _nowPlaying.asStateFlow()

    private fun effectiveLocalVolume(raw: Float = baseVolume): Float =
        if (localOutputEnabled) raw.coerceIn(0f, 1f) else 0f

    fun setLocalOutputEnabled(enabled: Boolean) {
        localOutputEnabled = enabled
        if (isPrepared && !isPausedForMic) {
            val v = effectiveLocalVolume()
            runCatching { mediaPlayer?.setVolume(v, v) }
        }
    }

    fun setBaseVolume(volume: Float) {
        baseVolume = volume.coerceIn(0f, 1f)
        if (isPrepared && !isPausedForMic) {
            val v = effectiveLocalVolume()
            runCatching { mediaPlayer?.setVolume(v, v) }
        }
    }

    fun setPreferredOutputDevice(device: AudioDeviceInfo?) {
        preferredDevice = device
        runCatching { mediaPlayer?.preferredDevice = device }
    }

    fun playTrack(track: AudioTrackItem) {
        currentTrack = track
        isPrepared = false
        isPausedForMic = false
        fadeJob?.cancel()
        releasePlayer()

        _nowPlaying.value = NowPlayingInfo(
            title = track.title,
            artist = track.artist,
            album = track.album,
            sourceApp = if (track.sourceType == AudioSourceType.EXTERNAL_STREAM) "Relais Flux" else "Fichier local",
            durationMs = track.durationMs,
            positionMs = 0L,
            isPlaying = false,
            isBuffering = true,
            sourceType = track.sourceType,
            trackId = track.id
        )

        val player = MediaPlayer()
        mediaPlayer = player

        runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            runCatching {
                player.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
            }
            preferredDevice?.let { player.preferredDevice = it }

            if (track.sourceType == AudioSourceType.EXTERNAL_STREAM) {
                player.setDataSource(track.uriString)
            } else {
                val uri = Uri.parse(track.uriString)
                player.setDataSource(context, uri)
            }

            player.setOnPreparedListener { mp ->
                if (mediaPlayer !== mp) return@setOnPreparedListener
                isPrepared = true
                val dur = if (track.sourceType == AudioSourceType.EXTERNAL_STREAM) 0L else runCatching { mp.duration.toLong() }.getOrDefault(0L).coerceAtLeast(0L)
                val v = effectiveLocalVolume()
                val started = runCatching {
                    mp.setVolume(v, v)
                    mp.start()
                    true
                }.getOrDefault(false)
                _nowPlaying.value = _nowPlaying.value.copy(
                    durationMs = dur,
                    isPlaying = started,
                    isBuffering = false
                )
                if (started) startPolling()
            }

            player.setOnCompletionListener { mp ->
                if (mediaPlayer !== mp) return@setOnCompletionListener
                if (!isPausedForMic && track.sourceType == AudioSourceType.LOCAL_FILES) {
                    _nowPlaying.value = _nowPlaying.value.copy(isPlaying = false)
                    onTrackCompleted()
                }
            }

            player.setOnErrorListener { mp, what, extra ->
                if (mediaPlayer !== mp) return@setOnErrorListener true
                isPrepared = false
                _nowPlaying.value = _nowPlaying.value.copy(isPlaying = false, isBuffering = false)
                onPlaybackError("Erreur de lecture audio ($what / $extra)")
                true
            }

            player.prepareAsync()
        }.onFailure { err ->
            isPrepared = false
            _nowPlaying.value = _nowPlaying.value.copy(isPlaying = false, isBuffering = false)
            onPlaybackError("Impossible d'ouvrir la source : ${err.localizedMessage ?: "erreur inconnue"}")
        }

        if (track.sourceType == AudioSourceType.LOCAL_FILES) {
            scope.launch(Dispatchers.IO) {
                val bitmap = extractEmbeddedArtwork(track.uriString)
                if (bitmap != null && currentTrack?.id == track.id) {
                    withContext(Dispatchers.Main) {
                        _nowPlaying.value = _nowPlaying.value.copy(artworkBitmap = bitmap)
                    }
                }
            }
        }
    }

    fun togglePlayPause(): Boolean {
        val mp = mediaPlayer ?: return false
        if (!isPrepared) return false
        val currentlyPlaying = runCatching { mp.isPlaying }.getOrDefault(false)
        return if (currentlyPlaying) {
            runCatching { mp.pause() }
            _nowPlaying.value = _nowPlaying.value.copy(isPlaying = false)
            false
        } else {
            val v = effectiveLocalVolume()
            val started = runCatching {
                mp.setVolume(v, v)
                mp.start()
                true
            }.getOrDefault(false)
            _nowPlaying.value = _nowPlaying.value.copy(isPlaying = started)
            if (started) startPolling()
            started
        }
    }

    fun pauseForMicrophone(fade: Boolean, onPaused: () -> Unit) {
        val mp = mediaPlayer
        isPausedForMic = true
        val currentlyPlaying = mp != null && isPrepared && runCatching { mp.isPlaying }.getOrDefault(false)
        if (!currentlyPlaying || mp == null) {
            onPaused()
            return
        }

        if (!fade) {
            runCatching { mp.pause() }
            _nowPlaying.value = _nowPlaying.value.copy(isPlaying = false)
            onPaused()
            return
        }

        fadeJob?.cancel()
        fadeJob = scope.launch {
            val steps = 8
            for (i in steps downTo 1) {
                val vol = effectiveLocalVolume(baseVolume * (i.toFloat() / steps.toFloat()))
                runCatching { mp.setVolume(vol, vol) }
                delay(45L)
            }
            runCatching { mp.pause() }
            val v = effectiveLocalVolume()
            runCatching { mp.setVolume(v, v) }
            _nowPlaying.value = _nowPlaying.value.copy(isPlaying = false)
            onPaused()
        }
    }

    fun resumeAfterMicrophone(fade: Boolean) {
        val mp = mediaPlayer ?: return
        isPausedForMic = false
        if (!isPrepared) return
        fadeJob?.cancel()
        if (!fade) {
            runCatching {
                val v = effectiveLocalVolume()
                mp.setVolume(v, v)
                mp.start()
            }
            _nowPlaying.value = _nowPlaying.value.copy(isPlaying = true)
            startPolling()
            return
        }
        runCatching {
            val v = effectiveLocalVolume((baseVolume * 0.05f).coerceAtLeast(0f))
            mp.setVolume(v, v)
            mp.start()
        }
        _nowPlaying.value = _nowPlaying.value.copy(isPlaying = true)
        startPolling()
        fadeJob = scope.launch {
            val steps = 10
            for (i in 1..steps) {
                val vol = effectiveLocalVolume(baseVolume * (i.toFloat() / steps.toFloat()))
                runCatching { mp.setVolume(vol, vol) }
                delay(45L)
            }
        }
    }

    /**
     * Smoothly lowers music volume so the host can speak OVER the music (Voice-Over / Ducking).
     */
    fun duckForVoiceOver(duckRatio: Float) {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        val target = (baseVolume * duckRatio.coerceIn(0.05f, 0.9f)).coerceIn(0f, 1f)
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val steps = 8
            for (i in 1..steps) {
                val t = i.toFloat() / steps.toFloat()
                val vol = effectiveLocalVolume(baseVolume + (target - baseVolume) * t)
                runCatching { mp.setVolume(vol, vol) }
                delay(35L)
            }
        }
    }

    /**
     * Smoothly restores music volume back to normal after a Voice-Over break.
     */
    fun unduckAfterVoiceOver(duckRatio: Float) {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        val start = (baseVolume * duckRatio.coerceIn(0.05f, 0.9f)).coerceIn(0f, 1f)
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val steps = 10
            for (i in 1..steps) {
                val t = i.toFloat() / steps.toFloat()
                val vol = effectiveLocalVolume(start + (baseVolume - start) * t)
                runCatching { mp.setVolume(vol, vol) }
                delay(40L)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        if (currentTrack?.sourceType == AudioSourceType.EXTERNAL_STREAM) return
        runCatching {
            mp.seekTo(positionMs.toInt())
            _nowPlaying.value = _nowPlaying.value.copy(positionMs = positionMs)
        }
    }

    fun stop() {
        fadeJob?.cancel()
        pollJob?.cancel()
        releasePlayer()
        currentTrack = null
        isPrepared = false
        isPausedForMic = false
        _nowPlaying.value = _nowPlaying.value.copy(isPlaying = false, isBuffering = false, positionMs = 0L)
    }

    fun release() {
        stop()
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer
                if (mp != null && isPrepared) {
                    val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                    val pos = if (currentTrack?.sourceType == AudioSourceType.LOCAL_FILES) {
                        runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                    } else {
                        _nowPlaying.value.positionMs + 400L
                    }
                    _nowPlaying.value = _nowPlaying.value.copy(
                        isPlaying = playing,
                        positionMs = pos.coerceAtLeast(0L)
                    )
                }
                delay(400L)
            }
        }
    }

    private fun releasePlayer() {
        val mp = mediaPlayer
        mediaPlayer = null
        isPrepared = false
        if (mp != null) {
            runCatching {
                if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                    runCatching { mp.stop() }
                }
                runCatching { mp.reset() }
                mp.release()
            }
        }
    }

    private fun extractEmbeddedArtwork(uriString: String) = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(uriString))
            val bytes = retriever.embeddedPicture ?: return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } finally {
            retriever.release()
        }
    }.getOrNull()

    suspend fun extractLocalTrackMetadata(uri: Uri): AudioTrackItem = withContext(Dispatchers.IO) {
        var displayName = "Piste audio"
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) displayName = cursor.getString(idx) ?: displayName
                    }
                }
        }

        val fallbackTitle = displayName.substringBeforeLast('.').replace('_', ' ').trim()
        var title = fallbackTitle.ifBlank { "Piste audio" }
        var artist = "Fichier local"
        var album = ""
        var duration = 0L

        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }?.let { artist = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.takeIf { it.isNotBlank() }?.let { album = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { duration = it }
            } finally {
                retriever.release()
            }
        }

        AudioTrackItem(
            id = "local_${uri.toString().hashCode()}",
            uriString = uri.toString(),
            title = title,
            artist = artist,
            album = album,
            durationMs = duration,
            sourceType = AudioSourceType.LOCAL_FILES
        )
    }
}
