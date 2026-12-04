# Task orchestration

Status: scaffold only; ARC-001 not started.

Responsibility: Own deterministic task-transition and instruction-candidate boundaries.

Boundary: No unrestricted autonomous agent; instruction delivery never proves success.

Package: `com.beside.core.tasks`. Future tests must cover normal, invalid, stale and cancellation paths relevant to the approved contract.
