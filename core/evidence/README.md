# Evidence ledger

Status: EVI-001 IN_PROGRESS. See the [implementation and validation report](../../docs/evi-001.md).

Responsibility: Normalize candidate observations and append provenance-bearing evidence.

Boundary: Process-local, session-owned history with explicit draft compatibility, expiry and deletion. World-state derivation and durable storage remain separate.

Package: `com.beside.core.evidence`. Run `:core:test --tests '*EvidenceLedger*'` for deterministic scenarios and the synthetic JVM workload.
