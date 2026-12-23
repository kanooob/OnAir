package com.example.model

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable

enum class StudioTab(val label: String) {
    STUDIO("Studio"),
    MIXEUR("Mixeur"),
    MUSIQUE("Sons"),
    REGLAGES("Réglages")
}

enum class SettingsSection(val title: String) {
    HOME("Réglages"),
    IDENTITY("Identité de la radio"),
    BROADCAST("Diffusion de la radio"),
    MICROPHONE("Micro")
}

enum class AudioSourceType(val label: String, val shortLabel: String, val description: String) {
    LOCAL_FILES(
        label = "Mes fichiers audio",
        shortLabel = "Fichiers",
        description = "Dossiers & sous-dossiers MP3, WAV, FLAC, M4A…"
    ),
    EXTERNAL_STREAM(
        label = "Webradio / Flux externe",
        shortLabel = "Flux",
        description = "Relais audio d'une autre radio en direct (audio + ICY)"
    )
}

enum class JingleAccent(val label: String) {
    OLIVE("Olive"),
    CRIMSON("Rouge"),
    AMBER("Ambre"),
    EMERALD("Vert")
}

@Immutable
data class JingleItem(
    val id: String,
    val name: String,
    val uriString: String = "",
    val builtinEffect: String = "",
    val durationMs: Long = 0L,
    val accent: JingleAccent = JingleAccent.AMBER,
    val volume: Float = 1.0f
) {
    val isBuiltin: Boolean get() = builtinEffect.isNotBlank()
}

fun defaultPresetJingles(): List<JingleItem> = listOf(
    JingleItem(
        id = "jingle_builtin_top",
        name = "Top horaire",
        builtinEffect = "TOP_HOUR",
        durationMs = 2400L,
        accent = JingleAccent.CRIMSON
    ),
    JingleItem(
        id = "jingle_builtin_intro",
        name = "Intro studio",
        builtinEffect = "INTRO_CHIME",
        durationMs = 2100L,
        accent = JingleAccent.OLIVE
    ),
    JingleItem(
        id = "jingle_builtin_whoosh",
        name = "Transition",
        builtinEffect = "TRANSITION_SWEEP",
        durationMs = 1100L,
        accent = JingleAccent.AMBER
    ),
    JingleItem(
        id = "jingle_builtin_sting",
        name = "Fin flash",
        builtinEffect = "OUTRO_STING",
        durationMs = 1600L,
        accent = JingleAccent.EMERALD
    )
)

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

fun outputDeviceStableKey(deviceType: Int, name: String): String =
    "${deviceType}_${name.trim().lowercase()}"

@Immutable
data class SavedOutputDevice(
    val id: Int = -1,
    val stableKey: String,
    val name: String,
    val categoryLabel: String,
    val deviceType: Int,
    val isBluetooth: Boolean = false,
    val isWired: Boolean = false,
    val isUsb: Boolean = false,
    val isSpeaker: Boolean = false
) {
    fun toDisconnectedItem(displayId: Int, isActive: Boolean): OutputDeviceItem =
        OutputDeviceItem(
            id = displayId,
            name = name,
            categoryLabel = categoryLabel,
            deviceType = deviceType,
            isBluetooth = isBluetooth,
            isWired = isWired,
            isUsb = isUsb,
            isSpeaker = isSpeaker,
            isActive = isActive,
            isConnected = false,
            stableKey = stableKey
        )
}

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
    val isActive: Boolean = false,
    val isConnected: Boolean = true,
    val stableKey: String = outputDeviceStableKey(deviceType, name)
) {
    fun toSaved(): SavedOutputDevice = SavedOutputDevice(
        id = id,
        stableKey = stableKey,
        name = name,
        categoryLabel = categoryLabel,
        deviceType = deviceType,
        isBluetooth = isBluetooth,
        isWired = isWired,
        isUsb = isUsb,
        isSpeaker = isSpeaker
    )
}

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
    val selectedMicInputIds: Set<Int> = emptySet(),
    val micVolume: Float = 1.0f,
    val micMuted: Boolean = false,
    val enabledMusicSources: Set<AudioSourceType> = setOf(AudioSourceType.LOCAL_FILES),
    val localFilesVolume: Float = 1.0f,
    val streamVolume: Float = 1.0f,
    val musicMuted: Boolean = false,
    val jingleVolume: Float = 1.0f,
    val jingleMuted: Boolean = false,
    val enabledOutputDeviceIds: Set<Int> = emptySet(),
    val webRadioOutputEnabled: Boolean = false,
    val localWifiOutputEnabled: Boolean = false,
    val masterVolume: Float = 1.0f,
    val masterMuted: Boolean = false
) {
    fun volumeFor(source: AudioSourceType): Float = when (source) {
        AudioSourceType.LOCAL_FILES -> localFilesVolume
        AudioSourceType.EXTERNAL_STREAM -> streamVolume
    }

    fun effectiveVolumeFor(source: AudioSourceType): Float {
        if (masterMuted || musicMuted) return 0f
        if (!enabledMusicSources.contains(source)) return 0f
        return (volumeFor(source) * masterVolume).coerceIn(0f, 1f)
    }

    val effectiveJingleVolume: Float
        get() = if (masterMuted || jingleMuted) 0f else (jingleVolume * masterVolume).coerceIn(0f, 1.5f)

    val totalActiveOutputsCount: Int
        get() = (if (enabledOutputDeviceIds.isNotEmpty()) 1 else 0) +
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
    val artist: String = "Choisissez un fichier audio ou une radio",
    val album: String = "",
    val sourceApp: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val sourceType: AudioSourceType = AudioSourceType.LOCAL_FILES,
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
    val host: String = "",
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
    val stationName: String = "OnAir Local",
    val localNetworkOnly: Boolean = true,
    val requireAuth: Boolean = false,
    val authToken: String = "",
    val maxClients: Int = 8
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
    val keepScreenOnWhileLive: Boolean = true,
    val broadcastLocalWifiEnabled: Boolean = true,
    val broadcastIcecastEnabled: Boolean = false,
    val phoneOutputEnabled: Boolean = true,
    val liveTranscriptionEnabled: Boolean = true
)

