package com.vboard.app.voice

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.File
import kotlin.math.sqrt

/**
 * On-device personal voiceprint enrollment and speaker verification backed by
 * sherpa-onnx's [SpeakerEmbeddingExtractor] (NeMo SpeakerNet).
 *
 * When the user enrolls their voice, utterances longer than [MIN_VERIFY_SAMPLES]
 * are compared against the saved normalized voiceprint embedding before ASR
 * commits text, rejecting background speakers even if they are nearby.
 */
class VoiceprintVerifier(private val context: Context) {

    data class VerifyResult(
        val accepted: Boolean,
        val similarity: Float,
        val skippedReason: String? = null,
    )

    private val lock = Any()
    private var extractor: SpeakerEmbeddingExtractor? = null
    private var loadedModelPath: String? = null
    private var cachedProfile: FloatArray? = null

    private val profileFile: File
        get() = File(context.filesDir, PROFILE_FILENAME)

    fun isEnrolled(): Boolean = loadProfile() != null

    fun loadProfile(): FloatArray? = synchronized(lock) {
        cachedProfile?.let { return it }
        val file = profileFile
        if (!file.exists()) return null
        val parsed = runCatching {
            file.readText()
                .trim()
                .split(',')
                .filter { it.isNotEmpty() }
                .map { it.toFloat() }
                .toFloatArray()
        }.getOrNull()
        if (parsed == null || parsed.isEmpty()) return null
        cachedProfile = l2Normalize(parsed)
        cachedProfile
    }

    fun saveProfile(embeddings: List<FloatArray>): Boolean = synchronized(lock) {
        val avg = averageNormalized(embeddings) ?: return false
        val encoded = avg.joinToString(",") { it.toString() }
        runCatching {
            profileFile.writeText(encoded)
            cachedProfile = avg
            true
        }.getOrElse { err ->
            Log.e(TAG, "Failed to save voiceprint profile", err)
            false
        }
    }

    fun clearProfile() = synchronized(lock) {
        cachedProfile = null
        runCatching { profileFile.delete() }
    }

    fun extractEmbedding(modelPath: String, samples: FloatArray): FloatArray? = synchronized(lock) {
        if (samples.size < MIN_EMBEDDING_SAMPLES) return null
        val ext = ensureExtractor(modelPath) ?: return null
        val stream = ext.createStream()
        return try {
            stream.acceptWaveform(samples, AudioCapture.SAMPLE_RATE)
            stream.inputFinished()
            if (!ext.isReady(stream)) return null
            val raw = ext.compute(stream)
            if (raw.isEmpty()) null else l2Normalize(raw)
        } catch (t: Throwable) {
            Log.e(TAG, "Speaker embedding extraction failed", t)
            null
        } finally {
            runCatching { stream.release() }
        }
    }

    fun enrollFromAudio(modelPath: String, samples: FloatArray): Boolean {
        val embedding = extractEmbedding(modelPath, samples) ?: return false
        return saveProfile(listOf(embedding))
    }

    /** Records [durationChunks] x 100ms of near-field audio on the calling background thread and enrolls it. */
    fun recordAndEnroll(modelPath: String, durationChunks: Int = 40): Boolean {
        val capture = AudioCapture()
        val chunks = ArrayList<FloatArray>(durationChunks)
        var totalSamples = 0
        return try {
            capture.start(nearFieldIsolation = true)
            repeat(durationChunks) {
                when (val read = capture.read()) {
                    is AudioCapture.Read.Chunk -> {
                        chunks.add(read.samples)
                        totalSamples += read.samples.size
                    }
                    else -> return@repeat
                }
            }
            val combined = FloatArray(totalSamples)
            var offset = 0
            for (c in chunks) {
                c.copyInto(combined, destinationOffset = offset)
                offset += c.size
            }
            enrollFromAudio(modelPath, combined)
        } catch (t: Throwable) {
            Log.e(TAG, "Voiceprint enrollment capture failed", t)
            false
        } finally {
            capture.requestStop()
            capture.release()
        }
    }

    fun verify(
        modelPath: String,
        samples: FloatArray,
        mode: SpeakerIsolationMode,
    ): VerifyResult {
        val profile = loadProfile()
            ?: return VerifyResult(accepted = true, similarity = 1f, skippedReason = "not_enrolled")
        if (samples.size < MIN_VERIFY_SAMPLES) {
            // Very short single words ("yes", "ok") have noisy embeddings; never false-reject them.
            return VerifyResult(accepted = true, similarity = 1f, skippedReason = "too_short")
        }
        val candidate = extractEmbedding(modelPath, samples)
            ?: return VerifyResult(accepted = true, similarity = 1f, skippedReason = "extract_failed")
        val sim = cosineSimilarity(profile, candidate)
        val threshold = when (mode) {
            SpeakerIsolationMode.STRICT -> STRICT_THRESHOLD
            SpeakerIsolationMode.BALANCED -> BALANCED_THRESHOLD
            SpeakerIsolationMode.OFF -> 0f
        }
        return VerifyResult(accepted = sim >= threshold, similarity = sim)
    }

    fun release() = synchronized(lock) {
        runCatching { extractor?.release() }
        extractor = null
        loadedModelPath = null
    }

    private fun ensureExtractor(modelPath: String): SpeakerEmbeddingExtractor? {
        if (extractor != null && loadedModelPath == modelPath) return extractor
        runCatching { extractor?.release() }
        extractor = null
        loadedModelPath = null
        if (!File(modelPath).exists()) return null
        return runCatching {
            val config = SpeakerEmbeddingExtractorConfig(
                model = modelPath,
                numThreads = 2,
                debug = false,
                provider = "cpu",
            )
            SpeakerEmbeddingExtractor(null, config).also {
                extractor = it
                loadedModelPath = modelPath
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to load SpeakerEmbeddingExtractor", err)
        }.getOrNull()
    }

    companion object {
        private const val TAG = "VoiceprintVerifier"
        private const val PROFILE_FILENAME = "waveflow_voiceprint.vec"
        private const val MIN_EMBEDDING_SAMPLES = 6_400 // 0.4s at 16kHz
        private const val MIN_VERIFY_SAMPLES = 7_200 // 0.45s at 16kHz
        const val BALANCED_THRESHOLD = 0.50f
        const val STRICT_THRESHOLD = 0.60f

        fun l2Normalize(vec: FloatArray): FloatArray {
            var sumSq = 0.0
            for (v in vec) sumSq += v * v
            val norm = sqrt(sumSq).toFloat()
            if (norm <= 1e-8f) return vec.copyOf()
            return FloatArray(vec.size) { i -> vec[i] / norm }
        }

        fun averageNormalized(embeddings: List<FloatArray>): FloatArray? {
            val valid = embeddings.filter { it.isNotEmpty() }
            if (valid.isEmpty()) return null
            val dim = valid.first().size
            if (valid.any { it.size != dim }) return null
            val sum = FloatArray(dim)
            for (emb in valid) {
                val normed = l2Normalize(emb)
                for (i in 0 until dim) sum[i] += normed[i]
            }
            return l2Normalize(sum)
        }

        fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || a.size != b.size) return 0f
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            for (i in a.indices) {
                dot += a[i] * b[i]
                na += a[i] * a[i]
                nb += b[i] * b[i]
            }
            val denom = sqrt(na * nb)
            return if (denom <= 1e-8) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
        }
    }
}
