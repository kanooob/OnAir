package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.RadioPreferencesRepository
import com.example.model.AudioSourceType
import com.example.model.AudioTrackItem
import com.example.model.ConnectionState
import com.example.model.IcecastConfig
import com.example.model.JingleAccent
import com.example.model.JingleItem
import com.example.model.LocalServerConfig
import com.example.model.MixerState
import com.example.model.MusicFolderItem
import com.example.model.PrompterConfig
import com.example.model.PrompterQueueItem
import com.example.model.PrompterSourceMode
import com.example.model.RadioSettings
import com.example.model.RadioUiState
import com.example.model.StudioTab
import com.example.model.TalkMode
import com.example.model.TalkState
import com.example.radio.BroadcastServiceHost
import com.example.radio.FolderScanner
import com.example.radio.MetadataFormatter
import com.example.radio.PrompterNetworkClient
import com.example.radio.RadioBroadcastService
import com.example.radio.SpeechTranscriptionEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class RadioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = RadioPreferencesRepository(appContext)
    private val engines = BroadcastServiceHost.getOrCreate(appContext)
    private val routingManager get() = engines.routingManager
    private val streamEngine get() = engines.streamEngine
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val micEngine get() = engines.micEngine
    private val jingleEngine get() = engines.jingleEngine
    private val localPcmDecoder get() = engines.localPcmDecoder
    private val externalStreamRelay get() = engines.externalStreamRelay
    private val playerEngine get() = engines.playerEngine
    private val speechEngine = SpeechTranscriptionEngine(appContext)

    private val _uiState = MutableStateFlow(RadioUiState())
    val uiState: StateFlow<RadioUiState> = _uiState.asStateFlow()

    private var armedViaTrackEnd: Boolean = false
    private var bannerJob: Job? = null
    private var musicEnergyJob: Job? = null
    private var metadataClockJob: Job? = null
    private var prompterPollJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null
    private var lastMetadataSent: String = ""
    private val prompterMsgId = AtomicLong(1L)
    private var lastPolledRawPrompterText: String? = null
    private var lastPreferredKey: String? = null
    private var lastPreferredConnected: Boolean? = null

    init {
        engines.onExternalRelayMetadata = { title, artist ->
            viewModelScope.launch {
                val state = _uiState.value
                if (state.activeSource == AudioSourceType.EXTERNAL_STREAM) {
                    _uiState.update { cur ->
                        cur.copy(
                            nowPlaying = cur.nowPlaying.copy(
                                title = title,
                                artist = artist,
                                trackId = "stream|$title|$artist"
                            )
                        )
                    }
                    refreshFormattedMetadata(forceSend = true)
                }
            }
        }
        engines.onExternalRelayError = { msg ->
            viewModelScope.launch { showBanner(msg) }
        }
        engines.onLocalTrackCompleted = { handleLocalTrackEnded() }
        engines.onPlaybackError = { msg ->
            viewModelScope.launch { showBanner(msg) }
        }
        engines.onPrompterTextReceived = { text ->
            viewModelScope.launch {
                val time = enqueuePrompterMessage(text, "Wi-Fi local (/prompter)")
                if (time != null) {
                    showBanner("Message ajouté au prompteur ($time)")
                }
            }
        }

        RadioBroadcastService.onStopRequested = {
            viewModelScope.launch {
                abandonAudioFocus()
                speechEngine.stop()
                _uiState.update {
                    it.copy(
                        talkState = TalkState.IDLE,
                        isVoiceOverActive = false,
                        isPhoneBroadcastLive = false,
                        isMasterOnAir = false
                    )
                }
                showBanner("Diffusion arrêtée")
            }
        }

        engines.ensureRoutingStarted()
        streamEngine.refreshLocalIp()
        refreshPermissions()

        viewModelScope.launch {
            repository.migrateLegacySecretsIfNeeded()
            val saved = repository.stateFlow.first()
            val savedOut = saved.savedOutputDevice
            if (savedOut != null) {
                lastPreferredKey = savedOut.stableKey
                routingManager.setPreferredOutput(savedOut)
            }
            val iceLive = streamEngine.icecastState.value is ConnectionState.Live
            val localLive = streamEngine.localServerState.value is ConnectionState.Live
            val resolvedOutId = routingManager.selectedDeviceId.value
            val resolvedOutDevices = routingManager.devices.value
            val resolvedPreferred = routingManager.getPreferredOutput() ?: savedOut
            if (resolvedPreferred != null) {
                lastPreferredKey = resolvedPreferred.stableKey
                lastPreferredConnected = resolvedOutDevices
                    .firstOrNull { it.id == resolvedOutId }
                    ?.isConnected
            }
            _uiState.update { state ->
                val defaultOutSet = (resolvedOutId ?: state.selectedOutputDeviceId)?.let { setOf(it) } ?: emptySet()
                state.copy(
                    icecastConfig = saved.icecastConfig,
                    localServerConfig = saved.localServerConfig,
                    settings = saved.settings,
                    outputDevices = if (resolvedOutDevices.isNotEmpty()) resolvedOutDevices else state.outputDevices,
                    selectedOutputDeviceId = resolvedOutId ?: state.selectedOutputDeviceId,
                    savedOutputDevice = resolvedPreferred,
                    mixer = saved.mixer.copy(
                        selectedMicInputId = state.inputDevices.firstOrNull { it.isActive }?.id,
                        enabledOutputDeviceIds = if (saved.settings.phoneOutputEnabled) defaultOutSet else emptySet(),
                        webRadioOutputEnabled = iceLive,
                        localWifiOutputEnabled = localLive
                    ),
                    localFolders = saved.localFolders,
                    localQueue = saved.localQueue,
                    savedStreams = saved.savedStreams,
                    jingles = saved.jingles,
                    activeSource = saved.lastSource,
                    talkMode = saved.talkMode,
                    prompter = saved.prompter
                )
            }
            streamEngine.setPrompterSecurity(saved.prompter.requireAuth, saved.prompter.authToken)
            streamEngine.updatePrompterText(
                if (saved.prompter.sourceMode == PrompterSourceMode.LOCAL) saved.prompter.localText else ""
            )
            applyMixerToEngines()
            refreshFormattedMetadata(forceSend = false)
            restartPrompterPolling()
        }

        observeRouting()
        observePlayerMedia()
        observeExternalRelayState()
        observeJingles()
        observeMicTelemetry()
        observeTranscription()
        observeStreamEngine()
        startMusicMeterTicker()
        startMetadataClockTicker()
    }

    private fun observeRouting() {
        viewModelScope.launch {
            routingManager.inputDevices.collect { inputs ->
                val activeInId = routingManager.selectedInputId.value
                _uiState.update { state ->
                    val chosen = state.mixer.selectedMicInputId
                        ?.takeIf { id -> inputs.any { it.id == id } }
                        ?: activeInId
                    state.copy(
                        inputDevices = inputs.map { it.copy(isActive = it.id == chosen) },
                        mixer = state.mixer.copy(selectedMicInputId = chosen)
                    )
                }
            }
        }
        viewModelScope.launch {
            routingManager.devices.collect { devices ->
                val activeId = routingManager.selectedDeviceId.value
                val remembered = routingManager.getPreferredOutput()
                val activeItem = devices.firstOrNull { it.id == activeId }

                if (remembered != null && activeItem != null) {
                    val prevKey = lastPreferredKey
                    val prevConnected = lastPreferredConnected
                    if (prevKey == remembered.stableKey && prevConnected != null && prevConnected != activeItem.isConnected) {
                        if (activeItem.isConnected) {
                            showBanner("Sortie « ${activeItem.name} » reconnectée")
                        } else {
                            showBanner("Sortie « ${activeItem.name} » déconnectée (mémorisée)")
                        }
                    }
                    lastPreferredKey = remembered.stableKey
                    lastPreferredConnected = activeItem.isConnected
                }

                _uiState.update { state ->
                    val effectiveRemembered = remembered ?: state.savedOutputDevice
                    val validEnabled = if (state.settings.phoneOutputEnabled) {
                        if (activeId != null && devices.any { it.id == activeId }) {
                            setOf(activeId)
                        } else {
                            state.mixer.enabledOutputDeviceIds
                                .filter { id -> devices.any { it.id == id } }
                                .toSet()
                                .ifEmpty { activeId?.let { setOf(it) } ?: emptySet() }
                        }
                    } else {
                        emptySet()
                    }
                    state.copy(
                        outputDevices = devices,
                        selectedOutputDeviceId = activeId,
                        savedOutputDevice = effectiveRemembered,
                        mixer = state.mixer.copy(enabledOutputDeviceIds = validEnabled)
                    )
                }
                val activeInfo = routingManager.getAudioDeviceInfo(activeId)
                playerEngine.setPreferredOutputDevice(activeInfo)
                externalStreamRelay.setPreferredOutputDevice(activeInfo)
                jingleEngine.setPreferredOutputDevice(activeInfo)
            }
        }
    }

    private fun observeJingles() {
        viewModelScope.launch {
            jingleEngine.playbackState.collect { jState ->
                _uiState.update {
                    it.copy(
                        activeJingleIds = jState.activeIds,
                        jingleProgressById = jState.progressById
                    )
                }
            }
        }
    }

    private fun observePlayerMedia() {
        viewModelScope.launch {
            playerEngine.nowPlaying.collect { info ->
                val state = _uiState.value
                if (state.activeSource == AudioSourceType.LOCAL_FILES) {
                    _uiState.update { it.copy(nowPlaying = info) }
                    refreshFormattedMetadata(forceSend = false)
                    localPcmDecoder.setPaused(!info.isPlaying)
                }

                if (state.activeSource == AudioSourceType.LOCAL_FILES &&
                    state.talkState == TalkState.ARMED_END_OF_TRACK &&
                    state.settings.leadTimeSeconds > 0 &&
                    info.isPlaying &&
                    info.durationMs > 6000L &&
                    info.remainingMs in 1..(state.settings.leadTimeSeconds * 1000L)
                ) {
                    armedViaTrackEnd = true
                    triggerLiveMicrophoneNow(
                        useFade = state.settings.duckingFadeEnabled,
                        voiceOver = false
                    )
                }
            }
        }
    }

    private fun observeExternalRelayState() {
        viewModelScope.launch {
            externalStreamRelay.state.collect { relay ->
                val state = _uiState.value
                if (state.activeSource == AudioSourceType.EXTERNAL_STREAM) {
                    _uiState.update { cur ->
                        cur.copy(
                            nowPlaying = cur.nowPlaying.copy(
                                isPlaying = relay.isPlaying,
                                isBuffering = relay.isBuffering,
                                sourceApp = if (relay.stationHeader.isNotBlank()) relay.stationHeader else "Relais Flux",
                                title = relay.title.ifBlank { cur.nowPlaying.title },
                                artist = relay.artist.ifBlank { cur.nowPlaying.artist }
                            )
                        )
                    }
                }
            }
        }
    }

    private fun observeMicTelemetry() {
        viewModelScope.launch {
            micEngine.telemetry.collect { mic ->
                _uiState.update { state ->
                    state.copy(
                        telemetry = state.telemetry.copy(
                            micLevelNormalized = if (state.mixer.micMuted || state.mixer.masterMuted) 0f else mic.levelNormalized,
                            micDb = if (state.mixer.micMuted || state.mixer.masterMuted) -60f else mic.levelDb,
                            micElapsedMs = mic.elapsedMs
                        )
                    )
                }
                if (mic.error != null) showBanner(mic.error)
            }
        }
    }

    private fun observeTranscription() {
        viewModelScope.launch {
            speechEngine.state.collect { tState ->
                _uiState.update { it.copy(transcription = tState) }
            }
        }
    }

    private fun observeStreamEngine() {
        viewModelScope.launch {
            streamEngine.icecastState.collect { st ->
                _uiState.update { current ->
                    val onAir = st is ConnectionState.Live ||
                        current.localServerConnection is ConnectionState.Live ||
                        current.isPhoneBroadcastLive
                    current.copy(
                        icecastConnection = st,
                        isMasterOnAir = onAir,
                        telemetry = current.telemetry.copy(icecastConnected = st is ConnectionState.Live),
                        mixer = if (st is ConnectionState.Live) current.mixer.copy(webRadioOutputEnabled = true) else current.mixer
                    )
                }
                if (st is ConnectionState.Live) refreshFormattedMetadata(forceSend = true)
                updateForegroundServiceNotification()
            }
        }
        viewModelScope.launch {
            streamEngine.localServerState.collect { st ->
                _uiState.update { current ->
                    val onAir = st is ConnectionState.Live ||
                        current.icecastConnection is ConnectionState.Live ||
                        current.isPhoneBroadcastLive
                    current.copy(
                        localServerConnection = st,
                        isMasterOnAir = onAir,
                        mixer = if (st is ConnectionState.Live) current.mixer.copy(localWifiOutputEnabled = true) else current.mixer
                    )
                }
                if (st is ConnectionState.Live) refreshFormattedMetadata(forceSend = true)
                updateForegroundServiceNotification()
            }
        }
        viewModelScope.launch {
            streamEngine.bytesSent.collect { bytes ->
                _uiState.update { it.copy(telemetry = it.telemetry.copy(bytesSent = bytes)) }
            }
        }
        viewModelScope.launch {
            streamEngine.listenersCount.collect { count ->
                _uiState.update {
                    it.copy(
                        telemetry = it.telemetry.copy(
                            connectedListeners = count,
                            localListeners = count
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            streamEngine.activeCodecLabel.collect { label ->
                _uiState.update { it.copy(telemetry = it.telemetry.copy(activeCodecLabel = label)) }
            }
        }
        viewModelScope.launch {
            streamEngine.streamLog.collect { log ->
                _uiState.update { it.copy(telemetry = it.telemetry.copy(streamLog = log)) }
            }
        }
        viewModelScope.launch {
            streamEngine.localIp.collect { ip ->
                _uiState.update { it.copy(telemetry = it.telemetry.copy(localServerIp = ip)) }
            }
        }
        viewModelScope.launch {
            streamEngine.metadataStatus.collect { meta ->
                _uiState.update {
                    it.copy(
                        telemetry = it.telemetry.copy(
                            metadataSendStatus = meta.status,
                            metadataSendError = meta.isError,
                            lastMetadataSentAt = meta.sentAt
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            streamEngine.musicLevelNormalized.collect { level ->
                _uiState.update { state ->
                    state.copy(telemetry = state.telemetry.copy(musicLevelNormalized = level))
                }
            }
        }
        viewModelScope.launch {
            streamEngine.musicDb.collect { db ->
                _uiState.update { state ->
                    state.copy(telemetry = state.telemetry.copy(musicDb = db))
                }
            }
        }
    }

    private fun startMusicMeterTicker() {
        // Real PCM metering is pushed by WebradioStreamEngine; this job only decays idle meters to 0.
        musicEnergyJob = viewModelScope.launch {
            while (true) {
                streamEngine.decayMusicMeterIfIdle()
                delay(200L)
            }
        }
    }

    private fun startMetadataClockTicker() {
        metadataClockJob = viewModelScope.launch {
            while (true) {
                refreshFormattedMetadata(forceSend = false)
                delay(15_000L)
            }
        }
    }

    private fun refreshFormattedMetadata(forceSend: Boolean) {
        val state = _uiState.value
        val formatted = MetadataFormatter.format(
            template = state.settings.metadataTemplate,
            nowPlaying = state.nowPlaying,
            stationName = state.icecastConfig.stationName.ifBlank { state.localServerConfig.stationName },
            talkState = state.talkState,
            activeSource = state.activeSource
        )
        _uiState.update { it.copy(telemetry = it.telemetry.copy(formattedMetadata = formatted)) }

        val shouldSend = forceSend || formatted != lastMetadataSent
        if (shouldSend) {
            if (state.icecastConnection is ConnectionState.Live || state.localServerConnection is ConnectionState.Live) {
                lastMetadataSent = formatted
            }
            streamEngine.updateMetadata(
                formatted = formatted,
                title = state.nowPlaying.title,
                artist = state.nowPlaying.artist,
                isMicLive = state.talkState == TalkState.LIVE_MIC,
                sendToIcecast = state.settings.autoUpdateStreamMetadata,
                forcePush = forceSend
            )
            updateForegroundServiceNotification()
        }
    }

    fun sendMetadataNow() {
        val state = _uiState.value
        refreshFormattedMetadata(forceSend = true)
        streamEngine.forceSendCurrentMetadata(sendToIcecast = state.settings.autoUpdateStreamMetadata)
        if (state.icecastConnection is ConnectionState.Live || state.localServerConnection is ConnectionState.Live) {
            showBanner("Envoi des métadonnées demandé…")
        } else {
            showBanner("Activez Icecast ou Wi-Fi local pour diffuser les métadonnées")
        }
    }

    private fun applyMixerToEngines() {
        val state = _uiState.value
        val m = state.mixer
        val combinedMicGain = (m.micVolume * state.settings.micGain * m.masterVolume).coerceIn(0f, 2.5f)
        micEngine.setGain(combinedMicGain)
        micEngine.setMuted(m.micMuted || m.masterMuted)
        micEngine.setMonitorEnabled(state.settings.micMonitorEnabled)

        val localOutOn = state.settings.phoneOutputEnabled && m.enabledOutputDeviceIds.isNotEmpty()
        val effVol = m.effectiveVolumeFor(state.activeSource)
        playerEngine.setLocalOutputEnabled(localOutOn)
        playerEngine.setBaseVolume(effVol)
        localPcmDecoder.setVolume(
            if (state.isVoiceOverActive) effVol * state.settings.talkOverDuckVolume else effVol
        )
        externalStreamRelay.setLocalOutputEnabled(localOutOn)
        externalStreamRelay.setVolume(effVol)
        externalStreamRelay.setDuckMultiplier(
            if (state.isVoiceOverActive) state.settings.talkOverDuckVolume else 1.0f
        )
        jingleEngine.setLocalOutputEnabled(localOutOn)
        jingleEngine.setMasterJingleVolume(m.effectiveJingleVolume)
    }

    private fun updateMixer(persist: Boolean = true, transform: (MixerState) -> MixerState) {
        val updated = transform(_uiState.value.mixer)
        _uiState.update { it.copy(mixer = updated) }
        applyMixerToEngines()
        if (persist) viewModelScope.launch { repository.saveMixer(updated) }
    }

    // --- Talk mode & voice-over ---

    fun setTalkMode(mode: TalkMode) {
        _uiState.update { it.copy(talkMode = mode) }
        viewModelScope.launch { repository.saveTalkMode(mode) }
    }

    fun selectMicInput(deviceId: Int) {
        routingManager.selectInputDevice(deviceId)
        _uiState.update { state ->
            state.copy(
                inputDevices = state.inputDevices.map { it.copy(isActive = it.id == deviceId) },
                mixer = state.mixer.copy(selectedMicInputId = deviceId)
            )
        }
        val label = _uiState.value.inputDevices.firstOrNull { it.id == deviceId }?.name ?: "Micro mis à jour"
        showBanner("Entrée micro : $label")
    }

    fun setMicVolume(volume: Float) {
        updateMixer { it.copy(micVolume = volume.coerceIn(0f, 1.5f), micMuted = volume <= 0.01f) }
    }

    fun toggleMicMute() {
        updateMixer(persist = false) { it.copy(micMuted = !it.micMuted) }
    }

    fun toggleMusicSourceInMixer(source: AudioSourceType) {
        updateMixer { it.copy(enabledMusicSources = setOf(source)) }
        selectSource(source)
    }

    fun setMusicSourceVolume(source: AudioSourceType, volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        updateMixer {
            when (source) {
                AudioSourceType.LOCAL_FILES -> it.copy(localFilesVolume = v)
                AudioSourceType.EXTERNAL_STREAM -> it.copy(streamVolume = v)
            }
        }
    }

    fun toggleMusicMute() {
        updateMixer(persist = false) { it.copy(musicMuted = !it.musicMuted) }
    }

    fun setJingleVolume(volume: Float) {
        updateMixer { it.copy(jingleVolume = volume.coerceIn(0f, 1.5f), jingleMuted = volume <= 0.01f) }
    }

    fun toggleJingleMute() {
        updateMixer(persist = false) { it.copy(jingleMuted = !it.jingleMuted) }
    }

    fun setPhoneOutputEnabled(enabled: Boolean) {
        val currentState = _uiState.value
        val nextSettings = currentState.settings.copy(phoneOutputEnabled = enabled)
        val devices = currentState.outputDevices
        val targetId = currentState.selectedOutputDeviceId ?: devices.firstOrNull()?.id
        val nextSet = if (enabled) {
            targetId?.let { setOf(it) } ?: emptySet()
        } else {
            emptySet()
        }
        val info = if (enabled) {
            targetId?.let { routingManager.getAudioDeviceInfo(it) }
        } else {
            null
        }
        if (enabled) {
            playerEngine.setPreferredOutputDevice(info)
            externalStreamRelay.setPreferredOutputDevice(info)
            jingleEngine.setPreferredOutputDevice(info)
        }

        val networkLive = currentState.icecastConnection is ConnectionState.Live ||
            currentState.localServerConnection is ConnectionState.Live
        val nextPhoneLive = if (enabled) currentState.isPhoneBroadcastLive else false
        val nextOnAir = networkLive || nextPhoneLive

        _uiState.update {
            it.copy(
                settings = nextSettings,
                isPhoneBroadcastLive = nextPhoneLive,
                isMasterOnAir = nextOnAir,
                mixer = it.mixer.copy(enabledOutputDeviceIds = nextSet)
            )
        }
        applyMixerToEngines()
        if (!enabled) stopServiceIfIdle()
        viewModelScope.launch {
            repository.saveSettings(nextSettings)
            repository.saveMixer(_uiState.value.mixer)
        }
        val rememberedName = devices.firstOrNull { it.id == targetId }?.name
            ?: currentState.savedOutputDevice?.name
        val msg = when {
            enabled && rememberedName != null && info == null && devices.firstOrNull { it.id == targetId }?.isConnected == false ->
                "Sortie du téléphone activée ($rememberedName déconnecté, mémorisé)"
            enabled -> "Sortie du téléphone activée"
            else -> "Sortie du téléphone désactivée"
        }
        showBanner(msg)
    }

    fun toggleOutputDeviceInMixer(deviceId: Int) {
        val currentState = _uiState.value
        val current = currentState.mixer.enabledOutputDeviceIds
        val clickedItem = currentState.outputDevices.firstOrNull { it.id == deviceId }
        val disabling = current.contains(deviceId) && currentState.settings.phoneOutputEnabled
        val nextSet = if (disabling) emptySet() else setOf(deviceId)
        val nextSettings = currentState.settings.copy(phoneOutputEnabled = !disabling)
        val info = if (!disabling) {
            routingManager.selectDevice(deviceId)
        } else {
            null
        }
        val updatedSaved = routingManager.getPreferredOutput() ?: currentState.savedOutputDevice
        if (!disabling && updatedSaved != null) {
            lastPreferredKey = updatedSaved.stableKey
            lastPreferredConnected = clickedItem?.isConnected ?: (info != null)
        }
        if (!disabling) {
            playerEngine.setPreferredOutputDevice(info)
            externalStreamRelay.setPreferredOutputDevice(info)
            jingleEngine.setPreferredOutputDevice(info)
        }
        val networkLive = currentState.icecastConnection is ConnectionState.Live ||
            currentState.localServerConnection is ConnectionState.Live
        val nextPhoneLive = if (disabling) false else currentState.isPhoneBroadcastLive
        _uiState.update {
            it.copy(
                settings = nextSettings,
                savedOutputDevice = updatedSaved,
                selectedOutputDeviceId = if (disabling) it.selectedOutputDeviceId else deviceId,
                isPhoneBroadcastLive = nextPhoneLive,
                isMasterOnAir = networkLive || nextPhoneLive,
                mixer = it.mixer.copy(enabledOutputDeviceIds = nextSet)
            )
        }
        applyMixerToEngines()
        if (disabling) stopServiceIfIdle()
        viewModelScope.launch {
            repository.saveSettings(nextSettings)
            repository.saveMixer(_uiState.value.mixer)
            if (!disabling) {
                repository.savePreferredOutputDevice(updatedSaved)
            }
        }
        val name = clickedItem?.name ?: updatedSaved?.name ?: "Sortie audio"
        val message = when {
            disabling -> "Sortie « $name » désactivée (mémorisée)"
            clickedItem != null && !clickedItem.isConnected -> "Sortie « $name » mémorisée (déconnectée)"
            else -> "Sortie « $name » sélectionnée"
        }
        showBanner(message)
    }

    fun toggleWebRadioOutputInMixer() {
        toggleIcecastBroadcast()
    }

    fun toggleLocalWifiOutputInMixer() {
        toggleLocalServerBroadcast()
    }

    /**
     * One-tap Go Live / Stop from the Studio screen.
     * Starts only the broadcast targets selected in Settings > Diffusion.
     */
    fun toggleMasterBroadcast() {
        val state = _uiState.value
        val iceActive = state.icecastConnection is ConnectionState.Live ||
            state.icecastConnection is ConnectionState.Connecting
        val localActive = state.localServerConnection is ConnectionState.Live ||
            state.localServerConnection is ConnectionState.Connecting
        val phoneActive = state.isPhoneBroadcastLive

        if (iceActive || localActive || phoneActive) {
            streamEngine.stopIcecast()
            streamEngine.stopLocalServer()
            _uiState.update {
                it.copy(
                    isPhoneBroadcastLive = false,
                    isMasterOnAir = false
                )
            }
            updateMixer { it.copy(webRadioOutputEnabled = false, localWifiOutputEnabled = false) }
            stopServiceIfIdle()
            showBanner("Diffusion arrêtée")
            return
        }

        val wantLocal = state.settings.broadcastLocalWifiEnabled
        val wantIce = state.settings.broadcastIcecastEnabled
        val wantPhone = state.settings.phoneOutputEnabled
        val hasIcecastHost = state.icecastConfig.host.isNotBlank()

        if (!wantLocal && !wantIce && !wantPhone) {
            showBanner("Sélectionnez une sortie dans Réglages > Diffusion")
            return
        }
        if (wantIce && !hasIcecastHost && !wantLocal && !wantPhone) {
            showBanner("Configurez l'adresse du serveur Icecast dans Réglages > Diffusion")
            return
        }

        val startLocal = wantLocal
        val startIce = wantIce && hasIcecastHost
        val startPhone = wantPhone

        if (startLocal) {
            updateMixer { it.copy(localWifiOutputEnabled = true) }
            streamEngine.startLocalServer(state.localServerConfig)
        }
        if (startIce) {
            updateMixer { it.copy(webRadioOutputEnabled = true) }
            streamEngine.startIcecast(state.icecastConfig)
        }
        if (startPhone) {
            _uiState.update { it.copy(isPhoneBroadcastLive = true, isMasterOnAir = true) }
            applyMixerToEngines()
        }
        startForegroundService()

        val startedLabels = buildList {
            if (startLocal) add("Wi-Fi")
            if (startIce) add("Webradio")
            if (startPhone) add("Téléphone")
        }
        val message = when {
            wantIce && !hasIcecastHost -> "Diffusion lancée (${startedLabels.joinToString(" + ")}) — Icecast non configuré"
            else -> "Diffusion lancée (${startedLabels.joinToString(" + ")})"
        }
        showBanner(message)
    }

    fun openLocalStreamInBrowser() {
        val cfg = _uiState.value.localServerConfig
        val ip = _uiState.value.telemetry.localServerIp ?: "127.0.0.1"
        val tokenSuffix = if (cfg.requireAuth && cfg.authToken.isNotBlank()) {
            "?token=${Uri.encode(cfg.authToken)}"
        } else ""
        val url = "http://$ip:${cfg.port}$tokenSuffix"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext.startActivity(intent) }
            .onFailure { showBanner("Ouvrez $url dans votre navigateur") }
    }

    fun setMasterVolume(volume: Float) {
        updateMixer { it.copy(masterVolume = volume.coerceIn(0f, 1f), masterMuted = volume <= 0.01f) }
    }

    fun toggleMasterMute() {
        updateMixer(persist = false) { it.copy(masterMuted = !it.masterMuted) }
    }

    fun refreshPermissions() {
        val hasMic = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else true
        routingManager.refreshDevices()
        streamEngine.refreshLocalIp()
        _uiState.update {
            it.copy(
                hasMicPermission = hasMic,
                hasBluetoothPermission = hasBt
            )
        }
    }

    fun selectTab(tab: StudioTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectSource(source: AudioSourceType) {
        if (_uiState.value.activeSource == source) return
        if (source == AudioSourceType.EXTERNAL_STREAM) {
            playerEngine.stop()
            localPcmDecoder.stop()
        } else {
            externalStreamRelay.stop()
        }
        _uiState.update {
            it.copy(
                activeSource = source,
                nowPlaying = playerEngine.nowPlaying.value.copy(sourceType = source),
                mixer = it.mixer.copy(enabledMusicSources = setOf(source))
            )
        }
        applyMixerToEngines()
        refreshFormattedMetadata(forceSend = false)
        viewModelScope.launch { repository.saveLastSource(source) }
    }

    fun openBluetoothSettings() = routingManager.openBluetoothSettings()

    fun openSoundSettings() = routingManager.openSoundSettings()

    // --- Local files & recursive folders ---

    fun addLocalAudioUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val newTracks = mutableListOf<AudioTrackItem>()
            for (uri in uris) {
                runCatching {
                    appContext.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                newTracks.add(playerEngine.extractLocalTrackMetadata(uri))
            }
            val updatedQueue = (_uiState.value.localQueue + newTracks).distinctBy { it.uriString }
            _uiState.update { it.copy(localQueue = updatedQueue) }
            repository.saveLocalQueue(updatedQueue)
            showBanner("${newTracks.size} fichier(s) ajouté(s)")
            if (_uiState.value.activeSource == AudioSourceType.LOCAL_FILES &&
                _uiState.value.currentLocalIndex == -1 && updatedQueue.isNotEmpty()
            ) {
                playLocalTrackAt(0)
            }
        }
    }

    fun addMusicFolder(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            _uiState.update { it.copy(isScanningFolders = true) }
            showBanner("Analyse du dossier et de ses sous-dossiers…")

            val result = FolderScanner.scanTree(appContext, treeUri)
            val updatedFolders = (_uiState.value.localFolders.filterNot { it.treeUriString == treeUri.toString() } + result.folder)
            val remainingTracks = _uiState.value.localQueue.filterNot { it.parentFolderUri == treeUri.toString() }
            val updatedQueue = (remainingTracks + result.tracks).distinctBy { it.uriString }

            _uiState.update {
                it.copy(
                    isScanningFolders = false,
                    localFolders = updatedFolders,
                    localQueue = updatedQueue
                )
            }
            repository.saveLocalFolders(updatedFolders)
            repository.saveLocalQueue(updatedQueue)

            val subTxt = if (result.folder.subfolderCount > 0) " (${result.folder.subfolderCount} sous-dossier(s))" else ""
            showBanner("${result.tracks.size} piste(s) trouvée(s) dans « ${result.folder.displayName} »$subTxt")

            if (_uiState.value.currentLocalIndex == -1 && updatedQueue.isNotEmpty()) {
                selectSource(AudioSourceType.LOCAL_FILES)
            }
        }
    }

    fun rescanFolder(folder: MusicFolderItem) {
        runCatching {
            addMusicFolder(Uri.parse(folder.treeUriString))
        }
    }

    fun removeFolder(folderId: String) {
        val folder = _uiState.value.localFolders.firstOrNull { it.id == folderId } ?: return
        val updatedFolders = _uiState.value.localFolders.filterNot { it.id == folderId }
        val updatedQueue = _uiState.value.localQueue.filterNot { it.parentFolderUri == folder.treeUriString }
        val currentTrackUri = _uiState.value.localQueue.getOrNull(_uiState.value.currentLocalIndex)?.uriString
        val newIndex = if (currentTrackUri != null) updatedQueue.indexOfFirst { it.uriString == currentTrackUri } else -1
        if (newIndex == -1 && _uiState.value.currentLocalIndex != -1) {
            playerEngine.stop()
            localPcmDecoder.stop()
        }
        _uiState.update {
            it.copy(localFolders = updatedFolders, localQueue = updatedQueue, currentLocalIndex = newIndex)
        }
        viewModelScope.launch {
            repository.saveLocalFolders(updatedFolders)
            repository.saveLocalQueue(updatedQueue)
        }
        showBanner("Dossier « ${folder.displayName} » retiré")
    }

    fun removeLocalTrack(trackId: String) {
        val state = _uiState.value
        val idx = state.localQueue.indexOfFirst { it.id == trackId }
        if (idx == -1) return
        val updated = state.localQueue.toMutableList().also { it.removeAt(idx) }
        val newIndex = when {
            updated.isEmpty() -> -1
            idx < state.currentLocalIndex -> state.currentLocalIndex - 1
            idx == state.currentLocalIndex -> {
                playerEngine.stop()
                localPcmDecoder.stop()
                -1
            }
            else -> state.currentLocalIndex
        }
        _uiState.update { it.copy(localQueue = updated, currentLocalIndex = newIndex) }
        viewModelScope.launch { repository.saveLocalQueue(updated) }
    }

    fun playLocalTrackAt(index: Int) {
        val queue = _uiState.value.localQueue
        if (index !in queue.indices) return
        val track = queue[index]
        if (_uiState.value.talkState == TalkState.LIVE_MIC && !_uiState.value.isVoiceOverActive) {
            micEngine.stop()
            _uiState.update { it.copy(talkState = TalkState.IDLE, isVoiceOverActive = false) }
        }
        externalStreamRelay.stop()
        streamEngine.clearMusicBuffer()
        _uiState.update {
            it.copy(
                activeSource = AudioSourceType.LOCAL_FILES,
                currentLocalIndex = index,
                nowPlaying = it.nowPlaying.copy(
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    sourceApp = "Fichier local",
                    sourceType = AudioSourceType.LOCAL_FILES,
                    trackId = track.id,
                    isBuffering = true
                ),
                mixer = it.mixer.copy(enabledMusicSources = setOf(AudioSourceType.LOCAL_FILES))
            )
        }
        applyMixerToEngines()
        playerEngine.playTrack(track)
        localPcmDecoder.start(track.uriString)
        viewModelScope.launch { repository.saveLastSource(AudioSourceType.LOCAL_FILES) }
        refreshFormattedMetadata(forceSend = true)
        updateForegroundServiceNotification()
    }

    fun addExternalStream(name: String, url: String, genre: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isBlank() || (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://"))) {
            showBanner("URL invalide : utilisez http:// ou https://")
            return
        }
        val item = AudioTrackItem(
            id = "stream_${System.currentTimeMillis()}",
            uriString = trimmedUrl,
            title = name.trim().ifBlank { "Radio ajoutée" },
            artist = genre.trim().ifBlank { "Webradio" },
            album = "En direct",
            sourceType = AudioSourceType.EXTERNAL_STREAM,
            genre = genre.trim()
        )
        val updated = listOf(item) + _uiState.value.savedStreams
        _uiState.update { it.copy(savedStreams = updated) }
        viewModelScope.launch { repository.saveExternalStreams(updated) }
        showBanner("« ${item.title} » ajoutée")
    }

    fun updateExternalStream(streamId: String, name: String, url: String, genre: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isBlank() || (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://"))) {
            showBanner("URL invalide : utilisez http:// ou https://")
            return
        }
        val current = _uiState.value.savedStreams.firstOrNull { it.id == streamId } ?: return
        val trimmedName = name.trim().ifBlank { current.title }
        val trimmedGenre = genre.trim()
        val updatedItem = current.copy(
            uriString = trimmedUrl,
            title = trimmedName,
            artist = trimmedGenre.ifBlank { "Webradio" },
            genre = trimmedGenre
        )
        val updatedList = _uiState.value.savedStreams.map { if (it.id == streamId) updatedItem else it }
        val isCurrent = _uiState.value.currentStreamId == streamId &&
            _uiState.value.activeSource == AudioSourceType.EXTERNAL_STREAM
        val urlChanged = current.uriString != trimmedUrl

        _uiState.update { state ->
            state.copy(
                savedStreams = updatedList,
                nowPlaying = if (isCurrent) {
                    state.nowPlaying.copy(
                        title = updatedItem.title,
                        artist = updatedItem.artist
                    )
                } else state.nowPlaying
            )
        }
        viewModelScope.launch { repository.saveExternalStreams(updatedList) }

        if (isCurrent) {
            if (urlChanged && _uiState.value.nowPlaying.isPlaying) {
                playExternalStream(updatedItem)
            } else {
                refreshFormattedMetadata(forceSend = true)
            }
        }
        showBanner("« ${updatedItem.title} » modifiée")
    }

    fun removeExternalStream(streamId: String) {
        val updated = _uiState.value.savedStreams.filterNot { it.id == streamId }
        val stopCurrent = _uiState.value.currentStreamId == streamId
        if (stopCurrent) {
            externalStreamRelay.stop()
            playerEngine.stop()
        }
        _uiState.update {
            it.copy(savedStreams = updated, currentStreamId = if (stopCurrent) null else it.currentStreamId)
        }
        viewModelScope.launch { repository.saveExternalStreams(updated) }
    }

    fun playExternalStream(stream: AudioTrackItem) {
        if (_uiState.value.talkState == TalkState.LIVE_MIC && !_uiState.value.isVoiceOverActive) {
            micEngine.stop()
        }
        localPcmDecoder.stop()
        playerEngine.stop()
        streamEngine.clearMusicBuffer()
        _uiState.update {
            it.copy(
                activeSource = AudioSourceType.EXTERNAL_STREAM,
                currentStreamId = stream.id,
                talkState = if (it.isVoiceOverActive) TalkState.LIVE_MIC else TalkState.IDLE,
                nowPlaying = it.nowPlaying.copy(
                    title = stream.title,
                    artist = stream.artist,
                    album = "En direct",
                    sourceApp = "Relais Flux",
                    durationMs = 0L,
                    positionMs = 0L,
                    isPlaying = false,
                    isBuffering = true,
                    sourceType = AudioSourceType.EXTERNAL_STREAM,
                    artworkBitmap = null,
                    trackId = stream.id
                ),
                mixer = it.mixer.copy(enabledMusicSources = setOf(AudioSourceType.EXTERNAL_STREAM))
            )
        }
        applyMixerToEngines()
        externalStreamRelay.start(stream.uriString, stream.title, stream.artist)
        viewModelScope.launch { repository.saveLastSource(AudioSourceType.EXTERNAL_STREAM) }
        refreshFormattedMetadata(forceSend = true)
        updateForegroundServiceNotification()
    }

    // --- Jingles / Soundboard ---

    fun addJingleUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val accents = JingleAccent.entries
            val existingCount = _uiState.value.jingles.size
            val added = mutableListOf<JingleItem>()
            uris.forEachIndexed { idx, uri ->
                runCatching {
                    appContext.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                val (name, durationMs) = jingleEngine.extractJingleMetadata(uri)
                added.add(
                    JingleItem(
                        id = "jingle_${System.currentTimeMillis()}_${idx}_${uri.toString().hashCode()}",
                        name = name,
                        uriString = uri.toString(),
                        durationMs = durationMs,
                        accent = accents[(existingCount + idx) % accents.size]
                    )
                )
            }
            val updated = (_uiState.value.jingles + added).distinctBy { it.uriString.ifBlank { it.id } }
            _uiState.update { it.copy(jingles = updated) }
            repository.saveJingles(updated)
            showBanner("${added.size} jingle(s) ajouté(s)")
        }
    }

    fun triggerJingle(jingle: JingleItem) {
        applyMixerToEngines()
        jingleEngine.triggerOrStop(jingle) { errMsg ->
            showBanner(errMsg)
        }
    }

    fun stopAllJingles() {
        jingleEngine.stopAll()
    }

    fun removeJingle(jingleId: String) {
        jingleEngine.evict(jingleId)
        val updated = _uiState.value.jingles.filterNot { it.id == jingleId }
        _uiState.update { it.copy(jingles = updated) }
        viewModelScope.launch { repository.saveJingles(updated) }
        showBanner("Jingle retiré")
    }

    fun renameJingle(jingleId: String, newName: String) {
        val trimmed = newName.trim().take(28)
        if (trimmed.isBlank()) return
        val updated = _uiState.value.jingles.map {
            if (it.id == jingleId) it.copy(name = trimmed) else it
        }
        _uiState.update { it.copy(jingles = updated) }
        viewModelScope.launch { repository.saveJingles(updated) }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        when (state.activeSource) {
            AudioSourceType.LOCAL_FILES -> {
                if (state.currentLocalIndex == -1 && state.localQueue.isNotEmpty()) playLocalTrackAt(0)
                else {
                    val playing = playerEngine.togglePlayPause()
                    localPcmDecoder.setPaused(!playing)
                }
            }
            AudioSourceType.EXTERNAL_STREAM -> {
                val relay = externalStreamRelay.state.value
                if (!relay.isActive) {
                    val target = state.savedStreams.firstOrNull { it.id == state.currentStreamId }
                        ?: state.savedStreams.firstOrNull()
                    if (target != null) playExternalStream(target)
                } else {
                    externalStreamRelay.setPaused(relay.isPlaying)
                }
            }
        }
    }

    fun skipNext() {
        val state = _uiState.value
        when (state.activeSource) {
            AudioSourceType.LOCAL_FILES -> {
                if (state.localQueue.isNotEmpty()) {
                    playLocalTrackAt((state.currentLocalIndex + 1) % state.localQueue.size)
                }
            }
            AudioSourceType.EXTERNAL_STREAM -> {
                if (state.savedStreams.isNotEmpty()) {
                    val idx = state.savedStreams.indexOfFirst { it.id == state.currentStreamId }
                    playExternalStream(state.savedStreams[(idx + 1) % state.savedStreams.size])
                }
            }
        }
    }

    fun skipPrevious() {
        val state = _uiState.value
        when (state.activeSource) {
            AudioSourceType.LOCAL_FILES -> {
                if (state.localQueue.isNotEmpty()) {
                    val prev = if (state.currentLocalIndex <= 0) state.localQueue.lastIndex else state.currentLocalIndex - 1
                    playLocalTrackAt(prev)
                }
            }
            AudioSourceType.EXTERNAL_STREAM -> {
                if (state.savedStreams.isNotEmpty()) {
                    val idx = state.savedStreams.indexOfFirst { it.id == state.currentStreamId }
                    val prevIdx = if (idx <= 0) state.savedStreams.lastIndex else idx - 1
                    playExternalStream(state.savedStreams[prevIdx])
                }
            }
        }
    }

    fun seekTo(positionMs: Long) {
        if (_uiState.value.activeSource == AudioSourceType.LOCAL_FILES) {
            playerEngine.seekTo(positionMs)
            localPcmDecoder.seekTo(positionMs)
        }
    }

    /**
     * Main talk button supporting BOTH:
     * - TalkMode.VOICE_OVER: speak immediately OVER the music (music gently ducked!)
     * - TalkMode.END_OF_TRACK: wait for end of track, pause, speak, resume next song!
     */
    fun onMainTalkButtonPressed() {
        val state = _uiState.value
        when (state.talkState) {
            TalkState.IDLE -> {
                if (!state.hasMicPermission) {
                    showBanner("Autorisez le microphone pour parler")
                    return
                }
                if (state.talkMode == TalkMode.VOICE_OVER) {
                    armedViaTrackEnd = false
                    triggerLiveMicrophoneNow(
                        useFade = true,
                        voiceOver = true
                    )
                } else {
                    val np = state.nowPlaying
                    val isTrackActive = np.isPlaying && np.durationMs > 0L
                    if (isTrackActive) {
                        armedViaTrackEnd = false
                        _uiState.update { it.copy(talkState = TalkState.ARMED_END_OF_TRACK) }
                        showBanner("Votre micro s'ouvrira à la fin du titre")
                    } else {
                        armedViaTrackEnd = false
                        triggerLiveMicrophoneNow(
                            useFade = state.settings.duckingFadeEnabled,
                            voiceOver = false
                        )
                    }
                }
            }
            TalkState.ARMED_END_OF_TRACK -> {
                armedViaTrackEnd = false
                _uiState.update { it.copy(talkState = TalkState.IDLE) }
                showBanner("Prise de parole annulée")
            }
            TalkState.LIVE_MIC -> endLiveMicrophoneAndResumeMusic()
            TalkState.RESUMING -> Unit
        }
    }

    /**
     * Instant Talk-Over button (speak right over the music without stopping it!).
     */
    fun triggerVoiceOverNow() {
        val state = _uiState.value
        if (!state.hasMicPermission) {
            showBanner("Autorisez le microphone pour parler sur la musique")
            return
        }
        if (state.talkState == TalkState.LIVE_MIC) {
            endLiveMicrophoneAndResumeMusic()
            return
        }
        armedViaTrackEnd = false
        triggerLiveMicrophoneNow(useFade = true, voiceOver = true)
    }

    /**
     * Instant cut button (pause music and talk solo).
     */
    fun triggerInstantTalk() {
        val state = _uiState.value
        if (!state.hasMicPermission) {
            showBanner("Autorisez le microphone pour parler en direct")
            return
        }
        if (state.talkState == TalkState.LIVE_MIC) {
            endLiveMicrophoneAndResumeMusic()
            return
        }
        armedViaTrackEnd = false
        triggerLiveMicrophoneNow(
            useFade = state.settings.duckingFadeEnabled,
            voiceOver = false
        )
    }

    private fun handleLocalTrackEnded() {
        val state = _uiState.value
        if (state.talkState == TalkState.ARMED_END_OF_TRACK) {
            armedViaTrackEnd = true
            triggerLiveMicrophoneNow(useFade = false, voiceOver = false)
            return
        }
        if (state.settings.autoAdvancePlaylist && state.localQueue.isNotEmpty()) {
            playLocalTrackAt((state.currentLocalIndex + 1) % state.localQueue.size)
        } else {
            localPcmDecoder.stop()
        }
    }

    private fun triggerLiveMicrophoneNow(useFade: Boolean, voiceOver: Boolean) {
        val state = _uiState.value
        if (state.talkState == TalkState.LIVE_MIC) return
        _uiState.update { it.copy(isTransitioningCue = true) }

        val startMicBlock = {
            if (!voiceOver) requestAudioFocus()
            val outInfo = routingManager.getAudioDeviceInfo(_uiState.value.selectedOutputDeviceId)
            val inInfo = routingManager.getInputDeviceInfo(_uiState.value.mixer.selectedMicInputId)
            applyMixerToEngines()
            val started = micEngine.start(preferredOutput = outInfo, preferredInput = inInfo)
            val nextState = com.example.radio.MicStateTransitions.afterStartAttempt(started)
            if (!started) {
                if (!voiceOver) abandonAudioFocus()
                // Restore ducking/pause state cleanly when microphone fails to open
                when {
                    voiceOver && state.activeSource == AudioSourceType.LOCAL_FILES -> {
                        playerEngine.unduckAfterVoiceOver(state.settings.talkOverDuckVolume)
                    }
                    voiceOver && state.activeSource == AudioSourceType.EXTERNAL_STREAM -> {
                        externalStreamRelay.setDuckMultiplier(1.0f)
                    }
                    state.activeSource == AudioSourceType.EXTERNAL_STREAM -> externalStreamRelay.setPaused(false)
                    state.activeSource == AudioSourceType.LOCAL_FILES -> {
                        playerEngine.resumeAfterMicrophone(fade = false)
                        localPcmDecoder.setPaused(false)
                    }
                }
                _uiState.update {
                    it.copy(
                        talkState = nextState,
                        isVoiceOverActive = false,
                        isTransitioningCue = false
                    )
                }
                applyMixerToEngines()
                showBanner(micEngine.telemetry.value.error ?: "Impossible de démarrer le microphone")
            } else {
                _uiState.update {
                    it.copy(
                        talkState = nextState,
                        isVoiceOverActive = voiceOver,
                        isTransitioningCue = false
                    )
                }
                if (_uiState.value.settings.liveTranscriptionEnabled) {
                    speechEngine.start()
                }
                refreshFormattedMetadata(forceSend = true)
                updateForegroundServiceNotification()
                if (voiceOver) {
                    showBanner("Micro ouvert sur la musique (Voice-Over)")
                }
            }
        }

        if (voiceOver) {
            if (state.activeSource == AudioSourceType.LOCAL_FILES) {
                playerEngine.duckForVoiceOver(state.settings.talkOverDuckVolume)
                localPcmDecoder.setVolume(
                    state.mixer.effectiveVolumeFor(state.activeSource) * state.settings.talkOverDuckVolume
                )
            } else if (state.activeSource == AudioSourceType.EXTERNAL_STREAM) {
                externalStreamRelay.setDuckMultiplier(state.settings.talkOverDuckVolume)
            }
            startMicBlock()
        } else if (state.activeSource == AudioSourceType.EXTERNAL_STREAM) {
            externalStreamRelay.setPaused(true)
            startMicBlock()
        } else {
            localPcmDecoder.setPaused(true)
            playerEngine.pauseForMicrophone(fade = useFade) {
                startMicBlock()
            }
        }
    }

    private fun endLiveMicrophoneAndResumeMusic() {
        val state = _uiState.value
        val wasVoiceOver = state.isVoiceOverActive
        _uiState.update { it.copy(talkState = TalkState.RESUMING) }
        speechEngine.stop()
        micEngine.stop()

        if (wasVoiceOver) {
            viewModelScope.launch {
                if (state.activeSource == AudioSourceType.LOCAL_FILES) {
                    playerEngine.unduckAfterVoiceOver(state.settings.talkOverDuckVolume)
                } else if (state.activeSource == AudioSourceType.EXTERNAL_STREAM) {
                    externalStreamRelay.setDuckMultiplier(1.0f)
                }
                _uiState.update { it.copy(talkState = TalkState.IDLE, isVoiceOverActive = false) }
                applyMixerToEngines()
                showBanner("Musique remontée à plein volume")
                refreshFormattedMetadata(forceSend = true)
                updateForegroundServiceNotification()
            }
            return
        }

        abandonAudioFocus()
        viewModelScope.launch {
            delay(state.settings.resumeDelayMs.toLong())
            val current = _uiState.value
            val wasEndOfTrack = armedViaTrackEnd
            armedViaTrackEnd = false

            when (current.activeSource) {
                AudioSourceType.LOCAL_FILES -> {
                    if (wasEndOfTrack && current.localQueue.isNotEmpty()) {
                        val nextIdx = (current.currentLocalIndex + 1) % current.localQueue.size
                        val nextTrack = current.localQueue[nextIdx]
                        _uiState.update { it.copy(currentLocalIndex = nextIdx, talkState = TalkState.IDLE) }
                        playerEngine.playTrack(nextTrack)
                        localPcmDecoder.start(nextTrack.uriString)
                    } else {
                        playerEngine.resumeAfterMicrophone(fade = current.settings.duckingFadeEnabled)
                        localPcmDecoder.setPaused(false)
                    }
                }
                AudioSourceType.EXTERNAL_STREAM -> {
                    externalStreamRelay.setPaused(false)
                }
            }

            _uiState.update { it.copy(talkState = TalkState.IDLE, isVoiceOverActive = false) }
            showBanner("Musique relancée")
            refreshFormattedMetadata(forceSend = true)
            updateForegroundServiceNotification()
        }
    }

    fun updateRadioIdentity(name: String, genre: String, description: String) {
        val nextIcecast = _uiState.value.icecastConfig.copy(
            stationName = name,
            stationGenre = genre,
            stationDescription = description
        )
        val nextLocal = _uiState.value.localServerConfig.copy(stationName = name)
        _uiState.update {
            it.copy(
                icecastConfig = nextIcecast,
                localServerConfig = nextLocal
            )
        }
        viewModelScope.launch {
            repository.saveIcecastConfig(nextIcecast)
            repository.saveLocalServerConfig(nextLocal)
        }
        refreshFormattedMetadata(forceSend = false)
        updateForegroundServiceNotification()
    }

    fun updateIcecastConfig(config: IcecastConfig) {
        _uiState.update { it.copy(icecastConfig = config) }
        viewModelScope.launch { repository.saveIcecastConfig(config) }
        refreshFormattedMetadata(forceSend = false)
    }

    fun toggleIcecastBroadcast() {
        val current = _uiState.value.icecastConnection
        if (current is ConnectionState.Live || current is ConnectionState.Connecting) {
            streamEngine.stopIcecast()
            updateMixer { it.copy(webRadioOutputEnabled = false) }
            showBanner("Diffusion webradio arrêtée")
            stopServiceIfIdle()
        } else {
            updateMixer { it.copy(webRadioOutputEnabled = true) }
            streamEngine.startIcecast(_uiState.value.icecastConfig)
            startForegroundService()
        }
    }

    fun updateLocalServerConfig(config: LocalServerConfig) {
        _uiState.update { it.copy(localServerConfig = config) }
        viewModelScope.launch { repository.saveLocalServerConfig(config) }
    }

    fun toggleLocalServerBroadcast() {
        val current = _uiState.value.localServerConnection
        if (current is ConnectionState.Live || current is ConnectionState.Connecting) {
            streamEngine.stopLocalServer()
            updateMixer { it.copy(localWifiOutputEnabled = false) }
            showBanner("Serveur Wi-Fi arrêté")
            stopServiceIfIdle()
        } else {
            updateMixer { it.copy(localWifiOutputEnabled = true) }
            streamEngine.startLocalServer(_uiState.value.localServerConfig)
            startForegroundService()
        }
    }

    fun stopAllBroadcast() {
        speechEngine.stop()
        micEngine.stop()
        jingleEngine.stopAll()
        localPcmDecoder.stop()
        externalStreamRelay.stop()
        playerEngine.stop()
        streamEngine.clearJingleBuffer()
        streamEngine.stopAll()
        abandonAudioFocus()
        _uiState.update {
            it.copy(
                talkState = TalkState.IDLE,
                isVoiceOverActive = false,
                isPhoneBroadcastLive = false,
                isMasterOnAir = false,
                mixer = it.mixer.copy(webRadioOutputEnabled = false, localWifiOutputEnabled = false)
            )
        }
        RadioBroadcastService.stop(appContext)
        showBanner("Diffusion arrêtée")
    }

    fun updateSettings(settings: RadioSettings) {
        val prevTranscription = _uiState.value.settings.liveTranscriptionEnabled
        _uiState.update { it.copy(settings = settings) }
        if (prevTranscription != settings.liveTranscriptionEnabled) {
            if (settings.liveTranscriptionEnabled && _uiState.value.talkState == TalkState.LIVE_MIC) {
                speechEngine.start()
            } else if (!settings.liveTranscriptionEnabled) {
                speechEngine.stop()
            }
        }
        applyMixerToEngines()
        refreshFormattedMetadata(forceSend = true)
        viewModelScope.launch { repository.saveSettings(settings) }
    }

    fun setLiveTranscriptionEnabled(enabled: Boolean) {
        val next = _uiState.value.settings.copy(liveTranscriptionEnabled = enabled)
        updateSettings(next)
        showBanner(if (enabled) "Transcription en direct activée" else "Transcription désactivée")
    }

    fun clearTranscription() {
        speechEngine.clear()
    }

    fun retryTranscription() {
        if (_uiState.value.talkState == TalkState.LIVE_MIC && _uiState.value.settings.liveTranscriptionEnabled) {
            speechEngine.retry()
        }
    }

    fun updatePrompterConfig(config: PrompterConfig) {
        val prev = _uiState.value.prompter
        _uiState.update { it.copy(prompter = config) }
        streamEngine.setPrompterSecurity(config.requireAuth, config.authToken)
        if (config.sourceMode == PrompterSourceMode.LOCAL) {
            streamEngine.updatePrompterText(config.localText)
        } else {
            val combined = _uiState.value.prompterNetwork.messages.joinToString("\n\n") { it.text }
            streamEngine.updatePrompterText(combined)
        }
        viewModelScope.launch { repository.savePrompter(config) }
        if (prev.enabled != config.enabled ||
            prev.sourceMode != config.sourceMode ||
            prev.networkUrl != config.networkUrl ||
            prev.networkPollSeconds != config.networkPollSeconds ||
            prev.requireAuth != config.requireAuth ||
            prev.authToken != config.authToken
        ) {
            if (prev.networkUrl != config.networkUrl) {
                lastPolledRawPrompterText = null
            }
            restartPrompterPolling()
        }
    }

    fun togglePrompterEnabled(enabled: Boolean) {
        updatePrompterConfig(_uiState.value.prompter.copy(enabled = enabled))
    }

    fun refreshPrompterFromNetwork(manual: Boolean = false) {
        val cfg = _uiState.value.prompter
        val url = cfg.networkUrl.trim()
        if (url.isBlank()) {
            if (manual) showBanner("Saisissez une URL réseau pour le prompteur")
            return
        }
        val bearerToken = cfg.authToken.takeIf { cfg.requireAuth && it.isNotBlank() }
        viewModelScope.launch {
            _uiState.update {
                it.copy(prompterNetwork = it.prompterNetwork.copy(isFetching = true, errorMessage = null))
            }
            val result = PrompterNetworkClient.fetch(url, authToken = bearerToken)
            result.onSuccess { text ->
                val cleaned = text.trim()
                val shouldEnqueue = cleaned.isNotBlank() && (manual || cleaned != lastPolledRawPrompterText)
                if (shouldEnqueue) {
                    val time = enqueuePrompterMessage(cleaned, "URL distante")
                    lastPolledRawPrompterText = cleaned
                    if (manual && time != null) showBanner("Message ajouté au prompteur ($time)")
                } else {
                    val time = formatNowTime()
                    _uiState.update { cur ->
                        cur.copy(
                            prompterNetwork = cur.prompterNetwork.copy(
                                isFetching = false,
                                lastSyncedAt = time,
                                errorMessage = null
                            )
                        )
                    }
                    if (manual) showBanner("Aucun nouveau texte à ajouter")
                }
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Échec de récupération du prompteur"
                _uiState.update { cur ->
                    cur.copy(
                        prompterNetwork = cur.prompterNetwork.copy(
                            isFetching = false,
                            errorMessage = msg
                        )
                    )
                }
                if (manual) showBanner(msg)
            }
        }
    }

    private fun enqueuePrompterMessage(rawText: String, sourceLabel: String): String? {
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
        _uiState.update { cur ->
            val nextMessages = (cur.prompterNetwork.messages + item).takeLast(50)
            val combined = nextMessages.joinToString("\n\n") { it.text }
            combinedForServer = combined
            cur.copy(
                prompterNetwork = cur.prompterNetwork.copy(
                    receivedText = combined,
                    messages = nextMessages,
                    isFetching = false,
                    lastSyncedAt = time,
                    lastSourceLabel = sourceLabel,
                    errorMessage = null
                )
            )
        }
        if (_uiState.value.prompter.sourceMode == PrompterSourceMode.NETWORK) {
            streamEngine.updatePrompterText(combinedForServer)
        }
        return time
    }

    fun advancePrompterQueue() {
        var combinedForServer = ""
        var changed = false
        _uiState.update { cur ->
            val current = cur.prompterNetwork.messages
            if (current.isEmpty()) return@update cur
            val next = current.drop(1)
            val combined = next.joinToString("\n\n") { it.text }
            combinedForServer = combined
            changed = true
            cur.copy(
                prompterNetwork = cur.prompterNetwork.copy(
                    receivedText = combined,
                    messages = next
                )
            )
        }
        if (changed && _uiState.value.prompter.sourceMode == PrompterSourceMode.NETWORK) {
            streamEngine.updatePrompterText(combinedForServer)
        }
    }

    fun clearPrompterQueue() {
        lastPolledRawPrompterText = null
        _uiState.update { cur ->
            cur.copy(
                prompterNetwork = cur.prompterNetwork.copy(
                    receivedText = "",
                    messages = emptyList(),
                    errorMessage = null
                )
            )
        }
        if (_uiState.value.prompter.sourceMode == PrompterSourceMode.NETWORK) {
            streamEngine.updatePrompterText("")
        }
        showBanner("File du prompteur vidée")
    }

    private fun restartPrompterPolling() {
        prompterPollJob?.cancel()
        val cfg = _uiState.value.prompter
        if (!cfg.enabled || cfg.sourceMode != PrompterSourceMode.NETWORK) return
        val url = cfg.networkUrl.trim()
        if (url.isBlank()) return

        prompterPollJob = viewModelScope.launch {
            refreshPrompterFromNetwork(manual = false)
            val interval = cfg.networkPollSeconds
            if (interval > 0) {
                while (true) {
                    delay(interval * 1000L)
                    val cur = _uiState.value.prompter
                    if (!cur.enabled || cur.sourceMode != PrompterSourceMode.NETWORK || cur.networkUrl.isBlank()) break
                    refreshPrompterFromNetwork(manual = false)
                }
            }
        }
    }

    private fun formatNowTime(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    fun dismissBanner() {
        bannerJob?.cancel()
        _uiState.update { it.copy(lastStatusBanner = null) }
    }

    fun notify(message: String) {
        showBanner(message)
    }

    private fun showBanner(message: String) {
        bannerJob?.cancel()
        _uiState.update { it.copy(lastStatusBanner = message) }
        bannerJob = viewModelScope.launch {
            delay(3600L)
            _uiState.update { it.copy(lastStatusBanner = null) }
        }
    }

    private fun startForegroundService() {
        val state = _uiState.value
        val actuallyLive = state.icecastConnection is ConnectionState.Live ||
            state.localServerConnection is ConnectionState.Live ||
            state.isPhoneBroadcastLive ||
            state.talkState == TalkState.LIVE_MIC
        val subtitle = state.telemetry.formattedMetadata.ifBlank {
            if (state.talkState == TalkState.LIVE_MIC) "Micro ouvert" else state.nowPlaying.title
        }
        RadioBroadcastService.startOrUpdate(
            context = appContext,
            title = if (actuallyLive) "OnAir — EN DIRECT" else "OnAir — Connexion…",
            subtitle = subtitle,
            micActive = state.talkState == TalkState.LIVE_MIC && state.hasMicPermission
        )
    }

    private fun updateForegroundServiceNotification() {
        val state = _uiState.value
        if (state.isMasterOnAir || state.isPhoneBroadcastLive || state.talkState == TalkState.LIVE_MIC) {
            startForegroundService()
        }
    }

    private fun stopServiceIfIdle() {
        val state = _uiState.value
        if (state.icecastConnection !is ConnectionState.Live &&
            state.icecastConnection !is ConnectionState.Connecting &&
            state.localServerConnection !is ConnectionState.Live &&
            state.localServerConnection !is ConnectionState.Connecting &&
            !state.isPhoneBroadcastLive &&
            state.talkState != TalkState.LIVE_MIC
        ) {
            RadioBroadcastService.stop(appContext)
        }
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            focusRequest = req
            runCatching { audioManager?.requestAudioFocus(req) }
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { audioManager?.abandonAudioFocusRequest(it) } }
            focusRequest = null
        }
    }

    override fun onCleared() {
        musicEnergyJob?.cancel()
        metadataClockJob?.cancel()
        prompterPollJob?.cancel()
        bannerJob?.cancel()
        speechEngine.release()
        // Do NOT stop live engines here: RadioBroadcastService owns their lifecycle while on air.
        engines.onExternalRelayMetadata = null
        engines.onExternalRelayError = null
        engines.onLocalTrackCompleted = null
        engines.onPlaybackError = null
        engines.onPrompterTextReceived = null
        RadioBroadcastService.onStopRequested = null
        super.onCleared()
    }
}
