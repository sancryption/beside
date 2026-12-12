package com.beside.core.tracking

import com.beside.core.detection.*
import com.beside.core.ocr.*
import com.beside.core.safety.CaptureToken
import java.util.UUID
import kotlin.math.*

/** Explicit experiment configuration, never calibrated confidence or canonical world-state policy. */
data class TrackingPolicy(
    val lowScore: Float, val highScore: Float,
    val maxCenterDistance: Double, val minIou: Double,
    val ambiguityMargin: Double, val confirmationHits: Int,
    val lostAfterNs: Long, val expireAfterNs: Long, val maxReceiptAgeNs: Long,
    val maxTracks: Int, val maxCandidates: Int, val maxObservations: Int,
) {
    val version: String get() = "trk-experiment-0.1.0"
    init {
        require(lowScore.isFinite() && highScore.isFinite() && lowScore > 0 && highScore > lowScore && highScore <= 1)
        require(maxCenterDistance.isFinite() && maxCenterDistance in 0.001..1.0)
        require(minIou.isFinite() && minIou in 0.0..1.0)
        require(ambiguityMargin.isFinite() && ambiguityMargin in 0.0..1.0)
        require(confirmationHits in 2..20 && lostAfterNs in 1..10_000_000_000L)
        require(expireAfterNs > lostAfterNs && expireAfterNs <= 60_000_000_000L)
        require(maxReceiptAgeNs in 1..5_000_000_000L)
        require(maxTracks in 1..128 && maxCandidates in 1..64 && maxObservations in 1..100000)
    }
}

enum class TrackLifecycle { TENTATIVE, CONFIRMED, LOST, EXPIRED }
enum class TrackVisibility { VISIBLE, NOT_VISIBLE, UNKNOWN }
enum class TrackUncertainty { IDENTITY_UNVERIFIED, ASSOCIATION_AMBIGUOUS, SUSPECTED_SWITCH, CAMERA_MOVED, CAMERA_CONTINUITY_UNKNOWN, GAP, PREDICTED_OUT_OF_FRAME, DUPLICATE_LABEL, CONFLICTING_LABEL }
enum class TrackingFailure { CANCELLED, EXPIRED, STALE, CLOCK_DOMAIN, INVALID_INPUT, RESOURCE_LIMIT }
data class TrackId(val token: CaptureToken, val sequence: Long, val trackerNamespace: String)
data class ObservationLink(val observationId: String, val candidateId: String)

class TrackingCandidate(val candidateId: String, val classIndex: Int, val scoreRaw: Float,
    val box: ImageBox, val labels: Set<String> = emptySet()) {
    override fun toString() = "TrackingCandidate(labels=REDACTED)"
}

/** References supplied by an evidence owner; emitted only as an unverified link, never a merge. */
data class ReassociationSupport(val previousTrack: TrackId, val candidateId: String,
    val previousObservationId: String, val currentObservationId: String, val evidenceIds: List<String>)
data class ReassociationLink(val previousTrack: TrackId, val newTrack: TrackId, val evidenceIds: List<String>)

data class TrackingFrame(val observation: DetectionObservation, val candidates: List<TrackingCandidate>,
    val cameraMoved: Boolean = false, val reassociation: List<ReassociationSupport> = emptyList(),
    val supportDeadlineElapsedNs: Long? = null, val cameraContinuityUnknown: Boolean = false)

class TrackCandidateState(val id: TrackId, val lifecycle: TrackLifecycle, val visibility: TrackVisibility,
    val lastBox: ImageBox, val predictedBox: ImageBox?, val lastSeenCaptureNs: Long,
    val supports: List<ObservationLink>, val uncertainty: Set<TrackUncertainty>) {
    override fun toString() = "TrackCandidateState(id=$id, state=$lifecycle, identity=UNVERIFIED)"
}
sealed interface TrackingResult {
    data class Rejected(val reason: TrackingFailure) : TrackingResult
    data class Candidates(val observation: DetectionObservation, val tracks: List<TrackCandidateState>,
        val reassociation: List<ReassociationLink>, val policyVersion: String) : TrackingResult
}

