package com.beside.core

import com.beside.core.detection.*
import com.beside.core.safety.CaptureToken
import com.beside.core.spatial.*
import com.beside.core.spatial.SpatialRelation.*
import com.beside.core.tracking.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ceil

class SpatialTest {
    private val token = CaptureToken("fixture", 1, 1)
    private val observation = DetectionObservation("capture-2", token, 100, 500, 200, "sensor")
    private val mapping = DetectionImageMapping(640, 480, 320, true)
    private val a = ImageBox(.15, .20, .25, .30)
    private val b = ImageBox(.60, .55, .70, .65)
    private val none = TrackingResult.Rejected(TrackingFailure.STALE)
    private val processor = SpatialProcessor({ 200 }) { it == token }
    private val source = CalibrationSource("plane-v1", TableFrame("bench", "marked corner", "red edge",
        "blue edge", Handedness.RIGHT_HANDED), observation.copy(observationId = "calibration", captureTimestampNs = 50,
        receivedElapsedNs = 50), mapping, "epoch-a", 450)

    private fun batch(vararg boxes: ImageBox, obs: DetectionObservation = observation,
        imageMapping: DetectionImageMapping = mapping) = DetectionResult.Candidates(
        obs, DetectorArtifact("fixture", "0".repeat(64), "synthetic", DetectorEncoding.YOLOX_GRID, 320, 1),
        DetectionPolicy(.1f, .5f, 16, 16), imageMapping, 110,
        boxes.mapIndexed { i, box -> DetectionCandidate(0, .8f, box, i) }, 0, 0)

    private data class Fixture(val id: String, val a: ImageBox, val b: ImageBox,
        val relations: Set<SpatialRelation>, val uncertainty: Set<SpatialUncertainty>)

    private val fixtures = listOf(
        Fixture("separated", a, b, setOf(LEFT_OF, ABOVE), emptySet()),
        Fixture("reverse", b, a, setOf(RIGHT_OF, BELOW), emptySet()),
        Fixture("shared-height-small-gap", a, ImageBox(.263, .20, .363, .30), setOf(IMAGE_NEAR),
            setOf(SpatialUncertainty.HORIZONTAL_UNRESOLVED, SpatialUncertainty.VERTICAL_UNRESOLVED)),
        Fixture("overlap", a, ImageBox(.20, .25, .35, .40), setOf(OVERLAPS, IMAGE_NEAR),
            setOf(SpatialUncertainty.HORIZONTAL_UNRESOLVED, SpatialUncertainty.VERTICAL_UNRESOLVED)),
        Fixture("nearly-same-center", a, ImageBox(.151, .199, .251, .299), setOf(OVERLAPS, IMAGE_NEAR),
            setOf(SpatialUncertainty.HORIZONTAL_UNRESOLVED, SpatialUncertainty.VERTICAL_UNRESOLVED,
                SpatialUncertainty.CONTAINMENT_BOUNDARY)),
        Fixture("projected-inside", a, ImageBox(.10, .15, .30, .35), setOf(OVERLAPS, IMAGE_NEAR, BOX_WITHIN),
            setOf(SpatialUncertainty.HORIZONTAL_UNRESOLVED, SpatialUncertainty.VERTICAL_UNRESOLVED)),
        Fixture("projected-encloses", ImageBox(.10, .15, .30, .35), a, setOf(OVERLAPS, IMAGE_NEAR, BOX_ENCLOSES),
            setOf(SpatialUncertainty.HORIZONTAL_UNRESOLVED, SpatialUncertainty.VERTICAL_UNRESOLVED)),
        Fixture("touching", a, ImageBox(.25, .20, .35, .30), setOf(IMAGE_NEAR),
            setOf(SpatialUncertainty.HORIZONTAL_UNRESOLVED, SpatialUncertainty.VERTICAL_UNRESOLVED,
                SpatialUncertainty.OVERLAP_BOUNDARY)),
        Fixture("proximity-border", a, ImageBox(.29, .20, .39, .30), setOf(LEFT_OF),
            setOf(SpatialUncertainty.VERTICAL_UNRESOLVED, SpatialUncertainty.PROXIMITY_BOUNDARY)),
        Fixture("partial", ImageBox(0.0, .20, .21, .30), b, emptySet(), setOf(SpatialUncertainty.PARTIAL_BOX)),
    )

    @Test fun fixedImageGroundTruth() {
        var known = 0
        var unknown = 0
        var incorrect = 0
        for (fixture in fixtures) {
            val result = processor.evaluate(batch(fixture.a, fixture.b), none, observation) as SpatialResult.Candidates
            val pair = result.pairs.single()
            val correct = pair.image.relations == fixture.relations &&
                pair.image.uncertainty - SpatialUncertainty.IDENTITY_UNVERIFIED == fixture.uncertainty &&
                pair.tableStatus == PairTableStatus.UNAVAILABLE
            when {
                !correct -> { incorrect++; println("SPA mismatch ${fixture.id}: ${pair.image}") }
                pair.image.relations.isEmpty() -> unknown++
                else -> known++
            }
        }
        println("SPA IMAGE fixtures=${fixtures.size} knownCorrect=$known expectedUnknown=$unknown incorrect=$incorrect")
        assertEquals(0, incorrect)
    }

