# Native Android capture shell

Native Kotlin/Compose Beside screen, reusable procedural iris, accessible session controls and session-scoped CameraX capture/preview. Requests camera permission only after explicit local consent. No microphone, networking, goals, models or physical assistance. This is initial FE-001/CAM-001/SAF-001 development, with device acceptance pending. See [implementation and validation](../../docs/development-increment.md).

The conventional source root is `src/main/kotlin/com/beside/android/`; package areas are accessibility, audio, camera, session and ui. They represent the logical platform areas in the original layout proposal. Domain code is in `:core`; Python remains outside the app.

JDK 17, SDK/platform 35 and build tools 35.0.0 are build prerequisites. `com.beside.android`, minSdk 26 and compile/target 35 remain development defaults, not release/device-support promises or a reserved distribution identity. No release signing or Play publishing is configured. Version `0.1.0-capture-dev` has bounded experimental capture policy. Tooling choices are recorded in `docs/development.md`.
