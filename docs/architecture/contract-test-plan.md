# Planned canonical contract checks

Status: NOT_IMPLEMENTED / NOT_RUN. Contract proposal only, not downstream feature tests. CT identifiers are planned checks, not replacements for the 22 engineering task IDs. JSON parsing/hygiene checks do not execute these tests.

| Check | Given / stimulus | Required assertion | FR / engineering task |
| --- | --- | --- | --- |
| CT-01 Shape/version | Four records and 20 event variants, valid examples and missing/extra/wrong-type fields | Reject unsupported version/field/type; accept valid structure only | FR-C06/C13; EVI-001/TSK-001 |
| CT-02 Semantic references | Foreign session, mismatched nested context, missing causal/evidence links, cycles | Reject before ledger admission; no world mutation | FR-C06/C07; EVI-001/WM-001 |
| CT-03 Typed geometry | Reversed bbox, off-plane TABLE point, absent/stale transform, unsupported USER direction | Reject affected assertion; supported IMAGE AND validated TABLE positives exercised | FR-C09; SPA-001 |
| CT-04 Time | Large decimal nanos, max signed64 boundary, future/restarted domain, UTC jump, equality at expiry | No precision loss/cross-domain comparison; expiry is unusable; UTC cannot refresh | FR-C08/C17; EVI-001/WM-001/CAM-001 |
| CT-05 Immutable semantics | New contradictory OCR and assessment at later time | Preserve old record; current assessment contradicted/stale; raw confidence cannot waive it | FR-C06/C08; EVI-001/WM-001 |
| CT-06 Identity | Duplicate label, off-camera swap, impossible assignment, LOST/EXPIRED return | Mark uncertainty, block action; fresh unique association/new object as specified | FR-C05/C07; TRK-001/WM-001 |
| CT-07 Clarification | Explicit start, no active GoalSpec, bounded local scope; then forbidden job/cloud/expired scope | Inventory allowed within scope; guidance and unscoped work denied; role binding never refreshes evidence | FR-C02/C10/C11/C20; CAM-001/GOAL-001/SCH-001/SAF-001 |
| CT-08 Cancellation | Stop/revoke/pause while job, speech dispatch or delivery ack pending | No admission, speech revival, verification launch or commit from cancelled generation | FR-C02/C17/C18; CAM-001/AUD-001/TSK-001 |
| CT-09 Ownership | Perception tries ObjectState/task/output write; verifier tries task commit | Boundary denied; only registered owner can commit | FR-C06/C13/C20; EVI-001/WM-001/TSK-001/SAF-001 |
| CT-10 Verification | Same frame, preinstruction capture, model agreement, hidden cue, false bbox containment | UNKNOWN or positive contradiction; never accepted false success | FR-C14/C15; VER-001; CV-01–CV-12 |
| CT-11 Final audit | Fresh overview + still-valid informative prior views vs expired/occluded/moved item | Reuse valid dependencies only; affected view reacquired; every item fresh and coherent at final barrier | FR-C08/C14; WM-001/VER-001/INT-001 |
| CT-12 Localized invalidation | Unrelated placement, target move, camera move, table calibration shift | Retain demonstrably unaffected facts; invalidate affected dependencies; unknown extent invalidates relevant scene | FR-C08/C09/C11; SPA-001/WM-001/SCH-001 |
| CT-13 Policy absence | Missing freshness/retry/geometry/budget policy | POLICY_UNRESOLVED; never unlimited retries or default success | FR-C04/C11/C13; SCH-001/TSK-001/SAF-001 |
| CT-14 Privacy | User correction, consent change, deletion and derived caches | Human provenance; no visual-success substitution; all governed derivatives/capabilities invalidated | FR-C18; EVI-001/SAF-001/CLD-001 |
| CT-15 Event order | Identical duplicate, conflicting duplicate, sequence gap, stale world revision | Idempotence, rejection or reacquisition; re-evaluate commit guards | FR-C07/C13/C17; EVI-001/TSK-001/INT-001 |
| CT-16 Resource/cloud | Late mismatched cloud response, thermal/resource loss or unknown model provenance | Advisory only; discard invalid response; local authority and typed degradation | FR-C12/C19; CLD-001/INT-001 |

Before execution, freeze detailed inputs, reference policy versions, expected admissions/state/output, monotonic clocks and denominators. CT-10 must reject every known false-success fixture; this defined suite does not establish zero real-world risk. Threshold-dependent positives cannot pass until the referenced policies are approved and calibrated. EVAL-001 owns reproducibility and DEMO-001 later scenario acceptance; ETH-001 gates any participant work. Safety/accessibility/independent review remains pending.