/** Existing detector/OCR adapters stay unchanged. OCR must belong to this exact capture. */
object TrackingInputs {
    fun fromDetection(batch: DetectionResult.Candidates, ocr: OcrResult.Candidates? = null,
        cameraMoved: Boolean = false): TrackingFrame {
        val obs = batch.observation
        if (ocr != null) {
            val o = ocr.request.observation
            require(o.observationId == obs.observationId && o.token == obs.token &&
                o.captureTimestampNs == obs.captureTimestampNs && o.captureClockDomain == obs.captureClockDomainId &&
                o.receivedElapsedNs == obs.receivedElapsedNs)
            require(ocr.finishedElapsedNs >= o.receivedElapsedNs && ocr.finishedElapsedNs < ocr.request.deadlineElapsedNs)
            require(ocr.request.sourceWidth == batch.mapping.sourceWidth && ocr.request.sourceHeight == batch.mapping.sourceHeight)
        }
        return TrackingFrame(obs, batch.detections.map {
            // Caller may use these stable-within-observation IDs when requesting OCR object ROIs.
            val id = candidateId(it)
            TrackingCandidate(id, it.classIndex, it.scoreRaw, it.box,
                ocr?.lines?.filter { line -> line.candidateObjectIds == listOf(id) }
                    ?.map { line -> line.text }?.toSet() ?: emptySet())
        }, cameraMoved, supportDeadlineElapsedNs=ocr?.request?.deadlineElapsedNs)
    }
    fun candidateId(candidate: DetectionCandidate): String = "row-${candidate.tensorRow}-class-${candidate.classIndex}"
}

/** Session-local, bounded, synchronous candidate tracker. No media, output or world-state authority.
 * Two-stage high/low-score association follows the ByteTrack direction; this is an original,
 * conservative constant-velocity implementation, not a port or claimed reproduction of ByteTrack.
 */
