# Event schemas, ownership and lifecycle boundaries

Status: [PROPOSED] ARC-D03/D06 contract review, not implemented. Canonical event names match external Architecture C p. 18; concrete payloads are new proposals in [schema bundle](schemas/contracts-0.2.0.schema.json). No event bus, broker or service decomposition is introduced.

## Envelope, causality and admission

Every event carries schema version, event ID/type, fixed permitted producer, Context, producer-local sequence, emitted monotonic time, causal event IDs and typed payload. Context binds session ID, session epoch, clock domain and nullable preactivation goal/task revisions. Capture time lives in observation, not emission. Payload repeated context must agree with envelope. No unrelated clock comparison. Cloud responses are validated local adapter results, never trusted producers of local events.

[PROPOSED] The [refined admission specification](concurrency-and-admission.md) supersedes blanket revision equality and arrival-sequence rejection. Hard session/cancel/consent/scope/deadline boundaries reject work. Goal/task/world revision changes require dependency revalidation; unrelated changes do not discard valid observations. Out-of-order nonduplicate results within bounded registered work can enter history and be assessed currently without regressing state. Missing causal references wait only within a bounded policy, never force unrelated work to stall. Serialized state commits recheck relevant dependencies and authorization.

Queues are bounded latest-frame for raw capture; control stop/revocation cannot wait behind perception backlog. Replaced frames are released, pending jobs cancelled, cancelled results discarded. Exact queue capacities, priorities and numeric budgets remain unselected. Unknown event/version/producer, duplicate conflict, foreign context, unresolved causal reference, expired/superseded result or missing budget/policy is rejected with a typed local failure; never admitted as stale success. Rejection diagnostics omit raw media/text and identifying environment. Telemetry schema/retention awaits privacy review.

## Producer / consumer / permitted effect

| Event | Sole producer | Consumers | Payload and permitted effect |
| --- | --- | --- | --- |
| FrameAvailable | SensorHub | QualityGate, scheduler | Ephemeral frame handle, capture reference/frame/scope; no evidence/state claim |
| FrameQuality | QualityGate | scheduler, normalizer, orchestrator | Quality and candidate coaching; no direct speech |
| PerceptionJob | PerceptionScheduler | platform/perception adapters | Operation, requirement/observation IDs, deadline, scope/consent/budget; no authority transfer |
| DetectionBatch | Detector | tracker, normalizer | Candidate boxes/classes with source/capture; no ObjectState writes |
| TextObservation | OCR | normalizer | Candidate text, box and proposed object association; sensitive session data |
| TrackUpdate | Tracker | normalizer | Candidate track association/state and ambiguity; not canonical object mutation |
| RelationObservation | SpatialTemporal | normalizer | Candidate relation/frame/geometry policy/support; transforms required |
| ChangeEvent | SpatialTemporal | world model, scheduler, task/verifier/intervention via orchestrator | Evidence-linked motion/occlusion/identity change; invalidates dependencies, not direct speech |
| EvidenceRecord | EvidenceNormalizer | world model, inspectable replay/store boundary | Validated immutable record and ledger revision; only ledger append owner |
| WorldDelta | WorldModel | scheduler, GoalManager, TaskEngine, verifier, intervention, gate | Revised derived object state/invalidation/evidence; only world writer |
| GoalActivated | GoalManager | orchestrator, scheduler, TaskEngine | Validated bound GoalSpec; activates goal revision |
| TaskDecision | TaskEngine | orchestrator, scheduler, gate | Guide/reacquire/recover/complete/etc with evidence revision/certificates; candidate text only |
| VerificationRequest | TaskEngine | verifier, scheduler | Step, actual instruction delivery cause/time, expected world revision |
| VerificationResult | Verifier | TaskEngine, intervention via orchestrator | Certificate/result/failure codes; no task commit itself |
| InterventionCandidate | InterventionPolicy | gate | Trigger evidence, candidate, cooldown/deduplication; no output bypass |
| SafetyDecision | SafetyGate | orchestrator, TaskEngine, audit boundary | Allow/deny/clarify/abstain with policy, consent/world revision |
| AuthorizedCommunication | SafetyGate | UI/audio/haptic output adapter | Candidate linked to allow decision, expiry/cancel generation; only output capability |
| SessionStateChanged | Orchestrator | all session adapters/owners | Lifecycle transition/reason/generation; invalidates scoped work |
| ResourcePressure | ResourceMonitor | orchestrator, scheduler, task/gate | Explicit resource/permission availability; degradation cannot waive evidence |
| CloudRequestExpired | CloudAdapter | orchestrator, scheduler, normalizer admission boundary | Correlated request/deadline/reason; prevents late admission |

ResourceMonitor is a logical adapter role, not a new service. GoalManager's production of GoalActivated and SafetyGate's SafetyDecision extend source ownership consistently. All adapters obtain immutable input snapshots, return candidates and honor cancellation. VLM candidate observations use a validated normalizer input interface with source=vlm and request context; no new canonical event is required or authoritative write permitted.

## Session IDs, clock domain and cancellation proposal

