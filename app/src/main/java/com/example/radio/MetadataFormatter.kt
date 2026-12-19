package com.example.radio

import com.example.model.AudioSourceType
import com.example.model.NowPlayingInfo
import com.example.model.TalkState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Formats custom stream metadata templates using dynamic variables:
 * {titre}, {artiste}, {album}, {heure}, {date}, {radio}, {source}
 */
object MetadataFormatter {

    val AVAILABLE_VARIABLES = listOf(
        "{titre}" to "Titre",
        "{artiste}" to "Artiste",
        "{heure}" to "Heure",
        "{date}" to "Date",
        "{album}" to "Album",
        "{radio}" to "Radio",
        "{source}" to "Source"
    )

    const val DEFAULT_TEMPLATE = "{radio} • {artiste} - {titre} ({heure})"

    fun format(
        template: String,
        nowPlaying: NowPlayingInfo,
        stationName: String,
        talkState: TalkState,
        activeSource: AudioSourceType,
        now: Date = Date()
    ): String {
        val rawTemplate = template.ifBlank { DEFAULT_TEMPLATE }
        val timeStr = SimpleDateFormat("HH:mm", Locale.FRANCE).format(now)
        val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).format(now)

        val effectiveTitle = when {
            talkState == TalkState.LIVE_MIC && !nowPlaying.isPlaying -> "Prise de parole en direct"
            talkState == TalkState.LIVE_MIC && nowPlaying.isPlaying -> "🎙 ${nowPlaying.title}"
            else -> nowPlaying.title.ifBlank { "En direct" }
        }
        val effectiveArtist = when {
            talkState == TalkState.LIVE_MIC && !nowPlaying.isPlaying -> stationName.ifBlank { "Animateur" }
            else -> nowPlaying.artist.ifBlank { stationName.ifBlank { "Galaxie Radio" } }
        }
        val sourceLabel = if (talkState == TalkState.LIVE_MIC && !nowPlaying.isPlaying) {
            "Micro"
        } else {
            activeSource.shortLabel
        }

        return rawTemplate
            .replace("{titre}", effectiveTitle, ignoreCase = true)
            .replace("{artiste}", effectiveArtist, ignoreCase = true)
            .replace("{album}", nowPlaying.album.ifBlank { "" }, ignoreCase = true)
            .replace("{heure}", timeStr, ignoreCase = true)
            .replace("{date}", dateStr, ignoreCase = true)
            .replace("{radio}", stationName.ifBlank { "Galaxie Radio" }, ignoreCase = true)
            .replace("{source}", sourceLabel, ignoreCase = true)
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }
}
