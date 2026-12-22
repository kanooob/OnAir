package com.example.radio

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.model.TranscriptionLine
import com.example.model.TranscriptionUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Native Android live speech-to-text engine backed by [SpeechRecognizer].
 *
 * - Prefers on-device recognition on Android 12+ (API 31+) when installed, falling back to
 *   the standard Android recognition service.
 * - Keeps newest finalized sentences at index 0 (latest phrase on top).
 * - Automatically restarts listening between utterances while active, with safe backoff on
 *   transient or microphone-sharing errors.
 */
class SpeechTranscriptionEngine(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lineIdCounter = AtomicLong(1L)

    private val _state = MutableStateFlow(TranscriptionUiState())
    val state: StateFlow<TranscriptionUiState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var usingOnDevice: Boolean = false
    private var shouldListen: Boolean = false
    private var consecutiveAudioErrors: Int = 0
    private var restartRunnable: Runnable? = null

    fun start() {
        mainHandler.post {
            shouldListen = true
            consecutiveAudioErrors = 0
            if (!ensureRecognizer()) return@post
            startListeningInternal()
        }
    }

    fun stop() {
        mainHandler.post {
            shouldListen = false
            cancelScheduledRestart()
            runCatching { recognizer?.stopListening() }
            runCatching { recognizer?.cancel() }
            _state.update {
                it.copy(
                    isListening = false,
                    partialText = "",
                    statusMessage = "En pause",
                    errorMessage = null
                )
            }
        }
    }

    fun retry() {
        mainHandler.post {
            consecutiveAudioErrors = 0
            shouldListen = true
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
            destroyRecognizer()
            _state.update { it.copy(isListening = false, partialText = "") }
        }
    }

    private fun ensureRecognizer(): Boolean {
        if (recognizer != null) return true

        val onDeviceOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)
        val serviceOk = runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

        if (!onDeviceOk && !serviceOk) {
            _state.update {
                it.copy(
                    isAvailable = false,
                    isListening = false,
                    isUsingOnDevice = false,
                    statusMessage = "Reconnaissance vocale Android indisponible",
                    errorMessage = "Aucun moteur de transcription natif n'est installé sur cet appareil."
                )
            }
            return false
        }

        val created = if (onDeviceOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            usingOnDevice = true
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext) }.getOrNull()
                ?: run {
                    usingOnDevice = false
                    if (serviceOk) runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull() else null
                }
        } else {
            usingOnDevice = false
            runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
        }

        if (created == null) {
            _state.update {
                it.copy(
                    isAvailable = false,
                    isListening = false,
                    statusMessage = "Impossible d'ouvrir le moteur vocal",
                    errorMessage = "Le service de reconnaissance vocale Android n'a pas démarré."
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
                errorMessage = null
            )
        }
        return true
    }

    private fun startListeningInternal() {
        if (!shouldListen) return
        val rec = recognizer ?: return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            val localeTag = Locale.getDefault().toLanguageTag()
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            if (usingOnDevice) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        }

        runCatching { rec.startListening(intent) }
            .onSuccess {
                _state.update {
                    it.copy(
                        isListening = true,
                        statusMessage = if (usingOnDevice) "Écoute locale…" else "Écoute en direct…",
                        errorMessage = null
                    )
                }
            }
            .onFailure { err ->
                _state.update {
                    it.copy(
                        isListening = false,
                        statusMessage = "Erreur de démarrage",
                        errorMessage = err.localizedMessage ?: "Échec du moteur vocal Android"
                    )
                }
                scheduleRestart(1800L)
            }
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
            // Newest phrase ALWAYS at index 0 (top of the list)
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
                    statusMessage = if (usingOnDevice) "Écoute locale…" else "Écoute en direct…",
                    errorMessage = null
                )
            }
        }

        override fun onBeginningOfSpeech() {
            _state.update { it.copy(statusMessage = "Parole détectée…") }
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            _state.update { it.copy(statusMessage = "Finalisation…") }
        }

        override fun onError(error: Int) {
            if (!shouldListen) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    _state.update {
                        it.copy(
                            partialText = "",
                            statusMessage = if (usingOnDevice) "Écoute locale…" else "Écoute en direct…",
                            errorMessage = null
                        )
                    }
                    scheduleRestart(350L)
                }

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    scheduleRestart(900L)
                }

                SpeechRecognizer.ERROR_AUDIO -> {
                    consecutiveAudioErrors++
                    if (consecutiveAudioErrors >= 2) {
                        shouldListen = false
                        _state.update {
                            it.copy(
                                isListening = false,
                                partialText = "",
                                statusMessage = "Micro occupé par le direct",
                                errorMessage = "Cet appareil ne partage pas le micro entre la diffusion et la reconnaissance vocale simultanément."
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                isListening = false,
                                statusMessage = "Nouvelle tentative audio…",
                                errorMessage = null
                            )
                        }
                        scheduleRestart(2200L)
                    }
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    shouldListen = false
                    _state.update {
                        it.copy(
                            isListening = false,
                            partialText = "",
                            statusMessage = "Permission micro requise",
                            errorMessage = "Autorisez le microphone pour activer la transcription."
                        )
                    }
                }

                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                    _state.update {
                        it.copy(
                            isListening = false,
                            statusMessage = "Réseau indisponible",
                            errorMessage = "La reconnaissance vocale en ligne est inaccessible. Nouvel essai…"
                        )
                    }
                    scheduleRestart(3000L)
                }

                else -> {
                    _state.update {
                        it.copy(
                            isListening = false,
                            statusMessage = "Reprise de l'écoute…",
                            errorMessage = errorMessageFor(error)
                        )
                    }
                    scheduleRestart(1500L)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val best = matches?.firstOrNull().orEmpty()
            if (best.isNotBlank()) {
                appendFinalizedLine(best)
            } else {
                _state.update { it.copy(partialText = "") }
            }
            if (shouldListen) {
                scheduleRestart(260L)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val partial = matches?.firstOrNull().orEmpty().trim()
            if (partial.isNotBlank()) {
                _state.update { it.copy(partialText = partial, errorMessage = null) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun errorMessageFor(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_CLIENT -> "Erreur interne du moteur vocal Android"
        SpeechRecognizer.ERROR_SERVER -> "Service de reconnaissance vocale indisponible"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Langue non prise en charge"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Pack de langue indisponible"
        else -> "Interruption de la transcription (code $error)"
    }

    companion object {
        private const val MAX_LINES = 60
    }
}
