package com.beside.core.intervention

import com.beside.core.evidence.EvidenceId
import com.beside.core.evidence.immutable
import com.beside.core.scheduler.Need
import com.beside.core.scheduler.Requirement
import com.beside.core.tasks.*
import com.beside.core.verification.MissingReason
import com.beside.core.world_model.*

enum class InterventionTrigger {
    TARGET_MOVEMENT, WRONG_SELECTION, WRONG_DESTINATION, TASK_DEVIATION,
    VERIFICATION_FAILURE, OCCLUSION, INSUFFICIENT_EVIDENCE
}

enum class InterventionModality { SILENT, EARCON, ASK, SPEAK, ABSTAIN }
enum class InterventionEvidence { SUPPORTED_PHYSICAL, CONFIRMED_OCCLUSION, UNRESOLVED, INVALIDATED_CERTIFICATE }
enum class InterventionReason {
    CANDIDATE, NO_POLICY, INELIGIBLE_CONTEXT, INVALID_TIME, IRRELEVANT, UNSUPPORTED_EVIDENCE,
    UNAVAILABLE_PRODUCER, DUPLICATE, SUPERSEDED, COOLDOWN, PREFERENCE, BUSY, LOWER_PRIORITY, BUDGET, CAPACITY
}

enum class InterventionDelivery {
    GENERATED, DENIED, AUTHORIZED, ACCEPTED, START_COMMITTED, STARTED, COMPLETED,
    CANCELLED_BEFORE_START, INTERRUPTED, UNKNOWN
}

enum class InterventionCancellation { CONTEXT, DEPENDENCY, PREFERENCE, PREEMPTED, EXPIRED, PAUSE, STOP, FAULT }

internal enum class InterventionFrequency { MINIMAL, STANDARD, RESPONSIVE }

/** Session-only choices. A view refusal also applies when assistance was explicitly requested. */
internal class InterventionPreferences(
    val frequency: InterventionFrequency,
    modalities: Set<InterventionModality>,
    val allowAnotherView: Boolean,
) {
    val modalities: Set<InterventionModality> = java.util.Collections.unmodifiableSet(modalities.toSet())
}

internal data class ExperimentalInterventionPolicy(
    val reference: String,
    val clock: String,
    val freshness: String,
    val cooldownNs: Long,
    val candidateLifetimeNs: Long,
    val maxCandidates: Int,
    val maxCauses: Int,
    val maxBatch: Int,
) {
    init {
        require(listOf(reference, clock, freshness).all { it.isNotBlank() && it != "unresolved" })
        require(cooldownNs > 0 && candidateLifetimeNs > 0)
        require(maxCandidates in 1..1024 && maxCauses in 1..4096 && maxBatch in 1..64)
    }
}

internal enum class InterventionOrigin { SYNTHETIC_OBSERVATION, TASK_ENGINE, PHYSICAL_VERIFIER }

/** Observational claims must be issued by the configured experimental source. */
internal class SyntheticInterventionSource(val reference: String) {
    init { require(reference.isNotBlank()) }

    fun annotate(context: TaskContext, trigger: InterventionTrigger, placement: Containment,
        subject: WorldObjectId, cause: String, observedNs: Long, expiresNs: Long, clock: String,
        evidence: Collection<EvidenceId>, physicalSupport: Boolean, requirements: Collection<Requirement> = emptyList(),
        reportedNs: Long = observedNs, producer: String = reference, alternative: WorldObjectId? = null) =
        InterventionEvent(context, trigger, placement, subject, cause, observedNs, reportedNs, expiresNs, clock,
            InterventionOrigin.SYNTHETIC_OBSERVATION, producer, evidence, requirements,
            when {
                !physicalSupport -> InterventionEvidence.UNRESOLVED
                trigger == InterventionTrigger.OCCLUSION -> InterventionEvidence.CONFIRMED_OCCLUSION
                else -> InterventionEvidence.SUPPORTED_PHYSICAL
            }, issuer = this, alternative = alternative)
}

