# Native capture increment — 2026-12-04

Visual continuation — 2026-12-04: the historical capture baseline below describes the prior lowercase/540-fibre design. The owner has now approved the supplied symbol/capitalized wordmark and finer internally animated iris; see [updated design](design/DESIGN.md) and [UI refinement](ui-refinement.md). Historical measurements and pending acceptance checks below are preserved, not transferred to the new rendering.

Continuation: PR #13 passed both remote CI jobs and was merged at `8760d5e` following owner baseline approval and a specific exception for its absent recorded GitHub review. This is a development baseline, not a production release or full acceptance. The earlier validation records below remain historical. The owner released [QLT-001](qlt-001.md) from integrated main; visual refinement is deferred and DESIGN.md is preserved. Further PRs retain normal review/CI requirements.

Owner-reported physical-device evidence: Beside was installed on the owner's Android phone and successfully launched; the UI worked in a manual smoke test. This confirms launch/UI smoke only. Camera, TalkBack, instrumentation, animation performance and full device acceptance remain NOT_RUN/unverified. Earlier statements below about unavailable launch evidence describe the original engineering validation session, before this owner confirmation. No ARC-001 decision is closed by this smoke test.

Owner release: FE-001, CAM-001, foundational SAF-001 only, following acceptance of the third ARC-001 review baseline. ARC-001 remains open. This increment does not implement goal execution or the EWGTL intelligence pipeline.

## Components and boundaries

- `MainActivity`: foreground lifecycle, explicit session actions, runtime permission request, consent, preview and options.
- `BesideScreen`: warm ivory composition, lowercase wordmark, availability, status live region, decorative waveform, three named circular controls. Native system insets; scroll fallback for short displays/large text.
- `BesideTheme`: locked design tokens. Secondary text colour also outlines actionable controls for contrast; decorative rings retain the lighter border token.
- `BesideIris`: reusable Compose Canvas with 540 seed-stable fibres, reusable Path, gently changing Bezier curvature/start radius/luminance, restrained pupil change and fixed circumference. No rotating bitmap or whole-disc transform. Animation state is read during drawing; frame ticks do not recompose the screen. Reduced-motion setting and Android animator-disable setting provide static rendering. Foreground gating stops its frame loop. Performance remains unmeasured.
- `SessionBoundary`: synchronized session/generation fence; explicit permission/consent/foreground admission; no arbitrary text output route. Only closed control-status vocabulary is rendered. All task categories are rejected, including otherwise in-scope tabletop tasks until their implementation is separately released.
- `SessionCamera`: CameraX camera2/lifecycle/view adapter, KEEP_ONLY_LATEST, single synchronous metadata reader, observation identity and two separately named timestamp fields. No pixels escape the callback, async readers, model SDKs, copied buffers, storage or network permission. Preview is opt-in and does not replace the iris.
- `FrameOwner`: one bounded synchronous lease; drain defers native release until reader exits; duplicate drain does not release again; throwing release is not retried and latches capture failure.

The implementation-local capture states are an adapter shell, not replacement canonical domain states. READY/CAPTURING represent the released local pre-goal acquisition scope only, not validated GoalActivated or assistance. No canonical records/event schema are claimed frozen. Session IDs are monotonic only within a random process namespace. No namespace/counter metadata persists; restart ordering is explicitly unsupported pending privacy review.

## Experimental configuration and lifecycle

Capture is explicitly limited to ten minutes per activation and one synchronous metadata reader with a 100 ms development lease deadline. Expired leases reject reads; overruns fail after reader exit and close through the sole owner, never by freeing an active reader. These are bounded development-only limits, not calibrated/production-approved scheduler or perception policies or measured performance. Resume returns to readiness; fresh local-camera consent is required to capture again. Backgrounding/configuration recreation pauses or terminates capture and does not restore it automatically. First accepted frame, rather than provider initialization, activates the camera indicator. End invalidates generation before unbinding. Late provider completions and frames cannot restore state. Cleanup faults latch until process restart and cannot be dismissed by Start/End.

Sensor capture timestamp is kept separate from process elapsed receipt time; their subtraction is not used as a latency measurement. No guarantees about equality of those clock domains are assumed. Metadata is ephemeral and cleared at camera stop. No task/evidence persistence or media retention is introduced. Native camera service/provider buffers and physical cancellation behavior still require device inspection; callback ownership tests alone cannot prove OS cleanup.

Permission prompts can suspend the activity. A granted permission after suspension does not automatically resume capture: Resume and Camera are explicit recovery actions. Denial and permanent denial can be recovered via the implemented App permissions option. No microphone is requested; Start/Pause replaces the reference microphone because speech is not released in this increment. Listening, Processing and Speaking are isolated design previews only.

## Downstream reconciliation

[EVI-001](evi-001.md) adds validated observation history to the local capture shell. The immutable draft records keep exact observation and source context with no goal or task activation. The prior integration and device acceptance record remains in force.

VerificationRequest is produced once by TaskEngine after the completed-delivery barrier; the later POST_EVIDENCE_READY transition must dispatch the existing request, not create a second request. See corrected lifecycle specification. Native output start remains distinct from local START_COMMITTED authorization. No speech adapter is implemented: native start acknowledgement, cancellation latency and platform delivery remain separate future AUD-001 checks. The local control-status vocabulary does not claim a full communication-dispatch implementation.

## Validation record

Final host validation on 2026-12-04:

