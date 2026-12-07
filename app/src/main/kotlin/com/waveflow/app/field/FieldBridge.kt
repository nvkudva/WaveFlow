package com.waveflow.app.field

import com.vboard.core.text.FieldKind
import java.util.concurrent.CopyOnWriteArrayList

data class FieldSnapshot(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
    val fieldKind: FieldKind = FieldKind.TEXT,
    val packageName: String = "",
    val fieldId: String = "",
)

enum class FieldUiAction {
    SEND,
    SEARCH,
}

/**
 * Abstraction over the currently focused editable text field.
 * Implemented both by [WaveFlowAccessibilityService] (system-wide in any app)
 * and by the in-app Playground sandbox so live streaming and AI Fix work identically.
 */
interface FieldTarget {
    val targetId: String
    fun read(): FieldSnapshot?
    fun write(text: String, cursor: Int, commitAsUserEdit: Boolean = true): Boolean
    fun performAction(action: FieldUiAction): Boolean = false
}

data class ScreenBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val isValid: Boolean get() = right > left && bottom > top
}

interface FieldObserver {
    fun onFieldChanged(snapshot: FieldSnapshot)
    fun onUserEdited(snapshot: FieldSnapshot)
    fun onSelectionChanged(snapshot: FieldSnapshot) {}
    fun onEditableFocusChanged(hasEditableFocus: Boolean) {}
    fun onProtectedWindowChanged(isProtected: Boolean) {}
    fun onFieldLayoutChanged(bounds: ScreenBounds?, imeTopPx: Int) {}
}

/**
 * System packages whose toggles and security dialogs (Developer options,
 * Wireless/USB debugging, Accessibility, Overlay, App permissions, Package installer)
 * reject touches when any non-system TYPE_APPLICATION_OVERLAY window is attached.
 */
object ProtectedSystemPackages {
    private val exactPackages = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.android.systemui",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.android.vpndialogs",
        "com.miui.securitycenter",
        "com.coloros.safecenter",
        "com.oplus.safecenter",
    )

    fun isProtected(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return packageName in exactPackages
    }
}

/**
 * Process-local registry connecting the active text field target (either the
 * AccessibilityService's focused node or the in-app Playground) to the voice
 * and AI-fix controllers.
 */
object FieldBridge {
    @Volatile
    var accessibilityTarget: FieldTarget? = null

    @Volatile
    var playgroundTarget: FieldTarget? = null

    @Volatile
    var isProcessingActive: Boolean = false

    @Volatile
    var isEditableFocused: Boolean = false

    @Volatile
    var isProtectedWindowActive: Boolean = false

    @Volatile
    var focusedFieldBounds: ScreenBounds? = null

    @Volatile
    var imeTopPx: Int = 0

    private val observers = CopyOnWriteArrayList<FieldObserver>()

    fun activeTarget(): FieldTarget? = playgroundTarget ?: accessibilityTarget

    fun addObserver(observer: FieldObserver) {
        observers.addIfAbsent(observer)
    }

    fun removeObserver(observer: FieldObserver) {
        observers.remove(observer)
    }

    fun notifyFieldChanged(snapshot: FieldSnapshot) {
        isEditableFocused = true
        for (observer in observers) {
            observer.onFieldChanged(snapshot)
            observer.onEditableFocusChanged(true)
        }
    }

    fun notifyEditableFocusChanged(hasEditableFocus: Boolean) {
        isEditableFocused = hasEditableFocus
        for (observer in observers) {
            observer.onEditableFocusChanged(hasEditableFocus)
        }
    }

    fun notifyProtectedWindowChanged(isProtected: Boolean) {
        if (isProtectedWindowActive == isProtected) return
        isProtectedWindowActive = isProtected
        for (observer in observers) {
            observer.onProtectedWindowChanged(isProtected)
        }
    }

    fun notifyFieldLayoutChanged(bounds: ScreenBounds?, imeTopPx: Int) {
        if (focusedFieldBounds == bounds && this.imeTopPx == imeTopPx) return
        focusedFieldBounds = bounds
        this.imeTopPx = imeTopPx
        for (observer in observers) {
            observer.onFieldLayoutChanged(bounds, imeTopPx)
        }
    }

    fun notifyUserEdited(snapshot: FieldSnapshot) {
        for (observer in observers) {
            observer.onUserEdited(snapshot)
        }
    }

    fun notifySelectionChanged(snapshot: FieldSnapshot) {
        for (observer in observers) {
            observer.onSelectionChanged(snapshot)
        }
    }
}
