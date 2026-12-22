package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.example.model.ConnectionState
import com.example.model.IcecastConfig
import com.example.model.LocalServerConfig
import com.example.model.RadioSettings
import com.example.model.RadioUiState
import com.example.model.SettingsSection
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
import com.example.ui.theme.CueAmber
import com.example.ui.theme.OnAirCrimson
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
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: RadioUiState,
    currentSection: SettingsSection,
    onSelectSection: (SettingsSection) -> Unit,
    onUpdateRadioIdentity: (name: String, genre: String, description: String) -> Unit,
    onUpdateSettings: (RadioSettings) -> Unit,
    onSendMetadataNow: () -> Unit,
    onUpdateIcecastConfig: (IcecastConfig) -> Unit,
    onToggleIcecast: () -> Unit,
    onUpdateLocalServerConfig: (LocalServerConfig) -> Unit,
    onToggleLocalServer: () -> Unit,
    onOpenLocalStreamBrowser: () -> Unit,
    onSelectMicInput: (Int) -> Unit,
    onSetPhoneOutputEnabled: (Boolean) -> Unit,
    onToggleOutputDevice: (Int) -> Unit,
    onRefreshDevices: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedContent(
        targetState = currentSection,
        transitionSpec = {
            if (targetState == SettingsSection.HOME) {
                (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith
                    (slideOutHorizontally { it / 4 } + fadeOut())
            } else {
                (slideInHorizontally { it / 4 } + fadeIn()) togetherWith
                    (slideOutHorizontally { -it / 4 } + fadeOut())
            }
        },
        label = "settings_navigation",
        modifier = modifier.fillMaxSize()
    ) { section ->
        when (section) {
            SettingsSection.HOME -> SettingsHomeMenu(
                state = state,
                onSelectSection = onSelectSection,
                onRequestMicPermission = onRequestMicPermission,
                onRequestBluetoothPermission = onRequestBluetoothPermission
            )

            SettingsSection.IDENTITY -> SettingsSubPageContainer(
                title = section.title,
                subtitle = "Nom, genre, description et métadonnées envoyées.",
                onBack = { onSelectSection(SettingsSection.HOME) }
            ) {
                SettingsIdentityContent(
                    state = state,
                    onUpdateRadioIdentity = onUpdateRadioIdentity,
                    onUpdateSettings = onUpdateSettings,
                    onSendMetadataNow = onSendMetadataNow
                )
            }

            SettingsSection.BROADCAST -> SettingsSubPageContainer(
                title = section.title,
                subtitle = "Réseau local, serveur webradio et sortie du téléphone.",
                onBack = { onSelectSection(SettingsSection.HOME) }
            ) {
                SettingsBroadcastContent(
                    state = state,
                    onEditIdentity = { onSelectSection(SettingsSection.IDENTITY) },
                    onUpdateSettings = onUpdateSettings,
                    onUpdateIcecastConfig = onUpdateIcecastConfig,
                    onToggleIcecast = onToggleIcecast,
                    onUpdateLocalServerConfig = onUpdateLocalServerConfig,
                    onToggleLocalServer = onToggleLocalServer,
                    onOpenLocalStreamBrowser = onOpenLocalStreamBrowser,
                    onSetPhoneOutputEnabled = onSetPhoneOutputEnabled,
                    onToggleOutputDevice = onToggleOutputDevice,
                    onRefreshDevices = onRefreshDevices,
                    onOpenBluetoothSettings = onOpenBluetoothSettings,
                    onOpenSoundSettings = onOpenSoundSettings,
                    onNotify = onNotify
                )
            }

            SettingsSection.MICROPHONE -> SettingsSubPageContainer(
                title = section.title,
                subtitle = "Entrée micro, Voice-Over et comportement en direct.",
                onBack = { onSelectSection(SettingsSection.HOME) }
            ) {
                SettingsMicrophoneContent(
                    state = state,
                    onSelectMicInput = onSelectMicInput,
                    onRefreshDevices = onRefreshDevices,
                    onUpdateSettings = onUpdateSettings,
                    onRequestMicPermission = onRequestMicPermission
                )
            }
        }
    }
}

