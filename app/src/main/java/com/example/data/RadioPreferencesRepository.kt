package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AudioSourceType
import com.example.model.AudioTrackItem
import com.example.model.IcecastConfig
import com.example.model.JingleAccent
import com.example.model.JingleItem
import com.example.model.LocalServerConfig
import com.example.model.MixerState
import com.example.model.MusicFolderItem
import com.example.model.PrompterConfig
import com.example.model.PrompterSourceMode
import com.example.model.PrompterTextTone
import com.example.model.RadioSettings
import com.example.model.SavedOutputDevice
import com.example.model.TalkMode
import com.example.model.defaultPresetJingles
import com.example.model.defaultPresetStreams
import com.example.model.outputDeviceStableKey
import com.example.radio.MetadataFormatter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.radioDataStore by preferencesDataStore(name = "galaxie_radio_prefs")

data class PersistedRadioState(
    val icecastConfig: IcecastConfig = IcecastConfig(),
    val localServerConfig: LocalServerConfig = LocalServerConfig(),
    val settings: RadioSettings = RadioSettings(),
    val mixer: MixerState = MixerState(),
    val localFolders: List<MusicFolderItem> = emptyList(),
    val localQueue: List<AudioTrackItem> = emptyList(),
    val savedStreams: List<AudioTrackItem> = defaultPresetStreams(),
    val jingles: List<JingleItem> = defaultPresetJingles(),
    val lastSource: AudioSourceType = AudioSourceType.LOCAL_FILES,
    val talkMode: TalkMode = TalkMode.VOICE_OVER,
    val prompter: PrompterConfig = PrompterConfig(),
    val savedOutputDevice: SavedOutputDevice? = null
)

class RadioPreferencesRepository(private val context: Context) {

    private val secretStore = SecureSecretStore(context)

    private object Keys {
        val ICE_HOST = stringPreferencesKey("ice_host")
        val ICE_PORT = intPreferencesKey("ice_port")
        val ICE_MOUNT = stringPreferencesKey("ice_mount")
        val ICE_USER = stringPreferencesKey("ice_user")
        val ICE_PASS_LEGACY = stringPreferencesKey("ice_pass")
        val ICE_BITRATE = intPreferencesKey("ice_bitrate")
        val ICE_NAME = stringPreferencesKey("ice_name")
        val ICE_GENRE = stringPreferencesKey("ice_genre")
        val ICE_DESC = stringPreferencesKey("ice_desc")
        val ICE_PUBLIC = booleanPreferencesKey("ice_public")
        val ICE_SSL = booleanPreferencesKey("ice_ssl")

        val LOCAL_PORT = intPreferencesKey("local_port")
        val LOCAL_NAME = stringPreferencesKey("local_name")
        val LOCAL_LAN_ONLY = booleanPreferencesKey("local_lan_only")
        val LOCAL_REQUIRE_AUTH = booleanPreferencesKey("local_require_auth")
        val LOCAL_MAX_CLIENTS = intPreferencesKey("local_max_clients")

        val AUTO_ADVANCE = booleanPreferencesKey("auto_advance")
        val LEAD_TIME_SEC = intPreferencesKey("lead_time_sec")
        val DUCKING_FADE = booleanPreferencesKey("ducking_fade")
        val TALK_OVER_DUCK = floatPreferencesKey("talk_over_duck")
        val RESUME_DELAY_MS = intPreferencesKey("resume_delay_ms")
        val MIC_MONITOR = booleanPreferencesKey("mic_monitor")
        val MIC_GAIN = floatPreferencesKey("mic_gain")
        val AUTO_META = booleanPreferencesKey("auto_meta")
        val META_TEMPLATE = stringPreferencesKey("meta_template")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val BROADCAST_LOCAL_WIFI = booleanPreferencesKey("broadcast_local_wifi_target")
        val BROADCAST_ICECAST = booleanPreferencesKey("broadcast_icecast_target")
        val PHONE_OUTPUT_ENABLED = booleanPreferencesKey("phone_output_enabled")
        val LIVE_TRANSCRIPTION_ENABLED = booleanPreferencesKey("live_transcription_enabled")