class SessionCandidateTracker(private val token: CaptureToken, private val policy: TrackingPolicy,
    private val nowNs: () -> Long, private val admits: (CaptureToken) -> Boolean,
    private val trackerNamespace: String = UUID.randomUUID().toString()) : AutoCloseable {
    init { require(trackerNamespace.isNotBlank() && trackerNamespace.length <= 128) }
    private data class Track(val id: TrackId, val classIndex: Int, val labels: Set<String>,
        val box: ImageBox, val vx: Double, val vy: Double, val seen: Long, val hits: Int,
        val state: TrackLifecycle, val supports: List<ObservationLink>, val flags: Set<TrackUncertainty>)
    private var tracks = emptyList<Track>()
    private var sequence = 0L
    private var lastCapture = -1L
    private var clockDomain: String? = null
    private var lastObservationId: String? = null
    private val observationIds = mutableSetOf<String>()
    private var closed = false

    private fun rejected(obs: DetectionObservation): TrackingFailure? {
        if (closed || obs.token != token || !admits(token)) return TrackingFailure.CANCELLED
        val now = nowNs()
        if (now < obs.receivedElapsedNs || now >= obs.deadlineNs || now - obs.receivedElapsedNs > policy.maxReceiptAgeNs)
            return TrackingFailure.EXPIRED
        if (clockDomain != null && clockDomain != obs.captureClockDomainId) return TrackingFailure.CLOCK_DOMAIN
        if (obs.captureTimestampNs <= lastCapture || obs.observationId in observationIds) return TrackingFailure.STALE
        if (observationIds.size >= policy.maxObservations) return TrackingFailure.RESOURCE_LIMIT
        return null
    }
    private fun centerX(box: ImageBox) = (box.left + box.right) / 2
    private fun centerY(box: ImageBox) = (box.top + box.bottom) / 2
    private fun predict(t: Track, time: Long): ImageBox? {
        val dt = (time - t.seen) / 1e9
        val dx = t.vx * dt; val dy = t.vy * dt
        val l = t.box.left + dx; val r = t.box.right + dx
        val top = t.box.top + dy; val b = t.box.bottom + dy
        // Out-of-frame prediction is unknown geometry, never clamped into an apparent observation.
        return if (l < 0 || top < 0 || r > 1 || b > 1) null else ImageBox(l, top, r, b)
    }
    private fun labelConflict(t: Track, c: TrackingCandidate) = t.labels.isNotEmpty() && c.labels.isNotEmpty() && t.labels.intersect(c.labels).isEmpty()
    private fun cost(t: Track, c: TrackingCandidate, time: Long): Double {
        if (t.classIndex != c.classIndex || labelConflict(t,c) || c.labels.size > 1) return BLOCKED
        val predicted = predict(t,time) ?: return BLOCKED
        val distance = hypot(centerX(predicted)-centerX(c.box), centerY(predicted)-centerY(c.box))
        val iou = predicted.iou(c.box)
        if (distance > policy.maxCenterDistance || iou < policy.minIou) return BLOCKED
        return (1-iou) + distance / policy.maxCenterDistance
    }

    @Synchronized fun update(frame: TrackingFrame): TrackingResult {
        val obs = frame.observation
        rejected(obs)?.let { return TrackingResult.Rejected(it) }
        fun supportExpired() = frame.supportDeadlineElapsedNs?.let { nowNs() >= it } ?: false
        if(supportExpired()) return TrackingResult.Rejected(TrackingFailure.EXPIRED)
        if (frame.candidates.size > policy.maxCandidates || frame.reassociation.size > policy.maxCandidates)
            return TrackingResult.Rejected(TrackingFailure.RESOURCE_LIMIT)
        val candidates = frame.candidates.map { TrackingCandidate(it.candidateId,it.classIndex,it.scoreRaw,it.box,it.labels.toSet()) }
        if (candidates.any { it.candidateId.isBlank() || it.candidateId.length > 128 || it.classIndex !in 0 until MAX_DETECTOR_CLASSES ||
                !it.scoreRaw.isFinite() || it.scoreRaw !in 0f..1f || it.labels.size > 8 ||
                it.labels.any { label -> label.isBlank() || label.length > 512 || label.any(Char::isISOControl) } } ||
            candidates.map { it.candidateId }.distinct().size != candidates.size)
            return TrackingResult.Rejected(TrackingFailure.INVALID_INPUT)
        val supports = frame.reassociation.map { it.copy(evidenceIds=it.evidenceIds.toList()) }
        if (supports.any { support -> support.currentObservationId != obs.observationId ||
                candidates.none { it.candidateId == support.candidateId } ||
                tracks.none { it.id == support.previousTrack && it.supports.last().observationId == support.previousObservationId &&
                    (it.state == TrackLifecycle.LOST || it.state == TrackLifecycle.EXPIRED) } ||
                support.evidenceIds.size !in 1..16 || support.evidenceIds.any { it.isBlank() || it.length > 128 } })
            return TrackingResult.Rejected(TrackingFailure.INVALID_INPUT)
        // Work on private copies. Expiry/cancellation during association must commit nothing.
        var work = tracks.map { t ->
            val age = obs.captureTimestampNs - t.seen
            when {
                age >= policy.expireAfterNs -> t.copy(state=TrackLifecycle.EXPIRED)
                frame.cameraMoved -> t.copy(state=TrackLifecycle.LOST,flags=t.flags + TrackUncertainty.CAMERA_MOVED)
                age >= policy.lostAfterNs -> t.copy(state=TrackLifecycle.LOST,flags=t.flags + TrackUncertainty.GAP)
                else -> t
            }
        }.toMutableList()
        val eligible = work.indices.filter { work[it].state == TrackLifecycle.CONFIRMED || work[it].state == TrackLifecycle.TENTATIVE }.toMutableSet()
        val unused = candidates.indices.filter { candidates[it].scoreRaw >= policy.lowScore }.toMutableSet()
        val duplicateLabels = candidates.flatMap { it.labels }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        val uncertainCandidates = mutableSetOf<Int>()
        val matches = mutableMapOf<Int,Int>()
        for (high in listOf(true,false)) {
            val rows = eligible.sorted()
            val cols = unused.filter { (candidates[it].scoreRaw >= policy.highScore) == high }.sorted()
            if (rows.isEmpty() || cols.isEmpty()) continue
            val costs = Array(rows.size) { r -> DoubleArray(cols.size) { c -> cost(work[rows[r]],candidates[cols[c]],obs.captureTimestampNs) } }
            val ambiguousRows = mutableSetOf<Int>()
            val ambiguousCols = mutableSetOf<Int>()
            fun closePair(values: List<Pair<Int,Double>>): Boolean = values.size > 1 && values[1].second-values[0].second <= policy.ambiguityMargin
            for (r in rows.indices) {
                val options = cols.indices.map { it to costs[r][it] }.filter { it.second < BLOCKED }.sortedBy { it.second }
                if (closePair(options)) { ambiguousRows.add(r); ambiguousCols.addAll(options.map { it.first }) }
            }
            for (c in cols.indices) {
                val options = rows.indices.map { it to costs[it][c] }.filter { it.second < BLOCKED }.sortedBy { it.second }
                if (closePair(options)) { ambiguousCols.add(c); ambiguousRows.addAll(options.map { it.first }) }
            }
            for (r in ambiguousRows) {
                val i=rows[r];work[i]=work[i].copy(state=TrackLifecycle.LOST,
                    flags=work[i].flags + setOf(TrackUncertainty.ASSOCIATION_AMBIGUOUS,TrackUncertainty.SUSPECTED_SWITCH))
                eligible.remove(i)
            }
            uncertainCandidates.addAll(ambiguousCols.map { cols[it] })
            val matrix = Array(rows.size) { r -> DoubleArray(cols.size+rows.size) { c ->
                if (c >= cols.size) UNMATCHED else if (r in ambiguousRows || c in ambiguousCols) BLOCKED else costs[r][c]
            } }
            val assignment = minimumAssignment(matrix)
            for (r in rows.indices) {
                val c=assignment[r]
                if (c in cols.indices && matrix[r][c] < UNMATCHED) {
                    matches[rows[r]]=cols[c];eligible.remove(rows[r]);unused.remove(cols[c])
                }
            }
            // Ambiguous high-score candidates must never become low-stage assignments.
            unused.removeAll(ambiguousCols.map { cols[it] }.toSet())
        }
        work = work.mapIndexed { index,t ->
            val ci=matches[index]
            if (ci == null) {
                if (t.state == TrackLifecycle.EXPIRED) t else {
                    val conflict = candidates.any { c -> t.box.iou(c.box) > 0 && labelConflict(t,c) }
                    t.copy(state=TrackLifecycle.LOST, flags=t.flags + TrackUncertainty.GAP +
                        (if(predict(t,obs.captureTimestampNs)==null) setOf(TrackUncertainty.PREDICTED_OUT_OF_FRAME) else emptySet()) +
                        if (conflict) setOf(TrackUncertainty.CONFLICTING_LABEL,TrackUncertainty.SUSPECTED_SWITCH) else emptySet())
                }
            } else {
                val c=candidates[ci];val dt=(obs.captureTimestampNs-t.seen)/1e9
                val flags=mutableSetOf(TrackUncertainty.IDENTITY_UNVERIFIED)
                if (c.labels.any { it in duplicateLabels }) flags.add(TrackUncertainty.DUPLICATE_LABEL)
                t.copy(box=c.box, vx=(centerX(c.box)-centerX(t.box))/dt,vy=(centerY(c.box)-centerY(t.box))/dt,
                    labels=if(c.labels.isEmpty()) t.labels else c.labels,seen=obs.captureTimestampNs,hits=t.hits+1,
                    state=if(t.hits+1>=policy.confirmationHits) TrackLifecycle.CONFIRMED else TrackLifecycle.TENTATIVE,
                    supports=(t.supports+ObservationLink(obs.observationId,c.candidateId)).takeLast(2),flags=flags.toSet())
            }
        }.toMutableList()
        var nextSequence=sequence
        val links=mutableListOf<ReassociationLink>()
        val newCandidates=(unused+uncertainCandidates).filter { candidates[it].scoreRaw >= policy.highScore }.sorted()
        for (ci in newCandidates) {
            if(work.size>=policy.maxTracks) {
                val expired=work.indexOfFirst { it.state==TrackLifecycle.EXPIRED }
                if(expired<0) return TrackingResult.Rejected(TrackingFailure.RESOURCE_LIMIT)
                work.removeAt(expired)
            }
            val c=candidates[ci];val id=TrackId(token,++nextSequence,trackerNamespace)
            val flags=mutableSetOf(TrackUncertainty.IDENTITY_UNVERIFIED)
            if(ci in uncertainCandidates) flags.addAll(setOf(TrackUncertainty.ASSOCIATION_AMBIGUOUS,TrackUncertainty.SUSPECTED_SWITCH))
            if(frame.cameraMoved) flags.add(TrackUncertainty.CAMERA_MOVED)
            if(c.labels.size>1) flags.add(TrackUncertainty.CONFLICTING_LABEL)
            if(c.labels.any { it in duplicateLabels }) flags.add(TrackUncertainty.DUPLICATE_LABEL)
            work.add(Track(id,c.classIndex,c.labels,c.box,0.0,0.0,obs.captureTimestampNs,1,TrackLifecycle.TENTATIVE,
                listOf(ObservationLink(obs.observationId,c.candidateId)),flags.toSet()))
            supports.filter { it.candidateId==c.candidateId }.forEach { links.add(ReassociationLink(it.previousTrack,id,it.evidenceIds.toList())) }
        }
        rejected(obs)?.let { return TrackingResult.Rejected(it) }
        if(supportExpired()) return TrackingResult.Rejected(TrackingFailure.EXPIRED)
        tracks=work.toList();sequence=nextSequence;lastCapture=obs.captureTimestampNs
        clockDomain=obs.captureClockDomainId;lastObservationId=obs.observationId;observationIds.add(obs.observationId)
        return TrackingResult.Candidates(obs,tracks.map { t -> TrackCandidateState(t.id,t.state,
            if(t.state==TrackLifecycle.TENTATIVE || t.state==TrackLifecycle.CONFIRMED) TrackVisibility.VISIBLE
            else if(t.state==TrackLifecycle.LOST && TrackUncertainty.CAMERA_MOVED !in t.flags &&
                !frame.cameraContinuityUnknown) TrackVisibility.NOT_VISIBLE else TrackVisibility.UNKNOWN,
            t.box,if(t.state==TrackLifecycle.EXPIRED || frame.cameraMoved || frame.cameraContinuityUnknown ||
                TrackUncertainty.CAMERA_MOVED in t.flags) null else predict(t,obs.captureTimestampNs),t.seen,
            t.supports.toList(),if (frame.cameraContinuityUnknown) t.flags + TrackUncertainty.CAMERA_CONTINUITY_UNKNOWN
                else t.flags.toSet()) },links.toList(),policy.version)
    }

    /** A late sidecar can inform the next association only while its exact capture is still current. */
    @Synchronized fun annotateCurrent(batch: DetectionResult.Candidates, ocr: OcrResult.Candidates): Boolean {
        val observation = batch.observation
        fun current(): Boolean =
            !closed && observation.token == token && admits(token) &&
                lastCapture == observation.captureTimestampNs && lastObservationId == observation.observationId &&
                clockDomain == observation.captureClockDomainId &&
                nowNs() in ocr.finishedElapsedNs until minOf(observation.deadlineNs, ocr.request.deadlineElapsedNs)
        if (!current()) return false
        val candidates = try { TrackingInputs.fromDetection(batch, ocr).candidates }
            catch (_: IllegalArgumentException) { return false }
        val byId = candidates.filter { it.labels.isNotEmpty() }.associateBy { it.candidateId }
        val duplicate = byId.values.flatMap { it.labels }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        val updated = tracks.map { track ->
            val link = track.supports.last()
            val candidate = byId[link.candidateId]
            if (link.observationId != observation.observationId || candidate == null ||
                track.state !in setOf(TrackLifecycle.TENTATIVE, TrackLifecycle.CONFIRMED)) track
            else if (candidate.labels.size > 1 || labelConflict(track, candidate)) {
                track.copy(state = TrackLifecycle.LOST, vx = 0.0, vy = 0.0,
                    flags = track.flags + setOf(TrackUncertainty.CONFLICTING_LABEL, TrackUncertainty.SUSPECTED_SWITCH))
            } else if (candidate.labels.any { it in duplicate }) {
                track.copy(flags = track.flags + TrackUncertainty.DUPLICATE_LABEL)
            } else track.copy(labels = candidate.labels)
        }
        if (!current()) return false
        tracks = updated
        return true
    }
    @Synchronized override fun close() { closed=true;tracks=emptyList();observationIds.clear() }
    private companion object { const val BLOCKED=1e6;const val UNMATCHED=2.01 }
}

