# Exhaustive session lifecycle proposal

Status: [PROPOSED] ARC-D06/D08, 2026-12-04. Owner-approved architectural directions preserved; exact transition/admission/dispatch choices require review. No runtime implementation.

The [machine-readable transition specification](session-transitions.json) and table below define the full allowed relation. For every listed state and trigger, a row with a true guard is required; EVERY unlisted pair is rejected as INVALID_TRANSITION with no effects. False guards yield typed rejection/reacquisition to the owning handler, never an implicit transition. Unknown trigger/state is rejected. Triggers are logical control/owner results, not new canonical events. Valid perception events can update the appropriate ledger/world owner without a lifecycle transition; no generic result implies progress.

All state mutations are serialized by the orchestrator; TaskEngine retains sole authority for task commits. STOP/DELETE/fatal termination outrank results; hard resource/permission loss, PAUSE and relevant invalidation outrank normal dispatch/verification commits. Within a priority class, local ingress order is deterministic and recorded. If cancellation is committed before a result/dispatch, it wins; an earlier committed historical fact is not undone, but cannot authorize later output after cancellation. Finite event fairness and nonblocking control ingress are mandatory; queue capacity and response budgets remain unresolved policies, not invented values.

| State | Trigger | Next state | Guard | Effects |
| --- | --- | --- | --- | --- |
| Inactive | START | Activating | Explicit user start; new namespace/session allocated; no unresolved cleanup | Create fresh session; no capture until permissions/consent and budget resolve |
| Inactive | DELETE | Inactive | Explicit deletion request | Delete governed retained state under privacy contract; no capture |
| Activating | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Activating | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Activating | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Activating | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| Activating | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| GoalResolution | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| GoalResolution | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| GoalResolution | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| GoalResolution | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| GoalResolution | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| GoalResolution | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| GoalResolution | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| Clarification | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Clarification | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Clarification | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Clarification | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| Clarification | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| Clarification | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| Clarification | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| EvidenceAcquisition | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| EvidenceAcquisition | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| EvidenceAcquisition | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| EvidenceAcquisition | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| EvidenceAcquisition | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| EvidenceAcquisition | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| EvidenceAcquisition | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| CameraCoaching | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| CameraCoaching | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| CameraCoaching | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| CameraCoaching | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| CameraCoaching | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| CameraCoaching | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| CameraCoaching | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| DecisionReady | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| DecisionReady | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| DecisionReady | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| DecisionReady | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| DecisionReady | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| DecisionReady | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| DecisionReady | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| Guidance | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Guidance | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Guidance | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Guidance | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| Guidance | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| Guidance | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| Guidance | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| ReObservation | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| ReObservation | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| ReObservation | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| ReObservation | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| ReObservation | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| ReObservation | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| ReObservation | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| Verification | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Verification | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Verification | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Verification | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| Verification | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| Verification | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| Verification | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| StepComplete | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| StepComplete | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| StepComplete | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| StepComplete | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| StepComplete | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| StepComplete | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| StepComplete | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| Recovery | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Recovery | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Recovery | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Recovery | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| Recovery | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| Recovery | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| Recovery | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| Unknown | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Unknown | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Unknown | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Unknown | PAUSE | Suspended | Explicit pause | Hard cancellation boundary; retain only governed structured state; checkpoint intent not pending output |
| Unknown | MANDATORY_RESOURCE_LOST | Suspended | Required consent/permission/sensor unavailable; no valid local substitute | Cancel affected session activity and output; explicit resume required |
| Unknown | GOAL_EDIT | GoalResolution | Validated user edit request within task envelope | Increment goal revision, retire old task/capabilities; keep independent session evidence/work subject to revalidation |
| Unknown | TASK_CANCEL | Unknown | Explicit cancel-task request while preserving session | Cancel task generation and output; no automatic next action; keep only authorized bounded clarification scope |
| Abstain | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Abstain | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Abstain | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Suspended | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Suspended | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Suspended | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Completed | STOP | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Completed | DELETE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Completed | FATAL_FAILURE | Terminating | Matching current session; control precedence | Revoke hard session epoch and output/work capabilities; stop capture; begin cleanup; DELETE requests governed deletion |
| Activating | ACTIVATION_READY | GoalResolution | Permissions/consent, privacy-reviewed namespace and finite scope budget valid; no valid resume goal (pending intent resolves through clarification) | Open bounded clarification acquisition scope |
| Activating | RESUME_READY | EvidenceAcquisition | Suspension checkpoint has still-valid goal; current permissions/consent/policies valid | Rebind/revalidate current goal; reacquire only missing predicates; no queued speech replay |
| Activating | ACTIVATION_FAILED | Suspended | Recoverable permission/resource/setup failure | No capture/output work; explain through authorized accessible control feedback |
| Activating | REJECT_SCOPE | Abstain | Prohibited or unsupported task envelope | No task execution; cancel acquisition and offer gated abstention |
| GoalResolution | NEEDS_CLARIFICATION | Clarification | Ambiguous entities/mapping/intent | Request bounded relevant inventory or accessible question |
| GoalResolution | GOAL_VALIDATED | EvidenceAcquisition | GoalManager schema/policy/bindings valid; required policies available | Commit GoalActivated and binding snapshot; reuse qualifying preactivation evidence |
| GoalResolution | REJECT_SCOPE | Abstain | Prohibited scope or exhausted clarification budget | Cancel acquisition; gated explanation |
| Clarification | CLARIFICATION_UPDATED | GoalResolution | Validated user/evidence clarification event; remaining budget | Re-evaluate goal without rewriting records |
| Clarification | CAPTURE_INADEQUATE | CameraCoaching | Scoped acquisition allowed; coaching budget available | Set return checkpoint=Clarification; request gated coaching |
| Clarification | BUDGET_EXHAUSTED | Abstain | Finite clarification budget/deadline exhausted | No guessed goal activation |
| EvidenceAcquisition | CAPTURE_INADEQUATE | CameraCoaching | Usable scope/goal but inadequate view; budget available | Set return checkpoint=EvidenceAcquisition; gated coaching |
| EvidenceAcquisition | EVIDENCE_READY | DecisionReady | Current mandatory predicates and required policy/transform support sufficient | Prepare decision snapshot only; no direct output |
| EvidenceAcquisition | AMBIGUOUS_GOAL | Clarification | Identity/role/mapping ambiguity affects goal | Revoke dependent action capabilities; bounded clarification |
| EvidenceAcquisition | BUDGET_EXHAUSTED | Unknown | Missing mandatory evidence at deadline/attempt limit | No success; offer bounded alternatives/abstention |
| CameraCoaching | COACHING_OBSERVED | Clarification | Checkpoint=Clarification and new usable capture | Reassess clarification; no action guidance |
| CameraCoaching | COACHING_OBSERVED | EvidenceAcquisition | Checkpoint=EvidenceAcquisition and new usable capture | Reassess goal evidence |
| CameraCoaching | COACHING_FAILED | Recovery | Bounded failed coaching; recovery budget available | Classify capture failure; choose approved recovery |
| CameraCoaching | BUDGET_EXHAUSTED | Unknown | Capture/coaching budget exhausted | Stop repeated coaching; UNKNOWN |
| DecisionReady | DISPATCH_COMMITTED | Guidance | Atomic gate+dispatch arbiter accepts instruction ticket with current dependencies | Mark dispatch pending; no delivered/action/completion assertion |
| DecisionReady | DEPENDENCIES_INVALID | EvidenceAcquisition | Relevant predicate/binding/permission expired or changed | Revoke proposal and reacquire only affected requirements |
| DecisionReady | SAFETY_DENIED | Abstain | Gate prohibits candidate/action | No output bypass |
| DecisionReady | NEEDS_CLARIFICATION | Clarification | Gate/goal validation needs user choice | Revoke candidate; bounded question |
| Guidance | DELIVERY_COMPLETED | ReObservation | Matching uncancelled instruction ticket has COMPLETED acknowledgment | Set instruction-complete barrier; request new observations |
| Guidance | DELIVERY_UNCERTAIN | Unknown | Interrupted/failed/unknown delivery or missing ack at deadline | Treat possible user action as unknown; do not blindly repeat instruction |
| Guidance | DEPENDENCIES_INVALID | Recovery | Relevant evidence/identity/geometry invalidates during output | Interrupt ticket; assess partial delivery/action; reacquire before new guidance |
| ReObservation | POST_EVIDENCE_READY | Verification | Required new captures after instruction-complete barrier available | Dispatch the existing correlated VerificationRequest created at completed delivery; no second request and no task advance |
| ReObservation | CAPTURE_INADEQUATE | Recovery | Missing/poor post-action view; remaining recovery budget | Recover capture then reobserve, never speech-based success |
| ReObservation | BUDGET_EXHAUSTED | Unknown | No adequate post-action evidence within finite budget | No completion |
| Verification | VERIFIED | StepComplete | Verifier result current under dependency revalidation and TaskEngine commit guards | Commit step exactly once and record certificate dependency refs |
| Verification | CONTRADICTED | Recovery | Positive qualified contradiction; recovery permitted | Preserve conflict; class-specific recovery |
| Verification | NEEDS_MORE_EVIDENCE | ReObservation | Missing observable prerequisite; remaining acquisition budget | Request only missing evidence including changed view as needed |
| Verification | UNOBSERVABLE | Unknown | No observable completion/identity support | No completion; explain missing evidence if authorized |
| Verification | DEPENDENCIES_INVALID | ReObservation | Result currentness/continuity insufficient after relevant change | Keep historical evaluation; recompute/reobserve affected prerequisites |
| Verification | BUDGET_EXHAUSTED | Unknown | Verification budget/deadline reached | No inferred success |
| StepComplete | NEXT_STEP | EvidenceAcquisition | TaskEngine validates next step; finite budgets remain | Increment task revision; keep reusable independent facts |
| StepComplete | FINAL_AUDIT_NEEDED | ReObservation | No unverified steps; final fresh coverage missing | Set verification purpose=FINAL_AUDIT; acquire required coverage |
| StepComplete | FINAL_AUDIT_VALID | Completed | Final audit barrier/fresh coverage/dependencies sufficient and TaskEngine atomic goal commit | Stop continuous capture; revoke action tickets; dispose transient media; authorized completion feedback only |
| Recovery | RECOVER_REACQUIRE | EvidenceAcquisition | Validated active goal; pre-action recovery selected by approved failure map; budget reserved | Reacquire affected predicates |
| Recovery | RECOVER_REOBSERVE | ReObservation | Valid instruction-complete barrier; instruction may have been acted on; budget reserved | Inspect current consequence; never assume no action |
| Recovery | RECOVER_CLARIFY | Clarification | User decision/role ambiguity; scope and budget valid | Ask gated clarification |
| Recovery | RECOVERY_UNAVAILABLE | Unknown | No supported bounded recovery, user declines or budget exhausted | Stop recovery loop |
| Recovery | PROHIBITED | Abstain | Recovery would leave approved envelope | Fail closed |
| Unknown | USER_REACQUIRE | EvidenceAcquisition | Explicit request, valid current goal and finite remaining budget | Acquire affected evidence; do not reset budget |
| Unknown | USER_REOBSERVE | ReObservation | Explicit request and valid instruction-complete barrier with finite budget | Inspect unknown consequence without repeating instruction |
| Unknown | USER_CLARIFY | Clarification | Explicit user input; valid bounded clarification scope/budget | Validate correction/choice as event |
| Unknown | DECLINE | Abstain | User declines or no remaining recovery budget | Cancel task acquisition; gated abstention |
| Suspended | RESUME | Activating | Explicit user resume; no termination/cleanup fault | New acquisition/output capabilities in current hard epoch; inspect checkpoint, permissions and policies |
| Suspended | GOAL_EDIT | Suspended | Validated edit while suspended | Revise stored intent; no capture; activation validates on resume |
| Completed | END | Terminating | User ends or terminal acknowledgment/cleanup trigger | Dispose remaining session resources; no task revival |
| Abstain | END | Terminating | User ends or terminal acknowledgment/cleanup trigger | Dispose remaining session resources; no task revival |
| Terminating | CLEANUP_COMPLETE | Inactive | All owned handles/queues/jobs released or safely detached with zero raw readers; deletion obligations satisfied | Session cannot be resumed; new START allocates new ID |
| Terminating | CLEANUP_TIMEOUT | Terminating | Reviewed cleanup deadline reached; resources still owned/in flight | Latched cleanup fault; capture remains disabled; refuse new session; report accessible failure, no unsafe forced free |
| Inactive | STOP | Inactive | Idempotent duplicate; identity/context valid | No new work, budget reset or completion; DELETE may expand governed cleanup obligations |
| Inactive | PAUSE | Inactive | Idempotent duplicate; identity/context valid | No new work, budget reset or completion; DELETE may expand governed cleanup obligations |
| Inactive | TASK_CANCEL | Inactive | Idempotent duplicate; identity/context valid | No new work, budget reset or completion; DELETE may expand governed cleanup obligations |
| Terminating | STOP | Terminating | Idempotent duplicate; identity/context valid | No new work, budget reset or completion; DELETE may expand governed cleanup obligations |
| Terminating | DELETE | Terminating | Idempotent duplicate; identity/context valid | No new work, budget reset or completion; DELETE may expand governed cleanup obligations |
| Terminating | FATAL_FAILURE | Terminating | Idempotent duplicate; identity/context valid | No new work, budget reset or completion; DELETE may expand governed cleanup obligations |
| Suspended | PAUSE | Suspended | Idempotent duplicate; identity/context valid | No new work, budget reset or completion; DELETE may expand governed cleanup obligations |
| Activating | BUDGET_EXHAUSTED | Suspended | Applicable reviewed finite deadline/attempt budget exhausted; no reset by duplicate/edit/pause | Cancel affected work/output; preserve unknown user action after any possible delivery; no automatic retry or completion |
| GoalResolution | BUDGET_EXHAUSTED | Abstain | Applicable reviewed finite deadline/attempt budget exhausted; no reset by duplicate/edit/pause | Cancel affected work/output; preserve unknown user action after any possible delivery; no automatic retry or completion |
| DecisionReady | BUDGET_EXHAUSTED | Unknown | Applicable reviewed finite deadline/attempt budget exhausted; no reset by duplicate/edit/pause | Cancel affected work/output; preserve unknown user action after any possible delivery; no automatic retry or completion |
| Guidance | BUDGET_EXHAUSTED | Unknown | Applicable reviewed finite deadline/attempt budget exhausted; no reset by duplicate/edit/pause | Cancel affected work/output; preserve unknown user action after any possible delivery; no automatic retry or completion |
| StepComplete | BUDGET_EXHAUSTED | Unknown | Applicable reviewed finite deadline/attempt budget exhausted; no reset by duplicate/edit/pause | Cancel affected work/output; preserve unknown user action after any possible delivery; no automatic retry or completion |
| Recovery | BUDGET_EXHAUSTED | Unknown | Applicable reviewed finite deadline/attempt budget exhausted; no reset by duplicate/edit/pause | Cancel affected work/output; preserve unknown user action after any possible delivery; no automatic retry or completion |
| Unknown | BUDGET_EXHAUSTED | Abstain | Applicable reviewed finite deadline/attempt budget exhausted; no reset by duplicate/edit/pause | Cancel affected work/output; preserve unknown user action after any possible delivery; no automatic retry or completion |
| Suspended | BUDGET_EXHAUSTED | Abstain | Applicable reviewed finite deadline/attempt budget exhausted; no reset by duplicate/edit/pause | Cancel affected work/output; preserve unknown user action after any possible delivery; no automatic retry or completion |

