package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AudioSourceType
import com.example.model.RadioUiState
import com.example.model.StudioTab
import com.example.model.TalkState
import com.example.ui.components.BroadcastOutputsDropdownField
import com.example.ui.components.MicInputDropdownField
import com.example.ui.components.MusicSourcesDropdownField
import com.example.ui.components.OnAirBadge
import com.example.ui.components.TalkControlHeroCard
import com.example.ui.components.formatDuration
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.CueAmber
import com.example.ui.theme.CueAmberDim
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
fun StudioScreen(
    state: RadioUiState,
    onSelectMicInput: (Int) -> Unit,
    onToggleMusicSource: (AudioSourceType) -> Unit,
    onToggleOutputDevice: (Int) -> Unit,
    onToggleWebRadioOutput: () -> Unit,
    onToggleLocalWifiOutput: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectTalkMode: (com.example.model.TalkMode) -> Unit,
    onMainTalkClick: () -> Unit,
    onInstantTalkClick: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onNavigateToTab: (StudioTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val isLive = state.isMasterOnAir || state.talkState == TalkState.LIVE_MIC

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Calm, human header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = StudioRackElevated,
                        border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.45f)),
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_onair_tower),
                                contentDescription = "Logo OnAir",
                                tint = BroadcastCyan,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.icecastConfig.stationName.ifBlank { "OnAir" },
                            style = MaterialTheme.typography.headlineMedium,
                            color = StudioInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Studio en direct · v${state.semVerInfo.versionName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioInkMuted
                        )
                    }
                }
                OnAirBadge(
                    label = if (isLive) "EN DIRECT" else "PRÊT",
                    activeColor = if (isLive) OnAirCrimsonGlow else SignalEmerald,
                    backgroundColor = if (isLive) OnAirCrimsonDim else SignalEmeraldDim,
                    pulsing = isLive
                )
            }
        }

        // Gentle notification permission tip if watching phone music
        if (state.activeSource == AudioSourceType.DEVICE_MEDIA && !state.hasNotificationAccess) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CueAmberDim.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsActive,
                            contentDescription = null,
                            tint = CueAmber,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Afficher votre musique",
                                style = MaterialTheme.typography.titleSmall,
                                color = StudioInk
                            )
                            Text(
                                text = "Autorisez l'accès aux notifications pour lire le titre en cours.",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioInkMuted
                            )
                        }
                        Button(
                            onClick = onOpenNotificationSettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CueAmber,
                                contentColor = StudioObsidian
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("enable_notif_listener_button")
                        ) {
                            Text("Activer")
                        }
                    }
                }
            }
        }

        // Clean "En ce moment" Player Card
        item {
            NowPlayingCleanCard(
                state = state,
                onTogglePlayPause = onTogglePlayPause,
                onSkipNext = onSkipNext,
                onSkipPrevious = onSkipPrevious,
                onSeekTo = onSeekTo
            )
        }

        // Smart Voice Break Hero (Voice-Over OR End-of-Track)
        item {
            TalkControlHeroCard(
                talkState = state.talkState,
                talkMode = state.talkMode,
                isVoiceOverActive = state.isVoiceOverActive,
                remainingMs = state.nowPlaying.remainingMs,
                hasDuration = state.nowPlaying.durationMs > 0L,
                micLevelNormalized = state.telemetry.micLevelNormalized,
                micDb = state.telemetry.micDb,
                micElapsedMs = state.telemetry.micElapsedMs,
                hasMicPermission = state.hasMicPermission,
                onSelectTalkMode = onSelectTalkMode,
                onMainTalkClick = onMainTalkClick,
                onInstantTalkClick = onInstantTalkClick,
                onRequestMicPermission = onRequestMicPermission
            )
        }

        // Quick Source Mixer with 3 clean dropdowns
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = StudioRackElevated.copy(alpha = 0.45f),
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
                            text = "Mixeur rapide",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioInk
                        )
                        TextButton(
                            onClick = { onNavigateToTab(StudioTab.MIXEUR) },
                            modifier = Modifier.testTag("open_full_mixer_button")
                        ) {
                            Icon(Icons.Filled.Tune, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Volumes", color = BroadcastCyan)
                        }
                    }

                    MicInputDropdownField(
                        label = "Entrée micro",
                        inputDevices = state.inputDevices,
                        selectedMicId = state.mixer.selectedMicInputId,
                        onSelectMic = onSelectMicInput
                    )

                    MusicSourcesDropdownField(
                        label = "Musique (choix multiple)",
                        enabledSources = state.mixer.enabledMusicSources,
                        activeSource = state.activeSource,
                        onToggleSource = onToggleMusicSource
                    )

                    BroadcastOutputsDropdownField(
                        label = "Sortie (choix multiple)",
                        outputDevices = state.outputDevices,
                        mixer = state.mixer,
                        onToggleOutputDevice = onToggleOutputDevice,
                        onToggleWebRadio = onToggleWebRadioOutput,
                        onToggleLocalWifi = onToggleLocalWifiOutput
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(10.dp)) }
    }
}

