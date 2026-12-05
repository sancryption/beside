package com.beside.android

import com.beside.android.camera.DetectorModel
import com.beside.android.camera.normalizeOrtScoreEndpoints
import org.junit.Assert.*
import org.junit.Test

class OnnxScoreBoundaryTest {
    @Test fun onlyActivationEndpointsWithinRoundoffAreAdjusted() {
        val artifact = DetectorModel.YOLOX.artifact
        val output = FloatArray(artifact.rows * artifact.columns)
        output[0] = -Math.ulp(1f) // x geometry must remain unchanged.
        output[4] = -Math.ulp(1f)
        output[5] = 1f + Math.ulp(1f)
        output[6] = -.01f
        output[7] = Float.NaN
        assertEquals(2, normalizeOrtScoreEndpoints(output, artifact))
        assertEquals(-Math.ulp(1f), output[0], 0f)
        assertEquals(0f, output[4], 0f)
        assertEquals(1f, output[5], 0f)
        assertEquals(-.01f, output[6], 0f)
        assertTrue(output[7].isNaN())
    }

    @Test fun nanodetDistanceLogitsAreNeverTreatedAsScores() {
        val artifact = DetectorModel.NANODET.artifact
        val output = FloatArray(artifact.rows * artifact.columns)
        output[79] = -Math.ulp(1f)
        output[80] = -Math.ulp(1f)
        assertEquals(1, normalizeOrtScoreEndpoints(output, artifact))
        assertEquals(0f, output[79], 0f)
        assertEquals(-Math.ulp(1f), output[80], 0f)
    }
}
