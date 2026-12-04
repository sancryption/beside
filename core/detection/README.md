# Object detection

Status: DET-001 IN_PROGRESS; canonical contracts, production runtime selection and handset acceptance remain pending. ARC-001 is ACTIVE.

Responsibility: bounded native YOLOX grid and NanoDet-Plus DFL decoding, explicit model provenance, IMAGE mapping, class-aware NMS and cancellation/deadline checks. The synchronous runtime boundary is implemented; actual inference experiments use the isolated host harness. Android model loading/camera worker integration is pending.

Boundary: No model is selected; candidate detections never mutate authoritative state.

Package: `com.beside.core.detection`. See [scope and evidence](../../docs/det-001.md). JVM tests exercise analytic decoding, ambiguous labels, caps, malformed tensors, failed runtime, expiry and cancellation. Host tests cover preprocessing and matching arithmetic. These are not real-image accuracy or device acceptance.
