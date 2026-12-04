# Beside

**Your world, your way.**

Beside supports the independence, autonomy, and dignity of blind and low-vision individuals. It is a platform brand, with future support for different voices, languages, and interaction preferences.

Its technical foundation is **A Goal-Driven Closed-Loop Assistive Intelligence System**, governed by **Architecture C** and the **Evidence–World–Goal–Task Loop (EWGTL)**: acquire goal-relevant evidence, derive structured world state, authorize bounded assistance, re-observe the result, and verify, recover, reacquire, or abstain.

The initial scope is low-risk, reversible tabletop tasks: packing specified items and sorting labeled items into trays. It excludes navigation, road-crossing authorization, medication decisions, and other high-consequence assistance.

## Project status

Foundation setup only. Architecture C is finalized as the governing design; capabilities, algorithm efficacy, performance targets, and research hypotheses remain unverified until implementation and reproducible evaluation. Android/Kotlin/Gradle, core namespace packages, optional Python backend namespaces, tests and CI are scaffolded. No intelligence behavior is implemented; ARC-001 remains unstarted.

The production boundary is native Android/Kotlin with local core intelligence and optional, consented selected-frame cloud semantics. Final models and inference runtime remain unselected.

## Engineering documents

- [AGENTS.md](AGENTS.md): authoritative contributor instructions and permanent constraints.
- [Source provenance](docs/architecture/SOURCE.md): external-source confidentiality policy and evidence limitations.
- [Repository proposal](docs/planning/repository-structure.md): layout history and boundaries; see the materialized tree below.
- [Engineering backlog](docs/planning/engineering-backlog.md): dependencies and exit gates.
- [ARC-001 execution plan](docs/planning/ARC-001-execution-plan.md): architecture-contract preparation and required decisions.

Read `AGENTS.md` before contributing. Repository creation, commit and private GitHub publication are authorized. ARC-001 and intelligence feature implementation remain unstarted; no final models or project license are selected. The confidential architecture original and complete reproductions must never enter this repository.

See [development commands](docs/development.md), [complete repository tree](docs/repository-tree.md), [contribution guidelines](CONTRIBUTING.md), [license status](LICENSE-STATUS.md) and [risk register](docs/safety/risk-register.md). The static Android screen is only a foundation marker, not an assistive product.