        val PROMPTER_ENABLED = booleanPreferencesKey("prompter_enabled")
        val PROMPTER_SOURCE_MODE = stringPreferencesKey("prompter_source_mode")
        val PROMPTER_LOCAL_TEXT = stringPreferencesKey("prompter_local_text")
        val PROMPTER_NETWORK_URL = stringPreferencesKey("prompter_network_url")
        val PROMPTER_POLL_SEC = intPreferencesKey("prompter_poll_sec")
        val PROMPTER_FONT_SP = floatPreferencesKey("prompter_font_sp")
        val PROMPTER_SPEED = floatPreferencesKey("prompter_speed")
        val PROMPTER_LINE_MULT = floatPreferencesKey("prompter_line_mult")
        val PROMPTER_MIRROR = booleanPreferencesKey("prompter_mirror")
        val PROMPTER_GUIDE = booleanPreferencesKey("prompter_guide")
        val PROMPTER_CENTER = booleanPreferencesKey("prompter_center")
        val PROMPTER_TONE = stringPreferencesKey("prompter_tone")
        val PROMPTER_REQUIRE_AUTH = booleanPreferencesKey("prompter_require_auth")

        val MIXER_ENABLED_SOURCES = stringPreferencesKey("mixer_enabled_sources")
        val MIXER_MIC_VOL = floatPreferencesKey("mixer_mic_vol")
        val MIXER_LOCAL_VOL = floatPreferencesKey("mixer_local_vol")
        val MIXER_STREAM_VOL = floatPreferencesKey("mixer_stream_vol")
        val MIXER_JINGLE_VOL = floatPreferencesKey("mixer_jingle_vol")
        val MIXER_MASTER_VOL = floatPreferencesKey("mixer_master_vol")
        val MIXER_WEBRADIO_OUT = booleanPreferencesKey("mixer_webradio_out")
        val MIXER_LOCAL_WIFI_OUT = booleanPreferencesKey("mixer_local_wifi_out")

        val LOCAL_FOLDERS_JSON = stringPreferencesKey("local_folders_json")
        val LOCAL_QUEUE_JSON = stringPreferencesKey("local_queue_json")
        val SAVED_STREAMS_JSON = stringPreferencesKey("saved_streams_json")
        val JINGLES_JSON = stringPreferencesKey("jingles_json")
        val LAST_SOURCE = stringPreferencesKey("last_source")
        val TALK_MODE = stringPreferencesKey("talk_mode")
        val SAVED_OUTPUT_DEVICE_JSON = stringPreferencesKey("saved_output_device_json")
    }

    suspend fun migrateLegacySecretsIfNeeded() {
        context.radioDataStore.edit { prefs ->
            val legacy = prefs[Keys.ICE_PASS_LEGACY]
            if (!legacy.isNullOrEmpty()) {
                if (secretStore.getIcecastPassword().isEmpty()) {
                    secretStore.saveIcecastPassword(legacy)
                }
                prefs.remove(Keys.ICE_PASS_LEGACY)
            }
        }
    }

