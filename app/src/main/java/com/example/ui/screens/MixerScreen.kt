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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.AudioSourceType
import com.example.model.ConnectionState
import com.example.model.RadioUiState
import com.example.ui.components.MicInputDropdownField
import com.example.ui.components.MixerVolumeFaderRow
import com.example.ui.components.MusicSourcesDropdownField
import com.example.ui.components.OnAirBadge
import com.example.ui.components.StudioVuMeter
import com.example.ui.components.formatDb
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.CueAmber
import com.example.ui.theme.OnAirCrimson
import com.example.ui.theme.OnAirCrimsonDim
import com.example.ui.theme.OnAirCrimsonGlow
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SignalEmeraldDim
import com.example.ui.theme.StudioHairlineSoft
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSubtle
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
    onJingleVolumeChange: (Float) -> Unit,
    onToggleJingleMute: () -> Unit,
    onMasterVolumeChange: (Float) -> Unit,
    onToggleMasterMute: () -> Unit,
    onRefreshDevices: () -> Unit,
    onOpenBroadcastSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val mixer = state.mixer
    val iceLive = state.icecastConnection is ConnectionState.Live
    val localLive = state.localServerConnection is ConnectionState.Live
    val isLive = iceLive || localLive

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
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
                        text = "Réglez vos niveaux micro, musique, jingles et le volume général.",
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

        // 2. MUSIQUE & JINGLES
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
                            text = "2. Musique & jingles",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioInk
                        )
                        Text(
                            text = "1 source active",
                            style = MaterialTheme.typography.bodySmall,
                            color = BroadcastCyan
                        )
                    }

                    MusicSourcesDropdownField(
                        label = "Source active (1 à la fois)",
                        enabledSources = mixer.enabledMusicSources,
                        activeSource = state.activeSource,
                        onToggleSource = onToggleMusicSource
                    )

                    HorizontalDivider(color = StudioHairlineSoft)

                    MixerVolumeFaderRow(
                        title = state.activeSource.label,
                        value = mixer.volumeFor(state.activeSource),
                        muted = mixer.musicMuted,
                        accent = BroadcastCyan,
                        onValueChange = { onMusicSourceVolumeChange(state.activeSource, it) },
                        onToggleMute = onToggleMusicMute
                    )

                    StudioVuMeter(
                        level = state.telemetry.musicLevelNormalized,
                        label = "Signal musique PCM réel",
                        accentLabel = if (state.nowPlaying.isPlaying) {
                            formatDb(state.telemetry.musicDb)
                        } else {
                            "En pause"
                        },
                        segments = 20
                    )

                    HorizontalDivider(color = StudioHairlineSoft)

                    MixerVolumeFaderRow(
                        title = "Volume des jingles",
                        value = mixer.jingleVolume,
                        muted = mixer.jingleMuted,
                        accent = CueAmber,
                        valueRange = 0f..1.5f,
                        onValueChange = onJingleVolumeChange,
                        onToggleMute = onToggleJingleMute
                    )
                }
            }
        }

        // 3. VOLUME GÉNÉRAL (DIFFUSION)
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = StudioRackElevated.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, StudioHairlineSoft),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "3. Volume général",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioInk
                        )
                        OnAirBadge(
                            label = if (isLive) "EN DIRECT" else "HORS ANTENNE",
                            activeColor = if (isLive) SignalEmerald else StudioInkMuted,
                            backgroundColor = if (isLive) SignalEmeraldDim else StudioRackElevated,
                            pulsing = isLive
                        )
                    }

                    MixerVolumeFaderRow(
                        title = "Master (diffusion & écoute)",
                        value = mixer.masterVolume,
                        muted = mixer.masterMuted,
                        accent = SignalEmerald,
                        onValueChange = onMasterVolumeChange,
                        onToggleMute = onToggleMasterMute
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val activeSummary = buildList {
                            if (localLive) add("Wi-Fi")
                            if (iceLive) add("Webradio")
                        }.joinToString(" + ").ifBlank { "Écoute locale" }
                        Text(
                            text = "Sortie : $activeSummary",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioInkSubtle
                        )
                        TextButton(
                            onClick = onOpenBroadcastSettings,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("mixer_open_broadcast_settings")
                        ) {
                            Text(
                                text = "Configurer la diffusion →",
                                style = MaterialTheme.typography.labelMedium,
                                color = BroadcastCyan
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}
