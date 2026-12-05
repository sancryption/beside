package com.beside.core.spatial

import com.beside.core.detection.DetectionImageMapping
import com.beside.core.detection.DetectionObservation
import java.util.Collections
import kotlin.math.abs
import kotlin.math.hypot

data class PlanePoint(val x: Double, val y: Double) {
    init { require(x in 0.0..1.0 && y in 0.0..1.0) }
}

data class PlanarCorrespondence(val image: PlanePoint, val table: PlanePoint, val supportId: String) {
    init { require(supportId.isNotBlank()) }
}

/** Unitless plane coordinates with explicitly identified origin, positive axes and handedness. */
data class TableFrame(val id: String, val origin: String, val positiveX: String, val positiveY: String,
    val handedness: Handedness) {
    init { require(listOf(id, origin, positiveX, positiveY).all { it.isNotBlank() } && positiveX != positiveY) }
}
enum class Handedness { RIGHT_HANDED, LEFT_HANDED }

data class CalibrationSource(
    val version: String,
    val table: TableFrame,
    val observation: DetectionObservation,
    val mapping: DetectionImageMapping,
    val sceneEpoch: String,
    val deadlineElapsedNs: Long,
) {
    init {
        require(version.isNotBlank() && sceneEpoch.isNotBlank())
        require(deadlineElapsedNs > observation.receivedElapsedNs)
    }
}

enum class CalibrationFailure { INVALID_CORRESPONDENCES, DEGENERATE, CHECK_RESIDUAL }
sealed interface CalibrationFit {
    data class Rejected(val reason: CalibrationFailure) : CalibrationFit
    data class Valid(val transform: PlanarCalibration) : CalibrationFit
}

enum class SceneContinuity { VALIDATED, UNKNOWN, CAMERA_MOVED, TABLE_OR_REFERENCE_MOVED }
data class TableContext(val calibration: PlanarCalibration, val sceneEpoch: String, val continuity: SceneContinuity)

