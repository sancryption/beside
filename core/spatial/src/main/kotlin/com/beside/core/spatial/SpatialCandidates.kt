package com.beside.core.spatial

import com.beside.core.detection.DetectionObservation
import com.beside.core.detection.DetectionImageMapping
import com.beside.core.detection.DetectionResult
import com.beside.core.detection.ImageBox
import com.beside.core.safety.CaptureToken
import com.beside.core.tracking.ObservationLink
import com.beside.core.tracking.TrackId
import com.beside.core.tracking.TrackLifecycle
import com.beside.core.tracking.TrackUncertainty
import com.beside.core.tracking.TrackVisibility
import com.beside.core.tracking.TrackingInputs
import com.beside.core.tracking.TrackingResult
import kotlin.math.abs
import kotlin.math.hypot

enum class SpatialFrame { IMAGE, TABLE }
enum class SpatialRelation {
    LEFT_OF, RIGHT_OF, ABOVE, BELOW, OVERLAPS, IMAGE_NEAR, BOX_WITHIN, BOX_ENCLOSES,
    LOWER_TABLE_X, HIGHER_TABLE_X, LOWER_TABLE_Y, HIGHER_TABLE_Y,
}
enum class SpatialUncertainty {
    IDENTITY_UNVERIFIED, PARTIAL_BOX, HORIZONTAL_UNRESOLVED, VERTICAL_UNRESOLVED,
    OVERLAP_BOUNDARY, CONTAINMENT_BOUNDARY, PROXIMITY_BOUNDARY, TABLE_AXIS_UNRESOLVED,
}
enum class TableAvailability { UNAVAILABLE, INVALIDATED, APPLICABLE }
enum class PairTableStatus { UNAVAILABLE, INVALIDATED, PLANE_SUPPORT_REQUIRED, OUTSIDE_CALIBRATION, EVALUATED }
enum class SpatialFailure { CANCELLED, EXPIRED, STALE, INVALID_INPUT, RESOURCE_LIMIT }

data class SpatialObject(val detection: ObservationLink, val track: TrackId?,
    val trackUncertainty: Set<TrackUncertainty>, val box: ImageBox)

/** This input must come from an independent support-plane observation, never a box-derived guess. */
data class PlaneSupport(val observation: DetectionObservation, val candidateId: String,
    val imagePoint: PlanePoint, val supportId: String, val deadlineElapsedNs: Long) {
    init { require(candidateId.isNotBlank() && supportId.isNotBlank() && deadlineElapsedNs > observation.receivedElapsedNs) }
}

data class PairGeometry(
    val frame: SpatialFrame,
    val relations: Set<SpatialRelation>,
    val uncertainty: Set<SpatialUncertainty>,
    val deadlineElapsedNs: Long,
    val imageCenterDistance: Double? = null,
    val calibrationSource: CalibrationSource? = null,
    val supportIds: List<String> = emptyList(),
)

/** Pair order follows detector order. Directional and enclosure predicates describe subject relative to reference. */
data class SpatialPair(val subject: SpatialObject, val reference: SpatialObject, val image: PairGeometry,
    val tableStatus: PairTableStatus, val table: PairGeometry?)

sealed interface SpatialResult {
    data class Rejected(val reason: SpatialFailure) : SpatialResult
    data class Candidates(val observation: DetectionObservation, val tableAvailability: TableAvailability,
        val pairs: List<SpatialPair>) : SpatialResult {
        val policyVersion: String get() = "spa-experiment-0.1.0"
    }
}