@Composable
private fun NowPlayingCleanCard(
    state: RadioUiState,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit
) {
    val np = state.nowPlaying
    val isLiveStream = state.activeSource == AudioSourceType.EXTERNAL_STREAM

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = StudioRack,
        border = BorderStroke(1.dp, StudioHairlineSoft),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box {
            Image(
                painter = painterResource(id = R.drawable.img_studio_banner),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.22f,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                StudioRack.copy(alpha = 0.65f),
                                StudioRack.copy(alpha = 0.96f)
                            )
                        )
                    )
            )
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "En ce moment",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInkMuted
                    )
                    Text(
                        text = np.sourceApp.ifBlank { state.activeSource.shortLabel },
                        style = MaterialTheme.typography.labelSmall,
                        color = BroadcastCyan
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(StudioRackElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        val art = np.artworkBitmap
                        if (art != null) {
                            Image(
                                bitmap = art.asImageBitmap(),
                                contentDescription = "Pochette de ${np.title}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Image(
                                painter = painterResource(id = R.drawable.img_default_cover),
                                contentDescription = "Pochette par défaut",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (np.isBuffering) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(StudioObsidian.copy(alpha = 0.6f)),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = BroadcastCyan,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = np.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = StudioInk,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = np.artist,
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioInkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (state.telemetry.formattedMetadata.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = state.telemetry.formattedMetadata,
                                style = MaterialTheme.typography.labelSmall,
                                color = BroadcastCyan.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (isLiveStream || np.durationMs <= 0L) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isLiveStream) "Flux en continu" else formatDuration(np.positionMs),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (np.isPlaying) SignalEmerald else StudioInkSubtle
                        )
                        Text(
                            text = if (np.isPlaying) "Lecture" else "Pause",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioInkSubtle
                        )
                    }
                } else {
                    Slider(
                        value = np.progress,
                        onValueChange = { frac ->
                            if (state.activeSource == AudioSourceType.LOCAL_FILES) {
                                onSeekTo((frac * np.durationMs).toLong())
                            }
                        },
                        enabled = state.activeSource == AudioSourceType.LOCAL_FILES,
                        colors = SliderDefaults.colors(
                            thumbColor = BroadcastCyan,
                            activeTrackColor = BroadcastCyan,
                            inactiveTrackColor = StudioHairline,
                            disabledThumbColor = BroadcastCyan.copy(alpha = 0.7f),
                            disabledActiveTrackColor = BroadcastCyan.copy(alpha = 0.7f),
                            disabledInactiveTrackColor = StudioHairline
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatDuration(np.positionMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = StudioInkMuted
                        )
                        Text(
                            text = "Reste ${formatDuration(np.remainingMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.talkState == TalkState.ARMED_END_OF_TRACK) CueAmber else StudioInkMuted
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onSkipPrevious,
                        modifier = Modifier.testTag("transport_prev_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipPrevious,
                            contentDescription = "Titre précédent",
                            tint = StudioInk,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(18.dp))

                    Surface(
                        shape = CircleShape,
                        color = BroadcastCyan,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onTogglePlayPause)
                            .testTag("transport_play_pause_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (np.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (np.isPlaying) "Pause" else "Lire",
                                tint = StudioObsidian,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(18.dp))

                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier.testTag("transport_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = "Titre suivant",
                            tint = StudioInk,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
            }
        }
    }
}
