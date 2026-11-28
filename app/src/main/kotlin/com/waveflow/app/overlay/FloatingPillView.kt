package com.waveflow.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.waveflow.app.AiFixUiState
import com.waveflow.app.FlowUiSnapshot
import com.waveflow.app.MicUiState
import kotlin.math.abs
import kotlin.math.sin

/**
 * Wispr Flow-inspired single circular floating voice bubble.
 *  - Tap: start / stop continuous voice dictation (with Auto AI Fix always active)
 *  - Drag: reposition anywhere and snap cleanly to the nearest screen edge
 */
class FloatingPillView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    private val onMicTap: () -> Unit = {},
    private val onDoubleTap: () -> Unit = {},
    private val onHoldTalkStart: () -> Unit = {},
    private val onHoldTalkEnd: () -> Unit = {},
    private val onDragBy: (dx: Int, dy: Int) -> Unit = { _, _ -> },
    private val onDragEnd: () -> Unit = {},
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val orbSizePx = dp(58f).toInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var state: FlowUiSnapshot = FlowUiSnapshot()
    private var animPhase: Float = 0f
    private var smoothedAmp: Float = 0f

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var isDragging = false
    private var isHoldTalking = false
    private var lastTapUpMs = 0L
    private val pendingSingleTap = Runnable {
        performClick()
        onMicTap()
    }
    private val pendingHoldTalk = Runnable {
        if (!isDragging) {
            isHoldTalking = true
            removeCallbacks(pendingSingleTap)
            lastTapUpMs = 0L
            onHoldTalkStart()
        }
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F011131A")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.2f)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val strokeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(2.1f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val autoBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34D399")
        style = Paint.Style.FILL
    }
    private val autoBadgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F011131A")
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            if (shouldAnimate(state)) {
                animPhase = (animPhase + 0.18f) % (Math.PI.toFloat() * 2f)
                smoothedAmp = smoothedAmp * 0.65f + state.amplitude * 0.35f
                invalidate()
                postDelayed(this, 32L)
            }
        }
    }

    init {
        contentDescription = "WaveFlow Voice Button"
        elevation = dp(10f)
    }

    fun render(snapshot: FlowUiSnapshot) {
        val wasAnimating = shouldAnimate(state)
        state = snapshot
        val nowAnimating = shouldAnimate(state)
        contentDescription = "WaveFlow Voice Button: ${state.micState.name.lowercase()}"
        if (nowAnimating && !wasAnimating) {
            removeCallbacks(ticker)
            post(ticker)
        } else if (!nowAnimating) {
            removeCallbacks(ticker)
            smoothedAmp = 0f
        }
        invalidate()
    }

    private fun shouldAnimate(s: FlowUiSnapshot): Boolean =
        s.micState == MicUiState.LISTENING ||
            s.micState == MicUiState.PREPARING ||
            s.micState == MicUiState.FINALIZING ||
            s.micState == MicUiState.REFINING

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            removeCallbacks(ticker)
        } else if (shouldAnimate(state)) {
            removeCallbacks(ticker)
            post(ticker)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(orbSizePx, orbSizePx)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        removeCallbacks(pendingSingleTap)
        removeCallbacks(pendingHoldTalk)
        if (isHoldTalking) {
            isHoldTalking = false
            onHoldTalkEnd()
        }
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                isDragging = false
                isHoldTalking = false
                removeCallbacks(pendingHoldTalk)
                postDelayed(pendingHoldTalk, HOLD_TO_TALK_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isHoldTalking) return true
                val totalDx = event.rawX - downRawX
                val totalDy = event.rawY - downRawY
                if (!isDragging && (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop)) {
                    isDragging = true
                    removeCallbacks(pendingHoldTalk)
                    removeCallbacks(pendingSingleTap)
                    lastTapUpMs = 0L
                }
                if (isDragging) {
                    val stepDx = (event.rawX - lastRawX).toInt()
                    val stepDy = (event.rawY - lastRawY).toInt()
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    if (stepDx != 0 || stepDy != 0) {
                        onDragBy(stepDx, stepDy)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(pendingHoldTalk)
                if (isHoldTalking) {
                    isHoldTalking = false
                    onHoldTalkEnd()
                } else if (isDragging) {
                    isDragging = false
                    onDragEnd()
                } else {
                    val now = event.eventTime
                    if (now - lastTapUpMs <= DOUBLE_TAP_TIMEOUT_MS) {
                        removeCallbacks(pendingSingleTap)
                        lastTapUpMs = 0L
                        performClick()
                        onDoubleTap()
                    } else {
                        lastTapUpMs = now
                        removeCallbacks(pendingSingleTap)
                        postDelayed(pendingSingleTap, DOUBLE_TAP_TIMEOUT_MS)
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(pendingHoldTalk)
                if (isHoldTalking) {
                    isHoldTalking = false
                    onHoldTalkEnd()
                }
                if (isDragging) {
                    isDragging = false
                    onDragEnd()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val outerR = minOf(cx, cy) - dp(2f)
        val innerR = outerR - dp(4f)

        // Dark-glass outer shell
        canvas.drawCircle(cx, cy, outerR, bgPaint)

        // Dynamic border ring
        borderPaint.color = when {
            state.micState == MicUiState.LISTENING -> COLOR_BORDER_LISTENING
            state.aiFixState == AiFixUiState.RUNNING -> COLOR_BORDER_AI_FIX
            state.micState == MicUiState.ERROR -> COLOR_BORDER_ERROR
            state.autoListenEnabled -> COLOR_BORDER_AUTO_LISTEN
            else -> COLOR_BORDER_IDLE
        }
        canvas.drawCircle(cx, cy, outerR, borderPaint)

        // Inner orb + icon / live waveform
        when (state.micState) {
            MicUiState.LISTENING -> {
                orbPaint.color = COLOR_ORB_LISTENING
                val pulse = (sin(animPhase.toDouble()).toFloat() * 0.5f + 0.5f)
                glowPaint.color = Color.argb((110 + (pulse * 120).toInt()).coerceIn(0, 255), 168, 85, 247)
                canvas.drawCircle(cx, cy, innerR + dp(2f) + dp(1.5f) * pulse, glowPaint)
                canvas.drawCircle(cx, cy, innerR, orbPaint)
                drawWaveformBars(canvas, cx, cy)
            }

            MicUiState.PREPARING, MicUiState.FINALIZING, MicUiState.REFINING -> {
                orbPaint.color = COLOR_ORB_BUSY
                canvas.drawCircle(cx, cy, innerR, orbPaint)
                drawWaveformBars(canvas, cx, cy, forcedAmp = 0.38f)
            }

            MicUiState.ERROR -> {
                orbPaint.color = COLOR_ORB_ERROR
                canvas.drawCircle(cx, cy, innerR, orbPaint)
                drawMicGlyph(canvas, cx, cy)
            }

            MicUiState.IDLE -> {
                orbPaint.color = if (state.aiFixState == AiFixUiState.RUNNING) {
                    COLOR_ORB_AI_FIX
                } else {
                    COLOR_ORB_IDLE
                }
                canvas.drawCircle(cx, cy, innerR, orbPaint)
                drawMicGlyph(canvas, cx, cy)
            }
        }

        if (state.autoListenEnabled) {
            val dotR = dp(4.5f)
            val dotX = cx + outerR * 0.66f
            val dotY = cy - outerR * 0.66f
            canvas.drawCircle(dotX, dotY, dotR, autoBadgePaint)
            canvas.drawCircle(dotX, dotY, dotR, autoBadgeRingPaint)
        }
    }

    companion object {
        private const val DOUBLE_TAP_TIMEOUT_MS = 240L
        private const val HOLD_TO_TALK_MS = 280L

        private val COLOR_BORDER_LISTENING = Color.parseColor("#EEA855F7")
        private val COLOR_BORDER_AI_FIX = Color.parseColor("#EE22D3EE")
        private val COLOR_BORDER_ERROR = Color.parseColor("#EEFB7185")
        private val COLOR_BORDER_AUTO_LISTEN = Color.parseColor("#CC34D399")
        private val COLOR_BORDER_IDLE = Color.parseColor("#44FFFFFF")

        private val COLOR_ORB_LISTENING = Color.parseColor("#A855F7")
        private val COLOR_ORB_BUSY = Color.parseColor("#7C3AED")
        private val COLOR_ORB_ERROR = Color.parseColor("#E11D48")
        private val COLOR_ORB_AI_FIX = Color.parseColor("#0891B2")
        private val COLOR_ORB_IDLE = Color.parseColor("#7C5CFF")
    }

    private fun drawWaveformBars(canvas: Canvas, cx: Float, cy: Float, forcedAmp: Float? = null) {
        val amp = (forcedAmp ?: smoothedAmp).coerceIn(0.18f, 1f)
        val barWidth = dp(3f)
        val gap = dp(2.8f)
        val offsets = floatArrayOf(-1.5f, -0.5f, 0.5f, 1.5f)
        val phaseShift = floatArrayOf(0f, 1.1f, 2.2f, 3.3f)
        for (i in offsets.indices) {
            val wave = (sin((animPhase * 2f + phaseShift[i]).toDouble()).toFloat() * 0.5f + 0.5f)
            val barH = dp(6f) + dp(14f) * amp * (0.45f + 0.55f * wave)
            val x = cx + offsets[i] * (barWidth + gap)
            canvas.drawRoundRect(
                x - barWidth / 2f,
                cy - barH / 2f,
                x + barWidth / 2f,
                cy + barH / 2f,
                barWidth / 2f,
                barWidth / 2f,
                wavePaint,
            )
        }
    }

    private fun drawMicGlyph(canvas: Canvas, cx: Float, cy: Float) {
        val capW = dp(7f)
        val capH = dp(12f)
        val capTop = cy - dp(8f)
        canvas.drawRoundRect(
            cx - capW / 2f,
            capTop,
            cx + capW / 2f,
            capTop + capH,
            capW / 2f,
            capW / 2f,
            iconPaint,
        )
        val arcR = dp(7f)
        canvas.drawArc(
            cx - arcR,
            cy - dp(4.5f),
            cx + arcR,
            cy + dp(7f),
            10f,
            160f,
            false,
            strokeIconPaint,
        )
        canvas.drawLine(cx, cy + dp(7f), cx, cy + dp(10.5f), strokeIconPaint)
    }
}
