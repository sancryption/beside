package com.beside.core.quality

import java.nio.ByteBuffer

/** Callback-scoped read-only view. The owner must keep the underlying frame alive during evaluation. */
class LumaPlane(
    buffer: ByteBuffer,
    val width: Int,
    val height: Int,
    private val rowStride: Int,
    private val pixelStride: Int,
    private val offset: Int = buffer.position(),
) {
    private val bytes = buffer.asReadOnlyBuffer()

    init {
        require(width in 3..32768 && height in 3..32768) { "Unsupported luma dimensions" }
        require(pixelStride > 0 && rowStride > 0 && offset >= buffer.position()) { "Invalid luma layout" }
        require((width - 1L) * pixelStride + 1 <= rowStride) { "Overlapping luma rows" }
        val last = offset.toLong() + (height - 1L) * rowStride + (width - 1L) * pixelStride
        require(last < buffer.limit()) { "Truncated luma plane" }
    }

    internal fun sample(x: Int, y: Int): Int =
        bytes.get((offset.toLong() + y.toLong() * rowStride + x.toLong() * pixelStride).toInt()).toInt() and 255

    companion object {
        /** Crop coordinates are in the source Y plane, before display rotation. */
        fun cropped(buffer: ByteBuffer, imageWidth: Int, imageHeight: Int,
                    left: Int, top: Int, right: Int, bottom: Int, rowStride: Int, pixelStride: Int): LumaPlane {
            require(imageWidth in 3..32768 && imageHeight in 3..32768)
            require(left >= 0 && top >= 0 && right <= imageWidth && bottom <= imageHeight)
            require(right > left && bottom > top)
            require(pixelStride > 0 && rowStride.toLong() >= (imageWidth - 1L) * pixelStride + 1)
            val offset = buffer.position().toLong() + top.toLong() * rowStride + left.toLong() * pixelStride
            require(offset in 0..Int.MAX_VALUE.toLong())
            return LumaPlane(buffer, right - left, bottom - top, rowStride, pixelStride, offset.toInt())
        }
    }
}

/** Versioned development heuristics, NOT calibrated capture/evidence acceptance policy. */
data class DevelopmentQualityPolicy(
    val gridSide: Int = 64,
    val darkLuma: Int = 32,
    val brightLuma: Int = 223,
    val extremeFraction: Double = 0.85,
    val minimumDetailVariance: Double = 100.0,
    val sampleIntervalNs: Long = 200_000_000L,
) {
    val version: String get() = "qlt-development-0.1.0"
    init {
        require(gridSide in 3..64)
        require(darkLuma in 0..254 && brightLuma in (darkLuma + 1)..255)
        require(extremeFraction.isFinite() && extremeFraction > 0.5 && extremeFraction <= 1.0)
        require(minimumDetailVariance.isFinite() && minimumDetailVariance >= 0.0)
        require(sampleIntervalNs in 100_000_000L..1_000_000_000L)
    }
}

enum class QualityFinding { MOSTLY_DARK, MOSTLY_BRIGHT, LOW_SPATIAL_DETAIL, INVALID_LUMA, UNSUPPORTED_FORMAT }
enum class CoachingCandidate { REQUEST_BETTER_LIGHTING, REQUEST_LESS_GLARE, REQUEST_CLEARER_VIEW }
enum class QualityKnowledge { UNKNOWN }
enum class CaptureQualityDecision { REJECTION_CANDIDATE, UNKNOWN }

data class LumaMetrics(
    val sampleCount: Int,
    val gridWidth: Int,
    val gridHeight: Int,
    val meanLuma: Double,
    val darkFraction: Double,
    val brightFraction: Double,
    val detailVariance: Double,
)