enum class PrompterSourceMode(val label: String) {
    LOCAL("Texte local"),
    NETWORK("Réseau")
}

enum class PrompterTextTone(val label: String) {
    IVORY("Ivoire"),
    OLIVE("Olive"),
    AMBER("Ambre")
}

@Immutable
data class PrompterConfig(
    val enabled: Boolean = false,
    val sourceMode: PrompterSourceMode = PrompterSourceMode.LOCAL,
    val localText: String = "",
    val networkUrl: String = "",
    val networkPollSeconds: Int = 10,
    val fontSizeSp: Float = 22f,
    val scrollSpeedPxPerSec: Float = 36f,
    val lineHeightMultiplier: Float = 1.45f,
    val mirrorHorizontal: Boolean = false,
    val showReadingGuide: Boolean = true,
    val alignCenter: Boolean = false,
    val textTone: PrompterTextTone = PrompterTextTone.IVORY,
    val requireAuth: Boolean = false,
    val authToken: String = ""
)

@Immutable
data class PrompterQueueItem(
    val id: Long,
    val text: String,
    val receivedAt: String,
    val sourceLabel: String
)

@Immutable
data class TranscriptionLine(
    val id: Long,
    val text: String,
    val timestampMs: Long
)

@Immutable
data class TranscriptionUiState(
    val isAvailable: Boolean = true,
    val isListening: Boolean = false,
    val isUsingOnDevice: Boolean = false,
    val engineLabel: String = "Peut passer par le service vocal Android",
    val partialText: String = "",
    val lines: List<TranscriptionLine> = emptyList(),
    val statusMessage: String = "Prêt",
    val errorMessage: String? = null
)

@Immutable
data class PrompterNetworkState(
    val receivedText: String = "",
    val messages: List<PrompterQueueItem> = emptyList(),
    val isFetching: Boolean = false,
    val lastSyncedAt: String = "",
    val lastSourceLabel: String = "",
    val errorMessage: String? = null
)