    val stateFlow: Flow<PersistedRadioState> = context.radioDataStore.data.map { prefs ->
        val rawHost = prefs[Keys.ICE_HOST].orEmpty()
        val effectiveHost = if (rawHost == "stream.onair.radio") "" else rawHost
        val encryptedPass = secretStore.getIcecastPassword()
        val icecast = IcecastConfig(
            host = effectiveHost,
            port = prefs[Keys.ICE_PORT] ?: 8000,
            mountPoint = prefs[Keys.ICE_MOUNT] ?: "/live",
            username = prefs[Keys.ICE_USER] ?: "source",
            password = encryptedPass.ifEmpty { prefs[Keys.ICE_PASS_LEGACY].orEmpty() },
            bitrateKbps = prefs[Keys.ICE_BITRATE] ?: 128,
            stationName = prefs[Keys.ICE_NAME] ?: "OnAir",
            stationGenre = prefs[Keys.ICE_GENRE] ?: "Hits / Electro / Live",
            stationDescription = prefs[Keys.ICE_DESC] ?: "Diffusion en direct depuis OnAir Mobile",
            isPublic = prefs[Keys.ICE_PUBLIC] ?: false,
            useSsl = prefs[Keys.ICE_SSL] ?: false
        )

        val localServer = LocalServerConfig(
            port = prefs[Keys.LOCAL_PORT] ?: 8080,
            stationName = prefs[Keys.LOCAL_NAME] ?: "OnAir Local",
            localNetworkOnly = prefs[Keys.LOCAL_LAN_ONLY] ?: true,
            requireAuth = prefs[Keys.LOCAL_REQUIRE_AUTH] ?: false,
            authToken = secretStore.getLocalServerToken(),
            maxClients = (prefs[Keys.LOCAL_MAX_CLIENTS] ?: 8).coerceIn(1, 32)
        )

        val settings = RadioSettings(
            autoAdvancePlaylist = prefs[Keys.AUTO_ADVANCE] ?: true,
            leadTimeSeconds = prefs[Keys.LEAD_TIME_SEC] ?: 1,
            duckingFadeEnabled = prefs[Keys.DUCKING_FADE] ?: true,
            talkOverDuckVolume = prefs[Keys.TALK_OVER_DUCK] ?: 0.22f,
            resumeDelayMs = prefs[Keys.RESUME_DELAY_MS] ?: 400,
            micMonitorEnabled = prefs[Keys.MIC_MONITOR] ?: false,
            micGain = prefs[Keys.MIC_GAIN] ?: 1.0f,
            autoUpdateStreamMetadata = prefs[Keys.AUTO_META] ?: true,
            metadataTemplate = prefs[Keys.META_TEMPLATE] ?: MetadataFormatter.DEFAULT_TEMPLATE,
            keepScreenOnWhileLive = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            broadcastLocalWifiEnabled = prefs[Keys.BROADCAST_LOCAL_WIFI] ?: true,
            broadcastIcecastEnabled = prefs[Keys.BROADCAST_ICECAST] ?: false,
            phoneOutputEnabled = prefs[Keys.PHONE_OUTPUT_ENABLED] ?: true,
            liveTranscriptionEnabled = prefs[Keys.LIVE_TRANSCRIPTION_ENABLED] ?: true
        )

        val enabledSources = prefs[Keys.MIXER_ENABLED_SOURCES]
            ?.split(",")
            ?.mapNotNull { runCatching { AudioSourceType.valueOf(it.trim()) }.getOrNull() }
            ?.take(1)
            ?.toSet()
            ?.ifEmpty { setOf(AudioSourceType.LOCAL_FILES) }
            ?: setOf(AudioSourceType.LOCAL_FILES)

        val mixer = MixerState(
            micVolume = prefs[Keys.MIXER_MIC_VOL] ?: 1.0f,
            enabledMusicSources = enabledSources,
            localFilesVolume = prefs[Keys.MIXER_LOCAL_VOL] ?: 1.0f,
            streamVolume = prefs[Keys.MIXER_STREAM_VOL] ?: 1.0f,
            jingleVolume = prefs[Keys.MIXER_JINGLE_VOL] ?: 1.0f,
            masterVolume = prefs[Keys.MIXER_MASTER_VOL] ?: 1.0f,
            webRadioOutputEnabled = prefs[Keys.MIXER_WEBRADIO_OUT] ?: false,
            localWifiOutputEnabled = prefs[Keys.MIXER_LOCAL_WIFI_OUT] ?: false
        )

        val localFolders = prefs[Keys.LOCAL_FOLDERS_JSON]?.let { decodeFolders(it) } ?: emptyList()

        val localQueue = prefs[Keys.LOCAL_QUEUE_JSON]?.let { decodeTrackList(it, AudioSourceType.LOCAL_FILES) }
            ?: emptyList()

        val savedStreams = prefs[Keys.SAVED_STREAMS_JSON]?.let { decodeTrackList(it, AudioSourceType.EXTERNAL_STREAM) }
            ?.ifEmpty { defaultPresetStreams() }
            ?: defaultPresetStreams()

        val jingles = prefs[Keys.JINGLES_JSON]?.let { decodeJingles(it) }
            ?: defaultPresetJingles()

        val lastSource = prefs[Keys.LAST_SOURCE]?.let { name ->
            runCatching { AudioSourceType.valueOf(name) }.getOrNull()
        } ?: AudioSourceType.LOCAL_FILES

        val talkMode = prefs[Keys.TALK_MODE]?.let { name ->
            runCatching { TalkMode.valueOf(name) }.getOrNull()
        } ?: TalkMode.VOICE_OVER

        val prompterSource = prefs[Keys.PROMPTER_SOURCE_MODE]?.let { name ->
            runCatching { PrompterSourceMode.valueOf(name) }.getOrNull()
        } ?: PrompterSourceMode.LOCAL

        val prompterTone = prefs[Keys.PROMPTER_TONE]?.let { name ->
            runCatching { PrompterTextTone.valueOf(name) }.getOrNull()
        } ?: PrompterTextTone.IVORY

        val prompter = PrompterConfig(
            enabled = prefs[Keys.PROMPTER_ENABLED] ?: false,
            sourceMode = prompterSource,
            localText = prefs[Keys.PROMPTER_LOCAL_TEXT].orEmpty(),
            networkUrl = prefs[Keys.PROMPTER_NETWORK_URL].orEmpty(),
            networkPollSeconds = (prefs[Keys.PROMPTER_POLL_SEC] ?: 10).coerceIn(0, 300),
            fontSizeSp = (prefs[Keys.PROMPTER_FONT_SP] ?: 22f).coerceIn(14f, 42f),
            scrollSpeedPxPerSec = (prefs[Keys.PROMPTER_SPEED] ?: 36f).coerceIn(0f, 140f),
            lineHeightMultiplier = (prefs[Keys.PROMPTER_LINE_MULT] ?: 1.45f).coerceIn(1.15f, 2.0f),
            mirrorHorizontal = prefs[Keys.PROMPTER_MIRROR] ?: false,
            showReadingGuide = prefs[Keys.PROMPTER_GUIDE] ?: true,
            alignCenter = prefs[Keys.PROMPTER_CENTER] ?: false,
            textTone = prompterTone,
            requireAuth = prefs[Keys.PROMPTER_REQUIRE_AUTH] ?: false,
            authToken = secretStore.getPrompterToken()
        )

        val savedOutputDevice = prefs[Keys.SAVED_OUTPUT_DEVICE_JSON]?.let { decodeSavedOutputDevice(it) }

        PersistedRadioState(
            icecastConfig = icecast,
            localServerConfig = localServer,
            settings = settings,
            mixer = mixer,
            localFolders = localFolders,
            localQueue = localQueue,
            savedStreams = savedStreams,
            jingles = jingles,
            lastSource = lastSource,
            talkMode = talkMode,
            prompter = prompter,
            savedOutputDevice = savedOutputDevice
        )
    }