/** Rectangular Hungarian minimum-cost assignment; extra columns represent unmatched tracks. */
internal fun minimumAssignment(cost: Array<DoubleArray>): IntArray {
    val n=cost.size
    if(n==0) return IntArray(0)
    val m=cost[0].size
    require(m>=n && cost.all { it.size==m && it.all(Double::isFinite) })
    val u=DoubleArray(n+1);val v=DoubleArray(m+1);val p=IntArray(m+1);val way=IntArray(m+1)
    for(i in 1..n) {
        p[0]=i;var j0=0;val minv=DoubleArray(m+1){Double.POSITIVE_INFINITY};val used=BooleanArray(m+1)
        do {
            used[j0]=true;val i0=p[j0];var delta=Double.POSITIVE_INFINITY;var j1=0
            for(j in 1..m) if(!used[j]) {
                val cur=cost[i0-1][j-1]-u[i0]-v[j]
                if(cur<minv[j]) { minv[j]=cur;way[j]=j0 }
                if(minv[j]<delta) { delta=minv[j];j1=j }
            }
            for(j in 0..m) if(used[j]) { u[p[j]]+=delta;v[j]-=delta } else minv[j]-=delta
            j0=j1
        } while(p[j0]!=0)
        do { val j1=way[j0];p[j0]=p[j1];j0=j1 } while(j0!=0)
    }
    val result=IntArray(n){-1}
    for(j in 1..m) if(p[j]!=0) result[p[j]-1]=j-1
    return result
}
