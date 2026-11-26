package com.waveflow.app.field

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LiveStreamBufferTest {

    @Test
    fun `streams partials into empty field and commits cleanly`() {
        val buf = LiveStreamBuffer()
        buf.anchor("", 0, 0)

        val p1 = buf.updatePartial("hello")
        assertEquals("hello", p1.text)
        assertEquals(5, p1.cursor)

        val p2 = buf.updatePartial("hello world")
        assertEquals("hello world", p2.text)
        assertEquals(11, p2.cursor)

        val c1 = buf.commitUtterance(0, "Hello world.")
        assertEquals("Hello world.", c1.text)
        assertEquals(12, c1.cursor)
    }

    @Test
    fun `streams continuously across multiple utterances with smart spacing`() {
        val buf = LiveStreamBuffer()
        buf.anchor("Start.", 6, 6)

        val p1 = buf.updatePartial("second sentence")
        assertEquals("Start. second sentence", p1.text)

        val c1 = buf.commitUtterance(0, "Second sentence.")
        assertEquals("Start. Second sentence.", c1.text)

        val p2 = buf.updatePartial("third one")
        assertEquals("Start. Second sentence. third one", p2.text)

        val c2 = buf.commitUtterance(1, "Third one.")
        assertEquals("Start. Second sentence. Third one.", c2.text)
    }

    @Test
    fun `inserts in middle of existing text preserving suffix`() {
        val buf = LiveStreamBuffer()
        buf.anchor("Hello  world", 6, 6)

        val p1 = buf.updatePartial("beautiful")
        assertEquals("Hello beautiful world", p1.text)
        assertEquals(15, p1.cursor)

        val c1 = buf.commitUtterance(0, "beautiful")
        assertEquals("Hello beautiful world", c1.text)
    }

    @Test
    fun `late refinement replaces committed span when untouched`() {
        val buf = LiveStreamBuffer()
        buf.anchor("", 0, 0)
        val c0 = buf.commitUtterance(0, "i want six of them")
        assertEquals("i want six of them", c0.text)

        val replaced = buf.replaceUtterance(0, "I want 6 of them.", c0.text)
        assertEquals("I want 6 of them.", replaced?.text)
        assertEquals(17, replaced?.cursor)
    }

    @Test
    fun `late refinement aborts safely if user edited that span`() {
        val buf = LiveStreamBuffer()
        buf.anchor("", 0, 0)
        buf.commitUtterance(0, "hello world")

        val userEditedField = "hello universe!"
        val replaced = buf.replaceUtterance(0, "Hello world.", userEditedField)
        assertNull(replaced)
    }

    @Test
    fun `inserts at moved cursor without bringing back deleted words`() {
        val buf = LiveStreamBuffer()
        buf.anchor("Hello world.", 12, 12)
        buf.commitUtterance(0, "Good morning.")

        // User deletes "world. Good " and places cursor between "Hello " and "morning."
        buf.anchor("Hello morning.", 6, 6)
        val p1 = buf.updatePartial("beautiful")
        assertEquals("Hello beautiful morning.", p1.text)
        assertEquals(15, p1.cursor)

        val c1 = buf.commitUtterance(1, "beautiful")
        assertEquals("Hello beautiful morning.", c1.text)
        assertEquals(15, c1.cursor)
    }

    @Test
    fun `deleteLastUtterance removes only untouched last commit`() {
        val buf = LiveStreamBuffer()
        buf.anchor("", 0, 0)
        buf.commitUtterance(0, "First.")
        val c1 = buf.commitUtterance(1, "Second.")
        assertEquals("First. Second.", c1.text)

        val deleted = buf.deleteLastUtterance(c1.text)
        assertEquals("First.", deleted?.text)
        assertEquals(6, deleted?.cursor)
    }
}
