package com.beside.core.world_model

import com.beside.core.evidence.*
import com.beside.core.safety.CaptureToken
import com.beside.core.tracking.*
import java.util.Collections

private fun <T> frozen(values: Collection<T>): List<T> = Collections.unmodifiableList(ArrayList(values))
private fun <K,V> frozenMap(values: Map<K,V>): Map<K,V> = Collections.unmodifiableMap(LinkedHashMap(values))

enum class Applicability { CURRENT, STALE, EXPIRED, INVALIDATED, CONTRADICTED, UNKNOWN }
enum class IdentityStatus { UNVERIFIED, AMBIGUOUS }
enum class InvalidationReason { CAMERA_MOVED, CONTINUITY_UNKNOWN, TRANSFORM_INVALID, EXPLICIT, GENERATION, DEPENDENCY, CAPACITY }
data class WorldObjectId(val session: EvidenceSession, val sequence: Long)

/** An injected, versioned policy is not a claim of calibration. Production has no resolved policy. */
interface FreshnessPolicy {
    val reference: String
    val frameLocalDescriptions: Boolean get() = false
    fun assess(record: EvidenceRecord, atElapsedNs: Long): Applicability
}
object UnresolvedFreshness : FreshnessPolicy {
    override val reference = "unresolved"
    override fun assess(record: EvidenceRecord, atElapsedNs: Long) = Applicability.UNKNOWN
}

@ConsistentCopyVisibility
data class WorldPredicateAssessment internal constructor(
    val evidenceId: EvidenceId, val applicability: Applicability, val value: EvidenceValue?,
    val supports: List<EvidenceId>, val contradictions: List<EvidenceId>,
    val reasons: List<InvalidationReason>, val policy: String,
) {
    // This increment cannot authorize an action, including with a test CURRENT policy.
    val usableForAction: Boolean get() = false
}
data class SupportedCandidate(val record: EvidenceRecord, val assessment: WorldPredicateAssessment)
@ConsistentCopyVisibility
data class ObjectState internal constructor(
    val id: WorldObjectId, val candidates: List<EvidenceSubject>, val tracks: List<TrackId>,
    val classes: List<SupportedCandidate>, val text: List<SupportedCandidate>,
    val currentGeometry: SupportedCandidate?, val lastSeenGeometry: SupportedCandidate?,
    val visibility: TrackVisibility, val lifecycle: TrackLifecycle, val identity: IdentityStatus,
    val uncertainty: List<TrackUncertainty>, val evidence: List<EvidenceId>,
)
data class WorldRelation(val subject: WorldObjectId, val reference: WorldObjectId,
    val candidate: SupportedCandidate)
data class WorldDelta(val previousRevision: Long, val revision: Long,
    val changedObjects: List<WorldObjectId>, val changedEvidence: List<EvidenceId>)
@ConsistentCopyVisibility
data class WorldSnapshot internal constructor(
    val revision: Long, val evaluatedElapsedNs: Long, val consumedSequence: Long,
    val objects: Map<WorldObjectId, ObjectState>, val relations: List<WorldRelation>,
    val assessments: Map<EvidenceId, WorldPredicateAssessment>, val delta: WorldDelta,
    val objectCapacity: Int, val relationCapacity: Int, val capacityExhausted: Boolean,
    val updateLatencyNs: Long,
    val evidenceRecords: Map<EvidenceId, EvidenceRecord> = emptyMap(),
)

/** Serialized by the session owner. Only committed evidence can supply candidates.
 * Internal indexes are staged before atomic publication; old snapshots stay immutable.
 */
