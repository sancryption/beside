# GOAL-001: bounded goal compilation and validation

Owner release: 2026-12-05, from PR #22 baseline `e7eebb3`. IN_PROGRESS; this is an implementation increment, not device, architecture or demonstration acceptance.

## Executable boundary

`GoalCompiler` accepts ASCII text of at most 512 characters. `PACK-A` expands to NOTEBOOK R1 and POUCH C1 in BOX B. `SORT-B` expands to the six CARD A1..A3/B1..B3 entries in TRAY A/B, with explicit CATEGORY A/B evidence and confirmed mapping requirements. These are the existing experimental fixture inventories, not arbitrary household planning. A family token explicitly selects that whole inventory; it never infers unseen items.

Optional explicit syntax is `PACK-A: NOTEBOOK R1 -> BOX B; POUCH C1 -> BOX B`. SORT-B uses the same grammar with all six approved mappings. Omitted roles, repeated items, different destinations, unknown families, arbitrary predicates/frames, non-ASCII and malformed requests are rejected. Natural-language descriptions remain separate from typed requirements. The notebook-in-Box-A illustration in the request does not override the approved PACK-A Box-B inventory; such an amendment is rejected pending separately reviewed fixture scope.

`GoalRequirements` freezes roles, placements, mandatory activation evidence, completion predicates, constraints, forbidden actions and policy references. `GoalSpec` adds ID/revision, capture/session generation, consent, world revision, bindings and evidence dependencies. All collection outputs are defensive snapshots. These are implementation-local Kotlin types: no JSON ingestion, schema freeze, persistence or migration is implied. Physical containment is a future verification requirement; IMAGE enclosure/overlap is never accepted as containment. Each placement also requires hands-clear evidence, informative changed view, revalidated identity and fresh coherent final coverage. Completion is the conjunction of all mandatory predicates, never a scalar score.

## Resolution, safety and activation

The resolver reads immutable WM-001 object hypotheses, semantic/OCR candidates, track uncertainty, visibility, capture generation, provenance and applicability. Exact text/class matching only enumerates candidates. Duplicate matches remain ambiguous. Missing, conflicted, stale, expired, invalidated and foreign-session support cannot silently bind a role. User mappings must enumerate every role, use distinct session-local objects and agree with candidate associations. SORT-B requires the explicit category text; identifier spelling is insufficient.

Production activation fails closed: WM-001 has no calibrated freshness or verified physical identity, and ARC-D08 has no reviewed operational budget policy. Supplying policy-name strings or user confirmation cannot waive those gaps. The internal `SyntheticGoalAuthorization` hook is available to JVM fixtures; the production `SessionBoundary` never installs it. Synthetic authorization is ground truth for a test, not a new identity algorithm. Activated synthetic specs explicitly retain `taskReady=false`, `guidanceAuthorized=false`, `completionVerified=false`.

`GoalSafetyPolicy` shares the existing task-category vocabulary and permits only the bounded tabletop category to compilation; every prohibited category fails before compilation. Arbitrary hazardous prose also fails the finite grammar. No physical action, speech, scheduler, task engine, verifier, proactive assistance or cloud route is implemented.

## Clarification and acquisition

Typed role clarifications report missing entities, identity uncertainty or evidence problems. An `AcquisitionScope` binds goal revision, capture/session generation, consent revision, purpose, finite subjects/predicates, DETECT/OCR_ROI/TRACK operations, issued/expiry time and an exact reviewed finite budget. The default reviewed-budget registry is empty. Missing, unknown or altered policies fail closed. Synthetic scope tests install one explicitly experimental policy; its numbers are test fixtures, not production retry/timeout decisions.

Scope applicability checks expiry, operation count, consent, current revision, pause/cancellation and generation. Scopes are request descriptions for future SCH-001: they do not dispatch or admit perception jobs, spend budgets, authorize cloud exploration, coach or guide. Evidence context remains null goal/task before activation; GoalManager does not write the ledger or relabel historical evidence.

## Ownership and lifecycle

The existing `SessionBoundary` lock serializes submit/modify/validate/activate/cancel with capture, consent, pause/resume, world refresh and termination. Perception producers have no goal mutation route. GoalManager keeps one current revision and one superseded predecessor. Modification preserves goal ID with a new revision; replacement receives a new ID. Stale ref operations cannot activate the replacement. Cancellation is terminal for a revision. Pause drops bindings/spec/scope and changes generation; resume requires consent and evidence reacquisition. Stop, deletion and cleanup failure clear goal state and permanently close the old manager.

Validation records the exact world revision and supporting evidence IDs. Activation checks it again and checks current dependencies/consent. Any world-revision change conservatively invalidates validated/active state, even for an unrelated delta; finer dependency-only reuse is deferred. No original evidence is edited. A stale or rejected operation leaves current authoritative state unchanged. RECEIVED and COMPILED are synchronous transient stages, not queued jobs. Other states are AWAITING_CLARIFICATION, VALIDATED, ACTIVATED, REJECTED, CANCELLED and SUPERSEDED.

## Diagnostics and worked runs

The development diagnostics dialog contains bounded text input, compile/cancel controls and actual family, ID/revision, roles, candidates, mandatory evidence/completion requirements, unresolved roles, failures, clarification/scope and predecessor status. Production compilation truthfully remains awaiting clarification. The main screen, brand artwork and iris are unchanged.

PACK-A dry run: `PACK-A` -> two placements, three distinct roles, six identity/visibility requirements and ten mandatory completion requirements. An empty session yields three missing-role clarification requests. A NOTEBOOK R1 candidate does not establish identity; NOTEBOOK R2 is a distractor, not a substitute. Synthetic supported bindings can validate and activate under fixture-only authorization. No containment is observed or completed by that activation.

SORT-B dry run: `SORT-B` -> six placements, eight roles, sixteen identity/visibility requirements, six category-text requirements, six confirmed mappings and thirty mandatory completion requirements. CATEGORY A maps to TRAY A and CATEGORY B to TRAY B. Duplicate CARD A1 candidates block activation. Synthetic unique fixtures and explicit mappings validate/activate; missing category evidence, wrong mappings or stale dependencies block it. Final verification of all six cards remains a future VER-001 responsibility.

## Validation and measurements

`GoalManagerTest` covers both families, grammar/inventory negatives, requirements, immutability, ambiguity/distractors, applicability failures, foreign-session and duplicate bindings, policy/consent/safety, scopes, expiry, modification/supersession, cancellation, pause/resume, termination, deterministic replay and scaling. See the experiment manifest for actual timings and source revision. Measurements are synthetic host JVM work, not handset latency, identity accuracy or physical containment performance.

Reproduction: `gradlew.bat :core:check :apps:android:testDebugUnitTest :apps:android:lintDebug :apps:android:assembleDebug :apps:android:assembleDebugAndroidTest`, then `python scripts/collect_goal_experiment.py --source-revision <tested-commit>` after the tests. Repository hygiene and Python checks use `scripts/check.ps1`.

Acceptance remains pending: review and final-head CI, operational identity/freshness and budget policies, canonical schema adoption, physical fixture feasibility (including soft pouch and tray labels), camera/TalkBack/instrumentation/performance and full device acceptance. Preserve the 1,922.70 ms OCR and 83.478 ms UI emulator p95 misses and all earlier failed attempts. All 22 engineering task IDs remain unchanged; SCH/TSK/VER/PRO/AUD/CLD remain unreleased.