@Composable
private fun SettingsHomeMenu(
    state: RadioUiState,
    onSelectSection: (SettingsSection) -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestBluetoothPermission: () -> Unit
) {
    var expandSemVer by remember { mutableStateOf(false) }
    val semVer = state.semVerInfo
    val parts = semVer.versionName.split(".")
    val major = parts.getOrNull(0) ?: "1"
    val minor = parts.getOrNull(1) ?: "6"
    val patch = parts.getOrNull(2) ?: "0"

    val localLive = state.localServerConnection is ConnectionState.Live
    val iceLive = state.icecastConnection is ConnectionState.Live
    val phoneLive = state.isPhoneBroadcastLive
    val activeOutputDevice = state.outputDevices
        .firstOrNull { state.mixer.enabledOutputDeviceIds.contains(it.id) }
        ?: state.outputDevices.firstOrNull { it.isActive }
    val activeOutputName = when {
        !state.settings.phoneOutputEnabled -> "Son tel coupé"
        activeOutputDevice != null && !activeOutputDevice.isConnected -> "${activeOutputDevice.name} (déconnecté)"
        activeOutputDevice != null -> activeOutputDevice.name
        state.savedOutputDevice != null -> "${state.savedOutputDevice.name} (déconnecté)"
        else -> "Sortie auto"
    }
    val activeMicName = state.inputDevices
        .firstOrNull { it.id == state.mixer.selectedMicInputId }
        ?.name ?: "Micro par défaut"

    val identitySummary = buildString {
        append(state.icecastConfig.stationName.ifBlank { "OnAir" })
        if (state.icecastConfig.stationGenre.isNotBlank()) {
            append(" · ")
            append(state.icecastConfig.stationGenre)
        }
    }
    val broadcastSummary = buildString {
        val targets = buildList {
            if (state.settings.broadcastLocalWifiEnabled) add("Wi-Fi")
            if (state.settings.broadcastIcecastEnabled) add("Webradio")
            if (state.settings.phoneOutputEnabled) add("Téléphone")
        }
        if (targets.isNotEmpty()) {
            append(targets.joinToString(" + "))
            append(" · ")
        } else {
            append("Aucune cible · ")
        }
        append(activeOutputName)
    }
    val micSummary = if (!state.hasMicPermission) {
        "Autorisation micro à activer"
    } else {
        "$activeMicName · Voice-Over ${(state.settings.talkOverDuckVolume * 100).roundToInt()} %"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column {
                Text("Réglages", style = MaterialTheme.typography.headlineMedium, color = StudioInk)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    "Choisissez une catégorie pour configurer votre station.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkMuted
                )
            }
        }

        item {
            SettingsMenuCard(
                title = "Identité de la radio",
                subtitle = identitySummary,
                icon = Icons.Filled.Radio,
                accent = BroadcastCyan,
                onClick = { onSelectSection(SettingsSection.IDENTITY) },
                testTag = "settings_menu_identity"
            )
        }

        item {
            SettingsMenuCard(
                title = "Diffusion de la radio",
                subtitle = broadcastSummary,
                icon = Icons.Filled.CellTower,
                accent = SignalEmerald,
                badgeLabel = if (localLive || iceLive || phoneLive) "EN DIRECT" else null,
                onClick = { onSelectSection(SettingsSection.BROADCAST) },
                testTag = "settings_menu_broadcast"
            )
        }

        item {
            SettingsMenuCard(
                title = "Micro",
                subtitle = micSummary,
                icon = Icons.Filled.Mic,
                accent = if (state.hasMicPermission) OnAirCrimson else CueAmber,
                badgeLabel = if (!state.hasMicPermission) "À ACTIVER" else null,
                badgeColor = CueAmber,
                onClick = { onSelectSection(SettingsSection.MICROPHONE) },
                testTag = "settings_menu_microphone"
            )
        }

        // Compact Permissions section
        item {
            Spacer(modifier = Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = StudioRack,
                border = BorderStroke(1.dp, StudioHairlineSoft),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Autorisations", style = MaterialTheme.typography.titleMedium, color = StudioInk)
                    PermissionRow(Icons.Filled.Mic, "Microphone", state.hasMicPermission, onRequestMicPermission)
                    PermissionRow(Icons.Filled.BluetoothAudio, "Bluetooth", state.hasBluetoothPermission, onRequestBluetoothPermission)
                }
            }
        }

        // Collapsed SemVer card
        item {
            ExpandableSectionCard(
                title = "Version v${semVer.versionName} (SemVer)",
                subtitle = "${semVer.appId} · Build ${semVer.versionCode}",
                icon = Icons.Filled.CheckCircle,
                accent = BroadcastCyan,
                expanded = expandSemVer,
                onToggle = { expandSemVer = !expandSemVer }
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SemVerDigitChip("MAJEUR", major, Modifier.weight(1f))
                    SemVerDigitChip("MINEUR", minor, Modifier.weight(1f))
                    SemVerDigitChip("PATCH", patch, Modifier.weight(1f))
                }
                Text(semVer.majorJustification, style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)
                Text(semVer.minorJustification, style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)
                Text(semVer.patchJustification, style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)

                semVer.changelog.forEach { entry ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = StudioRackElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "v${entry.version} — ${entry.summary}",
                                style = MaterialTheme.typography.labelSmall,
                                color = SignalEmerald
                            )
                            entry.details.forEach { line ->
                                Text("• $line", style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun SettingsSubPageContainer(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Retour aux réglages",
                        tint = StudioInk
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, color = StudioInk)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)
                }
            }
        }
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
        item { Spacer(modifier = Modifier.height(14.dp)) }
    }
}