    suspend fun saveMixer(mixer: MixerState) {
        context.radioDataStore.edit { prefs ->
            prefs[Keys.MIXER_ENABLED_SOURCES] = mixer.enabledMusicSources.joinToString(",") { it.name }
            prefs[Keys.MIXER_MIC_VOL] = mixer.micVolume
            prefs[Keys.MIXER_LOCAL_VOL] = mixer.localFilesVolume
            prefs[Keys.MIXER_STREAM_VOL] = mixer.streamVolume
            prefs[Keys.MIXER_JINGLE_VOL] = mixer.jingleVolume
            prefs[Keys.MIXER_MASTER_VOL] = mixer.masterVolume
            prefs[Keys.MIXER_WEBRADIO_OUT] = mixer.webRadioOutputEnabled
            prefs[Keys.MIXER_LOCAL_WIFI_OUT] = mixer.localWifiOutputEnabled
        }
    }

    suspend fun saveIcecastConfig(config: IcecastConfig) {
        secretStore.saveIcecastPassword(config.password)
        context.radioDataStore.edit { prefs ->
            prefs[Keys.ICE_HOST] = config.host
            prefs[Keys.ICE_PORT] = config.port
            prefs[Keys.ICE_MOUNT] = config.mountPoint
            prefs[Keys.ICE_USER] = config.username
            prefs.remove(Keys.ICE_PASS_LEGACY)
            prefs[Keys.ICE_BITRATE] = config.bitrateKbps
            prefs[Keys.ICE_NAME] = config.stationName
            prefs[Keys.ICE_GENRE] = config.stationGenre
            prefs[Keys.ICE_DESC] = config.stationDescription
            prefs[Keys.ICE_PUBLIC] = config.isPublic
            prefs[Keys.ICE_SSL] = config.useSsl
        }
    }

