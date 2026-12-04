# Core intelligence boundaries

One Kotlin/JVM Gradle project contains logical areas in separate conventional source roots. This keeps Android and provider SDKs out of domain code without creating a service or Gradle project for every concept. Each area has a package namespace and ownership documentation. The released implementation contains synchronous frame ownership, deterministic capture/session boundaries and experimental capture-quality measurements/candidates. Canonical evidence schemas and downstream intelligence behavior remain unimplemented.

Future flow is contracts/perception candidates -> evidence normalization -> derived world state -> goals/scheduling/tasks -> verification/recovery/intervention -> safety authorization. Runtime dependency rules and types remain ARC-001 outputs. Recovery and privacy are explicit logical areas supporting existing responsibilities, not new architectural mechanisms.
