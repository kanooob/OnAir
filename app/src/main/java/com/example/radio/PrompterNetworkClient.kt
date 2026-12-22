package com.example.radio

import fr.galaxie.radio.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Pure text parser for teleprompter payloads received over HTTP/HTTPS or local Wi-Fi push.
 * Supports plain text as well as common JSON keys ("text", "script", "message", "prompter", "content").
 */
object PrompterTextParser {
    const val MAX_TEXT_BYTES = 64 * 1024
    const val MAX_ACCUMULATED_TEXT_BYTES = 256 * 1024

    fun extractText(rawBody: String, contentType: String? = null): String {
        val trimmed = rawBody.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (trimmed.isEmpty()) return ""

        val looksJson = (contentType?.contains("json", ignoreCase = true) == true) ||
            (trimmed.startsWith("{") && trimmed.endsWith("}"))
        if (looksJson) {
            val fromJson = runCatching {
                val obj = JSONObject(trimmed)
                listOf("text", "script", "message", "prompter", "content")
                    .firstNotNullOfOrNull { key ->
                        val v = obj.optString(key, "").trim()
                        v.takeIf { it.isNotEmpty() }
                    }
            }.getOrNull()
            if (!fromJson.isNullOrBlank()) {
                return fromJson.replace("\r\n", "\n").replace('\r', '\n')
            }
        }
        return trimmed
    }

    /**
     * Appends [incoming] to [existing] separated by a blank line, truncating from the beginning
     * when the UTF-8 byte size exceeds [maxBytes] (never splitting a multi-byte UTF-8 character).
     */
    fun appendBounded(
        existing: String,
        incoming: String,
        maxBytes: Int = MAX_ACCUMULATED_TEXT_BYTES
    ): String {
        if (incoming.isBlank()) return truncateStartUtf8(existing, maxBytes)
        val combined = if (existing.isBlank()) incoming else "$existing\n\n$incoming"
        return truncateStartUtf8(combined, maxBytes)
    }

    /**
     * Keeps the trailing portion of [text] so its UTF-8 encoding is at most [maxBytes] bytes.
     * Drops oldest content from the start on valid UTF-8 and paragraph/line boundaries when possible.
     */
    fun truncateStartUtf8(
        text: String,
        maxBytes: Int = MAX_ACCUMULATED_TEXT_BYTES
    ): String {
        if (maxBytes <= 0 || text.isEmpty()) return ""
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text

        var start = bytes.size - maxBytes
        // Advance past UTF-8 continuation bytes (10xxxxxx) to preserve a valid code point boundary
        while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) {
            start++
        }
        if (start >= bytes.size) return ""
        val sliced = String(bytes, start, bytes.size - start, Charsets.UTF_8)

        // Prefer dropping up to a clean paragraph/line break if it keeps at least half the buffer
        val paraIdx = sliced.indexOf("\n\n")
        if (paraIdx in 0 until sliced.length / 2) {
            return sliced.substring(paraIdx + 2)
        }
        val lineIdx = sliced.indexOf('\n')
        if (lineIdx in 0 until sliced.length / 2) {
            return sliced.substring(lineIdx + 1)
        }
        return sliced
    }

    fun isAllowedUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
    }
}

/**
 * Bounded, TLS-safe HTTP/HTTPS client to pull teleprompter scripts from a network endpoint.
 * Refuses HTTPS -> HTTP downgrades and limits response size to 64 KB.
 */
object PrompterNetworkClient {
    private const val CONNECT_TIMEOUT_MS = 6000
    private const val READ_TIMEOUT_MS = 6000
    private const val MAX_REDIRECTS = 3

    suspend fun fetch(rawUrl: String, authToken: String? = null): Result<String> = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (!PrompterTextParser.isAllowedUrl(trimmed)) {
            return@withContext Result.failure(
                IllegalArgumentException("URL invalide : utilisez https:// ou http://")
            )
        }

        runCatching {
            var currentUrl = trimmed
            var hops = 0
            while (true) {
                val url = URL(currentUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "OnAir-Radio-Prompter/${BuildConfig.VERSION_NAME}")
                    setRequestProperty("Accept", "text/plain, application/json;q=0.9, */*;q=0.5")
                    setRequestProperty("Cache-Control", "no-cache")
                    val host = url.host.orEmpty().lowercase()
                    val isSecureOrLoopback = url.protocol.equals("https", true) ||
                        host == "localhost" || host == "127.0.0.1"
                    if (!authToken.isNullOrBlank() && isSecureOrLoopback) {
                        setRequestProperty("Authorization", "Bearer ${authToken.trim()}")
                    }
                }

                try {
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location").orEmpty().trim()
                        if (location.isEmpty() || hops >= MAX_REDIRECTS) {
                            error("Trop de redirections ($code)")
                        }
                        val nextUrl = URL(url, location)
                        if (url.protocol.equals("https", true) && nextUrl.protocol.equals("http", true)) {
                            error("Redirection HTTPS vers HTTP refusée")
                        }
                        currentUrl = nextUrl.toString()
                        hops++
                        continue
                    }

                    if (code !in 200..299) {
                        error("Réponse HTTP $code")
                    }

                    val rawBytes = readBounded(conn)
                    val contentType = conn.contentType
                    val body = rawBytes.toString(Charsets.UTF_8)
                    return@runCatching PrompterTextParser.extractText(body, contentType)
                } finally {
                    conn.disconnect()
                }
            }
            error("Redirection invalide")
        }
    }

    private fun readBounded(conn: HttpURLConnection): ByteArray {
        val stream = conn.inputStream
        val buffer = ByteArray(4096)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            val allowed = minOf(read, PrompterTextParser.MAX_TEXT_BYTES - total)
            if (allowed > 0) {
                out.write(buffer, 0, allowed)
                total += allowed
            }
            if (total >= PrompterTextParser.MAX_TEXT_BYTES) break
        }
        return out.toByteArray()
    }
}
