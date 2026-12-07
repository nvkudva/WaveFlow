package com.waveflow.app.field

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.vboard.core.text.FieldKind
import com.waveflow.app.FlowStateBus
import com.waveflow.app.WaveFlowApp
import com.waveflow.app.overlay.FloatingPillService

/**
 * System-wide bridge that tracks the currently focused editable input field
 * in any Android app and streams dictated or AI-corrected text directly into it.
 */
class WaveFlowAccessibilityService : AccessibilityService() {

    @Volatile
    private var focusedNode: AccessibilityNodeInfo? = null

    @Volatile
    private var lastWriteAtMs: Long = 0L

    @Volatile
    private var lastWrittenText: String? = null

    @Volatile
    private var lastFieldKey: String = ""

    @Volatile
    private var wasImeVisible: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private val target = object : FieldTarget {
        override val targetId: String = "accessibility"

        override fun read(): FieldSnapshot? {
            val node = resolveEditableNode() ?: return null
            return snapshotOf(node)
        }

        override fun write(text: String, cursor: Int, commitAsUserEdit: Boolean): Boolean {
            val node = resolveEditableNode() ?: return false
            if (node.isPassword) return false

            lastWriteAtMs = SystemClock.elapsedRealtime()
            lastWrittenText = text

            // Always prefer direct ACTION_SET_TEXT (no clipboard access, no Samsung
            // clipboard/paste toasts, and works cleanly from a background AccessibilityService
            // on Android 10–17). Ensure the node holds input focus first so editors like
            // Google Keep mark the note modified and persist it on Back.
            if (!node.isFocused) {
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            }
            if (writeViaSetText(node, text, cursor)) {
                return true
            }
            // Only fall back to clipboard paste if a custom field explicitly rejects ACTION_SET_TEXT.
            return if (commitAsUserEdit) writeViaPaste(node, text, cursor) else false
        }

        override fun performAction(action: FieldUiAction): Boolean {
            return when (action) {
                FieldUiAction.SEND -> performSendAction()
                FieldUiAction.SEARCH -> performSearchAction()
            }
        }
    }

    private fun performSendAction(): Boolean {
        val keywords = listOf("send", "submit", "post")
        if (clickMatchingButtonInActiveApp(keywords)) return true
        return performImeEnter()
    }

    private fun performSearchAction(): Boolean {
        if (performImeEnter()) return true
        return clickMatchingButtonInActiveApp(listOf("search", "go"))
    }

    private fun performImeEnter(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false
        val node = resolveEditableNode() ?: return false
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    private fun clickMatchingButtonInActiveApp(keywords: List<String>): Boolean {
        val appWindows = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }

        for (window in appWindows) {
            val root = window.root ?: continue
            if (root.packageName?.toString() == packageName) continue
            val match = findActionButtonRecursive(root, keywords, depth = 0)
            if (match != null && match.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        }
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() == packageName) return false
        val match = findActionButtonRecursive(root, keywords, depth = 0) ?: return false
        return match.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findActionButtonRecursive(
        node: AccessibilityNodeInfo,
        keywords: List<String>,
        depth: Int,
    ): AccessibilityNodeInfo? {
        if (depth > 18) return null
        if (!node.isEditable && node.isVisibleToUser && matchesActionKeyword(node, keywords)) {
            val clickable = nearestClickable(node)
            if (clickable != null) return clickable
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findActionButtonRecursive(child, keywords, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun matchesActionKeyword(node: AccessibilityNodeInfo, keywords: List<String>): Boolean {
        val label = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
        val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
        val resId = node.viewIdResourceName?.substringAfterLast('/')?.lowercase().orEmpty()
        return keywords.any { kw ->
            label == kw ||
                label.startsWith("$kw ") ||
                text == kw ||
                resId == kw ||
                resId == "${kw}_button" ||
                resId == "${kw}_btn" ||
                resId == "btn_$kw"
        }
    }

    private fun nearestClickable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 4) {
            if (current.isClickable && current.isEnabled) return current
            current = current.parent
            hops++
        }
        return null
    }

    private fun writeViaSetText(node: AccessibilityNodeInfo, text: String, cursor: Int): Boolean {
        val setTextArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setTextArgs)
        if (ok) {
            setSelection(node, cursor.coerceIn(0, text.length))
        }
        return ok
    }

    private fun writeViaPaste(node: AccessibilityNodeInfo, text: String, cursor: Int): Boolean {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val previousClip = runCatching { cm.primaryClip }.getOrNull()

        node.refresh()
        val existingLen = snapshotOf(node).text.length
        if (existingLen > 0) {
            val selectAllArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existingLen)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selectAllArgs)
        }

        val tempClip = ClipData.newPlainText(TEMP_CLIP_LABEL, text)
        cm.setPrimaryClip(tempClip)
        val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if (pasted) {
            setSelection(node, cursor.coerceIn(0, text.length))
        }