    suspend fun saveLocalServerConfig(config: LocalServerConfig) {
        secretStore.saveLocalServerToken(config.authToken)
        context.radioDataStore.edit { prefs ->
            prefs[Keys.LOCAL_PORT] = config.port
            prefs[Keys.LOCAL_NAME] = config.stationName
            prefs[Keys.LOCAL_LAN_ONLY] = config.localNetworkOnly
            prefs[Keys.LOCAL_REQUIRE_AUTH] = config.requireAuth
            prefs[Keys.LOCAL_MAX_CLIENTS] = config.maxClients.coerceIn(1, 32)
        }
    }

    suspend fun saveSettings(settings: RadioSettings) {
        context.radioDataStore.edit { prefs ->
            prefs[Keys.AUTO_ADVANCE] = settings.autoAdvancePlaylist
            prefs[Keys.LEAD_TIME_SEC] = settings.leadTimeSeconds
            prefs[Keys.DUCKING_FADE] = settings.duckingFadeEnabled
            prefs[Keys.TALK_OVER_DUCK] = settings.talkOverDuckVolume
            prefs[Keys.RESUME_DELAY_MS] = settings.resumeDelayMs
            prefs[Keys.MIC_MONITOR] = settings.micMonitorEnabled
            prefs[Keys.MIC_GAIN] = settings.micGain
            prefs[Keys.AUTO_META] = settings.autoUpdateStreamMetadata
            prefs[Keys.META_TEMPLATE] = settings.metadataTemplate
            prefs[Keys.KEEP_SCREEN_ON] = settings.keepScreenOnWhileLive
            prefs[Keys.BROADCAST_LOCAL_WIFI] = settings.broadcastLocalWifiEnabled
            prefs[Keys.BROADCAST_ICECAST] = settings.broadcastIcecastEnabled
            prefs[Keys.PHONE_OUTPUT_ENABLED] = settings.phoneOutputEnabled
            prefs[Keys.LIVE_TRANSCRIPTION_ENABLED] = settings.liveTranscriptionEnabled
        }
    }

    suspend fun saveLocalFolders(folders: List<MusicFolderItem>) {
        context.radioDataStore.edit { prefs ->
            prefs[Keys.LOCAL_FOLDERS_JSON] = encodeFolders(folders)
        }
    }

    suspend fun saveLocalQueue(tracks: List<AudioTrackItem>) {
        context.radioDataStore.edit { prefs ->
            prefs[Keys.LOCAL_QUEUE_JSON] = encodeTrackList(tracks)
        }
    }