/** Bounded, synchronous geometry. Results describe one capture and have no cross-frame cache. */
class SpatialProcessor(private val now: () -> Long, private val admits: (CaptureToken) -> Boolean) {
    fun evaluate(batch: DetectionResult.Candidates, tracking: TrackingResult, current: DetectionObservation,
        table: TableContext? = null, planeSupport: List<PlaneSupport> = emptyList()): SpatialResult {
        val observation = batch.observation
        fun failure(time: Long = now()): SpatialResult.Rejected? {
            if (!admits(observation.token)) return SpatialResult.Rejected(SpatialFailure.CANCELLED)
            if (time >= observation.deadlineNs) return SpatialResult.Rejected(SpatialFailure.EXPIRED)
            if (observation != current) return SpatialResult.Rejected(SpatialFailure.STALE)
            if (batch.finishedElapsedNs !in observation.receivedElapsedNs..time ||
                (tracking is TrackingResult.Candidates && tracking.observation != observation)) {
                return SpatialResult.Rejected(SpatialFailure.INVALID_INPUT)
            }
            return null
        }
        failure()?.let { return it }
        val tracks = (tracking as? TrackingResult.Candidates)?.tracks.orEmpty()
        if (batch.detections.size > 16 || planeSupport.size > 16 || tracks.size > 128) {
            return SpatialResult.Rejected(SpatialFailure.RESOURCE_LIMIT)
        }
        val currentTracks = tracks.filter {
            it.id.token == observation.token && it.visibility == TrackVisibility.VISIBLE &&
                it.lifecycle in setOf(TrackLifecycle.TENTATIVE, TrackLifecycle.CONFIRMED) &&
                it.lastSeenCaptureNs == observation.captureTimestampNs &&
                it.supports.lastOrNull()?.observationId == observation.observationId
        }.groupBy { it.supports.last().candidateId }
        val objects = batch.detections.map {
            val id = TrackingInputs.candidateId(it)
            val track = currentTracks[id]?.singleOrNull()?.takeIf { track -> track.lastBox == it.box }
            SpatialObject(ObservationLink(observation.observationId, id), track?.id,
                track?.uncertainty.orEmpty() + TrackUncertainty.IDENTITY_UNVERIFIED, it.box)
        }
        if (objects.map { it.detection.candidateId }.distinct().size != objects.size) {
            return SpatialResult.Rejected(SpatialFailure.INVALID_INPUT)
        }
        val support = planeSupport.filter { it.observation == observation }.groupBy { it.candidateId }
        val pairs = buildList {
            for (i in objects.indices) for (j in i + 1 until objects.size) {
                failure()?.let { return it }
                val subject = objects[i]
                val reference = objects[j]
                val (status, geometry) = tableGeometry(subject, reference, table, support, batch)
                add(SpatialPair(subject, reference, imageGeometry(subject.box, reference.box, batch.mapping, observation.deadlineNs),
                    status, geometry))
            }
        }
        val time = now()
        failure(time)?.let { return it }
        val availability = availability(table, batch, time)
        val freshPairs = pairs.map { pair ->
            if (pair.table != null && pair.table.deadlineElapsedNs <= time) {
                pair.copy(tableStatus = if (availability == TableAvailability.INVALIDATED) PairTableStatus.INVALIDATED
                    else PairTableStatus.PLANE_SUPPORT_REQUIRED, table = null)
            } else if (availability == TableAvailability.INVALIDATED) {
                pair.copy(tableStatus = PairTableStatus.INVALIDATED, table = null)
            } else pair
        }
        failure(time)?.let { return it }
        return SpatialResult.Candidates(observation, availability, freshPairs)
    }

    private fun availability(table: TableContext?, batch: DetectionResult.Candidates, time: Long): TableAvailability =
        when {
            table == null -> TableAvailability.UNAVAILABLE
            table.calibration.applies(batch.observation, batch.mapping, table, time) -> TableAvailability.APPLICABLE
            else -> TableAvailability.INVALIDATED
        }

    private fun tableGeometry(subject: SpatialObject, reference: SpatialObject, table: TableContext?,
        support: Map<String, List<PlaneSupport>>, batch: DetectionResult.Candidates): Pair<PairTableStatus, PairGeometry?> {
        val time = now()
        if (table == null) return PairTableStatus.UNAVAILABLE to null
        if (availability(table, batch, time) != TableAvailability.APPLICABLE) return PairTableStatus.INVALIDATED to null
        fun point(objectInPair: SpatialObject) = support[objectInPair.detection.candidateId]?.singleOrNull()?.takeIf {
            time < it.deadlineElapsedNs && it.imagePoint.x in objectInPair.box.left..objectInPair.box.right &&
                it.imagePoint.y in objectInPair.box.top..objectInPair.box.bottom
        }
        val a = point(subject) ?: return PairTableStatus.PLANE_SUPPORT_REQUIRED to null
        val b = point(reference) ?: return PairTableStatus.PLANE_SUPPORT_REQUIRED to null
        val transform = table.calibration
        if (a.supportId == b.supportId || a.supportId in transform.supportIds || b.supportId in transform.supportIds) {
            return PairTableStatus.PLANE_SUPPORT_REQUIRED to null
        }
        val p = transform.map(a.imagePoint) ?: return PairTableStatus.OUTSIDE_CALIBRATION to null
        val q = transform.map(b.imagePoint) ?: return PairTableStatus.OUTSIDE_CALIBRATION to null
        val margin = .02 + 2 * transform.maxCheckError
        val relations = buildSet {
            if (abs(p.x - q.x) > margin) add(if (p.x < q.x) SpatialRelation.LOWER_TABLE_X else SpatialRelation.HIGHER_TABLE_X)
            if (abs(p.y - q.y) > margin) add(if (p.y < q.y) SpatialRelation.LOWER_TABLE_Y else SpatialRelation.HIGHER_TABLE_Y)
        }
        val uncertainty = buildSet {
            add(SpatialUncertainty.IDENTITY_UNVERIFIED)
            if (relations.size != 2) add(SpatialUncertainty.TABLE_AXIS_UNRESOLVED)
        }
        return PairTableStatus.EVALUATED to PairGeometry(SpatialFrame.TABLE, relations, uncertainty,
            minOf(batch.observation.deadlineNs, transform.source.deadlineElapsedNs, a.deadlineElapsedNs, b.deadlineElapsedNs),
            calibrationSource = transform.source, supportIds = transform.supportIds + listOf(a.supportId, b.supportId))
    }

