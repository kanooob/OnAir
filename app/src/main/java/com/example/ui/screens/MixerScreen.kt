package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.AudioSourceType
import com.example.model.ConnectionState
import com.example.model.RadioUiState
import com.example.ui.components.BroadcastOutputsDropdownField
import com.example.ui.components.MicInputDropdownField
import com.example.ui.components.MixerVolumeFaderRow
import com.example.ui.components.MusicSourcesDropdownField
import com.example.ui.components.OnAirBadge
import com.example.ui.components.StudioVuMeter
import com.example.ui.components.formatBytes
import com.example.ui.components.formatDb
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.OnAirCrimson
import com.example.ui.theme.OnAirCrimsonDim
import com.example.ui.theme.OnAirCrimsonGlow
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SignalEmeraldDim
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioHairlineSoft
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSubtle
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioRack
import com.example.ui.theme.StudioRackElevated

@Composable
fun MixerScreen(
    state: RadioUiState,
    onSelectMicInput: (Int) -> Unit,
    onMicVolumeChange: (Float) -> Unit,
    onToggleMicMute: () -> Unit,
    onToggleMusicSource: (AudioSourceType) -> Unit,
    onMusicSourceVolumeChange: (AudioSourceType, Float) -> Unit,
    onToggleMusicMute: () -> Unit,
    onToggleOutputDevice: (Int) -> Unit,
    onToggleWebRadioOutput: () -> Unit,
    onToggleLocalWifiOutput: () -> Unit,
    onMasterVolumeChange: (Float) -> Unit,
    onToggleMasterMute: () -> Unit,
    onRefreshDevices: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    onOpenServerSettings: () -> Unit,
    onOpenLocalStreamBrowser: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val mixer = state.mixer
    val iceLive = state.icecastConnection is ConnectionState.Live
    val localLive = state.localServerConnection is ConnectionState.Live

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Calm Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mixeur",
                        style = MaterialTheme.typography.headlineMedium,
                        color = StudioInk
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Choisissez vos micros, vos musiques et vos sorties en un geste.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInkMuted
                    )
                }
                IconButton(
                    onClick = onRefreshDevices,
                    modifier = Modifier.testTag("mixer_refresh_devices_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Actualiser les appareils",
                        tint = BroadcastCyan
                    )
                }
            }
        }

        // 1. MICRO
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = StudioRackElevated.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, StudioHairlineSoft),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "1. Entrée micro",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioInk
                        )
                        OnAirBadge(
                            label = if (mixer.micMuted) "MUET" else "PRÊT",
                            activeColor = if (mixer.micMuted) StudioInkMuted else OnAirCrimsonGlow,
                            backgroundColor = if (mixer.micMuted) StudioRackElevated else OnAirCrimsonDim,
                            pulsing = false
                        )
                    }

                    MicInputDropdownField(
                        label = "Microphone actif",
                        inputDevices = state.inputDevices,
                        selectedMicId = mixer.selectedMicInputId,
                        onSelectMic = onSelectMicInput
                    )

                    MixerVolumeFaderRow(
                        title = "Volume de la voix",
                        value = mixer.micVolume,
                        muted = mixer.micMuted,
                        accent = OnAirCrimson,
                        valueRange = 0f..1.5f,
                        onValueChange = onMicVolumeChange,
                        onToggleMute = onToggleMicMute
                    )

                    StudioVuMeter(
                        level = state.telemetry.micLevelNormalized,
                        label = "Niveau en direct",
                        accentLabel = formatDb(state.telemetry.micDb),
                        segments = 20
                    )
                }
            }
        }

        // 2. MUSIQUE (MULTI-SOURCES)
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = StudioRackElevated.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, StudioHairlineSoft),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "2. Sources musique",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioInk
                        )
                        Text(
                            text = "${mixer.enabledMusicSources.size} active(s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = BroadcastCyan
                        )
                    }

                    MusicSourcesDropdownField(
                        label = "Choisir une ou plusieurs sources",
                        enabledSources = mixer.enabledMusicSources,
                        activeSource = state.activeSource,
                        onToggleSource = onToggleMusicSource
                    )

                    HorizontalDivider(color = StudioHairlineSoft)

                    mixer.enabledMusicSources.forEach { source ->
                        MixerVolumeFaderRow(
                            title = source.label,
                            value = mixer.volumeFor(source),
                            muted = mixer.musicMuted,
                            accent = BroadcastCyan,
                            onValueChange = { onMusicSourceVolumeChange(source, it) },
                            onToggleMute = onToggleMusicMute
                        )
                    }

                    StudioVuMeter(
                        level = state.telemetry.musicLevelNormalized,
                        label = "Signal musique",
                        accentLabel = if (state.nowPlaying.isPlaying) "Actif" else "En pause",
                        segments = 20
                    )
                }
            }
        }

        // 3. SORTIES (MULTI-SORTIES)
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = StudioRackElevated.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, StudioHairlineSoft),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "3. Sorties & diffusion",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioInk
                        )
                        Text(
                            text = "${mixer.totalActiveOutputsCount} active(s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = SignalEmerald
                        )
                    }

                    BroadcastOutputsDropdownField(
                        label = "Envoyer vers (choix multiple)",
                        outputDevices = state.outputDevices,
                        mixer = mixer,
                        onToggleOutputDevice = onToggleOutputDevice,
                        onToggleWebRadio = onToggleWebRadioOutput,
                        onToggleLocalWifi = onToggleLocalWifiOutput
                    )

                    MixerVolumeFaderRow(
                        title = "Volume général (Master)",
                        value = mixer.masterVolume,
                        muted = mixer.masterMuted,
                        accent = SignalEmerald,
                        onValueChange = onMasterVolumeChange,
                        onToggleMute = onToggleMasterMute
                    )

                    // Direct live status if streaming
                    if (iceLive || localLive) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SignalEmeraldDim.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (localLive) {
                                    val url = "http://${state.telemetry.localServerIp ?: "127.0.0.1"}:${state.localServerConfig.port}"
                                    Text(
                                        text = "Wi-Fi : $url",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SignalEmerald
                                    )
                                    Text(
                                        text = "${state.telemetry.connectedListeners} auditeur(s) • ${formatBytes(state.telemetry.bytesSent)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StudioInkMuted
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = onOpenLocalStreamBrowser,
                                            border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.6f)),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Écouter", color = SignalEmerald, style = MaterialTheme.typography.labelSmall)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                clipboard.setText(androidx.compose.ui.text.AnnotatedString("$url/stream"))
                                                onNotify("Lien copié : $url/stream")
                                            },
                                            border = BorderStroke(1.dp, StudioHairline),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Copier /stream", color = StudioInk, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    Text(
                                        text = "Sur ce même téléphone, http://127.0.0.1:${state.localServerConfig.port} fonctionne aussi.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StudioInkSubtle
                                    )
                                }
                                if (iceLive) {
                                    Text(
                                        text = "Icecast en direct : ${state.icecastConfig.host}${state.icecastConfig.mountPoint}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = OnAirCrimsonGlow
                                    )
                                }
                            }
                        }
                    }

                    // Friendly quick buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onToggleWebRadioOutput,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (iceLive) StudioRack else OnAirCrimson,
                                contentColor = StudioInk
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("mixer_toggle_webradio")
                        ) {
                            Icon(
                                imageVector = if (iceLive) Icons.Filled.Stop else Icons.Filled.CellTower,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (iceLive) "Stop Web" else "Webradio", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }

                        Button(
                            onClick = onToggleLocalWifiOutput,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (localLive) StudioRack else SignalEmerald,
                                contentColor = if (localLive) StudioInk else StudioObsidian
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("mixer_toggle_wifi")
                        ) {
                            Icon(
                                imageVector = if (localLive) Icons.Filled.Stop else Icons.Filled.Wifi,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (localLive) "Stop Wi-Fi" else "Wi-Fi local", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenBluetoothSettings,
                            border = BorderStroke(1.dp, StudioHairline),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.BluetoothAudio, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Bluetooth", color = StudioInk, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(
                            onClick = onOpenSoundSettings,
                            border = BorderStroke(1.dp, StudioHairline),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.Headphones, contentDescription = null, tint = SignalEmerald, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Son", color = StudioInk, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(
                            onClick = onOpenServerSettings,
                            border = BorderStroke(1.dp, StudioHairline),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("Serveurs", color = StudioInkMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Astuce : vous pouvez cocher plusieurs sorties en même temps (ex. casque Bluetooth + Wi-Fi local).",
                style = MaterialTheme.typography.bodySmall,
                color = StudioInkSubtle
            )
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}
