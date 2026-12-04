package com.beside.core

import com.beside.core.quality.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

/** Fixed synthetic fixture definitions and limitations: evaluation/fixtures/quality-v0.1.md. */
class CaptureQualityTest {
    private val evaluator = CaptureQualityEvaluator()
    private fun plane(width: Int = 32, height: Int = 32, value: (Int, Int) -> Int): LumaPlane {
        val bytes = ByteArray(width * height) { value(it % width, it / width).toByte() }
        return LumaPlane(ByteBuffer.wrap(bytes), width, height, width, 1)
    }
    private fun checker(x: Int, y: Int) = if ((x + y) % 2 == 0) 80 else 176
    private fun assertUnknown(result: CaptureQualityAssessment) {
        assertEquals(QualityKnowledge.UNKNOWN, result.occlusion)
        assertEquals(QualityKnowledge.UNKNOWN, result.framing)
        assertEquals(QualityKnowledge.UNKNOWN, result.evidenceSufficiency)
    }

    @Test fun q01BlackHasDarkCandidateAndNoOcclusionClaim() {
        val result = evaluator.evaluate(plane { _, _ -> 0 })
        assertEquals(setOf(QualityFinding.MOSTLY_DARK, QualityFinding.LOW_SPATIAL_DETAIL), result.findings)
        assertEquals(1.0, result.metrics!!.darkFraction, 0.0)
        assertEquals(CoachingCandidate.REQUEST_BETTER_LIGHTING, result.coaching)
        assertUnknown(result)
    }

    @Test fun q02WhiteUsesUnsignedBytesAndBrightCandidate() {
        val result = evaluator.evaluate(plane { _, _ -> 255 })
        assertEquals(setOf(QualityFinding.MOSTLY_BRIGHT, QualityFinding.LOW_SPATIAL_DETAIL), result.findings)
        assertEquals(255.0, result.metrics!!.meanLuma, 0.0)
        assertEquals(1.0, result.metrics!!.brightFraction, 0.0)
        assertEquals(CoachingCandidate.REQUEST_LESS_GLARE, result.coaching)
        assertUnknown(result)
    }

    @Test fun q03SharpCheckerHasAnalyticMetricsButNeverAnAcceptedDecision() {
        val result = evaluator.evaluate(plane(value = ::checker))
        assertEquals(128.0, result.metrics!!.meanLuma, 0.0)
        assertEquals(147456.0, result.metrics!!.detailVariance, 0.0)
        assertTrue(result.findings.isEmpty())
        assertNull(result.coaching)
        assertEquals(CaptureQualityDecision.UNKNOWN, result.decision)
        assertUnknown(result)
    }

    @Test fun q04FixedPeriodicBoxBlurLosesDetailWithoutClaimingBlurCertainty() {
        val result = evaluator.evaluate(plane { x, y -> if ((x + y) % 2 == 0) 127 else 128 })
        assertEquals(16.0, result.metrics!!.detailVariance, 0.0)
        assertEquals(setOf(QualityFinding.LOW_SPATIAL_DETAIL), result.findings)
        assertEquals(CoachingCandidate.REQUEST_CLEARER_VIEW, result.coaching)
        assertEquals(CaptureQualityDecision.REJECTION_CANDIDATE, result.decision)
        assertUnknown(result)
    }

    @Test fun q05AndQ06FlatSurfaceAndCoveredLensAreIndistinguishable() {
        val flat = evaluator.evaluate(plane { _, _ -> 128 })
        val covered = evaluator.evaluate(plane { _, _ -> 128 })
        assertEquals(flat, covered)
        assertEquals(0.0, flat.metrics!!.detailVariance, 0.0)
        assertEquals(setOf(QualityFinding.LOW_SPATIAL_DETAIL), flat.findings)
        assertUnknown(flat)
    }

    @Test fun q07PartialOcclusionCannotBeCertifiedFromGlobalStatistics() {
        val result = evaluator.evaluate(plane { x, y -> if (x < 16) 128 else checker(x, y) })
        assertTrue(result.findings.isEmpty())
        assertUnknown(result)
    }

    @Test fun q08DetailedImageWithMissingTargetHasUnknownFraming() {
        val result = evaluator.evaluate(plane(value = ::checker))
        assertTrue(result.findings.isEmpty())
        assertUnknown(result)
    }

    @Test fun q09MixedDarkAndBrightIsNotClassifiedAsAdequateExposure() {
        val result = evaluator.evaluate(plane { x, _ -> if (x < 16) 0 else 255 })
        assertEquals(0.5, result.metrics!!.darkFraction, 0.0)
        assertEquals(0.5, result.metrics!!.brightFraction, 0.0)
        assertTrue(result.findings.isEmpty())
        assertEquals(CaptureQualityDecision.UNKNOWN, result.decision)
    }

    @Test fun paddedPixelStridedCroppedBufferHonorsPositionAndLimit() {
        val bytes = ByteBuffer.allocate(180)
        bytes.position(7)
        val offset = 7 + 20 + 2
        for (y in 0..3) for (x in 0..3) bytes.put(offset + y * 20 + x * 2, checker(x, y).toByte())
        bytes.limit(offset + 3 * 20 + 3 * 2 + 1)
        val before = bytes.position()
        val result = evaluator.evaluate(LumaPlane.cropped(bytes, 6, 6, 1, 1, 5, 5, 20, 2))
        assertEquals(128.0, result.metrics!!.meanLuma, 0.0)
        assertEquals(147456.0, result.metrics!!.detailVariance, 0.0)
        assertEquals(before, bytes.position())
    }

