package com.beside.core.goals

import com.beside.core.evidence.*
import com.beside.core.safety.*
import com.beside.core.tracking.TrackVisibility
import com.beside.core.world_model.*

/** Implementation-local types, not adoption of the proposed canonical JSON schema. */
enum class GoalFamily { PACK_A, SORT_B }
enum class RoleKind { ITEM, CONTAINER }
data class EntityRole(val label: String, val kind: RoleKind)
data class Placement(val item: EntityRole, val destination: EntityRole)
enum class RequirementKind { UNIQUE_IDENTITY, CURRENT_VISIBILITY, CATEGORY_TEXT, CONFIRMED_MAPPING,
    PHYSICAL_CONTAINMENT, HANDS_CLEAR, INFORMATIVE_CHANGED_VIEW, IDENTITY_REVALIDATION, FINAL_COHERENT_COVERAGE }
data class GoalRequirement(val kind: RequirementKind, val subject: EntityRole, val destination: EntityRole? = null,
    val expectedText: String? = null)
enum class GoalConstraint { STATIONARY_TABLETOP, SHALLOW_OPEN_CONTAINERS, NONOVERLAPPING_VISIBLE_CONTENTS,
    FINITE_INVENTORY, NO_BBOX_CONTAINMENT, NEW_POST_ACTION_EVIDENCE, DEPENDENCY_AWARE_FINAL_AUDIT }
enum class ForbiddenAction { NAVIGATION, HAZARDOUS_HANDLING, SEALING, CARRYING, EXCLUSIVE_CONTENTS,
    CLOUD_TRANSFER, GUIDANCE, TASK_EXECUTION }
enum class GoalFailure { MALFORMED, UNSUPPORTED, PROHIBITED, MISSING_ROLE, DUPLICATE_ROLE, INVALID_MAPPING,
    SESSION, CONSENT, POLICY, SAFETY, MISSING_ENTITY, AMBIGUOUS_IDENTITY, EVIDENCE, IDENTITY_UNPROVEN,
    WORLD_CHANGED, OBSOLETE, PAUSED, CAPACITY, SCOPE_EXPIRED, BUDGET }
enum class GoalStatus { RECEIVED, COMPILED, AWAITING_CLARIFICATION, VALIDATED, ACTIVATED, REJECTED,
    CANCELLED, SUPERSEDED }

class GoalRequirements internal constructor(val family: GoalFamily, val description: String,
    placements: Collection<Placement>) {
    val placements = immutable(placements)
    val roles = immutable(placements.flatMap { listOf(it.item, it.destination) }.distinct())
    val evidence = immutable(roles.flatMap { role -> listOf(
        GoalRequirement(RequirementKind.UNIQUE_IDENTITY, role),
        GoalRequirement(RequirementKind.CURRENT_VISIBILITY, role)) } +
        if (family == GoalFamily.SORT_B) placements.flatMap { listOf(
            GoalRequirement(RequirementKind.CATEGORY_TEXT, it.item, expectedText =
                if(it.destination.label == "TRAY A") "CATEGORY A" else "CATEGORY B"),
            GoalRequirement(RequirementKind.CONFIRMED_MAPPING, it.item, it.destination)) } else emptyList())
    // Every entry is mandatory. These describe future verification, never observed success.
    val completion = immutable(placements.flatMap { p -> listOf(
        RequirementKind.PHYSICAL_CONTAINMENT, RequirementKind.HANDS_CLEAR,
        RequirementKind.INFORMATIVE_CHANGED_VIEW, RequirementKind.IDENTITY_REVALIDATION,
        RequirementKind.FINAL_COHERENT_COVERAGE).map { GoalRequirement(it, p.item, p.destination) } })
    val constraints = immutable(GoalConstraint.entries)
    val forbidden = immutable(ForbiddenAction.entries)
    val policies = immutable(listOf("ARC-D01-D02", "ARC-D05-final-audit", "ARC-D08-unresolved"))
}

data class Compilation(val requirements: GoalRequirements? = null, val failure: GoalFailure? = null)