@Composable
private fun SettingsMenuCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    testTag: String,
    badgeLabel: String? = null,
    badgeColor: Color = SignalEmerald
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = StudioRack,
        border = BorderStroke(1.dp, StudioHairlineSoft),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = StudioInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (badgeLabel != null) {
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = if (badgeColor == SignalEmerald) SignalEmeraldDim else badgeColor.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = badgeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Ouvrir $title",
                tint = StudioInkSubtle
            )
        }
    }
}

@Composable
private fun ExpandableSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = StudioRack,
        border = BorderStroke(1.dp, StudioHairlineSoft),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = StudioInk)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = StudioInkMuted, maxLines = 1)
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Réduire" else "Ouvrir",
                    tint = StudioInkMuted
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
internal fun SliderSettingRow(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = StudioInk)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = BroadcastCyan)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = BroadcastCyan,
                activeTrackColor = BroadcastCyan,
                inactiveTrackColor = StudioHairline
            )
        )
    }
}

@Composable
internal fun ToggleSettingRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = StudioInk, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
            colors = SwitchDefaults.colors(
                checkedThumbColor = StudioObsidian,
                checkedTrackColor = BroadcastCyan,
                uncheckedTrackColor = StudioRackElevated
            )
        )
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    granted: Boolean,
    onGrant: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(StudioRackElevated.copy(alpha = 0.7f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = if (granted) SignalEmerald else CueAmber, modifier = Modifier.size(18.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, color = StudioInk, modifier = Modifier.weight(1f))
        if (granted) {
            Text("OK", style = MaterialTheme.typography.labelSmall, color = SignalEmerald)
        } else {
            OutlinedButton(
                onClick = onGrant,
                border = BorderStroke(1.dp, CueAmber),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text("Activer", style = MaterialTheme.typography.labelSmall, color = CueAmber) }
        }
    }
}

@Composable
private fun SemVerDigitChip(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = BroadcastCyanDim.copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = BroadcastCyan)
            Text(label, style = MaterialTheme.typography.labelSmall, color = StudioInkSubtle)
        }
    }
}
