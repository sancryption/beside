package com.beside.core.safety

import com.beside.core.intervention.InterventionCandidate
import com.beside.core.intervention.InterventionModality
import com.beside.core.tasks.TaskContext
import com.beside.core.tasks.TaskPolicyRefs

/** An isolated test grant. Production has no communication policy or output adapter for this capability. */
internal class SyntheticInterventionAuthorization(val safetyReference: String, permitted: Set<InterventionModality>) {
    val permitted = java.util.Collections.unmodifiableSet(permitted.toSet())
}

internal class AuthorizedIntervention internal constructor(internal val candidate: InterventionCandidate)
internal class InterventionDispatchTicket internal constructor(internal val authorized: AuthorizedIntervention)

internal class InterventionSafetyGate(private val authority: SyntheticInterventionAuthorization?) {
    fun authorize(candidate: InterventionCandidate, context: TaskContext, taskPolicies: TaskPolicyRefs,
        now: Long): AuthorizedIntervention? {
        if (authority == null || authority.safetyReference != taskPolicies.safety ||
            !GoalSafetyPolicy.permits(TaskCategory.BOUNDED_TABLETOP) || candidate.context != context ||
            now !in 0 until candidate.expiresNs || candidate.modality !in authority.permitted ||
            candidate.modality !in setOf(InterventionModality.SPEAK, InterventionModality.ASK, InterventionModality.EARCON))
            return null
        return AuthorizedIntervention(candidate)
    }
}
