package com.waveflow.app

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class FlowStateBusTest {

    @BeforeEach
    fun reset() {
        FlowStateBus.update { FlowUiSnapshot() }
    }

    @Test
    fun `pill mic state transitions from idle through listening and finalizing back to idle`() {
        assertEquals(MicUiState.IDLE, FlowStateBus.state.value.micState)

        FlowStateBus.update { it.copy(isPillServiceRunning = true, micState = MicUiState.PREPARING) }
        assertTrue(FlowStateBus.state.value.isPillServiceRunning)
        assertEquals(MicUiState.PREPARING, FlowStateBus.state.value.micState)

        FlowStateBus.update { it.copy(micState = MicUiState.LISTENING, amplitude = 0.72f) }
        assertEquals(MicUiState.LISTENING, FlowStateBus.state.value.micState)
        assertEquals(0.72f, FlowStateBus.state.value.amplitude)

        FlowStateBus.update { it.copy(micState = MicUiState.FINALIZING, amplitude = 0f) }
        assertEquals(MicUiState.FINALIZING, FlowStateBus.state.value.micState)

        FlowStateBus.update { it.copy(micState = MicUiState.IDLE) }
        assertEquals(MicUiState.IDLE, FlowStateBus.state.value.micState)
    }

    @Test
    fun `auto listen toggle updates snapshot without altering mic state`() {
        FlowStateBus.update { it.copy(autoListenEnabled = true) }
        assertTrue(FlowStateBus.state.value.autoListenEnabled)
        assertEquals(MicUiState.IDLE, FlowStateBus.state.value.micState)

        FlowStateBus.update { it.copy(autoListenEnabled = false) }
        assertFalse(FlowStateBus.state.value.autoListenEnabled)
    }

    @Test
    fun `recordTranscript ignores blanks and caps history at 20 newest-first`() {
        FlowStateBus.recordTranscript("   ")
        assertTrue(FlowStateBus.state.value.recentTranscripts.isEmpty())

        for (i in 1..25) {
            FlowStateBus.recordTranscript("utterance $i")
        }
        val history = FlowStateBus.state.value.recentTranscripts
        assertEquals(20, history.size)
        assertEquals("utterance 25", history.first())
        assertEquals("utterance 6", history.last())
    }

    @Test
    fun `requestQuit notifies active collectors and does not replay to late relaunches`() = runTest {
        var received = false
        val job = launch {
            FlowStateBus.quitEvents.first()
            received = true
        }
        testScheduler.runCurrent()
        FlowStateBus.requestQuit()
        testScheduler.runCurrent()
        job.join()
        assertTrue(received)

        // A relaunched MainActivity subscribing later must not receive the old quit event.
        val replayed = withTimeoutOrNull(50) { FlowStateBus.quitEvents.first() }
        assertNull(replayed)
    }
}
