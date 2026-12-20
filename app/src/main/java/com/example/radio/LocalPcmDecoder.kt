package com.example.radio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteOrder

/**
 * Lightweight real-time PCM decoder (MediaExtractor + MediaCodec) that feeds raw 16-bit mono
 * 44.1 kHz samples from local audio files into the WebradioStreamEngine mixer so listeners on
 * the local Wi-Fi server and Icecast2 hear the actual music — even mixed with live voice-over!
 */
class LocalPcmDecoder(
    private val context: Context,
    private val onPcmFrame: (ShortArray, Int) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var volume: Float = 1.0f

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
    }

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1.5f)
    }

    fun start(uriString: String) {
        stop()
        paused = false
        job = scope.launch {
            runCatching {
                decodeLoop(Uri.parse(uriString))
            }.onFailure { err ->
                Log.w("LocalPcmDecoder", "Decode stopped: ${err.message}")
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun decodeLoop(uri: Uri) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = trackFormat
                    break
                }
            }
            if (audioTrackIndex == -1 || format == null) return

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return
            var srcSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100
            var srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val targetRate = 44100
            var fracIndex = 0.0

            // Throttle decoder to roughly real-time so we don't flood the stream buffer
            val startWallMs = System.currentTimeMillis()
            var emittedSamples = 0L

            while (coroutineContextIsActive() && !outputDone) {
                if (paused) {
                    Thread.sleep(35L)
                    continue
                }

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIdx, 0, 0, 0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val newFmt = codec.outputFormat
                    if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        srcSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                    }
                    if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0) {
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)

                        val shortCount = bufferInfo.size / 2
                        val frameCount = shortCount / srcChannels
                        if (frameCount > 0) {
                            val monoSrc = ShortArray(frameCount)
                            for (f in 0 until frameCount) {
                                var sum = 0
                                for (c in 0 until srcChannels) {
                                    sum += outBuf.short.toInt()
                                }
                                monoSrc[f] = (sum / srcChannels).toShort()
                            }

                            val step = srcSampleRate.toDouble() / targetRate.toDouble()
                            val estimatedOut = ((frameCount / step).toInt() + 2).coerceAtLeast(1)
                            val resampled = ShortArray(estimatedOut)
                            var outCount = 0
                            val vol = volume
                            while (fracIndex < frameCount && outCount < resampled.size) {
                                val idx = fracIndex.toInt()
                                val scaled = (monoSrc[idx] * vol).toInt()
                                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                resampled[outCount++] = scaled.toShort()
                                fracIndex += step
                            }
                            fracIndex -= frameCount

                            if (outCount > 0) {
                                onPcmFrame(resampled, outCount)
                                emittedSamples += outCount

                                val expectedElapsedMs = (emittedSamples * 1000L) / targetRate
                                val actualElapsedMs = System.currentTimeMillis() - startWallMs
                                val aheadMs = expectedElapsedMs - actualElapsedMs
                                if (aheadMs > 25L) {
                                    Thread.sleep((aheadMs - 15L).coerceAtMost(80L))
                                }
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun coroutineContextIsActive(): Boolean = job?.isActive == true
}
