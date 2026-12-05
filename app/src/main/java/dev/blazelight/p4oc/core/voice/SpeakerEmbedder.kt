package dev.blazelight.p4oc.core.voice

import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.Closeable
import kotlin.math.sqrt

/**
 * Computes a speaker embedding for a stretch of 16 kHz mono audio, so an utterance can be compared
 * with the enrolled voice and other people in the car can be filtered out.
 */
@Suppress("TooGenericExceptionCaught", "SwallowedException")
class SpeakerEmbedder(modelFile: java.io.File) : Closeable {

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val NUM_THREADS = 1
        const val MIN_SAMPLES = SAMPLE_RATE / 2
    }

    private val extractor = SpeakerEmbeddingExtractor(
        null,
        SpeakerEmbeddingExtractorConfig(
            model = modelFile.absolutePath,
            numThreads = NUM_THREADS,
            debug = false,
            provider = "cpu",
        ),
    )

    /** Null when the audio is too short for a reliable embedding. */
    @Suppress("ReturnCount")
    fun embed(samples: FloatArray): FloatArray? {
        if (samples.size < MIN_SAMPLES) return null
        val stream = extractor.createStream()
        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            stream.inputFinished()
            if (!extractor.isReady(stream)) return null
            extractor.compute(stream).takeIf { it.isNotEmpty() }
        } catch (error: Exception) {
            null
        } finally {
            runCatching { stream.release() }
        }
    }

    override fun close() {
        runCatching { extractor.release() }
    }
}

/** Compares embeddings; kept separate so the decision is unit-testable. */
object SpeakerGate {

    /** Cosine similarity in [-1, 1]. */
    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denominator = sqrt(normA) * sqrt(normB)
        return if (denominator == 0f) 0f else dot / denominator
    }

    /**
     * True when [candidate] sounds like the enrolled [profile].
     *
     * [tolerance] widens the accept band below [threshold]: only a clearly different voice is
     * rejected, because a false rejection makes voice mode unusable while a false accept merely lets
     * another person's request through once.
     */
    @Suppress("ReturnCount")
    fun isSameSpeaker(
        profile: FloatArray?,
        candidate: FloatArray?,
        threshold: Float,
        tolerance: Float = DEFAULT_TOLERANCE,
    ): Boolean {
        if (profile == null || profile.isEmpty()) return true
        if (candidate == null || candidate.isEmpty()) return false
        return similarity(profile, candidate) >= (threshold - tolerance)
    }

    const val DEFAULT_TOLERANCE = 0.15f
}
