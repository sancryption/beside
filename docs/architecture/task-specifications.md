# ARC-001 task specification cards

Status: task-envelope and containment direction approved under ARC-D01/D02 on 2026-12-04; operational details remain [PROPOSED]. These are specification cards, not executable tasks or validated capabilities. Source: AGENTS.md sections 2, 3, 7 and 8; inherited external locators pp. 2–4, 12–16 and 23–29 are not independently checked against the confidential original in this review.

## Shared envelope

Phone-first, explicitly activated session; stationary user at a stable, clear tabletop within comfortable reach. No walking, reaching over edges, hazardous contents, powered controls, liquids, sharp/heavy/breakable props or sensitive labels. Safe ordinary handling must not depend on the app detecting a hazard. A pre-use physical workspace check is required; automatic certification of a safe workspace is not claimed. Who can independently perform this check is an accessibility review question.

[PROPOSED] Use shallow, rigid, open-top, opaque containers with matte interiors and visible rims/bases; no lids, false bottoms, transparent walls, stacking or piles. Props must fit wholly inside below the rim, side by side, with their distinguishing text and visible outline available after placement. Exact dimensions, label design, light/framing limits and margins require a fixture specification and feasibility evidence before collection/implementation acceptance. Color alone cannot identify a target. No fiducial recognition or metric depth dependency is introduced.

Explicit session start, valid permissions/consent and a bounded GoalResolution acquisition scope precede clarification capture. A validated executable goal is required before action guidance, not before inventory clarification. See [contracts](contracts.md). User may pause, stop, correct, decline a view or delete session memory using accessible touch as well as voice. Executable goal activation requires a resolved bounded inventory; session start itself may precede inventory acquisition; unresolved duplicates or unreadable labels require clarification/reacquisition. All output, including framing coaching, passes the safety/communication gate. Image directions cannot become user-relative directions without a supported transform. Initial guidance may identify items by read labels and ask for a view; exact reach/distance instructions are unsupported.

Each step requires fresh identity/location support, no unresolved mandatory contradiction, permitted communication, and an interruptible output. New post-instruction observations are mandatory. Timeouts/retry budgets must be finite but their numbers are UNRESOLVED under ARC-D08. On budget exhaustion or user declining recovery, abstain; do not improvise an unbounded loop. Until budgets are approved these cards cannot release task implementation.

## PACK-A — specified items into Box B

Goal: place the red-labeled notebook and labeled charger pouch into Box B, leaving Box A and distractors out of the selected action. Red is a descriptive cue; an approved unique text label establishes notebook identity. Pouch contains no energized equipment and requires no opening or connection. Similar notebooks, a distractor pouch, Box A and Box B remain in scope. Exact label text beyond A/B requires owner-approved fixture inventory.

| Step | Preconditions and permitted action | New evidence and postcondition |
| --- | --- | --- |
| P0 Resolve/setup | Confirm requested two items and Box B; acquire target, distractor and container inventory | Unique text-to-object/container associations; supported scene envelope; otherwise clarify |
| P1 Select notebook | Fresh notebook identity and Box B evidence; ask user to select only that notebook | OCR identity plus continuity or fresh unique re-identification of selected item; selection unresolved if hand occludes label |
| P2 Place notebook | Selected identity supported; Box B still current; ask for ordinary placement wholly inside | New hands-clear observation followed by changed-view verification under containment rules; wrong item/container contradicts intended step |
| P3 Select/place pouch | Reacquire pouch and Box B; repeat P1/P2 evidence requirements | Pouch identified and contained in Box B without hiding notebook; stop to recover if notebook becomes unobservable |
| P4 Final verification | Both placements individually supported | Fresh final evidence covers BOTH items in Box B in a coherent scene; earlier notebook success cannot survive later occlusion/movement by assumption |

Task completion: both required items satisfy physical containment and identity predicates in Box B, with no unresolved invalidating event. No requirement to prove absence of every unrequested object is silently added. If exclusive contents are desired, a separate consequential task amendment is required. Closing, carrying or sealing Box B is outside this card. Cloud loss must preserve local acquisition, identity/state, verification and recovery authority.

## SORT-B — labeled items into trays

