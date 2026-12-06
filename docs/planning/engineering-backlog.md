# Initial engineering backlog

Status: ARC-001 ACTIVE; third package accepted as working baseline with explicit partial dependency release for FE-001, CAM-001 and foundational SAF-001. PR #13 is integrated as an owner-approved development baseline; these tasks remain IN_PROGRESS, not fully accepted. The owner additionally released QLT-001 on `feature/qlt-001`; its initial bounded measurements/candidates are IN_PROGRESS with empirical calibration and acceptance pending. DET-001 is now released and IN_PROGRESS on `feature/det-001` for candidate adapter, feasibility and benchmarking; final stack selection and handset acceptance remain pending. OCR-001 is released and IN_PROGRESS for actual local ROI recognition/candidates; see [OCR-001](../ocr-001.md). TRK-001 is released and IN_PROGRESS for session association/lifecycle/ambiguity candidates and synthetic experiments; see [TRK-001](../trk-001.md). The separate FE-001 visual refinement is also authorized. Other intelligence tasks remain unreleased. See [DET-001](../det-001.md). IDs and dependency order below are preserved from Architecture C pp. 23–29. See [capture baseline](../development-increment.md) and [QLT-001 scope and validation](../qlt-001.md).

[WM-001](../wm-001.md) is owner-released and IN_PROGRESS from merged PR #21. Session world derivation is implemented; freshness calibration, contract freeze and device acceptance remain pending. GOAL-001 is now owner-released and IN_PROGRESS; SCH/TSK/VER/PRO/AUD and cloud reasoning remain unreleased.

## Priority proposal

[SCH-001](../sch-001.md) is owner-released and IN_PROGRESS from GOAL-001 PR #23 (`9370b8f`). Bounded scheduling, experimental ranking, finite budget accounting and synthetic comparisons are implemented; production dispatch and operational policy/device acceptance remain blocked. SCH-001 merged through PR #24 (`0b5d42c`). Earlier unreleased-SCH statements describe historical scope.

[TSK-001](../tsk-001.md) is owner-released and IN_PROGRESS. PACK-A and SORT-B exercise deterministic task control under isolated synthetic policies. VER/PRO/AUD/CLD/INT/EVAL remain outside this release. Production execution and acceptance remain pending.

[SPA-001](../spa-001.md) is IN_PROGRESS with same-capture IMAGE candidates and an independently exercised TABLE geometry foundation. Physical calibration and acceptance remain pending.

[EVI-001](../evi-001.md) is IN_PROGRESS with draft-compatible Kotlin normalization and a bounded session history. ARC-001 contract freeze, handset validation and EVI-001 acceptance remain pending.

The [handset perception feasibility increment](../handset-perception.md) connects the camera, quality, detector, OCR and tracker implementations. The existing task IDs, dependency releases and acceptance gates still apply.

The source calls this a P0/P1 backlog without assigning each row. Proposed P0 is the local accessible EWGTL, safety, evaluation foundations, and required acceptance evidence. Proposed P1 is optional cloud assistance; it may be removed before weakening the core loop. ETH-001 is a mandatory conditional gate before participant research, regardless of scheduling priority. Priority allocation is a proposal for ARC-001 review, not an architectural change or validated estimate.

