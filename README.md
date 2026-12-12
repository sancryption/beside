# Beside

**Your world, your way.**

Beside supports the independence, autonomy, and dignity of blind and low-vision individuals. It is a platform brand, with future support for different voices, languages, and interaction preferences.

Its technical foundation is **A Goal-Driven Closed-Loop Assistive Intelligence System**, governed by **Architecture C** and the **Evidence–World–Goal–Task Loop (EWGTL)**: acquire goal-relevant evidence, derive structured world state, authorize bounded assistance, re-observe the result, and verify, recover, reacquire, or abstain.

The initial scope is low-risk, reversible tabletop tasks: packing specified items and sorting labeled items into trays. It excludes navigation, road-crossing authorization, medication decisions, and other high-consequence assistance.

## Project status

Bounded native development is active for FE-001, CAM-001, foundational SAF-001, QLT-001, DET-001 candidate feasibility and OCR-001 local ROI candidates. The application contains the Beside interface, procedural iris, session controls, local CameraX acquisition and experimental scalar capture-quality measurements/candidates. Runtime/device acceptance and quality calibration are pending; no assistive task execution or physical guidance is implemented. ARC-001 remains open. Architecture C capabilities, efficacy and performance targets remain unverified.

The production boundary is native Android/Kotlin with local core intelligence and optional, consented selected-frame cloud semantics. Final detector and benchmark-dependent inference runtime remain unselected; OCR uses the approved ML Kit direction with an initial bundled Latin adapter.

## Engineering documents

- [AGENTS.md](AGENTS.md): authoritative contributor instructions and permanent constraints.
- [Source provenance](docs/architecture/SOURCE.md): external-source confidentiality policy and evidence limitations.
- [Repository proposal](docs/planning/repository-structure.md): layout history and boundaries; see the materialized tree below.
- [Engineering backlog](docs/planning/engineering-backlog.md): dependencies and exit gates.
- [ARC-001 execution plan](docs/planning/ARC-001-execution-plan.md): architecture-contract preparation and required decisions.

Read `AGENTS.md` before contributing. The owner released these initial implementation tasks and then QLT-001 after integrating PR #13 as the development baseline. DET-001 now adds a native candidate adapter and real host model benchmarks; OCR-001 adds actual local ML Kit recognition through a bounded callable ROI adapter; remaining downstream intelligence is unreleased. Beside source is licensed under [AGPL-3.0-only](LICENSE). The confidential architecture original and complete reproductions must never enter this repository.

The [handset perception feasibility increment](docs/handset-perception.md) integrates CameraX, luma quality, two provisional Android detector configurations, temporal tracking and explicit ROI OCR as development candidates. Physical handset acceptance and final model/runtime selection remain pending.

[SPA-001](docs/spa-001.md) adds capture-scoped IMAGE relations and a TABLE geometry foundation exercised on synthetic planar fixtures.

See [current increment](docs/development-increment.md), [approved design](docs/design/DESIGN.md), [development commands](docs/development.md), [complete repository tree](docs/repository-tree.md), [contribution guidelines](CONTRIBUTING.md), [license status](LICENSE-STATUS.md) and [risk register](docs/safety/risk-register.md). This capture shell does not yet provide assistive task execution.
