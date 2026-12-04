# Frame lease and transient-resource contract

Status: [PROPOSED] CAM-001 boundary specification under ARC-D06; no camera code or media collection. Resource ownership is separate from event/record lifetime.

## Ownership and multiple readers

SensorHub is the sole physical resource owner. An incoming CameraX image is either rejected and closed immediately or wrapped in one resource entry with observation ID, capture time/domain, hard epoch, ownership state and bounded outstanding readers. FrameAvailable carries a PROCESS_ONLY read-only lease descriptor, not pixels, an externally serializable path or a shared authority to close the image.

One broker-owned scheduling lease exists until fan-out decision. Before handing access to any consumer, broker atomically reserves a distinct consumer lease ID in a bounded reader set. Each consumer can read immutable pixels/metadata only while its own lease is OPEN. References are not copied to another consumer: explicit fork/reserve creates a separate lease or is rejected when reader/resource budget reached. Scheduler usually handles metadata and need not hold pixels. Async detector/OCR/tracker must retain its lease until the native operation actually stops reading, including callback completion/error. Return of an async launch function is not end of pixel access.

If SDK cannot safely support shared readers/plane lifetimes, use a bounded immutable copied buffer per approved fan-out plan and close the original once copying completes. Both original and each owned copy have separate release accounting; no unbounded copies or default retention. Copy-vs-direct access is an adapter choice that must declare thread/SDK constraints and be measured; no inference library is chosen.

## State and release protocol

Resource states: OPEN -> DRAINING -> CLOSED; each consumer lease OPEN -> RELEASED. Broker transitions DRAINING when scheduling is complete, frame superseded, scope revoked, cancellation or deadline. No new lease/fork/read starts in DRAINING. Existing reads must acknowledge actual exit; cancellation alone does not make native readers disappear. A lease released before async read completion is a contract violation.

Each consumer uses a finally/error/cancellation completion path calling release(lease_id). Broker atomically removes that ID exactly once. A duplicate release is idempotent diagnostic, cannot decrement below zero or close someone else's resource. Unknown/foreign lease release is rejected. Last reader exit plus broker scheduling lease release permits the sole owner to atomically claim CLOSED and invoke underlying close/deallocation once. If close throws, mark RELEASE_FAILED and quarantine the resource/session; never invoke potentially unsafe close again as a blind retry. Exactly-once means one underlying release invocation under broker ownership, not an unprovable guarantee that the OS freed memory successfully.

Late callback after release cannot access the handle; registered callback result may carry copied typed candidate data only. Reference count and ownership transitions must be atomic/serialized; arbitrary consumers never invoke CameraX close. Cancellation races with reserve/read/release have one linearization point per resource. In-flight reads hold memory until exit; cleanup cannot mark erasure complete while readers can still access it.

## Latest-frame and cancellation

KEEP_ONLY_LATEST applies at capture queue: one latest unassigned frame slot, overwritten frames released. Explicitly assigned bounded jobs may finish on their selected frame under deadline if not cancelled/superseded; a newer frame is not automatically a revocation of every selected observation. Pending duplicate/obsolete jobs may be cancelled by scheduler policy, with lease cleanup. No accumulating capture backlog into delayed guidance.

Hard stop/revocation/pause blocks new acquisition and all handle reads, requests native cancellation, drains tracked readers, releases each once, clears transient buffers and reports cleanup status. If native read cannot be stopped, disable capture/output and quarantine until it exits; a finite cleanup deadline raises a latched fault, not forced deallocation/use-after-free or a false 'erased' report. No new session while previous raw readers/resources remain unsafe. App/process crash behavior and platform guarantees require privacy/resource review; a managed-memory buffer cannot promise secure overwrite beyond actual platform support.

## Interface outcomes and planned checks

acquire/fork -> Lease or CANCELLED/EXPIRED/RESOURCE_LIMIT/INVALID_CONTEXT; read -> scoped immutable access or revoked; release -> RELEASED/ALREADY_RELEASED/FOREIGN_LEASE; drain -> COMPLETE or CLEANUP_FAULT. Every path is inspectable without raw data logging. Budget values/read timeout and close-failure platform handling remain unresolved policies. Test multi-reader finish orders, duplicate release, native async callback after cancellation, launch throws, copy failure, fork-vs-drain, last release-vs-cancel and close throw. Planned checks LC-07/08; no tests or release guarantees have been measured.
