# ARC-001 first review package

Date: 2026-12-04. Status: DRAFT COMPLETE FOR OWNER REVIEW; package acceptance PENDING. ARC-001 ACTIVE, not complete. No downstream feature implementation, participant work, media collection, experiment, model/runtime choice or empirical validation performed.

## Artifacts and decisions

- [Requirements matrix](../traceability/requirements.md) and [CSV](../traceability/requirements.csv): 20 requirements mapped to modules, original task IDs, planned checks, acceptance and gaps.
- [Task specification cards](task-specifications.md): PACK-A and SORT-B, shared props/environment, ordered steps, postconditions and failure/recovery/abstention.
- [ARC-D01/D02 proposals](ARC-D01-D02-proposals.md): options, tradeoffs, recommendations and owner decisions requested.
- [Containment verification](containment-verification.md): investigation limits, semantic sufficiency rules, misleading-overlap/occlusion/swap/motion cases and 12 planned fixtures.
- [Review responsibilities](../safety/ARC-001-review-responsibilities.md): safety, accessibility, privacy, engineering, evaluation and ethics roles; unassigned roles explicit.

Recommended D01: shallow open containers, unique text identities, visible nonoverlapping items, explicit finite inventory and no closure/sealing requirement. Recommended D02: positive post-action identity and interior evidence plus an informative changed view; unresolved ambiguity yields UNKNOWN. Both remain PROPOSED. No owner decision is recorded as approved.

Routine decisions made: use Markdown specification cards and an expanded CSV; retain original FR and engineering IDs; use AT/CV identifiers only for planned checks; keep existing implementation status NOT_STARTED. No runtime schemas or intelligence code added.

## Authorization reconciliation

AGENTS.md section 1 now records the owner's authorization superseding the historical foundation-only restriction and section 12 completion boundary. The execution plan and backlog reflect active documentation work. Historic foundation instructions remain visible as history. Architecture C's binding decisions and original dependencies are unchanged. Source original is not present or reproduced; inherited source page locators are explicitly not independently audited here.

## Review questions and blockers

Owner review: adopt or revise ARC-D01/D02 proposals, including physical containment and changed-view semantics; select/approve exact prop inventory, dimensions and labels in a later fixture baseline; decide acceptable setup/capture burden with accessibility review. Exact sorting categories/count and notebook/pouch distinguishing labels remain unspecified. Do not infer approval from silence.

Critical technical gaps: operational support/below-rim/view-adequacy/region-completeness tests; identity after occlusion and off-camera swaps; freshness/contradiction semantics; canonical schemas; finite retry budgets; legal lifecycle/cancellation; privacy/key/deletion behavior; evaluation accuracy and burden criteria. Each is linked to existing ARC-D entries in the matrix and proposal. They block affected contract freeze and downstream acceptance; independent ARC documentation may continue.

Required reviewers are unassigned except the owner approval role. Safety/accessibility dispositions are NOT_PERFORMED and block affected baseline acceptance. The external original was not accessed: owner-controlled confirmation of exact FR interpretation remains pending. Targeted public research informs limitations only; the containment paper's full text could not be retrieved, and no algorithm selection relies on it.

## Acceptance status

Deliverable coverage: requirements 20/20 mapped; both task cards drafted; two decisions proposed; containment outcome rules/counterexamples drafted; required review responsibilities recorded. This is documentary coverage, not accepted requirements or passed intelligence tests. Consequential decisions, exact fixtures, safety/accessibility review and empirical feasibility remain pending. ARC-001 cannot close from this package.

Validation: repository hygiene, local links/parse checks, original-ID preservation and documentation diff review are recorded in the final handoff after execution. No domain, device, TalkBack, privacy-runtime or containment experiments have been run. No commit or push is part of this package handoff.

Validation record: repository hygiene/local-link/structured-file/wrapper checks passed across 152 candidate files; 8 existing foundation unit tests passed. Repository tree regenerated. CSV newline issue found by diff review was corrected. Explicit inventory check confirmed all 22 original task IDs/order and 20 FR rows with NOT_STARTED/NOT_RUN. Final repository and diff checks rerun after corrections; these are documentation/foundation checks only.

## Subsequent owner disposition and audit

On 2026-12-04 the owner approved ARC-D01/D02 Alternative B as intended initial directions, with the conditions in [decision record](ARC-D01-D02-proposals.md). Earlier pending-decision/source-access statements above describe the first submission and are superseded by this entry. Exact fixtures, operational rules and reviews remain open; ARC-001 is not complete. The [external source audit](../traceability/ARC-001-source-audit.md) now covers FR-C01–C20 and corrects the FR-C09 IMAGE-only narrowing. See [second review package](ARC-001-contract-review.md) for concrete contract proposals and refinements. Safety/accessibility/independent reviews remain unperformed.
