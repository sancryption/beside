# Android camera

Reserved package: `com.beside.android.camera`.

`SessionCamera` implements the released local capture shell: CameraX KEEP_ONLY_LATEST, bounded synchronous frame leases, sole physical release, generation checks and opt-in preview. QLT-001 adds bounded cropped-Y measurements and experimental quality candidates in the same reader, sampled without a backlog. Scalar diagnostics are cleared on stop; no recognition, evidence admission or guidance is implemented. See [capture baseline](../../../../../../../../../docs/development-increment.md) and [quality boundaries and validation](../../../../../../../../../docs/qlt-001.md). Device acceptance remains pending.
