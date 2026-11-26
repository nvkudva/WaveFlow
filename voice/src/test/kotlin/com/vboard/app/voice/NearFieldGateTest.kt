package com.vboard.app.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NearFieldGateTest {

    @Test
    fun `attenuates distant quiet audio and passes near-field speech`() {
        val gate = NearFieldGate(SpeakerIsolationMode.BALANCED)
        val quietBackground = FloatArray(1600) { 0.008f }
        val nearSpeech = FloatArray(1600) { 0.12f }

        val bgResult = gate.process(quietBackground)
        assertFalse(bgResult.isNearSpeech)
        assertTrue(NearFieldGate.computeRms(bgResult.samples) < 0.001f)

        val nearResult = gate.process(nearSpeech)
        assertTrue(nearResult.isNearSpeech)
        assertEquals(0.12f, NearFieldGate.computeRms(nearResult.samples), 0.001f)
    }

    @Test
    fun `strict mode rejects moderate far-field chatter that balanced might accept`() {
        val strict = NearFieldGate(SpeakerIsolationMode.STRICT)
        val farChatter = FloatArray(1600) { 0.045f }
        val result = strict.process(farChatter)
        assertFalse(result.isNearSpeech)
        assertEquals(0f, NearFieldGate.computeRms(result.samples), 0.0001f)
    }

    @Test
    fun `voiceprint cosine similarity distinguishes matching vs orthogonal speakers`() {
        val userA = VoiceprintVerifier.l2Normalize(floatArrayOf(1f, 0.5f, 0.2f, -0.3f))
        val userASame = VoiceprintVerifier.l2Normalize(floatArrayOf(0.95f, 0.55f, 0.18f, -0.25f))
        val userBOther = VoiceprintVerifier.l2Normalize(floatArrayOf(-0.4f, 0.2f, 0.9f, 0.6f))

        val sameSim = VoiceprintVerifier.cosineSimilarity(userA, userASame)
        val otherSim = VoiceprintVerifier.cosineSimilarity(userA, userBOther)

        assertTrue(sameSim > 0.95f)
        assertTrue(otherSim < 0.2f)
    }
}
