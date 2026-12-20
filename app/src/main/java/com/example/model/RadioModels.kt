package com.example.model

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable

enum class StudioTab(val label: String) {
    STUDIO("Studio"),
    MIXEUR("Mixeur"),
    MUSIQUE("Musique"),
    REGLAGES("Réglages")
}

enum class AudioSourceType(val label: String, val shortLabel: String, val description: String) {
    DEVICE_MEDIA(
        label = "Musique du téléphone",
        shortLabel = "Téléphone",
        description = "Spotify, Deezer, YouTube Music, VLC…"
    ),
    LOCAL_FILES(
        label = "Mes fichiers audio",
        shortLabel = "Fichiers",
        description = "Dossiers & sous-dossiers MP3, WAV, FLAC…"
    ),
    EXTERNAL_STREAM(
        label = "Webradio / Flux externe",
        shortLabel = "Flux",
        description = "Relais d'une autre radio en direct"
    )
}

enum class TalkMode(val label: String, val shortLabel: String) {
    END_OF_TRACK("À la fin du titre", "Fin du titre"),
    VOICE_OVER("Sur la musique (ducking)", "Voice-Over")
}

enum class TalkState {
    /** Music plays freely, microphone is closed. */
    IDLE,
    /** Host pressed Talk: waiting for the end of the current track to open the mic. */
    ARMED_END_OF_TRACK,
    /** Microphone is live on air (music paused OR ducked underneath if Voice-Over). */
    LIVE_MIC,
    /** Brief transition restoring music after voice break. */
    RESUMING
}

enum class BroadcastOutputMode(val label: String) {
    DEVICE_OUTPUT("Bluetooth / Filaire"),
    WEBRADIO_ICECAST("Webradio (Icecast)"),
    LOCAL_SERVER("Serveur Wi-Fi local")
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class Live(val endpoint: String, val startedAtMs: Long) : ConnectionState
    data class Error(val message: String) : ConnectionState
}

@Immutable
data class InputDeviceItem(
    val id: Int,
    val name: String,
    val categoryLabel: String,
    val deviceType: Int,
    val isBuiltIn: Boolean = false,
    val isBluetooth: Boolean = false,
    val isWired: Boolean = false,
    val isUsb: Boolean = false,
    val isActive: Boolean = false
)

@Immutable
data class OutputDeviceItem(
    val id: Int,
    val name: String,
    val categoryLabel: String,
    val deviceType: Int,
    val isBluetooth: Boolean = false,
    val isWired: Boolean = false,
    val isUsb: Boolean = false,
    val isSpeaker: Boolean = false,
    val isActive: Boolean = false
)

@Immutable
data class MusicFolderItem(
    val id: String,
    val treeUriString: String,
    val displayName: String,
    val trackCount: Int = 0,
    val subfolderCount: Int = 0
)

@Immutable
data class MixerState(
    val selectedMicInputId: Int? = null,
    val micVolume: Float = 1.0f,
    val micMuted: Boolean = false,
    val enabledMusicSources: Set<AudioSourceType> = setOf(AudioSourceType.DEVICE_MEDIA),
    val deviceMusicVolume: Float = 1.0f,
    val localFilesVolume: Float = 1.0f,
    val streamVolume: Float = 1.0f,
    val musicMuted: Boolean = false,
    val enabledOutputDeviceIds: Set<Int> = emptySet(),
    val webRadioOutputEnabled: Boolean = false,
    val localWifiOutputEnabled: Boolean = false,
    val masterVolume: Float = 1.0f,
    val masterMuted: Boolean = false
) {
    fun volumeFor(source: AudioSourceType): Float = when (source) {
        AudioSourceType.DEVICE_MEDIA -> deviceMusicVolume
        AudioSourceType.LOCAL_FILES -> localFilesVolume
        AudioSourceType.EXTERNAL_STREAM -> streamVolume
    }

    fun effectiveVolumeFor(source: AudioSourceType): Float {
        if (masterMuted || musicMuted) return 0f
        if (!enabledMusicSources.contains(source)) return 0f
        return (volumeFor(source) * masterVolume).coerceIn(0f, 1f)
    }

    val totalActiveOutputsCount: Int
        get() = enabledOutputDeviceIds.size +
            (if (webRadioOutputEnabled) 1 else 0) +
            (if (localWifiOutputEnabled) 1 else 0)
}

@Immutable
data class AudioTrackItem(
    val id: String,
    val uriString: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val sourceType: AudioSourceType = AudioSourceType.LOCAL_FILES,
    val genre: String = "",
    val bitrateHint: Int = 128,
    val folderPath: String = "",
    val parentFolderUri: String = ""
)

