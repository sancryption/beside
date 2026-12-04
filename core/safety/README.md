# Safety and communication authorization

Status: scaffold only; ARC-001 not started.

Responsibility: Own prohibited-task and final communication authorization boundaries.

Boundary: No upstream component may bypass the gate; policy tests are not real-world safety proof.

Package: `com.beside.core.safety`. Future tests must cover normal, invalid, stale and cancellation paths relevant to the approved contract.
