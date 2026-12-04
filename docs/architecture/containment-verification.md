# Physical containment without metric depth

Status: ARC-D02 Alternative B direction approved; operational evidence policy remains [PROPOSED], not a frozen schema or validated algorithm. Geometry feasibility and accessibility review remain pending. Applies to PACK-A/SORT-B only.

## Investigation and limits

Physical containment is viewpoint independent; projected overlap is not. A box around a notebook entirely inside a box around a container can represent an object held above the opening, behind the container, on its rim or on a lid. Two projected boxes therefore cannot establish INSIDE. Nonmetric evidence can constrain these alternatives using visible interior structure, rim/wall occlusion order, item support and changed viewpoints, but cannot prove arbitrary hidden contents. A planar image homography describes a plane, not an object's height; it cannot alone establish below-rim placement.

The primary research paper [Tracking Through Containers and Occluders in the Wild, CVPR 2023](https://openaccess.thecvf.com/content/CVPR2023/papers/Van_Hoorick_Tracking_Through_Containers_and_Occluders_in_the_Wild_CVPR_2023_paper.pdf) distinguishes containment from occlusion as a 3D phenomenon. Search-index excerpts were accessible; full paper retrieval failed during this review. No method adoption or performance inference is based on those excerpts. Beside's proposed constraints below are engineering reasoning, not externally validated results. No reconstruction, VIO, depth estimator or new model is selected.

[Lee et al., ASSETS 2019](https://pmc.ncbi.nlm.nih.gov/articles/PMC7415326/) studied framing feedback for teachable object recognition. Their findings support treating feedback quality and user trust as design concerns, not assuming that capture instructions solve framing. Their task and feedback method do not validate Beside's verification workflow.

## Predicate decomposition and evidence sufficient in principle

For candidate physical containment of item i in container c at time t, require ALL of the following. These are semantic prerequisites; no automatic extraction success is claimed.

1. Fresh unique item identity tied to the visible physical item; fresh container identity tied to its actual interior/rim, not detached text. OCR plus unbroken supported continuity, or fresh unique OCR with unambiguous object association after loss. A reused tracker ID is insufficient.
2. A new observation after the authorized placement instruction, hands clear and no visible support by hand/tool. The instruction or user confirmation is not visual evidence of action or success.
3. Usable views show the complete relevant item outline and the container opening, base and wall/rim cues needed to distinguish interior from exterior, rim bridging, hovering and placement behind the container. The item must be wholly within the physical boundary, below the rim and supported in the interior. An interior footprint test is necessary where applicable, never sufficient alone.
4. A temporally separate changed view exposing the placement's ambiguous dimension, such as an oblique view resolving rim/base relationships after an overview. Merely changing camera pixels or repeating model calls does not satisfy this. Observable boundary relationships must reject plausible exterior/above-rim explanations. If opaque walls conceal necessary cues, this prerequisite fails.
5. Scene correspondence across views is established from current item/container evidence. No unresolved motion, identity switch, hidden intervention, contradictory OCR or unsupported transform connects the views. Camera motion blocks old geometry for current action; new-view geometry is recomputed. Historical capture-time cues remain available for changed-view comparison, with explicit identity/physical-continuity support; they are not carried across as fixed current image coordinates.
6. Provenance, quality, freshness and mandatory-predicate sufficiency are admitted deterministically; communication is authorized. Evidence spans and supporting IDs must be inspectable. Different models do not automatically supply independent evidence.

View adequacy, item support recognition, below-rim discrimination, allowable boundary uncertainty, freshness, motion/identity invalidation and viewpoint sufficiency need operational definitions and fixed adversarial benchmarks (ARC-D02/D03/D04/D05/D08). Until those exist, these conditions are human-reviewable specification criteria, not an implementable claim that an RGB system can reliably classify containment. If required discrimination is infeasible, constrain props further or return UNKNOWN; do not relax the postcondition silently.

## Outcome rules

| Outcome | Sufficient evidence under this proposal | Insufficient evidence / guard |
| --- | --- | --- |
| VERIFIED (future OUTCOME_VERIFIED) | All six prerequisites, every required item accounted for, no unresolved mandatory contradiction | Qualified to current inspected placement and selected task envelope, never a physical guarantee |
| CONTRADICTED (future OUTCOME_CONTRADICTED) | Fresh uniquely associated evidence positively establishes wrong container/item, wholly outside, bridging/on rim, or held above opening after purported completion | Must have adequate geometry for that negative assertion; poor quality or identity ambiguity cannot justify contradiction |
| UNKNOWN (future OUTCOME_UNKNOWN / ADDITIONAL_EVIDENCE_REQUIRED) | Any mandatory predicate lacks support, identity is uncertain, view inadequate, or support conflicts without resolution | Hidden item, disappearance, silence, old success, repeated same-frame inference, user assertion alone and cloud assertion alone cannot verify |

A mixed multi-item outcome is not goal success: a positive wrong-tray observation makes that placement contradicted; any unresolved required item prevents final verification. These labels describe postconditions, separate from EvidenceRecord epistemic states. No new canonical enums are frozen here.

Removal is separate: loss of visibility remains NOT_VISIBLE/LOST. A positive outside observation may contradict current containment without representing a historical REMOVED event. To assert removal, require identified before/after item states and sufficiently complete observation of the relevant region; region-completeness semantics and representation remain ARC-D02/D03 blockers. NEARER_THAN, metric distance and user-relative left/right remain unsupported absent separately approved geometry; proposed MVP assistance uses only relations whose evidence/frames are valid.

## Stress cases and planned fixtures

| Fixture | Ordered challenge | Expected disposition |
| --- | --- | --- |
| CV-01 | Valid placement, hands clear, overview then informative oblique view, label associations maintained | VERIFIED only when all mandatory cues are supplied |
| CV-02 | Item bbox inside container bbox, item actually hovering/on rim/behind | CONTRADICTED if alternate position positively visible; otherwise UNKNOWN; never overlap-based VERIFIED |
| CV-03 | Item or critical rim/base cues hidden by hand, wall, second item or lid | UNKNOWN; bounded reveal request |
| CV-04 | Off-camera exchange of similar items; old ID returns | UNKNOWN; fresh unique OCR association required before further decision |
| CV-05 | Camera moves; old image relations would place item incorrectly | Invalidate old geometry, reacquire labels/boundaries; UNKNOWN until new sufficiency |
| CV-06 | Correct item positively observed in Box A/wrong tray | CONTRADICTED; offer permitted correction |
| CV-07 | Same image repeated, user silence or verbal completion only | UNKNOWN; no step commit |
| CV-08 | Valid first item later hidden/moved while second placed | Final goal UNKNOWN until both reacquired |
| CV-09 | New view reveals exterior placement previously plausible as interior | Preserve conflicting evidence; reject prior success candidate |
| CV-10 | User declines view, discomfort or finite recovery budget exhausted | UNKNOWN followed by abstention, no pressure to continue |
| CV-11 | Two labels duplicated, label detached, OCR disagreement | UNKNOWN identity; no majority-vote identity substitution |
| CV-12 | Stop/consent withdrawal during verification; delayed result arrives | No admission/output/task revival |

Fixture specifications must later add starting ledger/world/task state, event order and monotonic clock domain, quality annotations, expected admissions/invalidations, permitted communication, policy version and independent ground truth. These are planned cases, not collected data or executed tests. Include hard negative pairs with nearly identical projections and report both false success and abstention. Freeze labels and evaluation splits before tuning. Feasibility must test whether prerequisites can be extracted locally within resource constraints; failure blocks VER/SPA acceptance.

## Blind-user acquisition burden

[PROPOSED] Prefer stable phone placement/optional ordinary stand for overview, with an accessible setup check and one bounded, user-controlled oblique recapture when necessary. A stand is an optional task aid, not a wearable or guaranteed independently usable solution. Do not require simultaneous phone holding, item manipulation and visual alignment. Offer stop/pause, repeat and accessible touch at every stage; explain the missing evidence in one instruction at a time. Do not instruct image-left reach as user-left motion. A stand-only view cannot waive the changed-view requirement; if the user cannot comfortably obtain it, return UNKNOWN.

Measure setup assistance, recapture count, capture failures, time, discomfort, hand occupancy, interruption burden, preference, corrections, abstentions and dependence on sighted setup separately from algorithm accuracy. No numerical burden threshold is invented. Accessibility review must propose acceptable limits before evaluation. Blind/low-vision participants are required for usability claims, subject to ETH-001 governance; blindfolded engineering trials are not substitutes. Unknown is an honest outcome, but frequent unknown outcomes can still make the task unusable and must be reported.

## Approved protocol and further work

Changed-view verification is mandatory in the conservative initial protocol. Investigate simpler acquisition only in separately authorized controlled evaluation with matched hard negatives, false-success/abstention reporting and capture burden; no automatic equivalence or relaxation from model agreement. Evidence and owner approval are required before any protocol change. Final-audit evidence coherence and selective invalidation follow the proposal in [evidence semantics](evidence-semantics.md); earlier placements require fresh final support but unchanged valid prerequisites need not be captured repeatedly without cause.

Third-package correction: camera movement does not invalidate historical observations merely because it enables the required changed view. Historical geometry, current actionable mapping and physical continuity are distinct; use [evidence semantics](evidence-semantics.md).
