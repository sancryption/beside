# Object detection

Status: scaffold only; ARC-001 not started.

Responsibility: Adapt benchmarked local detectors into candidate observations.

Boundary: No model is selected; candidate detections never mutate authoritative state.

Package: `com.beside.core.detection`. Future tests must cover normal, invalid, stale and cancellation paths relevant to the approved contract.
