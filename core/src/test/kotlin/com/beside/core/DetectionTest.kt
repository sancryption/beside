package com.beside.core

import com.beside.core.detection.*
import com.beside.core.safety.CaptureToken
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ln
import java.io.File

class DetectionTest {
    private val token = CaptureToken("det-test", 1, 1)
    // Sensor time deliberately exceeds process deadline: different domains must never be compared.
    private val observation = DetectionObservation("obs-1", token, 0, 100, 999999, "sensor-test")
    private var now = 1L
    private var allowed = true
    private fun artifact(encoding: DetectorEncoding = DetectorEncoding.YOLOX_GRID, classes: Int = 2) =
        DetectorArtifact("test-only", "a".repeat(64), "test-runtime", encoding, 32, classes)
    private fun adapter(a: DetectorArtifact, policy: DetectionPolicy = DetectionPolicy(0.25f, 0.5f, 100, 20)) =
        CandidateDetectorAdapter(a, policy, { now }, { allowed && it == token })
    private val mapping = DetectionImageMapping(32, 32, 32, true)
    private fun output(a: DetectorArtifact) = FloatArray(a.rows * a.columns)
    private fun putYolo(data: FloatArray, a: DetectorArtifact, row: Int = 5, cls: Int = 0, score: Float = 0.8f) {
        val base = row * a.columns
        data[base] = 1f; data[base + 1] = 1f
        data[base + 2] = ln(2f); data[base + 3] = ln(2f)
        data[base + 4] = 0.5f; data[base + 5 + cls] = score
    }
    private fun candidates(r: DetectionResult) = r as DetectionResult.Candidates
    private fun rejected(reason: DetectionFailure, result: DetectionResult) = assertEquals(DetectionResult.Rejected(reason), result)

    @Test fun yoloGridDecodesObjectnessTimesClassAndRetainsProvenance() {
        val a = artifact(); val data = output(a); putYolo(data, a)
        val result = candidates(adapter(a).decode(data, observation, mapping))
        val d = result.detections.single()
        assertEquals(0.4f, d.scoreRaw, 0f)
        assertEquals(0.25, d.box.left, 0.000001)
        assertEquals(0.75, d.box.bottom, 0.000001)
        assertEquals(observation, result.observation)
        assertEquals(a, result.artifact)
        assertEquals(5, d.tensorRow)
        data.fill(0f)
        assertEquals(0.4f, result.detections.single().scoreRaw, 0f)
    }

    @Test fun nanoDflUsesStableSoftmaxStrideAndNoSecondSigmoid() {
        val a = artifact(DetectorEncoding.NANODET_PLUS_DFL)
        val data = output(a); val base = 5 * a.columns
        data[base] = 0.8f
        for (edge in 0..3) for (bin in 0..7) data[base + 2 + edge * 8 + bin] = if (bin == 1) 1000f else -1000f
        val result = candidates(adapter(a).decode(data, observation, mapping.copy(topLeftLetterbox = false)))
        val d = result.detections.single()
        assertEquals(0.8f, d.scoreRaw, 0f)
        assertEquals(ImageBox(0.0, 0.0, 0.5, 0.5), d.box)
    }

    @Test fun nanoHasCeilingGridForStride64AndUniformDistributionMean() {
        val a = artifact(DetectorEncoding.NANODET_PLUS_DFL)
        assertEquals(22, a.rows)
        val data = output(a); data[21 * a.columns] = 0.5f
        val r = candidates(adapter(a).decode(data, observation, mapping.copy(topLeftLetterbox = false)))
        assertEquals(ImageBox(0.0, 0.0, 1.0, 1.0), r.detections.single().box)
    }

    @Test fun classAwareNmsKeepsCompetingClassesAndSuppressesDuplicateBox() {
        val a = artifact(); val data = output(a)
        putYolo(data, a)
        data[5 * a.columns + 6] = 0.8f
        putYolo(data, a, 6)
        data[6 * a.columns] = 0f // row 6 x=2 gives the same center as row 5 x=1 + offset 1.
        val r = candidates(adapter(a).decode(data, observation, mapping))
        assertEquals(listOf(0, 1), r.detections.map { it.classIndex })
        assertTrue(r.detections.all { it.tensorRow == 5 })
    }