/** Deliberately small text language. Aliases, omitted inventory and free prose never guess roles. */
object GoalCompiler {
    private val pack = listOf("NOTEBOOK R1", "POUCH C1").map {
        Placement(EntityRole(it, RoleKind.ITEM), EntityRole("BOX B", RoleKind.CONTAINER)) }
    private val sort = listOf("A", "B").flatMap { category -> (1..3).map {
        Placement(EntityRole("CARD $category$it", RoleKind.ITEM), EntityRole("TRAY $category", RoleKind.CONTAINER)) } }
    fun compile(text: String, category: TaskCategory = TaskCategory.BOUNDED_TABLETOP): Compilation {
        if (!GoalSafetyPolicy.permits(category)) return Compilation(failure = GoalFailure.PROHIBITED)
        if (text.length !in 1..512 || text.any { it.code !in 32..126 }) return Compilation(failure = GoalFailure.MALFORMED)
        val parts = text.split(':')
        val family = when (parts.first().trim()) {
            "PACK-A" -> GoalFamily.PACK_A
            "SORT-B" -> GoalFamily.SORT_B
            else -> return Compilation(failure = GoalFailure.UNSUPPORTED)
        }
        val expected = if (family == GoalFamily.PACK_A) pack else sort
        if (parts.size > 2) return Compilation(failure = GoalFailure.MALFORMED)
        if (parts.size == 2) {
            val rows = parts[1].split(';').map { it.trim().split(" -> ") }
            if (rows.any { it.size != 2 || it.any(String::isBlank) }) return Compilation(failure = GoalFailure.MALFORMED)
            if (rows.map { it[0] }.distinct().size != rows.size) return Compilation(failure = GoalFailure.DUPLICATE_ROLE)
            if (rows.size != expected.size) return Compilation(failure = GoalFailure.MISSING_ROLE)
            if (rows.map { it[0] to it[1] }.toSet() != expected.map { it.item.label to it.destination.label }.toSet())
                return Compilation(failure = GoalFailure.INVALID_MAPPING)
        }
        return Compilation(GoalRequirements(family, text, expected))
    }
}

data class BindingCandidate(val role: EntityRole, val objectId: WorldObjectId,
    val evidence: List<EvidenceId>, val problems: List<GoalFailure>)
class Resolution internal constructor(candidates: Collection<BindingCandidate>, unresolved: Collection<EntityRole>) {
    val candidates = immutable(candidates)
    val unresolved = immutable(unresolved)
}
object EntityResolver {
    fun resolve(requirements: GoalRequirements, token: CaptureToken, world: WorldSnapshot): Resolution {
        val candidates = arrayListOf<BindingCandidate>()
        for (role in requirements.roles) for (obj in world.objects.values) {
            val matching = (obj.text + obj.classes).filter {
                (it.record.evidence.value as? EvidenceValue.Text)?.text == role.label }
            if (matching.isEmpty()) continue
            val problems = arrayListOf<GoalFailure>()
            if (obj.id.session != EvidenceSession(token)) problems.add(GoalFailure.SESSION)
            if (obj.identity == IdentityStatus.AMBIGUOUS || obj.uncertainty.any {
                    it != com.beside.core.tracking.TrackUncertainty.IDENTITY_UNVERIFIED })
                problems.add(GoalFailure.AMBIGUOUS_IDENTITY)
            if (obj.visibility != TrackVisibility.VISIBLE || obj.currentGeometry == null ||
                matching.any { it.assessment.applicability != Applicability.CURRENT ||
                    it.record.evidence.capture.token != token || it.record.expiresElapsedNs <= world.evaluatedElapsedNs } ||
                obj.evidence.any { world.assessments[it]?.applicability in setOf(Applicability.CONTRADICTED, Applicability.INVALIDATED) })
                problems.add(GoalFailure.EVIDENCE)
            // A spelling, semantic class, or tracker ID alone never proves physical identity.
            problems.add(GoalFailure.IDENTITY_UNPROVEN)
            val required = linkedSetOf<EvidenceId>()
            fun support(id: EvidenceId) {
                val pending = ArrayDeque(listOf(id))
                while(pending.isNotEmpty()) {
                    val next = pending.removeFirst()
                    if(required.add(next)) world.assessments[next]?.supports?.let(pending::addAll)
                }
            }
            matching.forEach { support(it.record.evidence.id) }
            requirements.evidence.filter { it.subject == role && it.kind == RequirementKind.CATEGORY_TEXT }
                .forEach { requirement -> obj.text.filter {
                    (it.record.evidence.value as? EvidenceValue.Text)?.text == requirement.expectedText
                }.forEach { support(it.record.evidence.id) } }
            obj.currentGeometry?.let { support(it.record.evidence.id) }
            obj.evidence.filter { it.predicate == EvidencePredicate.VISIBLE &&
                world.assessments[it]?.applicability == Applicability.CURRENT }.forEach(::support)
            candidates.add(BindingCandidate(role,obj.id,immutable(required),immutable(problems.distinct())))
        }
        return Resolution(candidates, requirements.roles.filter { role ->
            val hits = candidates.filter { it.role == role }
            hits.size != 1 || hits.single().problems.isNotEmpty()
        })
    }
}

