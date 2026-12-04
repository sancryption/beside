# ARC-001 safety and accessibility review responsibilities

Status: required review scope drafted; reviews NOT PERFORMED. 2026-12-04. Owner is the consequential-decision approver by session authorization. No individual or external organization has been assigned or contacted. Document drafting is not independent review.

| Responsibility | Required disposition/evidence | Assignment | Blocking gate |
| --- | --- | --- | --- |
| Owner/scope approver | Explicit ARC-D01/D02 disposition; approve exact fixtures and consequential scope choices | Owner; disposition pending | Freeze task/geometry baseline |
| Engineering contract reviewer | Check FR coverage, identity/provenance, geometry assumptions, negative fixtures and dependency consistency | UNASSIGNED | Canonical contracts and ARC closure |
| Safety reviewer | Review foreseeable wrong selection/container, reaching, clutter, unstable stands, unsafe props, coercive recovery, cancellation and false assurance; record residual risk and allowed alternatives | UNASSIGNED | Approve task bounds before live task work/demo |
| Blind/low-vision accessibility reviewer/co-design role | Assess independent setup, label/stand use, nonvisual framing, hand occupancy, correction, touch alternatives, fatigue and acceptable recapture burden | UNASSIGNED | Task usability assumptions and FE/AUD/INT acceptance |
| Android accessibility engineer/tester | Specify TalkBack focus/semantics/announcements, permission dialogs, interruptible audio and gesture/touch fallback | UNASSIGNED | FE/AUD implementation acceptance |
| Privacy/security reviewer | Consent/revocation, sensitive text, transient buffers, logs, crash cleanup, encrypted state/deletion and optional selected-frame transfer | UNASSIGNED | Sensitive collection/storage/transmission; ARC privacy baseline |
| Evaluation/ground-truth reviewer | Freeze fixture labels/counterexamples, denominators, abstention reporting and calibration/evaluation separation | UNASSIGNED | Empirical acceptance claims |
| Ethics/participant-governance lead | Determine applicable review, accessible consent, compensation and withdrawal procedures before any participant work | UNASSIGNED | ETH-001 conditional mandatory gate |

One person may cover multiple roles when competent; record conflicts and limits of independence. No external reviewer engagement is authorized by this list. Accessibility participation must not be claimed before it occurs. Unassigned critical roles block affected approval, not independent document drafting.

## Required hazard review records

For each hazard record scenario, exposure, potential harm, evidence failure, proposed prevention/recovery, user control, residual uncertainty, responsible reviewer and disposition. Severity/likelihood scales remain UNRESOLVED; no fabricated risk score or mitigation effectiveness.

Priority cases: false containment leads to missing belongings; wrong item/tray causes task error; stale/image-relative directions cause incorrect reaching; stand or phone obstructs manipulation; repeated views cause fatigue; hidden/sharp/energized contents escape bounded envelope; incorrect coaching encourages unsafe reach; stop races revive speech; labels/goals reveal private information. Proposed controls are constrained props, ordinary safe handling, current evidence, gated instructions, bounded recovery, accessible stop and honest UNKNOWN. They are not implemented safety guarantees.

## Nonvisual walkthrough required

Review setup and permissions; start/goal clarification; target/container identification; ordinary placement; hands-clear/view requests; UNKNOWN and wrong-container recovery; pause/resume with reacquisition; stop during every speech/job state; correction, cloud refusal and deletion. Test touch without speech, TalkBack without visual help, and user declining capture. Record sighted assistance, inaccessible setup assumptions and discomfort explicitly. Propose burden acceptance criteria before trials. Participant work requires ETH-001 authorization and applicable governance.

W3C's [mobile accessibility mapping](https://www.w3.org/TR/mobile-accessibility-mapping/) discusses mobile input and control accessibility; it is an informative Working Group Note, not proof of conformance. These responsibilities also follow AGENTS.md sections 7–8. No accessibility compliance or usability result is asserted.

## Second-package update

Owner D01/D02 direction approval is recorded; it is not safety/accessibility or independent contract review. External FR audit was performed by the drafting agent; independent audit remains PENDING/UNASSIGNED. All other unperformed reviews above remain NOT_PERFORMED. Exact fixtures, TABLE calibration, final-audit burden and clarification-scope constraints require the same reviews before baseline acceptance.

## Third-package update

Second-package design directions and fixture direction are owner-approved, not safety/accessibility/independent review completion. Frame lease cleanup/quarantine, partial speech delivery/stop latency, preactivation scoped acquisition, TABLE validity, persistent namespace metadata and corrected tray labels require the relevant reviews above. All unperformed assignments/dispositions remain UNASSIGNED/NOT_PERFORMED. Structural schema validation does not satisfy them.