internal class InterventionEvent(
    val context: TaskContext,
    val trigger: InterventionTrigger,
    val placement: Containment,
    val subject: WorldObjectId,
    val cause: String,
    val observedNs: Long,
    val reportedNs: Long,
    val expiresNs: Long,
    val clock: String,
    val origin: InterventionOrigin,
    val producer: String,
    evidence: Collection<EvidenceId>,
    requirements: Collection<Requirement>,
    val quality: InterventionEvidence,
    val issuer: SyntheticInterventionSource? = null,
    val alternative: WorldObjectId? = null,
    missing: Set<MissingReason> = emptySet(),
    val appliesToEarlierPlacement: Boolean = false,
) {
    val evidence = immutable(evidence)
    val requirements = immutable(requirements.map { requirement ->
        requirement.copy(diversity = requirement.diversity.copy(
            excludedObservations = immutable(requirement.diversity.excludedObservations)))
    })
    val missing = java.util.Collections.unmodifiableSet(missing.toSet())
}

class InterventionCandidate internal constructor(
    val id: Long,
    internal val event: InterventionEvent,
    val modality: InterventionModality,
    val expiresNs: Long,
    val policy: String,
    val explicitRequest: Boolean,
) {
    val context = event.context
    val trigger = event.trigger
    val placement = event.placement
    val evidence = event.evidence
    val requirements = event.requirements
    val affectedEntity = event.subject
    val otherEntity = event.alternative
    // Closed semantics only. There is no output text or physical instruction on this capability.
}

data class InterventionTerms(val expectedUtility: Int, val goalRelevance: Int,
    val evidenceQuality: Int, val urgency: Int, val interruptionCost: Int, val repetitionCost: Int) {
    val score: Int get() = expectedUtility + goalRelevance + evidenceQuality + urgency - interruptionCost - repetitionCost
}

class InterventionDiagnostic internal constructor(
    internal val event: InterventionEvent?,
    val policy: String?,
    val modality: InterventionModality,
    val reason: InterventionReason,
    val terms: InterventionTerms?,
    val candidate: InterventionCandidate?,
    val delivery: InterventionDelivery?,
    val cancellation: InterventionCancellation?,
    val cooldownUntilNs: Long?,
    val evaluationNs: Long,
    val dependencyNs: Long,
    val repetitionNs: Long,
    val eventToDecisionNs: Long?,
    val evidenceEligible: Boolean = false,
    val relevant: Boolean = false,
    val frequency: String? = null,
    val allowsAnotherView: Boolean? = null,
    applicability: Collection<Applicability> = emptyList(),
) {
    val trigger = event?.trigger
    val cause = event?.cause
    val context = event?.context
    val affectedEntity = event?.subject
    val producer = event?.producer
    val origin = event?.origin?.name
    val evidence = event?.evidence.orEmpty()
    val evidenceQuality = event?.quality
    val affectedPredicates = event?.let {
        if (it.requirements.isNotEmpty()) immutable(it.requirements.map { requirement -> requirement.need }.distinct())
        else listOf(when (it.trigger) {
            InterventionTrigger.TARGET_MOVEMENT -> Need.GEOMETRY
            InterventionTrigger.WRONG_SELECTION -> Need.IDENTITY
            InterventionTrigger.OCCLUSION -> Need.CONTINUITY
            InterventionTrigger.INSUFFICIENT_EVIDENCE -> Need.UNSUPPORTED
            else -> Need.PHYSICAL_CONTAINMENT
        })
    }.orEmpty()
    val missing = event?.missing.orEmpty()
    val evidenceApplicability = immutable(applicability)
}

internal data class InterventionContext(
    val task: TaskDiagnostic,
    val bindings: Set<WorldObjectId>,
    val world: WorldSnapshot,
    val phaseDeadlineNs: Long,
    val outputBusy: Boolean,
    val invalidatedGuidance: InterventionEvent? = null,
)

