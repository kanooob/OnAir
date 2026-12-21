package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.JingleAccent
import com.example.model.JingleItem
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
import com.example.ui.theme.CueAmber
import com.example.ui.theme.CueAmberDim
import com.example.ui.theme.OnAirCrimson
import com.example.ui.theme.OnAirCrimsonDim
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

fun jingleAccentColor(accent: JingleAccent): Pair<Color, Color> = when (accent) {
    JingleAccent.OLIVE -> BroadcastCyan to BroadcastCyanDim
    JingleAccent.CRIMSON -> OnAirCrimson to OnAirCrimsonDim
    JingleAccent.AMBER -> CueAmber to CueAmberDim
    JingleAccent.EMERALD -> SignalEmerald to SignalEmeraldDim
}

/**
 * Compact 2-column quick-fire soundboard cartouche designed for one-handed live broadcast use.
 */
@Composable
fun StudioJingleBoardCard(
    jingles: List<JingleItem>,
    activeJingleIds: Set<String>,
    jingleProgressById: Map<String, Float>,
    onTriggerJingle: (JingleItem) -> Unit,
    onStopAllJingles: () -> Unit,
    onPickJingles: () -> Unit,
    onOpenAllJingles: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleJingles = jingles.take(6)
    val anyPlaying = activeJingleIds.isNotEmpty()

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = StudioRack,
        border = BorderStroke(1.dp, if (anyPlaying) CueAmber.copy(alpha = 0.55f) else StudioHairlineSoft)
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Jingles",
                        style = MaterialTheme.typography.titleMedium,
                        color = StudioInk
                    )
                    if (anyPlaying) {
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = CueAmberDim,
                            border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .clickable(onClick = onStopAllJingles)
                                .testTag("stop_all_jingles_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Filled.Stop, contentDescription = "Arrêter les jingles", tint = CueAmber, modifier = Modifier.size(14.dp))
                                Text("Stop", style = MaterialTheme.typography.labelSmall, color = CueAmber)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (jingles.size > 6) {
                        TextButton(
                            onClick = onOpenAllJingles,
                            modifier = Modifier.testTag("open_all_jingles_button")
                        ) {
                            Text("Tout (${jingles.size})", color = StudioInkMuted)
                        }
                    }
                    TextButton(
                        onClick = onPickJingles,
                        modifier = Modifier.testTag("studio_add_jingle_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Ajouter", color = BroadcastCyan)
                    }
                }
            }

            if (visibleJingles.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = StudioRackElevated,
                    border = BorderStroke(1.dp, StudioHairlineSoft),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onPickJingles)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Importer un jingle audio", style = MaterialTheme.typography.bodyMedium, color = StudioInkMuted)
                    }
                }
            } else {
                visibleJingles.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowItems.forEach { item ->
                            val isPlaying = activeJingleIds.contains(item.id)
                            val progress = jingleProgressById[item.id] ?: 0f
                            JinglePadButton(
                                item = item,
                                isPlaying = isPlaying,
                                progress = progress,
                                onClick = { onTriggerJingle(item) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun JinglePadButton(
    item: JingleItem,
    isPlaying: Boolean,
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (accent, dimBg) = jingleAccentColor(item.accent)
    val bgColor by animateColorAsState(
        targetValue = if (isPlaying) accent else dimBg.copy(alpha = 0.65f),
        animationSpec = tween(160),
        label = "jingle_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isPlaying) StudioObsidian else StudioInk,
        animationSpec = tween(160),
        label = "jingle_fg"
    )
    val animProgress by animateFloatAsState(
        targetValue = if (isPlaying) progress.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(90),
        label = "jingle_prog"
    )

    Surface(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("jingle_pad_${item.id}"),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(
            width = if (isPlaying) 1.5.dp else 1.dp,
            color = if (isPlaying) accent else accent.copy(alpha = 0.45f)
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (isPlaying && animProgress > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animProgress)
                        .height(4.dp)
                        .align(Alignment.BottomStart)
                        .background(StudioObsidian.copy(alpha = 0.35f))
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(
                            if (isPlaying) StudioObsidian.copy(alpha = 0.18f)
                            else accent.copy(alpha = 0.2f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.GraphicEq else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Arrêter ${item.name}" else "Diffuser ${item.name}",
                        tint = if (isPlaying) StudioObsidian else accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            isPlaying -> "En cours…"
                            item.durationMs > 0L -> formatDuration(item.durationMs)
                            item.isBuiltin -> "Studio FX"
                            else -> "Audio"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isPlaying) StudioObsidian.copy(alpha = 0.78f) else StudioInkMuted,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
