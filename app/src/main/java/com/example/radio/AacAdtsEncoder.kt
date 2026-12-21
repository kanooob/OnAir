package com.example.radio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder

/**
 * Encodes 44.1 kHz 16-bit mono PCM into an ADTS-framed AAC-LC stream using Android's MediaCodec.
 * Standard Icecast 2 servers, VLC, browsers, and mobile players accept ADTS AAC with Content-Type: audio/aac.
 */
class AacAdtsEncoder(
    private val sampleRate: Int = 44100,
    private val channelCount: Int = 1,
    bitrateKbps: Int = 128
) {
    companion object {
        private const val TAG = "AacAdtsEncoder"
        const val CONTENT_TYPE_AAC = "audio/aac"
        const val CONTENT_TYPE_WAV = "audio/wav"

        /**
         * Builds a 7-byte ADTS header for a raw AAC-LC Access Unit payload.
         */
        fun buildAdtsHeader(
            payloadLength: Int,
            sampleRate: Int = 44100,
            channelCount: Int = 1
        ): ByteArray {
            val profile = 1 // AAC-LC (audioObjectType - 1 => 2 - 1 = 1)
            val freqIdx = sampleRateToAdtsIndex(sampleRate)
            val chanCfg = channelCount.coerceIn(1, 7)
            val frameLength = payloadLength + 7

            return ByteArray(7).also { packet ->
                packet[0] = 0xFF.toByte()
                packet[1] = 0xF1.toByte() // MPEG-4 (0), Layer 00, protection_absent=1 (no CRC)
                packet[2] = ((profile shl 6) or (freqIdx shl 2) or (chanCfg shr 2)).toByte()
                packet[3] = (((chanCfg and 3) shl 6) or (frameLength shr 11)).toByte()
                packet[4] = ((frameLength and 0x7FF) shr 3).toByte()
                packet[5] = (((frameLength and 7) shl 5) or 0x1F).toByte()
                packet[6] = 0xFC.toByte()
            }
        }

        fun sampleRateToAdtsIndex(sampleRate: Int): Int = when (sampleRate) {
            96000 -> 0
            88200 -> 1
            64000 -> 2
            48000 -> 3
            44100 -> 4
            32000 -> 5
            24000 -> 6
            22050 -> 7
            16000 -> 8
            12000 -> 9
            11025 -> 10
            8000 -> 11
            else -> 4 // fallback 44.1 kHz
        }
    }

    val targetBitrateKbps: Int = bitrateKbps.coerceIn(32, 320)

    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private val outCollector = ByteArrayOutputStream()
    private var ptsUs: Long = 0L

    @Volatile
    var isStarted: Boolean = false
        private set

    fun start(): Boolean {
        release()
        return runCatching {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                channelCount
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, targetBitrateKbps * 1000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            codec = encoder
            ptsUs = 0L
            isStarted = true
            Log.d(TAG, "AAC-LC encoder started: ${sampleRate}Hz ${channelCount}ch ${targetBitrateKbps}kbps")
            true
        }.getOrElse { err ->
            Log.w(TAG, "AAC encoder unavailable, will fall back to WAV PCM: ${err.message}")
            release()
            false
        }
    }

    /**
     * Feeds 16-bit LE PCM bytes and returns any ADTS-wrapped AAC bytes emitted so far.
     */
    @Synchronized
    fun encodePcm(pcmBytes: ByteArray, length: Int = pcmBytes.size): ByteArray {
        val encoder = codec ?: return ByteArray(0)
        if (!isStarted || length <= 0) return ByteArray(0)

        outCollector.reset()
        var offset = 0

        try {
            var stalledAttempts = 0
            while (offset < length) {
                val inIdx = encoder.dequeueInputBuffer(5_000L)
                if (inIdx < 0) {
                    drainOutput(encoder)
                    stalledAttempts++
                    if (stalledAttempts >= 8) break
                    continue
                }
                stalledAttempts = 0
                val inBuf = encoder.getInputBuffer(inIdx) ?: break
                inBuf.clear()
                inBuf.order(ByteOrder.LITTLE_ENDIAN)
                val toWrite = minOf(inBuf.remaining(), length - offset)
                val evenWrite = toWrite and 1.inv() // keep 16-bit sample alignment
                if (evenWrite <= 0) break
                inBuf.put(pcmBytes, offset, evenWrite)
                val sampleCount = evenWrite / (2 * channelCount)
                encoder.queueInputBuffer(inIdx, 0, evenWrite, ptsUs, 0)
                ptsUs += (sampleCount * 1_000_000L) / sampleRate
                offset += evenWrite
                drainOutput(encoder)
            }
            drainOutput(encoder)
        } catch (err: Exception) {
            Log.w(TAG, "AAC encode error: ${err.message}")
            return ByteArray(0)
        }

        return outCollector.toByteArray()
    }

    private fun drainOutput(encoder: MediaCodec) {
        while (true) {
            val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    // Format change is normal before the first AAC frame
                }
                outIdx >= 0 -> {
                    val outBuf = encoder.getOutputBuffer(outIdx)
                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (outBuf != null && bufferInfo.size > 0 && !isConfig) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val payload = ByteArray(bufferInfo.size)
                        outBuf.get(payload)
                        val header = buildAdtsHeader(payload.size, sampleRate, channelCount)
                        outCollector.write(header)
                        outCollector.write(payload)
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                }
                else -> return
            }
        }
    }

    @Synchronized
    fun release() {
        isStarted = false
        val enc = codec
        codec = null
        if (enc != null) {
            runCatching { enc.stop() }
            runCatching { enc.release() }
        }
    }
}
