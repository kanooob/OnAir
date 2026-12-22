package com.example

import com.example.model.AudioSourceType
import com.example.model.NowPlayingInfo
import com.example.model.OutputDeviceItem
import com.example.model.SavedOutputDevice
import com.example.model.TalkState
import com.example.model.defaultPresetJingles
import com.example.radio.AacAdtsEncoder
import com.example.radio.AuthRateLimiter
import com.example.radio.BuiltinJingleSynth
import com.example.radio.HttpSecurityUtils
import com.example.radio.MetadataDeduplicator
import com.example.radio.MetadataFormatter
import com.example.radio.MicPcmUtils
import com.example.radio.MicStateTransitions
import com.example.radio.OutputDeviceResolver
import com.example.radio.OutputTestTonePlayer
import com.example.radio.PrompterTextParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class OnAirUnitTests {

    @Test
    fun metadataFormatter_replacesAllVariables() {
        val now = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).parse("21/12/2026 14:35") ?: Date()
        val info = NowPlayingInfo(
            title = "Midnight City",
            artist = "M83",
            album = "Hurry Up",
            isPlaying = true,
            sourceType = AudioSourceType.LOCAL_FILES
        )
        val result = MetadataFormatter.format(
            template = "{radio} | {artiste} - {titre} ({album}) [{source}] {date} {heure}",
            nowPlaying = info,
            stationName = "OnAir FM",
            talkState = TalkState.IDLE,
            activeSource = AudioSourceType.LOCAL_FILES,
            now = now
        )
        assertEquals(
            "OnAir FM | M83 - Midnight City (Hurry Up) [Fichiers] 21/12/2026 14:35",
            result
        )
    }

    @Test
    fun metadataFormatter_liveMicSoloUsesVoiceLabel() {
        val info = NowPlayingInfo(
            title = "Ancien titre",
            artist = "Artiste",
            isPlaying = false,
            sourceType = AudioSourceType.LOCAL_FILES
        )
        val result = MetadataFormatter.format(
            template = "{artiste} - {titre} [{source}]",
            nowPlaying = info,
            stationName = "Studio",
            talkState = TalkState.LIVE_MIC,
            activeSource = AudioSourceType.LOCAL_FILES
        )
        assertEquals("Studio - Prise de parole en direct [Micro]", result)
    }

    @Test
    fun metadataFormatter_liveMicVoiceOverPrefixesCurrentTitle() {
        val info = NowPlayingInfo(
            title = "Track A",
            artist = "DJ Test",
            isPlaying = true,
            sourceType = AudioSourceType.EXTERNAL_STREAM
        )
        val result = MetadataFormatter.format(
            template = "{artiste} - {titre}",
            nowPlaying = info,
            stationName = "Studio",
            talkState = TalkState.LIVE_MIC,
            activeSource = AudioSourceType.EXTERNAL_STREAM
        )
        assertEquals("DJ Test - 🎙 Track A", result)
    }

    @Test
    fun escapeHtml_escapesScriptAndQuotes() {
        val payload = """<script>alert("xss" & '1')</script>"""
        val escaped = HttpSecurityUtils.escapeHtml(payload)
        assertEquals(
            "&lt;script&gt;alert(&quot;xss&quot; &amp; &#39;1&#39;)&lt;/script&gt;",
            escaped
        )
        assertFalse(escaped.contains("<"))
        assertFalse(escaped.contains(">"))
    }

    @Test
    fun sanitizeHttpHeaderValue_stripsCrlfAndControlChars() {
        val raw = "OnAir\r\nX-Injected: evil\u0000\u0007!"
        val clean = HttpSecurityUtils.sanitizeHttpHeaderValue(raw)
        assertFalse(clean.contains('\r'))
        assertFalse(clean.contains('\n'))
        assertFalse(clean.contains('\u0000'))
        assertFalse(clean.contains('\u0007'))
        assertEquals("OnAir  X-Injected: evil !", clean)
    }

    @Test
    fun sanitizeMountPath_normalizesSlashAndStripsWhitespaceAndCrlf() {
        assertEquals("/live", HttpSecurityUtils.sanitizeMountPath("   "))
        assertEquals("/radio.aac", HttpSecurityUtils.sanitizeMountPath("radio.aac"))
        assertEquals("/liveX", HttpSecurityUtils.sanitizeMountPath("/live\r\n X"))
    }

    @Test
    fun sanitizeIcyTitle_replacesSingleQuoteAndCrlf() {
        val clean = HttpSecurityUtils.sanitizeIcyTitle("L'artiste\r\n- Titre")
        assertFalse(clean.contains('\''))
        assertFalse(clean.contains('\r'))
        assertFalse(clean.contains('\n'))
        assertEquals("L’artiste  - Titre", clean)
    }

    @Test
    fun constantTimeEquals_matchesExactStringsOnly() {
        assertTrue(HttpSecurityUtils.constantTimeEquals("secret-token-123", "secret-token-123"))
        assertFalse(HttpSecurityUtils.constantTimeEquals("secret-token-123", "secret-token-124"))
        assertFalse(HttpSecurityUtils.constantTimeEquals("short", "longer"))
    }

    @Test
    fun metadataDeduplicator_skipsDuplicatesAndSupportsForceAndReset() {
        val dedup = MetadataDeduplicator()
        assertFalse(dedup.shouldSend("   "))
        assertTrue(dedup.shouldSend("Title A"))
        dedup.markSent("Title A")
        assertFalse(dedup.shouldSend("Title A"))
        assertFalse(dedup.shouldSend("  Title A  "))
        assertTrue(dedup.shouldSend("Title A", force = true))
        assertTrue(dedup.shouldSend("Title B"))
        dedup.reset()
        assertTrue(dedup.shouldSend("Title A"))
    }

    @Test
    fun micStateTransitions_followConfirmedStartOnly() {
        assertEquals(TalkState.LIVE_MIC, MicStateTransitions.afterStartAttempt(started = true))
        assertEquals(TalkState.IDLE, MicStateTransitions.afterStartAttempt(started = false))
        assertEquals(TalkState.IDLE, MicStateTransitions.afterCancelArmed())
        assertEquals(TalkState.RESUMING, MicStateTransitions.afterStopMic())
        assertEquals(TalkState.IDLE, MicStateTransitions.afterResumeComplete())
    }

    @Test
    fun adtsHeader_encodesSyncWordAndFrameLength() {
        val header = AacAdtsEncoder.buildAdtsHeader(
            payloadLength = 250,
            sampleRate = 44100,
            channelCount = 1
        )
        assertEquals(7, header.size)
        assertEquals(0xFF, header[0].toInt() and 0xFF)
        assertEquals(0xF1, header[1].toInt() and 0xFF)
        val decodedLength =
            ((header[3].toInt() and 0x03) shl 11) or
                ((header[4].toInt() and 0xFF) shl 3) or
                ((header[5].toInt() and 0xE0) shr 5)
        assertEquals(257, decodedLength)
        assertEquals(4, AacAdtsEncoder.sampleRateToAdtsIndex(44100))
        assertEquals(3, AacAdtsEncoder.sampleRateToAdtsIndex(48000))
    }

    @Test
    fun audioSources_containOnlyLocalFilesAndExternalStream() {
        val names = AudioSourceType.entries.map { it.name }
        assertEquals(listOf("LOCAL_FILES", "EXTERNAL_STREAM"), names)
    }

    @Test
    fun builtinJingleSynth_generatesNonSilentPcmForAllPresets() {
        val presets = defaultPresetJingles()
        assertTrue(presets.size >= 4)
        for (preset in presets) {
            val effectId = preset.builtinEffect ?: error("Preset missing builtinEffect: ${preset.id}")
            val pcm = BuiltinJingleSynth.synthesize(effectId)
            assertTrue("PCM empty for $effectId", pcm.isNotEmpty())
            val peak = pcm.maxOf { abs(it.toInt()) }
            assertTrue("PCM silent for $effectId (peak=$peak)", peak > 1000)
        }
    }

    @Test
    fun outputDeviceResolver_keepsRememberedDeviceWhenDisconnected() {
        val speaker = OutputDeviceItem(
            id = 1,
            name = "Haut-parleur du téléphone",
            categoryLabel = "Haut-parleur",
            deviceType = 2,
            isSpeaker = true
        )
        val savedBt = SavedOutputDevice(
            id = 42,
            stableKey = "8_jbl flip 5",
            name = "JBL Flip 5",
            categoryLabel = "Bluetooth",
            deviceType = 8,
            isBluetooth = true
        )

        val resolved = OutputDeviceResolver.resolve(
            connected = listOf(speaker),
            preferred = savedBt,
            currentSelectedId = 42
        )

        assertEquals(2, resolved.devices.size)
        assertEquals(42, resolved.selectedDeviceId)
        assertNull(resolved.matchedConnectedDevice)
        val first = resolved.devices.first()
        assertEquals("JBL Flip 5", first.name)
        assertFalse(first.isConnected)
        assertTrue(first.isActive)
        assertFalse(resolved.devices.last().isActive)
    }

    @Test
    fun outputDeviceResolver_reselectsDeviceOnReconnectWithNewId() {
        val speaker = OutputDeviceItem(
            id = 1,
            name = "Haut-parleur du téléphone",
            categoryLabel = "Haut-parleur",
            deviceType = 2,
            isSpeaker = true
        )
        val reconnectedBt = OutputDeviceItem(
            id = 99,
            name = "JBL Flip 5",
            categoryLabel = "Bluetooth",
            deviceType = 8,
            isBluetooth = true
        )
        val savedBt = SavedOutputDevice(
            id = -1234,
            stableKey = "8_jbl flip 5",
            name = "JBL Flip 5",
            categoryLabel = "Bluetooth",
            deviceType = 8,
            isBluetooth = true
        )

        val resolved = OutputDeviceResolver.resolve(
            connected = listOf(reconnectedBt, speaker),
            preferred = savedBt,
            currentSelectedId = -1234
        )

        assertEquals(99, resolved.selectedDeviceId)
        assertNotNull(resolved.matchedConnectedDevice)
        assertEquals(99, resolved.updatedPreferred?.id)
        assertTrue(resolved.devices.first { it.id == 99 }.isActive)
        assertTrue(resolved.devices.first { it.id == 99 }.isConnected)
        assertFalse(resolved.devices.first { it.id == 1 }.isActive)
    }

    @Test
    fun outputDeviceResolver_avoidsIdCollisionAndDoesNotSwitchToOtherBluetooth() {
        val otherBtWithReusedId = OutputDeviceItem(
            id = 42,
            name = "AirPods Pro",
            categoryLabel = "Bluetooth",
            deviceType = 8,
            isBluetooth = true
        )
        val savedBt = SavedOutputDevice(
            id = 42,
            stableKey = "8_jbl flip 5",
            name = "JBL Flip 5",
            categoryLabel = "Bluetooth",
            deviceType = 8,
            isBluetooth = true
        )

        val resolved = OutputDeviceResolver.resolve(
            connected = listOf(otherBtWithReusedId),
            preferred = savedBt,
            currentSelectedId = 42
        )

        assertNull(resolved.matchedConnectedDevice)
        val remembered = resolved.devices.first { it.name == "JBL Flip 5" }
        assertFalse(remembered.isConnected)
        assertTrue(remembered.isActive)
        assertTrue(remembered.id < 0)
        assertFalse(resolved.devices.first { it.name == "AirPods Pro" }.isActive)
    }

    @Test
    fun micPcmUtils_mixSamples_combinesPrimaryAndExtraAndClamps() {
        val primary = byteArrayOf(
            (1000 and 0xFF).toByte(), (1000 shr 8).toByte(),
            (30000 and 0xFF).toByte(), (30000 shr 8).toByte()
        )
        val extra = shortArrayOf(500, 10000)

        val db = MicPcmUtils.mixSamples(primary, primary.size, listOf(extra), gain = 1.0f)

        val s0 = ((primary[1].toInt() shl 8) or (primary[0].toInt() and 0xFF)).toShort().toInt()
        val s1 = ((primary[3].toInt() shl 8) or (primary[2].toInt() and 0xFF)).toShort().toInt()
        assertEquals(1500, s0)
        assertEquals(Short.MAX_VALUE.toInt(), s1)
        assertTrue(db > -60f)
    }

    @Test
    fun micPcmUtils_resamplePcm16To16k_producesExpectedLengthAndPreservesSignal() {
        val inSamples = 441
        val input = ByteArray(inSamples * 2)
        for (i in 0 until inSamples) {
            val s = 12000
            input[i * 2] = (s and 0xFF).toByte()
            input[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }

        val out = MicPcmUtils.resamplePcm16To16k(input, input.size, inputSampleRate = 44100, targetSampleRate = 16000)
        val outSamples = out.size / 2
        assertEquals(160, outSamples)
        val firstSample = ((out[1].toInt() shl 8) or (out[0].toInt() and 0xFF)).toShort().toInt()
        assertEquals(12000, firstSample)
    }

    @Test
    fun outputTestTonePlayer_buildTestChimePcm_isNonEmptyAndNonSilent() {
        val pcm = OutputTestTonePlayer.buildTestChimePcm(44100)
        assertTrue("Chime PCM should be non-empty", pcm.isNotEmpty())
        val peak = pcm.maxOf { abs(it.toInt()) }
        assertTrue("Chime PCM should be audible (peak=$peak)", peak > 1000)
    }

    @Test
    fun prompterTextParser_appendBounded_capsAt256KbAndTruncatesStart() {
        var accumulated = ""
        val chunk = "Ligne de script radio avec accents éàùçô — ${"A".repeat(4000)}"
        repeat(80) { i ->
            accumulated = PrompterTextParser.appendBounded(
                existing = accumulated,
                incoming = "MSG_$i $chunk"
            )
        }
        val bytes = accumulated.toByteArray(Charsets.UTF_8)
        assertTrue("Expected <= 256 KB, got ${bytes.size}", bytes.size <= PrompterTextParser.MAX_ACCUMULATED_TEXT_BYTES)
        assertTrue("Latest message should be preserved", accumulated.contains("MSG_79"))
        assertFalse("Oldest message should have been dropped", accumulated.contains("MSG_0 "))
        assertFalse("No replacement char allowed", accumulated.contains('\uFFFD'))
    }

    @Test
    fun prompterTextParser_truncateStartUtf8_preservesMultiByteBoundaries() {
        val repeated = "🎙 Émission directe — café crème\n".repeat(12)
        val capped = PrompterTextParser.truncateStartUtf8(repeated, maxBytes = 100)
        val bytes = capped.toByteArray(Charsets.UTF_8)
        assertTrue("Expected <= 100 bytes, got ${bytes.size}", bytes.size <= 100)
        assertFalse("Should never split a UTF-8 code point", capped.contains('\uFFFD'))
        assertTrue("Should keep the tail content", capped.endsWith("café crème\n"))
    }

    @Test
    fun authRateLimiter_appliesDelayLocksOutBacksOffAndResets() {
        var nowMs = 100_000L
        val limiter = AuthRateLimiter(
            maxFailuresBeforeLock = 3,
            baseLockoutMs = 10_000L,
            maxLockoutMs = 60_000L,
            failureWindowMs = 30_000L,
            maxTrackedClients = 4,
            clockMs = { nowMs }
        )

        val ip = "192.168.1.42"
        assertEquals(0L, limiter.retryAfterSeconds(ip))
        assertEquals(0L, limiter.suggestedDelayMs(ip))

        assertEquals(0L, limiter.recordFailure(ip))
        assertEquals(250L, limiter.suggestedDelayMs(ip))
        assertEquals(0L, limiter.recordFailure(ip))
        assertEquals(500L, limiter.suggestedDelayMs(ip))

        val firstLock = limiter.recordFailure(ip)
        assertEquals(10L, firstLock)
        assertEquals(10L, limiter.retryAfterSeconds(ip))

        // Wait out lockout and fail again -> exponential backoff (20s)
        nowMs += 10_001L
        assertEquals(0L, limiter.retryAfterSeconds(ip))
        val secondLock = limiter.recordFailure(ip)
        assertEquals(20L, secondLock)

        // Successful auth clears lockout and counters
        limiter.recordSuccess(ip)
        assertEquals(0L, limiter.retryAfterSeconds(ip))
        assertEquals(0L, limiter.suggestedDelayMs(ip))

        // Bounded client tracking under many distinct IPs
        for (i in 1..10) {
            limiter.recordFailure("10.0.0.$i")
        }
        assertEquals(0L, limiter.retryAfterSeconds("10.0.0.1"))
    }
}
