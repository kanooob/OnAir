package com.example.radio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.model.TranscriptionLine
import com.example.model.TranscriptionUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class SpeechTranscriptionEngine(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lineIdCounter = AtomicLong(1L)

    private val _state = MutableStateFlow(TranscriptionUiState())
    val state: StateFlow<TranscriptionUiState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var usingOnDevice: Boolean = false
    private var preferOnDevice: Boolean = true
    private var useAudioPipe: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private var shouldListen: Boolean = false
    private var consecutiveAudioErrors: Int = 0
    private var restartRunnable: Runnable? = null

    private val pipeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pipeLock = Any()
    private val pipeQueue = ArrayBlockingQueue<ByteArray>(PIPE_QUEUE_CAPACITY)
    private var pipeWriterJob: Job? = null
    @Volatile
    private var pipeWriteStream: OutputStream? = null
    @Volatile
    private var pipeWriteFd: ParcelFileDescriptor? = null
    @Volatile
    private var pipeReadFd: ParcelFileDescriptor? = null

    fun start() {
        mainHandler.post {
            shouldListen = true
            consecutiveAudioErrors = 0
            useAudioPipe = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            if (!ensureRecognizer()) return@post
            startListeningInternal()
        }
    }

    fun stop() {
        mainHandler.post {
            shouldListen = false
            cancelScheduledRestart()
            closePipe()
            runCatching { recognizer?.stopListening() }
            runCatching { recognizer?.cancel() }
            _state.update {
                it.copy(
                    isListening = false,
                    partialText = "",
                    statusMessage = "Pause",
                    errorMessage = null
                )
            }
        }
    }

    fun retry() {
        mainHandler.post {
            consecutiveAudioErrors = 0
            shouldListen = true
            useAudioPipe = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            preferOnDevice = true
            usingOnDevice = false
            closePipe()
            destroyRecognizer()
            if (!ensureRecognizer()) return@post
            startListeningInternal()
        }
    }

    fun clear() {
        _state.update {
            it.copy(
                partialText = "",
                lines = emptyList()
            )
        }
    }

    fun release() {
        mainHandler.post {
            shouldListen = false
            cancelScheduledRestart()
            closePipe()
            destroyRecognizer()
            _state.update { it.copy(isListening = false, partialText = "") }
        }
        pipeScope.cancel()
    }

    /**
     * Enqueues live mixed PCM (44.1 kHz mono 16-bit) for the active API 33+ SpeechRecognizer
     * pipe without ever blocking the real-time MicrophoneEngine capture thread.
     */
    fun feedAudioPcm44k(pcmBytes: ByteArray, length: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !useAudioPipe) return
        if (pipeWriteStream == null || length <= 0) return
        val pcm16k = MicPcmUtils.resamplePcm16To16k(pcmBytes, length, 44100, 16000)
        if (pcm16k.isEmpty()) return
        if (!pipeQueue.offer(pcm16k)) {
            pipeQueue.poll()
            pipeQueue.offer(pcm16k)
        }
    }

    private fun ensureRecognizer(): Boolean {
        if (recognizer != null) return true

        val serviceOk = runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)
        val onDeviceOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)
        val googleComponent = findPreferredRecognitionComponent()

        if (!serviceOk && !onDeviceOk && googleComponent == null) {
            _state.update {
                it.copy(
                    isAvailable = false,
                    isListening = false,
                    isUsingOnDevice = false,
                    engineLabel = "Indisponible",
                    statusMessage = "Indisponible",
                    errorMessage = "Reconnaissance vocale introuvable"
                )
            }
            return false
        }

        val created = if (preferOnDevice && onDeviceOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext) }.getOrNull()
                ?.also { usingOnDevice = true }
                ?: run {
                    preferOnDevice = false
                    usingOnDevice = false
                    createStandardRecognizer(googleComponent)
                }
        } else {
            usingOnDevice = false
            createStandardRecognizer(googleComponent)
                ?: if (onDeviceOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext) }.getOrNull()
                        ?.also { usingOnDevice = true }
                } else null
        }

        if (created == null) {
            _state.update {
                it.copy(
                    isAvailable = false,
                    isListening = false,
                    engineLabel = "Indisponible",
                    statusMessage = "Indisponible",
                    errorMessage = "Impossible d'ouvrir le service vocal"
                )
            }
            return false
        }

        created.setRecognitionListener(listener)
        recognizer = created
        _state.update {
            it.copy(
                isAvailable = true,
                isUsingOnDevice = usingOnDevice,
                engineLabel = engineLabelFor(usingOnDevice),
                errorMessage = null
            )
        }
        return true
    }

    private fun engineLabelFor(onDevice: Boolean): String =
        if (onDevice) "Moteur local (hors ligne)"
        else "Peut passer par le service vocal Android"

    private fun listeningStatusFor(onDevice: Boolean): String =
        if (onDevice) "Écoute locale…"
        else "Écoute · service vocal Android…"

    private fun createStandardRecognizer(preferredComponent: ComponentName?): SpeechRecognizer? {
        if (preferredComponent != null) {
            runCatching {
                SpeechRecognizer.createSpeechRecognizer(appContext, preferredComponent)
            }.getOrNull()?.let { return it }
        }
        return runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
    }

    private fun findPreferredRecognitionComponent(): ComponentName? = runCatching {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val services = appContext.packageManager.queryIntentServices(intent, 0)
        if (services.isEmpty()) return@runCatching null
        val preferredPkgs = listOf(
            "com.google.android.tts",
            "com.google.android.googlequicksearchbox",
            "com.google.android.as"
        )
        val match = services.firstOrNull { info ->
            preferredPkgs.any { pkg -> info.serviceInfo.packageName == pkg }
        } ?: services.first()
        ComponentName(match.serviceInfo.packageName, match.serviceInfo.name)
    }.getOrNull()

    private fun startListeningInternal() {
        if (!shouldListen) return
        val rec = recognizer ?: return
        closePipe()

        val localeTag = Locale.getDefault().toLanguageTag().ifBlank { "fr-FR" }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            if (usingOnDevice) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && useAudioPipe) {
                val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
                if (pipe != null) {
                    synchronized(pipeLock) {
                        pipeReadFd = pipe[0]
                        pipeWriteFd = pipe[1]
                        val stream = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
                        pipeWriteStream = stream
                        pipeQueue.clear()
                        startPipeWriterLocked(stream)
                    }
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                }
            }
        }

        runCatching { rec.startListening(intent) }
            .onSuccess {
                _state.update {
                    it.copy(
                        isListening = true,
                        isUsingOnDevice = usingOnDevice,
                        engineLabel = engineLabelFor(usingOnDevice),
                        statusMessage = listeningStatusFor(usingOnDevice),
                        errorMessage = null
                    )
                }
            }
            .onFailure { err ->
                closePipe()
                if (useAudioPipe) {
                    useAudioPipe = false
                    destroyRecognizer()
                    scheduleRestart(250L)
                } else {
                    _state.update {
                        it.copy(
                            isListening = false,
                            statusMessage = "Erreur",
                            errorMessage = err.localizedMessage ?: "Échec du service vocal"
                        )
                    }
                    destroyRecognizer()
                    scheduleRestart(1500L)
                }
            }
    }

    private fun startPipeWriterLocked(stream: OutputStream) {
        pipeWriterJob?.cancel()
        pipeWriterJob = pipeScope.launch {
            while (isActive && pipeWriteStream === stream) {
                val frame = runCatching { pipeQueue.poll(250L, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
                val ok = runCatching {
                    stream.write(frame)
                    stream.flush()
                    true
                }.getOrDefault(false)
                if (!ok) {
                    synchronized(pipeLock) {
                        if (pipeWriteStream === stream) {
                            closePipeLocked()
                        }
                    }
                    break
                }
            }
        }
    }

    private fun closePipe() = synchronized(pipeLock) {
        closePipeLocked()
    }

    private fun closePipeLocked() {
        pipeWriterJob?.cancel()
        pipeWriterJob = null
        pipeQueue.clear()
        runCatching { pipeWriteStream?.close() }
        pipeWriteStream = null
        runCatching { pipeWriteFd?.close() }
        pipeWriteFd = null
        runCatching { pipeReadFd?.close() }
        pipeReadFd = null
    }

    private fun scheduleRestart(delayMs: Long) {
        cancelScheduledRestart()
        if (!shouldListen) return
        val task = Runnable {
            if (!shouldListen) return@Runnable
            if (ensureRecognizer()) {
                startListeningInternal()
            }
        }
        restartRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelScheduledRestart() {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun appendFinalizedLine(rawText: String) {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return
        val newLine = TranscriptionLine(
            id = lineIdCounter.getAndIncrement(),
            text = cleaned,
            timestampMs = System.currentTimeMillis()
        )
        _state.update { cur ->
            val updated = (listOf(newLine) + cur.lines).take(MAX_LINES)
            cur.copy(
                lines = updated,
                partialText = "",
                errorMessage = null
            )
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            consecutiveAudioErrors = 0
            _state.update {
                it.copy(
                    isListening = true,
                    isUsingOnDevice = usingOnDevice,
                    engineLabel = engineLabelFor(usingOnDevice),
                    statusMessage = listeningStatusFor(usingOnDevice),
                    errorMessage = null
                )
            }
        }

        override fun onBeginningOfSpeech() {
            _state.update { it.copy(statusMessage = "Parole…") }
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            _state.update { it.copy(statusMessage = "Traitement…") }
        }

        override fun onError(error: Int) {
            if (!shouldListen) return
            closePipe()
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    _state.update {
                        it.copy(
                            partialText = "",
                            statusMessage = listeningStatusFor(usingOnDevice),
                            errorMessage = null
                        )
                    }
                    scheduleRestart(250L)
                }

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    destroyRecognizer()
                    scheduleRestart(700L)
                }

                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    if (usingOnDevice) {
                        preferOnDevice = false
                        usingOnDevice = false
                        destroyRecognizer()
                        scheduleRestart(250L)
                    } else {
                        _state.update {
                            it.copy(
                                isListening = false,
                                statusMessage = "Langue indisponible",
                                errorMessage = errorMessageFor(error)
                            )
                        }
                        scheduleRestart(2500L)
                    }
                }

                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                    val onDeviceOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)
                    if (!usingOnDevice && onDeviceOk) {
                        usingOnDevice = true
                        destroyRecognizer()
                        scheduleRestart(250L)
                    } else {
                        _state.update {
                            it.copy(
                                isListening = false,
                                statusMessage = "Hors ligne",
                                errorMessage = "Réseau indisponible"
                            )
                        }
                        scheduleRestart(2500L)
                    }
                }

                SpeechRecognizer.ERROR_AUDIO -> {
                    if (useAudioPipe) {
                        useAudioPipe = false
                        destroyRecognizer()
                        scheduleRestart(250L)
                        return
                    }
                    consecutiveAudioErrors++
                    if (consecutiveAudioErrors >= 3) {
                        shouldListen = false
                        _state.update {
                            it.copy(
                                isListening = false,
                                partialText = "",
                                statusMessage = "Micro occupé",
                                errorMessage = "Micro non partagé sur cet appareil"
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                isListening = false,
                                statusMessage = "Nouvel essai…",
                                errorMessage = null
                            )
                        }
                        destroyRecognizer()
                        scheduleRestart(1200L)
                    }
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    shouldListen = false
                    _state.update {
                        it.copy(
                            isListening = false,
                            partialText = "",
                            statusMessage = "Permission requise",
                            errorMessage = "Autorisez le microphone"
                        )
                    }
                }

                SpeechRecognizer.ERROR_CLIENT,
                SpeechRecognizer.ERROR_SERVER -> {
                    if (useAudioPipe) {
                        useAudioPipe = false
                        destroyRecognizer()
                        scheduleRestart(250L)
                    } else if (usingOnDevice) {
                        preferOnDevice = false
                        usingOnDevice = false
                        destroyRecognizer()
                        scheduleRestart(300L)
                    } else {
                        destroyRecognizer()
                        _state.update {
                            it.copy(
                                isListening = false,
                                statusMessage = "Reprise…",
                                errorMessage = errorMessageFor(error)
                            )
                        }
                        scheduleRestart(1200L)
                    }
                }

                else -> {
                    destroyRecognizer()
                    _state.update {
                        it.copy(
                            isListening = false,
                            statusMessage = "Reprise…",
                            errorMessage = errorMessageFor(error)
                        )
                    }
                    scheduleRestart(1200L)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            closePipe()
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val best = matches?.firstOrNull { it.isNotBlank() }.orEmpty()
            if (best.isNotBlank()) {
                appendFinalizedLine(best)
            } else {
                _state.update { it.copy(partialText = "") }
            }
            if (shouldListen) {
                scheduleRestart(180L)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val partial = matches?.firstOrNull { it.isNotBlank() }.orEmpty().trim()
            if (partial.isNotBlank()) {
                _state.update { it.copy(partialText = partial, errorMessage = null) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun errorMessageFor(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_CLIENT -> "Erreur moteur vocal"
        SpeechRecognizer.ERROR_SERVER -> "Service vocal indisponible"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Langue non prise en charge"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Pack de langue indisponible"
        else -> "Erreur transcription ($error)"
    }

    companion object {
        private const val MAX_LINES = 60
        private const val PIPE_QUEUE_CAPACITY = 24
    }
}
