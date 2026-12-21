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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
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
import com.example.model.JingleItem
import com.example.model.MusicFolderItem
import com.example.model.RadioUiState
import com.example.ui.components.formatDuration
import com.example.ui.components.jingleAccentColor
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
import com.example.ui.theme.CueAmber
import com.example.ui.theme.CueAmberDim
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
    onPickJingles: () -> Unit,
    onTriggerJingle: (JingleItem) -> Unit,
    onStopAllJingles: () -> Unit,
    onRenameJingle: (String, String) -> Unit,
    onRemoveJingle: (String) -> Unit,
    onRescanFolder: (MusicFolderItem) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onPlayLocalAt: (Int) -> Unit,
    onRemoveLocalTrack: (String) -> Unit,
    onPlayStream: (AudioTrackItem) -> Unit,
    onAddStream: (name: String, url: String, genre: String) -> Unit,
    onUpdateStream: (id: String, name: String, url: String, genre: String) -> Unit,
    onRemoveStream: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddStreamDialog by remember { mutableStateOf(false) }
    var editingStream by remember { mutableStateOf<AudioTrackItem?>(null) }
    var editingJingle by remember { mutableStateOf<JingleItem?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Sons & bibliothèque",
                    style = MaterialTheme.typography.headlineMedium,
                    color = StudioInk
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Gérez vos jingles rapides, vos dossiers de musique et vos radios en direct.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioInkMuted
                )
            }
        }

        // Jingles Soundboard Management Section
        item {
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
                        text = "Jingles (${state.jingles.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = StudioInk
                    )
                    if (state.activeJingleIds.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = CueAmberDim,
                            border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .clickable(onClick = onStopAllJingles)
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
                Button(
                    onClick = onPickJingles,
                    colors = ButtonDefaults.buttonColors(containerColor = CueAmber, contentColor = StudioObsidian),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("library_add_jingle_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Importer")
                }
            }
        }

        items(state.jingles, key = { it.id }) { jingle ->
            val isPlaying = state.activeJingleIds.contains(jingle.id)
            val (accent, dimBg) = jingleAccentColor(jingle.accent)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isPlaying) dimBg else StudioRack,
                border = BorderStroke(1.dp, if (isPlaying) accent else StudioHairlineSoft),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onTriggerJingle(jingle) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isPlaying) accent else dimBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.GraphicEq else Icons.Filled.PlayArrow,
                            contentDescription = "Diffuser ${jingle.name}",
                            tint = if (isPlaying) StudioObsidian else accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = jingle.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (isPlaying) accent else StudioInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val durLabel = if (jingle.durationMs > 0L) formatDuration(jingle.durationMs) else "Audio"
                        val kindLabel = if (jingle.isBuiltin) "Effet intégré" else "Fichier jingle"
                        Text(
                            text = "$kindLabel · $durLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioInkMuted
                        )
                    }
                    IconButton(onClick = { editingJingle = jingle }) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Renommer ${jingle.name}",
                            tint = StudioInkMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = { onRemoveJingle(jingle.id) }) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Supprimer ${jingle.name}",
                            tint = StudioInkSubtle,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // Recursive Music Folders section
        item {
            Spacer(modifier = Modifier.height(6.dp))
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
                    text = "Aucun fichier importé. Ajoutez un dossier ou des pistes audio ci-dessus.",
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
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("add_stream_button")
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
                onEdit = { editingStream = stream },
                onDelete = { onRemoveStream(stream.id) }
            )
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    if (showAddStreamDialog) {
        StreamFormDialog(
            dialogTitle = "Ajouter une radio",
            confirmLabel = "Ajouter",
            onDismiss = { showAddStreamDialog = false },
            onConfirm = { name, url, genre ->
                onAddStream(name, url, genre)
                showAddStreamDialog = false
            }
        )
    }

    editingStream?.let { stream ->
        StreamFormDialog(
            dialogTitle = "Modifier la radio",
            confirmLabel = "Enregistrer",
            initialName = stream.title,
            initialUrl = stream.uriString,
            initialGenre = stream.genre,
            onDismiss = { editingStream = null },
            onConfirm = { name, url, genre ->
                onUpdateStream(stream.id, name, url, genre)
                editingStream = null
            }
        )
    }

    editingJingle?.let { target ->
        RenameJingleDialog(
            initialName = target.name,
            onDismiss = { editingJingle = null },
            onConfirm = { newName ->
                onRenameJingle(target.id, newName)
                editingJingle = null
            }
        )
    }
}

@Composable
private fun RenameJingleDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioRackElevated,
        title = { Text("Renommer le jingle", style = MaterialTheme.typography.titleLarge, color = StudioInk) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(28) },
                label = { Text("Nom du bouton") },
                singleLine = true,
                colors = studioTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = CueAmber, contentColor = StudioObsidian)
            ) { Text("Enregistrer") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annuler", color = StudioInkMuted) }
        }
    )
}

@Composable
private fun TrackQueueRow(
    title: String,
    subtitle: String,
    meta: String,
    isCurrent: Boolean,
    isStream: Boolean,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)? = null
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
            horizontalArrangement = Arrangement.spacedBy(10.dp)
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

            if (onEdit != null) {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.testTag("edit_stream_${title.lowercase().replace(" ", "_")}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = "Modifier $title",
                        tint = StudioInkMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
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
private fun StreamFormDialog(
    dialogTitle: String,
    confirmLabel: String,
    initialName: String = "",
    initialUrl: String = "",
    initialGenre: String = "",
    onDismiss: () -> Unit,
    onConfirm: (name: String, url: String, genre: String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var genre by remember(initialGenre) { mutableStateOf(initialGenre) }
    val trimmedUrl = url.trim()
    val urlValid = trimmedUrl.startsWith("http://") || trimmedUrl.startsWith("https://")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioRackElevated,
        title = { Text(dialogTitle, style = MaterialTheme.typography.titleLarge, color = StudioInk) },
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
                    isError = trimmedUrl.isNotEmpty() && !urlValid,
                    supportingText = if (trimmedUrl.isNotEmpty() && !urlValid) {
                        { Text("Utilisez http:// ou https://") }
                    } else null,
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
                enabled = urlValid,
                colors = ButtonDefaults.buttonColors(containerColor = BroadcastCyan, contentColor = StudioObsidian)
            ) { Text(confirmLabel) }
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
    cursorColor = BroadcastCyan
)
