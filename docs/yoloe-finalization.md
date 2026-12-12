# DET-001 / INT-001 YOLOE continuation

This development increment remains unaccepted. It adds an optional, hash-pinned YOLOE-26n box-only ONNX graph with 117 ordered labels, RGB normalized centered letterboxing, XYWH decoding and candidate evidence/tracking integration. The existing YOLOX default remains available when YOLOE assets are absent. These labels are a fixed exported vocabulary, not unrestricted open-vocabulary handset recognition.

The accumulated changes also contain fresh-view visibility/count replies, aliases, bounded center-crop retry, warmup and opt-in debug tracing. They do not establish physical identity or authorize task execution. Debug tracing requires a debug build and `log.tag.BesideLive=DEBUG`. Read event tag `4346692` from the Android events buffer. The trace can contain transcripts and object labels. Keep traces local and disable the tag after testing. OCR response text is redacted from playback traces.

## Reused local evidence — 2026-12-12

Existing private logs under `.tools/yoloe-eval/` record:

| Evidence | Actual result |
| --- | --- |
| `vivo-yoloe-instrument.log` | One expanded-label fixture test passed, 9.424 seconds total |
| `vivo-yoloe-metrics.log` | Load 388.845 ms, first sample 980.671 ms; 20 warm samples, p50 261.523 ms, p95 270.970 ms |
| `vivo-integration.log` | Four camera/audio/conversation instrumentation tests passed in 26.135 seconds |
| `vivo-integration-metrics.log` | 65 delivered frames, two detector completions, four busy skips; receipt-to-track 444.983 ms, OCR request 1,114.142 ms |
| `vivo-ui.log` | Five UI tests passed in 13.777 seconds |

These logs predate finalization and do not prove the later r2 behavior. They are reused without rerunning benchmarks. Exploratory host comparisons include misses and failed attempts: `fixed-prompt.log` failed with duplicate session options; `boxes-only.log` failed JSON serialization. Neither is a successful benchmark. Four-image exploration is not a calibrated accuracy study. Historical OCR 1,922.70 ms and UI 83.478 ms emulator p95 misses remain open.

## Finalization review and remaining gates

Review covered tensor layout, geometry mapping, class bounds, source provenance, cancellation/expiry, evidence-backed replies, debug privacy and packaging. The exporter claimed pinned inputs but accepted arbitrary checkpoints/encoders; finalization adds SHA-256 admission before third-party deserialization, with a focused rejection test. No new model benchmark is needed for that change.

The local artifact is `.tools/yoloe-eval/Beside-YOLOE-live-recognition-r2-signed.apk`. Initial sandboxed ADB checks hid the handset. An authorized check outside the sandbox detected Vivo V2315; r2 installed successfully and launched (device update time 2026-12-12 20:29:41, Asia/Calcutta). The connection then dropped before the requested headphones/bottle retest produced diagnostics. Do not describe the earlier successful fixture as r2 acceptance. Review approval and both PR CI workflows remain required before merge. Preserve this work on its remote feature branch while these gates remain open.

PR #32 source `ced7373` passed Foundation run 48988121190 (all four jobs) and the Native UI visuals job. Native UI run 48988121157 failed its handset wrapper despite instrumentation reporting `OK (4 tests)` and iris `OK (1 test)`: the script still required three handset tests and filtered only `System.out`, omitting the renamed `BesideHandsetTest` live metric. The follow-up corrects that exact count and includes both tags. Preserve this failed run; it is a harness defect, not a failed detector test.

The owner approved AGPL-3.0-only for Beside-authored source on 2026-12-12. Public APK redistribution remains prohibited pending third-party compatibility clearance. [License status](../LICENSE-STATUS.md) and [notices](../NOTICE.md) describe the unresolved ML Kit and model/voice asset obligations. No APK, weights, raw media or private book is included in Git. Budget remains ₹0; no paid license, service or model is authorized.