    suspend fun saveExternalStreams(streams: List<AudioTrackItem>) {
        context.radioDataStore.edit { prefs ->
            prefs[Keys.SAVED_STREAMS_JSON] = encodeTrackList(streams)
        }
    }

    suspend fun saveJingles(jingles: List<JingleItem>) {
        context.radioDataStore.edit { prefs ->
            prefs[Keys.JINGLES_JSON] = encodeJingles(jingles)
        }
    }

    suspend fun saveLastSource(sourceType: AudioSourceType) {
        context.radioDataStore.edit { prefs ->
            prefs[Keys.LAST_SOURCE] = sourceType.name
        }
    }

    suspend fun saveTalkMode(mode: TalkMode) {
        context.radioDataStore.edit { prefs ->
            prefs[Keys.TALK_MODE] = mode.name
        }
    }

    suspend fun savePrompter(config: PrompterConfig) {
        secretStore.savePrompterToken(config.authToken)
        context.radioDataStore.edit { prefs ->
            prefs[Keys.PROMPTER_ENABLED] = config.enabled
            prefs[Keys.PROMPTER_SOURCE_MODE] = config.sourceMode.name
            prefs[Keys.PROMPTER_LOCAL_TEXT] = config.localText
            prefs[Keys.PROMPTER_NETWORK_URL] = config.networkUrl
            prefs[Keys.PROMPTER_POLL_SEC] = config.networkPollSeconds.coerceIn(0, 300)
            prefs[Keys.PROMPTER_FONT_SP] = config.fontSizeSp.coerceIn(14f, 42f)
            prefs[Keys.PROMPTER_SPEED] = config.scrollSpeedPxPerSec.coerceIn(0f, 140f)
            prefs[Keys.PROMPTER_LINE_MULT] = config.lineHeightMultiplier.coerceIn(1.15f, 2.0f)
            prefs[Keys.PROMPTER_MIRROR] = config.mirrorHorizontal
            prefs[Keys.PROMPTER_GUIDE] = config.showReadingGuide
            prefs[Keys.PROMPTER_CENTER] = config.alignCenter
            prefs[Keys.PROMPTER_TONE] = config.textTone.name
            prefs[Keys.PROMPTER_REQUIRE_AUTH] = config.requireAuth
        }
    }

    suspend fun savePreferredOutputDevice(device: SavedOutputDevice?) {
        context.radioDataStore.edit { prefs ->
            if (device == null) {
                prefs.remove(Keys.SAVED_OUTPUT_DEVICE_JSON)
            } else {
                prefs[Keys.SAVED_OUTPUT_DEVICE_JSON] = encodeSavedOutputDevice(device)
            }
        }
    }

    private fun encodeSavedOutputDevice(device: SavedOutputDevice): String =
        JSONObject()
            .put("id", device.id)
            .put("stableKey", device.stableKey)
            .put("name", device.name)
            .put("categoryLabel", device.categoryLabel)
            .put("deviceType", device.deviceType)
            .put("isBluetooth", device.isBluetooth)
            .put("isWired", device.isWired)
            .put("isUsb", device.isUsb)
            .put("isSpeaker", device.isSpeaker)
            .toString()

    private fun decodeSavedOutputDevice(json: String): SavedOutputDevice? = runCatching {
        val o = JSONObject(json)
        val name = o.optString("name", "").trim()
        val deviceType = o.optInt("deviceType", -1)
        if (name.isBlank() || deviceType < 0) return@runCatching null
        val stableKey = o.optString("stableKey", "").ifBlank {
            outputDeviceStableKey(deviceType, name)
        }
        SavedOutputDevice(
            id = o.optInt("id", -1),
            stableKey = stableKey,
            name = name,
            categoryLabel = o.optString("categoryLabel", "Sortie"),
            deviceType = deviceType,
            isBluetooth = o.optBoolean("isBluetooth", false),
            isWired = o.optBoolean("isWired", false),
            isUsb = o.optBoolean("isUsb", false),
            isSpeaker = o.optBoolean("isSpeaker", false)
        )
    }.getOrNull()

