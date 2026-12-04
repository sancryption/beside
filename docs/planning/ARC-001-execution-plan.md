# ARC-001 execution plan

Status: **ACTIVE — third lifecycle/concurrency package drafted; first and second package directions approved (2026-12-04)**. The owner authorized actual ARC-001 specification and documentation work. Architecture C remains finalized. Downstream feature implementation remains unauthorized. See [first review package](../architecture/ARC-001-first-review.md).

## Objective and boundaries

Produce a reviewable contract baseline for the two bounded tabletop task families, traceable to Architecture C and AGENTS.md. Resolve specification gaps explicitly, preserve EWGTL and ADR-C01–C12, and identify parameters that require later empirical calibration. Freeze only what is supported and approved; never convert an unmeasured threshold into an achieved capability.

ARC-001 is documentation, contract/schema specification, policy design, and acceptance/fixture planning. It does not include feature code, ML installation, model/runtime/provider selection, participant recruitment, raw-media collection, cloud integration, or remote repository creation. Runnable contract validators/tests and prototype benchmarks belong to later authorized engineering work unless the owner explicitly expands this scope.

## Entry conditions and roles

- Governing architecture original retained externally and excluded from Git; AGENTS.md approved and foundation changes reported. Repository publication is separately authorized without starting ARC-001.
- Explicit authorization to begin ARC-001; this plan alone does not supply it.
- Owner acts as consequential-decision approver. Assign an engineering drafter/reviewer and accessibility/safety review roles before accepting affected documents. No external reviewer engagement or message is authorized by naming a role.
- Identify candidate tabletop props/tasks and candidate handset availability. A final handset/model choice is not an entry requirement for schema work; unavailable hardware blocks only device-specific feasibility commitments.
- Prior report cited by the PDF is unavailable. Use the standalone source; record inaccessible historical citations rather than fabricating traceability.

## Ordered work packages and proposed outputs

These paths describe future ARC-001 content. Existing directories, templates and inventory stubs do not constitute completed ARC-001 outputs. Schemas may be documented first; serialization format/tooling is a routine implementation choice once contract requirements are agreed.

| Package | Work and dependency | Proposed output | Review/acceptance |
| --- | --- | --- | --- |
| A. Source and requirement inventory | Read master/AGENTS, extract all FR-C01–C20, targets, ADRs and unresolved claims | `docs/traceability/requirements.md`; claim/open-issue register | Each requirement has source page, interpretation, owner module, future verification method; no unsupported claims |
| B. Task bounds and hazards | A; define packing and sorting task cards, props, allowed instructions and observable outcomes | `docs/architecture/task-specifications.md`; `docs/safety/task-bounds.md` | Owner approves consequential task/geometry/postcondition decisions; accessibility/safety review recorded |
| C. Canonical evidence and predicates | B; define records, typed values, epistemic states and derivation | `docs/architecture/contracts.md`; future `core/contracts/` schema artifacts | Field/types/units/requiredness/versioning and positive/negative examples complete; no confidence conflation |
| D. Lifecycle and event ownership | C; deterministic transition table and async-result validity | `docs/architecture/lifecycle-and-events.md` | Every state/event has owner, guard, legal effects, cancel/late-event rule, failure behavior; pause/stop cannot leak guidance |
| E. Intelligence policies | B–D; tracking/geometry/freshness/sufficiency/scheduler/verifier/recovery/proactivity contracts | `docs/architecture/intelligence-policies.md` | Invariants fixed; empirical parameters explicitly provisional with calibration experiments; no arbitrary values claimed authoritative |
| F. Privacy/accessibility/API contracts | B–D; local storage/deletion, consent, voice/touch flow, optional cloud | `docs/safety/privacy-and-consent.md`; `docs/safety/accessibility.md`; `docs/architecture/semantic-api.md` | Sensitive flows and permission loss covered; cloud gap cannot block unrelated local contracts; no provider chosen |
| G. Acceptance/replay/research protocol | B–F; scenario definitions, ground truth, budgets, metrics and test plans | `docs/traceability/acceptance-matrix.md`; `docs/architecture/evaluation-protocol.md` | Every requirement maps to fixtures/checks; thresholds or blocking deferrals explicit; baselines/ablations reproducible by design |
| H. ADR baseline and closure review | A–G; document C01–C12 as already approved master decisions, record new proposals separately | `docs/adr/ADR-C01-*.md` through `ADR-C12-*.md`; `docs/architecture/ARC-001-review.md` | No invented historical rationale/measurement; owner disposition for consequential proposals; downstream release gates documented |

F and G can be drafted once their inputs exist; H can be drafted alongside earlier packages but cannot be closed before review. This is dependency sequencing, not a duration estimate. No additional agents or team members are assumed.

## Decision and unresolved-specification register

All entries start **open**. “Owner” below means approval of the consequential contract or acceptance choice; engineers may independently draft options and routine details. Never treat absence of a response as approval.