    @Test fun invalidCropsAndShortSourceRowsCannotReadAcrossRows() {
        val bytes = ByteBuffer.allocate(100)
        assertThrows(IllegalArgumentException::class.java) { LumaPlane.cropped(bytes, 6, 6, 2, 0, 5, 3, 3, 1) }
        assertThrows(IllegalArgumentException::class.java) { LumaPlane.cropped(bytes, 6, 6, -1, 0, 5, 3, 6, 1) }
        assertThrows(IllegalArgumentException::class.java) { LumaPlane.cropped(bytes, 6, 6, 0, 0, 7, 3, 6, 1) }
        assertThrows(IllegalArgumentException::class.java) { LumaPlane.cropped(bytes, 6, 6, 4, 0, 3, 3, 6, 1) }
    }

    @Test fun samplingHasBoundedMemoryForLargePlanes() {
        val result = evaluator.evaluate(plane(1920, 1080) { _, _ -> 128 })
        assertEquals(4096, result.metrics!!.sampleCount)
        assertEquals(64, result.metrics!!.gridWidth)
        assertEquals(64, result.metrics!!.gridHeight)
    }

    @Test fun truncatedOverlappingAndOverflowingLayoutsAreRejectedBeforeReading() {
        val bytes = ByteBuffer.allocate(32)
        assertThrows(IllegalArgumentException::class.java) { LumaPlane(bytes, 3, 3, 16, 1) }
        assertThrows(IllegalArgumentException::class.java) { LumaPlane(bytes, 3, 3, 2, 1) }
        assertThrows(IllegalArgumentException::class.java) { LumaPlane(bytes, 3, 3, Int.MAX_VALUE, Int.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { LumaPlane(bytes, 2, 3, 3, 1) }
        assertThrows(IllegalArgumentException::class.java) { LumaPlane(bytes, 3, 3, 3, 0) }
        bytes.position(1)
        assertThrows(IllegalArgumentException::class.java) { LumaPlane(bytes, 3, 3, 3, 1, 0) }
    }

    @Test fun experimentalPolicyRejectsNaNInfiniteAndUnboundedParameters() {
        assertThrows(IllegalArgumentException::class.java) { DevelopmentQualityPolicy(gridSide = 65) }
        assertThrows(IllegalArgumentException::class.java) { DevelopmentQualityPolicy(extremeFraction = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { DevelopmentQualityPolicy(minimumDetailVariance = Double.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { DevelopmentQualityPolicy(brightLuma = 32) }
        assertThrows(IllegalArgumentException::class.java) { DevelopmentQualityPolicy(sampleIntervalNs = 0) }
    }

    @Test fun unavailableMeasurementsDoNotOfferCoachingOrInventMetrics() {
        for (reason in listOf(QualityFinding.INVALID_LUMA, QualityFinding.UNSUPPORTED_FORMAT)) {
            val result = evaluator.unavailable(reason)
            assertNull(result.metrics)
            assertNull(result.coaching)
            assertEquals(setOf(reason), result.findings)
            assertUnknown(result)
        }
    }

    @Test fun exposureFractionAndLumaThresholdsHaveExplicitInclusiveBoundaries() {
        val atThreshold = evaluator.evaluate(plane(10, 10) { x, y -> if (y * 10 + x < 85) 32 else 128 })
        val belowThreshold = evaluator.evaluate(plane(10, 10) { x, y -> if (y * 10 + x < 84) 32 else 128 })
        assertTrue(QualityFinding.MOSTLY_DARK in atThreshold.findings)
        assertFalse(QualityFinding.MOSTLY_DARK in belowThreshold.findings)
        val bright = evaluator.evaluate(plane(10, 10) { x, y -> if (y * 10 + x < 85) 223 else 128 })
        assertTrue(QualityFinding.MOSTLY_BRIGHT in bright.findings)
    }

    @Test fun detailThresholdDoesNotRejectEqualityAndCannotEstablishUsability() {
        val result = CaptureQualityEvaluator(DevelopmentQualityPolicy(minimumDetailVariance = 16.0))
            .evaluate(plane { x, y -> if ((x + y) % 2 == 0) 127 else 128 })
        assertTrue(result.findings.isEmpty())
        assertEquals(CaptureQualityDecision.UNKNOWN, result.decision)
        assertUnknown(result)
    }

    @Test fun cadenceSkipsFramesWithoutBacklogAndRestartsOnlyOnExplicitReset() {
        val cadence = QualitySampleCadence(200_000_000)
        assertTrue(cadence.claim(0))
        assertFalse(cadence.claim(199_999_999))
        assertTrue(cadence.claim(200_000_000))
        assertFalse(cadence.claim(200_000_000))
        assertFalse(cadence.claim(1))
        assertTrue(cadence.claim(2_000_000_000))
        cadence.reset()
        assertTrue(cadence.claim(1))
    }
}