    private fun encodeJingles(jingles: List<JingleItem>): String {
        val arr = JSONArray()
        jingles.forEach { j ->
            arr.put(
                JSONObject()
                    .put("id", j.id)
                    .put("name", j.name)
                    .put("uriString", j.uriString)
                    .put("builtinEffect", j.builtinEffect)
                    .put("durationMs", j.durationMs)
                    .put("accent", j.accent.name)
                    .put("volume", j.volume.toDouble())
            )
        }
        return arr.toString()
    }

    private fun decodeJingles(json: String): List<JingleItem> = runCatching {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val uri = o.optString("uriString", "")
                val builtin = o.optString("builtinEffect", "")
                if (uri.isBlank() && builtin.isBlank()) continue
                val accent = runCatching {
                    JingleAccent.valueOf(o.optString("accent", JingleAccent.AMBER.name))
                }.getOrDefault(JingleAccent.AMBER)
                add(
                    JingleItem(
                        id = o.optString("id", "jingle_$i"),
                        name = o.optString("name", "Jingle"),
                        uriString = uri,
                        builtinEffect = builtin,
                        durationMs = o.optLong("durationMs", 0L),
                        accent = accent,
                        volume = o.optDouble("volume", 1.0).toFloat().coerceIn(0.1f, 1.5f)
                    )
                )
            }
        }
    }.getOrDefault(defaultPresetJingles())

    private fun encodeFolders(folders: List<MusicFolderItem>): String {
        val arr = JSONArray()
        folders.forEach { f ->
            arr.put(
                JSONObject()
                    .put("id", f.id)
                    .put("treeUriString", f.treeUriString)
                    .put("displayName", f.displayName)
                    .put("trackCount", f.trackCount)
                    .put("subfolderCount", f.subfolderCount)
            )
        }
        return arr.toString()
    }

    private fun decodeFolders(json: String): List<MusicFolderItem> = runCatching {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    MusicFolderItem(
                        id = o.optString("id", "folder_$i"),
                        treeUriString = o.optString("treeUriString", ""),
                        displayName = o.optString("displayName", "Dossier"),
                        trackCount = o.optInt("trackCount", 0),
                        subfolderCount = o.optInt("subfolderCount", 0)
                    )
                )
            }
        }.filter { it.treeUriString.isNotBlank() }
    }.getOrDefault(emptyList())

    private fun encodeTrackList(tracks: List<AudioTrackItem>): String {
        val arr = JSONArray()
        tracks.forEach { t ->
            val obj = JSONObject()
                .put("id", t.id)
                .put("uriString", t.uriString)
                .put("title", t.title)
                .put("artist", t.artist)
                .put("album", t.album)
                .put("durationMs", t.durationMs)
                .put("genre", t.genre)
                .put("bitrateHint", t.bitrateHint)
                .put("folderPath", t.folderPath)
                .put("parentFolderUri", t.parentFolderUri)
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeTrackList(json: String, sourceType: AudioSourceType): List<AudioTrackItem> {
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        AudioTrackItem(
                            id = obj.optString("id", "${sourceType.name}_$i"),
                            uriString = obj.optString("uriString", ""),
                            title = obj.optString("title", "Sans titre"),
                            artist = obj.optString("artist", "Artiste inconnu"),
                            album = obj.optString("album", ""),
                            durationMs = obj.optLong("durationMs", 0L),
                            sourceType = sourceType,
                            genre = obj.optString("genre", ""),
                            bitrateHint = obj.optInt("bitrateHint", 128),
                            folderPath = obj.optString("folderPath", ""),
                            parentFolderUri = obj.optString("parentFolderUri", "")
                        )
                    )
                }
            }.filter { it.uriString.isNotBlank() }
        }.getOrDefault(emptyList())
    }
}