enum class LocalAcquisitionOperation { DETECT, OCR_ROI, TRACK }
enum class ScopeCancellation { PAUSE, STOP, PERMISSION_LOSS, CONSENT_REVOCATION, SUPERSESSION, GENERATION_CHANGE, EXPIRY, BUDGET_EXHAUSTION }
data class ConsentContext(val reference: String, val revision: Long)
data class BudgetPolicy(val reference: String, val maxOperations: Int, val maxDurationNs: Long) {
    init { require(reference.isNotBlank() && maxOperations > 0 && maxDurationNs > 0) }
}
class AcquisitionScope internal constructor(val goal: RevisionRef, val token: CaptureToken,
    val consent: ConsentContext, val issuedNs: Long, val expiresNs: Long, val budget: BudgetPolicy,
    subjects: Collection<EntityRole>) {
    val purpose = "GOAL_INVENTORY_CLARIFICATION"
    val subjects = immutable(subjects)
    val predicates = immutable(listOf(EvidencePredicate.CLASS, EvidencePredicate.LABEL_TEXT, EvidencePredicate.VISIBLE))
    val operations = immutable(LocalAcquisitionOperation.entries)
    val cancellation = immutable(ScopeCancellation.entries)
    val evidenceContext = EvidenceContext() // Historical preactivation evidence stays null permanently.
}
data class ClarificationRequest(val role: EntityRole, val reason: GoalFailure)

class GoalSpec internal constructor(val ref: RevisionRef, val token: CaptureToken,
    val consent: ConsentContext, val worldRevision: Long, val requirements: GoalRequirements,
    bindings: Collection<BindingCandidate>) {
    val bindings = immutable(bindings)
    val dependencies = immutable(bindings.flatMap { it.evidence }.distinct())
    val taskReady = false
    val guidanceAuthorized = false
    val completionVerified = false
}
class GoalDiagnostic internal constructor(val ref: RevisionRef, val status: GoalStatus,
    val requirements: GoalRequirements?, val resolution: Resolution?, val spec: GoalSpec?,
    failures: Collection<GoalFailure>, val scope: AcquisitionScope? = null) {
    val failures = immutable(failures)
    val clarifications = immutable(resolution?.unresolved.orEmpty().map { role ->
        val candidates = resolution?.candidates.orEmpty().filter { it.role == role }
        ClarificationRequest(role, when {
            candidates.isEmpty() -> GoalFailure.MISSING_ENTITY
            candidates.size > 1 -> GoalFailure.AMBIGUOUS_IDENTITY
            else -> candidates.single().problems.firstOrNull() ?: GoalFailure.IDENTITY_UNPROVEN
        }) })
}

/** Test-only policy hook is internal; SessionBoundary always uses the fail-closed production path. */
internal interface SyntheticGoalAuthorization {
    fun permits(spec: GoalSpec, world: WorldSnapshot): Boolean
}

