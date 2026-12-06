# GOAL-001: bounded goal compilation and validation

TSK-001 has a subsequent owner release documented in [TSK-001](tsk-001.md). Scope statements below record this increment at the time it was developed.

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

Reproduction: `gradlew.bat :core:check :apps:android:testDebugUnitTest :apps:android:lintDebug :apps:android:assembleDebug :apps:android:assembleDebugAndroidTest`, then `python scripts/collect_goal_experiment.py --source-revision <tested-commit> --output evaluation/runs/goal-001-reproduction.json` after the tests. The collector checks current source bytes against that commit and refuses to overwrite an existing experiment. Optional `--failed-attempt <json>` preserves earlier attempt data. Repository hygiene and Python checks use `scripts/check.ps1`.

### Actual executable-source validation

Source `429c45adcd096e501d6983b82f715bd5429b5a51`: stable full local Gradle validation passed (core check, two Android JVM tests, lint and both debug app/test APK builds, 4m19s). 153 core tests passed, including 11 GOAL-001 tests; 30/30 identical semantic traces per family and 400/400 synthetic scaling activations. Fifteen Python tests, repository hygiene and tree checks passed. Foundation run [47537324221](https://github.com/sancryption/beside/actions/runs/47537324221) passed all four jobs (repository, detection-adapter, Android build/JVM/lint and OCR emulator feasibility). Native UI run [47537324199](https://github.com/sancryption/beside/actions/runs/47537324199) passed both emulator handset/visual jobs. These CI checks do not close physical-device acceptance. Final documentation/manifest PR-head CI is reported in the handoff.

Host JDK 17 synthetic measurements, nearest-rank percentiles, milliseconds:

| Operation / objects | Samples | p50 | p95 |
| --- | ---: | ---: | ---: |
| Compile alternating families | 300 | 0.017300 | 0.055400 |
| Resolve / 3 | 100 | 0.047400 | 0.560100 |
| Resolve / 35 | 100 | 0.040400 | 0.102500 |
| Resolve / 131 | 100 | 0.119800 | 0.191900 |
| Resolve / 515 | 100 | 0.424400 | 0.600100 |
| Validate / 3 | 100 | 0.111500 | 1.459000 |
| Validate / 35 | 100 | 0.079200 | 2.107600 |
| Validate / 131 | 100 | 0.168400 | 0.627000 |
| Validate / 515 | 100 | 0.505700 | 0.791500 |

Compilation uses 50 paired warmup iterations. Resolution/validation have no independent per-size warmup, run in increasing object-count order and include JVM/GC effects; nonmonotonic timings are preserved. Validation includes resolution but excludes manager construction and receipt. No timing gate, real-world accuracy or handset claim is made. Raw samples, exact source hashes and failure history are in [the manifest](../research/experiments/goal-001-synthetic-2026-12-05.json).

Failed attempts: first incremental Android compile reported unresolved `detectorClassNames`; the subsequent full build passed with nine initial goal tests. A later local build overlapped final edits, compiling pre-namespace main input against a new cross-process regression: one of 153 core tests failed because both IDs were `goal-1-1`. This mixed build has no single attributable source revision and is excluded from accepted measurements; its raw timing series and failure remain in the manifest. Stable-source rerun and CI exercise the corrected process/session/serial IDs.

Draft [PR #23](https://github.com/sancryption/beside/pull/23) remains unmerged. Private Chapter 19 extends the existing editable source and PDF in `C:/Beside-Learning/`; neither is a Git artifact.

Subsequent metadata head `f2b2a56` passed Foundation run 47538278465, but native handset job 145730537836 failed its screenshot scroll: the current `analysisCandidateMap` had disappeared after the earlier availability check and preview warmup. Source `93abf9d` makes the test reacquire an actually scrollable live map within the existing 20-second test deadline. Production expiry is unchanged; no stale map is retained. The manifest preserves this failed run, including the incidental 2,401.935 ms OCR request sample and 16.829665 ms iris p95 (361 emulator samples). These do not replace the older OCR/UI misses, establish a GOAL performance result or close acceptance. Final-head CI results are reported in the handoff.

Acceptance remains pending: review and final-head CI, operational identity/freshness and budget policies, canonical schema adoption, physical fixture feasibility (including soft pouch and tray labels), camera/TalkBack/instrumentation/performance and full device acceptance. Preserve the 1,922.70 ms OCR and 83.478 ms UI emulator p95 misses and all earlier failed attempts. All 22 engineering task IDs remain unchanged; SCH/TSK/VER/PRO/AUD/CLD remain unreleased.
