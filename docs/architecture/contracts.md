# Canonical contract proposal

Status: [PROPOSED] second ARC-001 package, 2026-12-04. ARC-D03/D04/D05/D06/D08/D10 consequential choices below require field review. Owner has approved these design directions; operational specifications remain open. No schema freeze, runtime implementation, measurement or downstream release.

## Concrete specification and compatibility

[JSON Schema bundle](schemas/contracts-0.2.0.schema.json) uses Draft 2020-12 and local definitions for four canonical records, all 20 source events, transforms, clarification scopes and verification certificates. It is a review artifact, not a validator or generated production type. [Current examples](schemas/validation-cases-0.2.0.json) are synthetic contract illustrations, not observations from an experiment. JSON parsing alone cannot establish schema or semantic conformance; planned contract tests are in [contract-test-plan](contract-test-plan.md).

Version 0.2.0-draft is a proposal namespace, not source's illustrative 1.0.0 production approval. Every boundary rejects unsupported versions and unknown fields. No best-effort coercion, scalar/string inference or ignoring invalid fields. Future compatible changes need explicit version support and semantic review; changes to required fields/enums/predicate meaning demand a new contract version and replay migration review. Migrations cannot manufacture fresh evidence, transform validity or consent; default on restart/incompatible state is no active task and reacquisition. Retention/migration execution remains blocked by ARC-D10.

All fields are required unless explicitly nullable. Empty arrays mean no entries, never implied evidence; nullable means unavailable/not applicable, never true. Nonempty requirements and role bindings need semantic checks beyond JSON shape. Raw scores are finite numbers or null, with provider scale recorded in the pinned adapter/model manifest; not bounded as probabilities. NaN/Infinity forbidden. Typed attributes use finite registered keys, not unrestricted maps. New predicate/attribute variants require reviewed schema evolution.

Monotonic nanoseconds are decimal strings in JSON to avoid numeric precision loss; signed 64-bit range is checked semantically. Kotlin can use a unit-bearing Long wrapper. UTC is display/provenance only. IDs are opaque bounded ASCII identifiers, not object truth or authorization tokens. session_id is associated with a durable monotonically increasing session counter; exact allocation/key mechanism is proposed in lifecycle document. Context adds session_epoch, clock_domain_id, goal_revision and task_revision (with explicit goal/task IDs in draft 0.2); nested session_id must equal context.session_id. Goal/task ID-revision pairs may be null before the corresponding goal/task exists, and historical preactivation records remain null permanently. Raw media handles are process-local capabilities and never serialized to a backend/log/persisted ledger.

## Four records: fields and obligations

EvidenceRecord: schema version, immutable evidence ID, session/context, observation ID, capture/event time and UTC, source provenance, subject, typed predicate/value, nullable coordinate frame, quality, raw confidence, freshness-at-admission snapshot, epistemic state, supporting/contradicting links, expiry and privacy class. Compared with source example (pp. 8–10), structured quality/freshness and contextual revisions are proposed refinements, not silently identical field shapes. Admission snapshot never becomes current merely by reading it later. Unknown model identifiers are null only for human/non-model geometry providers; machine-inference evidence must identify actual model/version. Source score scale and reliability remain separate.

ObjectState: world-owned immutable revisioned snapshot with object ID, track state, candidate labels/scores, typed attributes, nullable latest IMAGE box/frame, visibility, evidence-linked relations, explicit identity status plus optional raw quality, last-seen time and evidence IDs. Unknown latest box/frame must be paired null. A lost object's old box is last-seen data only. Expired identity is not removed. ObjectState cannot be submitted by a perception adapter as authoritative state.

GoalSpec: description/family, entity role bindings, typed evidence/completion requirements, forbidden actions and policy version, plus ID/revision/context. Bindings are unique and session-local before activation; missing/duplicate entity roles block it. All completion requirements are mandatory. Unknown goal families/predicates, unsafe actions or consequential ambiguity fail activation. Natural-language description/candidate model output is not executable logic.

TaskStep: typed preconditions, hard evidence requirements, candidate text, expected observations, one typed postcondition, mandatory initial new-observation/diversity/changed-view policy, timeout/retry policy references, and failure-to-recovery mapping. Policy references resolve to reviewed finite concrete budgets before step activation; missing references fail closed. This deliberately does not adopt source illustrative timeout/retry numbers. Text is only a communication candidate; expected motion does not satisfy postcondition. A larger task graph composes steps; its legal graph and complete transition table remain ARC-D06/D08 follow-up and block TSK implementation.

## Typed predicate ontology proposal

