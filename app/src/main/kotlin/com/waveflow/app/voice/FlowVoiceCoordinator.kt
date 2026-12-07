package com.waveflow.app.voice

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.vboard.app.llm.refinerClientOrNull
import com.vboard.app.voice.VoiceErrorAction
import com.vboard.app.voice.VoiceRuntime
import com.vboard.app.voice.VoiceSessionController
import com.vboard.core.model.ModelCatalog
import com.vboard.core.model.ModelReadiness
import com.vboard.core.text.CleanupRequest
import com.vboard.core.text.FieldKind
import com.waveflow.app.FlowPreferences
import com.waveflow.app.FlowStateBus
import com.waveflow.app.MicUiState
import com.waveflow.app.SpeechBackend
import com.waveflow.app.field.FieldBridge
import com.waveflow.app.field.FieldObserver
import com.waveflow.app.field.FieldSnapshot
import com.waveflow.app.field.FieldUiAction
import com.waveflow.app.field.LiveStreamBuffer
import com.waveflow.app.format.ParsedVoiceCommand
import com.waveflow.app.format.SmartFormatter
import com.waveflow.app.format.VoiceEditCommand
import com.waveflow.app.format.VoiceEditEngine
import com.waveflow.app.power.DevicePowerGuard
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Coordinates continuous voice dictation across both:
 *  1. System / Google Voice ([ContinuousSpeechSession]) — live word-by-word streaming
 *  2. Local Parakeet TDT 0.6B ([VoiceSessionController]) — 100% offline ASR
 *
 * Streams live partials and commits straight into [FieldBridge.activeTarget] via
 * [LiveStreamBuffer], applies [TranscriptCleaner] + optional local Qwen 3
 * LLM refinement, and notifies [onUtteranceCommitted] so continuous AI Fix can run.
 */
