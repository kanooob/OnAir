package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AudioSourceType
import com.example.model.TalkState
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
import com.example.ui.theme.CueAmber
import com.example.ui.theme.CueAmberDim
import com.example.ui.theme.OnAirCrimson
import com.example.ui.theme.OnAirCrimsonDim
import com.example.ui.theme.OnAirCrimsonGlow
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.SignalEmeraldDim
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSubtle
import com.example.ui.theme.StudioRack
import com.example.ui.theme.StudioRackElevated

@Composable
fun OnAirBadge(
    label: String,
    activeColor: Color,
    backgroundColor: Color,
    pulsing: Boolean,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "on_air_pulse")
    val alpha by if (pulsing) {
        infinite.animateFloat(
            initialValue = 1f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(750, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "dot_alpha"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    }

    Surface(
        modifier = modifier,
        color = backgroundColor,
        shape = RoundedCornerShape(99.dp),
        border = BorderStroke(1.dp, activeColor.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(activeColor.copy(alpha = alpha))
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = activeColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun StudioVuMeter(
    level: Float,
    label: String,
    accentLabel: String,
    segments: Int = 24,
    modifier: Modifier = Modifier
) {
    val animatedLevel by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
        label = "vu_level"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = StudioInkSubtle
            )
            Text(
                text = accentLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (animatedLevel > 0.82f) OnAirCrimsonGlow else StudioInkMuted
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
        ) {
            val gap = 3.dp.toPx()
            val segWidth = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(2f)
            val activeCount = (animatedLevel * segments).toInt()
            for (i in 0 until segments) {
                val frac = i.toFloat() / segments.toFloat()
                val litColor = when {
                    frac >= 0.82f -> OnAirCrimson
                    frac >= 0.62f -> CueAmber
                    else -> SignalEmerald
                }
                val color = if (i < activeCount) litColor else StudioHairline.copy(alpha = 0.45f)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(i * (segWidth + gap), 0f),
                    size = Size(segWidth, size.height),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
            }
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    icon: ImageVector? = null,
    badge: String? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = BroadcastCyan,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = StudioInkMuted
            )
        }
        if (!badge.isNullOrBlank()) {
            Surface(
                color = StudioRackElevated,
                shape = RoundedCornerShape(99.dp),
                border = BorderStroke(1.dp, StudioHairline)
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioInk,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
fun SourcePillSelector(
    activeSource: AudioSourceType,
    onSelect: (AudioSourceType) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = StudioRack,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, StudioHairline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AudioSourceType.entries.forEach { source ->
                val selected = source == activeSource
                val bg by animateColorAsState(
                    targetValue = if (selected) BroadcastCyanDim else Color.Transparent,
                    label = "src_bg"
                )
                val borderCol by animateColorAsState(
                    targetValue = if (selected) BroadcastCyan.copy(alpha = 0.6f) else Color.Transparent,
                    label = "src_border"
                )
                val textCol by animateColorAsState(
                    targetValue = if (selected) BroadcastCyan else StudioInkMuted,
                    label = "src_text"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(bg)
                        .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                        .clickable { onSelect(source) }
                        .testTag("source_tab_${source.name.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = source.shortLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = textCol,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun TalkControlHeroCard(
    talkState: TalkState,
    talkMode: com.example.model.TalkMode,
    isVoiceOverActive: Boolean,
    remainingMs: Long,
    hasDuration: Boolean,
    micLevelNormalized: Float,
    micDb: Float,
    micElapsedMs: Long,
    hasMicPermission: Boolean,
    onSelectTalkMode: (com.example.model.TalkMode) -> Unit,
    onMainTalkClick: () -> Unit,
    onInstantTalkClick: () -> Unit,
    onRequestMicPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "mic_pulse")
    val pulseScale by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse_scale"
    )

    val (cardBorder, accent, dimBg, headline, buttonLabel) = when (talkState) {
        TalkState.IDLE -> if (talkMode == com.example.model.TalkMode.VOICE_OVER) {
            TalkCardVisuals(
                border = StudioHairline,
                accent = OnAirCrimson,
                dimBg = OnAirCrimsonDim,
                headline = "Micro · Voice-Over",
                buttonLabel = "Ouvrir micro"
            )
        } else {
            TalkCardVisuals(
                border = StudioHairline,
                accent = OnAirCrimson,
                dimBg = OnAirCrimsonDim,
                headline = if (hasDuration) "Micro · Fin du titre" else "Micro direct",
                buttonLabel = "Fin du titre"
            )
        }
        TalkState.ARMED_END_OF_TRACK -> TalkCardVisuals(
            border = CueAmber,
            accent = CueAmber,
            dimBg = CueAmberDim,
            headline = if (remainingMs > 0L) "Programmé (${formatDuration(remainingMs)})" else "Fin du titre",
            buttonLabel = "Annuler"
        )
        TalkState.LIVE_MIC -> TalkCardVisuals(
            border = OnAirCrimson,
            accent = OnAirCrimson,
            dimBg = OnAirCrimsonDim,
            headline = if (isVoiceOverActive) "Voice-Over · ${formatDuration(micElapsedMs)}" else "À l'antenne · ${formatDuration(micElapsedMs)}",
            buttonLabel = if (isVoiceOverActive) "Fermer" else "Rendre"
        )
        TalkState.RESUMING -> TalkCardVisuals(
            border = SignalEmerald,
            accent = SignalEmerald,
            dimBg = SignalEmeraldDim,
            headline = "Reprise…",
            buttonLabel = "Reprise…"
        )
    }

    val isPulsing = talkState == TalkState.LIVE_MIC || talkState == TalkState.ARMED_END_OF_TRACK

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = StudioRack,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(if (talkState == TalkState.IDLE) 1.dp else 1.5.dp, cardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            dimBg.copy(alpha = if (talkState == TalkState.IDLE) 0.14f else 0.5f),
                            StudioRack
                        )
                    )
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isPulsing) {
                        Box(
                            modifier = Modifier
                                .size(62.dp)
                                .scale(pulseScale)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.2f))
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .clickable(enabled = talkState != TalkState.RESUMING) {
                                if (!hasMicPermission) onRequestMicPermission() else onMainTalkClick()
                            }
                            .testTag("main_talk_button"),
                        color = if (talkState == TalkState.LIVE_MIC) OnAirCrimson else dimBg,
                        shape = CircleShape,
                        border = BorderStroke(1.5.dp, accent)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when (talkState) {
                                    TalkState.IDLE -> if (hasMicPermission) Icons.Filled.Mic else Icons.Filled.MicOff
                                    TalkState.ARMED_END_OF_TRACK -> Icons.Filled.Schedule
                                    TalkState.LIVE_MIC -> Icons.Filled.GraphicEq
                                    TalkState.RESUMING -> Icons.Filled.PlayArrow
                                },
                                contentDescription = buttonLabel,
                                tint = if (talkState == TalkState.LIVE_MIC) StudioInk else accent,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (talkState == TalkState.ARMED_END_OF_TRACK) CueAmber else StudioInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (talkState == TalkState.IDLE) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.example.model.TalkMode.entries.forEach { mode ->
                                val selected = mode == talkMode
                                val label = if (mode == com.example.model.TalkMode.END_OF_TRACK) "Fin" else "Voice-Over"
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = if (selected) OnAirCrimsonDim else StudioRackElevated,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) OnAirCrimson.copy(alpha = 0.65f) else StudioHairline
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(99.dp))
                                        .clickable { onSelectTalkMode(mode) }
                                        .testTag("talk_mode_${mode.name.lowercase()}")
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) OnAirCrimsonGlow else StudioInkMuted,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                OnAirBadge(
                    label = when (talkState) {
                        TalkState.IDLE -> "Veille"
                        TalkState.ARMED_END_OF_TRACK -> "Prêt"
                        TalkState.LIVE_MIC -> "ON AIR"
                        TalkState.RESUMING -> "Reprise"
                    },
                    activeColor = when (talkState) {
                        TalkState.IDLE -> StudioInkMuted
                        TalkState.ARMED_END_OF_TRACK -> CueAmber
                        TalkState.LIVE_MIC -> OnAirCrimsonGlow
                        TalkState.RESUMING -> SignalEmerald
                    },
                    backgroundColor = when (talkState) {
                        TalkState.IDLE -> StudioRackElevated
                        TalkState.ARMED_END_OF_TRACK -> CueAmberDim
                        TalkState.LIVE_MIC -> OnAirCrimsonDim
                        TalkState.RESUMING -> SignalEmeraldDim
                    },
                    pulsing = isPulsing
                )
            }

            if (talkState == TalkState.LIVE_MIC) {
                StudioVuMeter(
                    level = micLevelNormalized,
                    label = "Niveau micro",
                    accentLabel = formatDb(micDb)
                )
            }

            if (!hasMicPermission) {
                Button(
                    onClick = onRequestMicPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("grant_mic_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = OnAirCrimson),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Autoriser le micro")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onMainTalkClick,
                        enabled = talkState != TalkState.RESUMING,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("primary_talk_cta"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = when (talkState) {
                                TalkState.IDLE -> OnAirCrimson
                                TalkState.ARMED_END_OF_TRACK -> CueAmber
                                TalkState.LIVE_MIC -> SignalEmerald
                                TalkState.RESUMING -> SignalEmeraldDim
                            },
                            contentColor = when (talkState) {
                                TalkState.ARMED_END_OF_TRACK, TalkState.LIVE_MIC -> com.example.ui.theme.StudioObsidian
                                else -> StudioInk
                            }
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = buttonLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    if (talkState == TalkState.IDLE || talkState == TalkState.ARMED_END_OF_TRACK) {
                        OutlinedButton(
                            onClick = onInstantTalkClick,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("instant_talk_button"),
                            border = BorderStroke(1.dp, StudioHairline),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Bolt,
                                contentDescription = null,
                                tint = BroadcastCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Solo",
                                style = MaterialTheme.typography.labelLarge,
                                color = StudioInk,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class TalkCardVisuals(
    val border: Color,
    val accent: Color,
    val dimBg: Color,
    val headline: String,
    val buttonLabel: String
)

@Composable
fun StatusToastBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = StudioRackElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.55f)),
        tonalElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = SignalEmerald,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = StudioInk,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Fermer le message",
                    tint = StudioInkMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
