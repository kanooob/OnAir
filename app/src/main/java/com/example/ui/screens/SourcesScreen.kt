package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AudioSourceType
import com.example.model.AudioTrackItem
import com.example.model.MusicFolderItem
import com.example.model.RadioUiState
import com.example.ui.components.OnAirBadge
import com.example.ui.components.formatDuration
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
import com.example.ui.theme.CueAmber
import com.example.ui.theme.CueAmberDim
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

@Composable
fun SourcesScreen(
    state: RadioUiState,
    onPickLocalFiles: () -> Unit,
    onPickMusicFolder: () -> Unit,
    onRescanFolder: (MusicFolderItem) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onPlayLocalAt: (Int) -> Unit,
    onRemoveLocalTrack: (String) -> Unit,
    onPlayStream: (AudioTrackItem) -> Unit,
    onAddStream: (name: String, url: String, genre: String) -> Unit,
    onRemoveStream: (String) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddStreamDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Musique",
                    style = MaterialTheme.typography.headlineMedium,
                    color = StudioInk
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Importez des dossiers entiers (avec sous-dossiers), des fichiers ou des radios.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkMuted
                )
            }
        }

        // Phone music quick card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = StudioRackElevated.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, StudioHairlineSoft),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Musique du téléphone", style = MaterialTheme.typography.titleMedium, color = StudioInk)
                        OnAirBadge(
                            label = if (state.hasNotificationAccess) "PRÊT" else "À ACTIVER",
                            activeColor = if (state.hasNotificationAccess) SignalEmerald else CueAmber,
                            backgroundColor = if (state.hasNotificationAccess) SignalEmeraldDim else CueAmberDim,
                            pulsing = false
                        )
                    }
                    Text(
                        text = if (state.hasNotificationAccess) {
                            "Les titres lus sur Spotify, Deezer, YouTube Music ou VLC apparaissent automatiquement dans le Studio."
                        } else {
                            "Activez l'accès aux notifications pour détecter la musique du téléphone."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInkMuted
                    )
                    if (!state.hasNotificationAccess) {
                        Button(
                            onClick = onOpenNotificationSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = CueAmber, contentColor = StudioObsidian),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Autoriser la détection")
                        }
                    }
                }
            }
        }

        // Recursive Music Folders section
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Dossiers (sous-dossiers inclus)",
                        style = MaterialTheme.typography.titleMedium,
                        color = StudioInk,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.isScanningFolders) {
                        CircularProgressIndicator(
                            color = BroadcastCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onPickMusicFolder,
                        enabled = !state.isScanningFolders,
                        colors = ButtonDefaults.buttonColors(containerColor = BroadcastCyan, contentColor = StudioObsidian),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("add_music_folder_button")
                    ) {
                        Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Ajouter un dossier", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onPickLocalFiles,
                        border = BorderStroke(1.dp, StudioHairline),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("import_audio_files_button")
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Fichiers", color = StudioInk)
                    }
                }
            }
        }

        if (state.localFolders.isNotEmpty()) {
            items(state.localFolders, key = { it.id }) { folder ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StudioRackElevated.copy(alpha = 0.6f),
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
                        Icon(Icons.Filled.Folder, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(22.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = folder.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                color = StudioInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subTxt = if (folder.subfolderCount > 0) " · ${folder.subfolderCount} sous-dossier(s)" else ""
                            Text(
                                text = "${folder.trackCount} piste(s)$subTxt",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioInkMuted
                            )
                        }
                        IconButton(onClick = { onRescanFolder(folder) }) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Re-scanner ${folder.displayName}",
                                tint = BroadcastCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(onClick = { onRemoveFolder(folder.id) }) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = "Retirer ${folder.displayName}",
                                tint = StudioInkSubtle,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // Local tracks list
        item {
            Text(
                text = "Pistes locales (${state.localQueue.size})",
                style = MaterialTheme.typography.titleMedium,
                color = StudioInk
            )
        }

        if (state.localQueue.isEmpty()) {
            item {
                Text(
                    text = "Aucun fichier importé. Ajoutez un dossier ci-dessus pour importer automatiquement tous ses sous-dossiers audio.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkSubtle
                )
            }
        } else {
            itemsIndexed(state.localQueue, key = { _, item -> item.id }) { index, track ->
                val folderTag = if (track.folderPath.isNotBlank()) " · ${track.folderPath}" else ""
                TrackQueueRow(
                    title = track.title,
                    subtitle = "${track.artist}$folderTag",
                    meta = if (track.durationMs > 0L) formatDuration(track.durationMs) else "Audio",
                    isCurrent = state.activeSource == AudioSourceType.LOCAL_FILES && index == state.currentLocalIndex,
                    isStream = false,
                    onPlay = { onPlayLocalAt(index) },
                    onDelete = { onRemoveLocalTrack(track.id) }
                )
            }
        }

        // External radios section
        item {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Radios & flux (${state.savedStreams.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = StudioInk
                )
                Button(
                    onClick = { showAddStreamDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = StudioRackElevated, contentColor = BroadcastCyan),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("add_stream_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Ajouter")
                }
            }
        }

        itemsIndexed(state.savedStreams, key = { _, item -> item.id }) { _, stream ->
            TrackQueueRow(
                title = stream.title,
                subtitle = stream.artist,
                meta = if (stream.bitrateHint > 0) "${stream.bitrateHint} kbps" else "Direct",
                isCurrent = state.activeSource == AudioSourceType.EXTERNAL_STREAM && stream.id == state.currentStreamId,
                isStream = true,
                onPlay = { onPlayStream(stream) },
                onDelete = { onRemoveStream(stream.id) }
            )
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    if (showAddStreamDialog) {
        AddStreamDialog(
            onDismiss = { showAddStreamDialog = false },
            onConfirm = { name, url, genre ->
                onAddStream(name, url, genre)
                showAddStreamDialog = false
            }
        )
    }
}

@Composable
private fun TrackQueueRow(
    title: String,
    subtitle: String,
    meta: String,
    isCurrent: Boolean,
    isStream: Boolean,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isCurrent) BroadcastCyanDim.copy(alpha = 0.4f) else StudioRack,
        border = BorderStroke(1.dp, if (isCurrent) BroadcastCyan.copy(alpha = 0.65f) else StudioHairlineSoft),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onPlay)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isCurrent) BroadcastCyan else StudioRackElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isCurrent) Icons.Filled.PlayArrow else if (isStream) Icons.Filled.Radio else Icons.Filled.AudioFile,
                    contentDescription = "Lire $title",
                    tint = if (isCurrent) StudioObsidian else BroadcastCyan,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isCurrent) BroadcastCyan else StudioInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$subtitle · $meta",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Supprimer $title",
                    tint = StudioInkSubtle,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun AddStreamDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, url: String, genre: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var genre by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioRackElevated,
        title = { Text("Ajouter une radio", style = MaterialTheme.typography.titleLarge, color = StudioInk) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nom") },
                    singleLine = true,
                    colors = studioTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Lien du flux (http:// ou https://)") },
                    singleLine = true,
                    colors = studioTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it },
                    label = { Text("Style (optionnel)") },
                    singleLine = true,
                    colors = studioTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, url, genre) },
                enabled = url.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = BroadcastCyan, contentColor = StudioObsidian)
            ) { Text("Ajouter") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annuler", color = StudioInkMuted) }
        }
    )
}

@Composable
fun studioTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = BroadcastCyan,
    unfocusedBorderColor = StudioHairline,
    focusedLabelColor = BroadcastCyan,
    unfocusedLabelColor = StudioInkMuted,
    focusedTextColor = StudioInk,
    unfocusedTextColor = StudioInk,
    cursorColor = OnAirCrimson
)