| Predicate | Value variant | Frame / semantic constraint |
| --- | --- | --- |
| class, label_text | text | No coordinate frame needed; subject association mandatory; class vs text remain different predicates |
| bbox | box | IMAGE only, normalized xmin<xmax/ymin<ymax, observation-specific |
| visible | visibility | Observation/region coverage required; missing detector output cannot mean removed |
| relation | relation | Explicit subject/object, supported IMAGE/TABLE/etc frame and geometry policy; frame validation mandatory |
| contains | containment | Subject is container, object_id is item, holds boolean; physical prerequisites required even for true |
| attribute | attribute | Registered color/category; observational provenance required |
| removed | removal | PROPOSED separate region-scoped assertion, never a visibility enum; completeness contract remains open so no runtime admission until approved |

UNKNOWN evidence has a required null value and never carries guessed text or boolean. Candidates remain separate; null means no supported assertion, not a negative predicate. Contradicting evidence links are preserved; lack of link does not imply no contradiction. Inverse relation consistency, subject/object distinction, region coverage and event-causal acyclicity require semantic validation. A proposed `contains=false` must be positively supported, not inferred from missing detection.

## Clarification acquisition without circular activation

[PROPOSED] User explicitly starts an assistance session with valid camera permissions and consent. Orchestrator enters GoalResolution/Clarification without an active executable GoalSpec. GoalManager requests a finite AcquisitionScope, validated by deterministic safety/consent policy, restricted to task-relevant inventory/label predicates and approved local operations. Scheduler accepts this scope instead of active-goal evidence requirements; no unrestricted scene exploration, cloud call or physical action instruction is authorized. Clarification/coaching output still needs the communication gate. This is a task-bound acquisition context, not a second autonomous planner.

Scopes bind session epoch/clock, consent revision, purpose, subjects, predicates, expiry and budget policy. No placeholder budget means unlimited permission. Stop/pause/permission loss/revocation/scope expiry invalidate jobs/results. Evidence belongs to the session and remains provenance-bearing with null goal revision until activation. GoalManager validates inferred inventory and user-confirmed mapping, binds roles, creates GoalSpec revision, then emits GoalActivated. Preactivation evidence may be reused only after current sufficiency, source/identity checks and policy admission under the activated context; it is not rewritten or made fresh by binding. Consequential ambiguity stays in Clarification or leads to abstention.

## TABLE transforms and interfaces

FR-C09 includes IMAGE and validated TABLE relations. Frame references carry IDs/units/observation and optional transform. IMAGE uses normalized coordinates; TABLE calibration must explicitly define origin/axes on the support plane, handedness and unit scale. Unitless calibrated plane coordinates can support bounded ordinal relations; mm coordinates require a scale reference. Neither authorizes metric monocular distance or item height. CAMERA/DEVICE/USER remain unavailable for actionable relations without validated transforms; USER axes cannot be inferred from image orientation.

Transform proposal contains calibration evidence, matrix, time validity, scene epoch and policy. PLANAR_HOMOGRAPHY requires nine finite coefficients, nondegenerate fit, support-plane coverage and validation protocol; RIGID requires sixteen and separately approved calibration. Fit accuracy/tolerances/motion detection are unresolved empirical criteria. Camera or table/reference movement blocks applying old mappings to new observations, while retaining their historical validity-at-capture; observing old calibration labels is not enough without revalidation. Off-plane item points cannot be projected as if on the plane. A TABLE relation may be usable for contact/footprint points supported on that plane; it cannot alone establish containment. Unsupported TABLE calibration means UNKNOWN and a failed TABLE acceptance capability, not permission to delete FR-C09.

Boundary types are immutable snapshots/results; consumers cannot mutate producers' state. See [ownership/events](lifecycle-and-events.md) and [evidence semantics](evidence-semantics.md). EvidenceNormalizer owns ledger admission; WorldModel owns world derivation; GoalManager owns goal revisions; TaskEngine alone commits step/goal state after verifier result and current guards. SafetyGate alone grants communication; output checks authorization again at dispatch.

WorldPredicateAssessment is a concrete derived-view proposal in the bundle: world revision, evaluation time, typed value/current epistemic and freshness assessment, support/contradiction IDs, policy and action-usability decision. WorldDelta includes these assessments. `usable_for_action` is never trusted alone: consumers recheck current revision/context/policy and all mandatory requirements. This view can change on replay/time evaluation without changing immutable EvidenceRecord.

## Third-package refinements

[Lifecycle/concurrency specification](session-lifecycle.md), [admission/revisions](concurrency-and-admission.md), [frame leases](frame-lease-contract.md) and [dispatch](communication-dispatch.md) are the normative current proposals for the detailed boundaries. Source context revisions are provenance, not a blanket current-revision equality guard. Historical evidence is never rewritten when a goal is activated. New binding snapshots join stable session object IDs to goal roles after current validation; changed revisions alone do not force capture. See admission document for safe reuse without acquisition loops. All new field/behavior specifics remain reviewable proposals.

Schema 0.1 and its examples are retained as superseded review artifacts only; 0.2 corrects UNKNOWN-null and admission/lease/dispatch structures. Metaschema validation of a legacy shape is not endorsement of its old semantics or permission to use it for a runtime.
