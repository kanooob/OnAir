package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.model.ConnectionState
import com.example.model.IcecastConfig
import com.example.model.LocalServerConfig
import com.example.model.RadioSettings
import com.example.model.RadioUiState
import com.example.radio.MetadataFormatter
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: RadioUiState,
    onUpdateSettings: (RadioSettings) -> Unit,
    onSendMetadataNow: () -> Unit,
    onUpdateIcecastConfig: (IcecastConfig) -> Unit,
    onToggleIcecast: () -> Unit,
    onUpdateLocalServerConfig: (LocalServerConfig) -> Unit,
    onToggleLocalServer: () -> Unit,
    onOpenLocalStreamBrowser: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val s = state.settings
    val semVer = state.semVerInfo
    val clipboard = LocalClipboardManager.current

    var expandMetadata by remember { mutableStateOf(true) }
    var expandIcecast by remember { mutableStateOf(false) }
    var expandWifi by remember { mutableStateOf(false) }
    var expandAudio by remember { mutableStateOf(true) }
    var expandSemVer by remember { mutableStateOf(true) }

    var metadataTemplate by remember(s.metadataTemplate) { mutableStateOf(s.metadataTemplate) }
    var host by remember(state.icecastConfig.host) { mutableStateOf(state.icecastConfig.host) }
    var portText by remember(state.icecastConfig.port) { mutableStateOf(state.icecastConfig.port.toString()) }
    var mount by remember(state.icecastConfig.mountPoint) { mutableStateOf(state.icecastConfig.mountPoint) }
    var username by remember(state.icecastConfig.username) { mutableStateOf(state.icecastConfig.username) }
    var password by remember(state.icecastConfig.password) { mutableStateOf(state.icecastConfig.password) }
    var stationName by remember(state.icecastConfig.stationName) { mutableStateOf(state.icecastConfig.stationName) }
    var showPassword by remember { mutableStateOf(false) }
    var localPortText by remember(state.localServerConfig.port) { mutableStateOf(state.localServerConfig.port.toString()) }

    val parts = semVer.versionName.split(".")
    val major = parts.getOrNull(0) ?: "1"
    val minor = parts.getOrNull(1) ?: "3"
    val patch = parts.getOrNull(2) ?: "0"

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text("Réglages", style = MaterialTheme.typography.headlineMedium, color = StudioInk)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    "Personnalisez les métadonnées du flux, vos serveurs, le Voice-Over et la version SemVer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkMuted
                )
            }
        }

        // Custom Stream Metadata Template Editor
        item {
            val previewText = MetadataFormatter.format(
                template = metadataTemplate,
                nowPlaying = state.nowPlaying,
                stationName = state.icecastConfig.stationName,
                talkState = state.talkState,
                activeSource = state.activeSource
            )
            ExpandableSectionCard(
                title = "Métadonnées du flux",
                subtitle = previewText,
                icon = Icons.Filled.Subtitles,
                accent = BroadcastCyan,
                expanded = expandMetadata,
                onToggle = { expandMetadata = !expandMetadata }
            ) {
                Text(
                    text = "Tapez votre texte libre et insérez les variables ci-dessous :",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkMuted
                )
                OutlinedTextField(
                    value = metadataTemplate,
                    onValueChange = {
                        metadataTemplate = it
                        onUpdateSettings(s.copy(metadataTemplate = it))
                    },
                    label = { Text("Modèle de métadonnées") },
                    placeholder = { Text(MetadataFormatter.DEFAULT_TEMPLATE) },
                    colors = studioTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("metadata_template_input")
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetadataFormatter.AVAILABLE_VARIABLES.forEach { (token, label) ->
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = BroadcastCyanDim.copy(alpha = 0.7f),
                            border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .clickable {
                                    val separator = if (metadataTemplate.isBlank() || metadataTemplate.endsWith(" ")) "" else " "
                                    val updated = "$metadataTemplate$separator$token"
                                    metadataTemplate = updated
                                    onUpdateSettings(s.copy(metadataTemplate = updated))
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "+ $label ($token)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BroadcastCyan
                                )
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StudioRackElevated,
                    border = BorderStroke(
                        1.dp,
                        if (state.telemetry.metadataSendError) OnAirCrimson.copy(alpha = 0.6f) else StudioHairline
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("Aperçu en direct", style = MaterialTheme.typography.labelSmall, color = StudioInkSubtle)
                        Text(previewText, style = MaterialTheme.typography.bodyMedium, color = SignalEmerald)
                        Spacer(modifier = Modifier.height(4.dp))
                        val sentSuffix = if (state.telemetry.lastMetadataSentAt.isNotBlank()) " · ${state.telemetry.lastMetadataSentAt}" else ""
                        Text(
                            text = "Statut d'envoi : ${state.telemetry.metadataSendStatus}$sentSuffix",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.telemetry.metadataSendError) OnAirCrimson else BroadcastCyan
                        )
                    }
                }

                ToggleSettingRow(
                    title = "Envoyer automatiquement à Icecast",
                    checked = s.autoUpdateStreamMetadata,
                    onCheckedChange = { onUpdateSettings(s.copy(autoUpdateStreamMetadata = it)) }
                )

                Button(
                    onClick = onSendMetadataNow,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BroadcastCyan,
                        contentColor = StudioObsidian
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("send_metadata_now_button")
                ) {
                    Text("Envoyer les métadonnées maintenant")
                }
            }
        }

        // Collapsible Wi-Fi local server
        item {
            val localLive = state.localServerConnection is ConnectionState.Live
            val localUrl = "http://${state.telemetry.localServerIp ?: "127.0.0.1"}:${localPortText.toIntOrNull() ?: 8080}"
            ExpandableSectionCard(
                title = "Serveur Wi-Fi local",
                subtitle = if (localLive) "$localUrl" else "Port ${localPortText.ifBlank { "8080" }}",
                icon = Icons.Filled.Wifi,
                accent = SignalEmerald,
                expanded = expandWifi,
                onToggle = { expandWifi = !expandWifi }
            ) {
                OutlinedTextField(
                    value = localPortText,
                    onValueChange = {
                        localPortText = it.filter(Char::isDigit)
                        it.toIntOrNull()?.let { p ->
                            onUpdateLocalServerConfig(state.localServerConfig.copy(port = p.coerceIn(1024, 65535)))
                        }
                    },
                    label = { Text("Port local") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = studioTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (localLive) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(localUrl, style = MaterialTheme.typography.labelMedium, color = SignalEmerald)
                            Text("Test local : http://127.0.0.1:${localPortText.ifBlank { "8080" }}", style = MaterialTheme.typography.bodySmall, color = StudioInkSubtle)
                        }
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(localUrl))
                            onNotify("Lien copié : $localUrl")
                        }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copier", tint = SignalEmerald)
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenLocalStreamBrowser,
                        border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Tester l'écoute dans le navigateur", color = SignalEmerald)
                    }
                }
                Button(
                    onClick = onToggleLocalServer,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (localLive) OnAirCrimson else SignalEmerald,
                        contentColor = if (localLive) StudioInk else StudioObsidian
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(if (localLive) "Arrêter le Wi-Fi local" else "Démarrer le Wi-Fi local")
                }
            }
        }

        // Collapsible Icecast server config
        item {
            ExpandableSectionCard(
                title = "Serveur Webradio (Icecast)",
                subtitle = if (state.icecastConnection is ConnectionState.Live) "En direct" else host,
                icon = Icons.Filled.CellTower,
                accent = OnAirCrimson,
                expanded = expandIcecast,
                onToggle = { expandIcecast = !expandIcecast }
            ) {
                OutlinedTextField(
                    value = stationName,
                    onValueChange = { stationName = it },
                    label = { Text("Nom de la radio") },
                    singleLine = true,
                    colors = studioTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("Adresse") },
                        singleLine = true,
                        colors = studioTextFieldColors(),
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit) },
                        label = { Text("Port") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = studioTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mount,
                        onValueChange = { mount = it },
                        label = { Text("Montage") },
                        singleLine = true,
                        colors = studioTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Utilisateur") },
                        singleLine = true,
                        colors = studioTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Mot de passe") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = "Afficher le mot de passe",
                                tint = StudioInkMuted
                            )
                        }
                    },
                    colors = studioTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onUpdateIcecastConfig(
                            state.icecastConfig.copy(
                                host = host.trim(),
                                port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 8000,
                                mountPoint = mount.trim().ifBlank { "/live" },
                                username = username.trim().ifBlank { "source" },
                                password = password,
                                stationName = stationName.trim().ifBlank { "OnAir" }
                            )
                        )
                        onToggleIcecast()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.icecastConnection is ConnectionState.Live) StudioRackElevated else OnAirCrimson,
                        contentColor = StudioInk
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(if (state.icecastConnection is ConnectionState.Live) "Arrêter la webradio" else "Enregistrer et démarrer")
                }
            }
        }

        // Collapsible Audio & Voice Break settings
        item {
            ExpandableSectionCard(
                title = "Parole, Voice-Over & audio",
                subtitle = "Fond Voice-Over ${(s.talkOverDuckVolume * 100).roundToInt()} % · Anticipation ${s.leadTimeSeconds}s",
                icon = Icons.Filled.Mic,
                accent = BroadcastCyan,
                expanded = expandAudio,
                onToggle = { expandAudio = !expandAudio }
            ) {
                SliderSettingRow(
                    title = "Volume musique en Voice-Over",
                    valueLabel = "${(s.talkOverDuckVolume * 100).roundToInt()} %",
                    value = s.talkOverDuckVolume,
                    valueRange = 0.05f..0.8f,
                    steps = 14,
                    onValueChange = { onUpdateSettings(s.copy(talkOverDuckVolume = it)) }
                )
                SliderSettingRow(
                    title = "Anticipation fin de titre",
                    valueLabel = "${s.leadTimeSeconds} s",
                    value = s.leadTimeSeconds.toFloat(),
                    valueRange = 0f..5f,
                    steps = 4,
                    onValueChange = { onUpdateSettings(s.copy(leadTimeSeconds = it.roundToInt())) }
                )
                SliderSettingRow(
                    title = "Pause avant reprise musique",
                    valueLabel = "${s.resumeDelayMs} ms",
                    value = s.resumeDelayMs.toFloat(),
                    valueRange = 0f..1500f,
                    steps = 5,
                    onValueChange = { onUpdateSettings(s.copy(resumeDelayMs = (it / 100f).roundToInt() * 100)) }
                )
                ToggleSettingRow(
                    title = "Fondu doux",
                    checked = s.duckingFadeEnabled,
                    onCheckedChange = { onUpdateSettings(s.copy(duckingFadeEnabled = it)) }
                )
                ToggleSettingRow(
                    title = "Retour micro casque",
                    checked = s.micMonitorEnabled,
                    onCheckedChange = { onUpdateSettings(s.copy(micMonitorEnabled = it)) }
                )
                ToggleSettingRow(
                    title = "Enchaîner la playlist",
                    checked = s.autoAdvancePlaylist,
                    onCheckedChange = { onUpdateSettings(s.copy(autoAdvancePlaylist = it)) }
                )
            }
        }

        // Permissions
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = StudioRack,
                border = BorderStroke(1.dp, StudioHairlineSoft),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Autorisations", style = MaterialTheme.typography.titleMedium, color = StudioInk)
                    PermissionRow(Icons.Filled.Mic, "Microphone", state.hasMicPermission, onRequestMicPermission)
                    PermissionRow(Icons.Filled.NotificationsActive, "Accès notifications", state.hasNotificationAccess, onOpenNotificationSettings)
                    PermissionRow(Icons.Filled.BluetoothAudio, "Bluetooth", state.hasBluetoothPermission, onRequestBluetoothPermission)
                }
            }
        }

        // SemVer card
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
private fun ExpandableSectionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: androidx.compose.ui.graphics.Color,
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
private fun SliderSettingRow(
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
private fun ToggleSettingRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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
