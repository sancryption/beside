# ARC-D01 and ARC-D02 decision proposals

Status: Alternative B for ARC-D01 and ARC-D02 APPROVED IN DIRECTION by owner, 2026-12-04; operational specifications and empirical feasibility remain open. No architectural departure or empirical result is claimed. Sources: AGENTS.md sections 2–4, 7–8, 11; existing ARC-001 execution plan. The owner approved intended direction only; alternatives below remain the review rationale.

## ARC-D01 — task envelope and observable goals

Problem: packing/sorting families are approved, but exact props, completion meanings and accessible acquisition constraints are unspecified. Arbitrary boxes can hide identity and placement, making success unobservable. A successful staged case cannot establish general household capability.

| Alternative | Expected reliability and limits (unmeasured) | Complexity | Usability burden | Architectural implications |
| --- | --- | --- | --- | --- |
| A: Ordinary opaque deep boxes and unrestricted piles | Hidden contents make visual verification impossible in many cases | High recovery/ambiguity | Repeated unpacking or helper dependence | Family aligned, but no defensible completion contract for hidden cases |
| B: Constrained shallow open boxes/trays, unique text, nonoverlapping visible items | Best inspectability among proposed RGB-only choices; still vulnerable to perceptual error | Moderate geometry/identity/verification work | Setup and changed-view capture; realistic burden untested | Preserves tabletop families, local loop, no metric depth; constrains acceptance scope explicitly |
| C: Flat marked zones instead of physical containers | Easier visible membership, but projection ambiguity still exists | Lower | Easier capture, limited packing utility | Changes packing postcondition to zone placement; not an equivalent substitute |
| D: Transparent containers or added fiducials/sensors | Transparency/reflection can confuse boundaries; markers improve identification, not automatically containment | Additional recognition/calibration or hardware | Additional setup/labels | Requires separately reviewed dependencies; no selection here |

Recommendation: B, with [task cards](task-specifications.md) as the proposed scope. It preserves actual container packing and sorting while making relevant physical cues accessible to inspection. Ease of verification alone is not approval: reject props that cannot expose support/boundary cues, and validate nonvisual setup burden before task acceptance. Keep Box A/B, similar objects and disturbances; no hard-coded placements or timelines.

Owner decisions requested: adopt the shared envelope and PACK-A/SORT-B semantics; agree that packing does not require closing/sealing or exclusive contents; approve a finite uniquely labeled sorting inventory and explicit category mapping. Exact inventory, dimensions, label text/design and acceptable capture burden remain unresolved and must be approved in the fixture baseline before this decision can close. Drafting these details may continue without downstream implementation.

## ARC-D02 — physical containment, identity and geometry

Problem: image overlap is compatible with hovering, exterior placement, rim bridging and occlusion. Temporal continuity can fail under swaps; moving the camera invalidates image geometry. Neither confidence nor an additional VLM opinion proves containment. See [investigation and outcome rules](containment-verification.md).

| Alternative | Expected reliability and limits (unmeasured) | Complexity | Usability burden | Architectural implications |
| --- | --- | --- | --- | --- |
| A: Single-view bbox overlap or VLM yes/no | Cannot distinguish physically different states sharing a projection | Low apparent complexity, unacceptable false-success mechanism | Low capture burden | Reject: violates supported geometry/evidence sufficiency |
| B: New hands-clear overview plus informative changed view, unique identity and visible interior cues | Exposes some misleading projections; hidden/ambiguous geometry still UNKNOWN; correlated error remains | Moderate/high local geometry, provenance and invalidation | Extra capture; stand optional; must measure burden | Recommended; preserves no metric-depth dependency and mandatory re-observation |
| C: User confirmation as final authority | Useful user evidence, but not visual outcome verification | Low | Places verification work on user | May record assertion; cannot label it visually verified under Architecture C |
| D: Metric depth, multiview reconstruction or instrumented container | Potential additional evidence, not inherently sufficient identity or safety | High calibration/hardware/runtime burden | New hardware/setup | Separately approved research/scope; not MVP dependency |
| E: Require reveal/unpack whenever hidden | Can reacquire identity but changes physical state and may invalidate prior placement | Moderate recovery complexity | High repetitive handling | Bounded optional recovery only; cannot prove previous hidden success |

Recommendation: B with conservative UNKNOWN, per-placement verification plus fresh final all-item audit. Require positive evidence to contradict; do not treat missing detection as removal. Preserve IMAGE and validated TABLE relations under FR-C09; TABLE assertions require a valid calibrated transform. No implicit user frame or unsupported NEARER_THAN capability. Leave REMOVED representation to canonical contract review.

Owner decisions requested: approve all-prerequisites verification semantics, changed-view requirement, positive-evidence contradiction and UNKNOWN on unresolved identity/geometry; approve that inability to obtain an accessible view leads to abstention. Operational cue definitions, completeness criteria, freshness and viewpoint thresholds remain blocking specifications under ARC-D02/D03/D05/D08, not engineer-selected constants.

Acceptance of a proposal would approve intended semantics only. SPA-001/TRK-001/VER-001 still need fixed counterexamples, local feasibility measurements and accessibility evidence. If the proposed cues cannot reliably distinguish containment, report the failure and return for a revised scope decision; do not weaken success criteria after observing failures.

## Owner disposition and conditions (2026-12-04)

D01 Alternative B approved: constrained shallow open containers, PACK-A/SORT-B, visible nonoverlapping contents, uniquely distinguishable identities and conservative abstention. Packing excludes sealing, carrying and proof of exclusive contents. Unique text labels are an initial experimental constraint, not a permanent product requirement. Exact fixture proposal remains pending review.

D02 Alternative B approved: mandatory evidence prerequisites, informative changed view, positive-evidence contradiction, identity revalidation, geometry invalidation after camera motion, and UNKNOWN for unobservable completion. Multiple views, model agreement and bbox overlap are never sufficient automatically. The changed-view protocol is the conservative initial protocol. Measure acquisition burden and investigate simpler acquisition under matched verification reliability; any relaxation requires evidence and further owner approval. This is not approval of unknown thresholds, schema details, empirical feasibility or ARC closure.

Earlier 'owner decisions requested' paragraphs above describe the original proposal; this disposition governs. See [fixture proposal](fixture-inventory-proposal.md) and [contract review](ARC-001-contract-review.md) for remaining decisions. All unperformed reviews remain pending.
