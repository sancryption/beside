# Repository foundation record

Date: 2026-12-04 (Asia/Calcutta). Stage: repository scaffolding/publication only; ARC-001 and intelligence implementation remain unstarted.

## Authorized scope and routine decisions

The owner authorized a private GitHub repository named `beside`, `main` as default branch, materialized scaffold, initial commit and push. The repository destination is `https://github.com/sancryption/beside`. No project license is selected; `LICENSE-STATUS.md` records that decision boundary.

Two Gradle projects keep logical core areas independent of Android without creating a build project per concept. Standard Kotlin packages, source sets, Python src layout, pinned build tooling, SHA-pinned CI actions, development scripts and test categories form the scaffold. `docs/development.md` records editable SDK/package defaults. They are not final device/model/runtime decisions. Optional backend dependencies are declarations only; no ML dependencies or models were installed.

Existing planning records are preserved with current authorization and confidential-source references corrected. ADR and requirements directories contain templates/index scaffolding only, not completed ARC-001 specifications. No schemas, algorithms, policy thresholds, task contracts or experimental results are fabricated.

## Confidentiality controls and checks

The project PDF copy was removed. The external original remains unchanged; its SHA-256 was rechecked against the prior foundation record. No source PDF or complete reproduction is included in publication candidates. AGENTS.md remains the explicitly authorized internal engineering guide. Personal local source paths were removed from repository documentation.

Ignore rules exclude confidential document formats, recordings, weights, runtime databases, local secrets and caches. The publication checker inspects actual staged contents when run with `--staged`; it rejects common credentials, renamed PDFs, unexpected binaries and disallowed paths. The only vendored binary is the official Gradle wrapper, checked against its upstream checksum. Automated checks supplement human review and cannot guarantee detection of every secret or transformed copy.

Local app-managed capture/recovery refs can retain pre-removal source artifacts. They are excluded from the initial branch history and must never be pushed. Publication uses only the explicit main-branch refspec, never mirror/all refs. This record does not claim local app recovery storage was purged.

## Validation scope

Repository-policy tests, structured-file parsing, local-link checks, required package boundaries, ignore behavior and generated-tree consistency are foundation checks. Original-source exact-sequence comparison was used as an additional local reproduction check without copying the source into Git. Successful foundation tests are not safety, accessibility or efficacy evidence.

The workspace has no configured JDK/Android SDK on PATH; local Android compilation was not claimed. GitHub Actions defines a JDK 17/SDK 35 build and lint job plus the dependency-free repository checks. Consult the actual Actions run for results; this record does not predeclare CI success. No BLV evaluation, real perception benchmark or task acceptance test has run.

The initial CI run passed repository checks but failed before compilation because the Android setup action default requested the obsolete `tools` SDK package. A follow-up foundation fix explicitly requests `platform-tools`; platform 35/build tools 35.0.0 remain explicit. This setup failure and correction do not establish or change any assistive capability.

## Remaining gates

ARC-001 requires separate authorization and the owner decisions in its execution plan. Final models/runtime/device support, task/postcondition contracts, privacy/encryption/retention details, acceptance thresholds and project licensing remain unresolved. None is silently selected by this scaffold. Remote visibility and branch/commit equality must be verified after the authorized push.