| ID | Gap / required decision | Required evidence or proposal | Blocking point / disposition authority |
| --- | --- | --- | --- |
| ARC-D01 | Exact task cards, props, task risk, target/container identity and completion predicates | Observable success/failure/UNKNOWN examples for both tasks; boundary hazards | B and downstream verifier contract; owner plus safety/accessibility review |
| ARC-D02 | Containment, removal and relation observability without metric depth | Geometry/coverage assumptions; counterexamples for overlap, hidden contents and off-camera swaps; transform validity rules | SPA/WM/VER acceptance; owner approval; feasibility must validate assumptions |
| ARC-D03 | Full canonical schemas and predicate ontology | Types, enums, nullability, coordinate units, evidence links, user evidence, contradiction/derived-state semantics; representation of REMOVED | EVI/WM/GOAL implementation; owner approval of canonical contract |
| ARC-D04 | Identity lifecycle and reassociation | Track cost terms, hard gates, expiry/split/reassociation semantics; label ambiguity; annotation protocol | TRK/WM correctness; contract approved by owner; numeric values deferred to fixed benchmarks |
| ARC-D05 | Freshness and sufficiency | Time units, policy classes, immediate invalidation, source reliability, mandatory-predicate rules, contradiction severity | Action authorization; owner approves semantics; lambda/threshold values stay provisional pending calibration |
| ARC-D06 | Session identifiers, clocks, lifecycle and cancellation | Define monotonic ID intent, restart/boot handling, pause/suspend/resume, permission loss, outstanding job and speech cancellation; event ordering/deduplication | CAM/EVI/TSK/AUD contracts; owner approves externally consequential semantics |
| ARC-D07 | Scheduler and resource budgets | Utility component scales, cost normalization/zero handling, fairness, budgets, fallback and cancellation; benchmark plan | SCH acceptance; owner approval for evidence/latency/privacy tradeoffs; tune later |
| ARC-D08 | Verification, retries, recovery and diversity | Per-step evidence diversity, new-observation definition, correlated-source handling, timeout/retry ownership, unobservable/contradicted outcomes | TSK/VER/PRO; owner approves completion semantics; diversity efficacy remains experimental |
| ARC-D09 | Proactive policy | Event eligibility, urgency/quality/relevance inputs, cooldown/deduplication, preferences, interruption limits; candidate formula alternatives | PRO implementation/acceptance; owner approves policy tradeoffs; calibration later |
| ARC-D10 | Structured storage and deletion | Retention lifetime, encrypted SQLite approach candidates, key lifecycle, crash cleanup, deletion of ledger/derivations/telemetry, research consent separation | Any sensitive persistence/collection; owner approval before adoption; no encryption library selected now |
| ARC-D11 | Optional cloud API and privacy | Actual image transport, client/server clocks and TTL enforcement, request-state correlation, auth, payload limits, revocation, provider retention criteria | CLD only; owner approves consequential contract; may defer cloud entirely without blocking local core |
| ARC-D12 | Accessibility and speech boundaries | Nonvisual task flow, focus/announcements, speech interruption, accessible touch fallback, language coverage and ASR network disclosure plan | FE/AUD acceptance; review roles needed; no unmeasured multilingual/offline promise |
| ARC-D13 | Target device and feasibility protocol | Candidate availability, Android compatibility, thermal/energy/memory bounds, workload and latency measurement definitions | Later benchmarks and stack freeze; final handset/runtime/models require evidence and owner approval, not ARC-001 selection |
| ARC-D14 | Evaluation criteria and matched comparisons | Budget units, exact frame matching, B3 differences, baseline prompts/model control, denominators, exclusions, sample size/CI plan, data splits, accuracy thresholds | EVAL and research claims; owner approves acceptance changes; no invented achieved values |
| ARC-D15 | Backlog priorities and delivery interpretation | Review P0/P1 proposal; early goals/replay/contracts versus later integrated evaluation; clarify accountable roles | Scheduling baseline; owner review of scope/priority; preserve original dependencies |
| ARC-D16 | Historical sources and external claims | Obtain prior report if available; otherwise mark internal citation tokens inaccessible; independently verify references/licenses before adoption | Historical attribution/novelty claims only; not a blocker to standalone contract drafting |

## Required contract details

For each canonical type/event, document producer, permitted consumer, authoritative writer, schema/version, field meanings/units, validity/freshness rules, clock domain, ownership/lifetime, cancellation semantics, privacy classification, and invalid-input behavior. Cover all p. 18 canonical events and the four first-class records. Include schema evolution and evidence migration/deletion behavior; don't select a distributed event broker.

For each task step specify preconditions, hard evidence requirements, candidate communication, expected observation, postcondition, allowed verification sources/diversity, timeout, retry budget, failure classes, recovery transition and terminal UNKNOWN/ABSTAIN behavior. Distinguish instruction delivery, unknown action, observed action, likely outcome, verified outcome, contradicted outcome, unknown outcome, and additional evidence required.

