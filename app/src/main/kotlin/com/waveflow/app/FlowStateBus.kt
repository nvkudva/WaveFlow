package com.waveflow.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class MicUiState {
    IDLE,
    PREPARING,
    LISTENING,
    FINALIZING,
    REFINING,
    ERROR,
}

enum class AiFixUiState {
    OFF,
    ARMED,
    RUNNING,
    UNDO_READY,
}

data class FlowUiSnapshot(
    val isPillServiceRunning: Boolean = false,
    val micState: MicUiState = MicUiState.IDLE,
    val aiFixState: AiFixUiState = AiFixUiState.OFF,
    val autoListenEnabled: Boolean = false,
    val amplitude: Float = 0f,
    val activeBackendLabel: String = "",
    val statusBanner: String? = null,
    val recentTranscripts: List<String> = emptyList(),
)

object FlowStateBus {
    private val _state = MutableStateFlow(FlowUiSnapshot())
    val state: StateFlow<FlowUiSnapshot> = _state.asStateFlow()

    fun update(transform: (FlowUiSnapshot) -> FlowUiSnapshot) {
        _state.update(transform)
    }

    fun recordTranscript(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _state.update { current ->
            val updated = (listOf(clean) + current.recentTranscripts).take(20)
            current.copy(recentTranscripts = updated)
        }
    }
}
