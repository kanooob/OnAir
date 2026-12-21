package com.example

import com.example.model.AudioSourceType
import com.example.model.NowPlayingInfo
import com.example.model.TalkState
import com.example.model.defaultPresetJingles
import com.example.radio.AacAdtsEncoder
import com.example.radio.BuiltinJingleSynth
import com.example.radio.HttpSecurityUtils
import com.example.radio.MetadataDeduplicator
import com.example.radio.MetadataFormatter
import com.example.radio.MicStateTransitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
