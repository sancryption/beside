# Android session

Reserved package: `com.beside.android.session`.

The released capture shell currently wires permission, consent and foreground lifecycle in `MainActivity`, with deterministic state in `core/safety/SessionBoundary`. This package remains reserved for later adapter extraction; no domain task orchestrator is implemented. ARC-001 remains open.