Session ID monotonicity is proposed as an opaque installation-scoped counter identifier allocated atomically from minimal non-sensitive metadata before session activation. Reset/reinstall creates a new installation namespace; the counter must not be presented as globally monotonic. Persisted counter metadata is not session evidence and needs privacy approval. Alternatives are a process-only counter (cannot provide restart ordering) or timestamp-based IDs (not monotonic under wall-clock changes). Recommend namespace plus counter with explicit scope; direction approved subject to persistent-metadata privacy review. Session epoch denotes hard session admission boundaries; goal/task edits use revisions and scoped token cancellation, not an automatic epoch reset. Clock domain is process/boot-specific; old monotonic values never become fresh after restart.

Explicit session start -> Activating -> permission/consent and bounded GoalResolution/Clarification -> validated GoalActivated -> EvidenceAcquisition. DecisionReady requires current mandatory predicates. Guidance output must be authorized; actual delivery acknowledgment is required before VerificationRequest. Then ReObservation -> Verification -> StepComplete/Recovery/Unknown/Abstain, or more evidence acquisition. Completed requires current final-audit guards. These describe intended guarded paths; the exhaustive transition and atomic delivery-ack proposals are now in [session lifecycle](session-lifecycle.md) and [communication dispatch](communication-dispatch.md); exact behavior remains subject to review, not implemented.

Pause -> Suspended cancels capture/jobs/queued output and increments generation; resume requires explicit permission/consent check and reacquisition, not replay of pending speech. Permission loss suspends acquisition/output depending on affected capability; mandatory evidence cannot be replaced with old facts. Immediate stop -> Terminating cancels all capabilities, jobs and speech; terminal cleanup -> Inactive. Completed/Abstain also stop continuous capture and dispose transient frames. No background active analysis in terminal/inactive states. Policy for retaining structured results awaits D10; no persistence is authorized now.

Output dispatch checks capability validity against live session/cancel generation, consent, expiry and current predicate support immediately before playing. Mid-output invalidation interrupts output. Late delivery acknowledgments after stop cannot launch verification or advance tasks. Output failure is typed, not interpreted as delivery/action/success. Delivery acknowledgment is a required platform-interface result, not an extra canonical event name in this proposal.

## Interface contracts

| Boundary | Input / return | Ownership and failure invariant |
| --- | --- | --- |
| SessionControl | start/pause/resume/stop/correction/deletion requests -> typed accepted/rejected control result | Orchestrator alone commits lifecycle; input is not policy bypass |
| FrameLease | capture scope + cancellation -> frame handle/capture time or typed unavailable | SensorHub alone releases physical resource; each consumer releases its unique lease once; see [lease contract](frame-lease-contract.md) |
| PerceptionAdapter | PerceptionJob + frame lease -> typed candidate batch or timeout/cancel/unavailable | No UI or authoritative writes; source/model/version compulsory for inference |
| Normalizer | candidate + active admission context -> EvidenceRecord or typed rejection | Schema/time/frame/provenance validation and append only; no world mutation |
| WorldModel | admitted ledger/control invalidations + time -> revisioned snapshot/delta | Only canonical object/relations writer; no speech |
| GoalManager | user goal + scoped inventory -> clarify/validated GoalSpec or rejection | No executable goal until validation; scoped preactivation acquisition only |
| Scheduler | goal or clarification scope + world/resources/consent -> bounded jobs | No missing-policy defaults, no unrestricted background jobs |
| TaskEngine | current task/goal/world + verification result -> decision/commit | Only deterministic commits, expected revision checked |
| Verifier | delivered instruction + step/current evidence -> certificate | No success from text/silence; no task/world write |
| CommunicationGate | candidate + current evidence/policy/consent -> deny or authorized capability | Only authorized output reaches adapters; state changes can revoke it |
| SessionStore | governed structured records -> encrypted load/delete result | Storage/key/deletion contract unresolved; no default raw archive |
| CloudAdapter | separately consented selected-frame request -> correlated advisory response | Client clock owns TTL, cancellation/revocation wins; full API contract deferred D11 |

No interface returns an unrestricted mutable map or hidden prompt state. Failure categories include INVALID_SCHEMA, UNSUPPORTED_VERSION, CONTEXT_MISMATCH, EXPIRED, SUPERSEDED, CANCELLED, PERMISSION_DENIED, POLICY_UNRESOLVED, RESOURCE_UNAVAILABLE, IDENTITY_AMBIGUOUS and GEOMETRY_UNSUPPORTED. Their canonical enum/serialization and exhaustive handling still require final D03 review.

## Current detailed proposals

[Concurrency/admission](concurrency-and-admission.md), [session transition specification](session-transitions.json), [frame leases](frame-lease-contract.md) and [dispatch/acknowledgment](communication-dispatch.md) govern detailed corrections. Schema 0.2 adds source goal/task IDs, producer instance identity, work tokens, dependency roles and local delivery/lease descriptors. Existing canonical event names and ownership stay unchanged. Historical geometry is preserved; 'invalidation' means scoped current applicability unless evidence explicitly contradicts historical interpretation.
