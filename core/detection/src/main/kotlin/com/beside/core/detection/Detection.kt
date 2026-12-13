package com.beside.core.detection

import com.beside.core.safety.CaptureToken
import java.util.PriorityQueue
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

/** Implementation-local experiments, not the unfrozen canonical DetectionBatch schema. */
enum class DetectorEncoding { YOLOX_GRID, NANODET_PLUS_DFL, YOLOE_XYWH }

internal const val MAX_DETECTOR_CLASSES = 384

data class DetectorArtifact(
    val modelId: String,
    val weightsSha256: String,
    val runtimeId: String,
    val encoding: DetectorEncoding,
    val inputSide: Int,
    val classCount: Int,
) {
    init {
        require(modelId.isNotBlank() && modelId.length <= 128)
        require(weightsSha256.matches(Regex("[a-f0-9]{64}")))
        require(runtimeId.isNotBlank() && runtimeId.length <= 128)
        require(inputSide in 32..640 && inputSide % 32 == 0)
        require(classCount in 1..if (encoding == DetectorEncoding.YOLOE_XYWH) MAX_DETECTOR_CLASSES else 80)
    }
    val strides: List<Int> get() = when (encoding) {
        DetectorEncoding.YOLOX_GRID, DetectorEncoding.YOLOE_XYWH -> listOf(8, 16, 32)
        DetectorEncoding.NANODET_PLUS_DFL -> listOf(8, 16, 32, 64)
    }
    val rows: Int get() = strides.sumOf { ceil(inputSide.toDouble() / it).toInt().let { side -> side * side } }
    val columns: Int get() = classCount + when (encoding) {
        DetectorEncoding.YOLOX_GRID -> 5
        DetectorEncoding.NANODET_PLUS_DFL -> 32
        DetectorEncoding.YOLOE_XYWH -> 4
    }
    val classOffset: Int get() = when (encoding) {
        DetectorEncoding.YOLOX_GRID -> 5
        DetectorEncoding.NANODET_PLUS_DFL -> 0
        DetectorEncoding.YOLOE_XYWH -> 4
    }
}

/** Required explicit benchmark configuration. Scores and thresholds are not calibrated confidence. */
data class DetectionPolicy(
    val scoreThreshold: Float, val nmsIou: Float, val preNmsLimit: Int, val resultLimit: Int,
    val minimumClassGap: Float = 0f,
) {
    val version: String get() = if (minimumClassGap == 0f) "det-experiment-0.1.0"
        else "det-experiment-0.2.0-gap-$minimumClassGap"
    init {
        require(scoreThreshold.isFinite() && scoreThreshold > 0f && scoreThreshold <= 1f)
        require(nmsIou.isFinite() && nmsIou in 0f..1f)
        require(preNmsLimit in 1..1000 && resultLimit in 1..preNmsLimit)
        require(minimumClassGap.isFinite() && minimumClassGap in 0f..1f)
    }
}

/** Maps network pixels to normalized, unrotated source IMAGE coordinates; no USER/TABLE claim. */
data class DetectionImageMapping(
    val sourceWidth: Int, val sourceHeight: Int, val inputSide: Int, val topLeftLetterbox: Boolean,
    val cropLeft: Int = 0, val cropTop: Int = 0, val cropWidth: Int = sourceWidth,
    val cropHeight: Int = sourceHeight, val rotationDegrees: Int = 0, val centeredLetterbox: Boolean = false,
) {
    init {
        require(sourceWidth in 1..32768 && sourceHeight in 1..32768 && inputSide in 32..640)
        require(cropWidth in 1..sourceWidth && cropHeight in 1..sourceHeight &&
            cropLeft in 0..sourceWidth - cropWidth && cropTop in 0..sourceHeight - cropHeight)
        require(rotationDegrees in listOf(0, 90, 180, 270))
        require(!centeredLetterbox || !topLeftLetterbox)
    }
    val uprightWidth get() = if (rotationDegrees % 180 == 0) cropWidth else cropHeight
    val uprightHeight get() = if (rotationDegrees % 180 == 0) cropHeight else cropWidth
    private val sharedScale get() = minOf(inputSide.toDouble() / uprightWidth, inputSide.toDouble() / uprightHeight)
    val centeredWidth get() = (uprightWidth * sharedScale).roundToInt().coerceAtLeast(1)
    val centeredHeight get() = (uprightHeight * sharedScale).roundToInt().coerceAtLeast(1)
    val padLeft get() = if (centeredLetterbox) (inputSide - centeredWidth) / 2 else 0
    val padTop get() = if (centeredLetterbox) (inputSide - centeredHeight) / 2 else 0
    val scaleX get() = when {
        topLeftLetterbox -> sharedScale
        centeredLetterbox -> centeredWidth.toDouble() / uprightWidth
        else -> inputSide.toDouble() / uprightWidth
    }
    val scaleY get() = when {
        topLeftLetterbox -> sharedScale
        centeredLetterbox -> centeredHeight.toDouble() / uprightHeight
        else -> inputSide.toDouble() / uprightHeight
    }

    fun sourceBox(left: Double, top: Double, right: Double, bottom: Double): ImageBox? {
        val l = ((left - padLeft) / scaleX / uprightWidth).coerceIn(0.0, 1.0)
        val t = ((top - padTop) / scaleY / uprightHeight).coerceIn(0.0, 1.0)
        val r = ((right - padLeft) / scaleX / uprightWidth).coerceIn(0.0, 1.0)
        val b = ((bottom - padTop) / scaleY / uprightHeight).coerceIn(0.0, 1.0)
        if (!(l < r && t < b)) return null
        val upright = when (rotationDegrees) {
            90 -> ImageBox(t, 1 - r, b, 1 - l)
            180 -> ImageBox(1 - r, 1 - b, 1 - l, 1 - t)
            270 -> ImageBox(1 - b, l, 1 - t, r)
            else -> ImageBox(l, t, r, b)
        }
        return ImageBox((cropLeft + upright.left * cropWidth) / sourceWidth,
            (cropTop + upright.top * cropHeight) / sourceHeight,
            (cropLeft + upright.right * cropWidth) / sourceWidth,
            (cropTop + upright.bottom * cropHeight) / sourceHeight)
    }
}