    // Independent synthetic ground truth: table coordinates satisfy u=x/(1+x), v=y/(1+x).
    private fun match(id: String, x: Double, y: Double) = PlanarCorrespondence(PlanePoint(x, y),
        PlanePoint(x / (1 + x), y / (1 + x)), id)
    private val anchors = listOf(match("a", .1, .1), match("b", .9, .1), match("c", .9, .9), match("d", .1, .9))
    private val checks = listOf(match("independent", .4, .6))
    private val transform get() = (PlanarCalibration.fit(source, anchors, checks) as CalibrationFit.Valid).transform
    private fun supports(obs: DetectionObservation = observation) = listOf(
        PlaneSupport(obs, "row-0-class-0", PlanePoint(.20, .27), "contact-a", 400),
        PlaneSupport(obs, "row-1-class-0", PlanePoint(.65, .60), "contact-b", 420))

    @Test fun projectiveFitAndTableGroundTruth() {
        val context = TableContext(transform, "epoch-a", SceneContinuity.VALIDATED)
        val mapped = context.calibration.map(PlanePoint(.65, .60))!!
        assertEquals(.65 / 1.65, mapped.x, 1e-12)
        assertEquals(.60 / 1.65, mapped.y, 1e-12)
        val positive = (processor.evaluate(batch(a, b), none, observation, context, supports())
            as SpatialResult.Candidates).pairs.single()
        assertEquals(setOf(LOWER_TABLE_X, LOWER_TABLE_Y), positive.table!!.relations)
        assertEquals("plane-v1", positive.table.calibrationSource!!.version)
        assertEquals(400L, positive.table.deadlineElapsedNs)
        assertEquals(listOf("a", "b", "c", "d", "independent", "contact-a", "contact-b"), positive.table.supportIds)
        val reversed = supports().reversed().mapIndexed { index, support -> support.copy(candidateId = "row-$index-class-0") }
        val inverse = processor.evaluate(batch(b, a), none, observation, context, reversed) as SpatialResult.Candidates
        assertEquals(setOf(HIGHER_TABLE_X, HIGHER_TABLE_Y), inverse.pairs.single().table!!.relations)
        val absent = processor.evaluate(batch(a, b), none, observation, context) as SpatialResult.Candidates
        assertEquals(PairTableStatus.PLANE_SUPPORT_REQUIRED, absent.pairs.single().tableStatus)
        assertNull(absent.pairs.single().table)
        val historical = processor.evaluate(batch(a, b), none, observation, context,
            supports(observation.copy(observationId = "past"))) as SpatialResult.Candidates
        assertNull(historical.pairs.single().table)
        val expiredSupport = supports().map { it.copy(deadlineElapsedNs = 200) }
        assertNull((processor.evaluate(batch(a, b), none, observation, context, expiredSupport)
            as SpatialResult.Candidates).pairs.single().table)
        assertNull(context.calibration.map(PlanePoint(.99, .40)))
        println("SPA TABLE fixtures=5 knownCorrect=2 expectedUnknown=3 incorrect=0")
    }

    @Test fun calibrationSupportCannotDoubleAsObjectPlaneSupport() {
        val context = TableContext(transform, "epoch-a", SceneContinuity.VALIDATED)
        for ((index, reusedId) in listOf(0 to "a", 1 to "independent")) {
            val points = supports().mapIndexed { i, point -> if (i == index) point.copy(supportId = reusedId) else point }
            val result = processor.evaluate(batch(a, b), none, observation, context, points) as SpatialResult.Candidates
            assertEquals(TableAvailability.APPLICABLE, result.tableAvailability)
            assertEquals(PairTableStatus.PLANE_SUPPORT_REQUIRED, result.pairs.single().tableStatus)
            assertNull(result.pairs.single().table)
        }
    }

    @Test fun rejectsDegenerateOrUnvalidatedCalibration() {
        val collinear = anchors.mapIndexed { i, anchor -> anchor.copy(image = PlanePoint(.2 * (i + 1), .2)) }
        assertEquals(CalibrationFit.Rejected(CalibrationFailure.DEGENERATE), PlanarCalibration.fit(source, collinear, checks))
        assertEquals(CalibrationFit.Rejected(CalibrationFailure.DEGENERATE),
            PlanarCalibration.fit(source, listOf(anchors[0], anchors[2], anchors[1], anchors[3]), checks))
        assertEquals(CalibrationFit.Rejected(CalibrationFailure.CHECK_RESIDUAL),
            PlanarCalibration.fit(source, anchors, listOf(checks.single().copy(table = PlanePoint(.20, .48)))))
        assertTrue(PlanarCalibration.fit(source, anchors, emptyList()) is CalibrationFit.Rejected)
    }

