package com.waveflow.app.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SmartFormatterTest {

    @Test
    fun `formats spoken ordinal list into numbered points`() {
        val input = "Here are the steps first buy milk, second call mom, third send the email."
        val formatted = SmartFormatter.format(input)
        assertEquals(
            "Here are the steps:\n1. Buy milk\n2. Call mom\n3. Send the email",
            formatted,
        )
    }

    @Test
    fun `formats spoken bullet markers into dash bullets`() {
        val input = "Shopping list bullet apples bullet oat milk bullet coffee"
        val formatted = SmartFormatter.format(input)
        assertEquals(
            "Shopping list:\n- Apples\n- Oat milk\n- Coffee",
            formatted,
        )
    }

    @Test
    fun `does not touch normal single-ordinal sentences`() {
        val input = "First we should grab lunch."
        assertEquals(input, SmartFormatter.format(input))
    }

    @Test
    fun `splits long multi-topic dictation into paragraphs`() {
        val input = "We finished the Android build and verified all unit tests on the emulator. " +
            "The floating pill renders smoothly on top of other apps without stealing input focus. " +
            "Also, we should test battery usage during a ten minute continuous dictation session tomorrow morning."
        val formatted = SmartFormatter.format(input)
        assertEquals(
            "We finished the Android build and verified all unit tests on the emulator. " +
                "The floating pill renders smoothly on top of other apps without stealing input focus.\n\n" +
                "Also, we should test battery usage during a 10 minute continuous dictation session tomorrow morning.",
            formatted,
        )
    }

    @Test
    fun `formats email greeting and sign-off in Gmail`() {
        val input = "Hi Sarah, can we move the design review to Thursday at 3 PM? Thanks, Vijay."
        val formatted = SmartFormatter.format(input, packageName = "com.google.android.gm")
        assertEquals(
            "Hi Sarah,\n\nCan we move the design review to Thursday at 3 PM?\n\nThanks,\nVijay",
            formatted,
        )
    }

    @Test
    fun `keeps short chat messages casual in WhatsApp`() {
        val input = "On my way right now."
        val formatted = SmartFormatter.format(input, packageName = "com.whatsapp")
        assertEquals("On my way right now", formatted)
    }

    @Test
    fun `formats implicit options and for-example parallel sentences like Wispr Flow`() {
        val input = "Build a call button that should give three options: Call Now, WhatsApp, and Email button. " +
            "Clicking on each should work per device. For example, the call button should go to the dialer. " +
            "The WhatsApp button should open in WhatsApp. The email button should open the user's default email. " +
            "Let me know what you think before building."
        val formatted = SmartFormatter.format(input)
        assertEquals(
            "Build a call button that should give three options:\n" +
                "- Call Now\n" +
                "- WhatsApp\n" +
                "- Email button\n\n" +
                "Clicking on each should work per device. For example:\n" +
                "- The call button should go to the dialer.\n" +
                "- The WhatsApp button should open in WhatsApp.\n" +
                "- The email button should open the user's default email.\n\n" +
                "Let me know what you think before building.",
            formatted,
        )
    }

    @Test
    fun `applies personal dictionary replacements and casing`() {
        val entries = listOf(
            DictionaryEntry("wave flow", "WaveFlow"),
            DictionaryEntry("supabase", "Supabase"),
        )
        val input = "I built wave flow with supabase integration."
        val formatted = SmartFormatter.format(
            input,
            options = FormatOptions(dictionary = entries),
        )
        assertEquals("I built WaveFlow with Supabase integration.", formatted)
    }

    @Test
    fun `formats colon-introduced and phrase-introduced inline lists automatically`() {
        val colonInput = "Action items: fix login, update docs, and ship build."
        assertEquals(
            "Action items:\n- Fix login\n- Update docs\n- Ship build",
            SmartFormatter.format(colonInput),
        )

        val phraseInput = "We support integrations such as Slack, Notion, and Linear."
        assertEquals(
            "We support integrations such as:\n- Slack\n- Notion\n- Linear",
            SmartFormatter.format(phraseInput),
        )
    }

    @Test
    fun `formats inline step lists and spoken email addresses`() {
        val steps = "Setup guide step 1 open settings, step 2 enable mic, step 3 start talking."
        assertEquals(
            "Setup guide:\n1. Open settings\n2. Enable mic\n3. Start talking",
            SmartFormatter.format(steps),
        )

        val email = "Send the invoice to john dot doe at gmail dot com please."
        assertEquals(
            "Send the invoice to john.doe@gmail.com please.",
            SmartFormatter.format(email),
        )
    }

    @Test
    fun `converts spoken numbers to digits while preserving small prose words`() {
        assertEquals("32", SmartFormatter.format("Thirty-two"))
        assertEquals("32.", SmartFormatter.format("Thirty-two."))
        assertEquals("I have 32 items.", SmartFormatter.format("I have thirty two items."))
        assertEquals("Total is 254 and 1250.", SmartFormatter.format("Total is two hundred and fifty-four and one thousand two hundred fifty."))
        assertEquals("Discount is 5% or 3.5%.", SmartFormatter.format("Discount is five percent or three point five percent."))
        assertEquals("5", SmartFormatter.format("five"))
        assertEquals("It costs $20 at 3:30 PM", SmartFormatter.format("It costs twenty dollars at three thirty pm"))
        assertEquals("One more thing, I have three options.", SmartFormatter.format("One more thing, I have three options."))
        assertEquals("He is twenty-something.", SmartFormatter.format("He is twenty-something."))
    }
}
