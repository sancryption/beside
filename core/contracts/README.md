# Canonical types and events

Status: production scaffold only; ARC-001 draft specifications exist in [contract review](../../docs/architecture/ARC-001-lifecycle-review.md). No canonical contract freeze or runtime implementation is accepted.

Responsibility: shared versioned records/events with explicit owners, units, provenance and cancellation. Package: `com.beside.core.contracts`. Proposed schemas remain documentation artifacts pending review.

The released CAM-001 shell adds an implementation-local `FrameOwner`: one synchronous bounded lease, monotonic admission deadline and exactly-once underlying release invocation. It does not freeze canonical evidence/event schemas or support async/multi-reader fan-out. The latter remains unreleased until real consumers and reviewed contracts exist.
