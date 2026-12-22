package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionDisabled
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.PrompterConfig
import com.example.model.PrompterNetworkState
import com.example.model.PrompterSourceMode
import com.example.model.PrompterTextTone
import com.example.model.TranscriptionUiState
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
import com.example.ui.theme.CueAmber
import com.example.ui.theme.OnAirCrimson
import com.example.ui.theme.OnAirCrimsonDim
import com.example.ui.theme.OnAirCrimsonGlow
import com.example.ui.theme.OnAirOliveGlow
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioHairlineSoft
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSubtle
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioRack
import com.example.ui.theme.StudioRackElevated
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Displayed directly below the live microphone card while TalkState.LIVE_MIC is active.
 * Always pins the latest spoken phrase at the very top (partial hypothesis first, then lines[0]).
 */
@Composable
fun LiveTranscriptionCard(
    enabled: Boolean,
    transcription: TranscriptionUiState,
    onToggleEnabled: (Boolean) -> Unit,
    onClear: () -> Unit,
    onRetry: () -> Unit,
    onCopyAll: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current

    if (!enabled) {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .testTag("live_transcription_disabled_bar"),
            shape = RoundedCornerShape(18.dp),
            color = StudioRack,
            border = BorderStroke(1.dp, StudioHairlineSoft)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ClosedCaptionDisabled,
                    contentDescription = null,
                    tint = StudioInkSubtle,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Transcription désactivée",
                    style = MaterialTheme.typography.titleSmall,
                    color = StudioInkMuted,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = false,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = StudioObsidian,
                        checkedTrackColor = BroadcastCyan,
                        uncheckedTrackColor = StudioRackElevated
                    ),
                    modifier = Modifier.testTag("transcription_toggle_switch")
                )
            }
        }
        return
    }

    val infinite = rememberInfiniteTransition(label = "tx_pulse")
    val dotAlpha by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "tx_dot_alpha"
    )

    val hasContent = transcription.partialText.isNotBlank() || transcription.lines.isNotEmpty()
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_transcription_card"),
        shape = RoundedCornerShape(20.dp),
        color = StudioRack,
        border = BorderStroke(
            1.dp,
            if (transcription.errorMessage != null) CueAmber.copy(alpha = 0.6f)
            else OnAirCrimson.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(OnAirCrimsonDim.copy(alpha = 0.14f))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                transcription.errorMessage != null -> CueAmber
                                transcription.isListening -> OnAirCrimsonGlow.copy(alpha = dotAlpha)
                                else -> StudioInkSubtle
                            }
                        )
                )
                Icon(
                    imageVector = Icons.Filled.ClosedCaption,
                    contentDescription = null,
                    tint = BroadcastCyan,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Transcription en direct",
                        style = MaterialTheme.typography.titleSmall,
                        color = StudioInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = transcription.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = true,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = StudioObsidian,
                        checkedTrackColor = BroadcastCyan,
                        uncheckedTrackColor = StudioRackElevated
                    ),
                    modifier = Modifier.testTag("transcription_toggle_switch")
                )
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (transcription.isUsingOnDevice) SignalEmerald.copy(alpha = 0.12f) else CueAmber.copy(alpha = 0.12f),
                border = BorderStroke(
                    1.dp,
                    if (transcription.isUsingOnDevice) SignalEmerald.copy(alpha = 0.45f) else CueAmber.copy(alpha = 0.45f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("transcription_engine_label")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!transcription.isUsingOnDevice) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = CueAmber,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = transcription.engineLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (transcription.isUsingOnDevice) SignalEmerald else CueAmber
                    )
                }
            }

            if (hasContent) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = {
                            val combined = buildList {
                                if (transcription.partialText.isNotBlank()) add(transcription.partialText)
                                transcription.lines.forEach { add(it.text) }
                            }.joinToString("\n")
                            clipboard.setText(AnnotatedString(combined))
                            onCopyAll(combined)
                        },
                        modifier = Modifier.testTag("transcription_copy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copier la transcription",
                            tint = BroadcastCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onClear,
                        modifier = Modifier.testTag("transcription_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Effacer la transcription",
                            tint = StudioInkMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(visible = transcription.errorMessage != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CueAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = transcription.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = CueAmber,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onRetry,
                            border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.7f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("transcription_retry_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                tint = CueAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Réessayer", color = CueAmber, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StudioObsidian.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, StudioHairlineSoft),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp, max = 180.dp)
            ) {
                val scrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!hasContent) {
                        Text(
                            text = "En attente de parole…",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = StudioInkSubtle
                        )
                    } else {
                        if (transcription.partialText.isNotBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "EN COURS",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = OnAirCrimsonGlow
                                )
                                Text(
                                    text = transcription.partialText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = StudioInk
                                )
                            }
                            if (transcription.lines.isNotEmpty()) {
                                HorizontalDivider(color = StudioHairlineSoft)
                            }
                        }
                        transcription.lines.forEachIndexed { idx, line ->
                            val isLatest = idx == 0 && transcription.partialText.isBlank()
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (isLatest) "DERNIÈRE PHRASE" else "PRÉCÉDENT",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isLatest) BroadcastCyan else StudioInkSubtle
                                    )
                                    Text(
                                        text = timeFormatter.format(Date(line.timestampMs)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StudioInkSubtle
                                    )
                                }
                                Text(
                                    text = line.text,
                                    style = if (isLatest) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isLatest) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isLatest) StudioInk else StudioInkMuted
                                )
                            }
                            if (idx < transcription.lines.lastIndex) {
                                HorizontalDivider(color = StudioHairlineSoft.copy(alpha = 0.7f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Optional, configurable teleprompter card for StudioScreen supporting both pre-entered
 * local text and live network text (HTTP/HTTPS pull or local Wi-Fi POST /prompter push).
 */
@Composable
fun StudioPrompterCard(
    config: PrompterConfig,
    networkState: PrompterNetworkState,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFullscreen: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onAdvanceQueue: () -> Unit,
    onClearQueue: () -> Unit,
    localPushEndpoint: String?,
    isLocalServerLive: Boolean = !localPushEndpoint.isNullOrBlank(),
    modifier: Modifier = Modifier
) {
    if (!config.enabled) {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .testTag("prompter_disabled_card"),
            shape = RoundedCornerShape(18.dp),
            color = StudioRack,
            border = BorderStroke(1.dp, StudioHairlineSoft)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Subtitles,
                    contentDescription = null,
                    tint = BroadcastCyan,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Prompteur",
                        style = MaterialTheme.typography.titleSmall,
                        color = StudioInk
                    )
                    Text(
                        text = config.sourceMode.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInkMuted
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("prompter_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = "Configurer le prompteur",
                        tint = StudioInkMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Switch(
                    checked = false,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = StudioObsidian,
                        checkedTrackColor = BroadcastCyan,
                        uncheckedTrackColor = StudioRackElevated
                    ),
                    modifier = Modifier.testTag("prompter_enable_switch")
                )
            }
        }
        return
    }

    val queue = networkState.messages
    val isSecured = config.requireAuth && config.authToken.isNotBlank()
    val displayedText = if (config.sourceMode == PrompterSourceMode.LOCAL) {
        config.localText
    } else {
        networkState.receivedText
    }
    var isScrolling by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val headId = queue.firstOrNull()?.id ?: -1L
    var firstItemHeightPx by remember(headId) { mutableIntStateOf(0) }
    var lastPoppedHeadId by remember { mutableStateOf(-1L) }

    LaunchedEffect(scrollState.value, firstItemHeightPx, queue.size, headId, config.sourceMode) {
        if (config.sourceMode == PrompterSourceMode.NETWORK &&
            queue.size > 1 &&
            firstItemHeightPx > 0 &&
            headId != lastPoppedHeadId &&
            scrollState.value >= firstItemHeightPx
        ) {
            val offsetToTrim = firstItemHeightPx
            lastPoppedHeadId = headId
            onAdvanceQueue()
            scrollState.scrollTo((scrollState.value - offsetToTrim).coerceAtLeast(0))
        }
    }

    LaunchedEffect(isScrolling, config.scrollSpeedPxPerSec, displayedText.isNotBlank()) {
        if (!isScrolling || config.scrollSpeedPxPerSec <= 0f || displayedText.isBlank()) return@LaunchedEffect
        var lastNanos = 0L
        var carry = 0f
        while (isScrolling) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = (frameNanos - lastNanos) / 1_000_000_000f
                    val deltaPx = with(density) { config.scrollSpeedPxPerSec.dp.toPx() * dt } + carry
                    val intDelta = deltaPx.toInt()
                    carry = deltaPx - intDelta
                    if (intDelta > 0) {
                        val next = (scrollState.value + intDelta).coerceAtMost(scrollState.maxValue)
                        scrollState.dispatchRawDelta(intDelta.toFloat())
                        if (next >= scrollState.maxValue && scrollState.maxValue > 0 && queue.size <= 1) {
                            isScrolling = false
                        }
                    }
                }
                lastNanos = frameNanos
            }
        }
    }

    val textColor = prompterToneColor(config.textTone)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("prompter_active_card"),
        shape = RoundedCornerShape(20.dp),
        color = StudioRack,
        border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Subtitles,
                    contentDescription = null,
                    tint = BroadcastCyan,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Prompteur",
                        style = MaterialTheme.typography.titleSmall,
                        color = StudioInk
                    )
                    val subtitle = when (config.sourceMode) {
                        PrompterSourceMode.LOCAL -> "Texte local · ${config.fontSizeSp.toInt()} sp"
                        PrompterSourceMode.NETWORK -> when {
                            networkState.isFetching -> "Réseau · Actualisation…"
                            networkState.lastSyncedAt.isNotBlank() -> "Réseau · ${networkState.lastSyncedAt}"
                            else -> "Réseau · En attente de texte"
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (config.sourceMode == PrompterSourceMode.NETWORK && networkState.errorMessage != null) {
                            CueAmber
                        } else StudioInkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = true,
                    onCheckedChange = {
                        isScrolling = false
                        onToggleEnabled(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = StudioObsidian,
                        checkedTrackColor = BroadcastCyan,
                        uncheckedTrackColor = StudioRackElevated
                    ),
                    modifier = Modifier.testTag("prompter_enable_switch")
                )
            }

            // Compact controls bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = BroadcastCyanDim,
                    border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = if (config.sourceMode == PrompterSourceMode.LOCAL) "LOCAL" else "RÉSEAU",
                        style = MaterialTheme.typography.labelSmall,
                        color = BroadcastCyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                if (isSecured) {
                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = SignalEmerald.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("prompter_secured_badge")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = "Prompteur sécurisé",
                                tint = SignalEmerald,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                if (config.sourceMode == PrompterSourceMode.NETWORK && queue.size > 1) {
                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = CueAmber.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.5f)),
                        modifier = Modifier.testTag("prompter_queue_badge")
                    ) {
                        Text(
                            text = "+${queue.size - 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = CueAmber,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                if (config.sourceMode == PrompterSourceMode.NETWORK && queue.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            if (queue.size <= 1) isScrolling = false
                            scope.launch {
                                onAdvanceQueue()
                                scrollState.scrollTo(0)
                            }
                        },
                        modifier = Modifier.testTag("prompter_advance_button")
                    ) {
                        Icon(
                            imageVector = if (queue.size > 1) Icons.Filled.SkipNext else Icons.Filled.Done,
                            contentDescription = if (queue.size > 1) "Passer au message suivant" else "Marquer comme lu",
                            tint = BroadcastCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            isScrolling = false
                            onClearQueue()
                            scope.launch { scrollState.scrollTo(0) }
                        },
                        modifier = Modifier.testTag("prompter_clear_queue_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Vider la file du prompteur",
                            tint = StudioInkMuted,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                if (config.sourceMode == PrompterSourceMode.NETWORK && config.networkUrl.isNotBlank()) {
                    IconButton(
                        onClick = onRefreshNetwork,
                        modifier = Modifier.testTag("prompter_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Actualiser le texte réseau",
                            tint = BroadcastCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        isScrolling = false
                        scope.launch { scrollState.scrollTo(0) }
                    },
                    modifier = Modifier.testTag("prompter_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = "Remonter au début",
                        tint = StudioInkMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = { isScrolling = !isScrolling },
                    enabled = displayedText.isNotBlank(),
                    modifier = Modifier.testTag("prompter_play_pause_button")
                ) {
                    Icon(
                        imageVector = if (isScrolling) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isScrolling) "Pause défilement" else "Démarrer le défilement",
                        tint = if (displayedText.isNotBlank()) SignalEmerald else StudioInkSubtle,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(
                    onClick = onOpenFullscreen,
                    modifier = Modifier.testTag("prompter_fullscreen_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Fullscreen,
                        contentDescription = "Plein écran prompteur",
                        tint = StudioInk,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("prompter_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = "Paramètres du prompteur",
                        tint = BroadcastCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (isLocalServerLive && !isSecured) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CueAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("prompter_unsecured_warning")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LockOpen,
                            contentDescription = null,
                            tint = CueAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Prompteur ouvert sans mot de passe sur le Wi-Fi local",
                            style = MaterialTheme.typography.bodySmall,
                            color = CueAmber,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onOpenSettings,
                            border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.7f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("prompter_secure_action_button")
                        ) {
                            Text("Sécuriser", color = CueAmber, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            if (config.sourceMode == PrompterSourceMode.NETWORK && networkState.errorMessage != null) {
                Text(
                    text = networkState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = CueAmber
                )
            }

            // Teleprompter reading viewport
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(StudioObsidian)
            ) {
                if (config.showReadingGuide && displayedText.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .align(Alignment.Center)
                            .background(BroadcastCyan.copy(alpha = 0.08f))
                    ) {
                        HorizontalDivider(
                            color = BroadcastCyan.copy(alpha = 0.35f),
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                        HorizontalDivider(
                            color = BroadcastCyan.copy(alpha = 0.35f),
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .graphicsLayer {
                            scaleX = if (config.mirrorHorizontal) -1f else 1f
                        }
                        .padding(horizontal = 14.dp, vertical = 20.dp)
                ) {
                    if (displayedText.isBlank()) {
                        val emptyHint = if (config.sourceMode == PrompterSourceMode.LOCAL) {
                            "Aucun texte"
                        } else if (!localPushEndpoint.isNullOrBlank()) {
                            "En attente\n$localPushEndpoint"
                        } else {
                            "En attente"
                        }
                        Text(
                            text = emptyHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioInkSubtle,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 18.dp)
                        )
                    } else if (config.sourceMode == PrompterSourceMode.NETWORK && queue.isNotEmpty()) {
                        queue.forEachIndexed { idx, item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (idx == 0) {
                                            Modifier.onSizeChanged { sz -> firstItemHeightPx = sz.height }
                                        } else Modifier
                                    )
                            ) {
                                if (idx > 0) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 14.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        HorizontalDivider(
                                            color = BroadcastCyan.copy(alpha = 0.45f),
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "À SUIVRE · ${item.receivedAt}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = BroadcastCyan
                                        )
                                        HorizontalDivider(
                                            color = BroadcastCyan.copy(alpha = 0.45f),
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                Text(
                                    text = item.text,
                                    color = if (idx == 0) textColor else textColor.copy(alpha = 0.82f),
                                    fontSize = config.fontSizeSp.sp,
                                    lineHeight = (config.fontSizeSp * config.lineHeightMultiplier).sp,
                                    textAlign = if (config.alignCenter) TextAlign.Center else TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(120.dp))
                    } else {
                        Text(
                            text = displayedText,
                            color = textColor,
                            fontSize = config.fontSizeSp.sp,
                            lineHeight = (config.fontSizeSp * config.lineHeightMultiplier).sp,
                            textAlign = if (config.alignCenter) TextAlign.Center else TextAlign.Start,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(64.dp))
                    }
                }
            }
        }
    }
}

internal fun prompterToneColor(tone: PrompterTextTone): Color = when (tone) {
    PrompterTextTone.IVORY -> StudioInk
    PrompterTextTone.OLIVE -> OnAirOliveGlow
    PrompterTextTone.AMBER -> CueAmber
}
