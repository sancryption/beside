# Android application scaffold

Native Kotlin/Compose application with a static, labeled foundation screen. It requests no permissions and has no capture, audio, networking, goals or assistance. This is not FE-001 completion or an accessibility-validated assistive UI.

The conventional source root is `src/main/kotlin/com/beside/android/`; package areas are accessibility, audio, camera, session and ui. They represent the logical platform areas in the original layout proposal. Domain code is in `:core`; Python remains outside the app.

JDK 17, SDK/platform 35 and build tools 35.0.0 are build prerequisites. `com.beside.android`, minSdk 26, compile/target 35 and version 0.0.1-foundation are editable scaffold defaults, not release/device-support promises or a reserved distribution identity. No release signing or Play publishing is configured. Tooling choices are recorded in `docs/development.md`.
