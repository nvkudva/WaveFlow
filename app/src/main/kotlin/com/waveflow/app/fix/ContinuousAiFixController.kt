package com.waveflow.app.fix

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.vboard.app.llm.refinerClientOrNull
import com.vboard.app.voice.VoiceRuntime
import com.vboard.core.correct.FixResult
import com.vboard.core.correct.FixStatus
import com.vboard.core.correct.SmartFailure
import com.vboard.core.correct.SmartOutput
import com.vboard.core.correct.SmartRefiner
import com.vboard.core.correct.SmartTier
import com.vboard.core.correct.TextFixer
import com.waveflow.app.AiFixUiState
import com.waveflow.app.FlowPreferences
import com.waveflow.app.FlowStateBus
import com.waveflow.app.field.FieldBridge
import com.waveflow.app.field.FieldObserver
import com.waveflow.app.field.FieldSnapshot
import com.waveflow.app.format.SmartFormatter
import com.waveflow.app.power.DevicePowerGuard
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Continuous AI Correction controller (ported & adapted from WaveKey's AiFixController).
 *
 * The AI Fix button is a switch:
 *  - Tap once: turns ON, immediately runs deterministic rules + local Qwen 3 0.6B
 *    on the focused field, and stays armed to automatically polish every new word
 *    or dictated sentence as it lands.
 *  - Tap again: turns OFF and offers one-tap Undo for the last rewrite.
 */
class ContinuousAiFixController(
    private val context: Context,
    private val runtime: VoiceRuntime,
    private val flowPrefs: FlowPreferences? = null,
    private val fixer: TextFixer = TextFixer(),
    private val customRefiner: SmartRefiner? = null,
    private val coalesceMs: Long = AUTO_FIX_COALESCE_MS,
    private val isLivePartialActive: () -> Boolean = { false },
) : FieldObserver {

    private data class UndoSnapshot(
        val original: String,
        val cursor: Int,
        val applied: String,
    )

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught exception in ContinuousAiFixController", throwable)
        running = false
        publishState("AI Fix encountered an error")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)

    private var autoFixEnabled = flowPrefs?.autoAiFixEnabled ?: true
    private var running = false
    private var lastWriteAtMs = 0L
    private var lastFixedText: String? = null
    private var undoSnapshot: UndoSnapshot? = null

    private var fixJob: Job? = null
    private var autoJob: Job? = null
    private var undoExpireJob: Job? = null

    init {
        FieldBridge.addObserver(this)
        publishState(null)
    }

    fun setAutoFixEnabled(enabled: Boolean) {
        if (enabled == autoFixEnabled) return
        if (enabled) {
            startAutoFix()
        } else {
            stopAutoFix()
        }
    }

    fun onAiFixPressed() {
        when {
            autoFixEnabled -> stopAutoFix()
            undoSnapshot != null -> performUndo()
            else -> startAutoFix()
        }
    }

    /** Called by [FlowVoiceCoordinator] when a dictated utterance commits. */
    fun onVoiceUtteranceCommitted() {
        if (!autoFixEnabled) return
        scheduleAutoFix(requireWordBoundary = false)
    }

    override fun onFieldChanged(snapshot: FieldSnapshot) {
        // Switching to a new field cancels any in-flight fix so it can never write into the new field.
        lastFixedText = null
        clearUndo()
        autoJob?.cancel()
        autoJob = null
        if (running) {
            fixJob?.cancel()
            fixJob = null
            running = false
        }
        publishState(null)
    }

    override fun onUserEdited(snapshot: FieldSnapshot) {
        if (SystemClock.elapsedRealtime() - lastWriteAtMs < SELF_WRITE_GUARD_MS) return
        // User is editing manually on the keyboard: cancel any pending/in-flight auto-fix
        // so WaveFlow never overwrites manual typing or keeps fixing after the mic stops.
        autoJob?.cancel()
        autoJob = null
        if (running) {
            fixJob?.cancel()
            fixJob = null
            running = false
            publishState(null)
        }
        if (undoSnapshot != null) {
            clearUndo()
            publishState(null)
        }
    }

    /** Called when dictation stops so no stale deferred auto-fix fires later. */
    fun onMicStopped() {
        autoJob?.cancel()
        autoJob = null
    }

    fun destroy() {
        FieldBridge.removeObserver(this)
        fixJob?.cancel()
        autoJob?.cancel()
        undoExpireJob?.cancel()
        scope.cancel()
    }

    // --------------------------------------------------------------- internal

    private fun startAutoFix() {
        autoFixEnabled = true
        clearUndo()
        publishState("AI Fix on — auto-correcting")
        runFixPass()
    }

    private fun stopAutoFix() {
        autoFixEnabled = false
        autoJob?.cancel()
        fixJob?.cancel()
        running = false
        if (undoSnapshot != null) {
            armUndoExpiry()
            publishState("AI Fix off — tap again to undo")
        } else {
            publishState("AI Fix off")
        }
    }

    private fun scheduleAutoFix(requireWordBoundary: Boolean) {
        if (!autoFixEnabled || running) return
        autoJob?.cancel()
        autoJob = scope.launch {
            delay(coalesceMs)
            if (!autoFixEnabled || running || isLivePartialActive()) return@launch
            val snap = FieldBridge.activeTarget()?.read() ?: return@launch
            if (snap.text.isBlank()) {
                lastFixedText = null
                return@launch
            }
            if (snap.text == lastFixedText) return@launch
            if (requireWordBoundary && !endsAWord(snap.text)) return@launch
            runFixPass()
        }
    }

    private fun runFixPass() {
        if (running) return
        val target = FieldBridge.activeTarget() ?: run {
            publishState("Focus a text field to AI fix")
            return
        }
        val initial = target.read() ?: return
        if (initial.text.isBlank()) {
            publishState("AI Fix armed — waiting for text")
            return
        }

        running = true
        publishState("Polishing text…")

        // Preserve trailing spaces / newlines (e.g. when the user just pressed Enter
        // to start a new line) so auto-fix never deletes their newline or snaps the cursor back.
        val trailingWhitespace = initial.text.takeLastWhile { it.isWhitespace() }
        val coreInput = initial.text.dropLast(trailingWhitespace.length)
        if (coreInput.isBlank()) {
            running = false
            publishState(null)
            return
        }

        fixJob?.cancel()
        fixJob = scope.launch {
            val result: FixResult = try {
                val smartRefiner = buildSmartRefiner()
                withContext(Dispatchers.Default) {
                    fixer.fix(coreInput, initial.fieldKind, smartRefiner)
                }
            } finally {
                running = false
            }

            if (result.status == FixStatus.APPLIED || result.status == FixStatus.UNCHANGED) {
                val baseCorrected = if (result.status == FixStatus.APPLIED) result.correctedText() else coreInput
                val formattedCore = if (flowPrefs != null) {
                    SmartFormatter.format(
                        text = baseCorrected,
                        packageName = initial.packageName,
                        options = flowPrefs.formatOptions(),
                    )
                } else {
                    baseCorrected
                }
                val formatted = formattedCore + trailingWhitespace

                if (formatted != initial.text) {
                    if (isLivePartialActive()) return@launch
                    val current = target.read()
                    // Only write back if the user did not edit or switch fields while we were refining.
                    if (current != null &&
                        current.packageName == initial.packageName &&
                        current.text == initial.text
                    ) {
                        val preservedCursor = mapCursor(
                            oldText = initial.text,
                            newText = formatted,
                            oldCursor = current.selectionEnd,
                        )
                        lastWriteAtMs = SystemClock.elapsedRealtime()
                        val wrote = target.write(formatted, preservedCursor)
                        if (wrote) {
                            lastFixedText = formatted
                            undoSnapshot = UndoSnapshot(
                                original = initial.text,
                                cursor = current.selectionEnd,
                                applied = formatted,
                            )
                            val tierNote = when (result.smart) {
                                SmartTier.APPLIED, SmartTier.PARTIAL -> "Fixed & formatted with local AI"
                                else -> "Fixed & formatted"
                            }
                            publishState(tierNote)
                        }
                    }
                } else {
                    lastFixedText = initial.text
                    publishState(if (autoFixEnabled) "AI Fix on — looks clean" else null)
                }
            } else {
                publishState("AI Fix skipped for this field")
            }
        }
    }

    private fun performUndo() {
        val snap = undoSnapshot ?: return
        val target = FieldBridge.activeTarget()
        val current = target?.read()
        clearUndo()
        if (target != null && current != null && current.text == snap.applied) {
            lastWriteAtMs = SystemClock.elapsedRealtime()
            target.write(snap.original, snap.cursor)
            lastFixedText = null
            publishState("Undid AI Fix")
        } else {
            publishState(null)
        }
    }

    private fun buildSmartRefiner(): SmartRefiner? {
        if (customRefiner != null) return customRefiner
        if (runtime.refinerModelPath() == null) return null
        if (DevicePowerGuard.shouldSkipLocalLlm(context)) return null
        val client = refinerClientOrNull(context, runtime) ?: return null
        return SmartRefiner { chunk ->
            withContext(Dispatchers.IO) {
                runCatching { client.correct(chunk) }
                    .getOrElse { SmartOutput.failed(SmartFailure.ERROR) }
            }
        }
    }

    private fun armUndoExpiry() {
        undoExpireJob?.cancel()
        undoExpireJob = scope.launch {
            delay(UNDO_WINDOW_MS)
            clearUndo()
            publishState(null)
        }
    }

    private fun clearUndo() {
        undoExpireJob?.cancel()
        undoExpireJob = null
        undoSnapshot = null
    }

    private fun endsAWord(text: String): Boolean {
        val last = text.lastOrNull() ?: return false
        return last.isWhitespace() || last in WORD_ENDERS
    }

    private fun publishState(banner: String?) {
        val uiState = when {
            running -> AiFixUiState.RUNNING
            autoFixEnabled -> AiFixUiState.ARMED
            undoSnapshot != null -> AiFixUiState.UNDO_READY
            else -> AiFixUiState.OFF
        }
        FieldBridge.isProcessingActive = running ||
            FlowStateBus.state.value.micState != com.waveflow.app.MicUiState.IDLE
        FlowStateBus.update {
            it.copy(
                aiFixState = uiState,
                statusBanner = banner ?: it.statusBanner,
            )
        }
    }

    companion object {
        private const val TAG = "ContinuousAiFix"
        private const val SELF_WRITE_GUARD_MS = 450L
        private const val AUTO_FIX_COALESCE_MS = 600L
        private const val UNDO_WINDOW_MS = 10_000L
        private val WORD_ENDERS = setOf('.', ',', '!', '?', ';', ':', '\n')

        /**
         * Preserves the user's cursor offset across a text rewrite so moving the cursor
         * earlier in the field never jumps back to the end after auto-fix or refinement.
         */
        fun mapCursor(oldText: String, newText: String, oldCursor: Int): Int {
            val safeCursor = oldCursor.coerceIn(0, oldText.length)
            if (safeCursor >= oldText.length) return newText.length
            var prefix = 0
            val minLen = minOf(oldText.length, newText.length)
            while (prefix < minLen && oldText[prefix].equals(newText[prefix], ignoreCase = true)) {
                prefix++
            }
            var suffix = 0
            val maxSuffix = minLen - prefix
            while (suffix < maxSuffix &&
                oldText[oldText.length - 1 - suffix].equals(newText[newText.length - 1 - suffix], ignoreCase = true)
            ) {
                suffix++
            }
            return when {
                safeCursor <= prefix -> safeCursor
                safeCursor >= oldText.length - suffix -> {
                    val distFromEnd = oldText.length - safeCursor
                    (newText.length - distFromEnd).coerceIn(0, newText.length)
                }
                else -> {
                    val delta = newText.length - oldText.length
                    (safeCursor + delta).coerceIn(prefix, (newText.length - suffix).coerceAtLeast(prefix))
                }
            }
        }
    }
}
