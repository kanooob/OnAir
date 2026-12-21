package com.example.radio

/**
 * Pure Kotlin HTTP/HTML/metadata security helpers (easily unit-testable on the JVM).
 */
object HttpSecurityUtils {

    /**
     * Strips CR, LF, NUL and other ASCII control characters to prevent HTTP header injection (CRLF).
     */
    fun sanitizeHttpHeaderValue(raw: String, maxLength: Int = 256): String {
        val cleaned = buildString(raw.length.coerceAtMost(maxLength)) {
            for (ch in raw) {
                if (length >= maxLength) break
                when {
                    ch == '\r' || ch == '\n' || ch == '\u0000' -> append(' ')
                    ch.code < 0x20 || ch.code == 0x7F -> Unit
                    else -> append(ch)
                }
            }
        }
        return cleaned.trim()
    }

    /**
     * Normalizes and sanitizes an Icecast mount point (leading slash, no CR/LF/spaces/control chars).
     */
    fun sanitizeMountPath(raw: String): String {
        val noCtrl = sanitizeHttpHeaderValue(raw, maxLength = 128)
            .replace(" ", "")
        if (noCtrl.isBlank()) return "/live"
        return if (noCtrl.startsWith("/")) noCtrl else "/$noCtrl"
    }

    /**
     * Escapes text safely for insertion into HTML elements and double-quoted attributes.
     */
    fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    /**
     * Strips CR/LF/quotes from ICY inline StreamTitle values.
     */
    fun sanitizeIcyTitle(raw: String): String =
        sanitizeHttpHeaderValue(raw, maxLength = 512)
            .replace("'", "’")

    /**
     * Constant-time string comparison for bearer/query tokens on the local HTTP server.
     */
    fun constantTimeEquals(a: String, b: String): Boolean {
        val ba = a.toByteArray(Charsets.UTF_8)
        val bb = b.toByteArray(Charsets.UTF_8)
        if (ba.size != bb.size) return false
        var diff = 0
        for (i in ba.indices) {
            diff = diff or (ba[i].toInt() xor bb[i].toInt())
        }
        return diff == 0
    }
}

/**
 * Simple metadata deduplicator tracking the last dispatched value.
 */
class MetadataDeduplicator {
    @Volatile
    private var lastSent: String? = null

    fun shouldSend(candidate: String, force: Boolean = false): Boolean {
        val normalized = candidate.trim()
        if (normalized.isEmpty()) return false
        if (force) return true
        return normalized != lastSent
    }

    fun markSent(value: String) {
        lastSent = value.trim()
    }

    fun reset() {
        lastSent = null
    }
}