data class ImageBox(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    init {
        require(listOf(left, top, right, bottom).all { it.isFinite() && it in 0.0..1.0 })
        require(left < right && top < bottom)
    }
    fun iou(other: ImageBox): Double {
        val overlap = maxOf(0.0, minOf(right, other.right) - maxOf(left, other.left)) *
            maxOf(0.0, minOf(bottom, other.bottom) - maxOf(top, other.top))
        return overlap / ((right - left) * (bottom - top) +
            (other.right - other.left) * (other.bottom - other.top) - overlap)
    }
}

data class DetectionObservation(
    val observationId: String,
    val token: CaptureToken,
    val receivedElapsedNs: Long,
    val deadlineNs: Long,
    val captureTimestampNs: Long,
    val captureClockDomainId: String,
) {
    init {
        require(observationId.isNotBlank() && observationId.length <= 256)
        require(receivedElapsedNs >= 0 && deadlineNs > receivedElapsedNs)
        require(captureTimestampNs >= 0 && captureClockDomainId.isNotBlank() && captureClockDomainId.length <= 128)
    }
}

data class DetectionCandidate(val classIndex: Int, val scoreRaw: Float, val box: ImageBox, val tensorRow: Int)
enum class DetectionFailure { CANCELLED, EXPIRED, INVALID_INPUT, INVALID_OUTPUT, RUNTIME_UNAVAILABLE }
sealed interface DetectionResult {
    data class Rejected(val reason: DetectionFailure) : DetectionResult
    data class Candidates(
        val observation: DetectionObservation,
        val artifact: DetectorArtifact,
        val policy: DetectionPolicy,
        val mapping: DetectionImageMapping,
        val finishedElapsedNs: Long,
        val detections: List<DetectionCandidate>,
        val preNmsDiscarded: Int,
        val resultLimitDiscarded: Int,
    ) : DetectionResult
}

/** Native implementations must finish reading input before returning; no asynchronous launch contract. */
fun interface SynchronousDetectorRuntime { fun infer(inputNchwBgr: FloatArray): FloatArray }