    @Test fun expandedYoloeKeepsHighClassIdsAndDropsNearTiesWithoutChangingRawScores() {
        val a = artifact(DetectorEncoding.YOLOE_XYWH, classes = 352)
        val data = output(a)
        for (row in 0 until a.rows) {
            val base = row * a.columns
            data[base] = if (row == 0) 8f else 24f
            data[base + 1] = 8f
            data[base + 2] = 8f
            data[base + 3] = 8f
        }
        data[4 + 351] = .60f
        data[4 + 76] = .59f
        data[a.columns + 4 + 351] = .50f
        data[a.columns + 4 + 76] = .39f
        val image = DetectionImageMapping(32, 32, 32, false, centeredLetterbox = true)
        val result = candidates(adapter(a, DetectionPolicy(.08f, .7f, 200, 16, .04f)).decode(data, observation, image))
        assertEquals(listOf(1), result.detections.map { it.tensorRow })
        assertEquals(351, result.detections.single().classIndex)
        assertEquals(.50f, result.detections.single().scoreRaw, 0f)
    }

    @Test fun capsAndTiesAreExplicitAndDeterministic() {
        val a = artifact(); val data = output(a)
        putYolo(data, a); data[5 * a.columns + 6] = 0.8f
        val r = candidates(adapter(a, DetectionPolicy(0.4f, 1f, 1, 1)).decode(data, observation, mapping))
        assertEquals(0, r.detections.single().classIndex)
        assertEquals(1, r.preNmsDiscarded)
        val capped = candidates(adapter(a, DetectionPolicy(0.4f, 1f, 2, 1)).decode(data, observation, mapping))
        assertEquals(1, capped.resultLimitDiscarded)
    }

    @Test fun mappingPreservesSourceAxesAndDiscardsPaddingOnlyBoxes() {
        val letterbox = DetectionImageMapping(64, 32, 32, true)
        assertEquals(ImageBox(0.0, 0.0, 1.0, 1.0), letterbox.sourceBox(-4.0, -4.0, 40.0, 16.0))
        assertNull(letterbox.sourceBox(0.0, 17.0, 32.0, 30.0))
        val stretch = letterbox.copy(topLeftLetterbox = false)
        assertEquals(ImageBox(0.0, 0.0, 1.0, 0.5), stretch.sourceBox(0.0, 0.0, 32.0, 16.0))
    }