        // Restore the user's previous clipboard once the target app finishes reading the paste.
        mainHandler.postDelayed({
            runCatching {
                val currentLabel = cm.primaryClipDescription?.label?.toString()
                if (currentLabel == TEMP_CLIP_LABEL && previousClip != null) {
                    cm.setPrimaryClip(previousClip)
                }
            }
        }, CLIPBOARD_RESTORE_DELAY_MS)

        return pasted
    }

    private fun setSelection(node: AccessibilityNodeInfo, cursor: Int) {
        val selArgs = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
        FieldBridge.accessibilityTarget = target
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString().orEmpty()
        // Ignore our own overlay window events so tapping the floating pill never steals focus.
        if (pkg == packageName && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.className?.toString()?.contains("Toast", ignoreCase = true) == true
        ) {
            return
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            -> {
                if (isProtectedWindowForeground(event, pkg)) {
                    focusedNode = null
                    lastFieldKey = ""
                    wasImeVisible = false
                    FieldBridge.notifyFieldLayoutChanged(null, 0)
                    FieldBridge.notifyProtectedWindowChanged(true)
                    FieldBridge.notifyEditableFocusChanged(false)
                    return
                }
                FieldBridge.notifyProtectedWindowChanged(false)

                val imeTop = softKeyboardTopPx()
                val imeVisible = imeTop > 0
                val imeJustClosed = wasImeVisible && !imeVisible
                wasImeVisible = imeVisible

                // Pressing Back to dismiss the keyboard often leaves FOCUS_INPUT on the EditText.
                // Treat keyboard dismissal as leaving active input so the pill auto-hides cleanly.
                if (imeJustClosed && event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
                    focusedNode = null
                    FieldBridge.notifyFieldLayoutChanged(null, 0)
                    FieldBridge.notifyEditableFocusChanged(false)
                    return
                }

                // Only trust a direct editable event source when the soft keyboard is closed.
                // Scanning findFocusedEditable() while the keyboard is hidden resurrects the pill
                // for stale FOCUS_INPUT left behind after pressing Back or tapping non-editable UI.
                val directEditable = findEditableFromEvent(event)
                val node = directEditable ?: if (imeVisible) findFocusedEditable() else null
                if (node != null && node.isEditable && !node.isPassword) {
                    focusedNode = node
                    FieldBridge.notifyFieldLayoutChanged(boundsOf(node), imeTop)
                    val snap = snapshotOf(node)
                    val key = "${snap.packageName}:${snap.fieldId}"
                    if (key != lastFieldKey) {
                        lastFieldKey = key
                        FieldBridge.notifyFieldChanged(snap)
                    } else {
                        FieldBridge.notifyEditableFocusChanged(true)
                        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED &&
                            FieldBridge.isProcessingActive &&
                            (SystemClock.elapsedRealtime() - lastWriteAtMs) >= SELF_WRITE_GUARD_MS
                        ) {
                            FieldBridge.notifySelectionChanged(snap)
                        }
                    }
                    ensureFloatingMicShown()
                } else if (imeVisible) {
                    // Keyboard is open even if a custom WebView didn't expose isEditable yet.
                    FieldBridge.notifyFieldLayoutChanged(null, imeTop)
                    FieldBridge.notifyEditableFocusChanged(true)
                    ensureFloatingMicShown()
                } else {
                    focusedNode = null
                    FieldBridge.notifyFieldLayoutChanged(null, 0)
                    FieldBridge.notifyEditableFocusChanged(false)
                }
            }

            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                if (FieldBridge.isProtectedWindowActive || ProtectedSystemPackages.isProtected(pkg)) return
                // Zero-CPU idle short-circuit: ignore text events when neither Mic nor AI Fix is active.
                if (!FieldBridge.isProcessingActive) return
                val node = findEditableFromEvent(event) ?: resolveEditableNode() ?: return
                if (!node.isEditable || node.isPassword) return
                focusedNode = node
                val snap = snapshotOf(node)
                val isSelfWrite = (SystemClock.elapsedRealtime() - lastWriteAtMs) < SELF_WRITE_GUARD_MS &&
                    snap.text == lastWrittenText
                if (!isSelfWrite) {
                    FieldBridge.notifyUserEdited(snap)
                }
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        isConnected = false
        FieldBridge.notifyProtectedWindowChanged(false)
        if (FieldBridge.accessibilityTarget === target) {
            FieldBridge.accessibilityTarget = null
        }
        focusedNode = null
        super.onDestroy()
    }

    private fun isProtectedWindowForeground(event: AccessibilityEvent, eventPkg: String): Boolean {
        if (ProtectedSystemPackages.isProtected(eventPkg)) return true
        val activeRootPkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (ProtectedSystemPackages.isProtected(activeRootPkg)) return true

        val interactive = runCatching { windows }.getOrNull().orEmpty()
        var topAppLayer = Int.MIN_VALUE
        var topAppPkg: String? = null
        for (window in interactive) {
            if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            val rootPkg = window.root?.packageName?.toString() ?: continue
            if (rootPkg == packageName) continue
            if ((window.isActive || window.isFocused) && ProtectedSystemPackages.isProtected(rootPkg)) {
                return true
            }
            if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION && window.layer > topAppLayer) {
                topAppLayer = window.layer
                topAppPkg = rootPkg
            }
        }
        return ProtectedSystemPackages.isProtected(topAppPkg)
    }

    private fun softKeyboardTopPx(): Int {
        val minImeHeightPx = (80f * resources.displayMetrics.density).toInt()
        val imeWindows = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        for (imeWindow in imeWindows) {
            val rect = Rect()
            imeWindow.getBoundsInScreen(rect)
            // Ignore zero-height or off-screen placeholder IME windows kept alive by OEM keyboards.
            if (rect.height() >= minImeHeightPx && rect.top > 0) {
                return rect.top
            }
        }
        return 0
    }

    private fun boundsOf(node: AccessibilityNodeInfo): ScreenBounds? {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return ScreenBounds(rect.left, rect.top, rect.right, rect.bottom).takeIf { it.isValid }
    }

    private fun ensureFloatingMicShown() {
        if (FieldBridge.isProtectedWindowActive) return
        if ((application as? WaveFlowApp)?.flowPrefs?.pillUserStopped == true) return
        if (!Settings.canDrawOverlays(this)) return
        if (!FlowStateBus.state.value.isPillServiceRunning) {
            runCatching { FloatingPillService.start(this) }
        }
    }

    private fun findEditableFromEvent(event: AccessibilityEvent): AccessibilityNodeInfo? {
        val source = event.source ?: return null
        return if (source.isEditable) source else null
    }

    private fun resolveEditableNode(): AccessibilityNodeInfo? {
        val fresh = findFocusedEditable()
        if (fresh != null) {
            focusedNode = fresh
            return fresh
        }
        val cached = focusedNode ?: return null
        return if (cached.refresh() && cached.isEditable) cached else null
    }

    private fun findFocusedEditable(): AccessibilityNodeInfo? {
        val inputFocus = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (inputFocus != null && inputFocus.isEditable && inputFocus.packageName?.toString() != packageName) {
            return inputFocus
        }

        // Scan interactive application windows (topmost first), skipping our own floating pill
        // overlay so rootInActiveWindow pointing at the overlay never hides the real app's field.
        val appWindows = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }

        for (window in appWindows) {
            val root = window.root ?: continue
            if (root.packageName?.toString() == packageName) continue
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?.takeIf { it.isEditable }
                ?.let { return it }
            findFocusedEditableRecursive(root, depth = 0)?.let { return it }
        }

        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() == packageName) return null
        return root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: findFocusedEditableRecursive(root, depth = 0)
    }

    private fun findFocusedEditableRecursive(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 16) return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFocusedEditableRecursive(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun snapshotOf(node: AccessibilityNodeInfo): FieldSnapshot {
        val rawText = node.text?.toString().orEmpty()
        // Android reports hint text in node.text on some EditTexts when showingHintText is true.
        val text = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            node.isShowingHintText
        ) {
            ""
        } else {
            rawText
        }
        val selStart = node.textSelectionStart.takeIf { it >= 0 } ?: text.length
        val selEnd = node.textSelectionEnd.takeIf { it >= 0 } ?: selStart
        val kind = fieldKindOf(node)
        val pkg = node.packageName?.toString().orEmpty()
        val id = node.viewIdResourceName ?: node.className?.toString().orEmpty()
        return FieldSnapshot(
            text = text,
            selectionStart = selStart.coerceIn(0, text.length),
            selectionEnd = selEnd.coerceIn(selStart.coerceIn(0, text.length), text.length),
            fieldKind = kind,
            packageName = pkg,
            fieldId = id,
        )
    }

    private fun fieldKindOf(node: AccessibilityNodeInfo): FieldKind {
        if (node.isPassword) return FieldKind.PASSWORD
        val inputType = node.inputType
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (klass) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE -> FieldKind.NUMBER
            InputType.TYPE_CLASS_TEXT -> when (variation) {
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
                -> FieldKind.PASSWORD
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                -> FieldKind.EMAIL
                InputType.TYPE_TEXT_VARIATION_URI -> FieldKind.URI
                else -> FieldKind.TEXT
            }
            else -> FieldKind.TEXT
        }
    }

    companion object {
        private const val SELF_WRITE_GUARD_MS = 400L
        private const val CLIPBOARD_RESTORE_DELAY_MS = 250L
        private const val TEMP_CLIP_LABEL = "WaveFlowCommit"

        @Volatile
        var isConnected: Boolean = false
            private set
    }
}
