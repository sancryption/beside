# Perception scheduling

Status: SCH-001 IN_PROGRESS; bounded implementation and synthetic replay, production policy unresolved.

Responsibility: Choose goal-relevant jobs under evidence, compute and privacy budgets.

Boundary: Utility weights and budget contracts are unresolved; no always-on inference loop.

Package: `com.beside.core.scheduler`. `PerceptionSchedulerTest` exercises requirements, utility, budgets, dependencies, cancellation and matched replay. See [SCH-001](../../docs/sch-001.md). No physical instruction, verification, speech or cloud authority.