@Immutable
data class BroadcastTelemetry(
    val bytesSent: Long = 0L,
    val connectedListeners: Int = 0,
    val localListeners: Int = 0,
    val icecastConnected: Boolean = false,
    val activeCodecLabel: String = "AAC 128 kbps",
    val micLevelNormalized: Float = 0f,
    val micDb: Float = -60f,
    val musicLevelNormalized: Float = 0f,
    val musicDb: Float = -60f,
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
    val activeSource: AudioSourceType = AudioSourceType.LOCAL_FILES,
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
    val jingles: List<JingleItem> = defaultPresetJingles(),
    val activeJingleIds: Set<String> = emptySet(),
    val jingleProgressById: Map<String, Float> = emptyMap(),
    val inputDevices: List<InputDeviceItem> = emptyList(),
    val outputDevices: List<OutputDeviceItem> = emptyList(),
    val selectedOutputDeviceId: Int? = null,
    val savedOutputDevice: SavedOutputDevice? = null,
    val icecastConfig: IcecastConfig = IcecastConfig(),
    val localServerConfig: LocalServerConfig = LocalServerConfig(),
    val icecastConnection: ConnectionState = ConnectionState.Disconnected,
    val localServerConnection: ConnectionState = ConnectionState.Disconnected,
    val isPhoneBroadcastLive: Boolean = false,
    val isTestingOutput: Boolean = false,
    val isMasterOnAir: Boolean = false,
    val telemetry: BroadcastTelemetry = BroadcastTelemetry(),
    val settings: RadioSettings = RadioSettings(),
    val hasMicPermission: Boolean = false,
    val hasBluetoothPermission: Boolean = true,
    val isTransitioningCue: Boolean = false,
    val lastStatusBanner: String? = null,
    val transcription: TranscriptionUiState = TranscriptionUiState(),
    val prompter: PrompterConfig = PrompterConfig(),
    val prompterNetwork: PrompterNetworkState = PrompterNetworkState(),
    val semVerInfo: SemVerEvaluation = defaultSemVerInfo()
)

