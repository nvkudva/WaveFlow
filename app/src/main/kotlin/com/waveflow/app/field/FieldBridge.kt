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

interface FieldObserver {
    fun onFieldChanged(snapshot: FieldSnapshot)
    fun onUserEdited(snapshot: FieldSnapshot)
    fun onSelectionChanged(snapshot: FieldSnapshot) {}
    fun onEditableFocusChanged(hasEditableFocus: Boolean) {}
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
