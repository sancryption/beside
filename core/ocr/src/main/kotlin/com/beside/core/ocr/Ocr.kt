package com.beside.core.ocr

import com.beside.core.detection.ImageBox
import com.beside.core.safety.CaptureToken

/** Implementation-local candidates; no canonical evidence schema or identity decision is adopted. */
data class PixelRegion(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init { require(left >= 0 && top >= 0 && right > left && bottom > top) }
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

data class OcrObservation(
    val observationId: String,
    val token: CaptureToken,
    val captureTimestampNs: Long,
    val captureClockDomain: String,
    val receivedElapsedNs: Long,
) {
    init {
        require(observationId.isNotBlank() && observationId.length <= 256)
        require(captureTimestampNs >= 0 && captureClockDomain.isNotBlank() && captureClockDomain.length <= 128)
        require(receivedElapsedNs >= 0)
    }
}

data class OcrObjectRegion(val candidateId: String, val observationId: String, val box: ImageBox) {
    init { require(candidateId.isNotBlank() && candidateId.length <= 128 && observationId.isNotBlank()) }
}

data class OcrRequest(
    val requestId: String,
    val observation: OcrObservation,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val roi: PixelRegion,
    val rotationDegrees: Int,
    val deadlineElapsedNs: Long,
    val localOcrConsent: Boolean,
    val objects: List<OcrObjectRegion> = emptyList(),
) {
    init {
        require(requestId.isNotBlank() && requestId.length <= 128)
        require(sourceWidth in 1..32768 && sourceHeight in 1..32768)
        require(roi.right <= sourceWidth && roi.bottom <= sourceHeight)
        require(rotationDegrees in listOf(0, 90, 180, 270))
        require(deadlineElapsedNs > observation.receivedElapsedNs)
        require(deadlineElapsedNs - observation.receivedElapsedNs <= 30_000_000_000L) // Bounded experimental work, not calibrated TTL.
        require(objects.size <= 64 && objects.map { it.candidateId }.distinct().size == objects.size)
        require(objects.all { it.observationId == observation.observationId }) // No stale-frame association.
    }
    val rotatedWidth: Int get() = if (rotationDegrees % 180 == 0) roi.width else roi.height
    val rotatedHeight: Int get() = if (rotationDegrees % 180 == 0) roi.height else roi.width

    /** SDK boxes are in the rotated crop; return original, unrotated full-source IMAGE coordinates. */
    fun sourceBox(box: PixelRegion): ImageBox? {
        if (box.right > rotatedWidth || box.bottom > rotatedHeight) return null
        fun inverse(x: Int, y: Int): Pair<Int, Int> = when (rotationDegrees) {
            0 -> x to y
            90 -> y to (roi.height - x)
            180 -> (roi.width - x) to (roi.height - y)
            else -> (roi.width - y) to x
        }
        val points = listOf(inverse(box.left, box.top), inverse(box.right, box.top),
            inverse(box.left, box.bottom), inverse(box.right, box.bottom))
        return ImageBox((roi.left + points.minOf { it.first }).toDouble() / sourceWidth,
            (roi.top + points.minOf { it.second }).toDouble() / sourceHeight,
            (roi.left + points.maxOf { it.first }).toDouble() / sourceWidth,
            (roi.top + points.maxOf { it.second }).toDouble() / sourceHeight)
    }
}

class RawOcrLine(val text: String, val box: PixelRegion?, val confidenceRaw: Float?) {
    override fun toString() = "RawOcrLine(text=REDACTED)"
}
enum class OcrUncertainty { IDENTITY_UNVERIFIED, NO_TEXT, MISSING_GEOMETRY, PARTIAL_LABEL_POSSIBLE, DUPLICATE_LABEL, ASSOCIATION_AMBIGUOUS, CONFLICTING_TEXT }
enum class OcrFailure { CONSENT_REQUIRED, CANCELLED, EXPIRED, BUSY, DUPLICATE_REQUEST, INVALID_INPUT, INVALID_OUTPUT, RESOURCE_LIMIT, SDK_UNAVAILABLE, CLOSED }
enum class OcrComparison { INCOMPARABLE, SAME_TEXT_UNVERIFIED, CONFLICTING_TEXT }

class OcrTextCandidate(
    val text: String,
    val box: ImageBox?,
    val confidenceRaw: Float?,
    val candidateObjectIds: List<String>,
    val uncertainty: Set<OcrUncertainty>,
) {
    override fun toString() = "OcrTextCandidate(text=REDACTED, identity=UNVERIFIED)"
}

sealed interface OcrResult {
    data class Rejected(val reason: OcrFailure) : OcrResult
    class Candidates(
        val request: OcrRequest,
        val finishedElapsedNs: Long,
        val lines: List<OcrTextCandidate>,
        val uncertainty: Set<OcrUncertainty>,
    ) : OcrResult {
        val candidateContractVersion = "ocr-candidate-0.1.0"
        val resourcePolicyVersion = "ocr-development-limits-0.1.0"
        val provider = "com.google.mlkit:text-recognition:16.0.1/bundled-latin"
        val modelVersion: String? = null // SDK does not expose a separately verified model artifact version.
        override fun toString() = "OcrCandidates(lines=${lines.size}, text=REDACTED, identity=UNVERIFIED)"
    }
}

/** One outstanding native read. Cancellation fences admission; it does not release SDK-owned pixels. */
class OcrJobFence(private val nowNs: () -> Long, private val admits: (CaptureToken) -> Boolean,
    private val retireGenerationIds: Boolean = false) {
    private var active: OcrRequest? = null
    private var cancelled = false
    private var closed = false
    private var requestToken: CaptureToken? = null
    private val usedIds = mutableSetOf<String>()
    @Synchronized fun begin(request: OcrRequest): OcrFailure? {
        if (closed) return OcrFailure.CLOSED
        invalid(request)?.let { return it }
        if (active != null) return OcrFailure.BUSY
        if (retireGenerationIds && requestToken != request.observation.token) {
            // The controller admits at most one capture generation. Retire its request IDs together.
            requestToken?.takeIf(admits)?.let { return OcrFailure.CANCELLED }
            usedIds.clear()
            requestToken = request.observation.token
        }
        if (request.requestId in usedIds) return OcrFailure.DUPLICATE_REQUEST
        if (usedIds.size >= 256) return OcrFailure.RESOURCE_LIMIT
        // Snapshot caller-owned collections before asynchronous use.
        active = request.copy(objects = request.objects.toList())
        usedIds.add(request.requestId)
        cancelled = false
        return null
    }
    private fun invalid(request: OcrRequest): OcrFailure? = when {
        !request.localOcrConsent -> OcrFailure.CONSENT_REQUIRED
        !admits(request.observation.token) -> OcrFailure.CANCELLED
        nowNs() < request.observation.receivedElapsedNs || nowNs() >= request.deadlineElapsedNs -> OcrFailure.EXPIRED
        request.roi.width > 1024 || request.roi.height > 1024 || request.roi.width.toLong() * request.roi.height > 524288 -> OcrFailure.RESOURCE_LIMIT
        else -> null
    }
    @Synchronized fun status(requestId: String): OcrFailure? {
        val request = active ?: return OcrFailure.CANCELLED
        if (request.requestId != requestId || cancelled || closed) return OcrFailure.CANCELLED
        return invalid(request)
    }
    @Synchronized fun cancel(requestId: String) { if (active?.requestId == requestId) cancelled = true }
    @Synchronized fun close() { closed = true; cancelled = true }
    @Synchronized fun busy(): Boolean = active != null
    @Synchronized fun complete(requestId: String, raw: List<RawOcrLine>?, failed: Boolean = false): OcrResult {
        val request = active ?: return OcrResult.Rejected(OcrFailure.CANCELLED)
        if (request.requestId != requestId) return OcrResult.Rejected(OcrFailure.CANCELLED)
        val rejection = status(requestId)
        active = null
        if (rejection != null) return OcrResult.Rejected(rejection)
        if (failed || raw == null) return OcrResult.Rejected(OcrFailure.SDK_UNAVAILABLE)
        val mapped = OcrCandidateMapper.map(request, raw, nowNs())
        val finished = nowNs()
        invalid(request)?.let { return OcrResult.Rejected(it) }
        return if (mapped is OcrResult.Candidates) OcrResult.Candidates(request, finished, mapped.lines, mapped.uncertainty) else mapped
    }
}

object OcrCandidateMapper {
    internal const val MAX_LINES = 128
    internal const val MAX_LINE_CHARS = 512
    internal const val MAX_TOTAL_CHARS = 8192

    fun map(request: OcrRequest, raw: List<RawOcrLine>, finishedNs: Long): OcrResult {
        if (finishedNs < request.observation.receivedElapsedNs || finishedNs >= request.deadlineElapsedNs)
            return OcrResult.Rejected(OcrFailure.EXPIRED)
        if (raw.size > MAX_LINES || raw.sumOf { it.text.length.toLong() } > MAX_TOTAL_CHARS)
            return OcrResult.Rejected(OcrFailure.RESOURCE_LIMIT)
        if (raw.any { it.text.length > MAX_LINE_CHARS || it.text.any { c -> c.isISOControl() } ||
                (it.confidenceRaw != null && (!it.confidenceRaw.isFinite() || it.confidenceRaw !in 0f..1f)) })
            return OcrResult.Rejected(OcrFailure.INVALID_OUTPUT)
        val nonempty = raw.filter { it.text.isNotBlank() }
        val normalized = nonempty.map { it.text.trim().replace(Regex("\\s+"), " ") }
        val duplicate = normalized.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        val lines = nonempty.mapIndexed { index, line ->
            val source = line.box?.let { request.sourceBox(it) }
            if (line.box != null && source == null) return OcrResult.Rejected(OcrFailure.INVALID_OUTPUT)
            // Strict containment only supplies geometric candidates, never attachment/identity proof.
            val ids = if (source == null) emptyList() else request.objects.filter { obj ->
                source.left >= obj.box.left && source.right <= obj.box.right &&
                    source.top >= obj.box.top && source.bottom <= obj.box.bottom
            }.map { it.candidateId }
            val flags = mutableSetOf(OcrUncertainty.IDENTITY_UNVERIFIED, OcrUncertainty.PARTIAL_LABEL_POSSIBLE)
            if (source == null) flags.add(OcrUncertainty.MISSING_GEOMETRY)
            if (ids.size != 1) flags.add(OcrUncertainty.ASSOCIATION_AMBIGUOUS)
            if (normalized[index] in duplicate) flags.add(OcrUncertainty.DUPLICATE_LABEL)
            OcrTextCandidate(line.text, source, line.confidenceRaw, ids, flags.toSet())
        }
        return OcrResult.Candidates(request, finishedNs, lines,
            if (lines.isEmpty()) setOf(OcrUncertainty.NO_TEXT, OcrUncertainty.IDENTITY_UNVERIFIED) else lines.flatMap { it.uncertainty }.toSet())
    }

    /** Explicit comparison only; no history cache, voting, correction or identity merge. */
    fun compare(a: OcrResult.Candidates, b: OcrResult.Candidates, candidateId: String): OcrComparison {
        // Candidate IDs are observation-local. Matching session/generation is no continuity evidence.
        // Cross-observation comparison awaits an explicit supported association contract.
        if (a.request.observation != b.request.observation) return OcrComparison.INCOMPARABLE
        val left = a.lines.filter { candidateId in it.candidateObjectIds }.map { it.text }.toSet()
        val right = b.lines.filter { candidateId in it.candidateObjectIds }.map { it.text }.toSet()
        return when {
            left.isEmpty() || right.isEmpty() -> OcrComparison.INCOMPARABLE
            left != right -> OcrComparison.CONFLICTING_TEXT
            else -> OcrComparison.SAME_TEXT_UNVERIFIED
        }
    }
}