/** Owned by SessionBoundary. All methods run in its serialized metadata transaction. */
internal class InterventionPolicy(
    private val policy: ExperimentalInterventionPolicy,
    private val source: SyntheticInterventionSource?,
    private var preferences: InterventionPreferences,
) {
    private data class Meaning(val trigger: InterventionTrigger, val item: WorldObjectId,
        val destination: WorldObjectId, val subject: WorldObjectId, val alternative: WorldObjectId?,
        val requirements: Set<Pair<WorldObjectId?, Need>>)
    private data class Cause(val meaning: Meaning, val causalId: String)
    private data class Choice(val event: InterventionEvent?, val modality: InterventionModality,
        val reason: InterventionReason, val terms: InterventionTerms? = null, val relevant: Boolean = false,
        val eligible: Boolean = false, val cooldown: Long? = null, val dependencyNs: Long = 0, val repetitionNs: Long = 0)
    private class Pending(val candidate: InterventionCandidate, val state: TaskState, val urgency: Int,
        val scene: List<EvidenceId?>, var phase: InterventionDelivery, var lastNs: Long)

    private val emitted = linkedSetOf<Cause>()
    private val cooldowns = linkedMapOf<Meaning, Long>()
    private val latestEmitted = linkedMapOf<Meaning, Long>()
    private var pending: Pending? = null
    private var time = -1L
    private var candidates = 0
    private var diagnostic: InterventionDiagnostic? = null

    fun diagnostic() = diagnostic
    fun pendingCandidate() = pending?.candidate
    fun allowsAnotherView() = preferences.allowAnotherView

    fun setPreferences(value: InterventionPreferences) {
        preferences = value
        pending?.candidate?.let {
            if (preferenceReason(it.event, it.modality, it.explicitRequest) != null)
                fence(InterventionCancellation.PREFERENCE)
        }
    }

    fun evaluate(events: List<InterventionEvent>, current: InterventionContext, now: Long,
        explicitRequest: Boolean = false): InterventionDiagnostic {
        val start = System.nanoTime()
        val result = when {
            now < 0 || now < time -> Choice(events.firstOrNull()?.takeIf(::bounded), InterventionModality.SILENT, InterventionReason.INVALID_TIME)
            events.size !in 1..policy.maxBatch ->
                Choice(null, InterventionModality.SILENT, InterventionReason.CAPACITY)
            else -> {
                time = now
                reconcile(current, now)
                val choices = events.map { inspect(it, current, now, explicitRequest) }
                choices.sortedWith(compareByDescending<Choice> { it.reason == InterventionReason.CANDIDATE }
                    .thenByDescending { it.terms?.urgency ?: 0 }
                    .thenByDescending { it.terms?.score ?: 0 }
                    .thenBy { it.event?.observedNs }
                    .thenBy { it.event?.trigger?.ordinal }
                    .thenBy { it.event?.placement?.item?.id?.sequence }
                    .thenBy { it.event?.placement?.destination?.id?.sequence }
                    .thenBy { it.event?.subject?.sequence }
                    .thenBy { it.event?.alternative?.sequence ?: 0 }
                    .thenBy { it.event?.cause }
                    .thenBy { it.event?.producer }
                    .thenBy { choice -> choice.event?.evidence?.joinToString() }).first().copy(
                    dependencyNs = choices.sumOf { it.dependencyNs }, repetitionNs = choices.sumOf { it.repetitionNs })
            }
        }
        val preempted = result.reason == InterventionReason.CANDIDATE && pending != null
        val candidate = if (result.reason == InterventionReason.CANDIDATE) {
            if (preempted) fence(InterventionCancellation.PREEMPTED)
            val event = requireNotNull(result.event)
            emitted.add(cause(event))
            latestEmitted[meaning(event)] = event.observedNs
            candidates++
            InterventionCandidate(candidates.toLong(), event, result.modality,
                minOf(event.expiresNs, current.phaseDeadlineNs, deadline(now, policy.candidateLifetimeNs)),
                policy.reference, explicitRequest).also {
                pending = Pending(it, current.task.state, requireNotNull(result.terms).urgency,
                    scene(event, current.world), InterventionDelivery.GENERATED, now)
            }
        } else null
        return InterventionDiagnostic(result.event, policy.reference, result.modality, result.reason, result.terms,
            candidate, pending?.phase, InterventionCancellation.PREEMPTED.takeIf { preempted },
            result.cooldown, System.nanoTime() - start, result.dependencyNs,
            result.repetitionNs, result.event?.takeIf { it.clock == policy.clock && it.reportedNs in 0..now }
                ?.let { now - it.reportedNs }, result.eligible, result.relevant, preferences.frequency.name,
            preferences.allowAnotherView, result.event?.evidence?.take(64)?.map {
                current.world.assessments[it]?.applicability ?: Applicability.UNKNOWN
            }?.distinct().orEmpty()).also { if (pending == null || candidate != null) diagnostic = it }
    }

    fun invalidatesInstruction(event: InterventionEvent, current: InterventionContext, now: Long): Boolean =
        event.trigger == InterventionTrigger.TARGET_MOVEMENT &&
            event.quality == InterventionEvidence.SUPPORTED_PHYSICAL &&
            current.task.state in setOf(TaskState.AWAITING_AUTHORIZATION, TaskState.AWAITING_DELIVERY) &&
            now >= time && bounded(event) && matchesContext(event, current) && timely(event, current, now) &&
            relevant(event, current) && dependenciesValid(event, current, now)

    private fun inspect(event: InterventionEvent, current: InterventionContext, now: Long,
        explicit: Boolean): Choice {
        fun suppress(reason: InterventionReason, relevant: Boolean = false, dependencyNs: Long = 0,
            modality: InterventionModality = InterventionModality.SILENT) =
            Choice(event, modality, reason, relevant = relevant, dependencyNs = dependencyNs)
        if (!bounded(event)) return Choice(null, InterventionModality.SILENT, InterventionReason.CAPACITY)
        if (!matchesContext(event, current)) return suppress(InterventionReason.INELIGIBLE_CONTEXT)
        if (!timely(event, current, now)) return suppress(InterventionReason.INVALID_TIME)
        if (!relevant(event, current) || event.trigger == InterventionTrigger.TARGET_MOVEMENT &&
            current.invalidatedGuidance?.let { cause(it) == cause(event) } != true)
            return suppress(InterventionReason.IRRELEVANT)
        val start = System.nanoTime()
        val eligible = dependenciesValid(event, current, now)
        val dependencyNs = System.nanoTime() - start
        if (!eligible) return suppress(InterventionReason.UNSUPPORTED_EVIDENCE, true, dependencyNs,
            InterventionModality.ABSTAIN)
        val exhausted = current.task.failure in setOf(TaskFailure.RETRY_EXHAUSTED, TaskFailure.RESOURCE_EXHAUSTED)
        val unavailable = event.missing.any { it in unavailableReasons }
        if (unavailable || exhausted) return Choice(event, InterventionModality.ABSTAIN,
            if (unavailable) InterventionReason.UNAVAILABLE_PRODUCER else InterventionReason.BUDGET,
            relevant = true, eligible = true, dependencyNs = dependencyNs)
        val modality = modality(event, explicit)
        val urgency = when (event.trigger) {
            InterventionTrigger.TARGET_MOVEMENT, InterventionTrigger.WRONG_SELECTION,
            InterventionTrigger.WRONG_DESTINATION, InterventionTrigger.TASK_DEVIATION ->
                if (event.quality == InterventionEvidence.SUPPORTED_PHYSICAL) 3 else 1
            InterventionTrigger.VERIFICATION_FAILURE -> if (event.quality != InterventionEvidence.UNRESOLVED) 3 else 2
            else -> 1
        }
        val repetitionStart = System.nanoTime()
        val meaning = meaning(event)
        val until = cooldowns[meaning]
        val repetition = if (until == null) 0 else 1
        val reason = when {
            Cause(meaning, event.cause) in emitted -> InterventionReason.DUPLICATE
            (latestEmitted[meaning] ?: -1L) > event.observedNs -> InterventionReason.SUPERSEDED
            until != null && now < until -> InterventionReason.COOLDOWN
            candidates >= availableCapacity(policy.maxCandidates, urgency) -> InterventionReason.BUDGET
            emitted.size >= availableCapacity(policy.maxCauses, urgency) -> InterventionReason.CAPACITY
            else -> preferenceReason(event, modality, explicit) ?:
                if (current.outputBusy || pending?.let { it.phase !in beforeStart || it.urgency >= urgency } == true)
                    InterventionReason.BUSY else InterventionReason.CANDIDATE
        }
        val repetitionNs = System.nanoTime() - repetitionStart
        val cost = when (modality) {
            InterventionModality.SPEAK -> 2
            InterventionModality.ASK -> 2
            else -> 1
        }
        val terms = InterventionTerms(if (explicit || urgency == 3) 3 else 2,
            if (event.appliesToEarlierPlacement) 2 else 3, when (event.quality) {
                InterventionEvidence.SUPPORTED_PHYSICAL, InterventionEvidence.CONFIRMED_OCCLUSION -> 3
                InterventionEvidence.INVALIDATED_CERTIFICATE -> 2
                InterventionEvidence.UNRESOLVED -> 1
            }, urgency, cost + if (current.outputBusy) 2 else 0, repetition)
        return Choice(event, if (reason == InterventionReason.CANDIDATE) modality else InterventionModality.SILENT,
            reason, terms, true, true, until, dependencyNs, repetitionNs)
    }

    private fun modality(event: InterventionEvent, explicit: Boolean) = when {
        event.quality == InterventionEvidence.SUPPORTED_PHYSICAL -> InterventionModality.SPEAK
        event.requirements.isNotEmpty() || explicit -> InterventionModality.ASK
        else -> InterventionModality.EARCON
    }

    private fun preferenceReason(event: InterventionEvent, modality: InterventionModality,
        explicit: Boolean): InterventionReason? {
        val optional = event.quality in setOf(InterventionEvidence.UNRESOLVED, InterventionEvidence.CONFIRMED_OCCLUSION)
        return when {
            modality !in preferences.modalities -> InterventionReason.PREFERENCE
            modality == InterventionModality.ASK && event.requirements.isNotEmpty() && !preferences.allowAnotherView ->
                InterventionReason.PREFERENCE
            optional && !explicit && preferences.frequency == InterventionFrequency.MINIMAL -> InterventionReason.PREFERENCE
            modality == InterventionModality.EARCON && preferences.frequency != InterventionFrequency.RESPONSIVE ->
                InterventionReason.PREFERENCE
            else -> null
        }
    }

    private fun matchesContext(event: InterventionEvent, current: InterventionContext): Boolean =
        event.context == current.task.task && current.task.family != null &&
            current.task.step?.policies?.freshness == policy.freshness &&
            current.task.step.policies.observationClock == policy.clock &&
            current.task.state in applicableStates &&
            when (event.origin) {
                InterventionOrigin.SYNTHETIC_OBSERVATION -> source != null && event.issuer === source
                else -> event.issuer == null
            }

    private fun timely(event: InterventionEvent, current: InterventionContext, now: Long): Boolean =
        event.clock == policy.clock && event.observedNs in 0..event.reportedNs &&
            event.reportedNs <= now && now == current.world.evaluatedElapsedNs &&
            now < event.expiresNs && now < current.phaseDeadlineNs

    private fun relevant(event: InterventionEvent, current: InterventionContext): Boolean {
        val entities = listOf(event.placement.item, event.placement.destination).associate { it.id to it.role }
        return (event.placement == current.task.step?.postcondition ||
            event.appliesToEarlierPlacement && event.origin != InterventionOrigin.SYNTHETIC_OBSERVATION) &&
            event.subject in entities && current.bindings.containsAll(entities.keys) &&
            entities.keys.all(current.world.objects::containsKey) &&
            event.requirements.all { entities[it.entity] == it.role }
    }

    private fun dependenciesValid(event: InterventionEvent, current: InterventionContext, now: Long): Boolean {
        if (current.world.capacityExhausted) return false
        val affirmative = event.quality in setOf(InterventionEvidence.SUPPORTED_PHYSICAL,
            InterventionEvidence.CONFIRMED_OCCLUSION)
        if (affirmative && event.evidence.isEmpty()) return false
        if (event.quality == InterventionEvidence.SUPPORTED_PHYSICAL &&
            (event.trigger in setOf(InterventionTrigger.OCCLUSION, InterventionTrigger.INSUFFICIENT_EVIDENCE) ||
                listOfNotNull(event.placement.item.id, event.placement.destination.id, event.alternative).any {
                    current.world.objects[it]?.identity != IdentityStatus.UNVERIFIED
                })) return false
        if (event.quality == InterventionEvidence.SUPPORTED_PHYSICAL &&
            event.trigger in setOf(InterventionTrigger.WRONG_SELECTION, InterventionTrigger.WRONG_DESTINATION)) {
            val other = event.alternative ?: return false
            val expected = if (event.trigger == InterventionTrigger.WRONG_SELECTION) event.placement.item.id
                else event.placement.destination.id
            if (other == expected || other == event.placement.item.id || other == event.placement.destination.id ||
                other.session != expected.session ||
                current.world.objects[other]?.evidence?.none { it in event.evidence } != false)
                return false
        }
        if (affirmative && event.origin == InterventionOrigin.SYNTHETIC_OBSERVATION) {
            val objectEvidence = current.world.objects[event.subject]?.evidence.orEmpty()
            if (event.evidence.none { id ->
                id in objectEvidence && current.world.evidenceRecords[id]?.evidence?.capture?.captureNs == event.observedNs
            }) return false
        }
        return validateDependencies(event, current.world, now, affirmative)
    }

    private fun validateDependencies(event: InterventionEvent, world: WorldSnapshot, now: Long,
        requireCurrent: Boolean): Boolean {
        val checked = hashSetOf<EvidenceId>()
        val path = hashSetOf<EvidenceId>()
        fun valid(id: EvidenceId): Boolean {
            if (id in checked) return true
            if (checked.size + path.size >= 256 || path.size >= 32 || !path.add(id)) return false
            val assessment = world.assessments[id] ?: return false
            val record = world.evidenceRecords[id] ?: return false
            val capture = record.evidence.capture
            if (id.token != event.context.token || assessment.evidenceId != id || assessment.policy != policy.freshness ||
                capture.token != id.token || capture.captureClockDomain != policy.clock ||
                capture.captureNs !in 0..capture.receivedElapsedNs || capture.receivedElapsedNs > now ||
                requireCurrent && (assessment.applicability != Applicability.CURRENT ||
                    assessment.contradictions.isNotEmpty() || now >= record.expiresElapsedNs)) return false
            if (!assessment.supports.all(::valid)) return false
            path.remove(id)
            checked.add(id)
            return true
        }
        return event.evidence.all(::valid)
    }

    fun reconcile(current: InterventionContext, now: Long) {
        val slot = pending ?: return
        if (now < slot.lastNs) return
        val candidate = slot.candidate
        val event = candidate.event
        val reason = when {
            now >= candidate.expiresNs -> InterventionCancellation.EXPIRED
            !matchesContext(event, current) || slot.state != current.task.state || !relevant(event, current) ->
                InterventionCancellation.CONTEXT
            current.outputBusy || !timely(event, current, now) ||
                scene(event, current.world) != slot.scene || !dependenciesValid(event, current, now) ->
                InterventionCancellation.DEPENDENCY
            else -> null
        }
        if (reason != null) fence(reason)
    }

    fun transition(candidate: InterventionCandidate, phase: InterventionDelivery, now: Long): Boolean {
        val slot = pending ?: return false
        if (slot.candidate !== candidate || now < maxOf(time, slot.lastNs) || now >= candidate.expiresNs ||
            phase !in next.getValue(slot.phase)) return false
        time = now
        slot.phase = phase
        slot.lastNs = now
        if (phase == InterventionDelivery.START_COMMITTED)
            cooldowns[meaning(candidate.event)] = deadline(now, policy.cooldownNs)
        updateDiagnostic(slot, null)
        if (phase in terminal) pending = null
        return true
    }

    fun fence(reason: InterventionCancellation) {
        val slot = pending ?: return
        slot.phase = when (slot.phase) {
            InterventionDelivery.STARTED -> InterventionDelivery.INTERRUPTED
            InterventionDelivery.START_COMMITTED -> InterventionDelivery.UNKNOWN
            else -> InterventionDelivery.CANCELLED_BEFORE_START
        }
        updateDiagnostic(slot, reason)
        pending = null
    }

    private fun updateDiagnostic(slot: Pending, cancellation: InterventionCancellation?) {
        val old = diagnostic ?: return
        diagnostic = InterventionDiagnostic(slot.candidate.event, policy.reference, old.modality, old.reason,
            old.terms, slot.candidate, slot.phase, cancellation, cooldowns[meaning(slot.candidate.event)],
            old.evaluationNs, old.dependencyNs, old.repetitionNs, old.eventToDecisionNs, old.evidenceEligible,
            old.relevant, old.frequency, old.allowsAnotherView, old.evidenceApplicability)
    }

    private fun meaning(e: InterventionEvent) =
        Meaning(e.trigger, e.placement.item.id, e.placement.destination.id, e.subject, e.alternative,
            e.requirements.mapTo(mutableSetOf()) { it.entity to it.need })
    private fun cause(e: InterventionEvent) = Cause(meaning(e), e.cause)

    private fun availableCapacity(limit: Int, urgency: Int) = if (limit > 1 && urgency < 3) limit - 1 else limit

    private fun bounded(e: InterventionEvent) = e.producer.length in 1..96 && e.cause.length in 1..192 &&
        e.evidence.size <= 64 && e.requirements.size <= 64 &&
        e.requirements.all { it.diversity.excludedObservations.size <= 128 }

    private fun scene(event: InterventionEvent, world: WorldSnapshot) =
        listOfNotNull(event.placement.item.id, event.placement.destination.id, event.alternative).map {
            world.objects[it]?.currentGeometry?.record?.evidence?.id
        }

    companion object {
        private val applicableStates = TaskState.entries.toSet() - setOf(TaskState.GOAL_VALIDATION,
            TaskState.SUSPENDED, TaskState.CANCELLED, TaskState.TERMINATED, TaskState.COMPLETED)
        private val unavailableReasons = setOf(MissingReason.UNAVAILABLE_PRODUCER, MissingReason.POLICY,
            MissingReason.PROVENANCE, MissingReason.CONTEXT, MissingReason.CLOCK, MissingReason.CAPACITY)
        private val terminal = setOf(InterventionDelivery.DENIED, InterventionDelivery.COMPLETED,
            InterventionDelivery.INTERRUPTED, InterventionDelivery.UNKNOWN, InterventionDelivery.CANCELLED_BEFORE_START)
        private val beforeStart = setOf(InterventionDelivery.GENERATED, InterventionDelivery.AUTHORIZED,
            InterventionDelivery.ACCEPTED)
        private val next = mapOf(
            InterventionDelivery.GENERATED to setOf(InterventionDelivery.AUTHORIZED, InterventionDelivery.DENIED),
            InterventionDelivery.AUTHORIZED to setOf(InterventionDelivery.ACCEPTED, InterventionDelivery.CANCELLED_BEFORE_START),
            InterventionDelivery.ACCEPTED to setOf(InterventionDelivery.START_COMMITTED, InterventionDelivery.CANCELLED_BEFORE_START),
            InterventionDelivery.START_COMMITTED to setOf(InterventionDelivery.STARTED, InterventionDelivery.UNKNOWN),
            InterventionDelivery.STARTED to setOf(InterventionDelivery.COMPLETED, InterventionDelivery.INTERRUPTED,
                InterventionDelivery.UNKNOWN),
        )
        internal fun deadline(now: Long, duration: Long) =
            if (now > Long.MAX_VALUE - duration) Long.MAX_VALUE else now + duration
    }
}