| Check | Actual result |
| --- | --- |
| Kotlin core unit suite | PASS: 22 tests, 0 failures/errors, 0 skipped; 15 session tests and 7 lease/release tests |
| Existing Python repository unit suite | PASS: 8 tests |
| Android source compilation, debug APK and instrumentation APK assembly | PASS; final combined Gradle run completed in 3m 1s, 81 actionable tasks (63 executed, 18 up-to-date) |
| Android module host unit task | NO-SOURCE; not additional test coverage |
| Android lint | PASS: 0 errors, 5 warnings, listed below |
| APK signature and packaged manifest | PASS: APK v2 signature verifies; package com.beside.android, minSdk 26, targetSdk 35, MainActivity launch entry |
| Packaged permissions | CAMERA plus AndroidX signature-protected receiver permission; no INTERNET or RECORD_AUDIO permission |
| Schema/transition structural validation | PASS: 2 metaschemas, 37 positive, 25 negative, 6 legacy positives, 4 semantic-boundary shape cases; 17 states, 47 triggers, 160 rows; domain semantics NOT_RUN |
| Repository hygiene, links and generated tree | PASS across 192 nonignored candidates at final implementation check; all 22 backlog IDs preserved |
| Git whitespace | PASS; existing CRLF normalization notices are not test failures |
| Device tests, actual launch, screenshots and recording | NOT_RUN / NOT_AVAILABLE; no connected device or configured emulator |
| Remote CI | NOT_RUN; equivalent available host commands executed locally |

Reproducible final Windows invocation (standard JAVA_HOME/ANDROID_HOME configured; local toolchain was installed under ignored `.tools`):

```powershell
.\gradlew.bat --no-daemon --max-workers=2 '-Pkotlin.compiler.execution.strategy=in-process' '-Pkotlin.incremental=false' :core:test :apps:android:testDebugUnitTest :apps:android:lintDebug :apps:android:assembleDebug :apps:android:assembleDebugAndroidTest
```

Toolchain: Microsoft JDK 17.0.21.1, pinned Gradle 8.11.1/AGP 8.9.2/Kotlin 2.2.20, Android platform 35 revision 2 and build tools 35.0.0. SDK archive checksums were verified against Google's repository metadata. Build artifacts remain ignored, not published:

- App: `apps/android/build/outputs/apk/debug/android-debug.apk` (12,422,996 bytes); SHA-256 `99993e234bc7ea8d8cd4d6631f9983605d67a8b38623affeaa30c3f03085adad`.
- Device tests: `apps/android/build/outputs/apk/androidTest/debug/android-debug-androidTest.apk` (1,082,911 bytes); SHA-256 `982f9973cf5c2983b927fa992034219e35fea470bc27f0ce046b5cb04856f4dc`.
- Unit report: `core/build/reports/tests/test/index.html`; lint report: `apps/android/build/reports/lint-results-debug.html`.

Remaining lint warnings: pinned test runner update available; redundant `mipmap-anydpi-v26` qualifier at minSdk 26; static launcher vector path length; retained unused tagline resource; no themed monochrome launcher icon. They do not waive runtime visual/performance/accessibility checks. Three prebuilt AndroidX/CameraX native libraries could not be stripped and are included unchanged in this debug APK; no NDK or ML dependency was installed to silence this build notice.

Earlier validation failures remain recorded: overlapping Gradle invocations caused an incremental-cache conflict and were stopped; a PowerShell argument quoting mistake was corrected; lint caught a theme attribute requiring API 27, which was removed in favour of AndroidX system-bar compatibility. Final validation used one serial build with in-process compilation and passed. No failing test or lint baseline was removed to achieve the result.

Acceptance of FE-001/CAM-001/SAF-001 remains incomplete until actual device, permission, camera, TalkBack, motion, resource and layout gates are executed. No assistive efficacy or measured runtime performance is claimed.

## Visual and accessibility limits

Intentional reference differences: lowercase wordmark follows DESIGN.md; native Android bars replace the iPhone frame; Start/Pause/Resume and play/pause icons replace the unavailable microphone; truthful idle/camera status replaces listening copy. The system sans-serif is used because the reference font is unestablished. Actionable borders use the locked secondary colour for contrast; the decorative outer iris ring keeps the border token. Calculated opaque sRGB contrast against ivory: foreground 15.65:1, secondary text/control outlines 6.18:1, decorative border 1.45:1. These calculations do not establish device accessibility.

Visual fidelity, fibre motion and smoothness have not been inspected in a launched application. There are no app screenshots or recordings at this stage; no generated mockups are supplied as runtime evidence. Eight instrumentation tests cover controls/consent, real camera acquisition/pending-provider stop, small-screen double-font reachability, a large-device layout (conditional on display size), and static reduced-motion rendering. They require a device and are not host test results. TalkBack walkthroughs, nonvisual permission recovery, camera privacy/network inspection, native stop latency, animation frame timing, thermal load and sustained capture remain pending. The in-app motion override is ephemeral; Android's system motion preference is observed while running.

## Repository and next step

Feature branch: `codex/native-session-camera`. The owner authorized meaningful commits and publication of this integrated milestone for review. Publication and current CI results are reported in the pull request; no automatic merge is authorized. All 22 original engineering task IDs remain in place. Partial implementation affects FR-C01/C02/C03/C17/C18/C19/C20 only; none is accepted end to end.

Next engineering work is device validation and fixes within FE-001/CAM-001/SAF-001, before requesting release of any downstream intelligence task. No device is connected. A Windows hypervisor is present, but the emulator's HypervisorPlatform feature is disabled; no OS feature or reboot changes were made. A connected test phone or separately configured supported emulator is the smallest runtime-validation unblocker.

## WM-001 increment

[Evidence-grounded world model](wm-001.md) adds session object hypotheses and immutable dependency-linked assessments for FR-C07/FR-C08/FR-C09, preserving evidence history and all pending acceptance. No guidance or downstream task release.
