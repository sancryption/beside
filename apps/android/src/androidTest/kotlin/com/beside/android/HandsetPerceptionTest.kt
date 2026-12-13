package com.beside.android

import android.Manifest
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.beside.android.camera.*
import com.beside.core.detection.*
import com.beside.core.evidence.EvidencePredicate
import com.beside.core.ocr.OcrFailure
import com.beside.core.ocr.OcrResult
import com.beside.core.safety.CaptureToken
import com.beside.core.safety.SessionBoundary
import com.beside.core.tracking.TrackingResult
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.ceil

/** Opt-in. The harness stages exact verified upstream models and supplies an emulator camera. */
class HandsetPerceptionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val directory get() = File(compose.activity.noBackupFilesDir, "perception-models")
    private val now = SystemClock::elapsedRealtimeNanos

    private fun enabled() = assumeTrue(InstrumentationRegistry.getArguments().getString("handsetPerception") == "true")
    private fun ms(ns: Long) = String.format(Locale.ROOT, "%.3f", ns / 1e6)
    private fun p95(times: List<Long>) = times.sorted()[ceil(.95 * times.size).toInt() - 1]

    @Test fun bothPinnedModelsRunOnAndroidAndReportColdAndWarmTimings() {
        enabled()
        val width = 640
        val height = 480
        val pixels = IntArray(width * height) { i ->
            if ((i % width / 32 + i / width / 32) % 2 == 0) 0xFF443320.toInt() else 0xFFD0C098.toInt()
        }
        val token = CaptureToken("android-detector-fixture", 1, 1)
        for (model in listOf(DetectorModel.YOLOX, DetectorModel.NANODET)) {
            val loadStart = now()
            OnnxDetector.load(directory, model).use { engine ->
                val loadNs = now() - loadStart
                val adapter = CandidateDetectorAdapter(model.artifact, DetectionPolicy(.08f, .5f, 200, 16), now) { it == token }
                val mapping = DetectionImageMapping(width, height, model.artifact.inputSide, model.letterbox)
                val preprocess = mutableListOf<Long>()
                val inference = mutableListOf<Long>()
                val decode = mutableListOf<Long>()
                val total = mutableListOf<Long>()
                var endpointCorrections = 0
                repeat(11) { index ->
                    val start = now()
                    val tensor = DetectorTensor.build(pixels, mapping) { true }!!
                    val afterPreprocess = now()
                    var nativeFinish = afterPreprocess
                    var nativeNs = 0L
                    val result = adapter.detect(tensor, DetectionObservation("android-checker-$index", token, start,
                        start + 15_000_000_000L, start, "synthetic-clock"), mapping) {
                        val before = now()
                        val output = engine.infer(it)
                        endpointCorrections += engine.lastScoreCorrections
                        nativeFinish = now()
                        nativeNs = nativeFinish - before
                        output
                    }
                    val finished = now()
                    assertTrue("${model.id} returned $result", result is DetectionResult.Candidates)
                    preprocess.add(afterPreprocess - start)
                    inference.add(nativeNs)
                    decode.add(finished - nativeFinish)
                    total.add(finished - start)
                    tensor.fill(0f)
                }
                println("HANDSET_BENCH model=${model.id} load_ms=${ms(loadNs)} cold_infer_ms=${ms(inference.first())}" +
                    " warm_n=10 warm_infer_p95_ms=${ms(p95(inference.drop(1)))} preprocess_p95_ms=${ms(p95(preprocess.drop(1)))}" +
                    " decode_p95_ms=${ms(p95(decode.drop(1)))} total_p95_ms=${ms(p95(total.drop(1)))}" +
                    " score_endpoint_corrections=$endpointCorrections")
            }
        }
    }

    @Test fun yoloeRunsOnHandsetAndFindsAnExpandedLabel() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("yoloeHandset") == "true")
        val model = bundledDetector().takeIf { it.centeredLetterbox } ?: DetectorModel.YOLOE
        val bitmap = checkNotNull(BitmapFactory.decodeFile(File(compose.activity.filesDir, "yoloe-fixture.jpg").path))
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        try { bitmap.getPixels(pixels, 0, width, 0, 0, width, height) } finally { bitmap.recycle() }
        val token = CaptureToken("yoloe-handset-fixture", 1, 1)
        val policy = if (model == DetectorModel.YOLOE_EXPANDED) HandsetPerception.expandedDetectionPolicy
            else HandsetPerception.yoloeDetectionPolicy
        val adapter = CandidateDetectorAdapter(model.artifact, policy, now) { it == token }
        val mapping = DetectionImageMapping(width, height, model.artifact.inputSide, false, centeredLetterbox = true)
        val context = compose.activity.applicationContext
        val startLoad = now()
        try {
            OnnxDetector.load(directory, model) { context.assets.open("perception-models/${model.fileName}") }.use { engine ->
                val load = now() - startLoad
                val times = (0..20).map { index ->
                    val start = now()
                    val tensor = checkNotNull(DetectorTensor.build(pixels, mapping) { true })
                    val result = try {
                        adapter.detect(tensor, DetectionObservation("yoloe-fixture-$index", token, start,
                            start + 1_500_000_000L, start, "fixture-clock"), mapping, engine)
                    } finally { tensor.fill(0f) }
                    val elapsed = now() - start
                    assertTrue("YOLOE produced $result", result is DetectionResult.Candidates)
                    val found = (result as DetectionResult.Candidates).detections.filter { it.scoreRaw >= .30f }
                    assertTrue("No expanded fixture label; got ${found.map { model.classNames[it.classIndex] }}",
                        found.any { model.classNames[it.classIndex] in setOf("basket", "bar stool") })
                    elapsed
                }
                val warm = times.drop(1)
                android.util.Log.i("BesideHandsetTest", "YOLOE_FIXTURE labels=${model.classNames.size} load_ms=${ms(load)}" +
                    " first_ms=${ms(times.first())} warm_n=${warm.size} p50_ms=${ms(warm.sorted()[9])} p95_ms=${ms(p95(warm))}")
                assertTrue("Warm p95 exceeds the 400 ms camera offer interval", p95(warm) <= 400_000_000L)
            }
        } finally { pixels.fill(0) }
    }

    @Test fun realCameraRunsQualityDetectionTrackingAndAnExplicitHistoricalOcrRequest() {
        enabled()
        instrumentation.uiAutomation.grantRuntimePermission(compose.activity.packageName, Manifest.permission.CAMERA)
        val boundary = SessionBoundary(now)
        lateinit var camera: SessionCamera
        lateinit var token: CaptureToken
        compose.runOnUiThread {
            boundary.foreground(true)
            boundary.start()
            boundary.permissions(true)
            token = boundary.enableCamera(true).token!!
            camera = SessionCamera(compose.activity, compose.activity, boundary) {}
            camera.start(token)
        }
        try {
            try {
                compose.waitUntil(30_000) { camera.perception?.latest?.tracking is TrackingResult.Candidates }
            } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
                val state = camera.perception
                throw AssertionError("No integrated result. Model ${state?.modelStatus}, last failure ${state?.failure}," +
                    " busy skips ${state?.busySkipped}, quality skips ${state?.qualitySkipped}, rejects ${state?.rejected}", timeout)
            }
            compose.runOnUiThread {
                val pipeline = camera.perception!!
                val latest = checkNotNull(pipeline.latest)
                val spatial = latest.spatial as com.beside.core.spatial.SpatialResult.Candidates
                assertEquals(latest.detections.observation, spatial.observation)
                assertEquals(com.beside.core.spatial.TableAvailability.UNAVAILABLE, spatial.tableAvailability)
                val n = latest.detections.detections.size
                assertEquals(n * (n - 1) / 2, spatial.pairs.size)
                assertTrue(spatial.pairs.all { it.subject.detection.observationId == spatial.observation.observationId &&
                    it.reference.detection.observationId == spatial.observation.observationId && it.table == null })
                println("SPA_LIVE pairs=${spatial.pairs.size} spatial_ms=${ms(latest.spatialNs)}")
                pipeline.requestOcr(OcrSelection.CENTER)
            }
            compose.waitUntil(10_000) { camera.perception?.ocr?.result != null }
            val firstOcr = camera.perception?.ocr
            if (firstOcr?.result == OcrResult.Rejected(OcrFailure.EXPIRED)) {
                println("HANDSET_OCR_EXPIRED attempt=1 elapsed_ms=${firstOcr.elapsedNs?.let(::ms)}")
                // The expired result stays rejected. Wait for SDK cleanup before requesting a new capture once.
                compose.waitUntil(10_000) { camera.perception?.ocrWorkerOccupied == false }
                compose.runOnUiThread { camera.perception!!.requestOcr(OcrSelection.CENTER) }
                compose.waitUntil(10_000) {
                    camera.perception?.ocr?.let { it.request != firstOcr.request && it.result != null } == true
                }
            }
            compose.runOnUiThread {
                val pipeline = camera.perception!!
                val latest = pipeline.latest!!
                val ocr = pipeline.ocr!!
                assertTrue("Integrated OCR rejected: ${ocr.result}", ocr.result is OcrResult.Candidates)
                assertNotNull(camera.qualityDiagnostic!!.assessment.metrics)
                assertEquals(token, ocr.request.observation.token)
                assertEquals(latest.detections.observation.captureClockDomainId, ocr.request.observation.captureClockDomain)
                assertTrue(ocr.request.observation.captureTimestampNs <= latest.detections.observation.captureTimestampNs)
                val history = checkNotNull(boundary.evidenceDiagnostics())
                assertTrue(boundary.evidenceForObservation(ocr.request.observation.observationId).any { record ->
                    val e = record.evidence
                    e.id.predicate == EvidencePredicate.LABEL_TEXT &&
                        e.capture.observationId == ocr.request.observation.observationId &&
                        e.capture.captureNs == ocr.request.observation.captureTimestampNs &&
                        e.capture.token == token && e.observationQuality != null && e.context.goal == null
                })
                val world = checkNotNull(boundary.worldSnapshot())
                assertTrue(world.assessments.keys.containsAll(history.recent.map { it.evidence.id }))
                assertTrue(world.objects.values.all { it.currentGeometry == null })
                println("WM_LIVE revision=${world.revision} objects=${world.objects.size}" +
                    " relations=${world.relations.size} assessments=${world.assessments.size}" +
                    " update_ms=${ms(world.updateLatencyNs)} nonempty_objects=${world.objects.isNotEmpty()}")
                println("EVI_LIVE retained=${history.size} capacity=${history.capacity}" +
                    " admission_ms=${ms(checkNotNull(history.lastAdmissionNs))}")
                android.util.Log.i("BesideHandsetTest", "HANDSET_LIVE model=${pipeline.model!!.id} camera_delivered=${camera.diagnostic!!.observationSequence}" +
                    " quality_samples=${camera.qualitySamples} detector_completions=${pipeline.completed}" +
                    " busy_skips=${pipeline.busySkipped} quality_skips=${pipeline.qualitySkipped}" +
                    " quality_eval_ms=${ms(camera.qualityDiagnostic!!.evaluationDurationNs)}" +
                    " receipt_to_track_ms=${ms(latest.endToEndNs)} ocr_request_ms=${ms(ocr.elapsedNs!!)}")
                boundary.permissions(false)
            }
            compose.waitUntil(10_000) { boundary.snapshot().cameraConfirmed.not() && camera.perception == null }
        } finally {
            compose.runOnUiThread { boundary.stop(); camera.stop() }
            assertNull(boundary.evidenceDiagnostics())
            assertNull(boundary.worldSnapshot())
        }
    }

    @Test fun capturesTheRealDebugDiagnosticsSurface() {
        enabled()
        assumeTrue("Diagnostic screenshot fixtures use the generated emulator camera only",
            Build.HARDWARE in setOf("ranchu", "goldfish"))
        instrumentation.uiAutomation.grantRuntimePermission(compose.activity.packageName, Manifest.permission.CAMERA)
        compose.onNodeWithContentDescription("Start").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Camera").performScrollTo().performClick()
        compose.onNodeWithText("Allow local camera").performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("CAMERA ACTIVE")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Development diagnostics").performClick()
        compose.waitUntil(20_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("READY", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        fun capture(name: String) {
            val file = File(compose.activity.filesDir, name)
            val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try { file.outputStream().use { assertTrue(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { screenshot.recycle() }
        }
        compose.waitUntil(20_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("Analysis map · unrotated source"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        // Give CameraX's separate preview surface time to stream before taking the first capture.
        SystemClock.sleep(700)
        capture("handset-diagnostics.png")
        // The live diagnostic snapshot can expire during the preview warmup/capture above.
        // Reacquire an actual scrollable map within the existing test deadline; never retain stale UI data.
        compose.waitUntil(20_000) {
            try {
                compose.onNodeWithTag("analysisCandidateMap").performScrollTo()
                true
            } catch (_: AssertionError) {
                false
            }
        }
        capture("handset-candidate-map.png")
    }
}
