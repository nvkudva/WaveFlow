package com.waveflow.app.fix

import com.vboard.core.correct.FixStatus
import com.vboard.core.correct.SmartOutput
import com.vboard.core.correct.SmartRefiner
import com.vboard.core.correct.SmartTier
import com.vboard.core.correct.TextFixer
import com.vboard.core.text.FieldKind
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContinuousAiFixPipelineTest {

    private val fixer = TextFixer()

    @Test
    fun `rules-only pass cleans spacing, casing, and terminal punctuation`() = runTest {
        val result = fixer.fix(
            text = "i went to the store  yesterday and bought  apples",
            fieldKind = FieldKind.TEXT,
            refiner = null,
        )
        assertEquals(FixStatus.APPLIED, result.status)
        assertEquals(SmartTier.NOT_INSTALLED, result.smart)
        assertEquals("I went to the store yesterday and bought apples.", result.correctedText())
    }

    @Test
    fun `smart local LLM refiner upgrades text when accepted by validator`() = runTest {
        val fakeLocalLlm = SmartRefiner { _ ->
            SmartOutput.of("I committed 2 branches to the repo.")
        }
        val result = fixer.fix(
            text = "i comitted two branches to the ripo",
            fieldKind = FieldKind.TEXT,
            refiner = fakeLocalLlm,
        )
        assertEquals(FixStatus.APPLIED, result.status)
        assertEquals(SmartTier.APPLIED, result.smart)
        assertEquals("I committed 2 branches to the repo.", result.correctedText())
    }

    @Test
    fun `password fields are always refused`() = runTest {
        val result = fixer.fix(
            text = "mySecretPass123",
            fieldKind = FieldKind.PASSWORD,
            refiner = null,
        )
        assertEquals(FixStatus.REFUSED, result.status)
        assertEquals("mySecretPass123", result.correctedText())
    }

    @Test
    fun `mapCursor preserves cursor before, after, and at end of edited span`() {
        // Cursor before changed tail stays at exact index
        assertEquals(
            5,
            ContinuousAiFixController.mapCursor(
                oldText = "Hello world. second line",
                newText = "Hello world. Second line.",
                oldCursor = 5,
            ),
        )
        // Cursor after changed prefix keeps exact distance from end
        assertEquals(
            13,
            ContinuousAiFixController.mapCursor(
                oldText = "Helo world. Second line.",
                newText = "Hello world. Second line.",
                oldCursor = 12,
            ),
        )
        // Cursor at end stays at new end
        assertEquals(
            12,
            ContinuousAiFixController.mapCursor(
                oldText = "hello world",
                newText = "Hello world.",
                oldCursor = 11,
            ),
        )
    }
}
