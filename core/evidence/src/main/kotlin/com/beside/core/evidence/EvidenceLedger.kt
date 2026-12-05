package com.beside.core.evidence

import com.beside.core.safety.CaptureToken

enum class EvidenceRejection {
    CANCELLED, DELETED, EXPIRED, FOREIGN_SESSION, UNSUPPORTED_VERSION, INVALID_CONTEXT,
    INVALID_RECORD, CONFLICTING_ID, DUPLICATE_REFERENCE, MISSING_REFERENCE,
    FUTURE_OR_CYCLIC_REFERENCE, INCOMPATIBLE_REFERENCE, CAPACITY,
}

data class AdmissionResult(
    val inserted: Int = 0,
    val duplicates: Int = 0,
    val rejection: EvidenceRejection? = null,
)

data class LedgerDiagnostics(
    val size: Int,
    val capacity: Int,
    val lastAdmissionNs: Long?,
    val rejected: Map<EvidenceRejection, Long>,
    val recent: List<EvidenceRecord>,
)

/** A batch is staged against earlier commits and its own preceding records, then committed together. */
interface CommittedEvidenceSource {
    fun committed(atElapsedNs: Long, activeToken: CaptureToken?): CommittedEvidence
}

class CommittedEvidence internal constructor(val session: EvidenceSession, val deleted: Boolean,
    records: Collection<EvidenceRecord>, eligibility: Map<EvidenceId, Eligibility>) {
    val records = immutable(records)
    val eligibility: Map<EvidenceId, Eligibility> = java.util.Collections.unmodifiableMap(LinkedHashMap(eligibility))
}

class EvidenceLedger(private val session: EvidenceSession, val capacity: Int = 4096) : CommittedEvidenceSource {
    init { require(capacity in 1..16_384) }

    private val records = LinkedHashMap<EvidenceId, EvidenceRecord>()
    private val byObservation = HashMap<String, MutableList<EvidenceId>>()
    private val bySubject = HashMap<Pair<EvidenceSubject, EvidencePredicate>, MutableList<EvidenceId>>()
    private val invalid = HashSet<EvidenceId>()
    private val recent = ArrayDeque<EvidenceId>()
    private val rejected = mutableMapOf<EvidenceRejection, Long>()
    private var lastAdmissionNs: Long? = null
    private var deleted = false

