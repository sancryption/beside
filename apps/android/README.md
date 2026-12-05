# Native Android capture shell

Native Kotlin/Compose Beside screen, procedural iris, accessible session controls and session-scoped CameraX capture and preview. Capture follows explicit local consent. The app can process camera observations with the experimental ONNX Runtime detector and candidate tracker after debug model provisioning. Debug diagnostics can request local ML Kit OCR on a bounded region. The initial implementation and device acceptance history are in the [capture report](../../docs/development-increment.md), with provisioning and the current pipeline in the [handset perception report](../../docs/handset-perception.md).

The conventional source root is `src/main/kotlin/com/beside/android/`; package areas are accessibility, audio, camera, session and ui. They represent the logical platform areas in the original layout proposal. Domain code is in `:core`; Python remains outside the app.

JDK 17, SDK/platform 35 and build tools 35.0.0 are build prerequisites. `com.beside.android`, minSdk 26 and compile/target 35 remain development defaults, not release/device-support promises or a reserved distribution identity. No release signing or Play publishing is configured. Version `0.1.0-capture-dev` has bounded experimental capture policy. Tooling choices are recorded in `docs/development.md`.
