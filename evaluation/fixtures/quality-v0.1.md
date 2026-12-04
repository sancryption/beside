# QLT-001 fixed synthetic fixtures, version 0.1

Defined before first execution, 2026-12-04. Test implementation: [CaptureQualityTest](../../core/src/test/kotlin/com/beside/core/CaptureQualityTest.kt). No real recordings or personal media. These are arithmetic/observability regression fixtures, not calibrated photographic acceptance data or held-out task evaluation.

All planes are 32 x 32 unsigned luminance, coordinates starting at zero. Development policy: `qlt-development-0.1.0`, grid side 64, dark <=32, bright >=223, extreme fraction >=0.85, detail variance <100. Thresholds are experimental and not tuned on handset/task images. All cases must return UNKNOWN for occlusion, framing and evidence sufficiency.

| ID | Generator / interpretation | Expected candidate findings | Analytic metric |
| --- | --- | --- | --- |
| Q01 | Constant 0, dark | MOSTLY_DARK, LOW_SPATIAL_DETAIL | Dark fraction 1 |
| Q02 | Constant 255, bright | MOSTLY_BRIGHT, LOW_SPATIAL_DETAIL | Bright fraction 1 |
| Q03 | `(x+y)%2 == 0 ? 80 : 176`, detailed pattern | None; decision UNKNOWN | Mean 128, detail variance 147456 |
| Q04 | Q03 after periodic 9 x 9 box averaging and integer floor: even 127, odd 128 | LOW_SPATIAL_DETAIL | Detail variance 16 |
| Q05 | Constant 128, untextured surface | LOW_SPATIAL_DETAIL | Detail variance 0 |
| Q06 | Same pixels as Q05, conceptual fully covered lens | LOW_SPATIAL_DETAIL; no occlusion assertion | Identical result to Q05 |
| Q07 | Left 16 columns constant 128; right Q03, conceptual partial cover | None; occlusion UNKNOWN | Global detail cannot certify visible target |
| Q08 | Q03, conceptual target outside image | None; framing UNKNOWN | Same pixels cannot establish target coverage |
| Q09 | Left 16 columns 0; right 255, mixed extremes | None; decision UNKNOWN | Dark/bright fractions each 0.5 |

Report expected-finding agreement over these nine fixed cases, the Q03/Q04 numeric detail values and UNKNOWN coverage. Do not report this as real-world blur/exposure/occlusion/framing accuracy: the conceptual pairs deliberately show missing information. Candidate generation is distinct from evidence rejection/admission. There is no PASS/usable result.

Additional boundary tests cover row/pixel stride, crop offset, buffer position/limit, unsigned conversion, truncation, overflow, malformed policy, bounded samples and cadence/reset. Existing lease and session suites cover expiry, release/error, pause/stop and stale tokens. Camera integration tests must additionally observe quality results and their clearing on stop. Physical-camera runs, task ROI/occlusion/framing fixtures, labelled photo metrics, thresholds/calibration and accessibility remain pending. No collection is authorized by this fixture file.