    @Test fun malformedTensorIsRejectedWholeRatherThanPartiallyAccepted() {
        val a = artifact(); val data = output(a); putYolo(data, a)
        rejected(DetectionFailure.INVALID_OUTPUT, adapter(a).decode(data.dropLast(1).toFloatArray(), observation, mapping))
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -0.01f, 1.01f)) {
            data[data.lastIndex] = bad
            rejected(DetectionFailure.INVALID_OUTPUT, adapter(a).decode(data, observation, mapping))
        }
        data[data.lastIndex] = 0f; data[2] = Float.MAX_VALUE
        rejected(DetectionFailure.INVALID_OUTPUT, adapter(a).decode(data, observation, mapping))
    }

    @Test fun wrongPreprocessingContractAndSizeFailClosed() {
        val a = artifact(); val d = output(a)
        rejected(DetectionFailure.INVALID_INPUT, adapter(a).decode(d, observation, mapping.copy(topLeftLetterbox = false)))
        rejected(DetectionFailure.INVALID_INPUT, adapter(a).decode(d, observation, mapping.copy(inputSide = 64)))
    }

    @Test fun noDetectionIsAnEmptyCandidateBatchNotRemovalOrSuccess() {
        val a = artifact()
        assertTrue(candidates(adapter(a).decode(output(a), observation, mapping)).detections.isEmpty())
    }

    @Test fun cancelAndDeadlineBeforeInferenceNeverCallRuntime() {
        val a = artifact(); val input = FloatArray(3 * 32 * 32)
        val never = SynchronousDetectorRuntime { fail("Must not infer"); output(a) }
        allowed = false
        rejected(DetectionFailure.CANCELLED, adapter(a).detect(input, observation, mapping, never))
        allowed = true; now = 100
        rejected(DetectionFailure.EXPIRED, adapter(a).detect(input, observation, mapping, never))
    }

    @Test fun stopOrExpiryDuringSynchronousRuntimeDiscardsLateOutput() {
        val a = artifact(); val input = FloatArray(3 * 32 * 32)
        rejected(DetectionFailure.CANCELLED, adapter(a).detect(input, observation, mapping) { allowed = false; output(a) })
        allowed = true
        rejected(DetectionFailure.EXPIRED, adapter(a).detect(input, observation, mapping) { now = 100; output(a) })
    }

    @Test fun runtimeExceptionsNeverExposeDetailsAndInputIsValidated() {
        val a = artifact(); val runtime = SynchronousDetectorRuntime { throw IllegalStateException("sensitive SDK text") }
        rejected(DetectionFailure.RUNTIME_UNAVAILABLE, adapter(a).detect(FloatArray(3072), observation, mapping, runtime))
        rejected(DetectionFailure.INVALID_INPUT, adapter(a).detect(floatArrayOf(1f), observation, mapping, runtime))
        rejected(DetectionFailure.INVALID_INPUT, adapter(a).detect(FloatArray(3072) { Float.NaN }, observation, mapping, runtime))
    }

    @Test fun nativeAdapterInvokesRuntimeAndReturnsDecodedCandidates() {
        val a = artifact(); val data = output(a); putYolo(data, a)
        var calls = 0
        val result = adapter(a).detect(FloatArray(3072), observation, mapping) { calls++; data }
        assertEquals(1, calls)
        assertEquals(1, candidates(result).detections.size)
    }

    @Test fun decoderHonorsCancellationDuringRowProcessing() {
        val a = artifact(); var calls = 0
        val detector = CandidateDetectorAdapter(a, DetectionPolicy(0.25f, 0.5f, 100, 20), { 1 }, { ++calls < 5 })
        rejected(DetectionFailure.CANCELLED, detector.decode(output(a), observation, mapping))
    }

    @Test fun policyAndArtifactRejectUnboundedOrUnidentifiedExperiments() {
        assertThrows(IllegalArgumentException::class.java) { DetectionPolicy(Float.NaN, 0.5f, 100, 20) }
        assertThrows(IllegalArgumentException::class.java) { DetectionPolicy(0.1f, 0.5f, 1001, 20) }
        assertThrows(IllegalArgumentException::class.java) { artifact().copy(weightsSha256 = "unknown") }
        assertThrows(IllegalArgumentException::class.java) { artifact().copy(inputSide = 641) }
        assertThrows(IllegalArgumentException::class.java) { ImageBox(0.0, 0.0, Double.NaN, 1.0) }
    }

    @Test fun pinnedRealExportRowsAgreeWithIndependentHostDecoder() {
        val fixture = generateSequence(File(".").absoluteFile) { it.parentFile }
            .map { File(it, "evaluation/fixtures/detection-export-v0.1.tsv") }.first { it.isFile }
        val lines = fixture.readLines().filter { !it.startsWith("#") && it.isNotBlank() }
        assertEquals(2, lines.size)
        for (line in lines) {
            val cells = line.split('\t')
            val encoding = if (cells[0] == "yolox-nano") DetectorEncoding.YOLOX_GRID else DetectorEncoding.NANODET_PLUS_DFL
            val a = artifact(encoding, 80).copy(inputSide = cells[1].toInt())
            val row = cells[2].toInt()
            val data = output(a)
            val vector = cells[9].split(',').map { it.toFloat() }
            assertEquals(a.columns, vector.size)
            vector.forEachIndexed { index, value -> data[row * a.columns + index] = value }
            val detector = adapter(a, DetectionPolicy(0.0001f, 0.5f, 300, 100))
            val r = candidates(detector.decode(data, observation,
                DetectionImageMapping(400, 240, a.inputSide, encoding == DetectorEncoding.YOLOX_GRID)))
            val top = r.detections.first()
            assertEquals(cells[3].toInt(), top.classIndex)
            assertEquals(cells[4].toDouble(), top.scoreRaw.toDouble(), 1e-7)
            listOf(top.box.left, top.box.top, top.box.right, top.box.bottom).forEachIndexed { i, v ->
                assertEquals(cells[5 + i].toDouble(), v, 1e-6)
            }
        }
    }
}
