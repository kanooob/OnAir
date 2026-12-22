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

/**
 * Thread-safe, bounded per-IP rate limiter for local HTTP authentication endpoints.
 * Applies progressive delay on repeated failures and a temporary exponential lockout after
 * [maxFailuresBeforeLock] consecutive invalid attempts.
 */
class AuthRateLimiter(
    private val maxFailuresBeforeLock: Int = 5,
    private val baseLockoutMs: Long = 15_000L,
    private val maxLockoutMs: Long = 5 * 60_000L,
    private val failureWindowMs: Long = 2 * 60_000L,
    private val maxTrackedClients: Int = 256,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class Entry(
        var failures: Int = 0,
        var lastFailureMs: Long = 0L,
        var lockedUntilMs: Long = 0L
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    /**
     * Returns remaining lockout duration in whole seconds (rounded up), or 0 if not locked.
     */
    fun retryAfterSeconds(clientKey: String): Long = synchronized(lock) {
        val now = clockMs()
        val entry = entries[clientKey] ?: return 0L
        if (entry.lockedUntilMs > now) {
            return ((entry.lockedUntilMs - now) + 999L) / 1000L
        }
        if (entry.lockedUntilMs > 0L) {
            // Lock expired; start fresh after waiting out the lockout period
            entry.lockedUntilMs = 0L
            if (now - entry.lastFailureMs > failureWindowMs) {
                entries.remove(clientKey)
            }
        } else if (now - entry.lastFailureMs > failureWindowMs) {
            entries.remove(clientKey)
        }
        return 0L
    }

    /**
     * Records a failed authentication attempt for [clientKey].
     * Returns the active lockout duration in seconds if locked, or 0 otherwise.
     */
    fun recordFailure(clientKey: String): Long = synchronized(lock) {
        val now = clockMs()
        evictIfNeededLocked(now)

        val existing = entries[clientKey]
        val entry = if (existing == null || (existing.lockedUntilMs <= now && now - existing.lastFailureMs > failureWindowMs)) {
            Entry().also { entries[clientKey] = it }
        } else {
            existing
        }

        entry.failures++
        entry.lastFailureMs = now

        if (entry.failures >= maxFailuresBeforeLock) {
            val exponent = (entry.failures - maxFailuresBeforeLock).coerceIn(0, 10)
            val multiplier = 1L shl exponent
            val lockoutMs = minOf(maxLockoutMs, baseLockoutMs.saturatingMultiply(multiplier))
            entry.lockedUntilMs = now + lockoutMs
            return ((lockoutMs + 999L) / 1000L).coerceAtLeast(1L)
        }
        return 0L
    }

    /**
     * Suggested progressive delay (ms) after failed attempts before responding 401.
     */
    fun suggestedDelayMs(clientKey: String): Long = synchronized(lock) {
        val failures = entries[clientKey]?.failures ?: return 0L
        return minOf(failures * 250L, 1500L)
    }

    fun recordSuccess(clientKey: String) {
        synchronized(lock) {
            entries.remove(clientKey)
        }
    }

    private fun evictIfNeededLocked(now: Long) {
        if (entries.size < maxTrackedClients) return
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next().value
            if (e.lockedUntilMs <= now && now - e.lastFailureMs > failureWindowMs) {
                it.remove()
            }
        }
        while (entries.size >= maxTrackedClients) {
            val first = entries.entries.iterator()
            if (!first.hasNext()) break
            first.next()
            first.remove()
        }
    }

    private fun Long.saturatingMultiply(other: Long): Long {
        if (this == 0L || other == 0L) return 0L
        return if (this > Long.MAX_VALUE / other) Long.MAX_VALUE else this * other
    }
}

