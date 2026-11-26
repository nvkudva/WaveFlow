package com.vboard.app.voice

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Controls how aggressively WaveFlow isolates a nearby speaker from distant
 * background voices and room noise.
 */
enum class SpeakerIsolationMode(
    val id: String,
    val label: String,
    val description: String,
) {
    OFF(
        id = "off",
        label = "Off",
        description = "No distance filtering — picks up soft whispers and distant audio.",
    ),
    BALANCED(
        id = "balanced",
        label = "Balanced",
        description = "Hardware beamforming, auto-gain off, and adaptive near-field gate.",
    ),
    STRICT(
        id = "strict",
        label = "Strict",
        description = "Strong near-field gate for noisy rooms and nearby conversations.",
    );

    companion object {
        fun fromId(id: String?): SpeakerIsolationMode =
            entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

/**
 * Adaptive near-field speech gate for 16kHz PCM audio chunks (~100ms each).
 *
 * Nearby speech (15-40 cm from the phone mic) arrives significantly louder than
 * background conversations 2-4 m away. With hardware AGC turned off, tracking
 * the ambient noise floor lets us attenuate far-field chatter while keeping
 * natural word endings via a short hangover window.
 */
class NearFieldGate(
    private var mode: SpeakerIsolationMode = SpeakerIsolationMode.BALANCED,
) {
    data class GateOutcome(
        val samples: FloatArray,
        val isNearSpeech: Boolean,
        val rms: Float,
    )

    private var noiseFloorRms: Float = INITIAL_NOISE_FLOOR
    private var hangoverChunks: Int = 0

    fun setMode(newMode: SpeakerIsolationMode) {
        mode = newMode
    }

    fun reset() {
        noiseFloorRms = INITIAL_NOISE_FLOOR
        hangoverChunks = 0
    }

    fun process(samples: FloatArray): GateOutcome {
        val rms = computeRms(samples)
        if (mode == SpeakerIsolationMode.OFF) {
            return GateOutcome(samples = samples, isNearSpeech = rms >= 0.015f, rms = rms)
        }

        val minNearRms = when (mode) {
            SpeakerIsolationMode.BALANCED -> BALANCED_MIN_RMS
            SpeakerIsolationMode.STRICT -> STRICT_MIN_RMS
            SpeakerIsolationMode.OFF -> 0f
        }
        val snrMultiplier = when (mode) {
            SpeakerIsolationMode.BALANCED -> BALANCED_SNR_RATIO
            SpeakerIsolationMode.STRICT -> STRICT_SNR_RATIO
            SpeakerIsolationMode.OFF -> 1f
        }
        val maxHangover = when (mode) {
            SpeakerIsolationMode.BALANCED -> BALANCED_HANGOVER_CHUNKS
            SpeakerIsolationMode.STRICT -> STRICT_HANGOVER_CHUNKS
            SpeakerIsolationMode.OFF -> 0
        }

        val dynamicThreshold = max(minNearRms, noiseFloorRms * snrMultiplier)
        val isLoudEnough = rms >= dynamicThreshold

        if (isLoudEnough) {
            hangoverChunks = maxHangover
            return GateOutcome(samples = samples, isNearSpeech = true, rms = rms)
        }

        // Update noise floor slowly only during non-near-speech frames so loud
        // near-field speech never drags the floor upward.
        noiseFloorRms = (noiseFloorRms * (1f - NOISE_FLOOR_ALPHA) + rms * NOISE_FLOOR_ALPHA)
            .coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)

        if (hangoverChunks > 0) {
            hangoverChunks--
            return GateOutcome(samples = samples, isNearSpeech = false, rms = rms)
        }

        val attenuated = FloatArray(samples.size) // pure silence so ASR never decodes faint distant speech
        return GateOutcome(samples = attenuated, isNearSpeech = false, rms = rms)
    }

    companion object {
        private const val INITIAL_NOISE_FLOOR = 0.008f
        private const val MIN_NOISE_FLOOR = 0.003f
        private const val MAX_NOISE_FLOOR = 0.055f
        private const val NOISE_FLOOR_ALPHA = 0.12f

        private const val BALANCED_MIN_RMS = 0.035f
        private const val BALANCED_SNR_RATIO = 3.2f
        private const val BALANCED_HANGOVER_CHUNKS = 3 // 300ms

        private const val STRICT_MIN_RMS = 0.058f
        private const val STRICT_SNR_RATIO = 4.2f
        private const val STRICT_HANGOVER_CHUNKS = 2 // 200ms

        fun computeRms(samples: FloatArray): Float {
            if (samples.isEmpty()) return 0f
            var sum = 0.0
            for (s in samples) sum += s * s
            return sqrt(sum / samples.size).toFloat()
        }
    }
}