For each empirical parameter specify what it controls, allowed conceptual domain, initial-value provenance if any, calibration dataset/protocol, held-out check, sensitivity/error metrics, and the decision it blocks. It is acceptable to defer a numeric value with a named experiment and release gate; it is not acceptable to pretend an unspecified threshold is frozen.

## Acceptance and fixture planning

Plan fixtures now; create runnable harnesses and collect media only in separately authorized work. Each fixture specification needs an ID, task/goal, starting evidence/world/task state, ordered observations/events, capture quality and clock context, expected admitted/rejected evidence, expected world changes, permitted communication, postcondition result, and traceability links.

Minimum coverage includes normal completion; blur/exposure/occlusion; similar targets and contradictory OCR; target and camera movement; NOT_VISIBLE versus REMOVED; track expiry and off-camera swaps; wrong object/container; 2-D overlap without observable containment; repeated same-frame “verification”; user silence; late/superseded cloud results; network loss; permissions revoked; pause/resume/stop races; thermal degradation; retry exhaustion; prohibited tasks; consent withdrawal/deletion; accessible correction and interruption.

Prepare the acceptance matrix using AGENTS.md's existing targets: p95 quality ≤250 ms, detector/tracker ≤400 ms, requested OCR ≤1.5 s, normalized-evidence-to-world update ≤100 ms, intervention decision ≤300 ms with percentile still to define, and 30-minute stability. Record sampling targets separately from measured latency. Keep zero known false-success fixture acceptance, all stale fixtures rejected, all prohibited-task suite tests passing, traceable actionable assertions, no stale queue, interruptible speech, no default raw retention, selected-frame transfer, and TalkBack nonvisual core flow. These remain future gates, not checks passed by documents.

Define device/workload/timing boundaries, distributions/counts, false-success and abstention denominators, annotation/ground-truth review, recovery budgets, scheduler quality-versus-compute comparison, unnecessary/missed interventions, and privacy inspection procedures. Where source accuracy thresholds are absent, prepare an owner-reviewed acceptance proposal before evaluating; do not choose thresholds after observing held-out results.

## Exit checklist and handoff

ARC-001 may be reported complete only when:

- All 20 functional requirements, binding ADRs and existing targets are traceable to contracts, module owners and future checks.
- Both task families have approved scope, explicit observable postconditions, failure/recovery paths, UNKNOWN/abstention conditions and evidence-diversity rules.
- Canonical records/events, ownership, lifecycle/time/cancellation, contradiction/freshness/identity rules and safety communication boundaries are reviewable and internally consistent.
- Privacy/accessibility requirements have named reviewers and recorded review disposition; unreviewed critical items remain blockers.
- Every decision register entry is approved/resolved, or explicitly deferred with an owner, rationale, experiment and downstream blocking gate. No deferral leaves a mandatory contract ambiguous for the next authorized implementation item.
- The optional cloud path is either fully specified for later implementation or explicitly deferred without weakening the local core.
- Calibration-dependent values and final stack selection remain honestly provisional, with approved experiment plans; no performance/efficacy claims are made.
- ADR-C01–C12 accurately document the already-finalized architecture. New consequential choices have explicit owner approval, distinct from inherited decisions.
- A review report lists artifacts, approvals, routine decisions, unresolved risks, exact acceptance coverage, blockers, and the next proposed authorized work package. No feature implementation is implied by ARC-001 completion.

If a mandatory task/contract/safety decision cannot be resolved, deliver a partial review package and name the blocker; do not call ARC-001 complete. Optional-cloud deferral, unavailable historical source, or later calibration experiments need not block unrelated document work, but their effects must be explicit. Foundation setup has no technical blocker; ARC-001 documentation execution is authorized; consequential decisions await owner review.


## Repository setup clarification

The owner subsequently authorized full scaffold creation, repository hygiene tests and private GitHub publication. That earlier authorization did not execute this plan; the owner has now separately authorized ARC-001 documentation. Directory documentation, the ADR template and a NOT_STARTED requirement index are scaffolding only; task contracts, decisions, policies and acceptance definitions above remain open.

## Current review state

Owner approved D01/D02 Alternative B direction with refinements; operational specifications remain open. See [second review package](../architecture/ARC-001-contract-review.md). D03/D04/D05/D06/D08 proposals await review; safety/accessibility/independent reviews remain pending. Source FR audit now performed read-only against identified external 31-page version. No downstream implementation authorization.

## Latest owner disposition

Second-package design directions and experimental inventory direction approved, not field-level freeze or operational closure. See [third review package](../architecture/ARC-001-lifecycle-review.md) for exhaustive transitions, concurrency/dispatch/lease contracts, refinements and actual isolated JSON Schema validation. All unperformed safety/accessibility/privacy/independent reviews remain pending; downstream features unauthorized.
