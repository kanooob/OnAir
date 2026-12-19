package com.example.ui.components

import java.util.Locale

fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.FRANCE, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.FRANCE, "%02d:%02d", minutes, seconds)
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes o"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.FRANCE, "%.1f Ko", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.FRANCE, "%.2f Mo", mb)
    val gb = mb / 1024.0
    return String.format(Locale.FRANCE, "%.2f Go", gb)
}

fun formatDb(db: Float): String {
    val clamped = db.coerceIn(-60f, 0f)
    return if (clamped <= -59f) "-∞ dB" else String.format(Locale.FRANCE, "%.1f dB", clamped)
}