    @Test fun rotationMovementAndCalibrationEpochInvalidateTableOnly() {
        val valid = TableContext(transform, "epoch-a", SceneContinuity.VALIDATED)
        val rotated = mapping.copy(rotationDegrees = 90)
        val conditions = listOf(
            batch(a, b, imageMapping = rotated) to valid,
            batch(a, b) to valid.copy(continuity = SceneContinuity.CAMERA_MOVED),
            batch(a, b) to valid.copy(continuity = SceneContinuity.TABLE_OR_REFERENCE_MOVED),
            batch(a, b) to valid.copy(continuity = SceneContinuity.UNKNOWN),
            batch(a, b) to valid.copy(sceneEpoch = "epoch-b"),
        )
        for ((input, context) in conditions) {
            val outcome = processor.evaluate(input, none, observation, context, supports()) as SpatialResult.Candidates
            assertEquals(TableAvailability.INVALIDATED, outcome.tableAvailability)
            assertEquals(setOf(LEFT_OF, ABOVE), outcome.pairs.single().image.relations)
            assertNull(outcome.pairs.single().table)
        }
        val expired = SpatialProcessor({ 450 }) { true }.evaluate(batch(a, b), none, observation, valid, supports())
        assertEquals(TableAvailability.INVALIDATED, (expired as SpatialResult.Candidates).tableAvailability)
        assertEquals(setOf("IMAGE", "TABLE"), SpatialFrame.entries.map { it.name }.toSet())
    }

    @Test fun tracksRemainUnverifiedAndRelateOnlyWithinTheCapture() {
        val id = TrackId(token, 1, "tracker")
        val link = ObservationLink(observation.observationId, "row-0-class-0")
        val visible = TrackCandidateState(id, TrackLifecycle.CONFIRMED, TrackVisibility.VISIBLE, a, null, 200,
            listOf(link), setOf(TrackUncertainty.ASSOCIATION_AMBIGUOUS))
        val lost = TrackCandidateState(id.copy(sequence = 2), TrackLifecycle.LOST, TrackVisibility.NOT_VISIBLE,
            a, b, 190, listOf(ObservationLink("past", "row-1-class-0")), emptySet())
        val tracking = TrackingResult.Candidates(observation, listOf(visible, lost), emptyList(), "fixture")
        val result = processor.evaluate(batch(a, b, a), tracking, observation) as SpatialResult.Candidates
        assertEquals(3, result.pairs.size)
        assertEquals(id, result.pairs.first().subject.track)
        assertNull(result.pairs.first().reference.track)
        assertTrue(TrackUncertainty.ASSOCIATION_AMBIGUOUS in result.pairs.first().subject.trackUncertainty)
        assertTrue(TrackUncertainty.IDENTITY_UNVERIFIED in result.pairs.first().subject.trackUncertainty)
        val next = observation.copy(observationId = "next", captureTimestampNs = 210)
        assertEquals(SpatialResult.Rejected(SpatialFailure.STALE), processor.evaluate(batch(a, b), tracking, next))
        assertEquals(SpatialResult.Rejected(SpatialFailure.INVALID_INPUT),
            processor.evaluate(batch(b, a, obs = next), tracking, next))
        val moved = processor.evaluate(batch(b, a, obs = next), none, next) as SpatialResult.Candidates
        assertEquals(setOf(RIGHT_OF, BELOW), moved.pairs.single().image.relations)
        assertTrue((processor.evaluate(batch(a, obs = next), none, next) as SpatialResult.Candidates).pairs.isEmpty())
    }

    @Test fun rejectsExpiryAndCancellationDuringPairProcessing() {
        assertEquals(SpatialResult.Rejected(SpatialFailure.EXPIRED),
            SpatialProcessor({ 500 }) { true }.evaluate(batch(a, b), none, observation))
        var admissionChecks = 0
        assertEquals(SpatialResult.Rejected(SpatialFailure.CANCELLED),
            SpatialProcessor({ 200 }) { ++admissionChecks < 3 }.evaluate(batch(a, b, a), none, observation))
    }

    @Test fun measureWarmBoundedImageAndTableProcessing() {
        val context = TableContext(transform, "epoch-a", SceneContinuity.VALIDATED)
        val tableInput = batch(a, b)
        val points = supports()
        val imageInput = batch(*Array(16) { index -> if (index % 2 == 0) a else b })
        fun measure(label: String, expectedPairs: Int, workload: () -> SpatialResult) {
            repeat(1_000) { workload() }
            val elapsed = LongArray(2_000) {
                val start = System.nanoTime()
                val result = workload() as SpatialResult.Candidates
                val end = System.nanoTime()
                assertEquals(expectedPairs, result.pairs.size)
                end - start
            }.sortedArray()
            fun percentile(q: Double) = elapsed[ceil(elapsed.size * q).toInt() - 1]
            println("SPA LATENCY $label n=${elapsed.size} pairs=$expectedPairs p50_ns=${percentile(.5)} " +
                "p95_ns=${percentile(.95)} max_ns=${elapsed.last()}")
        }
        measure("IMAGE", 120) { processor.evaluate(imageInput, none, observation) }
        measure("IMAGE_TABLE", 1) { processor.evaluate(tableInput, none, observation, context, points) }
    }
}
