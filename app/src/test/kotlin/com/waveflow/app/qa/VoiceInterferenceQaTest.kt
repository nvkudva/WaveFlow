package com.waveflow.app.qa

import com.waveflow.app.field.LiveStreamBuffer
import com.waveflow.app.fix.ContinuousAiFixController
import com.waveflow.app.format.SmartFormatter
import com.waveflow.app.format.VoiceEditCommand
import com.waveflow.app.format.VoiceEditEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * QA interference & word-loss test matrix covering real-world races between
 * user keyboard edits, cursor movement, live partial voice streams, Auto Fix,
 * late LLM refinements, and wake-word voice commands.
 */
class VoiceInterferenceQaTest {

    @Test
    fun `QA-01 manual deletion during active voice never resurrects deleted words`() {
        val buf = LiveStreamBuffer()
        buf.anchor("", 0, 0)
        buf.updatePartial("hello world today")
        val committed = buf.commitUtterance(0, "Hello world today.")
        assertEquals("Hello world today.", committed.text)

        // User manually deletes "today." while mic is still active -> re-anchor to live field
        buf.anchor("Hello world", 11, 11)
        val next = buf.commitUtterance(1, "tomorrow.")
        assertEquals("Hello world tomorrow.", next.text)
        assertFalse(next.text.contains("today"))
    }

    @Test
    fun `QA-02 cursor moved into middle of paragraph inserts next spoken words at cursor without losing suffix`() {
        val buf = LiveStreamBuffer()
        buf.anchor("Ship the release.", 5, 5) // right after "Ship "
        buf.updatePartial("Android")
        val committed = buf.commitUtterance(0, "Android")
        assertEquals("Ship Android the release.", committed.text)
        assertEquals(12, committed.cursor)
    }

    @Test
    fun `QA-03 cursor moved earlier before Auto Fix lands preserves exact cursor position`() {
        val oldText = "first sentence. second sentence"
        val fixedText = "First sentence. Second sentence."
        // User tapped cursor between "first" and " sentence" (index 5)
        val preserved = ContinuousAiFixController.mapCursor(oldText, fixedText, oldCursor = 5)
        assertEquals(5, preserved)

        // User tapped cursor right before "second" (index 16) while prefix grew by 2 chars
        val oldText2 = "hi there. second sentence"
        val fixedText2 = "Hi there!! second sentence"
        val preserved2 = ContinuousAiFixController.mapCursor(oldText2, fixedText2, oldCursor = 10)
        assertEquals(11, preserved2) // still right before "second sentence"
    }

    @Test
    fun `QA-04 trailing newline pressed before Auto Fix is never deleted and cursor stays on new line`() {
        val initial = "hello world\n"
        val trailing = initial.takeLastWhile { it.isWhitespace() }
        val core = initial.dropLast(trailing.length)
        val formatted = SmartFormatter.format("Hello world.") + trailing
        assertEquals("Hello world.\n", formatted)
        val cursor = ContinuousAiFixController.mapCursor(initial, formatted, oldCursor = initial.length)
        assertEquals(formatted.length, cursor)
    }

    @Test
    fun `QA-05 late LLM refinement refuses to clobber utterance after user manually edited it`() {
        val buf = LiveStreamBuffer()
        buf.anchor("", 0, 0)
        buf.commitUtterance(0, "i went to the stor")
        // User manually fixed "stor" -> "market" before slow LLM returned
        val liveFieldAfterUserEdit = "i went to the market"
        val replaced = buf.replaceUtterance(0, "I went to the store.", liveFieldAfterUserEdit)
        assertNull(replaced)
    }

    @Test
    fun `QA-06 rapid successive utterances preserve every word and spacing with zero drops`() {
        val buf = LiveStreamBuffer()
        buf.anchor("", 0, 0)
        val utterances = listOf(
            "Thirty-two items are ready.",
            "Please review them before 3:30 PM.",
            "Thanks, Vijay.",
        )
        var lastText = ""
        utterances.forEachIndexed { idx, utt ->
            buf.updatePartial(utt.substring(0, 6))
            val snap = buf.commitUtterance(idx, SmartFormatter.format(utt))
            lastText = snap.text
        }
        assertEquals("32 items are ready. Please review them before 3:30 PM. Thanks, Vijay.", lastText)
    }

    @Test
    fun `QA-07 wake-word partial rollback cleanly restores preceding text before executing command`() {
        val buf = LiveStreamBuffer()
        buf.anchor("Meeting at 5 PM", 15, 15)
        // Partial "Flow" briefly flashed before wake-word suppression kicked in
        val flashed = buf.updatePartial("Flow")
        assertEquals("Meeting at 5 PM Flow", flashed.text)
        assertTrue(buf.hasActivePartial())

        // Command recognized -> clearPartial must restore exact text before applying edit
        val reverted = buf.clearPartial()
        assertEquals("Meeting at 5 PM", reverted.text)
        assertFalse(buf.hasActivePartial())

        val cmd = VoiceEditEngine.detectCommand("Flow. Scratch last word.")
        assertNotNull(cmd)
        assertEquals(VoiceEditCommand.SCRATCH_LAST_WORD, cmd!!.command)
        val edited = VoiceEditEngine.applyEdit(cmd, reverted.text, reverted.cursor, reverted.cursor)
        assertEquals("Meeting at 5", edited!!.text)
    }

    @Test
    fun `QA-08 spoken numbers, emails, and implicit lists format deterministically without losing words`() {
        val input = "Send thirty-two invoices to john dot doe at gmail dot com with three options: Call Now, WhatsApp, and Email."
        val formatted = SmartFormatter.format(input)
        assertTrue(formatted.contains("32 invoices"))
        assertTrue(formatted.contains("john.doe@gmail.com"))
        assertTrue(formatted.contains("- Call Now\n- WhatsApp\n- Email"))
    }
}
