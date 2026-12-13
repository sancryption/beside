package com.beside.core.safety

import com.beside.core.evidence.AdmissionResult
import com.beside.core.evidence.EvidenceLedger
import com.beside.core.evidence.EvidenceCapture
import com.beside.core.evidence.EvidenceProducer
import com.beside.core.evidence.EvidenceRecord
import com.beside.core.evidence.EvidenceRejection
import com.beside.core.evidence.EvidenceSession
import com.beside.core.evidence.EvidenceValue
import com.beside.core.evidence.LedgerDiagnostics
import com.beside.core.evidence.NormalizedEvidence
import java.util.UUID
import com.beside.core.world_model.*
import com.beside.core.goals.*
import com.beside.core.evidence.RevisionRef
import com.beside.core.scheduler.*
import com.beside.core.tasks.*
import com.beside.core.verification.*
import com.beside.core.intervention.*

/** Implementation-local capture lifecycle, separate from deterministic task progression. */
enum class CaptureState { INACTIVE, READY, CAPTURING, PAUSED, FAULT }
enum class TaskCategory {
    BOUNDED_TABLETOP, NAVIGATION, ROAD_CROSSING, COLLISION_CLEARANCE, EMERGENCY,
    MEDICATION, HAZARDOUS_EQUIPMENT, PAYMENT, HOUSEHOLD_EXECUTION, UNKNOWN,
}
enum class TaskRejection { PROHIBITED, IMPLEMENTATION_UNAVAILABLE }
object GoalSafetyPolicy {
    fun permits(category: TaskCategory) = category == TaskCategory.BOUNDED_TABLETOP
}
enum class ControlMessage {
    READY, SESSION_READY, CAMERA_STARTING, CAMERA_ACTIVE, PAUSED, ENDED, PERMISSION_REQUIRED,
    CAMERA_UNAVAILABLE, CLEANUP_FAILED, CAPTURE_EXPIRED,
}
data class CaptureToken(val processNamespace: String, val session: Long, val generation: Long)
data class CaptureSnapshot(
    val state: CaptureState = CaptureState.INACTIVE,
    val token: CaptureToken? = null,
    val message: ControlMessage = ControlMessage.READY,
    val cameraConfirmed: Boolean = false,
)

/** Explicit experimental limits, not calibrated task/scheduler policy. No persistence. */
data class DevelopmentCapturePolicy(
    val maxCaptureNs: Long = 600_000_000_000L,
    val maxFrameLeaseNs: Long = 100_000_000L,
) {
    init {
        require(maxCaptureNs in 1..600_000_000_000L)
        require(maxFrameLeaseNs in 1..100_000_000L)
    }
}

internal data class SyntheticSessionPolicies(val goal: SyntheticGoalAuthorization, val task: SyntheticTaskAuthority,
    val freshness: FreshnessPolicy, val scheduler: SchedulerPolicy? = null,
    val verificationPolicy: ExperimentalVerificationPolicy? = null, val cueSource: SyntheticCueSource? = null,
    val intervention: SyntheticInterventionSetup? = null)

internal data class SyntheticInterventionSetup(val policy: ExperimentalInterventionPolicy,
    val preferences: InterventionPreferences, val source: SyntheticInterventionSource? = null,
    val authorization: SyntheticInterventionAuthorization? = null)

