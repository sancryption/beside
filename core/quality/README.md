# Capture quality

Status: QLT-001 initial implementation; ARC-001 open; calibration and device acceptance pending. See [scope and validation](../../docs/qlt-001.md).

Responsibility: Evaluate blur, exposure, occlusion and framing; produce quality/coaching candidates.

Boundary: Do not admit unusable evidence or speak directly to the user.

Package: `com.beside.core.quality`. `CaptureQualityEvaluator` reads a callback-scoped, strided luminance view, emits bounded scalar measurements and at most one coaching candidate, and never returns an accepted/usable decision. Dark/bright coverage and low sampled detail are experimental rejection candidates. Occlusion, task framing and evidence sufficiency remain UNKNOWN. `QualitySampleCadence` bounds sampling without a backlog; the CameraX owner controls release and session admission. No model, OpenCV SDK, evidence ledger, scheduler or output adapter is introduced.