Goal: place every item in the finite session inventory into its explicitly mapped tray. [PROPOSED] Use flat, harmless cards or rigid labeled items with unique item text and a category label; two shallow trays have distinct readable text labels. Category-to-tray mapping is confirmed before action; category/color resemblance is insufficient. Exact count, category names and text vocabulary remain owner decisions. Inventory must be finite, enumerated and observable before sorting; no claim about unobserved household items.

| Step | Preconditions and permitted action | New evidence and postcondition |
| --- | --- | --- |
| S0 Resolve/setup | Read inventory and tray identities; user confirms mapping | Each inventory item has unique identity and one destination; ambiguity blocks activation |
| S1 Select | Fresh text identity/category and mapped tray identity | Selected item agrees with mapping; label occlusion or duplicate label blocks selection confirmation |
| S2 Place | Valid selected identity and fresh destination evidence | New hands-clear evidence plus changed-view physical containment in mapped tray |
| S3 Repeat | Revalidate remaining inventory and previously sorted items affected by motion | Each item committed only after verified postcondition; off-camera swap forces fresh unique identity, not inherited track identity |
| S4 Final audit | All finite inventory entries accounted for | Fresh scene evidence supports every item in its mapped tray; no stacking/hidden labels; unobservable entry prevents completion |

Wrong-tray placement is contradicted only when the correctly identified item is positively observed in a different identified tray. A missing item or hidden label is UNKNOWN. Re-sorting is an ordinary reversible action, subject to fresh evidence and permission. Final verification may require more tabletop area; count and packing density must be constrained by accessibility/feasibility review rather than chosen to make a scripted demo succeed.

## Failure and recovery rules for both cards

| Classification | Required response | Terminal condition |
| --- | --- | --- |
| CAPTURE_INADEQUATE: blur/exposure/framing | Reject affected evidence; one bounded coaching request at a time | No usable view within approved budget: abstain |
| IDENTITY_AMBIGUOUS: duplicate/conflicting OCR, switch, hidden label | Stop selection claims; reacquire unique text and object association; split uncertain tracks | Unique identity cannot be established: UNKNOWN/abstain |
| LOCATION_INVALID: camera/target/container movement | Invalidate dependent current geometry, preserve historical views; revalidate scene correspondence and identity; reacquire only missing support | Unsupported transform/view: UNKNOWN |
| WRONG_ITEM / WRONG_CONTAINER | Interrupt invalid guidance; explain supported discrepancy; offer reversible correction | User declines or safe correction unsupported: abstain |
| POSTCONDITION_UNOBSERVABLE: hidden interior, hand, pile, rim bridge | Ask for hands-clear or one changed view; optionally offer user-controlled reveal/reposition | Declined, uncomfortable or exhausted budget: UNKNOWN/abstain |
| RESOURCE_OR_PERMISSION_LOSS | Cancel affected work/output; degrade locally only with sufficient evidence; suspend on capture loss | No mandatory evidence source: UNKNOWN; stop erases ephemeral media |
| CANCELLED / PROHIBITED | Immediate stop or fail-closed rejection; discard late results and speech | No task revival |

Recovery never asks the user to tilt/lift a loaded container or reach into an uncertain area. Repositioning an item changes the physical state: restart that placement's verification, do not treat it as evidence of the earlier hidden outcome. See [containment specification](containment-verification.md), [decision proposals](ARC-D01-D02-proposals.md) and [review responsibilities](../safety/ARC-001-review-responsibilities.md).

## Owner refinements and final audit

Unique text is an experimental fixture constraint, not a permanent product requirement. Preserve validated TABLE reasoning alongside IMAGE relations; unsupported calibration blocks TABLE assertions rather than waiving FR-C09. See [fixture proposal](fixture-inventory-proposal.md) for exact proposed dimensions/labels/mapping.

Final audit requires fresh post-last-placement evidence covering every required item and destination, joined to still-valid placement verification by explicit evidence/identity/scene dependencies. A fresh overview may refresh identity/visibility and establish no relevant change while earlier informative views remain usable under their policy; do not automatically repeat a changed view for each unchanged item. No evidence survives merely because no change was detected: coverage must positively support continuity and required predicates must remain usable. See [evidence semantics](evidence-semantics.md) for invalidation and coherent audit rules. If earlier support expires or continuity/geometry cannot be established, reacquire the affected prerequisites including informative views. The mandatory initial changed-view protocol remains in force.
