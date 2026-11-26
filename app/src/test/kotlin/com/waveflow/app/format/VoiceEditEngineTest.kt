package com.waveflow.app.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VoiceEditEngineTest {

    @Test
    fun `requires Flow wake-word prefix to eliminate false positives`() {
        assertNull(VoiceEditEngine.detectCommand("send this"))
        assertNull(VoiceEditEngine.detectCommand("I will send this tomorrow"))
        assertNull(VoiceEditEngine.detectCommand("make it bold"))
        assertNull(VoiceEditEngine.detectCommand("scratch last word"))

        assertEquals(
            VoiceEditCommand.SEND,
            VoiceEditEngine.detectCommand("Flow, send this.")?.command,
        )
        assertEquals(
            VoiceEditCommand.SEND,
            VoiceEditEngine.detectCommand("Flow. Send this.")?.command,
        )
        assertEquals(
            VoiceEditCommand.BOLD,
            VoiceEditEngine.detectCommand("Flo, make it bold.")?.command,
        )
        assertEquals(
            VoiceEditCommand.SEND,
            VoiceEditEngine.detectCommand("Hey Flow send message")?.command,
        )
        assertEquals(
            VoiceEditCommand.BULLET_LIST,
            VoiceEditEngine.detectCommand("Flow, turn that into bullet points.")?.command,
        )
        assertEquals(
            VoiceEditCommand.SHORTER,
            VoiceEditEngine.detectCommand("Flow make that shorter")?.command,
        )
        assertEquals(
            VoiceEditCommand.UNDO,
            VoiceEditEngine.detectCommand("Flow, undo")?.command,
        )
        assertTrue(VoiceEditEngine.looksLikeCommandPrefix("Flow, send"))
        assertFalse(VoiceEditEngine.looksLikeCommandPrefix("Send this tomorrow"))
    }

    @Test
    fun `applies bold italic highlight and scratch with selection or target word`() {
        val text = "Meet me tomorrow at 5 PM."

        val boldTarget = VoiceEditEngine.applyEdit(
            parsed = VoiceEditEngine.detectCommand("Flow, bold tomorrow")!!,
            text = text,
        )
        assertNotNull(boldTarget)
        assertEquals("Meet me **tomorrow** at 5 PM.", boldTarget!!.text)

        val whatsappBold = VoiceEditEngine.applyEdit(
            parsed = VoiceEditEngine.detectCommand("Flow, make it bold")!!,
            text = text,
            selectionStart = 8,
            selectionEnd = 16,
            packageName = "com.whatsapp",
        )
        assertEquals("Meet me *tomorrow* at 5 PM.", whatsappBold!!.text)

        val highlightLast = VoiceEditEngine.applyEdit(
            parsed = VoiceEditEngine.detectCommand("Flow, highlight this")!!,
            text = "First line.\nShip the release today.",
        )
        assertEquals("First line.\n==Ship the release today.==", highlightLast!!.text)

        val scratchWord = VoiceEditEngine.applyEdit(
            parsed = VoiceEditEngine.detectCommand("Flow, scratch this word")!!,
            text = "Hello world today",
        )
        assertEquals("Hello world", scratchWord!!.text)

        val scratchPhrase = VoiceEditEngine.applyEdit(
            parsed = VoiceEditEngine.detectCommand("Flow, scratch tomorrow")!!,
            text = "Meet me tomorrow at 5 PM.",
        )
        assertEquals("Meet me at 5 PM.", scratchPhrase!!.text)
    }

    @Test
    fun `converts text into clean bullet points`() {
        val result = VoiceEditEngine.applyDeterministic(
            VoiceEditCommand.BULLET_LIST,
            "buy milk, call mom, and send email",
        )
        assertEquals("- Buy milk\n- Call mom\n- Send email", result)
    }

    @Test
    fun `applies title case and formal tone`() {
        assertEquals(
            "Launch Plan for the App",
            VoiceEditEngine.applyDeterministic(VoiceEditCommand.TITLE_CASE, "launch plan for the app"),
        )
        assertEquals(
            "Hello team, I cannot make it. Thank you.",
            VoiceEditEngine.applyDeterministic(VoiceEditCommand.FORMAL, "Hey team, I can't make it. Thanks"),
        )
    }

    @Test
    fun `expands voice snippets before formatting`() {
        val snippet = DictionaryEntry("my calendar link", "https://cal.com/vijay")
        val out = SmartFormatter.format(
            "Book time at my calendar link please.",
            options = FormatOptions(snippets = listOf(snippet)),
        )
        assertEquals("Book time at https://cal.com/vijay please.", out)
    }
}