## State invariants

Inactive has no active session/capture/output capability. Activating can acquire permission/consent but cannot process camera frames until scoped authorization and reviewed budgets exist. GoalResolution/Clarification may perform only bounded local inventory acquisition and gated questions/coaching; no executable goal/action is implied. EvidenceAcquisition/CameraCoaching/DecisionReady cannot skip mandatory predicates or delivery barriers. Guidance means dispatch pending/started, not delivered or action observed. ReObservation and Verification preserve the eight outcome distinctions from the architecture. StepComplete requires one current guarded TaskEngine commit. Completed requires coherent fresh final audit, not a final utterance.

Unknown is an honest task outcome with only explicit bounded user recovery choices; no infinite automatic retry. Abstain and Completed stop capture/jobs/transient media; a terminal-scoped capability can deliver only the gated final status/controls, never revive the task. STOP interrupts even terminal feedback. Suspended has no analysis or queued speech, preserves only governed structured checkpoints and requires explicit RESUME. Terminating has no admission/output/capture authority; cleanup failure latches a fault and blocks a new session rather than pretending buffers were erased. Cleanup/interruptible control feedback uses a separate minimal authorized status path with no consequential guidance. Privacy review must define retained state and crash cleanup before persistence; required reviewer assignments remain pending.

## Final-audit path and task state