class FlowVoiceCoordinator(
    private val context: Context,
    private val runtime: VoiceRuntime,
    private val flowPrefs: FlowPreferences,
    private val onUtteranceCommitted: () -> Unit,
) : VoiceSessionController.Host, ContinuousSpeechSession.Host, FieldObserver {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught exception in FlowVoiceCoordinator", throwable)
        publishError("Voice engine error")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private val localSession = VoiceSessionController(context, runtime, this)
    private val speechSession = ContinuousSpeechSession(context, this)
    private val streamBuffer = LiveStreamBuffer()

    private var usingLocalParakeet = false
    private var utteranceCounter = 0
    private var refineJob: Job? = null
    private var simulatedAnchored = false
    private val undoStack = ArrayDeque<Pair<String, Int>>()

    init {
        FieldBridge.addObserver(this)
    }

    @Volatile
    var isActive: Boolean = false
        private set

    fun hasActivePartial(): Boolean = streamBuffer.hasActivePartial()

    override fun onFieldChanged(snapshot: FieldSnapshot) {
        if (!isActive) {
            if (FlowStateBus.state.value.micState != MicUiState.IDLE) {
                finishUi(clearError = true)
            }
            return
        }
        refineJob?.cancel()
        streamBuffer.anchor(snapshot.text, snapshot.selectionStart, snapshot.selectionEnd)
    }

    override fun onUserEdited(snapshot: FieldSnapshot) {
        if (!isActive) return
        // User typed or deleted while mic is active: immediately re-anchor to the live
        // field so deleted words never come back and the next spoken words land at cursor.
        refineJob?.cancel()
        streamBuffer.anchor(snapshot.text, snapshot.selectionStart, snapshot.selectionEnd)
    }

    override fun onSelectionChanged(snapshot: FieldSnapshot) {
        if (!isActive) return
        // User moved the cursor while mic is active: re-anchor so next speech lands there.
        streamBuffer.anchor(snapshot.text, snapshot.selectionStart, snapshot.selectionEnd)
    }

    fun toggleListening() {
        if (isActive) {
            stopListening()
        } else {
            startListening()
        }
    }

    fun startListening() {
        if (isActive) return
        if (!hasMicPermission()) {
            publishError("Grant microphone permission in WaveFlow")
            return
        }

        val target = FieldBridge.activeTarget()
        val snapshot = target?.read()
        if (snapshot != null && !snapshot.fieldKind.allowsVoice) {
            publishError("Dictation disabled in password fields")
            return
        }

        if (snapshot != null) {
            streamBuffer.anchor(snapshot.text, snapshot.selectionStart, snapshot.selectionEnd)
        } else {
            streamBuffer.anchor("", 0, 0)
        }
        utteranceCounter = 0

        val useParakeet = shouldUseLocalParakeet()
        usingLocalParakeet = useParakeet
        isActive = true

        if (useParakeet) {
            localSession.isolationMode = flowPrefs.speakerIsolationMode
            localSession.voiceprintLockEnabled = flowPrefs.voiceprintLockEnabled
            val settings = runtime.settings.snapshot().copy(
                llmRefineEnabled = flowPrefs.llmRefineEnabled,
                removeFillers = flowPrefs.removeFillers,
                resolveSelfCorrections = flowPrefs.resolveSelfCorrections,
                autoPunctuate = flowPrefs.autoPunctuate,
            )
            FlowStateBus.update {
                it.copy(
                    micState = MicUiState.PREPARING,
                    activeBackendLabel = "Local Parakeet",
                    statusBanner = "Loading local voice model…",
                )
            }
            localSession.startSession(snapshot?.fieldKind ?: FieldKind.TEXT, settings)
        } else {
            FlowStateBus.update {
                it.copy(
                    micState = MicUiState.PREPARING,
                    activeBackendLabel = "System Voice",
                    statusBanner = "Starting mic…",
                )
            }
            speechSession.start(
                continuous = flowPrefs.continuousListening,
                isolationMode = flowPrefs.speakerIsolationMode,
                muteAudioFeedback = flowPrefs.muteAudioFeedback,
            )
        }
    }

    fun stopListening() {
        if (!isActive) {
            if (FlowStateBus.state.value.micState != MicUiState.IDLE) {
                finishUi(clearError = true)
            }
            return
        }
        val currentState = FlowStateBus.state.value.micState
        if (currentState == MicUiState.PREPARING || currentState == MicUiState.FINALIZING) {
            cancelListening()
            return
        }
        if (usingLocalParakeet) {
            localSession.stopAndFinalize()
        } else {
            speechSession.stopAndFinalize()
        }
    }

    fun cancelListening() {
        refineJob?.cancel()
        if (!isActive) return
        if (usingLocalParakeet) {
            localSession.cancelSession()
        } else {
            speechSession.cancel()
        }
        finishUi()
    }

    fun destroy() {
        FieldBridge.removeObserver(this)
        refineJob?.cancel()
        localSession.destroy()
        speechSession.cancel()
        scope.cancel()
    }

    /**
     * Allows tests or the in-app Playground to simulate a live streaming sequence
     * without requiring a physical microphone on the emulator.
     */
    fun injectSimulatedPartial(partial: String) {
        if (!simulatedAnchored) {
            val snap = FieldBridge.activeTarget()?.read()
            if (snap != null) {
                streamBuffer.anchor(snap.text, snap.selectionStart, snap.selectionEnd)
            } else {
                streamBuffer.anchor("", 0, 0)
            }
            simulatedAnchored = true
        }
        FlowStateBus.update {
            it.copy(
                micState = MicUiState.LISTENING,
                amplitude = 0.72f,
                statusBanner = "Streaming live…",
            )
        }
        applyPartial(partial)
    }

    fun injectSimulatedFinal(rawTranscript: String) {
        if (!simulatedAnchored) {
            val snap = FieldBridge.activeTarget()?.read()
            if (snap != null) {
                streamBuffer.anchor(snap.text, snap.selectionStart, snap.selectionEnd)
            } else {
                streamBuffer.anchor("", 0, 0)
            }
        }
        simulatedAnchored = false
        handleSpeechFinal(rawTranscript)
        FlowStateBus.update {
            it.copy(
                micState = MicUiState.IDLE,
                amplitude = 0f,
                statusBanner = "Streamed & cleaned",
            )
        }
    }

    // --------------------------------------------------- ContinuousSpeechSession.Host

    override fun onSpeechPreparing() {
        FlowStateBus.update {
            it.copy(micState = MicUiState.PREPARING, statusBanner = "Starting mic…")
        }
    }

    override fun onSpeechListening(onDevice: Boolean) {
        val label = if (onDevice) "On-device Voice" else "Google Voice"
        FlowStateBus.update {
            it.copy(
                micState = MicUiState.LISTENING,
                activeBackendLabel = label,
                statusBanner = "Listening continuously…",
            )
        }
    }

    override fun onSpeechPartial(text: String) {
        applyPartial(text)
    }

    override fun onSpeechFinal(text: String) {
        handleSpeechFinal(text)
    }

    override fun onSpeechAmplitude(rms: Float) {
        FlowStateBus.update { it.copy(amplitude = rms) }
    }

    override fun onSpeechFinalizing() {
        FlowStateBus.update {
            it.copy(micState = MicUiState.FINALIZING, statusBanner = "Finishing…")
        }
    }

    override fun onSpeechError(message: String, fatal: Boolean) {
        publishError(message)
    }

    override fun onSpeechEnded() {
        finishUi()
    }

    // --------------------------------------------------- VoiceSessionController.Host

    override fun precedingText(): String = streamBuffer.precedingText()

    override fun fieldKind(): FieldKind =
        FieldBridge.activeTarget()?.read()?.fieldKind ?: FieldKind.TEXT

    override fun updatePartial(text: String) {
        applyPartial(text)
    }

    override fun commitUtterance(index: Int, text: String) {
        if (flowPrefs.voiceEditCommandsEnabled) {
            val parsedCmd = VoiceEditEngine.detectCommand(text)
            if (parsedCmd != null) {
                if (streamBuffer.hasActivePartial()) {
                    val reverted = streamBuffer.clearPartial()
                    FieldBridge.activeTarget()?.write(reverted.text, reverted.cursor, commitAsUserEdit = false)
                }
                applyVoiceEditCommand(parsedCmd)
                return
            }
        }
        syncFromLiveFieldIfIdle()
        val formatted = formatForActiveApp(text)
        val snap = streamBuffer.commitUtterance(index, formatted)
        writeOrCopy(snap.text, snap.cursor, formatted)
        flowPrefs.lastTranscript = formatted.trim()
        FlowStateBus.recordTranscript(formatted)
        onUtteranceCommitted()
    }

    override fun replaceUtterance(index: Int, newText: String) {
        val target = FieldBridge.activeTarget() ?: return
        val currentSnap = target.read() ?: return
        val formatted = formatForActiveApp(newText)
        val replaced = streamBuffer.replaceUtterance(index, formatted, currentSnap.text) ?: return
        val preservedCursor = com.waveflow.app.fix.ContinuousAiFixController.mapCursor(
            oldText = currentSnap.text,
            newText = replaced.text,
            oldCursor = currentSnap.selectionEnd,
        )
        target.write(replaced.text, preservedCursor)
    }

    override fun deleteLastUtterance() {
        val target = FieldBridge.activeTarget() ?: return
        val currentText = target.read()?.text ?: return
        val updated = streamBuffer.deleteLastUtterance(currentText) ?: return
        target.write(updated.text, updated.cursor)
    }

    override fun onSessionEnded() {
        finishUi()
    }

    override fun showError(message: String, action: VoiceErrorAction) {
        publishError(message)
    }

    override fun showPreparing() {
        FlowStateBus.update {
            it.copy(micState = MicUiState.PREPARING, statusBanner = "Loading local voice…")
        }
    }

    override fun showListening() {
        FlowStateBus.update {
            it.copy(micState = MicUiState.LISTENING, statusBanner = "Listening locally…")
        }
    }

    override fun showFinalizing() {
        FlowStateBus.update {
            it.copy(micState = MicUiState.FINALIZING, statusBanner = "Transcribing…")
        }
    }

    override fun showRefining() {
        FlowStateBus.update {
            it.copy(micState = MicUiState.REFINING, statusBanner = "Refining with local AI…")
        }
    }

    override fun onAmplitude(rms: Float) {
        FlowStateBus.update { it.copy(amplitude = rms) }
    }

    // --------------------------------------------------------------- internal

    private fun syncFromLiveFieldIfIdle() {
        // Between utterances (no active partial), always re-read the live field & cursor
        // as the single source of truth so manual edits/deletes or cursor moves are respected.
        if (streamBuffer.hasActivePartial()) return
        val live = FieldBridge.activeTarget()?.read() ?: return
        streamBuffer.anchor(live.text, live.selectionStart, live.selectionEnd)
    }

    private fun applyPartial(partial: String) {
        syncFromLiveFieldIfIdle()
        // Suppress streaming into the field while the user is speaking a "Flow, ..." command.
        if (flowPrefs.voiceEditCommandsEnabled && VoiceEditEngine.looksLikeCommandPrefix(partial)) {
            if (streamBuffer.hasActivePartial()) {
                val reverted = streamBuffer.clearPartial()
                FieldBridge.activeTarget()?.write(reverted.text, reverted.cursor, commitAsUserEdit = false)
            }
            FlowStateBus.update { it.copy(statusBanner = "Command: ${partial.trim()}") }
            return
        }
        val snap = streamBuffer.updatePartial(partial)
        val target = FieldBridge.activeTarget()
        if (target != null) {
            target.write(snap.text, snap.cursor, commitAsUserEdit = false)
        }
    }

    private fun handleSpeechFinal(rawText: String) {
        // Wake-word gated ("Flow, ...") action & formatting commands.
        if (flowPrefs.voiceEditCommandsEnabled) {
            val parsedCmd = VoiceEditEngine.detectCommand(rawText)
            if (parsedCmd != null) {
                // Remove any partial that may have streamed before the wake word was recognized.
                if (streamBuffer.hasActivePartial()) {
                    val reverted = streamBuffer.clearPartial()
                    FieldBridge.activeTarget()?.write(reverted.text, reverted.cursor, commitAsUserEdit = false)
                }
                if (applyVoiceEditCommand(parsedCmd)) {
                    return
                }
            }
        }
        syncFromLiveFieldIfIdle()

        val settings = runtime.settings.snapshot().copy(
            removeFillers = flowPrefs.removeFillers,
            resolveSelfCorrections = flowPrefs.resolveSelfCorrections,
            autoPunctuate = flowPrefs.autoPunctuate,
        )
        val cleaned = runtime.cleaner.clean(
            CleanupRequest(
                transcript = rawText,
                precedingText = streamBuffer.precedingText(),
                fieldKind = fieldKind(),
                options = settings.cleanupOptions(),
                ensureTerminalPunctuation = true,
            ),
        )
        val cleanedText = cleaned.text.ifBlank { rawText.trim() }
        if (cleanedText.isBlank()) return
        val finalText = formatForActiveApp(cleanedText)

        val index = utteranceCounter++
        val snap = streamBuffer.commitUtterance(index, finalText)
        writeOrCopy(snap.text, snap.cursor, finalText)
        flowPrefs.lastTranscript = finalText.trim()
        FlowStateBus.recordTranscript(finalText)
        onUtteranceCommitted()

        // Optional local Qwen 3 LLM refinement pass (skipped under Battery Saver / thermal throttle).
        if (flowPrefs.llmRefineEnabled &&
            runtime.refinerModelPath() != null &&
            !DevicePowerGuard.shouldSkipLocalLlm(context)
        ) {
            refineJob?.cancel()
            refineJob = scope.launch {
                val refiner = refinerClientOrNull(context, runtime) ?: return@launch
                val refined = refiner.refine(finalText)
                if (!refined.isNullOrBlank() && refined != finalText) {
                    replaceUtterance(index, refined)
                }
            }
        }
    }

    private fun applyVoiceEditCommand(parsed: ParsedVoiceCommand): Boolean {
        val target = FieldBridge.activeTarget()
        when (parsed.command) {
            VoiceEditCommand.STOP_LISTENING -> {
                FlowStateBus.update { it.copy(statusBanner = "Stopped listening") }
                stopListening()
                return true
            }
            VoiceEditCommand.SEND -> {
                val sent = target?.performAction(FieldUiAction.SEND) == true
                FlowStateBus.update {
                    it.copy(statusBanner = if (sent) "Sent" else "No Send button found")
                }
                return true
            }
            VoiceEditCommand.SEARCH -> {
                val searched = target?.performAction(FieldUiAction.SEARCH) == true
                FlowStateBus.update {
                    it.copy(statusBanner = if (searched) "Searching…" else "No Search action found")
                }
                return true
            }
            VoiceEditCommand.UNDO -> {
                if (target == null || undoStack.isEmpty()) return false
                val (prevText, prevCursor) = undoStack.removeLast()
                target.write(prevText, prevCursor)
                streamBuffer.anchor(prevText, prevCursor, prevCursor)
                FlowStateBus.update { it.copy(statusBanner = "Undid last edit") }
                return true
            }
            VoiceEditCommand.SCRATCH_THAT -> {
                if (target == null) return false
                val before = target.read() ?: return false
                pushUndo(before.text, before.selectionStart)
                deleteLastUtterance()
                FlowStateBus.update { it.copy(statusBanner = "Removed last utterance") }
                return true
            }
            else -> Unit
        }

        if (target == null) return false
        val current = target.read() ?: return false
        val editResult = VoiceEditEngine.applyEdit(
            parsed = parsed,
            text = current.text,
            selectionStart = current.selectionStart,
            selectionEnd = current.selectionEnd,
            packageName = current.packageName,
        ) ?: return false

        pushUndo(current.text, current.selectionStart)
        target.write(editResult.text, editResult.cursor)
        streamBuffer.anchor(editResult.text, editResult.cursor, editResult.cursor)
        FlowStateBus.update { it.copy(statusBanner = editResult.statusBanner) }
        return true
    }

    private fun pushUndo(text: String, cursor: Int) {
        if (undoStack.size >= MAX_UNDO_DEPTH) {
            undoStack.removeFirst()
        }
        undoStack.addLast(text to cursor)
    }

    private fun formatForActiveApp(text: String): String {
        val pkg = FieldBridge.activeTarget()?.read()?.packageName.orEmpty()
        return SmartFormatter.format(text, packageName = pkg, options = flowPrefs.formatOptions())
    }

    private fun writeOrCopy(fullText: String, cursor: Int, latestChunk: String) {
        val target = FieldBridge.activeTarget()
        val wrote = target?.write(fullText, cursor) == true
        if (!wrote && latestChunk.isNotBlank()) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("WaveFlow Dictation", latestChunk))
            FlowStateBus.update {
                it.copy(statusBanner = "Copied to clipboard (focus a field for live typing)")
            }
        }
    }

    private fun shouldUseLocalParakeet(): Boolean {
        val installedIds = ModelCatalog.packs
            .filter { runtime.packInstaller.stateOf(it) is com.vboard.core.model.PackState.Installed }
            .map { it.id }
            .toSet()
        val parakeetReady = ModelReadiness.canDictate(installedIds, ModelCatalog.packs)
        return when (flowPrefs.speechBackend) {
            SpeechBackend.LOCAL_PARAKEET -> parakeetReady
            SpeechBackend.GOOGLE_VOICE -> false
            SpeechBackend.AUTO -> parakeetReady
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun publishError(message: String) {
        isActive = false
        FlowStateBus.update {
            it.copy(
                micState = MicUiState.ERROR,
                amplitude = 0f,
                statusBanner = message,
            )
        }
    }

    private fun finishUi(clearError: Boolean = false) {
        isActive = false
        FlowStateBus.update { current ->
            val keepError = !clearError && current.micState == MicUiState.ERROR
            current.copy(
                micState = if (keepError) MicUiState.ERROR else MicUiState.IDLE,
                amplitude = 0f,
                statusBanner = if (keepError) current.statusBanner else null,
            )
        }
    }

    companion object {
        private const val TAG = "FlowVoiceCoordinator"
        private const val MAX_UNDO_DEPTH = 10
    }
}