/** Called only under the serialized session owner. One current candidate and one predecessor bound memory. */
class GoalManager internal constructor(private var token: CaptureToken,
    private val synthetic: SyntheticGoalAuthorization? = null,
    reviewedBudgets: Collection<BudgetPolicy> = emptyList()) {
    private val budgets = immutable(reviewedBudgets)
    private var serial = 0L
    private var revision = 0L
    private var closed = false
    private var paused = false
    private var latest: GoalDiagnostic? = null
    private var previous: GoalDiagnostic? = null
    fun diagnostic(): GoalDiagnostic? = latest
    fun predecessor(): GoalDiagnostic? = previous
    fun revalidate(world: WorldSnapshot) {
        val d = latest ?: return
        val spec = d.spec ?: return
        if (spec.worldRevision != world.revision || spec.dependencies.any {
                world.assessments[it]?.applicability != Applicability.CURRENT })
            latest = GoalDiagnostic(d.ref,GoalStatus.AWAITING_CLARIFICATION,d.requirements,d.resolution,null,
                listOf(GoalFailure.WORLD_CHANGED))
    }
    fun modify(ref: RevisionRef, text: String, world: WorldSnapshot): GoalDiagnostic? {
        if (latest?.ref != ref || latest?.status in setOf(GoalStatus.CANCELLED,GoalStatus.REJECTED) || closed || paused) return latest
        receive(text,world)
        latest = latest?.let { GoalDiagnostic(RevisionRef(ref.id,it.ref.revision),it.status,it.requirements,it.resolution,null,it.failures) }
        return latest
    }

    fun receive(text: String, world: WorldSnapshot, category: TaskCategory = TaskCategory.BOUNDED_TABLETOP): GoalDiagnostic? {
        if (closed || paused) return latest
        previous = latest?.let { GoalDiagnostic(it.ref, GoalStatus.SUPERSEDED,it.requirements,it.resolution,null,emptyList()) }
        serial = Math.addExact(serial,1); revision = Math.addExact(revision,1)
        val ref = RevisionRef("goal-${token.processNamespace}-${token.session}-$serial", revision)
        latest = GoalDiagnostic(ref,GoalStatus.RECEIVED,null,null,null,emptyList())
        val compiled = GoalCompiler.compile(text,category)
        latest = if (compiled.failure != null) GoalDiagnostic(ref,GoalStatus.REJECTED,null,null,null,listOf(compiled.failure))
        else GoalDiagnostic(ref,GoalStatus.COMPILED,compiled.requirements,null,null,emptyList())
        return resolve(ref,world)
    }

    fun resolve(ref: RevisionRef, world: WorldSnapshot): GoalDiagnostic? {
        val d = latest ?: return null
        if (closed || paused || ref != d.ref || d.status !in setOf(GoalStatus.COMPILED,GoalStatus.AWAITING_CLARIFICATION)) return d
        val r = d.requirements ?: return d
        val resolution = EntityResolver.resolve(r,token,world)
        latest = GoalDiagnostic(ref,GoalStatus.AWAITING_CLARIFICATION,r,resolution,null,emptyList())
        return latest
    }

    fun requestScope(ref: RevisionRef, consent: ConsentContext?, budget: BudgetPolicy?, now: Long): GoalDiagnostic? {
        val d = latest ?: return null
        if (closed || paused || d.ref != ref || d.status != GoalStatus.AWAITING_CLARIFICATION) return d
        val failure = when {
            consent == null || consent.reference.isBlank() || consent.revision < 1 -> GoalFailure.CONSENT
            budget == null || budget !in budgets -> GoalFailure.BUDGET
            now < 0 || now > Long.MAX_VALUE - budget.maxDurationNs -> GoalFailure.SCOPE_EXPIRED
            else -> null
        }
        latest = GoalDiagnostic(d.ref,d.status,d.requirements,d.resolution,null,listOfNotNull(failure),
            if (failure == null) AcquisitionScope(ref,token,consent!!,now,now+budget!!.maxDurationNs,budget,d.requirements!!.roles) else null)
        return latest
    }

    fun scopeApplicable(scope: AcquisitionScope, consent: ConsentContext, now: Long, operationsUsed: Int): Boolean =
        !closed && !paused && latest?.status == GoalStatus.AWAITING_CLARIFICATION && latest?.scope === scope &&
        scope.goal == latest?.ref && scope.token == token && scope.consent == consent &&
        now >= scope.issuedNs && now < scope.expiresNs && operationsUsed >= 0 && operationsUsed < scope.budget.maxOperations

    fun validate(ref: RevisionRef, expectedWorldRevision: Long, world: WorldSnapshot,
        consent: ConsentContext?, safetyAuthorized: Boolean, policyReferences: Set<String>,
        confirmedBindings: Map<EntityRole,WorldObjectId> = emptyMap()): GoalDiagnostic? {
        val d = latest ?: return null
        if (closed || ref != d.ref || d.status !in setOf(GoalStatus.COMPILED,GoalStatus.AWAITING_CLARIFICATION,GoalStatus.VALIDATED)) return d
        val r = d.requirements ?: return d
        val resolution = EntityResolver.resolve(r,token,world)
        val errors = arrayListOf<GoalFailure>()
        if (paused) errors.add(GoalFailure.PAUSED)
        if (consent == null || consent.reference.isBlank() || consent.revision < 1) errors.add(GoalFailure.CONSENT)
        if (!safetyAuthorized) errors.add(GoalFailure.SAFETY)
        if (!policyReferences.containsAll(r.policies) || "ARC-D08-unresolved" in r.policies && synthetic == null) errors.add(GoalFailure.POLICY)
        if (world.revision != expectedWorldRevision) errors.add(GoalFailure.WORLD_CHANGED)
        if (world.capacityExhausted) errors.add(GoalFailure.CAPACITY)
        if (confirmedBindings.keys != r.roles.toSet() || confirmedBindings.values.toSet().size != r.roles.size)
            errors.add(GoalFailure.MISSING_ROLE)
        if (confirmedBindings.values.any { it.session != EvidenceSession(token) }) errors.add(GoalFailure.SESSION)
        val bound = r.roles.mapNotNull { role -> resolution.candidates.singleOrNull {
            it.role == role && it.objectId == confirmedBindings[role] } }
        if (bound.size != r.roles.size) errors.add(GoalFailure.MISSING_ENTITY)
        if (resolution.candidates.groupBy { it.role }.values.any { it.size > 1 }) errors.add(GoalFailure.AMBIGUOUS_IDENTITY)
        if (bound.any { it.problems.any { p -> p != GoalFailure.IDENTITY_UNPROVEN } }) errors.add(GoalFailure.EVIDENCE)
        for(requirement in r.evidence.filter { it.kind == RequirementKind.CATEGORY_TEXT }) {
            val id = confirmedBindings[requirement.subject]
            val category = id?.let(world.objects::get)?.text.orEmpty().filter {
                (it.record.evidence.value as? EvidenceValue.Text)?.text == requirement.expectedText }
            if(category.isEmpty() || category.any { it.assessment.applicability != Applicability.CURRENT ||
                    it.record.evidence.capture.token != token }) errors.add(GoalFailure.EVIDENCE)
        }
        val spec = consent?.let { GoalSpec(ref,token,it,world.revision,r,bound) }
        if (spec == null || synthetic?.permits(spec,world) != true) errors.add(GoalFailure.IDENTITY_UNPROVEN)
        latest = GoalDiagnostic(ref,if(errors.isEmpty()) GoalStatus.VALIDATED else GoalStatus.AWAITING_CLARIFICATION,
            r,if(errors.isEmpty()) Resolution(resolution.candidates,emptyList()) else resolution,
            if(errors.isEmpty()) spec else null,errors.distinct())
        return latest
    }

    fun activate(ref: RevisionRef, world: WorldSnapshot, consent: ConsentContext?): GoalDiagnostic? {
        val d = latest ?: return null
        val spec = d.spec ?: return d
        if (closed || paused || ref != d.ref || d.status != GoalStatus.VALIDATED) return d
        val valid = spec.token == token && spec.consent == consent && world.revision == spec.worldRevision &&
            spec.dependencies.all { world.assessments[it]?.applicability == Applicability.CURRENT } &&
            synthetic?.permits(spec,world) == true
        latest = GoalDiagnostic(ref,if(valid) GoalStatus.ACTIVATED else GoalStatus.AWAITING_CLARIFICATION,
            d.requirements,d.resolution,if(valid) spec else null,if(valid) emptyList() else listOf(GoalFailure.WORLD_CHANGED))
        return latest
    }
    fun cancel(ref: RevisionRef): GoalDiagnostic? {
        val d = latest ?: return null
        if (ref == d.ref && !closed) latest = GoalDiagnostic(ref,GoalStatus.CANCELLED,d.requirements,d.resolution,null,emptyList())
        return latest
    }
    fun pause(next: CaptureToken) {
        if(closed || EvidenceSession(next) != EvidenceSession(token) || next.generation <= token.generation) return
        paused = true; token = next
        latest = latest?.let { GoalDiagnostic(it.ref,if(it.status in setOf(GoalStatus.CANCELLED,GoalStatus.REJECTED)) it.status
            else GoalStatus.AWAITING_CLARIFICATION,it.requirements,null,null,listOf(GoalFailure.PAUSED)) }
    }
    fun resume(next: CaptureToken) {
        if (!closed && EvidenceSession(next) == EvidenceSession(token) && next.generation >= token.generation) {
            token=next; paused=false
        }
    }
    fun delete() { closed=true; latest=null; previous=null }
}