After each placement: Verification -> StepComplete -> next step, or final-audit ReObservation. Final-audit verification uses the same Verification state but purpose=FINAL_AUDIT in the registered request. VERIFIED returns StepComplete; only FINAL_AUDIT_VALID can transition to Completed after a fresh TaskEngine guard check. A validated final certificate need not be recaptured merely because this bookkeeping transition occurs; it must remain currently supported. Dependencies changed between verification and commit cause reacquisition, not success.

No request can select its own lifecycle trigger without matching the registered operation, producer, session/task generation, purpose and current guard. Exhaustiveness here covers the control relation, not calibrated evidence classifiers. Full task-family step graphs, recovery costs, numeric timeout/retry policies, calibration and usability acceptance remain unresolved; all policies must resolve before runtime activation. See [admission](concurrency-and-admission.md), [dispatch](communication-dispatch.md), [frame leases](frame-lease-contract.md) and [planned lifecycle tests](lifecycle-concurrency-test-plan.md).

## Orthogonal task outcome states

Lifecycle is not the task outcome. TaskEngine tracks the typed eight-state OutcomeState: INSTRUCTION_DELIVERED only after completed delivery; USER_ACTION_UNKNOWN when action is not observed (including partial delivery); ACTION_OBSERVED from qualified new observations of action, not speech; OUTCOME_LIKELY is advisory and cannot commit; OUTCOME_VERIFIED requires current complete certificate; OUTCOME_CONTRADICTED requires positive supported contradiction; OUTCOME_UNKNOWN records unobservable/uncertain consequence; ADDITIONAL_EVIDENCE_REQUIRED records a bounded attempt to resolve missing prerequisites. Changes require the owning task handler and current evidence; no timer, ack or silence transitions directly to verified. TaskDecision carries outcome independently of its lifecycle decision; VerificationRequest explicitly identifies STEP_POSTCONDITION versus FINAL_AUDIT purpose.

Deadline/attempt exhaustion has an explicit handler in every nonterminal phase, including activation, dispatch-ready, guidance, step/final-audit bookkeeping and suspension. Unknown stops automatic perception scheduling except a separately authorized explicit recovery request; a finite session deadline can lead to abstention without implying failure or success of the physical action. Cleanup has its own finite deadline/fault path.
