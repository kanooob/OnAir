package com.example.ui.screens

import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AudioSourceType
import com.example.model.ConnectionState
import com.example.model.JingleItem
import com.example.model.PrompterConfig
import com.example.model.RadioUiState
import com.example.model.StudioTab
import com.example.model.TalkMode
import com.example.model.TalkState
import com.example.ui.components.LiveTranscriptionCard
import com.example.ui.components.OnAirBadge
import com.example.ui.components.PrompterFullscreenDialog
import com.example.ui.components.PrompterSettingsDialog
import com.example.ui.components.SourcePillSelector
import com.example.ui.components.StudioJingleBoardCard
import com.example.ui.components.StudioPrompterCard
import com.example.ui.components.TalkControlHeroCard
import com.example.ui.components.formatDuration
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.CueAmber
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
import fr.galaxie.radio.R

@Composable
fun StudioScreen(
    state: RadioUiState,
    onToggleMasterBroadcast: () -> Unit,
    onSelectSource: (AudioSourceType) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectTalkMode: (TalkMode) -> Unit,
    onMainTalkClick: () -> Unit,
    onInstantTalkClick: () -> Unit,
    onTriggerJingle: (JingleItem) -> Unit,
    onStopAllJingles: () -> Unit,
    onPickJingles: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onToggleLiveTranscription: (Boolean) -> Unit,
    onClearTranscription: () -> Unit,
    onRetryTranscription: () -> Unit,
    onTogglePrompterEnabled: (Boolean) -> Unit,
    onUpdatePrompterConfig: (PrompterConfig) -> Unit,
    onRefreshPrompterNetwork: () -> Unit,
    onAdvancePrompterQueue: () -> Unit,
    onClearPrompterQueue: () -> Unit,
    onNotify: (String) -> Unit,
    onNavigateToTab: (StudioTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val isBroadcasting = state.icecastConnection is ConnectionState.Live ||
        state.localServerConnection is ConnectionState.Live ||
        state.isPhoneBroadcastLive
    val isConnecting = state.icecastConnection is ConnectionState.Connecting ||
        state.localServerConnection is ConnectionState.Connecting
    val isLive = isBroadcasting || state.talkState == TalkState.LIVE_MIC

    var showPrompterSettings by remember { mutableStateOf(false) }
    var showPrompterFullscreen by remember { mutableStateOf(false) }

    val localPushEndpoint = if (state.localServerConnection is ConnectionState.Live) {
        val ip = state.telemetry.localServerIp ?: "127.0.0.1"
        val cfg = state.localServerConfig
        val params = buildList {
            if (cfg.requireAuth && cfg.authToken.isNotBlank()) {
                add("token=${Uri.encode(cfg.authToken)}")
            }
            if (state.prompter.requireAuth && state.prompter.authToken.isNotBlank()) {
                add("key=${Uri.encode(state.prompter.authToken)}")
            }
        }
        val suffix = if (params.isNotEmpty()) "?${params.joinToString("&")}" else ""
        "http://$ip:${cfg.port}/prompter$suffix"
    } else null

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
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
                            text = if (isLive) "Studio à l'antenne" else "Prêt à diffuser",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isLive) OnAirCrimsonGlow else StudioInkMuted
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

        // Single clean Go-Live / Stop button using targets selected in Settings > Diffusion
        item {
            Button(
                onClick = onToggleMasterBroadcast,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isBroadcasting || isConnecting) OnAirCrimson else SignalEmerald,
                    contentColor = if (isBroadcasting || isConnecting) StudioInk else StudioObsidian
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("studio_go_live_button")
            ) {
                if (isConnecting) {
                    CircularProgressIndicator(
                        color = StudioInk,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (isBroadcasting) Icons.Filled.Stop else Icons.Filled.Podcasts,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        isBroadcasting -> "Arrêter la diffusion"
                        isConnecting -> "Arrêter le démarrage"
                        else -> "Lancer la diffusion"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 1-tap source switcher + Now Playing card
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SourcePillSelector(
                    activeSource = state.activeSource,
                    onSelect = onSelectSource
                )
                NowPlayingCleanCard(
                    state = state,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipNext = onSkipNext,
                    onSkipPrevious = onSkipPrevious,
                    onSeekTo = onSeekTo,
                    onOpenLibrary = { onNavigateToTab(StudioTab.MUSIQUE) }
                )
            }
        }

        // Quick-fire Jingles Soundboard directly on Studio
        item {
            StudioJingleBoardCard(
                jingles = state.jingles,
                activeJingleIds = state.activeJingleIds,
                jingleProgressById = state.jingleProgressById,
                onTriggerJingle = onTriggerJingle,
                onStopAllJingles = onStopAllJingles,
                onPickJingles = onPickJingles,
                onOpenAllJingles = { onNavigateToTab(StudioTab.MUSIQUE) }
            )
        }

        // Compact Voice Break Hero (Voice-Over OR End-of-Track)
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

        // Live Transcription directly underneath the live microphone card
        if (state.talkState == TalkState.LIVE_MIC) {
            item {
                LiveTranscriptionCard(
                    enabled = state.settings.liveTranscriptionEnabled,
                    transcription = state.transcription,
                    onToggleEnabled = onToggleLiveTranscription,
                    onClear = onClearTranscription,
                    onRetry = onRetryTranscription,
                    onCopyAll = { onNotify("Transcription copiée") }
                )
            }
        }

        // Optional & configurable Studio Teleprompter (local text or network)
        item {
            StudioPrompterCard(
                config = state.prompter,
                networkState = state.prompterNetwork,
                onToggleEnabled = onTogglePrompterEnabled,
                onOpenSettings = { showPrompterSettings = true },
                onOpenFullscreen = { showPrompterFullscreen = true },
                onRefreshNetwork = onRefreshPrompterNetwork,
                onAdvanceQueue = onAdvancePrompterQueue,
                onClearQueue = onClearPrompterQueue,
                localPushEndpoint = localPushEndpoint,
                isLocalServerLive = state.localServerConnection is ConnectionState.Live
            )
        }

        item { Spacer(modifier = Modifier.height(10.dp)) }
    }

    if (showPrompterSettings) {
        PrompterSettingsDialog(
            config = state.prompter,
            networkState = state.prompterNetwork,
            localPushEndpoint = localPushEndpoint,
            onSave = onUpdatePrompterConfig,
            onRefreshNetwork = { url ->
                onUpdatePrompterConfig(state.prompter.copy(networkUrl = url))
                onRefreshPrompterNetwork()
            },
            onNotify = onNotify,
            onDismiss = { showPrompterSettings = false }
        )
    }

    if (showPrompterFullscreen) {
        PrompterFullscreenDialog(
            config = state.prompter,
            networkState = state.prompterNetwork,
            onUpdateConfig = onUpdatePrompterConfig,
            onAdvanceQueue = onAdvancePrompterQueue,
            onOpenSettings = { showPrompterSettings = true },
            onDismiss = { showPrompterFullscreen = false }
        )
    }
}

