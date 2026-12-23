package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.ConnectionState
import com.example.model.LocalServerConfig
import com.example.radio.PrompterTextParser
import com.example.radio.WebradioStreamEngine
import fr.galaxie.radio.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  private data class RawHttpResponse(
    val statusCode: Int,
    val headers: Map<String, String>,
    val body: String
  )

  private fun sendRawHttp(
    port: Int,
    method: String,
    path: String,
    headers: Map<String, String> = emptyMap(),
    body: String = ""
  ): RawHttpResponse {
    val bodyBytes = body.toByteArray(Charsets.UTF_8)
    Socket("127.0.0.1", port).use { socket ->
      socket.soTimeout = 5000
      val out = socket.getOutputStream()
      val req = buildString {
        append("$method $path HTTP/1.1\r\n")
        append("Host: 127.0.0.1:$port\r\n")
        append("Connection: close\r\n")
        headers.forEach { (k, v) -> append("$k: $v\r\n") }
        if (bodyBytes.isNotEmpty() || method == "POST" || method == "PUT") {
          append("Content-Length: ${bodyBytes.size}\r\n")
        }
        append("\r\n")
      }
      out.write(req.toByteArray(Charsets.UTF_8))
      if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
      out.flush()

      val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
      val statusLine = reader.readLine() ?: error("Empty HTTP response for $method $path")
      val code = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: error("Bad status line: $statusLine")
      val respHeaders = mutableMapOf<String, String>()
      while (true) {
        val line = reader.readLine() ?: break
        if (line.isEmpty()) break
        val idx = line.indexOf(':')
        if (idx > 0) {
          respHeaders[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
      }
      val respBody = reader.readText()
      return RawHttpResponse(code, respHeaders, respBody)
    }
  }

  private fun startEngineOnFreePort(context: Context): Pair<WebradioStreamEngine, Int> {
    val port = ServerSocket(0).use { it.localPort }
    val engine = WebradioStreamEngine(context)
    engine.startLocalServer(
      LocalServerConfig(
        port = port,
        stationName = "OnAir Test",
        localNetworkOnly = true,
        requireAuth = false,
        maxClients = 4
      )
    )
    val deadline = System.currentTimeMillis() + 5000L
    while (System.currentTimeMillis() < deadline && engine.localServerState.value !is ConnectionState.Live) {
      Thread.sleep(25L)
    }
    assertTrue(
      "Expected local server Live on port $port, got ${engine.localServerState.value}",
      engine.localServerState.value is ConnectionState.Live
    )
    return engine to port
  }

  @Test
  fun `prompter endpoints return 404 when disabled and 200 when enabled`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val (engine, port) = startEngineOnFreePort(context)
    try {
      engine.setPrompterEnabled(false)
      assertEquals(404, sendRawHttp(port, "GET", "/prompter").statusCode)
      assertEquals(404, sendRawHttp(port, "GET", "/promter").statusCode)
      assertEquals(
        404,
        sendRawHttp(port, "POST", "/prompter", mapOf("Content-Type" to "text/plain"), "hello").statusCode
      )
      assertEquals(
        404,
        sendRawHttp(port, "POST", "/promter", mapOf("Content-Type" to "text/plain"), "hello").statusCode
      )

      engine.setPrompterEnabled(true)
      val post = sendRawHttp(port, "POST", "/prompter", mapOf("Content-Type" to "text/plain"), "Bonjour studio")
      assertEquals(200, post.statusCode)
      val get = sendRawHttp(port, "GET", "/promter?format=json")
      assertEquals(200, get.statusCode)
      assertTrue("Expected received text in JSON: ${get.body}", get.body.contains("Bonjour studio"))
    } finally {
      engine.stopAll()
    }
  }

  @Test
  fun `prompter local text is capped at 256 KB`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val (engine, port) = startEngineOnFreePort(context)
    try {
      engine.setPrompterEnabled(true)
      val chunk = "X".repeat(32 * 1024)
      for (i in 1..10) {
        val resp = sendRawHttp(
          port,
          "POST",
          "/prompter",
          mapOf("Content-Type" to "text/plain"),
          "SEG_${i}_$chunk"
        )
        assertEquals(200, resp.statusCode)
      }
      val get = sendRawHttp(port, "GET", "/prompter?format=json")
      assertEquals(200, get.statusCode)
      val json = org.json.JSONObject(get.body)
      val stored = json.getString("text")
      val size = stored.toByteArray(Charsets.UTF_8).size
      assertTrue("Expected stored text <= 256 KB, got $size", size <= PrompterTextParser.MAX_ACCUMULATED_TEXT_BYTES)
      assertTrue("Latest segment should remain", stored.contains("SEG_10_"))
      assertFalse("Oldest segment should be truncated", stored.contains("SEG_1_"))
    } finally {
      engine.stopAll()
    }
  }

  @Test
  fun `prompter auth locks out repeated invalid attempts with 429`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val (engine, port) = startEngineOnFreePort(context)
    try {
      engine.setPrompterEnabled(true)
      engine.setPrompterSecurity(requireAuth = true, token = "S3cr3tK3y99")

      repeat(4) {
        val r = sendRawHttp(
          port,
          "POST",
          "/prompter",
          mapOf("Content-Type" to "text/plain", "X-Prompter-Key" to "wrong"),
          "intrusion"
        )
        assertEquals(401, r.statusCode)
      }
      val fifth = sendRawHttp(
        port,
        "POST",
        "/prompter",
        mapOf("Content-Type" to "text/plain", "X-Prompter-Key" to "wrong"),
        "intrusion"
      )
      assertTrue("Expected 401 or 429 on 5th failure, got ${fifth.statusCode}", fifth.statusCode == 401 || fifth.statusCode == 429)

      val locked = sendRawHttp(
        port,
        "POST",
        "/prompter",
        mapOf("Content-Type" to "text/plain", "X-Prompter-Key" to "S3cr3tK3y99"),
        "blocked"
      )
      assertEquals(429, locked.statusCode)
      assertTrue("Expected Retry-After header", !locked.headers["retry-after"].isNullOrBlank())
    } finally {
      engine.stopAll()
    }
  }

  @Test
  fun `prompter html safely escapes special characters in auth key literal`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val (engine, port) = startEngineOnFreePort(context)
    try {
      val trickyKey = "k'\"\\test"
      engine.setPrompterEnabled(true)
      engine.setPrompterSecurity(requireAuth = true, token = trickyKey)

      val encoded = java.net.URLEncoder.encode(trickyKey, "UTF-8")
      val get = sendRawHttp(port, "GET", "/prompter?key=$encoded")
      assertEquals(200, get.statusCode)
      assertTrue("Expected JSON-quoted JS string", get.body.contains("let authKey = \"k'\\\"\\\\test\""))
      assertTrue("Expected 429 Retry-After message in poll/send script", get.body.contains("Bloqué temporairement"))
    } finally {
      engine.stopAll()
    }
  }

  @Test
  fun `broadcast service declares mediaPlayback and microphone foreground types`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val cn = android.content.ComponentName(context, com.example.radio.RadioBroadcastService::class.java)
    val info = context.packageManager.getServiceInfo(cn, 0)
    val expected = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
      android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
    assertEquals(expected, info.foregroundServiceType and expected)
  }

  @Test
  fun `transcription engine fallback label clearly warns about Android voice service`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val engine = com.example.radio.SpeechTranscriptionEngine(context)
    try {
      assertEquals(
        "Peut passer par le service vocal Android",
        engine.state.value.engineLabel
      )
      // Feeding PCM while no pipe is active must be a fast non-blocking no-op
      engine.feedAudioPcm44k(ByteArray(1764 * 2), 1764 * 2)
    } finally {
      engine.release()
    }
  }
}
