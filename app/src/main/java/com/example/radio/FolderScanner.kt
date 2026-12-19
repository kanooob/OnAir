package com.example.radio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import com.example.model.AudioSourceType
import com.example.model.AudioTrackItem
import com.example.model.MusicFolderItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class FolderScanResult(
    val folder: MusicFolderItem,
    val tracks: List<AudioTrackItem>
)

/**
 * Recursively scans a user-selected Storage Access Framework (SAF) folder tree
 * including ALL nested subfolders — with zero broad storage permissions.
 */
object FolderScanner {

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "wav", "flac", "m4a", "aac", "ogg", "opus", "wma", "aiff", "alac", "webm"
    )

    private const val MAX_DEPTH = 10
    private const val MAX_FILES = 1000

    suspend fun scanTree(context: Context, treeUri: Uri): FolderScanResult = withContext(Dispatchers.IO) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = queryDisplayName(context, treeUri, rootDocId) ?: "Dossier audio"
        val discoveredTracks = mutableListOf<AudioTrackItem>()
        val visitedDirs = mutableSetOf<String>()
        var subfolderCount = 0

        fun walk(dirDocId: String, relativePath: String, depth: Int) {
            if (depth > MAX_DEPTH || discoveredTracks.size >= MAX_FILES) return
            if (!visitedDirs.add(dirDocId)) return

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                    val subDirs = mutableListOf<Pair<String, String>>()

                    while (cursor.moveToNext() && discoveredTracks.size < MAX_FILES) {
                        val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            subfolderCount++
                            val nextPath = if (relativePath.isBlank()) name else "$relativePath / $name"
                            subDirs.add(docId to nextPath)
                        } else if (isAudioFile(name, mime)) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            val item = buildTrackItem(
                                context = context,
                                docUri = docUri,
                                displayName = name,
                                folderPath = relativePath.ifBlank { rootName },
                                parentTreeUri = treeUri.toString()
                            )
                            discoveredTracks.add(item)
                        }
                    }

                    // Sort alphabetically per folder before recursing
                    subDirs.sortBy { it.second.lowercase() }
                    for ((subId, subPath) in subDirs) {
                        walk(subId, subPath, depth + 1)
                    }
                }
            }
        }

        walk(rootDocId, rootName, 0)

        FolderScanResult(
            folder = MusicFolderItem(
                id = "folder_${treeUri.toString().hashCode()}",
                treeUriString = treeUri.toString(),
                displayName = rootName,
                trackCount = discoveredTracks.size,
                subfolderCount = subfolderCount
            ),
            tracks = discoveredTracks.sortedWith(compareBy({ it.folderPath.lowercase() }, { it.title.lowercase() }))
        )
    }

    private fun isAudioFile(name: String, mime: String): Boolean {
        if (mime.startsWith("audio/")) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXTENSIONS
    }

    private fun queryDisplayName(context: Context, treeUri: Uri, docId: String): String? {
        return runCatching {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun buildTrackItem(
        context: Context,
        docUri: Uri,
        displayName: String,
        folderPath: String,
        parentTreeUri: String
    ): AudioTrackItem {
        val fallbackTitle = displayName.substringBeforeLast('.').replace('_', ' ').trim()
        var title = fallbackTitle.ifBlank { "Piste audio" }
        var artist = "Dossier local"
        var album = ""
        var duration = 0L

        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, docUri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }?.let { artist = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.takeIf { it.isNotBlank() }?.let { album = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { duration = it }
            } finally {
                retriever.release()
            }
        }

        return AudioTrackItem(
            id = "local_${docUri.toString().hashCode()}",
            uriString = docUri.toString(),
            title = title,
            artist = artist,
            album = album,
            durationMs = duration,
            sourceType = AudioSourceType.LOCAL_FILES,
            folderPath = folderPath,
            parentFolderUri = parentTreeUri
        )
    }
}