    @Synchronized
    fun admit(token: CaptureToken, drafts: List<EvidenceDraft>, now: () -> Long, authorized: () -> Boolean): AdmissionResult {
        val started = now()
        fun reject(reason: EvidenceRejection): AdmissionResult {
            if (!deleted) {
                rejected[reason] = (rejected[reason] ?: 0) + 1
                lastAdmissionNs = now() - started
            }
            return AdmissionResult(rejection = reason)
        }
        if (deleted) return reject(EvidenceRejection.DELETED)
        if (EvidenceSession(token) != session) return reject(EvidenceRejection.FOREIGN_SESSION)
        if (!authorized()) return reject(EvidenceRejection.CANCELLED)
        if (drafts.size > MAX_BATCH) return reject(EvidenceRejection.CAPACITY)
        val staged = LinkedHashMap<EvidenceId, EvidenceRecord>()
        var duplicates = 0
        val capture = drafts.firstOrNull()?.capture
        val priorCapture = capture?.let { byObservation[it.observationId]?.firstOrNull() }
            ?.let { records.getValue(it).evidence.capture }
        if (priorCapture != null && capture != priorCapture) return reject(EvidenceRejection.INVALID_CONTEXT)
        for (input in drafts) {
            if (input.capture != capture) return reject(EvidenceRejection.INVALID_CONTEXT)
            if (input.supports.size > MAX_REFERENCES || input.contradicts.size > MAX_REFERENCES) {
                return reject(EvidenceRejection.CAPACITY)
            }
            val draft = input.snapshot()
            validate(draft, token, started)?.let { return reject(it) }
            val previous = records[draft.id] ?: staged[draft.id]
            if (previous != null) {
                if (previous.evidence != draft) return reject(EvidenceRejection.CONFLICTING_ID)
                duplicates++
                continue
            }
            if (records.size + staged.size >= capacity) return reject(EvidenceRejection.CAPACITY)
            var expiry = draft.expiresElapsedNs
            val references = draft.supports + draft.contradicts
            if (references.toSet().size != references.size) return reject(EvidenceRejection.DUPLICATE_REFERENCE)
            for (id in references) {
                if (EvidenceSession(id.token) != session) return reject(EvidenceRejection.FOREIGN_SESSION)
                if (id == draft.id) return reject(EvidenceRejection.FUTURE_OR_CYCLIC_REFERENCE)
                val dependency = records[id] ?: staged[id]
                    ?: return reject(EvidenceRejection.MISSING_REFERENCE)
                val prior = dependency.evidence
                if (prior.capture.captureClockDomain != draft.capture.captureClockDomain ||
                    prior.capture.token != draft.capture.token) return reject(EvidenceRejection.INVALID_CONTEXT)
                if (prior.capture.captureNs > draft.capture.captureNs ||
                    prior.capture.receivedElapsedNs > draft.capture.receivedElapsedNs) {
                    return reject(EvidenceRejection.FUTURE_OR_CYCLIC_REFERENCE)
                }
                val support = id in draft.supports
                if (!compatible(draft, prior, support)) return reject(EvidenceRejection.INCOMPATIBLE_REFERENCE)
                if (support) expiry = minOf(expiry, dependency.expiresElapsedNs)
            }
            if (draft.supports.isNotEmpty() && expiry <= draft.capture.receivedElapsedNs) {
                return reject(EvidenceRejection.INCOMPATIBLE_REFERENCE)
            }
            if ((draft.source.producer == EvidenceProducer.TRACKER || draft.source.producer == EvidenceProducer.SPATIAL) &&
                draft.id.predicate != EvidencePredicate.TRACK_STATE && !requiredBoxes(draft, staged)) return reject(EvidenceRejection.INCOMPATIBLE_REFERENCE)
            staged[draft.id] = EvidenceRecord(draft, started, expiry,
                (records.size + staged.size + 1).toLong(), Eligibility.UNKNOWN)
        }
        if (!authorized()) return reject(EvidenceRejection.CANCELLED)
        val commitTime = now()
        if (drafts.any { it.expiresElapsedNs <= commitTime }) return reject(EvidenceRejection.EXPIRED)
        for ((id, record) in staged) {
            val eligibility = eligibility(record, commitTime, token, false, staged)
            records[id] = record.copy(admittedElapsedNs = commitTime, freshnessAtAdmission = eligibility)
            byObservation.getOrPut(id.observationId, ::ArrayList).add(id)
            bySubject.getOrPut(record.evidence.subject to id.predicate, ::ArrayList).add(id)
            if (recent.size == 8) recent.removeFirst()
            recent.addLast(id)
        }
        lastAdmissionNs = now() - started
        return AdmissionResult(staged.size, duplicates)
    }

    /** One coherent committed view, independent of the diagnostic ring. */
    @Synchronized override fun committed(atElapsedNs: Long, activeToken: CaptureToken?) =
        CommittedEvidence(session, deleted, records.values, records.mapValues {
            eligibility(it.value, atElapsedNs, activeToken, false)
        })

    @Synchronized operator fun get(id: EvidenceId): EvidenceRecord? = records[id]
    @Synchronized internal fun recordRejection(reason: EvidenceRejection) {
        if (!deleted) rejected[reason] = (rejected[reason] ?: 0) + 1
    }

    @Synchronized fun observation(id: String): List<EvidenceRecord> =
        immutable(byObservation[id].orEmpty().map(records::getValue))

    @Synchronized fun subject(subject: EvidenceSubject, predicate: EvidencePredicate): List<EvidenceRecord> =
        immutable(bySubject[subject to predicate].orEmpty().map(records::getValue))

    /** A known invalidation changes interpretation, while the record and capture provenance stay fixed. */
    @Synchronized fun invalidate(id: EvidenceId): Boolean = id in records && invalid.add(id)

