# Integrated handset perception

This feasibility increment connects CAM-001, QLT-001, DET-001, OCR-001 and TRK-001 as local development candidates. ARC-001 remains ACTIVE. See FR-C03–C05 and FR-C07 in the [traceability matrix](traceability/requirements.md).

## Camera and admission

- The CameraX back-camera analyzer keeps `KEEP_ONLY_LATEST` and evaluates cropped YUV luma off main at the existing 200 ms cadence. It closes each image through `FrameOwner`. One additional packed color copy is made only for an eligible detector or explicit OCR request. The capture supplies full dimensions, crop, rotation, sensor timestamp and elapsed receipt time. Conversion uses the planes' buffer positions and row/pixel strides, with caps of 524,288 pixels and 1,024 pixels per edge.
- The detector worker has one process-wide reservation and no waiting frame queue. It attempts eligible samples no more often than every 400 ms. A luma rejection candidate skips automatic detection. A diagnostic OCR request can still try a region. Framing, occlusion and evidence sufficiency remain unknown even when no quality finding fires.
- Capture identity includes process, session, generation and sequence. Sensor timestamps order captures within their generation clock domain. Elapsed realtime governs deadlines. The camera lease is 100 ms. Detector admission is capped at 1,500 ms from analyzer receipt through completion, and OCR admission at 4 seconds from button press. These are work budgets. The existing p95 performance targets remain 250 ms quality feedback, 400 ms detector/tracker and 1,500 ms requested OCR.
- Pause, end, permission loss and backgrounding retire the generation. Native work retains its own buffers until it returns. A stalled call occupies the shared reservation while later sessions can still capture and measure quality. Analyzer deliveries, busy and quality skips, and rejection are observable. Camera producer-side drop counts are unavailable through this API.

## Experimental CPU detector configurations

Upstream weights and formats are pinned in the [DET-001 candidate manifest](../data/manifests/det-001-candidates.json). The Android experiment uses ONNX Runtime Android 1.22.0 with the CPU provider and one intra-op and inter-op thread. A session loads only the verified bytes, checks tensor names, element types and shapes, reuses one direct input buffer and closes native input and outputs around each synchronous call. Weights are provisioned in app-private no-backup storage.

| Candidate | Input | Preprocessing | Output |
| --- | --- | --- | --- |
| YOLOX-Nano, diagnostic default | `images [1,3,416,416]` | Rotate crop upright, linear resize, top-left BGR pad 114, raw float32 | `output [1,3549,85]`, grid, objectness × class score |
| NanoDet-Plus-M 320 | `data [1,3,320,320]` | Rotate crop upright, diagonal linear warp with zero border, BGR mean/deviation | `output [1,2125,112]`, class scores and distance distributions |

The existing YUV converter uses BT.601 limited range. The new Kotlin sampler applies floating-point bilinear weights and rounded byte values. Exact rounding parity with OpenCV fixed-point interpolation and handset colorimetry remain open. The shared decoder inverts the resize or warp and then crop and rotation to full, unrotated IMAGE coordinates. Both graph signatures and artifact hashes were inspected locally. Upstream detector code declares Apache-2.0 and Maven declares MIT for the Android runtime. Exact weights redistribution and bundled dependency review remain pending. [YOLOX license](https://github.com/Megvii-BaseDetection/YOLOX/blob/main/LICENSE), [NanoDet license](https://github.com/RangiLyu/nanodet/blob/main/LICENSE), [ONNX Runtime Android POM](https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.pom).

## OCR and tracking

Each diagnostic press requests the center half of the next eligible crop or the top detection on that exact observation. The press supplies local OCR consent. The packed crop and native bitmap have separate ownership. Detector/tracker publication proceeds without waiting for ML Kit, which retains the bitmap until its Task completes. OCR text and uncertainty remain tied to their request. A bounded annotation can affect subsequent association only while its exact detector capture still owns the tracker head and both deadlines are live. Later results remain available as historical diagnostics. Recycled tensor row/class IDs never join different captures. Duplicate, conflicting, partial and unreadable results preserve uncertainty.

Tracking applies high/low-score association, internal constant-velocity prediction and bounded one-to-one matching. A source geometry change invalidates continuity. Apparent camera motion remains unknown, so the live path labels continuity uncertain and withholds predicted boxes. A geometry-invalidated track cannot leak its old prediction on a later frame. The tracker still accepts explicit evidence-linked reassociation in its experiment contract. Live integration supplies no validated reassociation evidence.

## Debug run and validation

1. Install the debug APK and run `python scripts/stage_handset_models.py .tools/handset-models` with ADB on PATH. The script verifies both upstream hashes and provisions the debuggable app with `run-as`.
2. Open **Menu → Development diagnostics** to select an experiment, then start and consent to the camera. Diagnostics show live preview alongside a separate map of unrotated analysis boxes and ROI, labels, raw scores, track states, observation IDs, stage timings, skips and resource state. OCR requires a separate press.
3. Install the debug test APK and run `adb shell am instrument -w -e handsetPerception true -e class com.beside.android.HandsetPerceptionTest com.beside.android.test/androidx.test.runner.AndroidJUnitRunner`. The CI harness uses a procedural checkerboard and the emulator's generated camera. It reports timings and captures the debug screen before requesting any OCR in that screen.

Final model/runtime selection requires comparable handset measurements. Throughput, quality feedback latency, detector/tracker p95, requested OCR p95, camera/inference/iris frame time and jank, accuracy, TalkBack, memory, energy, thermals and thirty-minute stability remain open. Existing camera consent caps a capture at ten minutes, so a thirty-minute uninterrupted experiment requires review of that policy. Preserve the prior emulator misses of 83.478 ms UI p95 and 1,922.70 ms OCR p95 in the [experiment history](../research/experiments/README.md).
