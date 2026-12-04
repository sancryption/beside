# ARC-001 third review package: lifecycle and concurrency

Date: 2026-12-04. Status: concrete specification FOR OWNER REVIEW. ARC-001 ACTIVE, not complete. Owner approvals are intended directions, not field-level/schema/operational freeze or empirical feasibility. No downstream feature implementation, media collection, final model selection or physical experiments.

## Owner disposition recorded

Approved directions: strict typed/versioned records; immutable admission evidence and derived current assessments; bounded local clarification acquisition; explicit namespaces/clock domains subject to persistent-metadata privacy review; new IDs after expiry and evidence-linked reassociation without merging; dependency-aware final auditing with fresh final coverage; validated TABLE contracts; region-scoped removal; reviewed finite timeout/retry policy references. Initial fixture inventory direction approved subject to corrected tray label proposal; soft pouch remains a feasibility risk. All unperformed safety/accessibility/privacy/independent reviews remain pending.

AGENTS.md and second-package report record this disposition. D01–D06/D08/D10 operational decisions remain open where criteria/field contracts/reviews are unresolved. No absent reply is treated as approval.

## Actual artifacts

- [Exhaustive lifecycle](session-lifecycle.md) and [transition specification](session-transitions.json): 17 states, 47 logical triggers, guarded allowed relation and default rejection for every other pair.
- [Concurrency/admission/revisions](concurrency-and-admission.md): hard versus soft boundaries, causal ordering, partial current applicability, immutable goal bindings and finite retry accounting.
- [Frame lease contract](frame-lease-contract.md): broker ownership, bounded fan-out, asynchronous lifetime, idempotent consumer release, sole physical close and fault quarantine.
- [Atomic dispatch/acknowledgment](communication-dispatch.md): one-shot capabilities, start/fence linearization, partial delivery, completion barrier and stop races.
- [Planned lifecycle tests](lifecycle-concurrency-test-plan.md): 22 domain test groups, NOT_IMPLEMENTED / NOT_RUN.
- [Schema 0.2](schemas/contracts-0.2.0.schema.json) and [synthetic validation cases](schemas/validation-cases-0.2.0.json): corrected UNKNOWN-null, contextual IDs, dependency roles, work tokens, local lease/dispatch/budget/binding shapes.
- [Actual structural validation report](schema-validation-report.md), [pinned dependencies](../../scripts/schema-validation-requirements.txt) and [development validation script](../../scripts/validate_contract_schemas.py).

## Required corrections resolved in specification

1. Historical geometry remains immutable and usable for historical changed-view comparison; current mapping/action use is revalidated after movement; physical continuity is a separate predicate. Certificate dependencies distinguish historical and current roles. Camera motion alone neither erases old evidence nor proves continuity.
2. Hard cancelled/foreign/expired/deleted work is rejected. Unrelated revisions trigger dependency revalidation, not blanket loss of valid observations. Out-of-order completion is handled within bounded work; no world-state regression.
3. SensorHub owns physical release; consumers own distinct read-only leases. Last actual reader exit and broker release precede one close invocation. Cancellation does not authorize freeing a still-read native buffer; cleanup failure is explicit, not claimed erased.
4. Candidate adapter values are distinct from admitted observations and supported predicates. UNKNOWN has value=null; support requires current deterministic assessment, not schema/score/model agreement.
5. Tray labels proposed as flush 100 x 18 mm panels with 8 mm cap height, fitting the 25 mm wall; no protruding tab or tray-height change. This corrected detail remains for owner review and legibility/accessibility checks.
6. Preactivation records preserve null source goal/task IDs/revisions. New GoalBindingSnapshot joins current stable object identities to immutable goal roles; compatible late evidence is revalidated without rewriting history or demanding capture solely because a revision advanced.

## Consequential specifications for review

These implement approved directions as proposals, not reopened alternatives: exact lifecycle relation and suspension/cleanup-fault behavior; source-versus-current dependency admission and scoped work transfer; frame-owner/fan-out/close-failure contract; atomic START_COMMITTED fence and delivery-completion observation barrier; goal/task binding and revision changes; finite budget accounting including pause elapsed time and uncertain-delivery recovery. Corrected tray label dimensions/placement are also pending disposition. Field-level 0.2 review and owner schema freeze remain pending despite structural validation success.

## Remaining blockers and policies

Unresolved empirical policies: geometry/calibration validity, physical continuity/view adequacy, freshness/source reliability, tracking association/expiry, retry/time/ack/cleanup budgets, bounded queue/readers/reordering windows, thermal/resource tradeoffs and capture burden. No calibrated values are invented. Missing reviewed policy prevents runtime activation rather than choosing a hidden default.

Privacy review must approve persistent namespace metadata, retention/deletion/key/crash behavior and any in-flight media guarantees. Selected-device tests must establish native cancellation, lease/thread safety, TTS callbacks/start-stop latency, frame cleanup and resource limits. Accessibility/nonvisual setup/control/label/view burden and independent contract/source review remain unperformed. Optional cloud transport/auth/provider terms and task-family complete operational graphs remain later ARC specifications. These block affected freeze/implementation acceptance, not continued independent documentation.

## Actual validation and acceptance

See structural report: 2 metaschemas passed, 37 current positives accepted, 25 structural negatives rejected, 6 legacy positives accepted, and 4 semantic-boundary cases accepted structurally only. Pinned isolated environment passes pip check. Transition table reference/reachability/STOP/Markdown consistency checks passed. Domain LC/CT tests, safety, TalkBack, privacy-runtime and containment/device experiments remain NOT_RUN.

Repository hygiene, original 22-task preservation and diff checks are recorded at final handoff. No commit or push performed. This is a reviewable lifecycle/concurrency baseline proposal, not ARC-001 closure.

Final repository verification: hygiene/confidentiality-pattern/wrapper/structured-file/local-link checks passed across 173 candidate files; eight existing foundation unit tests passed; repository tree regenerated/current; tracked diff whitespace check passed. All 22 original task IDs/order and 20 FR NOT_STARTED/NOT_RUN statuses preserved. Ignored validator environment verified excluded from Git candidates. These checks do not validate the planned lifecycle/concurrency domain behavior. No schema freeze or downstream release granted.