/** No frame ownership, state mutation, logging, persistence or communication authority. */
class CandidateDetectorAdapter(
    private val artifact: DetectorArtifact,
    private val policy: DetectionPolicy,
    private val nowNs: () -> Long,
    private val admits: (CaptureToken) -> Boolean,
) {
    private val order = compareByDescending<DetectionCandidate> { it.scoreRaw }.thenBy { it.tensorRow }.thenBy { it.classIndex }

    private fun rejection(observation: DetectionObservation): DetectionFailure? = when {
        !admits(observation.token) -> DetectionFailure.CANCELLED
        nowNs() < observation.receivedElapsedNs || nowNs() >= observation.deadlineNs -> DetectionFailure.EXPIRED
        else -> null
    }

    private fun validMapping(mapping: DetectionImageMapping) = mapping.inputSide == artifact.inputSide &&
        mapping.topLeftLetterbox == (artifact.encoding == DetectorEncoding.YOLOX_GRID) &&
        mapping.centeredLetterbox == (artifact.encoding == DetectorEncoding.YOLOE_XYWH)

    fun detect(input: FloatArray, observation: DetectionObservation, mapping: DetectionImageMapping,
               runtime: SynchronousDetectorRuntime): DetectionResult {
        rejection(observation)?.let { return DetectionResult.Rejected(it) }
        if (!validMapping(mapping) || input.size != 3 * artifact.inputSide * artifact.inputSide || input.any { !it.isFinite() })
            return DetectionResult.Rejected(DetectionFailure.INVALID_INPUT)
        val output = try { runtime.infer(input) } catch (_: Exception) {
            return DetectionResult.Rejected(rejection(observation) ?: DetectionFailure.RUNTIME_UNAVAILABLE)
        }
        return decode(output, observation, mapping)
    }

    /** Synchronous caller-owned output; neither array is retained. Shape/encoding must be pinned, never guessed. */
    fun decode(output: FloatArray, observation: DetectionObservation, mapping: DetectionImageMapping): DetectionResult {
        rejection(observation)?.let { return DetectionResult.Rejected(it) }
        if (!validMapping(mapping))
            return DetectionResult.Rejected(DetectionFailure.INVALID_INPUT)
        if (output.size != artifact.rows * artifact.columns || output.any { !it.isFinite() })
            return DetectionResult.Rejected(DetectionFailure.INVALID_OUTPUT)
        val heap = PriorityQueue(policy.preNmsLimit, order.reversed())
        var eligible = 0
        var row = 0
        for (stride in artifact.strides) {
            val side = ceil(artifact.inputSide.toDouble() / stride).toInt()
            for (y in 0 until side) for (x in 0 until side) {
                rejection(observation)?.let { return DetectionResult.Rejected(it) }
                val base = row * artifact.columns
                val classOffset = artifact.classOffset
                val objectness = if (classOffset == 5) output[base + 4] else 1f
                if (objectness !in 0f..1f) return DetectionResult.Rejected(DetectionFailure.INVALID_OUTPUT)
                val classes = 0 until artifact.classCount
                val yoloe = artifact.encoding == DetectorEncoding.YOLOE_XYWH
                var bestClass = -1
                var bestScore = -1f
                var nextScore = -1f
                for (cls in classes) {
                    val score = output[base + classOffset + cls]
                    if (score !in 0f..1f) return DetectionResult.Rejected(DetectionFailure.INVALID_OUTPUT)
                    if (yoloe) {
                        if (score > bestScore) {
                            nextScore = bestScore
                            bestScore = score
                            bestClass = cls
                        } else if (score > nextScore) nextScore = score
                    }
                }
                val box = if (yoloe) {
                    val cx = output[base].toDouble()
                    val cy = output[base + 1].toDouble()
                    val w = output[base + 2].toDouble()
                    val h = output[base + 3].toDouble()
                    if (w <= 0.0 || h <= 0.0) return DetectionResult.Rejected(DetectionFailure.INVALID_OUTPUT)
                    mapping.sourceBox(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
                } else if (classOffset == 5) {
                    val cx = (output[base].toDouble() + x) * stride
                    val cy = (output[base + 1].toDouble() + y) * stride
                    val w = exp(output[base + 2].toDouble()) * stride
                    val h = exp(output[base + 3].toDouble()) * stride
                    if (!w.isFinite() || !h.isFinite() || w <= 0.0 || h <= 0.0)
                        return DetectionResult.Rejected(DetectionFailure.INVALID_OUTPUT)
                    mapping.sourceBox(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
                } else {
                    val distance = DoubleArray(4) { edge ->
                        val start = base + artifact.classCount + edge * 8
                        val max = (0..7).maxOf { output[start + it].toDouble() }
                        var sum = 0.0
                        var weighted = 0.0
                        for (bin in 0..7) {
                            val weight = exp(output[start + bin].toDouble() - max)
                            sum += weight
                            weighted += bin * weight
                        }
                        stride * weighted / sum
                    }
                    mapping.sourceBox(x * stride - distance[0], y * stride - distance[1],
                        x * stride + distance[2], y * stride + distance[3])
                }
                val clearClass = nextScore < 0f || bestScore - nextScore >= policy.minimumClassGap
                val candidates = if (yoloe) bestClass..bestClass else classes
                if (box != null && clearClass) for (cls in candidates) {
                    val score = objectness * output[base + classOffset + cls]
                    if (score >= policy.scoreThreshold) {
                        eligible++
                        val candidate = DetectionCandidate(cls, score, box, row)
                        if (heap.size < policy.preNmsLimit) heap.add(candidate)
                        else if (order.compare(candidate, heap.peek()) < 0) { heap.poll(); heap.add(candidate) }
                    }
                }
                row++
            }
        }
        val selected = mutableListOf<DetectionCandidate>()
        var capped = 0
        for (candidate in heap.sortedWith(order)) {
            rejection(observation)?.let { return DetectionResult.Rejected(it) }
            // Class-aware NMS retains competing semantic labels. Equality at IoU is retained.
            if (selected.none { it.classIndex == candidate.classIndex && it.box.iou(candidate.box) > policy.nmsIou }) {
                // Keep suppressed-class accounting independent of the result cap (at most 1000 entries).
                selected.add(candidate)
                if (selected.size > policy.resultLimit) capped++
            }
        }
        rejection(observation)?.let { return DetectionResult.Rejected(it) }
        val finished = nowNs()
        if (finished < observation.receivedElapsedNs || finished >= observation.deadlineNs)
            return DetectionResult.Rejected(DetectionFailure.EXPIRED)
        return DetectionResult.Candidates(observation, artifact, policy, mapping, finished,
            selected.take(policy.resultLimit), maxOf(0, eligible - policy.preNmsLimit), capped)
    }
}