/** Candidate data only: absence of defects never establishes usability or predicate sufficiency. */
data class CaptureQualityAssessment(
    val policy: DevelopmentQualityPolicy,
    val metrics: LumaMetrics?,
    val findings: Set<QualityFinding>,
    val coaching: CoachingCandidate?,
) {
    val decision: CaptureQualityDecision get() =
        if (findings.isEmpty()) CaptureQualityDecision.UNKNOWN else CaptureQualityDecision.REJECTION_CANDIDATE
    val occlusion: QualityKnowledge get() = QualityKnowledge.UNKNOWN
    val framing: QualityKnowledge get() = QualityKnowledge.UNKNOWN
    val evidenceSufficiency: QualityKnowledge get() = QualityKnowledge.UNKNOWN
}

class CaptureQualityEvaluator(val policy: DevelopmentQualityPolicy = DevelopmentQualityPolicy()) {
    fun unavailable(reason: QualityFinding): CaptureQualityAssessment {
        require(reason == QualityFinding.INVALID_LUMA || reason == QualityFinding.UNSUPPORTED_FORMAT)
        return CaptureQualityAssessment(policy, null, setOf(reason), null)
    }

    fun evaluate(plane: LumaPlane): CaptureQualityAssessment {
        val width = minOf(plane.width, policy.gridSide)
        val height = minOf(plane.height, policy.gridSide)
        // At most 4096 scalar samples, local to this call. No frame or buffer is retained in results.
        val samples = IntArray(width * height)
        var total = 0L
        var dark = 0
        var bright = 0
        for (y in 0 until height) for (x in 0 until width) {
            val value = plane.sample(x * (plane.width - 1) / (width - 1), y * (plane.height - 1) / (height - 1))
            samples[y * width + x] = value
            total += value
            if (value <= policy.darkLuma) dark++
            if (value >= policy.brightLuma) bright++
        }
        var laplacianSum = 0.0
        var laplacianSquares = 0.0
        for (y in 1 until height - 1) for (x in 1 until width - 1) {
            val at = y * width + x
            val laplacian = samples[at - 1] + samples[at + 1] + samples[at - width] +
                samples[at + width] - 4 * samples[at]
            laplacianSum += laplacian
            laplacianSquares += laplacian.toDouble() * laplacian
        }
        val interior = (width - 2) * (height - 2)
        val meanLaplacian = laplacianSum / interior
        val metrics = LumaMetrics(samples.size, width, height, total.toDouble() / samples.size,
            dark.toDouble() / samples.size, bright.toDouble() / samples.size,
            maxOf(0.0, laplacianSquares / interior - meanLaplacian * meanLaplacian))
        val findings = buildSet {
            if (metrics.darkFraction >= policy.extremeFraction) add(QualityFinding.MOSTLY_DARK)
            if (metrics.brightFraction >= policy.extremeFraction) add(QualityFinding.MOSTLY_BRIGHT)
            if (metrics.detailVariance < policy.minimumDetailVariance) add(QualityFinding.LOW_SPATIAL_DETAIL)
        }
        // One candidate, with deterministic priority. Only a future communication gate may authorize output.
        val coaching = when {
            QualityFinding.MOSTLY_DARK in findings -> CoachingCandidate.REQUEST_BETTER_LIGHTING
            QualityFinding.MOSTLY_BRIGHT in findings -> CoachingCandidate.REQUEST_LESS_GLARE
            QualityFinding.LOW_SPATIAL_DETAIL in findings -> CoachingCandidate.REQUEST_CLEARER_VIEW
            else -> null
        }
        return CaptureQualityAssessment(policy, metrics, findings, coaching)
    }
}

/** Process-elapsed sampling only. Sensor timestamps are never compared with this clock. */
class QualitySampleCadence(private val intervalNs: Long) {
    private var lastSampleNs: Long? = null
    init { require(intervalNs in 100_000_000L..1_000_000_000L) }
    fun claim(nowNs: Long): Boolean {
        require(nowNs >= 0)
        val last = lastSampleNs
        if (last != null && (nowNs < last || nowNs - last < intervalNs)) return false
        lastSampleNs = nowNs
        return true
    }
    fun reset() { lastSampleNs = null }
}