    private fun imageGeometry(a: ImageBox, b: ImageBox, mapping: DetectionImageMapping, deadline: Long): PairGeometry {
        val relations = mutableSetOf<SpatialRelation>()
        val uncertainty = mutableSetOf(SpatialUncertainty.IDENTITY_UNVERIFIED)
        val dx = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val dy = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (dx > EDGE && dy > EDGE) relations.add(SpatialRelation.OVERLAPS)
        else if (dx >= -EDGE && dy >= -EDGE) uncertainty.add(SpatialUncertainty.OVERLAP_BOUNDARY)

        val cropLeft = mapping.cropLeft.toDouble() / mapping.sourceWidth
        val cropTop = mapping.cropTop.toDouble() / mapping.sourceHeight
        val cropRight = (mapping.cropLeft + mapping.cropWidth).toDouble() / mapping.sourceWidth
        val cropBottom = (mapping.cropTop + mapping.cropHeight).toDouble() / mapping.sourceHeight
        val partial = listOf(a, b).any { it.left <= cropLeft + EDGE || it.top <= cropTop + EDGE ||
            it.right >= cropRight - EDGE || it.bottom >= cropBottom - EDGE }
        if (partial) {
            uncertainty.add(SpatialUncertainty.PARTIAL_BOX)
            return PairGeometry(SpatialFrame.IMAGE, relations.toSet(), uncertainty.toSet(), deadline)
        }
        when {
            b.left - a.right > ORDER -> relations.add(SpatialRelation.LEFT_OF)
            a.left - b.right > ORDER -> relations.add(SpatialRelation.RIGHT_OF)
            else -> uncertainty.add(SpatialUncertainty.HORIZONTAL_UNRESOLVED)
        }
        when {
            b.top - a.bottom > ORDER -> relations.add(SpatialRelation.ABOVE)
            a.top - b.bottom > ORDER -> relations.add(SpatialRelation.BELOW)
            else -> uncertainty.add(SpatialUncertainty.VERTICAL_UNRESOLVED)
        }
        fun clearance(inner: ImageBox, outer: ImageBox) = minOf(inner.left - outer.left, inner.top - outer.top,
            outer.right - inner.right, outer.bottom - inner.bottom)
        val within = clearance(a, b)
        val encloses = clearance(b, a)
        when {
            within > EDGE -> relations.add(SpatialRelation.BOX_WITHIN)
            encloses > EDGE -> relations.add(SpatialRelation.BOX_ENCLOSES)
            maxOf(within, encloses) >= -EDGE -> uncertainty.add(SpatialUncertainty.CONTAINMENT_BOUNDARY)
        }
        val distance = hypot((a.left + a.right - b.left - b.right) / 2, (a.top + a.bottom - b.top - b.bottom) / 2)
        when {
            distance < .12 -> relations.add(SpatialRelation.IMAGE_NEAR)
            distance <= .16 -> uncertainty.add(SpatialUncertainty.PROXIMITY_BOUNDARY)
        }
        return PairGeometry(SpatialFrame.IMAGE, relations.toSet(), uncertainty.toSet(), deadline, distance)
    }

    private companion object {
        const val EDGE = .01
        const val ORDER = .02
    }
}
