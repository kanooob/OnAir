package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AudioSourceType
import com.example.model.InputDeviceItem
import com.example.model.MixerState
import com.example.model.OutputDeviceItem
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.CueAmber
import com.example.ui.theme.OnAirCrimson
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioHairlineSoft
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSubtle
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioRack
import com.example.ui.theme.StudioRackElevated
import kotlin.math.roundToInt

/**
 * Dropdown selector for the physical microphone input (single choice).
 */
@Composable
fun MicInputDropdownField(
    label: String,
    inputDevices: List<InputDeviceItem>,
    selectedMicId: Int?,
    onSelectMic: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = inputDevices.firstOrNull { it.id == selectedMicId } ?: inputDevices.firstOrNull()

    Box(modifier = modifier.fillMaxWidth()) {
        DropdownSelectorSurface(
            label = label,
            value = selected?.name ?: "Micro du téléphone",
            hint = selected?.categoryLabel ?: "Auto",
            icon = when {
                selected?.isBluetooth == true -> Icons.Filled.BluetoothAudio
                selected?.isUsb == true -> Icons.Filled.Usb
                selected?.isWired == true -> Icons.Filled.Headphones
                else -> Icons.Filled.Mic
            },
            accent = OnAirCrimson,
            expanded = expanded,
            onClick = { expanded = true },
            testTag = "dropdown_mic_input"
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .background(StudioRackElevated)
                .width(300.dp)
        ) {
            if (inputDevices.isEmpty()) {
                DropdownMenuItem(
                    text = { Text("Aucun micro externe détecté", color = StudioInkMuted) },
                    onClick = { expanded = false }
                )
            } else {
                inputDevices.forEach { dev ->
                    val isSelected = dev.id == selected?.id
                    DropdownMenuItem(
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = when {
                                        dev.isBluetooth -> Icons.Filled.BluetoothAudio
                                        dev.isUsb -> Icons.Filled.Usb
                                        dev.isWired -> Icons.Filled.Headphones
                                        else -> Icons.Filled.Mic
                                    },
                                    contentDescription = null,
                                    tint = if (isSelected) OnAirCrimson else StudioInkMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(dev.name, color = StudioInk, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(dev.categoryLabel, color = StudioInkSubtle, style = MaterialTheme.typography.bodySmall)
                                }
                                if (isSelected) {
                                    Icon(Icons.Filled.Check, contentDescription = "Sélectionné", tint = OnAirCrimson, modifier = Modifier.size(18.dp))
                                }
                            }
                        },
                        onClick = {
                            onSelectMic(dev.id)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

/**
 * Single-choice dropdown for the active music source (only one source plays at a time).
 */
@Composable
fun MusicSourcesDropdownField(
    label: String,
    enabledSources: Set<AudioSourceType>,
    activeSource: AudioSourceType,
    onToggleSource: (AudioSourceType) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val summary = activeSource.label
    val hint = "Audio décodé et diffusé en direct"

    Box(modifier = modifier.fillMaxWidth()) {
        DropdownSelectorSurface(
            label = label,
            value = summary,
            hint = hint,
            icon = when (activeSource) {
                AudioSourceType.LOCAL_FILES -> Icons.Filled.LibraryMusic
                AudioSourceType.EXTERNAL_STREAM -> Icons.Filled.Podcasts
            },
            accent = BroadcastCyan,
            expanded = expanded,
            onClick = { expanded = true },
            testTag = "dropdown_music_sources"
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .background(StudioRackElevated)
                .width(320.dp)
        ) {
            Text(
                text = "1 seule source audio active à la fois",
                style = MaterialTheme.typography.bodySmall,
                color = StudioInkSubtle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            AudioSourceType.entries.forEach { source ->
                val selected = source == activeSource
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = when (source) {
                                    AudioSourceType.LOCAL_FILES -> Icons.Filled.LibraryMusic
                                    AudioSourceType.EXTERNAL_STREAM -> Icons.Filled.Podcasts
                                },
                                contentDescription = null,
                                tint = if (selected) BroadcastCyan else StudioInkMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(source.label, color = StudioInk, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    source.description,
                                    color = StudioInkSubtle,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (selected) {
                                Icon(Icons.Filled.Check, contentDescription = "Active", tint = BroadcastCyan, modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    onClick = {
                        onToggleSource(source)
                        expanded = false
                    }
                )
            }
        }
    }
}

/**
 * Dropdown for the single physical monitoring output device plus optional network broadcast outputs
 * (Icecast and/or local Wi-Fi HTTP server).
 */
@Composable
fun BroadcastOutputsDropdownField(
    label: String,
    outputDevices: List<OutputDeviceItem>,
    mixer: MixerState,
    onToggleOutputDevice: (Int) -> Unit,
    onToggleWebRadio: () -> Unit,
    onToggleLocalWifi: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedDevice = outputDevices.firstOrNull { mixer.enabledOutputDeviceIds.contains(it.id) }
    val selectedNames = buildList {
        selectedDevice?.let { add(it.categoryLabel) }
        if (mixer.webRadioOutputEnabled) add("Webradio")
        if (mixer.localWifiOutputEnabled) add("Wi-Fi local")
    }

    val summary = when (selectedNames.size) {
        0 -> "Choisir une sortie"
        1 -> when {
            selectedDevice != null && !selectedDevice.isConnected -> "${selectedDevice.name} (déconnecté)"
            selectedDevice != null -> selectedDevice.name
            else -> selectedNames.first()
        }
        else -> selectedNames.joinToString(" + ")
    }
    val hint = when {
        selectedDevice != null && !selectedDevice.isConnected ->
            "Périphérique mémorisé · Déconnecté (repris à la reconnexion)"
        selectedDevice != null && (mixer.webRadioOutputEnabled || mixer.localWifiOutputEnabled) ->
            "Écoute locale : ${selectedDevice.name} · Diffusion réseau active"
        selectedDevice != null -> "Écoute locale uniquement (1 appareil à la fois)"
        selectedNames.isNotEmpty() -> "Diffusion réseau active (écoute locale coupée)"
        else -> "Enceinte, Bluetooth, Webradio…"
    }

    Box(modifier = modifier.fillMaxWidth()) {
        DropdownSelectorSurface(
            label = label,
            value = summary,
            hint = hint,
            icon = Icons.Filled.CellTower,
            accent = SignalEmerald,
            expanded = expanded,
            onClick = { expanded = true },
            testTag = "dropdown_outputs"
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .background(StudioRackElevated)
                .width(320.dp)
        ) {
            Text(
                text = "Écoute locale (1 seul appareil à la fois)",
                style = MaterialTheme.typography.bodySmall,
                color = StudioInkSubtle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            outputDevices.forEach { dev ->
                val selected = selectedDevice?.id == dev.id
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = when {
                                    dev.isBluetooth -> Icons.Filled.BluetoothAudio
                                    dev.isUsb -> Icons.Filled.Usb
                                    dev.isWired -> Icons.Filled.Headphones
                                    else -> Icons.Filled.Speaker
                                },
                                contentDescription = null,
                                    tint = when {
                                        selected && !dev.isConnected -> CueAmber
                                        selected -> SignalEmerald
                                        !dev.isConnected -> CueAmber.copy(alpha = 0.85f)
                                        else -> StudioInkMuted
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        dev.name,
                                        color = if (selected && !dev.isConnected) CueAmber else StudioInk,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        if (dev.isConnected) dev.categoryLabel else "${dev.categoryLabel} · Déconnecté",
                                        color = if (dev.isConnected) StudioInkSubtle else CueAmber,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = if (dev.isConnected) "Sélectionnée" else "Mémorisée (déconnectée)",
                                        tint = if (dev.isConnected) SignalEmerald else CueAmber,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                        }
                    },
                    onClick = { onToggleOutputDevice(dev.id) }
                )
            }

            HorizontalDivider(color = StudioHairline, modifier = Modifier.padding(vertical = 4.dp))
            Text(
                text = "Diffusion en ligne",
                style = MaterialTheme.typography.bodySmall,
                color = StudioInkSubtle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )

            DropdownMenuItem(
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = mixer.webRadioOutputEnabled,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = OnAirCrimson,
                                checkmarkColor = StudioInk,
                                uncheckedColor = StudioInkSubtle
                            )
                        )
                        Icon(Icons.Filled.CellTower, contentDescription = null, tint = if (mixer.webRadioOutputEnabled) OnAirCrimson else StudioInkMuted, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Webradio en ligne (Icecast)", color = StudioInk, style = MaterialTheme.typography.bodyMedium)
                            Text("Diffuse sur votre serveur public", color = StudioInkSubtle, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                onClick = onToggleWebRadio
            )

            DropdownMenuItem(
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = mixer.localWifiOutputEnabled,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = SignalEmerald,
                                checkmarkColor = StudioObsidian,
                                uncheckedColor = StudioInkSubtle
                            )
                        )
                        Icon(Icons.Filled.Wifi, contentDescription = null, tint = if (mixer.localWifiOutputEnabled) SignalEmerald else StudioInkMuted, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Serveur Wi-Fi local", color = StudioInk, style = MaterialTheme.typography.bodyMedium)
                            Text("Écoutable sur le même réseau", color = StudioInkSubtle, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                onClick = onToggleLocalWifi
            )
        }
    }
}

@Composable
private fun DropdownSelectorSurface(
    label: String,
    value: String,
    hint: String,
    icon: ImageVector,
    accent: Color,
    expanded: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = StudioRack,
        border = BorderStroke(
            1.dp,
            if (expanded) accent.copy(alpha = 0.75f) else StudioHairlineSoft
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkSubtle
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleSmall,
                    color = StudioInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (hint.isNotBlank()) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = Icons.Filled.ExpandMore,
                contentDescription = "Ouvrir le menu $label",
                tint = StudioInkMuted,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
fun MixerVolumeFaderRow(
    title: String,
    value: Float,
    muted: Boolean,
    accent: Color,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (muted) StudioInkSubtle else StudioInk,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (muted) "Muet" else "${(value * 100).roundToInt()} %",
                style = MaterialTheme.typography.labelMedium,
                color = if (muted) OnAirCrimson else accent
            )
            IconButton(onClick = onToggleMute) {
                Icon(
                    imageVector = if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                    contentDescription = if (muted) "Réactiver $title" else "Couper $title",
                    tint = if (muted) OnAirCrimson else StudioInkMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Slider(
            value = if (muted) 0f else value.coerceIn(valueRange),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = if (muted) StudioInkSubtle else accent,
                activeTrackColor = if (muted) StudioInkSubtle else accent,
                inactiveTrackColor = StudioHairline
            )
        )
        Spacer(modifier = Modifier.height(2.dp))
    }
}