class SessionWorldModel(private val session: EvidenceSession,
    private val policy: FreshnessPolicy = UnresolvedFreshness,
    private val maxObjects: Int = 512, private val maxRelations: Int = 2048) {
    init { require(maxObjects in 1..4096 && maxRelations in 1..16384) }
    private var closed = false
    private var sequence = 0L
    private var subjects = linkedMapOf<EvidenceSubject, WorldObjectId>()
    private var tracks = linkedMapOf<TrackId, WorldObjectId>()
    private var histories = linkedMapOf<WorldObjectId, List<EvidenceId>>()
    private var invalid = linkedMapOf<EvidenceId, InvalidationReason>()
    private var retained = linkedMapOf<EvidenceId, EvidenceRecord>()
    private var dependencies = linkedMapOf<EvidenceId, List<EvidenceId>>()
    private var snapshot = WorldSnapshot(0, 0, 0, emptyMap(), emptyList(), emptyMap(),
        WorldDelta(0,0, emptyList(), emptyList()), maxObjects, maxRelations, false, 0)

    @Synchronized fun snapshot(): WorldSnapshot = snapshot
    @Synchronized fun objectById(id: WorldObjectId): ObjectState? = snapshot.objects[id]

    /** Invalidation traverses reverse dependencies without changing capture-time evidence. */
    @Synchronized fun invalidate(ids: Collection<EvidenceId>, reason: InvalidationReason) {
        val pending = ArrayDeque(ids.filter { it in retained })
        val seen = hashSetOf<EvidenceId>()
        while (pending.isNotEmpty()) {
            val id = pending.removeFirst()
            if (!seen.add(id)) continue
            invalid[id] = reason
            dependencies[id]?.let(pending::addAll)
        }
    }
    @Synchronized fun invalidateGeometry(reason: InvalidationReason, tableOnly: Boolean = false) {
        invalidate(retained.values.filter {
            if (tableOnly) it.evidence.frame is EvidenceFrame.Table else
                it.evidence.frame != null || it.evidence.id.predicate == EvidencePredicate.VISIBLE
        }.map { it.evidence.id }, reason)
    }

    @Synchronized fun refresh(source: CommittedEvidenceSource, now: Long, active: CaptureToken?): WorldSnapshot {
        if (closed) return snapshot
        val started = System.nanoTime()
        require(now >= snapshot.evaluatedElapsedNs) { "World evaluation clock regressed" }
        val view = source.committed(now, active)
        require(view.session == session) { "Foreign ledger" }
        if (view.deleted) { delete(); return snapshot }
        val nextRecords = LinkedHashMap(retained)
        val nextSubjects = LinkedHashMap(subjects)
        val nextTracks = LinkedHashMap(tracks)
        val nextHistories = LinkedHashMap(histories)
        val nextDependencies = LinkedHashMap(dependencies)
        var nextSequence = sequence
        val incoming = view.records.filter { it.commitSequence > snapshot.consumedSequence }
        val available = view.records.associateBy { it.evidence.id }
        require(view.records.all { EvidenceSession(it.evidence.id.token) == session })
        require(incoming.all { r -> r.evidence.supports.all { it in available } })
        var full = snapshot.capacityExhausted
        // Tracking links are examined before registering the same transaction's detector subjects.
        val links = incoming.filter { it.evidence.id.predicate == EvidencePredicate.VISIBLE }
            .associateBy { it.evidence.subject }
        fun register(subject: EvidenceSubject): WorldObjectId? {
            nextSubjects[subject]?.let { return it }
            val link = links[subject]?.evidence
            val detail = link?.detail as? EvidenceDetail.Tracking
            val unsafe = detail?.uncertainty?.any { it in SPLIT_FLAGS } == true
            val previous = detail?.track?.let(nextTracks::get)
            val priorLifecycle = previous?.let { prior -> nextHistories[prior].orEmpty()
                .mapNotNull { nextRecords[it] }.filter { it.evidence.detail is EvidenceDetail.Tracking }
                .maxWithOrNull(compareBy<EvidenceRecord> { it.evidence.capture.receivedElapsedNs }
                    .thenBy { it.evidence.capture.captureNs })
                ?.evidence?.detail as? EvidenceDetail.Tracking }?.lifecycle
            val existing = previous?.takeIf { !unsafe && priorLifecycle != TrackLifecycle.EXPIRED &&
                priorLifecycle != TrackLifecycle.LOST }
            val id = existing ?: run {
                if (nextHistories.size >= maxObjects) { full = true; return null }
                WorldObjectId(session, ++nextSequence).also { nextHistories[it] = emptyList() }
            }
            nextSubjects[subject] = id
            if (detail != null) nextTracks[detail.track] = id
            return id
        }
        for (r in incoming) {
            val e = r.evidence
            nextRecords[e.id] = r
            for (support in e.supports) nextDependencies[support] = nextDependencies[support].orEmpty() + e.id
            val owners = when {
                e.subject.kind == SubjectKind.DETECTION_CANDIDATE -> listOfNotNull(register(e.subject))
                e.detail is EvidenceDetail.TextRegion -> e.detail.candidateObjects.mapNotNull { nextSubjects[it] }.distinct()
                e.detail is EvidenceDetail.Tracking -> listOfNotNull(nextTracks[e.detail.track])
                else -> emptyList()
            }
            for (id in owners) nextHistories[id] = nextHistories.getValue(id) + e.id
        }
        // Competing values are only contradictory within the same exact subject/predicate/frame/capture.
        val conflicts = linkedMapOf<EvidenceId, MutableSet<EvidenceId>>()
        for (r in nextRecords.values) for (peer in r.evidence.contradicts) {
            conflicts.getOrPut(r.evidence.id, ::linkedSetOf).add(peer)
            conflicts.getOrPut(peer, ::linkedSetOf).add(r.evidence.id)
        }
        nextRecords.values.filter { it.evidence.value is EvidenceValue.Text }
            .groupBy { Triple(it.evidence.subject, it.evidence.id.predicate, it.evidence.frame) }
            .values.forEach { group ->
                for (a in group) for (b in group) if (a.evidence.value != b.evidence.value) {
                    conflicts.getOrPut(a.evidence.id, ::linkedSetOf).add(b.evidence.id)
                }
            }
        if (nextRecords.values.count { it.evidence.value is EvidenceValue.Relation } > maxRelations) full = true
        val superseded = hashSetOf<EvidenceId>()
        for (history in nextHistories.values) {
            val boxes = history.map(nextRecords::getValue).filter { it.evidence.value is EvidenceValue.Box }
            for (domain in boxes.groupBy { it.evidence.capture.captureClockDomain }.values) {
                val newest = domain.maxOfOrNull { it.evidence.capture.captureNs } ?: continue
                superseded.addAll(domain.filter { it.evidence.capture.captureNs < newest }.map { it.evidence.id })
            }
        }
        val uncertainGeometry = nextRecords.values.filter {
            (it.evidence.detail as? EvidenceDetail.Tracking)?.uncertainty?.any { flag -> flag in SPLIT_FLAGS } == true
        }.flatMap { it.evidence.supports }.toSet()
        val assessments = linkedMapOf<EvidenceId, WorldPredicateAssessment>()
        for ((id, r) in nextRecords) {
            val e = r.evidence
            val reasons = arrayListOf<InvalidationReason>()
            invalid[id]?.let(reasons::add)
            if (e.capture.token != active) reasons.add(InvalidationReason.GENERATION)
            if (e.supports.any { assessments[it]?.applicability in setOf(Applicability.INVALIDATED) })
                reasons.add(InvalidationReason.DEPENDENCY)
            val status = when {
                reasons.isNotEmpty() || view.eligibility[id] == Eligibility.INVALIDATED -> Applicability.INVALIDATED
                now >= r.expiresElapsedNs || view.eligibility[id] == Eligibility.EXPIRED ||
                    e.supports.any { assessments[it]?.applicability == Applicability.EXPIRED } -> Applicability.EXPIRED
                conflicts[id]?.isNotEmpty() == true || e.supports.any { assessments[it]?.applicability == Applicability.CONTRADICTED } -> Applicability.CONTRADICTED
                id in superseded || e.supports.any { assessments[it]?.applicability == Applicability.STALE } -> Applicability.STALE
                full || (id in uncertainGeometry && !policy.frameLocalDescriptions) ||
                    e.supports.any { assessments[it]?.applicability == Applicability.UNKNOWN } -> Applicability.UNKNOWN
                e.value == null || now < r.admittedElapsedNs -> Applicability.UNKNOWN
                else -> policy.assess(r, now)
            }
            assessments[id] = WorldPredicateAssessment(id, status,
                if (status == Applicability.CURRENT) e.value else null, frozen(e.supports),
                frozen(conflicts[id].orEmpty()), frozen(reasons), policy.reference)
        }
        fun candidate(id: EvidenceId) = SupportedCandidate(nextRecords.getValue(id), assessments.getValue(id))
        val objects = linkedMapOf<WorldObjectId, ObjectState>()
        for ((id, history) in nextHistories) {
            val items = history.map(::candidate)
            val geometry = items.filter { it.record.evidence.value is EvidenceValue.Box }
            // Compare only within a capture clock domain. Different domains have no newest geometry.
            val latest = if (geometry.map { it.record.evidence.capture.captureClockDomain }.distinct().size <= 1)
                geometry.maxWithOrNull(compareBy<SupportedCandidate> { it.record.evidence.capture.captureNs }
                    .thenBy { it.record.commitSequence }) else null
            val tracking = items.filter { it.record.evidence.detail is EvidenceDetail.Tracking }
                .maxWithOrNull(compareBy<SupportedCandidate> { it.record.evidence.capture.receivedElapsedNs }
                    .thenBy { it.record.evidence.capture.captureNs })
            val detail = tracking?.record?.evidence?.detail as? EvidenceDetail.Tracking
            val lifecycle = detail?.lifecycle ?: TrackLifecycle.TENTATIVE
            val flags = items.flatMap { (it.record.evidence.detail as? EvidenceDetail.Tracking)?.uncertainty.orEmpty() }.distinct().sorted()
            val currentGeometry = latest?.takeIf { it.assessment.applicability == Applicability.CURRENT &&
                lifecycle !in setOf(TrackLifecycle.LOST, TrackLifecycle.EXPIRED) && flags.none { flag -> flag in SPLIT_FLAGS } }
            objects[id] = ObjectState(id, frozen(nextSubjects.filterValues { it == id }.keys),
                frozen(items.mapNotNull { (it.record.evidence.detail as? EvidenceDetail.Tracking)?.track }.distinct()),
                frozen(items.filter { it.record.evidence.id.predicate == EvidencePredicate.CLASS }),
                frozen(items.filter { it.record.evidence.id.predicate == EvidencePredicate.LABEL_TEXT }),
                currentGeometry, latest,
                when {
                    lifecycle == TrackLifecycle.LOST && tracking?.assessment?.applicability == Applicability.CURRENT -> TrackVisibility.NOT_VISIBLE
                    lifecycle == TrackLifecycle.EXPIRED -> TrackVisibility.UNKNOWN
                    tracking?.assessment?.applicability == Applicability.CURRENT && currentGeometry != null -> TrackVisibility.VISIBLE
                    else -> TrackVisibility.UNKNOWN
                }, lifecycle, if (flags.any { it in SPLIT_FLAGS }) IdentityStatus.AMBIGUOUS else IdentityStatus.UNVERIFIED,
                frozen(flags), frozen(history))
        }
        val relations = arrayListOf<WorldRelation>()
        for ((id,r) in nextRecords) {
            val relation = r.evidence.value as? EvidenceValue.Relation ?: continue
            val a = nextSubjects[r.evidence.subject] ?: continue
            val b = nextSubjects[relation.reference] ?: continue
            if (relations.size == maxRelations) { full = true; break }
            relations.add(WorldRelation(a,b,candidate(id)))
        }
        val changedObjects = objects.keys.filter { objects[it] != snapshot.objects[it] }
        val changedEvidence = assessments.keys.filter { assessments[it] != snapshot.assessments[it] }
        val changed = incoming.isNotEmpty() || changedObjects.isNotEmpty() || changedEvidence.isNotEmpty() || full != snapshot.capacityExhausted
        val revision = snapshot.revision + if (changed) 1 else 0
        val next = WorldSnapshot(revision, now, view.records.lastOrNull()?.commitSequence ?: 0,
            frozenMap(objects), frozen(relations), frozenMap(assessments),
            WorldDelta(snapshot.revision, revision, frozen(changedObjects), frozen(changedEvidence)),
            maxObjects,maxRelations,full,System.nanoTime()-started, frozenMap(nextRecords))
        retained = nextRecords; subjects = nextSubjects; tracks = nextTracks; histories = nextHistories
        dependencies = nextDependencies; sequence = nextSequence
        snapshot = next
        return next
    }

    @Synchronized fun delete() {
        closed = true
        subjects.clear(); tracks.clear(); histories.clear(); retained.clear(); dependencies.clear(); invalid.clear()
        snapshot = WorldSnapshot(snapshot.revision+1, snapshot.evaluatedElapsedNs, 0, emptyMap(), emptyList(), emptyMap(),
            WorldDelta(snapshot.revision,snapshot.revision+1, frozen(snapshot.objects.keys), emptyList()),
            maxObjects,maxRelations,false,0)
    }
    companion object {
        private val SPLIT_FLAGS = setOf(TrackUncertainty.ASSOCIATION_AMBIGUOUS, TrackUncertainty.SUSPECTED_SWITCH,
            TrackUncertainty.CAMERA_MOVED, TrackUncertainty.CAMERA_CONTINUITY_UNKNOWN, TrackUncertainty.GAP)
    }
}
