package com.waveflow.app.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.vboard.app.voice.SpeakerIsolationMode

/**
 * Continuous Google / System Voice session built on Android's [SpeechRecognizer].
 *
 * Unlike a one-shot recognizer that stops after every pause, when [continuous]
 * is true this session automatically re-arms the recognizer after each finalized
 * utterance (and after transient silence/no-match errors) until [stop] or [cancel]
 * is called — giving Wispr Flow-style continuous live streaming.
 */
class ContinuousSpeechSession(
    private val context: Context,
    private val host: Host,
) {
    interface Host {
        fun onSpeechPreparing()
        fun onSpeechListening(onDevice: Boolean)
        fun onSpeechPartial(text: String)
        fun onSpeechFinal(text: String)
        fun onSpeechAmplitude(rms: Float)
        fun onSpeechFinalizing()
        fun onSpeechError(message: String, fatal: Boolean)
        fun onSpeechEnded()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private var recognizer: SpeechRecognizer? = null
    private var restartRunnable: Runnable? = null
    private var timeoutRunnable: Runnable? = null
    private var unmuteRunnable: Runnable? = null
    private val mutedStreams = mutableSetOf<Int>()

    @Volatile
    var isRunning: Boolean = false
        private set

    private var continuous: Boolean = true
    private var isolationMode: SpeakerIsolationMode = SpeakerIsolationMode.BALANCED
    private var muteAudioFeedback: Boolean = true
    private var stopping: Boolean = false
    private var usingOnDevice: Boolean = false
    private var consecutiveErrors: Int = 0
    private var lastSpeechActivityMs: Long = 0L
    private var utterancePeakRmsDb: Float = Float.NEGATIVE_INFINITY
    private var utteranceNearTicks: Int = 0
    private var utteranceRmsSawAny: Boolean = false

    fun isAvailable(): Boolean = onDeviceAvailable(context) || SpeechRecognizer.isRecognitionAvailable(context)

    fun start(
        continuous: Boolean = true,
        isolationMode: SpeakerIsolationMode = SpeakerIsolationMode.BALANCED,
        muteAudioFeedback: Boolean = true,
    ) {
        if (isRunning) return
        if (!isAvailable()) {
            host.onSpeechError("No speech recognizer available on this device", fatal = true)
            host.onSpeechEnded()
            return
        }
        this.continuous = continuous
        this.isolationMode = isolationMode
        this.muteAudioFeedback = muteAudioFeedback
        this.isRunning = true
        this.stopping = false
        this.consecutiveErrors = 0
        this.lastSpeechActivityMs = SystemClock.elapsedRealtime()
        this.utterancePeakRmsDb = Float.NEGATIVE_INFINITY
        this.utteranceNearTicks = 0
        this.utteranceRmsSawAny = false
        host.onSpeechPreparing()
        beginListeningCycle()
    }

    fun stopAndFinalize() {
        if (!isRunning) return
        if (stopping || recognizer == null) {
            releaseAndEnd()
            return
        }
        stopping = true
        cancelPendingRestart()
        host.onSpeechFinalizing()
        scheduleTimeout(FINALIZE_TIMEOUT_MS) { releaseAndEnd() }
        runCatching { recognizer?.stopListening() }
            .onFailure { releaseAndEnd() }
    }

    fun cancel() {
        if (!isRunning) return
        stopping = true
        cancelPendingRestart()
        cancelTimeout()
        runCatching { recognizer?.cancel() }
        releaseAndEnd()
    }

    private fun beginListeningCycle() {
        if (!isRunning || stopping) return
        cancelPendingRestart()
        destroyRecognizerOnly()

        usingOnDevice = onDeviceAvailable(context)
        val rec = runCatching {
            if (usingOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        }.getOrElse { err ->
            Log.w(TAG, "Failed to create SpeechRecognizer", err)
            host.onSpeechError("Could not start speech recognizer", fatal = true)
            releaseAndEnd()
            return
        }

        recognizer = rec
        rec.setRecognitionListener(listener)

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        }

        scheduleTimeout(PREPARE_TIMEOUT_MS) {
            Log.w(TAG, "SpeechRecognizer timed out waiting for onReadyForSpeech")
            releaseAndEnd()
        }
        muteRecognizerBeepsIfEnabled()
        runCatching { rec.startListening(intent) }
            .onFailure { err ->
                Log.w(TAG, "startListening failed", err)
                host.onSpeechError("Speech recognizer refused to start", fatal = true)
                releaseAndEnd()
            }
    }

    private fun scheduleTimeout(delayMs: Long, action: () -> Unit) {
        cancelTimeout()
        val task = Runnable { action() }
        timeoutRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!isRunning || stopping || !continuous) {
            releaseAndEnd()
            return
        }
        cancelPendingRestart()
        val task = Runnable {
            if (isRunning && !stopping) {
                beginListeningCycle()
            }
        }
        restartRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelPendingRestart() {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    private fun destroyRecognizerOnly() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun releaseAndEnd() {
        cancelPendingRestart()
        cancelTimeout()
        restoreMutedStreams()
        destroyRecognizerOnly()
        if (isRunning) {
            isRunning = false
            host.onSpeechEnded()
        }
    }

    private fun muteRecognizerBeepsIfEnabled() {
        if (!muteAudioFeedback) return
        val am = audioManager ?: return
        if (am.isMusicActive) return
        unmuteRunnable?.let { mainHandler.removeCallbacks(it) }
        unmuteRunnable = null
        val streams = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM)
        for (stream in streams) {
            if (stream in mutedStreams) continue
            runCatching {
                if (!am.isStreamMute(stream)) {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
                    mutedStreams.add(stream)
                }
            }
        }
    }

    private fun scheduleRestoreMutedStreams() {
        if (mutedStreams.isEmpty()) return
        unmuteRunnable?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable { restoreMutedStreams() }
        unmuteRunnable = task
        mainHandler.postDelayed(task, UNMUTE_DELAY_MS)
    }

    private fun restoreMutedStreams() {
        unmuteRunnable?.let { mainHandler.removeCallbacks(it) }
        unmuteRunnable = null
        if (mutedStreams.isEmpty()) return
        val am = audioManager
        if (am != null) {
            for (stream in mutedStreams) {
                runCatching { am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0) }
            }
        }
        mutedStreams.clear()
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            cancelTimeout()
            scheduleRestoreMutedStreams()
            consecutiveErrors = 0
            utterancePeakRmsDb = Float.NEGATIVE_INFINITY
            utteranceNearTicks = 0
            utteranceRmsSawAny = false
            host.onSpeechListening(usingOnDevice)
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            utteranceRmsSawAny = true
            if (rmsdB > utterancePeakRmsDb) {
                utterancePeakRmsDb = rmsdB
            }
            val threshold = nearFieldThresholdDb()
            if (threshold != null && rmsdB >= threshold) {
                utteranceNearTicks++
            }
            host.onSpeechAmplitude(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (stopping || !continuous) {
                host.onSpeechFinalizing()
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!passesNearFieldRmsGate()) return
            firstResult(partialResults)?.let {
                lastSpeechActivityMs = SystemClock.elapsedRealtime()
                host.onSpeechPartial(it)
            }
        }

        override fun onResults(results: Bundle?) {
            consecutiveErrors = 0
            val nearEnough = passesNearFieldRmsGate()
            utterancePeakRmsDb = Float.NEGATIVE_INFINITY
            utteranceNearTicks = 0
            utteranceRmsSawAny = false
            if (nearEnough) {
                lastSpeechActivityMs = SystemClock.elapsedRealtime()
                firstResult(results)?.let { host.onSpeechFinal(it) }
            } else {
                Log.d(TAG, "Dropped far-field utterance below RMS threshold ($isolationMode)")
            }
            if (continuous && !stopping) {
                scheduleRestart(RESTART_AFTER_RESULT_MS)
            } else {
                releaseAndEnd()
            }
        }

        override fun onError(error: Int) {
            if (stopping) {
                releaseAndEnd()
                return
            }
            val isSilenceOrBusy = error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY

            if (continuous && isSilenceOrBusy) {
                val silentForMs = SystemClock.elapsedRealtime() - lastSpeechActivityMs
                if (silentForMs >= AUTO_SLEEP_SILENCE_MS) {
                    host.onSpeechError("Paused after silence — tap mic to resume", fatal = false)
                    releaseAndEnd()
                    return
                }
                consecutiveErrors++
                if (consecutiveErrors <= MAX_SILENT_RETRIES) {
                    scheduleRestart(RESTART_AFTER_SILENCE_MS)
                    return
                }
            }

            val fatal = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                error == SpeechRecognizer.ERROR_CLIENT ||
                error == SpeechRecognizer.ERROR_SERVER
            host.onSpeechError(messageFor(error), fatal = fatal)
            releaseAndEnd()
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun nearFieldThresholdDb(): Float? = when (isolationMode) {
        SpeakerIsolationMode.OFF -> null
        SpeakerIsolationMode.BALANCED -> BALANCED_MIN_PEAK_RMS_DB
        SpeakerIsolationMode.STRICT -> STRICT_MIN_PEAK_RMS_DB
    }

    private fun passesNearFieldRmsGate(): Boolean {
        val threshold = nearFieldThresholdDb() ?: return true
        // If the recognizer never emitted onRmsChanged, fail open so dictation isn't blocked.
        if (!utteranceRmsSawAny) return true
        val minTicks = when (isolationMode) {
            SpeakerIsolationMode.STRICT -> STRICT_MIN_NEAR_TICKS
            SpeakerIsolationMode.BALANCED -> BALANCED_MIN_NEAR_TICKS
            SpeakerIsolationMode.OFF -> 0
        }
        return utterancePeakRmsDb >= threshold && utteranceNearTicks >= minTicks
    }

    private fun firstResult(bundle: Bundle?): String? = bundle
        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        ?.firstOrNull()
        ?.takeIf { it.isNotBlank() }

    private fun messageFor(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network speech error"
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
        else -> "Speech recognizer unavailable"
    }

    companion object {
        private const val TAG = "ContinuousSpeech"
        private const val RESTART_AFTER_RESULT_MS = 60L
        private const val RESTART_AFTER_SILENCE_MS = 200L
        private const val PREPARE_TIMEOUT_MS = 4_000L
        private const val FINALIZE_TIMEOUT_MS = 1_200L
        private const val UNMUTE_DELAY_MS = 300L
        private const val AUTO_SLEEP_SILENCE_MS = 25_000L
        private const val MAX_SILENT_RETRIES = 60
        private const val BALANCED_MIN_PEAK_RMS_DB = 5.0f
        private const val STRICT_MIN_PEAK_RMS_DB = 6.8f
        private const val BALANCED_MIN_NEAR_TICKS = 2
        private const val STRICT_MIN_NEAR_TICKS = 3

        fun onDeviceAvailable(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return false
            return runCatching {
                context.packageManager
                    .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                    .isNotEmpty()
            }.getOrDefault(false)
        }
    }
}
