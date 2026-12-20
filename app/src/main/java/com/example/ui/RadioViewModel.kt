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
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.RadioPreferencesRepository
import com.example.model.AudioSourceType
import com.example.model.AudioTrackItem
import com.example.model.ConnectionState
import com.example.model.IcecastConfig
import com.example.model.LocalServerConfig
import com.example.model.MixerState
import com.example.model.MusicFolderItem
import com.example.model.RadioSettings
import com.example.model.RadioUiState
import com.example.model.StudioTab
import com.example.model.TalkMode
import com.example.model.TalkState
import com.example.radio.AudioRoutingManager
import com.example.radio.ExternalMediaBridge
import com.example.radio.ExternalStreamPcmRelay
import com.example.radio.FolderScanner
import com.example.radio.LocalPcmDecoder
import com.example.radio.MetadataFormatter
import com.example.radio.MicrophoneEngine
import com.example.radio.RadioBroadcastService
import com.example.radio.RadioPlayerEngine
import com.example.radio.WebradioStreamEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

class RadioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = RadioPreferencesRepository(appContext)
    private val routingManager = AudioRoutingManager(appContext)
    private val streamEngine = WebradioStreamEngine(appContext)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    private val micEngine = MicrophoneEngine { data, len ->
        streamEngine.pushMicPcmBytes(data, len)
    }

    private val localPcmDecoder = LocalPcmDecoder(appContext) { samples, count ->
        streamEngine.pushMusicPcmShorts(samples, count)
    }

    private val externalStreamRelay = ExternalStreamPcmRelay(
        onPcmFrame = { samples, count ->
            streamEngine.pushMusicPcmShorts(samples, count)
        },
        onMetadataUpdate = { title, artist ->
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
        },
        onError = { msg ->
            viewModelScope.launch { showBanner(msg) }
        }
    )

    private val playerEngine = RadioPlayerEngine(
        context = appContext,
        onTrackCompleted = { handleLocalTrackEnded() },
        onPlaybackError = { msg -> showBanner(msg) }
    )

    private val _uiState = MutableStateFlow(RadioUiState())
    val uiState: StateFlow<RadioUiState> = _uiState.asStateFlow()

    private var armedExternalTrackId: String = ""
    private var armedViaTrackEnd: Boolean = false
    private var bannerJob: Job? = null
    private var musicEnergyJob: Job? = null
    private var metadataClockJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null
    private var lastMetadataSent: String = ""

    init {
        RadioBroadcastService.onStopRequested = {
            viewModelScope.launch { stopAllBroadcast() }
        }

        routingManager.start()
        streamEngine.refreshLocalIp()
        refreshPermissions()

        viewModelScope.launch {
            val saved = repository.stateFlow.first()
            _uiState.update { state ->
                val defaultOutSet = state.selectedOutputDeviceId?.let { setOf(it) } ?: emptySet()
                state.copy(
                    icecastConfig = saved.icecastConfig,
                    localServerConfig = saved.localServerConfig,
                    settings = saved.settings,
                    mixer = saved.mixer.copy(
                        selectedMicInputId = state.inputDevices.firstOrNull { it.isActive }?.id,
                        enabledOutputDeviceIds = if (saved.mixer.enabledOutputDeviceIds.isEmpty()) defaultOutSet else saved.mixer.enabledOutputDeviceIds
                    ),
                    localFolders = saved.localFolders,
                    localQueue = saved.localQueue,
                    savedStreams = saved.savedStreams,
                    activeSource = saved.lastSource,
                    talkMode = saved.talkMode
                )
            }
            applyMixerToEngines()
            refreshFormattedMetadata(forceSend = false)
        }

        observeRouting()
        observeExternalMedia()
        observePlayerMedia()
        observeExternalRelayState()
        observeMicTelemetry()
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
                _uiState.update { state ->
                    val validEnabled = state.mixer.enabledOutputDeviceIds
                        .filter { id -> devices.any { it.id == id } }
                        .toSet()
                        .ifEmpty { activeId?.let { setOf(it) } ?: emptySet() }
                    state.copy(
                        outputDevices = devices,
                        selectedOutputDeviceId = activeId,
                        mixer = state.mixer.copy(enabledOutputDeviceIds = validEnabled)
                    )
                }
                val activeInfo = routingManager.getAudioDeviceInfo(activeId)
                playerEngine.setPreferredOutputDevice(activeInfo)
                externalStreamRelay.setPreferredOutputDevice(activeInfo)
            }
        }
    }

    private fun observeExternalMedia() {
        viewModelScope.launch {
            ExternalMediaBridge.nowPlaying.collect { extInfo ->
                val state = _uiState.value
                if (state.activeSource == AudioSourceType.DEVICE_MEDIA &&
                    (state.talkState != TalkState.LIVE_MIC || state.isVoiceOverActive)
                ) {
                    _uiState.update { it.copy(nowPlaying = extInfo) }
                    refreshFormattedMetadata(forceSend = false)
                }

                if (state.activeSource == AudioSourceType.DEVICE_MEDIA &&
                    state.talkState == TalkState.ARMED_END_OF_TRACK
                ) {
                    val leadMs = state.settings.leadTimeSeconds * 1000L
                    val trackChanged = armedExternalTrackId.isNotBlank() &&
                        extInfo.trackId.isNotBlank() &&
                        extInfo.trackId != armedExternalTrackId
                    val nearEnd = extInfo.durationMs > 5000L &&
                        extInfo.positionMs > 1000L &&
                        extInfo.remainingMs <= leadMs
                    val stoppedPlaying = !extInfo.isPlaying && !extInfo.isBuffering &&
                        armedExternalTrackId.isNotBlank()

                    if (trackChanged || nearEnd || stoppedPlaying) {
                        armedViaTrackEnd = true
                        triggerLiveMicrophoneNow(pauseExternal = true, useFade = false, voiceOver = false)
                    }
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
                        pauseExternal = false,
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

    private fun observeStreamEngine() {
        viewModelScope.launch {
            streamEngine.icecastState.collect { st ->
                _uiState.update { current ->
                    val onAir = st is ConnectionState.Live || current.localServerConnection is ConnectionState.Live
                    current.copy(
                        icecastConnection = st,
                        isMasterOnAir = onAir,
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
                    val onAir = st is ConnectionState.Live || current.icecastConnection is ConnectionState.Live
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
                _uiState.update { it.copy(telemetry = it.telemetry.copy(connectedListeners = count)) }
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
    }

    private fun startMusicMeterTicker() {
        musicEnergyJob = viewModelScope.launch {
            var phase = 0f
            while (true) {
                val state = _uiState.value
                val musicActive = state.nowPlaying.isPlaying &&
                    (state.talkState != TalkState.LIVE_MIC || state.isVoiceOverActive)
                val baseGain = state.mixer.effectiveVolumeFor(state.activeSource)
                val gainFactor = if (state.isVoiceOverActive) baseGain * state.settings.talkOverDuckVolume else baseGain
                val target = if (musicActive && gainFactor > 0.01f) {
                    phase += 0.45f
                    val base = 0.56f + 0.2f * sin(phase) + 0.14f * cos(phase * 1.7f)
                    (base * gainFactor).coerceIn(0.08f, 0.96f)
                } else {
                    0f
                }
                _uiState.update { it.copy(telemetry = it.telemetry.copy(musicLevelNormalized = target)) }
                delay(110L)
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

        val localOutOn = m.enabledOutputDeviceIds.isNotEmpty()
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
        val current = _uiState.value.mixer.enabledMusicSources
        val nextSet = if (current.contains(source)) {
            if (current.size > 1) current - source else current
        } else {
            current + source
        }
        updateMixer { it.copy(enabledMusicSources = nextSet) }
        if (!current.contains(source)) selectSource(source)
        else if (_uiState.value.activeSource == source && nextSet.isNotEmpty()) selectSource(nextSet.first())
    }

    fun setMusicSourceVolume(source: AudioSourceType, volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        updateMixer {
            when (source) {
                AudioSourceType.DEVICE_MEDIA -> it.copy(deviceMusicVolume = v)
                AudioSourceType.LOCAL_FILES -> it.copy(localFilesVolume = v)
                AudioSourceType.EXTERNAL_STREAM -> it.copy(streamVolume = v)
            }
        }
    }

    fun toggleMusicMute() {
        updateMixer(persist = false) { it.copy(musicMuted = !it.musicMuted) }
    }

    fun toggleOutputDeviceInMixer(deviceId: Int) {
        val current = _uiState.value.mixer.enabledOutputDeviceIds
        val nextSet = if (current.contains(deviceId)) {
            if (current.size > 1 || _uiState.value.mixer.webRadioOutputEnabled || _uiState.value.mixer.localWifiOutputEnabled) {
                current - deviceId
            } else current
        } else {
            current + deviceId
        }
        val activeTarget = if (nextSet.contains(deviceId)) deviceId else nextSet.firstOrNull() ?: deviceId
        val info = routingManager.selectDevice(activeTarget)
        playerEngine.setPreferredOutputDevice(info)
        externalStreamRelay.setPreferredOutputDevice(info)
        updateMixer { it.copy(enabledOutputDeviceIds = nextSet) }
        val name = _uiState.value.outputDevices.firstOrNull { it.id == deviceId }?.name ?: "Sortie audio"
        val verb = if (nextSet.contains(deviceId)) "activée" else "désactivée"
        showBanner("Sortie « $name » $verb")
    }

    fun toggleWebRadioOutputInMixer() {
        val enable = !_uiState.value.mixer.webRadioOutputEnabled
        updateMixer { it.copy(webRadioOutputEnabled = enable) }
        if (enable) {
            streamEngine.startIcecast(_uiState.value.icecastConfig)
            startForegroundService()
        } else {
            streamEngine.stopIcecast()
            stopServiceIfIdle()
        }
    }

    fun toggleLocalWifiOutputInMixer() {
        val enable = !_uiState.value.mixer.localWifiOutputEnabled
        updateMixer { it.copy(localWifiOutputEnabled = enable) }
        if (enable) {
            streamEngine.startLocalServer(_uiState.value.localServerConfig)
            startForegroundService()
        } else {
            streamEngine.stopLocalServer()
            stopServiceIfIdle()
        }
    }

    fun openLocalStreamInBrowser() {
        val port = _uiState.value.localServerConfig.port
        val ip = _uiState.value.telemetry.localServerIp ?: "127.0.0.1"
        val url = "http://$ip:$port"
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
        val hasNotif = ExternalMediaBridge.hasNotificationListenerPermission(appContext)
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
                hasNotificationAccess = hasNotif,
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
        if (source == AudioSourceType.DEVICE_MEDIA) {
            playerEngine.stop()
            localPcmDecoder.stop()
            externalStreamRelay.stop()
            streamEngine.clearMusicBuffer()
            _uiState.update {
                it.copy(
                    activeSource = source,
                    nowPlaying = ExternalMediaBridge.nowPlaying.value,
                    mixer = it.mixer.copy(enabledMusicSources = it.mixer.enabledMusicSources + source)
                )
            }
        } else {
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
                    mixer = it.mixer.copy(enabledMusicSources = it.mixer.enabledMusicSources + source)
                )
            }
        }
        applyMixerToEngines()
        refreshFormattedMetadata(forceSend = false)
        viewModelScope.launch { repository.saveLastSource(source) }
    }

    fun openNotificationListenerSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext.startActivity(intent) }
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
                mixer = it.mixer.copy(enabledMusicSources = it.mixer.enabledMusicSources + AudioSourceType.LOCAL_FILES)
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
                mixer = it.mixer.copy(enabledMusicSources = it.mixer.enabledMusicSources + AudioSourceType.EXTERNAL_STREAM)
            )
        }
        applyMixerToEngines()
        externalStreamRelay.start(stream.uriString, stream.title, stream.artist)
        viewModelScope.launch { repository.saveLastSource(AudioSourceType.EXTERNAL_STREAM) }
        refreshFormattedMetadata(forceSend = true)
        updateForegroundServiceNotification()
    }

    fun togglePlayPause() {
        val state = _uiState.value
        when (state.activeSource) {
            AudioSourceType.DEVICE_MEDIA -> {
                if (state.nowPlaying.isPlaying) ExternalMediaBridge.pauseExternal()
                else ExternalMediaBridge.playExternal()
            }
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
            AudioSourceType.DEVICE_MEDIA -> ExternalMediaBridge.skipNextExternal()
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
            AudioSourceType.DEVICE_MEDIA -> ExternalMediaBridge.skipPreviousExternal()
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
                        pauseExternal = false,
                        useFade = true,
                        voiceOver = true
                    )
                } else {
                    val np = state.nowPlaying
                    val isTrackActive = np.isPlaying && (np.durationMs > 0L || state.activeSource == AudioSourceType.DEVICE_MEDIA)
                    if (isTrackActive) {
                        armedExternalTrackId = np.trackId
                        armedViaTrackEnd = false
                        _uiState.update { it.copy(talkState = TalkState.ARMED_END_OF_TRACK) }
                        showBanner("Votre micro s'ouvrira à la fin du titre")
                    } else {
                        armedViaTrackEnd = false
                        triggerLiveMicrophoneNow(
                            pauseExternal = state.activeSource == AudioSourceType.DEVICE_MEDIA,
                            useFade = state.settings.duckingFadeEnabled,
                            voiceOver = false
                        )
                    }
                }
            }
            TalkState.ARMED_END_OF_TRACK -> {
                armedExternalTrackId = ""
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
        triggerLiveMicrophoneNow(pauseExternal = false, useFade = true, voiceOver = true)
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
            pauseExternal = state.activeSource == AudioSourceType.DEVICE_MEDIA,
            useFade = state.settings.duckingFadeEnabled,
            voiceOver = false
        )
    }

    private fun handleLocalTrackEnded() {
        val state = _uiState.value
        if (state.talkState == TalkState.ARMED_END_OF_TRACK) {
            armedViaTrackEnd = true
            triggerLiveMicrophoneNow(pauseExternal = false, useFade = false, voiceOver = false)
            return
        }
        if (state.settings.autoAdvancePlaylist && state.localQueue.isNotEmpty()) {
            playLocalTrackAt((state.currentLocalIndex + 1) % state.localQueue.size)
        } else {
            localPcmDecoder.stop()
        }
    }

    private fun triggerLiveMicrophoneNow(pauseExternal: Boolean, useFade: Boolean, voiceOver: Boolean) {
        val state = _uiState.value
        if (state.talkState == TalkState.LIVE_MIC) return
        _uiState.update { it.copy(isTransitioningCue = true) }

        val startMicBlock = {
            if (!voiceOver) requestAudioFocus()
            val outInfo = routingManager.getAudioDeviceInfo(_uiState.value.selectedOutputDeviceId)
            val inInfo = routingManager.getInputDeviceInfo(_uiState.value.mixer.selectedMicInputId)
            _uiState.update {
                it.copy(
                    talkState = TalkState.LIVE_MIC,
                    isVoiceOverActive = voiceOver,
                    isTransitioningCue = false
                )
            }
            applyMixerToEngines()
            micEngine.start(preferredOutput = outInfo, preferredInput = inInfo)
            refreshFormattedMetadata(forceSend = true)
            updateForegroundServiceNotification()
            if (voiceOver) {
                showBanner("Micro ouvert sur la musique (Voice-Over)")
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
        } else if (pauseExternal) {
            ExternalMediaBridge.pauseExternal()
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
            armedExternalTrackId = ""

            when (current.activeSource) {
                AudioSourceType.DEVICE_MEDIA -> ExternalMediaBridge.playExternal()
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
        micEngine.stop()
        localPcmDecoder.stop()
        externalStreamRelay.stop()
        playerEngine.stop()
        streamEngine.stopAll()
        abandonAudioFocus()
        _uiState.update { it.copy(talkState = TalkState.IDLE, isVoiceOverActive = false, isMasterOnAir = false) }
        RadioBroadcastService.stop(appContext)
        showBanner("Diffusion arrêtée")
    }

    fun updateSettings(settings: RadioSettings) {
        _uiState.update { it.copy(settings = settings) }
        applyMixerToEngines()
        refreshFormattedMetadata(forceSend = true)
        viewModelScope.launch { repository.saveSettings(settings) }
    }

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
        val subtitle = state.telemetry.formattedMetadata.ifBlank {
            if (state.talkState == TalkState.LIVE_MIC) "Micro ouvert" else state.nowPlaying.title
        }
        RadioBroadcastService.startOrUpdate(
            context = appContext,
            title = "OnAir — EN DIRECT",
            subtitle = subtitle,
            micActive = state.talkState == TalkState.LIVE_MIC && state.hasMicPermission
        )
    }

    private fun updateForegroundServiceNotification() {
        val state = _uiState.value
        if (state.isMasterOnAir || state.talkState == TalkState.LIVE_MIC) {
            startForegroundService()
        }
    }

    private fun stopServiceIfIdle() {
        val state = _uiState.value
        if (state.icecastConnection !is ConnectionState.Live &&
            state.localServerConnection !is ConnectionState.Live &&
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
        bannerJob?.cancel()
        micEngine.stop()
        localPcmDecoder.stop()
        externalStreamRelay.stop()
        playerEngine.release()
        streamEngine.stopAll()
        routingManager.stop()
        RadioBroadcastService.onStopRequested = null
        super.onCleared()
    }
}
