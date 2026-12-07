package com.waveflow.app.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.vboard.app.models.ModelDownloadService
import com.vboard.app.voice.VoiceEngines
import com.vboard.core.model.ModelCatalog
import com.vboard.core.model.PackState
import com.vboard.core.model.PrivateMode
import com.waveflow.app.AiFixUiState
import com.waveflow.app.FlowStateBus
import com.waveflow.app.MicUiState
import com.waveflow.app.WaveFlowApp
import com.waveflow.app.field.FieldBridge
import com.waveflow.app.field.FieldObserver
import com.waveflow.app.field.FieldSnapshot
import com.waveflow.app.field.ScreenBounds
import com.waveflow.app.fix.ContinuousAiFixController
import com.waveflow.app.voice.FlowVoiceCoordinator
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service that hosts the Wispr Flow-style floating pill overlay
 * and wires it to [FlowVoiceCoordinator] and [ContinuousAiFixController].
 */
class FloatingPillService : Service() {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught exception in FloatingPillService", throwable)
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)

    private lateinit var windowManager: WindowManager
    private lateinit var app: WaveFlowApp
    private lateinit var voiceCoordinator: FlowVoiceCoordinator
    private lateinit var aiFixController: ContinuousAiFixController

    private var pillView: FloatingPillView? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null
    private var focusLostStopJob: kotlinx.coroutines.Job? = null
    private var autoListenStartJob: kotlinx.coroutines.Job? = null
    private var hasEditableFocus: Boolean = FieldBridge.isEditableFocused
    private var isProtectedWindowActive: Boolean = FieldBridge.isProtectedWindowActive
    private var focusedFieldBounds: ScreenBounds? = FieldBridge.focusedFieldBounds
    private var imeTopPx: Int = FieldBridge.imeTopPx
    private var isTemporarilySuppressed: Boolean = false
    private var isPillManuallyHidden: Boolean = false
    private var isQuitting: Boolean = false
    private var activeDownloadSummary: String? = null
    private var lastNotifiedListening: Boolean? = null
    private var lastNotifiedAutoListen: Boolean? = null
    private var lastNotifiedPillHidden: Boolean? = null
    private var lastNotifiedTranscript: String? = null
    private var lastNotifiedDownloadSummary: String? = null

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                voiceCoordinator.cancelListening()
                VoiceEngines.releaseAll()
                Log.i(TAG, "Screen off: stopped mic and released local voice engines")
            }
        }
    }

    private val focusObserver = object : FieldObserver {
        override fun onFieldChanged(snapshot: FieldSnapshot) {
            if (!isPillManuallyHidden && hasEditableFocus && app.flowPrefs.autoListenOnFocus && snapshot.fieldKind.allowsVoice) {
                scheduleAutoListenStart()
            }
        }

        override fun onUserEdited(snapshot: FieldSnapshot) = Unit
        override fun onEditableFocusChanged(hasEditableFocus: Boolean) {
            this@FloatingPillService.hasEditableFocus = hasEditableFocus
            if (hasEditableFocus) {
                isTemporarilySuppressed = false
                focusLostStopJob?.cancel()
                focusLostStopJob = null
                if (!voiceCoordinator.isActive && FlowStateBus.state.value.micState != MicUiState.IDLE) {
                    FlowStateBus.update { it.copy(micState = MicUiState.IDLE, amplitude = 0f) }
                }
                if (!isPillManuallyHidden && !isProtectedWindowActive && app.flowPrefs.autoListenOnFocus) {
                    scheduleAutoListenStart()
                }
            } else {
                autoListenStartJob?.cancel()
                autoListenStartJob = null
                if (voiceCoordinator.isActive) {
                    focusLostStopJob?.cancel()
                    focusLostStopJob = serviceScope.launch {
                        kotlinx.coroutines.delay(FOCUS_LOST_STOP_DELAY_MS)
                        if (!this@FloatingPillService.hasEditableFocus && voiceCoordinator.isActive) {
                            voiceCoordinator.cancelListening()
                        }
                    }
                }
            }
            updatePillVisibility()
        }

        override fun onProtectedWindowChanged(isProtected: Boolean) {
            isProtectedWindowActive = isProtected
            if (isProtected) {
                autoListenStartJob?.cancel()
                autoListenStartJob = null
            }
            updatePillVisibility()
        }

        override fun onFieldLayoutChanged(bounds: ScreenBounds?, imeTopPx: Int) {
            focusedFieldBounds = bounds
            this@FloatingPillService.imeTopPx = imeTopPx
            if (pillView != null) {
                repositionPillForCurrentDisplay()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = application as WaveFlowApp
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        aiFixController = ContinuousAiFixController(
            context = this,
            runtime = app.voiceRuntime,
            flowPrefs = app.flowPrefs,
            isLivePartialActive = { ::voiceCoordinator.isInitialized && voiceCoordinator.hasActivePartial() },
        )
        voiceCoordinator = FlowVoiceCoordinator(
            context = this,
            runtime = app.voiceRuntime,
            flowPrefs = app.flowPrefs,
            onUtteranceCommitted = { aiFixController.onVoiceUtteranceCommitted() },
        )

        FieldBridge.addObserver(focusObserver)
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))

        ensureNotificationChannel()
        ModelDownloadService.isHostForegroundServiceActive = true
        startForegroundSafe(listening = false)
        FlowStateBus.update {
            it.copy(
                isPillServiceRunning = true,
                autoListenEnabled = app.flowPrefs.autoListenOnFocus,
            )
        }

        updatePillVisibility()

        serviceScope.launch {
            ModelDownloadService.states.collectLatest { packStates ->
                if (isQuitting) return@collectLatest
                val summary = formatDownloadSummary(packStates)
                if (summary != activeDownloadSummary) {
                    activeDownloadSummary = summary
                    lastNotifiedDownloadSummary = summary
                    val isListening = FlowStateBus.state.value.micState == MicUiState.LISTENING
                    updateNotification(isListening)
                }
            }
        }

        serviceScope.launch {
            FlowStateBus.state.collectLatest { snapshot ->
                if (isQuitting) return@collectLatest
                val isListening = snapshot.micState == MicUiState.LISTENING
                FieldBridge.isProcessingActive = isListening ||
                    snapshot.micState == MicUiState.PREPARING ||
                    snapshot.aiFixState == AiFixUiState.RUNNING
                if (snapshot.micState == MicUiState.IDLE && lastNotifiedListening == true) {
                    aiFixController.onMicStopped()
                }
                pillView?.render(snapshot)
                updatePillVisibility()
                val latestTranscript = snapshot.recentTranscripts.firstOrNull() ?: app.flowPrefs.lastTranscript
                if (lastNotifiedListening != isListening ||
                    lastNotifiedAutoListen != snapshot.autoListenEnabled ||
                    lastNotifiedPillHidden != isPillManuallyHidden ||
                    lastNotifiedTranscript != latestTranscript ||
                    lastNotifiedDownloadSummary != activeDownloadSummary
                ) {
                    lastNotifiedListening = isListening
                    lastNotifiedAutoListen = snapshot.autoListenEnabled
                    lastNotifiedPillHidden = isPillManuallyHidden
                    lastNotifiedTranscript = latestTranscript
                    lastNotifiedDownloadSummary = activeDownloadSummary
                    updateNotification(isListening)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                app.flowPrefs.pillUserStopped = true
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_QUIT_APP -> {
                isQuitting = true
                app.flowPrefs.pillUserStopped = true
                autoListenStartJob?.cancel()
                focusLostStopJob?.cancel()
                voiceCoordinator.cancelListening()
                stopForeground(STOP_FOREGROUND_REMOVE)
                (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                    ?.cancel(PillNotificationBuilder.NOTIFICATION_ID)
                FlowStateBus.requestQuit()
                Toast.makeText(this, "WaveFlow stopped", Toast.LENGTH_SHORT).show()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_PILL_VISIBILITY -> {
                togglePillManualVisibility()
            }

            ACTION_COPY_LAST -> {
                copyLastTranscriptToClipboard()
            }

            ACTION_TOGGLE_MIC -> {
                app.flowPrefs.pillUserStopped = false
                isTemporarilySuppressed = false
                triggerHaptic(strong = true)
                startForegroundSafe(listening = !voiceCoordinator.isActive)
                voiceCoordinator.toggleListening()
            }

            ACTION_TOGGLE_AUTO_LISTEN -> {
                toggleAutoListen()
            }

            ACTION_SYNC_SETTINGS -> {
                aiFixController.setAutoFixEnabled(app.flowPrefs.autoAiFixEnabled)
                FlowStateBus.update { it.copy(autoListenEnabled = app.flowPrefs.autoListenOnFocus) }
                updatePillVisibility()
            }

            ACTION_REFRESH_VISIBILITY -> {
                updatePillVisibility()
            }

            ACTION_SUPPRESS_FOR_SETTINGS -> {
                isTemporarilySuppressed = true
                autoListenStartJob?.cancel()
                autoListenStartJob = null
                updatePillVisibility()
            }

            ACTION_CLEAR_SETTINGS_SUPPRESSION -> {
                isTemporarilySuppressed = false
                updatePillVisibility()
            }

            ACTION_SIMULATE_PARTIAL -> {
                if (com.waveflow.app.BuildConfig.DEBUG) {
                    val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                    if (text.isNotEmpty()) voiceCoordinator.injectSimulatedPartial(text)
                }
            }

            ACTION_SIMULATE_FINAL -> {
                if (com.waveflow.app.BuildConfig.DEBUG) {
                    val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                    if (text.isNotEmpty()) voiceCoordinator.injectSimulatedFinal(text)
                }
            }

            else -> {
                app.flowPrefs.pillUserStopped = false
                isPillManuallyHidden = false
                isTemporarilySuppressed = false
                updatePillVisibility()
                lastNotifiedPillHidden = false
                updateNotification(FlowStateBus.state.value.micState == MicUiState.LISTENING)
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        repositionPillForCurrentDisplay()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && !voiceCoordinator.isActive) {
            VoiceEngines.releaseAll()
        }
    }

    override fun onDestroy() {
        isQuitting = true
        ModelDownloadService.isHostForegroundServiceActive = false
        autoListenStartJob?.cancel()
        focusLostStopJob?.cancel()
        runCatching { unregisterReceiver(screenOffReceiver) }
        FieldBridge.removeObserver(focusObserver)
        FieldBridge.isProcessingActive = false
        snapAnimator?.cancel()
        detachPill()
        voiceCoordinator.destroy()
        aiFixController.destroy()
        VoiceEngines.releaseAll()
        serviceScope.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.cancel(PillNotificationBuilder.NOTIFICATION_ID)
        FlowStateBus.update {
            it.copy(
                isPillServiceRunning = false,
                micState = MicUiState.IDLE,
                amplitude = 0f,
            )
        }
        super.onDestroy()
    }

    private fun toggleAutoListen() {
        val enabled = !app.flowPrefs.autoListenOnFocus
        app.flowPrefs.autoListenOnFocus = enabled
        triggerHaptic(strong = false)
        FlowStateBus.update {
            it.copy(
                autoListenEnabled = enabled,
                statusBanner = if (enabled) "Auto Listen ON" else "Auto Listen OFF",
            )
        }
        Toast.makeText(
            this,
            if (enabled) "Auto Listen ON" else "Auto Listen OFF",
            Toast.LENGTH_SHORT,
        ).show()
        if (enabled && hasEditableFocus && !voiceCoordinator.isActive) {
            scheduleAutoListenStart()
        } else if (!enabled) {
            autoListenStartJob?.cancel()
            autoListenStartJob = null
            if (voiceCoordinator.isActive) {
                voiceCoordinator.cancelListening()
            } else if (FlowStateBus.state.value.micState != MicUiState.IDLE) {
                FlowStateBus.update { it.copy(micState = MicUiState.IDLE, amplitude = 0f) }
            }
        }
    }

    private fun scheduleAutoListenStart() {
        if (!app.flowPrefs.autoListenOnFocus || voiceCoordinator.isActive) return
        autoListenStartJob?.cancel()
        autoListenStartJob = serviceScope.launch {
            kotlinx.coroutines.delay(AUTO_LISTEN_START_DELAY_MS)
            if (!app.flowPrefs.autoListenOnFocus || !hasEditableFocus || voiceCoordinator.isActive) {
                return@launch
            }
            val snap = FieldBridge.activeTarget()?.read()
            if (snap != null && !snap.fieldKind.allowsVoice) return@launch
            startForegroundSafe(listening = true)
            voiceCoordinator.startListening()
        }
    }

    private fun togglePillManualVisibility() {
        isPillManuallyHidden = !isPillManuallyHidden
        triggerHaptic(strong = false)
        if (isPillManuallyHidden) {
            autoListenStartJob?.cancel()
            if (voiceCoordinator.isActive) {
                voiceCoordinator.cancelListening()
            }
            Toast.makeText(this, "Pill hidden — tap Show Pill in notification", Toast.LENGTH_SHORT).show()
        } else {
            isTemporarilySuppressed = false
            Toast.makeText(this, "Pill shown", Toast.LENGTH_SHORT).show()
        }
        updatePillVisibility()
        val isListening = FlowStateBus.state.value.micState == MicUiState.LISTENING
        lastNotifiedPillHidden = isPillManuallyHidden
        updateNotification(isListening)
    }

    private fun copyLastTranscriptToClipboard() {
        val text = FlowStateBus.state.value.recentTranscripts.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: app.flowPrefs.lastTranscript.takeIf { it.isNotBlank() }
        if (text == null) {
            Toast.makeText(this, "No transcript to copy yet", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("WaveFlow Last Transcript", text))
        triggerHaptic(strong = false)
        Toast.makeText(this, "Copied last transcript", Toast.LENGTH_SHORT).show()
    }

    /**
     * Detaches the TYPE_APPLICATION_OVERLAY window whenever the pill is hidden or a
     * protected system screen (Settings, Developer options, Wireless debugging,
     * Permission dialogs) is active so Android's tapjacking protection never blocks taps.
     */
    private fun updatePillVisibility() {
        val shouldHide = isQuitting ||
            isPillManuallyHidden ||
            isProtectedWindowActive ||
            isTemporarilySuppressed || (
            app.flowPrefs.autoHidePillWhenIdle &&
                !hasEditableFocus &&
                !voiceCoordinator.isActive &&
                FlowStateBus.state.value.aiFixState != AiFixUiState.RUNNING
            )
        if (shouldHide) {
            detachPill()
            return
        }
        if (pillView == null) {
            attachPillIfPermitted()
        } else {
            if (pillView?.visibility != View.VISIBLE) {
                pillView?.visibility = View.VISIBLE
            }
            repositionPillForCurrentDisplay()
        }
    }

    private fun currentDisplaySize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun computePillPosition(pillW: Int, pillH: Int): Pair<Int, Int> {
        val (widthPx, heightPx) = currentDisplaySize()
        val dm = resources.displayMetrics
        val marginPx = (12f * dm.density).toInt()
        val gapPx = (12f * dm.density).toInt()
        if (widthPx <= 0 || heightPx <= 0) return marginPx to (marginPx * 3)

        val targetX = if (app.flowPrefs.pillOnRightEdge) {
            (widthPx - pillW - marginPx).coerceAtLeast(marginPx)
        } else {
            marginPx
        }
        val minY = marginPx * 3
        val visibleBottom = if (imeTopPx > minY + pillH + gapPx) {
            imeTopPx - gapPx
        } else {
            heightPx - marginPx * 4
        }
        val maxY = (visibleBottom - pillH).coerceAtLeast(minY)
        var targetY = (heightPx * app.flowPrefs.pillYFraction - pillH / 2f)
            .toInt()
            .coerceIn(minY, maxY)

        // Avoid placing the pill on top of the currently focused text input field.
        val field = focusedFieldBounds
        if (field != null && field.isValid) {
            val overlapsX = targetX < field.right + gapPx && (targetX + pillW) > field.left - gapPx
            val overlapsY = targetY < field.bottom + gapPx && (targetY + pillH) > field.top - gapPx
            if (overlapsX && overlapsY) {
                val aboveY = field.top - pillH - gapPx
                val belowY = field.bottom + gapPx
                targetY = when {
                    aboveY >= minY -> aboveY
                    belowY <= maxY -> belowY
                    else -> targetY
                }.coerceIn(minY, maxY)
            }
        }
        return targetX to targetY
    }

    private fun repositionPillForCurrentDisplay() {
        val view = pillView ?: return
        val params = pillParams ?: return
        val dm = resources.displayMetrics
        val pillW = if (view.width > 0) view.width else (58f * dm.density).toInt()
        val pillH = if (view.height > 0) view.height else (58f * dm.density).toInt()
        val (targetX, targetY) = computePillPosition(pillW, pillH)

        if (params.x != targetX || params.y != targetY) {
            snapAnimator?.cancel()
            params.x = targetX
            params.y = targetY
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    private fun triggerHaptic(strong: Boolean) {
        if (!app.flowPrefs.hapticsEnabled) return
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val effect = if (strong) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK
                vibrator.vibrate(VibrationEffect.createPredefined(effect))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(if (strong) 18L else 10L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    // --------------------------------------------------------------- overlay

    private fun attachPillIfPermitted() {
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "SYSTEM_ALERT_WINDOW not granted; running service without overlay")
            return
        }
        if (pillView != null) return

        val dm = resources.displayMetrics
        val pillWidthPx = (58f * dm.density).toInt()
        val pillHeightPx = (58f * dm.density).toInt()
        val (initialX, initialY) = computePillPosition(pillWidthPx, pillHeightPx)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        val view = FloatingPillView(
            context = this,
            onMicTap = {
                autoListenStartJob?.cancel()
                triggerHaptic(strong = true)
                startForegroundSafe(listening = !voiceCoordinator.isActive)
                voiceCoordinator.toggleListening()
            },
            onDoubleTap = {
                toggleAutoListen()
            },
            onHoldTalkStart = {
                autoListenStartJob?.cancel()
                triggerHaptic(strong = true)
                if (!voiceCoordinator.isActive) {
                    startForegroundSafe(listening = true)
                    voiceCoordinator.startListening()
                }
            },
            onHoldTalkEnd = {
                triggerHaptic(strong = false)
                if (voiceCoordinator.isActive) {
                    voiceCoordinator.stopListening()
                }
            },
            onDragBy = { dx, dy -> movePillBy(dx, dy) },
            onDragEnd = { snapPillToEdge() },
        )

        runCatching {
            windowManager.addView(view, params)
            pillView = view
            pillParams = params
            view.render(FlowStateBus.state.value)
        }.onFailure { err ->
            Log.e(TAG, "Failed to attach floating pill", err)
        }
    }

    private fun detachPill() {
        snapAnimator?.cancel()
        snapAnimator = null
        val view = pillView ?: return
        pillView = null
        pillParams = null
        runCatching { windowManager.removeView(view) }
    }

    private fun movePillBy(dx: Int, dy: Int) {
        val view = pillView ?: return
        val params = pillParams ?: return
        val (screenW, screenH) = currentDisplaySize()
        params.x = (params.x + dx).coerceIn(0, (screenW - view.width).coerceAtLeast(0))
        params.y = (params.y + dy).coerceIn(0, (screenH - view.height).coerceAtLeast(0))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun snapPillToEdge() {
        val view = pillView ?: return
        val params = pillParams ?: return
        val dm = resources.displayMetrics
        val (screenW, screenH) = currentDisplaySize()
        val marginPx = (12f * dm.density).toInt()
        val centerX = params.x + view.width / 2
        val toRight = centerX >= screenW / 2
        val targetX = if (toRight) {
            (screenW - view.width - marginPx).coerceAtLeast(marginPx)
        } else {
            marginPx
        }

        app.flowPrefs.pillOnRightEdge = toRight
        app.flowPrefs.pillYFraction = (params.y + view.height / 2f) / screenH.coerceAtLeast(1)

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val v = pillView ?: return@addUpdateListener
                val p = pillParams ?: return@addUpdateListener
                p.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(v, p) }
            }
            start()
        }
    }

    // --------------------------------------------------------------- foreground

    private fun startForegroundSafe(listening: Boolean) {
        val notification = buildNotification(listening)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            val fgsType = if (hasMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(PillNotificationBuilder.NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(PillNotificationBuilder.NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        PillNotificationBuilder.ensureChannel(this)
    }

    private fun updateNotification(listening: Boolean) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(PillNotificationBuilder.NOTIFICATION_ID, buildNotification(listening))
    }

    private fun formatDownloadSummary(packStates: Map<String, PackState>): String? {
        val corePacks = ModelCatalog.packs
        val anyDownloading = corePacks.any { packStates[it.id] is PackState.Downloading }
        val anyVerifying = corePacks.any { packStates[it.id] == PackState.Verifying }
        if (anyDownloading) {
            val total = corePacks.sumOf { it.totalBytes }.coerceAtLeast(1L)
            val done = PrivateMode.downloadedBytes(corePacks, packStates)
            val pct = ((done.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
            return "Downloading Offline AI · $pct%"
        }
        if (anyVerifying) return "Unpacking Offline AI…"
        return null
    }

    private fun buildNotification(listening: Boolean): Notification {
        val lastText = FlowStateBus.state.value.recentTranscripts.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: app.flowPrefs.lastTranscript.takeIf { it.isNotBlank() }
        return PillNotificationBuilder.build(
            context = this,
            listening = listening,
            autoListenOn = app.flowPrefs.autoListenOnFocus,
            isPillManuallyHidden = isPillManuallyHidden,
            lastTranscript = lastText,
            downloadSummary = activeDownloadSummary,
        )
    }

    companion object {
        private const val TAG = "FloatingPillService"
        private const val FOCUS_LOST_STOP_DELAY_MS = 1_500L
        private const val AUTO_LISTEN_START_DELAY_MS = 180L

        const val ACTION_START = "com.waveflow.app.action.START"
        const val ACTION_STOP = "com.waveflow.app.action.STOP"
        const val ACTION_QUIT_APP = "com.waveflow.app.action.QUIT_APP"
        const val ACTION_TOGGLE_MIC = "com.waveflow.app.action.TOGGLE_MIC"
        const val ACTION_TOGGLE_AUTO_LISTEN = "com.waveflow.app.action.TOGGLE_AUTO_LISTEN"
        const val ACTION_TOGGLE_PILL_VISIBILITY = "com.waveflow.app.action.TOGGLE_PILL_VISIBILITY"
        const val ACTION_COPY_LAST = "com.waveflow.app.action.COPY_LAST"
        const val ACTION_SYNC_SETTINGS = "com.waveflow.app.action.SYNC_SETTINGS"
        const val ACTION_REFRESH_VISIBILITY = "com.waveflow.app.action.REFRESH_VISIBILITY"
        const val ACTION_SUPPRESS_FOR_SETTINGS = "com.waveflow.app.action.SUPPRESS_FOR_SETTINGS"
        const val ACTION_CLEAR_SETTINGS_SUPPRESSION = "com.waveflow.app.action.CLEAR_SETTINGS_SUPPRESSION"
        const val ACTION_SIMULATE_PARTIAL = "com.waveflow.app.action.SIMULATE_PARTIAL"
        const val ACTION_SIMULATE_FINAL = "com.waveflow.app.action.SIMULATE_FINAL"
        const val EXTRA_TEXT = "extra_text"

        fun start(context: Context) {
            (context.applicationContext as? WaveFlowApp)?.flowPrefs?.pillUserStopped = false
            val intent = Intent(context, FloatingPillService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            (context.applicationContext as? WaveFlowApp)?.flowPrefs?.pillUserStopped = true
            context.stopService(Intent(context, FloatingPillService::class.java))
        }

        fun suppressForSettings(context: Context) {
            if (!FlowStateBus.state.value.isPillServiceRunning) return
            val intent = Intent(context, FloatingPillService::class.java).setAction(ACTION_SUPPRESS_FOR_SETTINGS)
            runCatching { context.startService(intent) }
        }

        fun clearSettingsSuppression(context: Context) {
            if (!FlowStateBus.state.value.isPillServiceRunning) return
            val intent = Intent(context, FloatingPillService::class.java).setAction(ACTION_CLEAR_SETTINGS_SUPPRESSION)
            runCatching { context.startService(intent) }
        }

        fun sendAction(context: Context, action: String, text: String? = null) {
            val intent = Intent(context, FloatingPillService::class.java).setAction(action)
            if (text != null) intent.putExtra(EXTRA_TEXT, text)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