    @Synchronized fun eligibility(id: EvidenceId, atElapsedNs: Long, activeToken: CaptureToken?,
        cameraMovedSinceCapture: Boolean = false): Eligibility =
        records[id]?.let { eligibility(it, atElapsedNs, activeToken, cameraMovedSinceCapture) } ?: Eligibility.MISSING

    @Synchronized fun diagnostics(): LedgerDiagnostics =
        LedgerDiagnostics(records.size, capacity, lastAdmissionNs, rejected.toMap(),
            immutable(recent.asReversed().map(records::getValue)))

    @Synchronized fun delete() {
        deleted = true
        records.clear()
        byObservation.clear()
        bySubject.clear()
        invalid.clear()
        recent.clear()
        rejected.clear()
        lastAdmissionNs = null
    }

    private fun eligibility(record: EvidenceRecord, at: Long, active: CaptureToken?, moved: Boolean,
        staged: Map<EvidenceId, EvidenceRecord> = emptyMap()): Eligibility {
        if (at < record.admittedElapsedNs) return Eligibility.UNKNOWN
        if (record.evidence.capture.token != active) return Eligibility.INVALIDATED
        if (at >= record.expiresElapsedNs) return Eligibility.EXPIRED
        if (invalid.isEmpty() && !moved) return Eligibility.UNKNOWN
        val pending = ArrayDeque<EvidenceRecord>()
        val seen = HashSet<EvidenceId>()
        pending.add(record)
        while (pending.isNotEmpty()) {
            val draft = pending.removeLast().evidence
            if (!seen.add(draft.id)) continue
            if (draft.id in invalid || (moved && draft.frame != null)) return Eligibility.INVALIDATED
            for (id in draft.supports) pending.add(records[id] ?: staged.getValue(id))
        }
        return Eligibility.UNKNOWN
    }

    private fun requiredBoxes(draft: EvidenceDraft, staged: Map<EvidenceId, EvidenceRecord>): Boolean {
        val boxes = draft.supports.mapNotNull { id ->
            (records[id] ?: staged[id])?.evidence?.takeIf { it.value is EvidenceValue.Box }
        }.map { it.subject }.toSet()
        val peer = (draft.value as? EvidenceValue.Relation)?.reference
        return draft.subject in boxes && (peer == null || peer in boxes)
    }

    private fun compatible(draft: EvidenceDraft, prior: EvidenceDraft, support: Boolean): Boolean {
        if (prior.value == null) return false
        if (support && prior.value is EvidenceValue.Box) {
            return prior.capture == draft.capture && prior.frame == EvidenceFrame.Image(draft.capture.observationId) &&
                (draft.subject == prior.subject || (draft.value as? EvidenceValue.Relation)?.reference == prior.subject)
        }
        if (draft.id.predicate != prior.id.predicate || draft.subject != prior.subject || draft.frame != prior.frame) {
            return false
        }
        if (support) return draft.value != null && draft.value == prior.value
        return draft.value != null && when (val value = draft.value) {
            is EvidenceValue.Relation -> (prior.value as? EvidenceValue.Relation)?.let { other ->
                other.reference == value.reference && opposite(value.kind) == other.kind
            } ?: false
            is EvidenceValue.Text -> prior.value is EvidenceValue.Text && value != prior.value
            else -> false
        }
    }

    private fun opposite(kind: RelationKind): RelationKind? = when (kind) {
        RelationKind.LEFT_OF -> RelationKind.RIGHT_OF
        RelationKind.RIGHT_OF -> RelationKind.LEFT_OF
        RelationKind.ABOVE -> RelationKind.BELOW
        RelationKind.BELOW -> RelationKind.ABOVE
        RelationKind.LOWER_TABLE_X -> RelationKind.HIGHER_TABLE_X
        RelationKind.HIGHER_TABLE_X -> RelationKind.LOWER_TABLE_X
        RelationKind.LOWER_TABLE_Y -> RelationKind.HIGHER_TABLE_Y
        RelationKind.HIGHER_TABLE_Y -> RelationKind.LOWER_TABLE_Y
        RelationKind.OVERLAPS -> null
    }

    companion object {
        const val MAX_BATCH = 640
        private const val MAX_REFERENCES = 16
    }
}