@Immutable
data class NowPlayingInfo(
    val title: String = "Aucun titre en cours",
    val artist: String = "Lancez une musique ou choisissez une source",
    val album: String = "",
    val sourceApp: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val sourceType: AudioSourceType = AudioSourceType.DEVICE_MEDIA,
    val artworkBitmap: Bitmap? = null,
    val trackId: String = ""
) {
    val remainingMs: Long
        get() = if (durationMs > positionMs) durationMs - positionMs else 0L

    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

@Immutable
data class IcecastConfig(
    val host: String = "stream.onair.radio",
    val port: Int = 8000,
    val mountPoint: String = "/live",
    val username: String = "source",
    val password: String = "",
    val bitrateKbps: Int = 128,
    val stationName: String = "OnAir",
    val stationGenre: String = "Hits / Electro / Live",
    val stationDescription: String = "Diffusion en direct depuis OnAir Mobile",
    val isPublic: Boolean = false,
    val useSsl: Boolean = false
)

@Immutable
data class LocalServerConfig(
    val port: Int = 8080,
    val stationName: String = "OnAir Local"
)

@Immutable
data class RadioSettings(
    val autoAdvancePlaylist: Boolean = true,
    val leadTimeSeconds: Int = 1,
    val duckingFadeEnabled: Boolean = true,
    val talkOverDuckVolume: Float = 0.22f,
    val resumeDelayMs: Int = 400,
    val micMonitorEnabled: Boolean = false,
    val micGain: Float = 1.0f,
    val autoUpdateStreamMetadata: Boolean = true,
    val metadataTemplate: String = "{radio} • {artiste} - {titre} ({heure})",
    val keepScreenOnWhileLive: Boolean = true
)

@Immutable
data class BroadcastTelemetry(
    val bytesSent: Long = 0L,
    val connectedListeners: Int = 0,
    val micLevelNormalized: Float = 0f,
    val micDb: Float = -60f,
    val musicLevelNormalized: Float = 0f,
    val micElapsedMs: Long = 0L,
    val localServerIp: String? = null,
    val streamLog: String = "Prêt à diffuser",
    val formattedMetadata: String = "OnAir",
    val metadataSendStatus: String = "En attente de diffusion",
    val metadataSendError: Boolean = false,
    val lastMetadataSentAt: String = ""
)

@Immutable
data class SemVerChange(
    val version: String,
    val date: String,
    val typeLabel: String,
    val summary: String,
    val details: List<String>
)

@Immutable
data class SemVerEvaluation(
    val versionName: String,
    val versionCode: Int,
    val appId: String,
    val majorJustification: String,
    val minorJustification: String,
    val patchJustification: String,
    val changelog: List<SemVerChange>
)

@Immutable
data class RadioUiState(
    val selectedTab: StudioTab = StudioTab.STUDIO,
    val activeSource: AudioSourceType = AudioSourceType.DEVICE_MEDIA,
    val activeBroadcastModes: Set<BroadcastOutputMode> = setOf(BroadcastOutputMode.DEVICE_OUTPUT),
    val mixer: MixerState = MixerState(),
    val talkState: TalkState = TalkState.IDLE,
    val isVoiceOverActive: Boolean = false,
    val talkMode: TalkMode = TalkMode.VOICE_OVER,
    val nowPlaying: NowPlayingInfo = NowPlayingInfo(),
    val localFolders: List<MusicFolderItem> = emptyList(),
    val isScanningFolders: Boolean = false,
    val localQueue: List<AudioTrackItem> = emptyList(),
    val currentLocalIndex: Int = -1,
    val savedStreams: List<AudioTrackItem> = emptyList(),
    val currentStreamId: String? = null,
    val inputDevices: List<InputDeviceItem> = emptyList(),
    val outputDevices: List<OutputDeviceItem> = emptyList(),
    val selectedOutputDeviceId: Int? = null,
    val icecastConfig: IcecastConfig = IcecastConfig(),
    val localServerConfig: LocalServerConfig = LocalServerConfig(),
    val icecastConnection: ConnectionState = ConnectionState.Disconnected,
    val localServerConnection: ConnectionState = ConnectionState.Disconnected,
    val isMasterOnAir: Boolean = false,
    val telemetry: BroadcastTelemetry = BroadcastTelemetry(),
    val settings: RadioSettings = RadioSettings(),
    val hasNotificationAccess: Boolean = false,
    val hasMicPermission: Boolean = false,
    val hasBluetoothPermission: Boolean = true,
    val isTransitioningCue: Boolean = false,
    val lastStatusBanner: String? = null,
    val semVerInfo: SemVerEvaluation = defaultSemVerInfo()
)

fun defaultSemVerInfo(): SemVerEvaluation = SemVerEvaluation(
    versionName = "1.3.0",
    versionCode = 4,
    appId = "fr.galaxie.radio",
    majorJustification = "1 — Données, playlists et réglages Icecast/Wi-Fi 100 % rétrocompatibles (même identifiant d'application).",
    minorJustification = "3 — Identité OnAir (#8C935D) avec icône tour radio adaptative, relais PCM temps réel des flux externes vers la radio (avec lecture des métadonnées ICY entrantes) et envoi des métadonnées ICY en ligne sur le flux Wi-Fi local.",
    patchJustification = "0 — Livraison groupée intégrant aussi les correctifs de l'envoi Icecast2 (en-têtes Host:port, encodage %20, lecture de réponse HTTP et diagnostic d'envoi).",
    changelog = listOf(
        SemVerChange(
            version = "1.3.0",
            date = "Déc. 2026",
            typeLabel = "ONAIR & FIX FLUX / MÉTADONNÉES",
            summary = "Identité OnAir, relais audio des flux vers la radio & métadonnées ICY/Icecast réparées",
            details = listOf(
                "Relais flux externes corrigé : décodage HTTP/HTTPS en temps réel vers le mixeur radio (Icecast & Wi-Fi local) au lieu de la seule sortie du téléphone",
                "Lecture automatique des titres en direct (StreamTitle ICY) depuis le flux externe relayé",
                "Métadonnées Icecast2 réparées : en-têtes Host:port et User-Agent, encodage URL %20, lecture de la réponse serveur, envoi dès la connexion et statut de livraison visible",
                "Métadonnées ICY en ligne (icy-metaint) ajoutées sur le serveur Wi-Fi local pour les lecteurs radio (VLC, Winamp, etc.)",
                "Nouvelle identité visuelle OnAir, couleur principale #8C935D et icône adaptative tour radio sur fond sombre"
            )
        ),
        SemVerChange(
            version = "1.2.0",
            date = "Déc. 2026",
            typeLabel = "NOUVEAUTÉS & FIX WI-FI",
            summary = "Voice-Over, Wi-Fi local réparé, dossiers récursifs & métadonnées",
            details = listOf(
                "Mode Voice-Over : parlez en même temps que la musique avec atténuation douce automatique (ducking réglable)",
                "Flux Wi-Fi local corrigé : pompe audio PCM continue 44.1 kHz + décodage temps réel des fichiers locaux mixés avec le micro",
                "Détection IP Wi-Fi fiable via ConnectivityManager + bouton Tester l'écoute dans le navigateur",
                "Ajout de dossiers de musique avec scan récursif de tous les sous-dossiers (SAF sans permission large)",
                "Métadonnées personnalisées avec variables dynamiques : {titre}, {artiste}, {heure}, {date}, {album}, {radio}, {source}"
            )
        ),
        SemVerChange(
            version = "1.1.0",
            date = "Déc. 2026",
            typeLabel = "NOUVEAUTÉS & ERGONOMIE",
            summary = "Mixeur de sources avec menus déroulants & interface épurée",
            details = listOf(
                "Onglet Mixeur avec 3 menus déroulants : Entrée micro, Musique (multi-choix) et Sorties (multi-choix)",
                "Raccourcis de mixage intégrés sur l'écran Studio",
                "Sélection du vrai micro matériel + volumes indépendants et Master"
            )
        ),
        SemVerChange(
            version = "1.0.0",
            date = "Déc. 2026",
            typeLabel = "RELEASE INITIALE",
            summary = "Création complète de Galaxie Radio (fr.galaxie.radio)",
            details = listOf(
                "Studio avec affichage en direct, prise de parole fin de titre, fichiers locaux, flux externes et Icecast2"
            )
        )
    )
)

fun defaultPresetStreams(): List<AudioTrackItem> = listOf(
    AudioTrackItem(
        id = "preset_fip",
        uriString = "https://icecast.radiofrance.fr/fip-midfi.mp3",
        title = "FIP",
        artist = "Radio France — Éclectique",
        album = "Flux direct",
        sourceType = AudioSourceType.EXTERNAL_STREAM,
        genre = "Éclectique",
        bitrateHint = 128
    ),
    AudioTrackItem(
        id = "preset_inter",
        uriString = "https://icecast.radiofrance.fr/franceinter-midfi.mp3",
        title = "France Inter",
        artist = "Radio France — Généraliste",
        album = "Flux direct",
        sourceType = AudioSourceType.EXTERNAL_STREAM,
        genre = "Info / Culture",
        bitrateHint = 128
    ),
    AudioTrackItem(
        id = "preset_nova",
        uriString = "https://novazz.ice.infomaniak.ch/novazz-128.mp3",
        title = "Radio Nova",
        artist = "Le Grand Mix",
        album = "Flux direct",
        sourceType = AudioSourceType.EXTERNAL_STREAM,
        genre = "Groove / Indie",
        bitrateHint = 128
    ),
    AudioTrackItem(
        id = "preset_mouv",
        uriString = "https://icecast.radiofrance.fr/mouv-midfi.mp3",
        title = "Mouv'",
        artist = "Radio France — Hip-Hop & Urbain",
        album = "Flux direct",
        sourceType = AudioSourceType.EXTERNAL_STREAM,
        genre = "Hip-Hop",
        bitrateHint = 128
    )
)
