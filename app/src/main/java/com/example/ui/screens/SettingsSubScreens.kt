package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ConnectionState
import com.example.model.IcecastConfig
import com.example.model.LocalServerConfig
import com.example.model.OutputDeviceItem
import com.example.model.RadioSettings
import com.example.model.RadioUiState
import com.example.radio.MetadataFormatter
import com.example.ui.components.MicInputDropdownField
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsIdentityContent(
    state: RadioUiState,
    onUpdateRadioIdentity: (name: String, genre: String, description: String) -> Unit,
    onUpdateSettings: (RadioSettings) -> Unit,
    onSendMetadataNow: () -> Unit
) {
    val s = state.settings
    var stationName by remember { mutableStateOf(state.icecastConfig.stationName) }
    var stationGenre by remember { mutableStateOf(state.icecastConfig.stationGenre) }
    var stationDescription by remember { mutableStateOf(state.icecastConfig.stationDescription) }
    var metadataTemplate by remember { mutableStateOf(s.metadataTemplate) }

    val previewText = MetadataFormatter.format(
        template = metadataTemplate,
        nowPlaying = state.nowPlaying,
        stationName = stationName.ifBlank { "OnAir" },
        talkState = state.talkState,
        activeSource = state.activeSource
    )

    SettingsCard(
        title = "Identité de la station",
        subtitle = "",
        icon = Icons.Filled.Radio,
        accent = BroadcastCyan
    ) {
        OutlinedTextField(
            value = stationName,
            onValueChange = {
                stationName = it
                onUpdateRadioIdentity(it, stationGenre, stationDescription)
            },
            label = { Text("Nom de la radio") },
            placeholder = { Text("ex. OnAir FM") },
            singleLine = true,
            colors = studioTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("identity_station_name_input")
        )
        OutlinedTextField(
            value = stationGenre,
            onValueChange = {
                stationGenre = it
                onUpdateRadioIdentity(stationName, it, stationDescription)
            },
            label = { Text("Genre") },
            placeholder = { Text("ex. Électro / Pop / Live") },
            singleLine = true,
            colors = studioTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("identity_station_genre_input")
        )
        OutlinedTextField(
            value = stationDescription,
            onValueChange = {
                stationDescription = it
                onUpdateRadioIdentity(stationName, stationGenre, it)
            },
            label = { Text("Description") },
            placeholder = { Text("ex. Diffusion en direct depuis OnAir") },
            colors = studioTextFieldColors(),
            minLines = 2,
            maxLines = 3,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("identity_station_desc_input")
        )
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(
        title = "Métadonnées à envoyer",
        subtitle = "",
        icon = Icons.Filled.Subtitles,
        accent = BroadcastCyan
    ) {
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

        Text(
            text = "Insérer une variable :",
            style = MaterialTheme.typography.labelSmall,
            color = StudioInkMuted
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
                val sentSuffix = if (state.telemetry.lastMetadataSentAt.isNotBlank()) " · ${state.telemetry.lastMetadataSentAt}" else ""
                Text(
                    text = "Statut : ${state.telemetry.metadataSendStatus}$sentSuffix",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsBroadcastContent(
    state: RadioUiState,
    onEditIdentity: () -> Unit,
    onUpdateSettings: (RadioSettings) -> Unit,
    onUpdateIcecastConfig: (IcecastConfig) -> Unit,
    onToggleIcecast: () -> Unit,
    onUpdateLocalServerConfig: (LocalServerConfig) -> Unit,
    onToggleLocalServer: () -> Unit,
    onOpenLocalStreamBrowser: () -> Unit,
    onSetPhoneOutputEnabled: (Boolean) -> Unit,
    onToggleOutputDevice: (Int) -> Unit,
    onTestAudioOutput: () -> Unit,
    onRefreshDevices: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    onNotify: (String) -> Unit
) {
    val s = state.settings
    val clipboard = LocalClipboardManager.current

    var host by remember(state.icecastConfig.host) { mutableStateOf(state.icecastConfig.host) }
    var portText by remember(state.icecastConfig.port) { mutableStateOf(state.icecastConfig.port.toString()) }
    var mount by remember(state.icecastConfig.mountPoint) { mutableStateOf(state.icecastConfig.mountPoint) }
    var username by remember(state.icecastConfig.username) { mutableStateOf(state.icecastConfig.username) }
    var password by remember(state.icecastConfig.password) { mutableStateOf(state.icecastConfig.password) }
    var isPublic by remember(state.icecastConfig.isPublic) { mutableStateOf(state.icecastConfig.isPublic) }
    var useSsl by remember(state.icecastConfig.useSsl) { mutableStateOf(state.icecastConfig.useSsl) }
    var bitrateKbps by remember(state.icecastConfig.bitrateKbps) { mutableStateOf(state.icecastConfig.bitrateKbps) }
    var showPassword by remember { mutableStateOf(false) }

    var localPortText by remember(state.localServerConfig.port) { mutableStateOf(state.localServerConfig.port.toString()) }
    var localAuthToken by remember(state.localServerConfig.authToken) { mutableStateOf(state.localServerConfig.authToken) }
    var showLocalToken by remember { mutableStateOf(false) }
    var maxClientsText by remember(state.localServerConfig.maxClients) { mutableStateOf(state.localServerConfig.maxClients.toString()) }

    val localLive = state.localServerConnection is ConnectionState.Live
    val iceLive = state.icecastConnection is ConnectionState.Live
    val tokenSuffix = if (state.localServerConfig.requireAuth && localAuthToken.isNotBlank()) {
        "?token=$localAuthToken"
    } else ""
    val localUrl = "http://${state.telemetry.localServerIp ?: "127.0.0.1"}:${localPortText.toIntOrNull() ?: 8080}$tokenSuffix"

    // 0. Broadcast targets selection (without launching the radio)
    SettingsCard(
        title = "Où diffuser",
        subtitle = "",
        icon = Icons.Filled.CellTower,
        accent = BroadcastCyan
    ) {
        ToggleSettingRow(
            title = "Réseau local (Wi-Fi)",
            checked = s.broadcastLocalWifiEnabled,
            onCheckedChange = { onUpdateSettings(s.copy(broadcastLocalWifiEnabled = it)) },
            testTag = "broadcast_target_local_wifi_switch"
        )
        ToggleSettingRow(
            title = "Serveur webradio (Icecast)",
            checked = s.broadcastIcecastEnabled,
            onCheckedChange = { onUpdateSettings(s.copy(broadcastIcecastEnabled = it)) },
            testTag = "broadcast_target_icecast_switch"
        )
        ToggleSettingRow(
            title = "Sortie du téléphone",
            checked = s.phoneOutputEnabled,
            onCheckedChange = onSetPhoneOutputEnabled,
            testTag = "broadcast_target_phone_output_switch"
        )
        if (s.broadcastIcecastEnabled && state.icecastConfig.host.isBlank()) {
            Text(
                text = "Pensez à renseigner l'adresse du serveur Icecast ci-dessous.",
                style = MaterialTheme.typography.bodySmall,
                color = CueAmber
            )
        }
        if (!s.broadcastLocalWifiEnabled && !s.broadcastIcecastEnabled && !s.phoneOutputEnabled) {
            Text(
                text = "Aucune cible de diffusion sélectionnée.",
                style = MaterialTheme.typography.bodySmall,
                color = CueAmber
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    // 1. Local Wi-Fi Network
    SettingsCard(
        title = "Réseau local (Wi-Fi)",
        subtitle = if (localLive) "En direct · ${state.telemetry.localListeners}/${state.localServerConfig.maxClients} auditeur(s)" else "Port ${localPortText.ifBlank { "8080" }} · Arrêté",
        icon = Icons.Filled.Wifi,
        accent = SignalEmerald
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = maxClientsText,
                onValueChange = {
                    maxClientsText = it.filter(Char::isDigit)
                    it.toIntOrNull()?.let { c ->
                        onUpdateLocalServerConfig(state.localServerConfig.copy(maxClients = c.coerceIn(1, 32)))
                    }
                },
                label = { Text("Clients max") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                colors = studioTextFieldColors(),
                modifier = Modifier.weight(1f)
            )
        }
        ToggleSettingRow(
            title = "Réseau local uniquement (Wi-Fi / LAN)",
            checked = state.localServerConfig.localNetworkOnly,
            onCheckedChange = {
                onUpdateLocalServerConfig(state.localServerConfig.copy(localNetworkOnly = it))
            }
        )
        ToggleSettingRow(
            title = "Protéger par jeton d'accès (?token=...)",
            checked = state.localServerConfig.requireAuth,
            onCheckedChange = { enabled ->
                val nextToken = if (enabled && localAuthToken.isBlank()) {
                    java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                } else localAuthToken
                localAuthToken = nextToken
                onUpdateLocalServerConfig(
                    state.localServerConfig.copy(requireAuth = enabled, authToken = nextToken)
                )
            }
        )
        if (state.localServerConfig.requireAuth) {
            OutlinedTextField(
                value = localAuthToken,
                onValueChange = {
                    localAuthToken = it.trim()
                    onUpdateLocalServerConfig(state.localServerConfig.copy(authToken = it.trim()))
                },
                label = { Text("Jeton d'accès (chiffré)") },
                singleLine = true,
                visualTransformation = if (showLocalToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showLocalToken = !showLocalToken }) {
                        Icon(
                            imageVector = if (showLocalToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = "Afficher le jeton",
                            tint = StudioInkMuted
                        )
                    }
                },
                colors = studioTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (localLive) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SignalEmeraldDim.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(localUrl, style = MaterialTheme.typography.labelMedium, color = SignalEmerald)
                            Text(
                                "${state.telemetry.activeCodecLabel} · ${state.telemetry.localListeners}/${state.localServerConfig.maxClients} auditeur(s)",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioInkMuted
                            )
                        }
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(localUrl))
                            onNotify("Lien copié")
                        }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copier le lien", tint = SignalEmerald)
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenLocalStreamBrowser,
                        border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Ouvrir dans le navigateur", color = SignalEmerald)
                    }
                }
            }
            if (state.prompter.enabled && !(state.prompter.requireAuth && state.prompter.authToken.isNotBlank())) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CueAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_prompter_unsecured_warning")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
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
                            text = "Le prompteur (/prompter) est activé sans mot de passe sur ce Wi-Fi local. Ajoutez un code dans les paramètres du prompteur pour restreindre l'accès.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CueAmber
                        )
                    }
                }
            }
        }
        Button(
            onClick = onToggleLocalServer,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (localLive) OnAirCrimson else SignalEmerald,
                contentColor = if (localLive) StudioInk else StudioObsidian
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("settings_toggle_local_server")
        ) {
            Text(if (localLive) "Arrêter le Wi-Fi local" else "Démarrer le Wi-Fi local")
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    // 2. Webradio Server (Icecast) — consumes Identity data directly
    SettingsCard(
        title = "Serveur webradio (Icecast)",
        subtitle = if (iceLive) "En direct · ${state.telemetry.activeCodecLabel}" else host.ifBlank { "Non configuré" },
        icon = Icons.Filled.CellTower,
        accent = OnAirCrimson
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = StudioRackElevated,
            border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Identité utilisée : ${state.icecastConfig.stationName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = BroadcastCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val genreLine = state.icecastConfig.stationGenre.ifBlank { "Aucun genre" }
                    val descLine = state.icecastConfig.stationDescription.ifBlank { "Aucune description" }
                    Text(
                        text = "$genreLine · $descLine",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInkMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = onEditIdentity,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Modifier", color = BroadcastCyan)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("Adresse") },
                placeholder = { Text("ex. radio.exemple.fr") },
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
            label = { Text("Mot de passe (chiffré au repos)") },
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
        Text(
            text = "Débit AAC-LC : $bitrateKbps kbps",
            style = MaterialTheme.typography.bodySmall,
            color = StudioInkMuted
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(64, 96, 128, 192, 256).forEach { kbps ->
                val selected = bitrateKbps == kbps
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = if (selected) BroadcastCyanDim else StudioRackElevated,
                    border = BorderStroke(1.dp, if (selected) BroadcastCyan else StudioHairline),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .clickable { bitrateKbps = kbps }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$kbps kbps",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) BroadcastCyan else StudioInkMuted
                        )
                    }
                }
            }
        }
        ToggleSettingRow(
            title = "Connexion chiffrée SSL/TLS",
            checked = useSsl,
            onCheckedChange = { useSsl = it }
        )
        ToggleSettingRow(
            title = "Lister dans l'annuaire public (Ice-Public)",
            checked = isPublic,
            onCheckedChange = { isPublic = it }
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
                        bitrateKbps = bitrateKbps,
                        isPublic = isPublic,
                        useSsl = useSsl
                    )
                )
                onToggleIcecast()
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = if (iceLive) StudioRackElevated else OnAirCrimson,
                contentColor = StudioInk
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("settings_toggle_icecast")
        ) {
            Text(if (iceLive) "Arrêter la webradio" else "Enregistrer et démarrer")
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    // 3. Phone Audio Output (Wired, Bluetooth, Speaker)
    SettingsCard(
        title = "Sortie du téléphone",
        subtitle = "",
        icon = Icons.Filled.Headphones,
        accent = BroadcastCyan,
        trailingAction = {
            IconButton(onClick = onRefreshDevices) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Actualiser les sorties",
                    tint = BroadcastCyan
                )
            }
        }
    ) {
        ToggleSettingRow(
            title = "Activer la sortie du téléphone",
            checked = s.phoneOutputEnabled,
            onCheckedChange = onSetPhoneOutputEnabled,
            testTag = "phone_output_enabled_switch"
        )

        if (s.phoneOutputEnabled) {
            if (state.outputDevices.isEmpty()) {
                Text(
                    text = "Aucune sortie détectée",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkMuted
                )
            } else {
                state.outputDevices.forEach { device ->
                    PhoneOutputDeviceRow(
                        device = device,
                        selected = state.mixer.enabledOutputDeviceIds.contains(device.id),
                        onClick = { onToggleOutputDevice(device.id) }
                    )
                }
            }
            OutlinedButton(
                onClick = onTestAudioOutput,
                border = BorderStroke(
                    1.dp,
                    if (state.isTestingOutput) OnAirCrimson else BroadcastCyan.copy(alpha = 0.7f)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("test_audio_output_button")
            ) {
                Icon(
                    imageVector = if (state.isTestingOutput) Icons.Filled.Stop else Icons.Filled.VolumeUp,
                    contentDescription = null,
                    tint = if (state.isTestingOutput) OnAirCrimson else BroadcastCyan,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (state.isTestingOutput) "Arrêter le test" else "Tester la sortie",
                    color = if (state.isTestingOutput) OnAirCrimson else BroadcastCyan,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        } else {
            val rememberedName = state.outputDevices.firstOrNull { it.isActive }?.name
                ?: state.savedOutputDevice?.name
            if (rememberedName != null) {
                Text(
                    text = rememberedName,
                    style = MaterialTheme.typography.bodySmall,
                    color = BroadcastCyan
                )
            }
        }

        HorizontalDivider(color = StudioHairlineSoft)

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
                Text("Bluetooth", color = StudioInk, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            OutlinedButton(
                onClick = onOpenSoundSettings,
                border = BorderStroke(1.dp, StudioHairline),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.Speaker, contentDescription = null, tint = SignalEmerald, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Son système", color = StudioInk, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
fun SettingsMicrophoneContent(
    state: RadioUiState,
    onToggleMicInput: (Int) -> Unit,
    onRefreshDevices: () -> Unit,
    onUpdateSettings: (RadioSettings) -> Unit,
    onRequestMicPermission: () -> Unit
) {
    val s = state.settings

    if (!state.hasMicPermission) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = CueAmber.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Filled.Mic, contentDescription = null, tint = CueAmber, modifier = Modifier.size(22.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Autorisation micro requise", style = MaterialTheme.typography.titleSmall, color = StudioInk)
                }
                Button(
                    onClick = onRequestMicPermission,
                    colors = ButtonDefaults.buttonColors(containerColor = CueAmber, contentColor = StudioObsidian),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Activer") }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }

    SettingsCard(
        title = "Entrées micro",
        subtitle = "",
        icon = Icons.Filled.Mic,
        accent = OnAirCrimson,
        trailingAction = {
            IconButton(onClick = onRefreshDevices) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Actualiser les micros",
                    tint = BroadcastCyan
                )
            }
        }
    ) {
        val selectedMicIds = state.mixer.selectedMicInputIds.ifEmpty {
            state.mixer.selectedMicInputId?.let { setOf(it) } ?: emptySet()
        }
        MicInputDropdownField(
            label = "Microphones actifs",
            inputDevices = state.inputDevices,
            selectedMicIds = selectedMicIds,
            onToggleMic = onToggleMicInput
        )
        ToggleSettingRow(
            title = "Retour micro casque",
            checked = s.micMonitorEnabled,
            onCheckedChange = { onUpdateSettings(s.copy(micMonitorEnabled = it)) }
        )
        ToggleSettingRow(
            title = "Transcription en direct",
            checked = s.liveTranscriptionEnabled,
            onCheckedChange = { onUpdateSettings(s.copy(liveTranscriptionEnabled = it)) }
        )
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (state.transcription.isUsingOnDevice) SignalEmerald.copy(alpha = 0.12f) else CueAmber.copy(alpha = 0.12f),
            border = BorderStroke(
                1.dp,
                if (state.transcription.isUsingOnDevice) SignalEmerald.copy(alpha = 0.4f) else CueAmber.copy(alpha = 0.4f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_transcription_engine_label")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!state.transcription.isUsingOnDevice) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = CueAmber,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = state.transcription.engineLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.transcription.isUsingOnDevice) SignalEmerald else CueAmber
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(
        title = "Voice-Over & transitions",
        subtitle = "",
        icon = Icons.Filled.Mic,
        accent = BroadcastCyan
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
        HorizontalDivider(color = StudioHairlineSoft)
        ToggleSettingRow(
            title = "Enchaîner la playlist",
            checked = s.autoAdvancePlaylist,
            onCheckedChange = { onUpdateSettings(s.copy(autoAdvancePlaylist = it)) }
        )
        ToggleSettingRow(
            title = "Garder l'écran allumé en direct",
            checked = s.keepScreenOnWhileLive,
            onCheckedChange = { onUpdateSettings(s.copy(keepScreenOnWhileLive = it)) }
        )
    }
}

@Composable
private fun PhoneOutputDeviceRow(
    device: OutputDeviceItem,
    selected: Boolean,
    onClick: () -> Unit
) {
    val icon = when {
        device.isBluetooth -> Icons.Filled.BluetoothAudio
        device.isWired -> Icons.Filled.Headphones
        device.isUsb -> Icons.Filled.Usb
        else -> Icons.Filled.Speaker
    }
    val typeLabel = when {
        device.isBluetooth -> "Bluetooth"
        device.isWired -> "Filaire"
        device.isUsb -> "USB"
        device.isSpeaker -> "Haut-parleur"
        else -> device.categoryLabel
    }
    val accent = when {
        selected && !device.isConnected -> CueAmber
        selected -> SignalEmerald
        !device.isConnected -> CueAmber.copy(alpha = 0.85f)
        device.isBluetooth -> BroadcastCyan
        else -> StudioInkMuted
    }
    val containerColor = when {
        selected && !device.isConnected -> CueAmber.copy(alpha = 0.14f)
        selected -> SignalEmeraldDim.copy(alpha = 0.45f)
        else -> StudioRackElevated.copy(alpha = 0.65f)
    }
    val borderColor = when {
        selected && !device.isConnected -> CueAmber.copy(alpha = 0.65f)
        selected -> SignalEmerald.copy(alpha = 0.7f)
        else -> StudioHairlineSoft
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        when {
                            selected && !device.isConnected -> CueAmber.copy(alpha = 0.2f)
                            selected -> SignalEmerald.copy(alpha = 0.18f)
                            else -> StudioRack
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = when {
                            selected && !device.isConnected -> CueAmber
                            selected -> SignalEmerald
                            else -> StudioInk
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!device.isConnected) {
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = CueAmber.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = "Déconnecté",
                                style = MaterialTheme.typography.labelSmall,
                                color = CueAmber,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = if (device.isConnected) typeLabel else "$typeLabel · Mémorisé",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (device.isConnected) StudioInkMuted else CueAmber.copy(alpha = 0.85f)
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = if (device.isConnected) "Sortie active" else "Sortie mémorisée (déconnectée)",
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
internal fun SettingsCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = StudioRack,
        border = BorderStroke(1.dp, StudioHairlineSoft),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = StudioInk)
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)
                    }
                }
                trailingAction?.invoke()
            }
            content()
        }
    }
}