fun defaultSemVerInfo(): SemVerEvaluation = SemVerEvaluation(
    versionName = "1.7.1",
    versionCode = 10,
    appId = "fr.galaxie.radio",
    majorJustification = "1 — Données, playlists, réglages Icecast/Wi-Fi et contrats /stream & /status entièrement rétrocompatibles.",
    minorJustification = "7 — Périmètre fonctionnel identique à 1.7.0 (sécurité prompteur, transparence transcription et exécution dans le service foreground).",
    patchJustification = "1 — Correctifs ciblés : échappement JS du jeton prompteur, écriture non bloquante vers SpeechRecognizer, messages 429 dans la page web prompteur et continuité playlist/métadonnées dans BroadcastEngines après destruction de l'UI.",
    changelog = listOf(
        SemVerChange(
            version = "1.7.1",
            date = "Déc. 2026",
            typeLabel = "CORRECTIFS SÉCURITÉ & ARRIÈRE-PLAN",
            summary = "Échappement JS /prompter, pipe vocal non bloquant et relais playlist/métadonnées dans le service",
            details = listOf(
                "Prompteur web : lecture synchronisée du texte, échappement JS sécurisé (JSONObject.quote) des chemins/jetons et affichage du délai Retry-After sur réponse 429",
                "Transcription API 33+ : file bornée non bloquante et tâche IO dédiée vers SpeechRecognizer pour ne jamais bloquer la capture micro en direct",
                "BroadcastEngines : enchaînement automatique de la playlist locale, horloge métadonnées et relais ICY maintenus dans le service même si l'Activity/ViewModel est recréée"
            )
        ),
        SemVerChange(
            version = "1.7.0",
            date = "Déc. 2026",
            typeLabel = "SÉCURITÉ PROMPTEUR, TRANSCRIPTION & ARRIÈRE-PLAN",
            summary = "Contrôle strict /prompter, plafond 256 Ko, anti-bruteforce IP, étiquette vocale claire et continuité écran éteint",
            details = listOf(
                "/prompter et /promter renvoient 404 Not Found (GET et POST) lorsque le prompteur est désactivé dans les réglages",
                "Texte cumulé du prompteur plafonné à 256 Ko (troncature propre par le début, respect UTF-8 et retours à la ligne) en cohérence avec la file de 50 messages",
                "Limitation de tentatives par IP (délai progressif puis blocage temporaire exponentiel 429 Retry-After) et avertissements ambre dans le Studio et les Réglages quand le prompteur local est ouvert sans mot de passe",
                "Transcription : priorité au moteur local hors ligne lorsqu'il est disponible et mention explicite « Peut passer par le service vocal Android » en mode repli",
                "Transcription vocale et polling réseau du prompteur hébergés dans RadioBroadcastService / BroadcastEngines (survivent à onCleared), verrous PARTIAL_WAKE_LOCK et WifiLock actifs pendant la diffusion et horloge monotone elapsedRealtime pour le décodeur local"
            )
        ),
        SemVerChange(
            version = "1.6.0",
            date = "Déc. 2026",
            typeLabel = "FILE D'ATTENTE & SÉCURITÉ PROMPTEUR",
            summary = "Entrée pour envoyer (Maj+Entrée = nouvelle ligne), texte conservé jusqu'à lecture complète et accès prompteur sécurisé",
            details = listOf(
                "Page web /prompter & /promter : appuyer sur Entrée envoie immédiatement le texte, Maj+Entrée insère un saut de ligne",
                "File d'attente FIFO côté app : un nouveau texte reçu ne supprime jamais l'ancien tant qu'il n'est pas entièrement passé (défilement fluide, bouton Lu/Suivant et badge du nombre de messages en attente)",
                "Sécurité dédiée au prompteur : option de verrouillage par mot de passe / jeton chiffré dans Android Keystore (indépendant de l'audio /stream), page de déverrouillage sombre dans le navigateur et en-tête Authorization/X-Prompter-Key",
                "L'URL réseau distante reçoit aussi le jeton uniquement en HTTPS ou sur localhost"
            )
        ),
        SemVerChange(
            version = "1.5.1",
            date = "Déc. 2026",
            typeLabel = "CORRECTIF SERVEUR HTTP & PROMPTEUR",
            summary = "Endpoint /promter réparé, page web prompteur sombre et réponses 404/405 propres",
            details = listOf(
                "Alias /promter ajouté en plus de /prompter (normalisation des slashs finaux)",
                "GET /prompter et /promter : page web sombre (#0E100C / #8C935D) avec polling 1,5 s et envoi en direct pour navigateur, ou JSON pour les clients API (?format=json ou Accept: application/json)",
                "POST / PUT /prompter et /promter : prise en charge JSON {\"text\":...} ou text/plain, Transfer-Encoding: chunked, Expect: 100-continue, limite 64 Ko et réponse 200 OK JSON",
                "Routes inconnues → 404 Not Found et méthodes non supportées → 405 Method Not Allowed (avec Allow et Content-Length), vidange du corps et shutdownOutput() avant close() pour éviter tout TCP RST",
                "/stream et /status conservés intacts"
            )
        ),
        SemVerChange(
            version = "1.5.0",
            date = "Déc. 2026",
            typeLabel = "TRANSCRIPTION & PROMPTEUR",
            summary = "Transcription vocale native Android, prompteur local/réseau et Studio épuré",
            details = listOf(
                "Images IA retirées de l'écran Studio (fond et pochette par défaut remplacés par le style natif OnAir)",
                "Transcription en direct via SpeechRecognizer natif Android sous le module micro (avec bouton activer/désactiver, copie, effacement et dernière phrase affichée en haut)",
                "Prompteur facultatif et entièrement paramétrable : taille du texte, vitesse de défilement, interligne, miroir horizontal, guide de lecture, alignement, teinte et mode plein écran",
                "Double source pour le prompteur : texte préparé en local (sauvegardé) ou texte reçu du réseau (URL HTTP/HTTPS en texte brut ou JSON avec rafraîchissement auto + endpoint POST/GET /prompter sur le serveur Wi-Fi local)"
            )
        ),
        SemVerChange(
            version = "1.4.0",
            date = "Déc. 2026",
            typeLabel = "ENCODEUR AAC, SÉCURITÉ & ROBUSTESSE",
            summary = "Audit complet Lots 1 à 7 : vrai flux AAC, Keystore, serveur local sécurisé et service dédié",
            details = listOf(
                "Source « Téléphone » étiquetée honnêtement (métadonnées seules), vu-mètre musique branché sur le PCM réel (RMS/dBFS) et sélection claire d'une seule source / sortie physique",
                "Encodeur matériel MediaCodec AAC-LC ADTS respectant bitrateKbps, partagé entre Icecast et le serveur Wi-Fi local (fallback WAV explicite si indisponible)",
                "Mot de passe Icecast et jeton local chiffrés via Android Keystore (exclus des sauvegardes), TLS avec SNI + vérification du certificat, assainissement CRLF et déduplication des métadonnées",
                "Serveur Wi-Fi local durci : option réseau local uniquement, authentification Bearer/?token=, limite de clients, HTML échappé, CORS * retiré, lecture d'en-têtes bornée et file non bloquante par client",
                "Moteurs possédés par RadioBroadcastService, START_NOT_STICKY (jamais « EN DIRECT » sans flux réel), type foreground microphone dès le départ et bouton Stop autonome",
                "Synchronisation seek/pause sans rafale sur fichiers locaux, rebuffering propre du relais externe, jetons anti-courses start/stop, vérification AudioRecord.startRecording() et MediaPlayer protégé",
                "Hygiène : permissions WAKE_LOCK et ACCESS_WIFI_STATE retirées, networkSecurityConfig ciblé (redirections HTTPS→HTTP refusées), namespace fr.galaxie.radio, keepScreenOnWhileLive appliqué, minification release et tests unitaires"
            )
        ),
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
