# Temporal processing

Status: scaffold only; ARC-001 not started.

Responsibility: Own time-domain utilities and predicate-freshness/invalidation policy boundaries.

Boundary: Clock, decay and threshold contracts are pending; scores are not truth probabilities.

Package: `com.beside.core.temporal`. Future tests must cover normal, invalid, stale and cancellation paths relevant to the approved contract.
