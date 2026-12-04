# ARC-001 second review package: canonical contracts

Date: 2026-12-04. Status: original second-package submission, now reviewed. Its design directions are APPROVED subject to refinements; field/operational freeze pending. ARC-001 ACTIVE, not complete. See subsequent disposition below and the third package. No downstream feature code, validators, experiments, media collection, final models/runtime or empirical thresholds implemented/selected.

## Review artifacts

- [Canonical contracts](contracts.md): four record proposals, typed predicate/value ontology, versioning, clock/ID representation, bounded clarification acquisition and TABLE requirements.
- [Concrete JSON Schema](schemas/contracts-0.1.0.schema.json) and [synthetic examples](schemas/contract-examples.json): strict structural proposals; policy/reference/semantic checks remain necessary.
- [Events, state ownership and module interfaces](lifecycle-and-events.md): all 20 canonical event payloads, producers/consumers, admission/order/duplicate rules and cancellation boundaries.
- [Evidence semantics](evidence-semantics.md): immutable admission snapshots versus current assessments, identity lifecycle, freshness and final-audit coherence/invalidation.
- [Planned contract checks](contract-test-plan.md): 16 check groups; NOT_IMPLEMENTED / NOT_RUN.
- [Exact fixture proposal](fixture-inventory-proposal.md): dimensions, labels, sorting inventory/mapping awaiting approval.
- [Source audit](../traceability/ARC-001-source-audit.md): FR-C01–C20 checked at external source, FR-C09 omission corrected.

## Original consequential proposals (directions subsequently approved; exact specifications still under review)

| Decision | Alternatives and recommendation | Reason / remaining blocker |
| --- | --- | --- |
| D03 record shape | Flat minimal source examples vs strict tagged values/contextual records; recommend the strict bundle | Explicit types/frames/nulls prevent prompt/map ambiguity; structured quality/freshness changes are explicit proposals, not inherited approval |
| D03/D05 evidence assessment | Mutate ledger status vs immutable admission snapshot plus current derived assessment; recommend latter | Preserves history while expiry/contradiction changes current usability; consumers must never use old CURRENT blindly |
| D06 clarification | Require a complete goal before inventory vs bounded preactivation local AcquisitionScope; recommend scope | Breaks circularity without authorizing action or cloud; budget/policy must be resolved before acquisition |
| D06/D10 IDs/clocks | Process-only or wall-clock IDs vs installation namespace plus monotonic counter and process clock domain; recommend latter | Explicit restart scope; minimal persistent counter and reset behavior need privacy approval; no cross-device monotonic comparison |
| D04 identity | Automatic ID merges vs new object after expiry plus evidence-linked reassociation; recommend new IDs/no automatic history merge | Prevents convenient identity revival; strong text hypothesis may link identity but cannot bypass ambiguities |
| D05/D08 final audit | Reinspect every placement from scratch vs fresh final coverage plus valid dependencies; recommend dependency-aware coherence | Reduces unnecessary recapture while keeping all mandatory support current; if continuity cannot be observed, UNKNOWN/reacquire; operational coverage remains open |
| D02/D03 TABLE | IMAGE-only vs explicit validated planar TABLE contracts; preserve TABLE as required | Source/owner require it; calibration/axes/plane support/movement tests still unspecified, no implicit metric depth |
| D03 removed predicate | Add REMOVED to visibility vs separate region-scoped evidence; propose separate predicate | Maintains NOT_VISIBLE distinction; completeness evidence and representation still require approval before runtime use |
| D03/D08 step budgets | Embed illustrative numeric timeout/retries vs reviewed policy references; recommend policy refs | No invented constants; missing/uncalibrated policy blocks activation |

The bundle's string nanoseconds, draft version namespace, strict field rejection, nullable unavailable values and definition/file organization are routine representation proposals made for review. Decisions affecting safety/identity/retention/activation/completion remain consequential even when encoded in JSON.

## Refinement disposition

Changed-view protocol remains mandatory conservative initial protocol. Simpler acquisition is a future controlled comparison, with burden and verification reliability measured under fixed negatives; no relaxation without evidence and owner approval. Clarification scope removes the validated-goal/capture circularity. Final audit expressly requires fresh final coverage while invalidating only supported dependency scope; unknown scope expands invalidation. Validated TABLE reasoning is restored under FR-C09. Safety/accessibility/independent/ethics/privacy review dispositions remain NOT_PERFORMED; assignment table remains honest.

## Remaining specifications and acceptance

Operational containment/view adequacy, tabletop calibration validation, identity gates, freshness policies, exact retry/time/resource budgets, exhaustive lifecycle transition/delivery protocol, source reliability calibration, encryption/key/deletion, cloud contract and formal evaluation/burden gates remain unresolved. They block relevant contract freeze and downstream tasks. No proposal is accepted solely because its schema parses. Owner-approved initial direction does not close D01/D02 operational details or D03–D16.

The FR audit is performed by the drafter, not independent validation. Source version is identified by fingerprint and matching FR locators; no source copy or complete reproduction is committed. All 22 engineering task IDs/dependency order remain intact. Foundation/structure checks will be recorded below; domain tests, device feasibility, TalkBack and BLV studies remain NOT_RUN.

## Validation record

Repository hygiene/local Markdown links/structured files/wrapper checks passed across 161 candidate files; eight existing foundation unit tests passed; generated tree current. Static inspection confirmed JSON parsing/local schema-reference resolution, all 20 canonical events, all 20 FR entries, and preservation of all 22 engineering task IDs/order. Full JSON Schema metaschema/example validation was NOT_RUN because jsonschema is unavailable in the bundled runtime; no dependency was installed. Planned CT domain tests remain NOT_RUN. Schema/example shape and semantic review are still pending and no schema-validation pass is claimed. No commit or push performed.

## Subsequent owner disposition and third-package update

Owner approved all listed design directions on 2026-12-04, including the initial fixture inventory subject to correction of the 40 mm tray label on a 25 mm wall. These are not unconditional field approvals, schema freeze or operational closure. Earlier pending-direction and unavailable-validator statements above are historical submission status. The [third review package](ARC-001-lifecycle-review.md) now contains corrected geometry/admission/lease/value/binding proposals and [actual full structural validation](schema-validation-report.md). Schema 0.2 is the current proposal; 0.1 and its example file are superseded review artifacts only. Persistent metadata privacy review and every unperformed safety/accessibility/independent review remain pending.