| ID | Proposed priority | Deliverable | Dependency / entry condition | Acceptance evidence |
| --- | --- | --- | --- | --- |
| ARC-001 | P0 | Task bounds, canonical contracts, ADRs, hazard policy, traceability | Approved master architecture; explicit authorization to execute plan | Reviewed contract baseline; consequential decisions approved; deferred items have blocking gates |
| SAF-001 | P0 | Prohibited-task policy and communication authorization | ARC-001 | Defined prohibited-task suite passes 100%; fail-closed and bypass tests |
| FE-001 | P0 | TalkBack-first accessible session shell | ARC-001 | Core session/consent/correction/deletion flow executable nonvisually |
| CAM-001 | P0 | Session-owned CameraX stream | ARC-001 | Start/pause/resume/stop, permission loss, frame release, stale-frame-drop evidence |
| QLT-001 | P0 | Capture-quality evaluator and coaching candidates | CAM-001 | Fixed blur/exposure/occlusion/framing fixture metrics; thresholds/config recorded |
| DET-001 | P0 | Detector adapter and candidate benchmarks | CAM-001; agreed feasibility protocol | Per-class precision/recall, latency, memory/thermal table on candidate handset; no premature final selection |
| OCR-001 | P0 | On-demand ROI OCR | CAM-001 | Label accuracy across angle/blur/lighting; identity ambiguity fixtures |
| TRK-001 | P0 | Session tracking and identity lifecycle | DET-001 | ID switches, lost-track behavior, expiry, reassociation, occlusion/swap metrics |
| SPA-001 | P0 | Supported image/table relations | DET-001; geometry contract | Fixed relation benchmark; unsupported transforms/containment claims rejected |
| EVI-001 | P0 | Canonical evidence ledger | ARC-001 | Provenance, immutability, expiry, contradiction links, deletion-policy compatibility |
| WM-001 | P0 | Derived object registry/world state | EVI-001, TRK-001, SPA-001 | Staleness/contradiction/visibility fixtures and update latency |
| GOAL-001 | P0 | GoalSpec compiler/validator | ARC-001; early task/predicate design | Both demo goals compile to explicit evidence/completion predicates; invalid goals rejected |
| SCH-001 | P0 | Goal-conditioned perception scheduler | GOAL-001, WM-001 | Replay shows redundant-job suppression, budget/cancellation behavior, compute and task-outcome metrics |
| TSK-001 | P0 | Deterministic task FSM | WM-001, SAF-001 | Preconditions, transitions, timeouts, failure/recovery paths and retries pass |
| VER-001 | P0 | Postcondition verification and reacquisition; synthetic implementation, production blocked | TSK-001, SCH-001 | 15 synthetic fixtures x 20 repeats: zero known false or unsupported successes in full protocol; UNKNOWN, diversity and audit rules exercised; physical feasibility pending |
| PRO-001 | P0 | Bounded synthetic active-task intervention implemented; production blocked | VER-001 | 235 core tests; 19 synthetic scenarios × 60 repetitions: 840/840 matched opportunities, zero unnecessary candidates; desktop serialized ingress p95 1.8862 ms (120 samples). Independent VER-001 and PRO-001 reviews, final-head CI, handset and production policies pending; see [report](../pro-001.md) |
| CLD-001 | P1 | Optional selected-frame gateway/adapter | SAF-001; consent/privacy/API contracts | Payload/TTL/auth/timeout/late-response/privacy tests; offline core unaffected |
| AUD-001 | P0 | Press-to-speak Android on-device ASR/offline TTS default; opt-in Sherpa Zipformer2/Kokoro experimental; IN_PROGRESS, not accepted | FE-001 | Half-duplex control replies and manual interruption implemented; handset, TalkBack, en-IN/network behavior, native co-loading, genuine barge-in and full accessibility acceptance pending; see [report](../aud-001.md) |
| INT-001 | P0 | Complete accessible local EWGTL | Required local P0 runtime items; optional cloud only if approved | Both task families end to end with traceable outputs, disturbances and offline operation |
| EVAL-001 | P0 | Matched baselines, ablations, reproducible experiments | Early manifest/replay design after ARC-001; full experiments after INT-001 | Fixed repeatable manifests; matched-information and active-acquisition studies; distributions/uncertainty |
| ETH-001 | Conditional mandatory | Participant protocol and governance | SAF-001; applicable review before any participant work | Accessible consent, compensation, low-risk procedures, required ethics approval |
| DEMO-001 | P0 | Reproducible disturbance demonstration | EVAL-001; runtime and applicable governance gates | UNKNOWN/reacquisition, recovery, verified completion, offline degradation, randomized placement; no timeline scripts |

## Sequencing and parallel work

Preserve the source integration path: ARC → CAM/SAF/EVI → DET → TRK/SPA → WM → GOAL → SCH → TSK → VER → PRO → INT → EVAL → DEMO. GOAL-001 has ARC-001 as its formal dependency, so goal contracts are designed early; the path describes integrated delivery rather than a ban on early goal work. EVAL-001 similarly has early fixture/manifest/replay work and later full-system experimental runs. This scheduling interpretation is proposed for ARC-001 review and does not change module dependencies.

Accessibility/audio, OCR, evaluation tooling, and optional backend contract work may proceed independently once their interfaces and stage authorization are in place. Do not wait until the live UI is complete to establish replay or matched baselines. SAF-001's prohibited-task suite must be frozen before any VLM is connected. Verification precedes proactivity; world-state semantics precede guidance.

## Feasibility and measurement work within the backlog

Before a final stack decision, measure CameraX backpressure/throughput; quality and sufficiency classification; detector latency/recall; tracker switches under motion/occlusion; OCR; relation accuracy; scheduler reduction; world-update latency; optional cloud round-trip distribution; memory, energy, thermal throttling, and 30-minute stability. Define the selected-phone protocol and acceptance thresholds before claiming results. Model source, weights, datasets, dependencies, SDK terms, and provider data practices each need separate provenance/license entries.

Use approximately 30–100 consent-safe tabletop episodes for initial feasibility, subject to an approved collection protocol. DET-001 candidate feasibility/benchmarking is authorized; new photographic or participant collection still requires an agreed protocol. No foundation-model training. Fine-tuning requires fixed-evaluation evidence and separate authorization.

## Backlog reporting

Each item needs an owner or explicitly unassigned role, linked contracts/FR-C IDs/ADRs, scenario fixtures, acceptance evidence, assumptions, risk, and dependency status. No dates, staffing, story-point estimates, or completed checks are invented here. No whole-source P0/P1 assignment is claimed. Optional scope is cut before safety, accessibility, tracking, freshness, or verification.

GOAL-001 owner release (2026-12-05): [bounded compiler and validator](../goal-001.md), from PR #22. Implemented PACK-A/SORT-B requirements and session goal ownership; synthetic validation only. Production activation, policies, identity/freshness and device acceptance remain pending. All 22 IDs are preserved.