@Composable
private fun NowPlayingCleanCard(
    state: RadioUiState,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenLibrary: () -> Unit
) {
    val np = state.nowPlaying
    val isLiveStream = state.activeSource == AudioSourceType.EXTERNAL_STREAM
    val isEmptyLocal = state.activeSource == AudioSourceType.LOCAL_FILES && state.localQueue.isEmpty()

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = StudioRack,
        border = BorderStroke(1.dp, StudioHairlineSoft),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            StudioRackElevated.copy(alpha = 0.72f),
                            StudioRack
                        )
                    )
                )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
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

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(14.dp))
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
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                StudioRackElevated,
                                                StudioObsidian
                                            )
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isLiveStream) Icons.Filled.Radio else Icons.Filled.MusicNote,
                                    contentDescription = if (isLiveStream) "Flux radio" else "Piste audio",
                                    tint = BroadcastCyan,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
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
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isEmptyLocal) "Aucun fichier importé" else np.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = StudioInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (isEmptyLocal) "Ajoutez vos titres dans l'onglet Sons" else np.artist,
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioInkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (isEmptyLocal) {
                    OutlinedButton(
                        onClick = onOpenLibrary,
                        border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Importer ma musique", color = BroadcastCyan)
                    }
                } else {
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
                            colors = SliderDefaults.colors(
                                thumbColor = BroadcastCyan,
                                activeTrackColor = BroadcastCyan,
                                inactiveTrackColor = StudioHairline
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

                    Spacer(modifier = Modifier.height(6.dp))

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
                                .size(54.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onTogglePlayPause)
                                .testTag("transport_play_pause_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (np.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (np.isPlaying) "Pause" else "Lire",
                                    tint = StudioObsidian,
                                    modifier = Modifier.size(30.dp)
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
}