/** Four boundary anchors and separate validation points. Mapping is confined to the anchor hull. */
class PlanarCalibration private constructor(
    val source: CalibrationSource,
    private val anchors: List<PlanePoint>,
    private val center: PlanePoint,
    private val matrix: DoubleArray,
    val supportIds: List<String>,
    val maxCheckError: Double,
) {
    internal fun map(point: PlanePoint): PlanePoint? {
        if (!inside(anchors, point)) return null
        return project(matrix, center, point)?.let { (x, y) ->
            if (x in -EPS..1 + EPS && y in -EPS..1 + EPS) {
                PlanePoint(x.coerceIn(0.0, 1.0), y.coerceIn(0.0, 1.0))
            } else null
        }
    }

    internal fun applies(observation: DetectionObservation, mapping: DetectionImageMapping,
        context: TableContext, now: Long): Boolean =
        context.continuity == SceneContinuity.VALIDATED && source.sceneEpoch == context.sceneEpoch &&
            source.mapping == mapping && source.observation.token == observation.token &&
            source.observation.captureClockDomainId == observation.captureClockDomainId &&
            source.observation.captureTimestampNs <= observation.captureTimestampNs &&
            source.observation.receivedElapsedNs <= observation.receivedElapsedNs &&
            observation.receivedElapsedNs < source.deadlineElapsedNs && now < source.deadlineElapsedNs

    companion object {
        private const val EPS = 1e-9
        private const val MIN_TURN = .002
        private const val MIN_DENOMINATOR = .05
        const val MAX_CHECK_ERROR = .01

        fun fit(source: CalibrationSource, anchors: List<PlanarCorrespondence>,
            checks: List<PlanarCorrespondence>): CalibrationFit {
            val invalid = CalibrationFit.Rejected(CalibrationFailure.INVALID_CORRESPONDENCES)
            val degenerate = CalibrationFit.Rejected(CalibrationFailure.DEGENERATE)
            if (anchors.size != 4 || checks.size !in 1..12) return invalid
            val all = anchors + checks
            if (all.map { it.supportId }.distinct().size != all.size ||
                all.map { it.image }.distinct().size != all.size ||
                all.map { it.table }.distinct().size != all.size) return invalid
            val image = anchors.map { it.image }
            val table = anchors.map { it.table }
            if (!convex(image) || !convex(table)) return degenerate
            if (checks.any { !inside(image, it.image, interior = true) || !inside(table, it.table, interior = true) }) {
                return invalid
            }
            val center = PlanePoint(image.map { it.x }.average(), image.map { it.y }.average())
            val rows = anchors.flatMap { (p, q) ->
                val x = p.x - center.x
                val y = p.y - center.y
                listOf(doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -q.x*x, -q.x*y, q.x),
                    doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -q.y*x, -q.y*y, q.y))
            }
            val matrix = solve(rows) ?: return degenerate
            // The denominator is affine. Testing all hull vertices bounds it everywhere inside.
            if (image.any { denominator(matrix, center, it) < MIN_DENOMINATOR }) return degenerate
            if (anchors.any { error(matrix, center, it) > EPS }) return degenerate
            val maxError = checks.maxOf { error(matrix, center, it) }
            if (maxError > MAX_CHECK_ERROR) return CalibrationFit.Rejected(CalibrationFailure.CHECK_RESIDUAL)
            return CalibrationFit.Valid(PlanarCalibration(source, image, center, matrix,
                Collections.unmodifiableList(all.map { it.supportId }), maxError))
        }

        private fun cross(a: PlanePoint, b: PlanePoint, p: PlanePoint) =
            (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)

        private fun convex(points: List<PlanePoint>): Boolean {
            val turns = points.indices.map { cross(points[it], points[(it + 1) % 4], points[(it + 2) % 4]) }
            return turns.all { it > MIN_TURN } || turns.all { it < -MIN_TURN }
        }

        private fun inside(hull: List<PlanePoint>, point: PlanePoint, interior: Boolean = false): Boolean {
            val orientation = if (cross(hull[0], hull[1], hull[2]) > 0) 1 else -1
            val limit = if (interior) EPS else -EPS
            return hull.indices.all { cross(hull[it], hull[(it + 1) % 4], point) * orientation >= limit }
        }

        /** Gaussian elimination with partial pivoting on the bounded 8 by 9 augmented system. */
        private fun solve(rows: List<DoubleArray>): DoubleArray? {
            for (column in rows.indices) {
                val pivot = (column until rows.size).maxBy { abs(rows[it][column]) }
                val divisor = rows[pivot][column]
                if (abs(divisor) < EPS) return null
                for (j in column..rows.size) rows[pivot][j] /= divisor
                if (pivot != column) for (j in column..rows.size) {
                    val value = rows[column][j]
                    rows[column][j] = rows[pivot][j]
                    rows[pivot][j] = value
                }
                for (row in rows.indices) {
                    if (row == column) continue
                    val factor = rows[row][column]
                    for (j in column..rows.size) rows[row][j] -= factor * rows[column][j]
                }
            }
            return DoubleArray(rows.size) { rows[it].last() }.takeIf { it.all(Double::isFinite) }
        }

        private fun denominator(h: DoubleArray, center: PlanePoint, p: PlanePoint) =
            h[6] * (p.x - center.x) + h[7] * (p.y - center.y) + 1

        private fun project(h: DoubleArray, center: PlanePoint, p: PlanePoint): Pair<Double, Double>? {
            val x = p.x - center.x
            val y = p.y - center.y
            val w = denominator(h, center, p)
            if (w < MIN_DENOMINATOR) return null
            return (h[0]*x + h[1]*y + h[2])/w to (h[3]*x + h[4]*y + h[5])/w
        }

        private fun error(h: DoubleArray, center: PlanePoint, match: PlanarCorrespondence): Double =
            project(h, center, match.image)?.let { (x, y) -> hypot(x - match.table.x, y - match.table.y) }
                ?: Double.POSITIVE_INFINITY
    }
}