/** Serialized control fence shared by capture admission and all UI state feedback. */
class SessionBoundary internal constructor(
    private val nowNs: () -> Long,
    private val policy: DevelopmentCapturePolicy,
    private val namespace: String,
    private val synthetic: SyntheticSessionPolicies?,
    private val visualAssistance: Boolean = false,
) {
    constructor(nowNs: () -> Long, policy: DevelopmentCapturePolicy = DevelopmentCapturePolicy(),
        namespace: String = UUID.randomUUID().toString(), visualAssistance: Boolean = false) :
        this(nowNs, policy, namespace, null, visualAssistance)

    private var counter = 0L
    private var generation = 0L
    private var permission = false
    private var consent = false
    private var foreground = false
    private var deadline = 0L
    private var current = CaptureSnapshot()
    private var evidence: EvidenceLedger? = null
    private var world: SessionWorldModel? = null
    private var goals: GoalManager? = null
    private var scheduler: PerceptionScheduler? = null
    private var task: TaskEngine? = null
    private var verifier = PhysicalVerifier()
    private var verificationDiagnostic: VerificationDiagnostic? = null
    private var intervention: InterventionPolicy? = null
    private var interventionAuthorization: AuthorizedIntervention? = null
    private var interventionTicket: InterventionDispatchTicket? = null
    private var latestInterventionEvent: InterventionEvent? = null
    private var latestInterventionState: TaskState? = null
    private var invalidatedGuidance: InterventionEvent? = null
    private var voiceConsent: CaptureToken? = null
    private var handsFreeVoice = false
    private var voiceSequence = 0L
    private var recognition: RecognitionTurn? = null
    private var output: VoiceTicket? = null
    private var delivery: VoiceDelivery? = null
    private var repeated: VoiceFeedback? = null
    private var repeatedAnswer: VisualAnswer? = null
    private var visual: VisualRequest? = null
    private var completedVisualRead: String? = null
    private var visualFrame: VisualFrame? = null
    private var visualFailure: VisualCaptureFailure? = null
    private var expiredVisualTicket: VoiceTicket? = null
    private var conversationalFocus: String? = null
    private var mentionedSceneLabels: Set<String> = emptySet()
    private data class VisualVocabulary(val token: CaptureToken, val labels: Set<String>, val preferred: Set<String>)
    private var visualVocabulary: VisualVocabulary? = null

    @Synchronized fun noteVisualVocabulary(token: CaptureToken, labels: Collection<String>,
        preferred: Collection<String> = emptyList()) {
        if (!admits(token)) return
        val supported = labels.toSet()
        visualVocabulary = VisualVocabulary(token, supported, preferred.intersect(supported))
    }

    @Synchronized fun consentToVoice(token: CaptureToken, handsFree: Boolean = false): Boolean {
        if (!voiceContext(token)) return false
        voiceConsent = token
        handsFreeVoice = handsFree
        return true
    }

    @Synchronized fun hasVoiceConsent(token: CaptureToken): Boolean = voiceAllowed(token)

    @Synchronized fun hasHandsFreeConsent(token: CaptureToken): Boolean =
        handsFreeVoice && voiceAllowed(token)

    @Synchronized fun revokeVoice() {
        voiceConsent = null
        handsFreeVoice = false
        recognition = null
        interruptVoice()
        repeated = null
        repeatedAnswer = null
        visualFrame = null
        conversationalFocus = null
        mentionedSceneLabels = emptySet()
    }

    @Synchronized fun beginRecognition(token: CaptureToken, model: String): RecognitionTurn? {
        if (!voiceAllowed(token) || recognition != null || output != null || visual != null ||
            model.isBlank() || model.length > 96) return null
        val now = nowNs()
        expiredVisualTicket = null
        val vocabulary = visualVocabulary?.takeIf { it.token == token }
        val labels = vocabulary?.labels.orEmpty()
        val aliases = visualObjectAliases.filterValues { it in labels }
        val preferred = vocabulary?.preferred.orEmpty()
        val priorityHints = preferred + aliases.filterValues { it in preferred }.keys
        val hints = priorityHints.sorted() + ((labels + aliases.keys) - priorityHints).sorted()
        return RecognitionTurn(token, ++voiceSequence, now, now + 12_000_000_000L, model, hints)
            .also { recognition = it }
    }

    @Synchronized fun endRecognition(turn: RecognitionTurn) {
        if (recognition === turn) recognition = null
    }

    @Synchronized fun receiveTranscript(candidate: TranscriptCandidate): VoiceTicket? {
        val turn = candidate.turn
        val at = nowNs()
        if (recognition !== turn || !voiceAllowed(turn.token) ||
            candidate.observedNs !in turn.openedNs..at || at >= turn.deadlineNs || !candidate.final) return null
        recognition = null
        if (candidate.alternatives.all(String::isBlank)) return null
        val command = interpretSpeech(candidate.alternatives)
        if (current.state == CaptureState.PAUSED && command !in setOf(SpokenCommand.STOP, SpokenCommand.RESUME))
            return null
        val feedback = when (command) {
            SpokenCommand.STOP -> { stop(); null }
            SpokenCommand.PAUSE -> {
                val keepWakeWord = handsFreeVoice
                val next = pause()
                if (keepWakeWord && current.state == CaptureState.PAUSED)
                    next.token?.let { consentToVoice(it, handsFree = true) }
                null
            }
            SpokenCommand.PAUSE_CLARIFICATION -> VoiceFeedback.PAUSE_CLARIFICATION
            SpokenCommand.RESUME -> {
                val keepWakeWord = handsFreeVoice
                val next = resume()
                if (keepWakeWord && current.state == CaptureState.READY)
                    next.token?.let { consentToVoice(it, handsFree = true) }
                null
            }
            SpokenCommand.CANCEL -> {
                val goal = goals?.diagnostic()
                if (goal == null || goal.status in setOf(GoalStatus.CANCELLED, GoalStatus.REJECTED))
                    VoiceFeedback.NO_GOAL
                else { cancelGoal(goal.ref); VoiceFeedback.GOAL_CANCELLED }
            }
            SpokenCommand.REPEAT -> return repeatSpeech(turn.token)
            SpokenCommand.HELP -> if (visualAssistance) VoiceFeedback.VISUAL_HELP else VoiceFeedback.HELP
            SpokenCommand.PACK, SpokenCommand.SORT -> {
                if (!admits(turn.token)) VoiceFeedback.CAMERA_REQUIRED
                else {
                    val code = if (command == SpokenCommand.PACK) "PACK-A" else "SORT-B"
                    if (visualAssistance) return taskSpeech(turn.token, code)
                    submitGoal(code)
                    VoiceFeedback.GOAL_PENDING
                }
            }
            SpokenCommand.UNKNOWN -> return if (visualAssistance) {
                receiveVisualSpeech(turn.token, candidate.alternatives)
            } else issueVoice(turn.token, VoiceFeedback.ASK_AGAIN)
        }
        return feedback?.let { issueVoice(turn.token, it) }
    }

    private fun issueVoice(token: CaptureToken, feedback: VoiceFeedback, answer: VisualAnswer? = null,
        request: VisualRequest? = null): VoiceTicket? {
        if (!voiceAllowed(token) || output != null) return null
        val issued = nowNs()
        val startBy = minOf(issued + 7_000_000_000L, answer?.expiresNs ?: Long.MAX_VALUE)
        if (issued >= startBy) return null
        delivery = VoiceDelivery.AUTHORIZED
        return VoiceTicket(token, ++voiceSequence, feedback, startBy,
            issued + 20_000_000_000L, answer, request).also { output = it }
    }

    private fun answerSpeech(token: CaptureToken, speech: String) =
        issueVoice(token, VoiceFeedback.VISUAL_ANSWER, VisualAnswer(speech, emptyList(), Long.MAX_VALUE))

    private fun repeatSpeech(token: CaptureToken): VoiceTicket? {
        val answer = repeatedAnswer
        return when {
            answer != null && applicableAnswer(answer) -> issueVoice(token, VoiceFeedback.VISUAL_ANSWER, answer)
            answer != null -> answerSpeech(token, "That camera observation has expired. Ask again for a fresh view.")
            else -> issueVoice(token, repeated ?: VoiceFeedback.NOTHING_TO_REPEAT)
        }
    }

    private fun applicableAnswer(answer: VisualAnswer): Boolean {
        if (nowNs() >= answer.expiresNs) return false
        if (answer.records.isEmpty()) return true
        val world = world?.snapshot() ?: return false
        return answer.records.all { world.assessments[it]?.applicability == Applicability.CURRENT }
    }

    private fun receiveVisualSpeech(token: CaptureToken, alternatives: List<String>): VoiceTicket? {
        val vocabulary = visualVocabulary?.takeIf { it.token == token }?.labels
        val uncertain = mutableSetOf<String>()
        val interpretations = interpretVisualSpeech(alternatives) { name ->
            if (vocabulary == null) visualObjectAliases[name] ?: name
            else {
                val matches = visualLabelMatches(name, vocabulary)
                if (matches.size > 1) uncertain.addAll(matches)
                matches.singleOrNull() ?: name
            }
        } ?: return issueVoice(token, VoiceFeedback.ASK_AGAIN)
        val intent = interpretations.singleOrNull()
        val alternativeSubjects = interpretations.mapNotNull { it.subject }.toSet()
        if (alternativeSubjects.size > 1 && interpretations.all {
                it.kind in setOf(VisualIntent.FIND, VisualIntent.VISIBILITY) && it.subject != "it"
            }) uncertain.addAll(alternativeSubjects)
        if (uncertain.isNotEmpty()) {
            val options = uncertain.sorted().take(3).joinToString(" or ")
            return answerSpeech(token, "Which object did you mean, $options? Ask me to find it by name.")
        }
        return when (intent?.kind) {
            null -> issueVoice(token, VoiceFeedback.ASK_AGAIN)
            VisualIntent.REPEAT -> repeatSpeech(token)
            VisualIntent.PAUSE -> { pause(); null }
            VisualIntent.ORGANIZE -> answerSpeech(token, "Would you like help with packing or sorting?")
            VisualIntent.PACK -> taskSpeech(token, "PACK-A")
            VisualIntent.SORT -> taskSpeech(token, "SORT-B")
            VisualIntent.NEXT -> taskSpeech(token)
            VisualIntent.CHECK -> if (!admits(token)) issueVoice(token, VoiceFeedback.CAMERA_REQUIRED)
                else answerSpeech(token, "I can't verify that placement from this camera evidence.")
            VisualIntent.SCENE, VisualIntent.READ, VisualIntent.FIND, VisualIntent.VISIBILITY,
            VisualIntent.COUNT, VisualIntent.RELATION -> {
                if (!admits(token)) return issueVoice(token, VoiceFeedback.CAMERA_REQUIRED)
                val subject = if (intent.subject == "it") conversationalFocus ?: return answerSpeech(token,
                    "Which object do you mean? Say its name.") else intent.subject
                val reference = if (intent.reference == "it") conversationalFocus ?: return answerSpeech(token,
                    "Which other object do you mean? Say its name.") else intent.reference
                if (vocabulary != null) {
                    val unsupported = listOfNotNull(subject, reference).firstOrNull { it !in vocabulary }
                    if (unsupported != null)
                        return answerSpeech(token, "The current detector does not have a label for $unsupported.")
                }
                // Keep the requested label available for a retry after reframing, even when detection misses.
                if (intent.kind in setOf(VisualIntent.FIND, VisualIntent.VISIBILITY)) conversationalFocus = subject
                openVisualRequest(token, intent.copy(subject = subject, reference = reference),
                    if (intent.otherObjects) mentionedSceneLabels else emptySet())
                null
            }
        }
    }

    private fun openVisualRequest(token: CaptureToken, intent: VisualRequestIntent, mentioned: Set<String>,
        retry: Boolean = false, exhausted: Boolean = false): VisualRequest {
        val opened = nowNs()
        val duration = when {
            exhausted -> 0L
            intent.kind == VisualIntent.READ -> 5_000_000_000L
            else -> 2_500_000_000L
        }
        visualFailure = if (retry) VisualCaptureFailure.EXPIRED else null
        completedVisualRead = null
        return VisualRequest(token, "voice-${++voiceSequence}", opened, opened + duration, intent, mentioned, retry)
            .also { visual = it }
    }

    private fun taskSpeech(token: CaptureToken, code: String? = null): VoiceTicket? {
        if (!admits(token)) return issueVoice(token, VoiceFeedback.CAMERA_REQUIRED)
        val goal = if (code != null) submitGoal(code) else goals?.diagnostic()?.let { currentGoal ->
            worldSnapshot()?.let { goals?.resolve(currentGoal.ref, it) } ?: currentGoal
        }
        if (goal == null || goal.status in setOf(GoalStatus.REJECTED, GoalStatus.CANCELLED)) {
            return answerSpeech(token, "There is no active task request. Ask for packing or sorting.")
        }
        if (code == null) {
            val missing = goal.clarifications.firstOrNull { it.reason == GoalFailure.MISSING_ENTITY }
            if (missing != null) {
                return answerSpeech(token, "I need clearer evidence for ${missing.role.label}. You can center its label and ask me to read it. Placement guidance is unavailable.")
            }
        }
        val summary = when (goal.requirements?.family) {
            GoalFamily.PACK_A -> "The supported packing setup uses notebook R1, pouch C1, and box B."
            GoalFamily.SORT_B -> "The supported sorting setup uses category A and B cards and trays A and B."
            null -> return issueVoice(token, VoiceFeedback.GOAL_PENDING)
        }
        return answerSpeech(token, "$summary I can't verify the required identities and placements, so I can only describe the setup.")
    }

    @Synchronized fun noteVisualFrame(capture: EvidenceCapture, rotation: Int, deadlineNs: Long) {
        if (visualAssistance && admits(capture.token) && rotation in setOf(0, 90, 180, 270) &&
            capture.receivedElapsedNs > (visualFrame?.capture?.receivedElapsedNs ?: -1) &&
            nowNs() in capture.receivedElapsedNs until deadlineNs) {
            visualFrame = VisualFrame(capture, rotation, deadlineNs)
        }
    }

    @Synchronized fun pendingVisualRequest(token: CaptureToken): VisualRequest? =
        visual?.takeIf { it.token == token && voiceAllowed(token) && admits(token) }

    @Synchronized fun noteVisualFailure(request: VisualRequest, failure: VisualCaptureFailure) {
        if (pendingVisualRequest(request.token) === request && nowNs() < request.deadlineNs &&
            (visualFailure?.ordinal ?: -1) < failure.ordinal) visualFailure = failure
    }

    @Synchronized fun needsVisualDetection(token: CaptureToken): Boolean {
        val request = pendingVisualRequest(token) ?: return false
        val now = nowNs()
        return !request.needsText && now < request.deadlineNs && visualFrame?.let {
            it.capture.receivedElapsedNs < request.openedNs || now >= it.deadlineNs
        } != false
    }

    @Synchronized fun hasPendingGoal(token: CaptureToken): Boolean =
        current.token == token && goals?.diagnostic()?.status == GoalStatus.AWAITING_CLARIFICATION

    @Synchronized fun pollVisualRequest(request: VisualRequest, trace: ((String) -> Unit)? = null): VoiceTicket? {
        if (pendingVisualRequest(request.token) !== request) return null
        val now = nowNs()
        val hasObservation = if (request.needsText) completedVisualRead == request.id
            else (visualFrame?.capture?.receivedElapsedNs ?: -1) >= request.openedNs
        val snapshot = if (now < request.deadlineNs && hasObservation) world?.snapshot() else null
        val answer = snapshot?.let { answerVisual(request, it, visualFrame, now) }
        if (answer == null && now < request.deadlineNs) return null
        val failure = if (!request.needsText && hasObservation && now >= (visualFrame?.deadlineNs ?: Long.MAX_VALUE))
            VisualCaptureFailure.EXPIRED else visualFailure
        if (trace != null) {
            val frame = visualFrame?.takeIf { !request.needsText && hasObservation }
            val records = snapshot?.evidenceRecords?.values.orEmpty()
                .filter { it.evidence.id.observationId == frame?.capture?.observationId &&
                    it.evidence.id.producer == EvidenceProducer.DETECTOR && it.evidence.value is EvidenceValue.Text }
                .take(32)
                .joinToString { record ->
                    val label = (record.evidence.value as? EvidenceValue.Text)?.text ?: return@joinToString ""
                    "$label/${record.evidence.rawScore?.value}/${snapshot?.assessments?.get(record.evidence.id)?.applicability}"
                }
            trace("request=${request.id} observation=${frame?.capture?.observationId} " +
                "frameAgeMs=${frame?.let { (now - it.capture.receivedElapsedNs) / 1_000_000 }} " +
                "detectorEvidence=[$records] answerRecords=${answer?.records?.size} failure=$failure timedOut=${answer == null}")
        }
        val feedback = when (failure) {
            VisualCaptureFailure.EXPIRED -> VoiceFeedback.VISUAL_EVIDENCE_EXPIRED
            VisualCaptureFailure.EVIDENCE_REJECTED -> VoiceFeedback.VISUAL_EVIDENCE_REJECTED
            VisualCaptureFailure.DETECTOR_UNAVAILABLE -> VoiceFeedback.VISUAL_DETECTOR_UNAVAILABLE
            else -> if (request.needsText) VoiceFeedback.NO_TEXT_EVIDENCE else VoiceFeedback.NO_VISUAL_EVIDENCE
        }
        val ticket = if (answer == null) issueVoice(request.token, feedback)
            else issueVoice(request.token, VoiceFeedback.VISUAL_ANSWER, answer,
                request.takeIf { answer.records.isNotEmpty() })
        if (ticket != null) {
            visual = null
            completedVisualRead = null
            visualFailure = null
        }
        return ticket
    }

    /** Reacquire once when a grounded response loses admission before playback. */
    @Synchronized fun refreshVisualAnswer(ticket: VoiceTicket): VisualRequest? {
        val request = ticket.visualRequest ?: return null
        val beforePlayback = output === ticket && delivery in setOf(
            VoiceDelivery.AUTHORIZED, VoiceDelivery.ACCEPTED, VoiceDelivery.START_COMMITTED)
        if ((expiredVisualTicket !== ticket && !beforePlayback) || !voiceAllowed(ticket.token) ||
            !admits(ticket.token) || ticket.answer?.let(::applicableAnswer) != false) return null
        expiredVisualTicket = null
        finishVoice(VoiceDelivery.CANCELLED_BEFORE_START)
        return openVisualRequest(request.token, request.intent, request.mentioned, retry = true,
            exhausted = request.retried)
    }

    @Synchronized fun acceptVoice(ticket: VoiceTicket) =
        advanceVoice(ticket, VoiceDelivery.AUTHORIZED, VoiceDelivery.ACCEPTED)

    @Synchronized fun commitVoiceStart(ticket: VoiceTicket) =
        advanceVoice(ticket, VoiceDelivery.ACCEPTED, VoiceDelivery.START_COMMITTED)

    @Synchronized fun acknowledgeVoice(ticket: VoiceTicket, result: VoiceDelivery): Boolean {
        if (output !== ticket || !voiceAllowed(ticket.token)) return false
        if (nowNs() >= ticket.finishByNs) {
            finishVoice(VoiceDelivery.UNKNOWN)
            return false
        }
        when (result) {
            VoiceDelivery.STARTED -> {
                if (delivery != VoiceDelivery.START_COMMITTED) return false
                if (ticket.hasVisualEvidence && ticket.answer?.let(::applicableAnswer) != true) {
                    expiredVisualTicket = ticket
                    finishVoice(VoiceDelivery.CANCELLED_BEFORE_START)
                    return false
                }
                delivery = result
            }
            VoiceDelivery.COMPLETED -> {
                if (delivery != VoiceDelivery.STARTED) return false
                repeated = ticket.message
                repeatedAnswer = ticket.answer
                ticket.answer?.focus?.let { conversationalFocus = it }
                ticket.answer?.mentioned?.let { mentionedSceneLabels = it }
                finishVoice(result)
            }
            VoiceDelivery.UNKNOWN -> finishVoice(result)
            else -> return false
        }
        return true
    }

    @Synchronized fun interruptVoice() {
        expiredVisualTicket = null
        visual = null
        visualFailure = null
        completedVisualRead = null
        if (output == null) return
        finishVoice(when (delivery) {
            VoiceDelivery.AUTHORIZED, VoiceDelivery.ACCEPTED -> VoiceDelivery.CANCELLED_BEFORE_START
            VoiceDelivery.STARTED -> VoiceDelivery.INTERRUPTED
            else -> VoiceDelivery.UNKNOWN
        })
    }

    @Synchronized fun voiceDelivery(): VoiceDelivery? = delivery

    @Synchronized fun ownsVoice(ticket: VoiceTicket): Boolean =
        output === ticket && voiceAllowed(ticket.token) && nowNs() < ticket.finishByNs

    private fun advanceVoice(ticket: VoiceTicket, from: VoiceDelivery, to: VoiceDelivery): Boolean {
        if (output !== ticket || delivery != from || !voiceAllowed(ticket.token)) return false
        if (nowNs() >= ticket.startByNs || ticket.answer?.let { !applicableAnswer(it) } == true) {
            if (ticket.hasVisualEvidence) expiredVisualTicket = ticket
            finishVoice(VoiceDelivery.CANCELLED_BEFORE_START)
            return false
        }
        delivery = to
        return true
    }

    private fun finishVoice(result: VoiceDelivery) {
        output = null
        delivery = result
    }

    private fun voiceContext(token: CaptureToken): Boolean {
        if (current.state == CaptureState.CAPTURING && !admits(token)) return false
        return foreground && current.token == token && current.state in
            setOf(CaptureState.READY, CaptureState.CAPTURING, CaptureState.PAUSED)
    }

    private fun voiceAllowed(token: CaptureToken) = voiceContext(token) && voiceConsent == token

    @Synchronized fun snapshot(): CaptureSnapshot = current

    @Synchronized fun start(): CaptureSnapshot {
        if (current.state != CaptureState.INACTIVE) return current
        counter = Math.addExact(counter, 1)
        generation = Math.addExact(generation, 1)
        consent = false
        delivery = null
        current = CaptureSnapshot(CaptureState.READY, token(), ControlMessage.SESSION_READY)
        evidence = EvidenceLedger(EvidenceSession(token()))
        world = SessionWorldModel(EvidenceSession(token()), synthetic?.freshness ?:
            if (visualAssistance) VisualAnswerFreshness else UnresolvedFreshness)
        goals = GoalManager(token(), synthetic?.goal)
        scheduler = PerceptionScheduler(EvidenceSession(token()), synthetic?.scheduler)
        task = TaskEngine(EvidenceSession(token()), nowNs(), synthetic?.task)
        verifier = PhysicalVerifier(synthetic?.verificationPolicy, synthetic?.cueSource)
        verificationDiagnostic = null
        intervention = synthetic?.intervention?.let { InterventionPolicy(it.policy, it.source, it.preferences) }
        return current
    }

    @Synchronized fun permissions(granted: Boolean): CaptureSnapshot {
        permission = granted
        if (!granted && current.state == CaptureState.CAPTURING) pause(ControlMessage.PERMISSION_REQUIRED)
        if (!granted && current.state == CaptureState.READY) current = current.copy(message = ControlMessage.PERMISSION_REQUIRED)
        return current
    }

    @Synchronized fun foreground(value: Boolean): CaptureSnapshot {
        foreground = value
        if (!value) { revokeVoice(); pause() }
        return current
    }

    @Synchronized fun enableCamera(explicitConsent: Boolean): CaptureSnapshot {
        if (current.state != CaptureState.READY || !foreground) return current
        consent = explicitConsent
        if (!permission || !consent) {
            current = current.copy(message = ControlMessage.PERMISSION_REQUIRED)
            return current
        }
        deadline = Math.addExact(nowNs(), policy.maxCaptureNs)
        current = current.copy(state = CaptureState.CAPTURING, message = ControlMessage.CAMERA_STARTING)
        return current
    }

    @Synchronized fun admits(token: CaptureToken): Boolean {
        if (current.state == CaptureState.CAPTURING && nowNs() >= deadline) pause(ControlMessage.CAPTURE_EXPIRED)
        return current.token == token && current.state == CaptureState.CAPTURING &&
            permission && consent && foreground
    }

    @Synchronized fun frameArrived(token: CaptureToken): Boolean {
        if (!admits(token)) return false
        current = current.copy(cameraConfirmed = true, message = ControlMessage.CAMERA_ACTIVE)
        return true
    }

    /** Commit and stop/revocation share the control lock. The scoped check also fences individual jobs. */
    @Synchronized fun admitEvidence(token: CaptureToken, normalized: NormalizedEvidence,
        scopedPermission: () -> Boolean): AdmissionResult {
        val ledger = evidence ?: return AdmissionResult(rejection = EvidenceRejection.DELETED)
        if (EvidenceSession(token) != EvidenceSession(current.token ?: return AdmissionResult(
                rejection = EvidenceRejection.DELETED))) return AdmissionResult(rejection = EvidenceRejection.FOREIGN_SESSION)
        fun authorized() = admits(token) && scopedPermission()
        return when (normalized) {
            is NormalizedEvidence.Batch -> {
                if (normalized.capture.token != token) return AdmissionResult(rejection = EvidenceRejection.INVALID_CONTEXT)
                ledger.admit(token, normalized.records, nowNs, ::authorized).also {
                    if (it.rejection == null) {
                        val request = visual?.takeIf { request -> request.needsText }
                        if (request != null && normalized.records.any { draft ->
                                draft.id.producer == EvidenceProducer.OCR &&
                                    draft.id.producerKey.startsWith("${request.id}:")
                            }) completedVisualRead = request.id
                        world?.refresh(ledger, nowNs(), current.token)?.let(::revalidate)
                    }
                }
            }
            is NormalizedEvidence.Rejected -> {
                val reason = if (authorized()) normalized.reason else EvidenceRejection.CANCELLED
                ledger.recordRejection(reason)
                AdmissionResult(rejection = reason)
            }
        }
    }

    @Synchronized fun worldSnapshot(): WorldSnapshot? {
        val ledger = evidence ?: return null
        current.token?.let { admits(it) }
        return world?.refresh(ledger, nowNs(), current.token)?.also(::revalidate)
    }

    @Synchronized fun invalidateWorldGeometry(reason: InvalidationReason, tableOnly: Boolean = false) {
        world?.invalidateGeometry(reason, tableOnly)
        worldSnapshot()
    }

    @Synchronized fun evidenceDiagnostics(): LedgerDiagnostics? = evidence?.diagnostics()
    @Synchronized fun goalDiagnostics(): GoalDiagnostic? { worldSnapshot(); return goals?.diagnostic() }
    @Synchronized fun goalPredecessor(): GoalDiagnostic? = goals?.predecessor()
    @Synchronized fun schedulerDiagnostics(): SchedulerDiagnostic? = scheduler?.diagnostic()
    @Synchronized fun taskDiagnostics(): TaskDiagnostic? {
        if (synthetic != null) worldSnapshot()
        return task?.diagnostic()
    }

    @Synchronized fun interventionDiagnostics(): InterventionDiagnostic? {
        if (intervention != null) worldSnapshot()
        return intervention?.diagnostic()
    }

    @Synchronized internal fun setInterventionPreferences(preferences: InterventionPreferences): Boolean {
        val active = current.token ?: return false
        if (!admits(active)) return false
        val rules = intervention ?: return false
        rules.setPreferences(preferences)
        if (!rules.allowsAnotherView()) scheduler?.bindTask(null, nowNs())
        pruneInterventionDispatch()
        return true
    }

    /** Only an installed synthetic source can submit observational intervention events. */
    @Synchronized internal fun evaluateInterventionEvents(events: List<InterventionEvent>): InterventionDiagnostic? {
        val rules = intervention ?: return null
        val live = liveIntervention() ?: return null
        val now = live.world.evaluatedElapsedNs
        val setup = requireNotNull(synthetic?.intervention)
        if (events.size > setup.policy.maxBatch) return evaluateIntervention(events, live.world)
        if (events.any { it.origin != InterventionOrigin.SYNTHETIC_OBSERVATION }) return null
        val movement = events.filter {
            rules.invalidatesInstruction(it, live, now)
        }.minWithOrNull(compareBy<InterventionEvent> { it.observedNs }.thenBy { it.subject.sequence }
            .thenBy { it.cause }.thenBy { it.producer })
        if (movement != null) {
            val engine = requireNotNull(task)
            val context = requireNotNull(live.task.task)
            if (engine.apply(context, TaskEvent.InvalidateInstructionForMovement, live.world, now)) {
                scheduler?.bindTask(null, now)
                invalidatedGuidance = movement
                return evaluateIntervention(events, live.world)
            }
        }
        return evaluateIntervention(events, live.world)
    }

    @Synchronized internal fun clarifyIntervention(): InterventionDiagnostic? {
        val live = liveIntervention() ?: return null
        val event = latestInterventionEvent ?: return null
        if (latestInterventionState != live.task.state) return null
        return evaluateIntervention(listOf(event), live.world, explicit = true)
    }

    @Synchronized internal fun authorizeIntervention(candidate: InterventionCandidate): AuthorizedIntervention? {
        val live = liveIntervention() ?: return null
        val rules = intervention ?: return null
        if (rules.pendingCandidate() !== candidate || interventionAuthorization != null) return null
        val now = live.world.evaluatedElapsedNs
        val gate = InterventionSafetyGate(synthetic?.intervention?.authorization)
        val authorized = gate.authorize(candidate, requireNotNull(live.task.task),
            requireNotNull(live.task.step).policies, now)
        val phase = if (authorized == null) InterventionDelivery.DENIED else InterventionDelivery.AUTHORIZED
        if (!rules.transition(candidate, phase, now)) return null
        interventionAuthorization = authorized
        return authorized
    }

    @Synchronized internal fun acceptIntervention(authorized: AuthorizedIntervention): InterventionDispatchTicket? {
        val live = liveIntervention() ?: return null
        if (interventionAuthorization !== authorized || interventionTicket != null ||
            intervention?.transition(authorized.candidate, InterventionDelivery.ACCEPTED, live.world.evaluatedElapsedNs)
                != true) return null
        return InterventionDispatchTicket(authorized).also { interventionTicket = it }
    }

    @Synchronized internal fun startIntervention(ticket: InterventionDispatchTicket): Boolean =
        advanceInterventionDispatch(ticket, InterventionDelivery.START_COMMITTED)

    @Synchronized internal fun acknowledgeIntervention(ticket: InterventionDispatchTicket,
        phase: InterventionDelivery, reportedNs: Long): Boolean =
        phase in interventionAcknowledgments && advanceInterventionDispatch(ticket, phase, reportedNs)

    private fun advanceInterventionDispatch(ticket: InterventionDispatchTicket, phase: InterventionDelivery,
        reportedNs: Long? = null): Boolean {
        val live = liveIntervention() ?: return false
        val now = live.world.evaluatedElapsedNs
        if (interventionTicket !== ticket || (reportedNs != null && reportedNs !in 0..now)) return false
        val accepted = intervention?.transition(ticket.authorized.candidate, phase, reportedNs ?: now) == true
        pruneInterventionDispatch()
        return accepted
    }

    @Synchronized fun verificationDiagnostics(): VerificationDiagnostic? {
        val d = verificationDiagnostic ?: return null
        val context = d.request?.context ?: d.audit?.context
        if (context == null || !admits(context.token) || task?.diagnostic()?.task != context) {
            verificationDiagnostic = null
            return null
        }
        return d
    }

    /** Only bounded deterministic metadata runs under this lock. No inference or output adapter. */
    @Synchronized internal fun evaluateVerification(request: VerificationRequest, cues: List<PhysicalCue>): Boolean {
        if (!admits(request.context.token) || task?.diagnostic()?.task != request.context ||
            task?.diagnostic()?.state != TaskState.VERIFICATION) return false
        val snapshot = worldSnapshot() ?: return false
        val diagnostic = verifier.evaluate(request, task?.diagnostic()?.verification, cues, snapshot, snapshot.evaluatedElapsedNs)
        verificationDiagnostic = diagnostic
        return taskEvent(request.context, TaskEvent.Verification(verifier.result(diagnostic)), diagnostic)
    }

    @Synchronized internal fun evaluateFinalAudit(request: FinalAuditRequest, cues: List<PhysicalCue>): Boolean {
        if (!admits(request.context.token) || task?.diagnostic()?.task != request.context ||
            task?.diagnostic()?.state != TaskState.FINAL_AUDIT) return false
        val snapshot = worldSnapshot() ?: return false
        val diagnostic = verifier.audit(request, task?.diagnostic()?.audit, cues, snapshot, snapshot.evaluatedElapsedNs)
        verificationDiagnostic = diagnostic
        return taskEvent(request.context, TaskEvent.Audit(verifier.auditResult(diagnostic)), diagnostic)
    }

    private fun revalidate(snapshot: WorldSnapshot) {
        // An experimental active task revalidates its exact action and certificate dependencies.
        // A new world revision alone does not revoke the goal needed to collect post-action evidence.
        val running = synthetic != null && goals?.diagnostic()?.status == GoalStatus.ACTIVATED
        if (!running) goals?.revalidate(snapshot)
        val active = task?.diagnostic()?.task
        val before = if (intervention == null) null else task?.diagnostic()
        if (running && active != null && active.token == current.token &&
            task?.apply(active, TaskEvent.Tick, snapshot, snapshot.evaluatedElapsedNs) == true) {
            scheduler?.bindTask(null, snapshot.evaluatedElapsedNs)
            before?.let { evaluateTaskIntervention(it, snapshot) }
        }
        reconcileIntervention(snapshot)
    }

    @Synchronized internal fun taskEvent(context: TaskContext, event: TaskEvent): Boolean =
        taskEvent(context, event, null)

    private fun taskEvent(context: TaskContext, event: TaskEvent, result: VerificationDiagnostic?): Boolean {
        if (event == TaskEvent.InvalidateInstructionForMovement) return false
        if (event == TaskEvent.RequestObservation && intervention?.allowsAnotherView() == false) return false
        if (synthetic == null || current.token != context.token || !admits(context.token) ||
            context.consent != cameraConsent(context.token) || goals?.diagnostic()?.ref != context.goal ||
            goals?.diagnostic()?.status != GoalStatus.ACTIVATED) return false
        val ledger = evidence ?: return false
        val now = nowNs()
        val snapshot = world?.refresh(ledger, now, current.token) ?: return false
        val engine = task ?: return false
        val before = if (intervention == null) null else engine.diagnostic()
        val changed = engine.apply(context, event, snapshot, now)
        if (changed) {
            scheduler?.bindTask(engine.diagnostic().acquisition, now)
            reconcileIntervention(snapshot)
            before?.let { evaluateTaskIntervention(it, snapshot, result) }
        }
        return changed
    }

    /** Metadata evaluation only. Production policy remains unresolved, so this cannot dispatch native work. */
    @Synchronized fun schedulePerception(frame: SchedulerFrame?, resources: SchedulerResources): SchedulerDiagnostic? {
        val active = current.token ?: return scheduler?.diagnostic()
        val now = nowNs()
        if (!admits(active)) { scheduler?.invalidate(); return scheduler?.diagnostic() }
        val snapshot = if(scheduler?.diagnostic()?.policy == null) world?.snapshot() else worldSnapshot()
        if(snapshot == null) return scheduler?.diagnostic()
        val at = maxOf(now,snapshot.evaluatedElapsedNs)
        scheduler?.bind(goals?.diagnostic(),active,cameraConsent(active),at)
        val request = task?.diagnostic()?.acquisition?.takeIf {
            intervention?.allowsAnotherView() != false || it.purpose == AcquisitionPurpose.PRECONDITIONS
        }
        if (synthetic != null && goals?.diagnostic()?.status == GoalStatus.ACTIVATED &&
            scheduler?.bindTask(request, at) != true) return scheduler?.diagnostic()
        return scheduler?.evaluate(snapshot,frame,resources,at)
    }
    @Synchronized fun submitGoal(text: String, category: TaskCategory = TaskCategory.BOUNDED_TABLETOP): GoalDiagnostic? {
        val active = current.token ?: return null
        if (!admits(active)) return goals?.diagnostic()
        return worldSnapshot()?.let {
            interruptVoice()
            repeated = null
            repeatedAnswer = null
            retireTask()
            goals?.receive(text,it,category)
        }
    }
    @Synchronized fun cancelGoal(ref: RevisionRef): GoalDiagnostic? {
        if (goals?.diagnostic()?.ref == ref) {
            interruptVoice()
            repeated = null
            repeatedAnswer = null
            retireTask()
        }
        return goals?.cancel(ref)
    }
    @Synchronized fun modifyGoal(ref: RevisionRef, text: String): GoalDiagnostic? {
        val active = current.token ?: return null
        if (!admits(active)) return goals?.diagnostic()
        return worldSnapshot()?.let {
            val previous = goals?.diagnostic()?.ref
            goals?.modify(ref,text,it).also { modified ->
                if (modified?.ref != previous) {
                    interruptVoice()
                    repeated = null
                    repeatedAnswer = null
                    retireTask()
                }
            }
        }
    }
    @Synchronized fun activateGoal(ref: RevisionRef): GoalDiagnostic? {
        val active = current.token ?: return null
        val authorized = admits(active)
        return worldSnapshot()?.let {
            val consent = cameraConsent(active)
            goals?.activate(ref,it,if (authorized && current.token == active) consent else null).also { result ->
                if (authorized && current.token == active)
                    task?.bind(result, active, consent, it.evaluatedElapsedNs)
            }
        }
    }
    @Synchronized fun validateGoal(ref: RevisionRef, expectedWorldRevision: Long,
        policies: Set<String>, bindings: Map<EntityRole,WorldObjectId>): GoalDiagnostic? {
        val active = current.token ?: return null
        val authorized = admits(active)
        val snapshot = worldSnapshot() ?: return null
        return goals?.validate(ref,expectedWorldRevision,snapshot,
            if (authorized) cameraConsent(active) else null,
            authorized && GoalSafetyPolicy.permits(TaskCategory.BOUNDED_TABLETOP),policies,bindings)
    }
    @Synchronized fun requestGoalScope(ref: RevisionRef, budget: BudgetPolicy?): GoalDiagnostic? {
        val active = current.token ?: return null
        return goals?.requestScope(ref, if(admits(active)) cameraConsent(active) else null,
            budget,nowNs())
    }
    @Synchronized fun evidenceForObservation(observationId: String): List<EvidenceRecord> =
        evidence?.observation(observationId).orEmpty()

    @Synchronized fun pause(reason: ControlMessage = ControlMessage.PAUSED): CaptureSnapshot {
        if (current.state in setOf(CaptureState.READY, CaptureState.CAPTURING)) {
            revokeVoice()
            verificationDiagnostic = null
            fenceIntervention(InterventionCancellation.PAUSE)
            generation = Math.addExact(generation, 1)
            current = CaptureSnapshot(CaptureState.PAUSED, token(), reason)
            goals?.pause(token())
            scheduler?.invalidate()
            task?.fence(TaskState.SUSPENDED, when (reason) {
                ControlMessage.PERMISSION_REQUIRED -> if (consent) TaskFailure.PERMISSION_LOST else TaskFailure.CONSENT_REVOKED
                ControlMessage.CAPTURE_EXPIRED -> TaskFailure.TIMEOUT
                else -> TaskFailure.CANCELLED
            }, nowNs())
        }
        return current
    }

    @Synchronized fun resume(): CaptureSnapshot {
        if (current.state == CaptureState.PAUSED && foreground) {
            revokeVoice()
            // Resume returns to readiness. Camera needs new explicit consent, never automatic capture.
            consent = false
            current = current.copy(state = CaptureState.READY, message = ControlMessage.SESSION_READY)
            goals?.resume(token())
        }
        return current
    }

    @Synchronized fun stop(): CaptureSnapshot {
        revokeVoice()
        verificationDiagnostic = null
        fenceIntervention(InterventionCancellation.STOP)
        intervention = null
        generation = Math.addExact(generation, 1)
        consent = false
        task?.fence(TaskState.TERMINATED, TaskFailure.CANCELLED, nowNs())
        goals?.delete()
        scheduler?.close()
        scheduler = null
        goals = null
        world?.delete()
        world = null
        evidence?.delete()
        evidence = null
        if (current.state != CaptureState.FAULT) current = CaptureSnapshot(message = ControlMessage.ENDED)
        return current
    }

    @Synchronized fun deleteSession(): CaptureSnapshot = stop().also { task = null }

    @Synchronized fun revokeCameraConsent(): CaptureSnapshot {
        consent = false
        return pause(ControlMessage.PERMISSION_REQUIRED)
    }

    @Synchronized fun fail(token: CaptureToken, cleanup: Boolean = false): CaptureSnapshot {
        if (cleanup) return cleanupFailed()
        if (current.token != token) return current
        revokeVoice()
        verificationDiagnostic = null
        fenceIntervention(InterventionCancellation.FAULT)
        generation = Math.addExact(generation, 1)
        consent = false
        current = CaptureSnapshot(
            CaptureState.PAUSED, token(), ControlMessage.CAMERA_UNAVAILABLE,
        )
        goals?.pause(token())
        scheduler?.invalidate()
        task?.fence(TaskState.SUSPENDED, TaskFailure.SENSOR_FAULT, nowNs())
        return current
    }

    @Synchronized fun cleanupFailed(): CaptureSnapshot {
        revokeVoice()
        verificationDiagnostic = null
        fenceIntervention(InterventionCancellation.FAULT)
        intervention = null
        generation = Math.addExact(generation, 1)
        consent = false
        task?.fence(TaskState.TERMINATED, TaskFailure.SENSOR_FAULT, nowNs())
        goals?.delete()
        scheduler?.close()
        scheduler = null
        goals = null
        world?.delete()
        world = null
        evidence?.delete()
        evidence = null
        current = CaptureSnapshot(CaptureState.FAULT, token(), ControlMessage.CLEANUP_FAILED)
        return current
    }

    /** Closed vocabulary only: generated text and physical instructions have no output route. */
    @Synchronized fun authorizedStatus(): ControlMessage = current.message

    fun rejectTask(category: TaskCategory): TaskRejection = when (category) {
        TaskCategory.BOUNDED_TABLETOP -> TaskRejection.IMPLEMENTATION_UNAVAILABLE
        else -> TaskRejection.PROHIBITED
    }

    private fun token() = CaptureToken(namespace, counter, generation)
    private fun cameraConsent(token: CaptureToken) = ConsentContext("local-camera-consent", token.generation)
    private fun retireTask() {
        verificationDiagnostic = null
        fenceIntervention(InterventionCancellation.CONTEXT)
        scheduler?.invalidate()
        if (task?.diagnostic()?.goal != null) task?.fence(TaskState.CANCELLED, TaskFailure.CANCELLED, nowNs())
    }

    private fun interventionContext(snapshot: WorldSnapshot): InterventionContext? {
        val goal = goals?.diagnostic()?.takeIf { it.status == GoalStatus.ACTIVATED }?.spec ?: return null
        val engine = task ?: return null
        val diagnosis = engine.diagnostic()
        val context = diagnosis.task ?: return null
        if (goal.token != current.token || context.token != goal.token || context.goal != goal.ref ||
            context.consent != cameraConsent(goal.token) || !permission || !consent || !foreground ||
            current.state != CaptureState.CAPTURING || snapshot.evaluatedElapsedNs >= deadline) return null
        return InterventionContext(diagnosis, goal.bindings.mapTo(mutableSetOf()) { it.objectId }, snapshot,
            engine.interventionDeadline(), diagnosis.state == TaskState.AWAITING_DELIVERY, invalidatedGuidance)
    }

    private fun liveIntervention(): InterventionContext? {
        if (intervention == null) return null
        val snapshot = worldSnapshot() ?: return null
        return interventionContext(snapshot)
    }

    private fun reconcileIntervention(snapshot: WorldSnapshot) {
        val rules = intervention ?: return
        val live = interventionContext(snapshot)
        if (live == null) fenceIntervention(InterventionCancellation.CONTEXT)
        else {
            rules.reconcile(live, snapshot.evaluatedElapsedNs)
            if (latestInterventionEvent?.context != live.task.task || latestInterventionState != live.task.state)
                latestInterventionEvent = null
            if (invalidatedGuidance?.context != live.task.task) invalidatedGuidance = null
            pruneInterventionDispatch()
        }
    }

    private fun evaluateIntervention(events: List<InterventionEvent>, snapshot: WorldSnapshot,
        explicit: Boolean = false): InterventionDiagnostic? {
        val rules = intervention ?: return null
        val live = interventionContext(snapshot) ?: return null
        return rules.evaluate(events, live, snapshot.evaluatedElapsedNs, explicit).also { decision ->
            if (decision.relevant && decision.evidenceEligible && decision.reason != InterventionReason.SUPERSEDED) {
                latestInterventionEvent = decision.event
                latestInterventionState = live.task.state
            }
            pruneInterventionDispatch()
        }
    }

    private fun evaluateTaskIntervention(before: TaskDiagnostic, snapshot: WorldSnapshot,
        result: VerificationDiagnostic? = null) {
        val live = interventionContext(snapshot) ?: return
        val rules = synthetic?.intervention?.policy ?: return
        val now = snapshot.evaluatedElapsedNs
        val after = live.task
        val context = after.task ?: return
        val step = after.step ?: return
        if (result?.outcome == VerificationOutcome.VERIFIED) return
        val invalidated = after.verifiedSteps < before.verifiedSteps && after.failure == TaskFailure.VERIFICATION_FAILED
        val failure = after.failure
        if (result == null && !invalidated && (failure !in interventionFailures ||
                failure == before.failure && after.acquisition === before.acquisition && after.state == before.state)) return
        val acquisition = after.acquisition?.requirements.orEmpty()
        val unresolved = when {
            result?.audit != null -> listOf(Requirement(step.postcondition.item.role, Need.FINAL_OVERVIEW,
                step.postcondition.item.id, diversity = Diversity(afterElapsedNs = result.audit.after.completedNs,
                    captureClockDomain = result.audit.after.clockDomain)))
            result?.request != null -> verificationInterventionRequirements(result, step)
            acquisition.isNotEmpty() -> acquisition
            invalidated -> listOf(Requirement(step.postcondition.item.role, Need.PHYSICAL_CONTAINMENT,
                step.postcondition.item.id))
            else -> after.requirements.filter { it.deficiency != Deficiency.SUFFICIENT }.map { it.requirement }
        }
        val origin = if (result == null) InterventionOrigin.TASK_ENGINE else InterventionOrigin.PHYSICAL_VERIFIER
        val expires = minOf(live.phaseDeadlineNs, InterventionPolicy.deadline(now, rules.candidateLifetimeNs),
            result?.request?.expiresNs ?: result?.audit?.expiresNs ?: Long.MAX_VALUE)
        val trigger = when {
            result != null || invalidated -> InterventionTrigger.VERIFICATION_FAILURE
            else -> InterventionTrigger.INSUFFICIENT_EVIDENCE
        }
        val cause = "${context.task.id.takeLast(48)}/${context.task.revision}/${context.step.ordinal}/" +
            "${context.attempt}/${after.acquisition?.sequence ?: 0}/${failure?.name}"
        val proven = result?.provenContradictions.orEmpty().filter { proof ->
            val cue = proof.cue
            val conflicts = result?.provenContradictions.orEmpty().filter { it.cue.placement == cue.placement }
            cue.kind != CueKind.WRONG_CONTAINER || conflicts.filter { it.cue.kind == cue.kind }
                .map { it.cue.alternativeDestination }.distinct().size == 1
        }
        val events = if (proven.isNotEmpty()) proven.distinctBy { it.cue.kind to it.cue.placement }.map { proof ->
            val cue = proof.cue
            val kind = if (cue.kind == CueKind.WRONG_CONTAINER) InterventionTrigger.WRONG_DESTINATION else trigger
            InterventionEvent(context, kind, cue.placement, cue.placement.item.id,
                cue.capture.observationId, cue.capture.captureNs, now,
                minOf(expires, proof.expiresNs),
                rules.clock, origin, "PhysicalVerifier", proof.evidence, emptyList(),
                InterventionEvidence.SUPPORTED_PHYSICAL, alternative = cue.alternativeDestination?.id,
                appliesToEarlierPlacement = result?.audit != null)
        } else {
            val missing = result?.unresolved?.mapTo(mutableSetOf()) { it.reason }.orEmpty()
            listOf(InterventionEvent(context, trigger, step.postcondition, step.postcondition.item.id,
                cause, result?.evaluatedNs ?: now, now, expires, rules.clock, origin, origin.name,
                after.requirements.flatMap { it.dependencies }.distinct(), unresolved,
                if (invalidated) InterventionEvidence.INVALIDATED_CERTIFICATE else InterventionEvidence.UNRESOLVED,
                missing = missing))
        }
        evaluateIntervention(events, snapshot)
    }

    private fun verificationInterventionRequirements(result: VerificationDiagnostic, step: TaskStep): List<Requirement> {
        val request = requireNotNull(result.request)
        val after = request.delivery.completed
        val diversity = Diversity(afterElapsedNs = after.completedNs, captureClockDomain = after.clockDomain,
            excludedObservations = request.excludedObservations)
        return result.unresolved.map { failure ->
            val entity = if (failure.kind == CueKind.DESTINATION_PHYSICAL_IDENTITY)
                step.postcondition.destination else step.postcondition.item
            val need = when (failure.kind) {
                CueKind.ITEM_PHYSICAL_IDENTITY, CueKind.DESTINATION_PHYSICAL_IDENTITY -> Need.IDENTITY
                CueKind.INFORMATIVE_VIEW -> Need.INFORMATIVE_VIEW
                CueKind.CURRENT_MAPPING -> Need.GEOMETRY
                CueKind.PHYSICAL_CONTINUITY, CueKind.SCENE_CORRESPONDENCE -> Need.PHYSICAL_CONTINUITY
                CueKind.QUALITY_ADEQUATE -> Need.CAPTURE_QUALITY
                else -> Need.PHYSICAL_CONTAINMENT
            }
            Requirement(entity.role, need, entity.id, diversity = diversity)
        }.distinct()
    }

    private fun fenceIntervention(reason: InterventionCancellation) {
        intervention?.fence(reason)
        latestInterventionEvent = null
        latestInterventionState = null
        invalidatedGuidance = null
        pruneInterventionDispatch()
    }

    private fun pruneInterventionDispatch() {
        val pending = intervention?.pendingCandidate()
        if (pending == null || interventionAuthorization?.candidate !== pending) {
            interventionAuthorization = null
            interventionTicket = null
        }
    }

    private companion object {
        val interventionAcknowledgments = setOf(InterventionDelivery.STARTED, InterventionDelivery.COMPLETED,
            InterventionDelivery.INTERRUPTED, InterventionDelivery.UNKNOWN, InterventionDelivery.CANCELLED_BEFORE_START)
        val interventionFailures = setOf(TaskFailure.MISSING_EVIDENCE, TaskFailure.EXPIRED_EVIDENCE,
            TaskFailure.AMBIGUOUS_IDENTITY, TaskFailure.POOR_QUALITY, TaskFailure.OCCLUDED, TaskFailure.TRACK_LOST,
            TaskFailure.CAMERA_MOVED, TaskFailure.SPATIAL_INVALID, TaskFailure.UNKNOWN_DELIVERY,
            TaskFailure.RETRY_EXHAUSTED, TaskFailure.RESOURCE_EXHAUSTED, TaskFailure.CONTRADICTION)
    }
}
