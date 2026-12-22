package com.example.radio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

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
    private val runGeneration = AtomicLong(0L)
    private var job: Job? = null

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var volume: Float = 1.0f

    @Volatile
    private var pendingSeekMs: Long = -1L

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
    }

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1.5f)
    }

    /** Schedules a thread-safe seek on the decode loop so local playback and broadcast stay synced. */
    fun seekTo(positionMs: Long) {
        pendingSeekMs = positionMs.coerceAtLeast(0L)
    }

    fun start(uriString: String) {
        stop()
        val myGen = runGeneration.incrementAndGet()
        paused = false
        pendingSeekMs = -1L
        job = scope.launch {
            runCatching {
                decodeLoop(Uri.parse(uriString), myGen)
            }.onFailure { err ->
                if (myGen == runGeneration.get()) {
                    Log.w("LocalPcmDecoder", "Decode stopped: ${err.message}")
                }
            }
        }
    }

    fun stop() {
        runGeneration.incrementAndGet()
        job?.cancel()
        job = null
        pendingSeekMs = -1L
    }

    private fun decodeLoop(uri: Uri, myGen: Long) {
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

            // Throttle decoder to roughly real-time; reset clock on resume/seek to prevent burst-emit
            var startWallMs = SystemClock.elapsedRealtime()
            var emittedSamples = 0L
            var wasPaused = false

            while (myGen == runGeneration.get() && !outputDone) {
                val seekTarget = pendingSeekMs
                if (seekTarget >= 0L) {
                    pendingSeekMs = -1L
                    runCatching {
                        extractor.seekTo(seekTarget * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        codec.flush()
                    }
                    inputDone = false
                    outputDone = false
                    fracIndex = 0.0
                    startWallMs = SystemClock.elapsedRealtime()
                    emittedSamples = 0L
                }

                if (paused) {
                    wasPaused = true
                    Thread.sleep(35L)
                    continue
                } else if (wasPaused) {
                    wasPaused = false
                    startWallMs = SystemClock.elapsedRealtime()
                    emittedSamples = 0L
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
                    if (outBuf != null && bufferInfo.size > 0 && myGen == runGeneration.get() && !paused) {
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
                                val actualElapsedMs = SystemClock.elapsedRealtime() - startWallMs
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
}
