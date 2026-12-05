# Development setup and validation limits

FE-001, CAM-001, foundational SAF-001, QLT-001, DET-001 candidate development and OCR-001 local ROI development are released; ARC-001 remains open. See [capture baseline](development-increment.md) and [quality scope and validation](qlt-001.md). The backend still contains namespace packages only. DET-001 adds native candidate tensor decoding and isolated host ONNX experiments; Android model loading/camera inference is pending. OCR-001 adds a real bundled ML Kit Latin adapter, with ROI extraction and candidate-only text/association semantics; device accuracy/performance remain pending. TRK-001 adds a bounded session candidate tracker with deterministic synthetic experiments; see [TRK-001](trk-001.md). There is no semantic endpoint, ledger, scheduler, verifier or physical guidance. See [OCR-001](ocr-001.md). See [DET-001 scope and validation](det-001.md).

## Toolchain defaults

Use JDK 17, Gradle Wrapper 8.11.1, AGP 8.9.2, Kotlin/Compose compiler 2.2.20, SDK 35/build tools 35.0.0, AndroidX Activity 1.10.1 and Compose BOM 2025.05.01. These conservative pinned build defaults are not final perception-stack or supported-device selections. Kotlin 2.2.20's documented compatibility covers this Gradle/AGP pair. Python checks use stdlib on 3.11+; optional backend declarations are not installed by CI.

References: [AGP compatibility](https://developer.android.com/build/releases/agp-8-9-0-release-notes), [Kotlin Gradle compatibility](https://kotlinlang.org/docs/gradle-configure-project.html), [Compose plugin](https://developer.android.com/develop/ui/compose/compiler), [Gradle Wrapper verification](https://docs.gradle.org/current/userguide/gradle_wrapper.html). Pinning an older compatible release is not a claim it is the latest or free of vulnerabilities; dependency updates need review.

The namespace/application ID `com.beside.android`, minSdk 26 and SDK 35 are scaffold defaults only. Verify device compatibility and current release policy before distribution. No benchmark-selected detector runtime/final detector, cloud provider, storage encryption mechanism, release signing or project license is selected. OCR uses the authorized bundled ML Kit Latin direction; this is not OCR accuracy or language/device acceptance.

## Commands

From the root, with Python 3.11+:

```sh
python scripts/check_repository.py
python -m unittest discover -s tests/unit -p 'test_*.py'
python scripts/repository_tree.py --check
```

With JDK/Android SDK configured via local environment or ignored `local.properties`:

```sh
./gradlew :core:check :apps:android:testDebugUnitTest :apps:android:lintDebug :apps:android:assembleDebug :apps:android:assembleDebugAndroidTest
```

Windows uses `gradlew.bat`. The wrapper downloads only build tooling/dependencies, not ML models. It includes an upstream SHA-256 pin. Local Java/Android tools may be absent; report that limitation rather than claiming an Android build passed. Foundation GitHub Actions defines repository and Android checks; successful configuration is not a successful run, and no-source domain test tasks validate no intelligence functionality.

## Foundation decisions

Use two Gradle projects (`:apps:android`, `:core`) with documented logical areas, conventional Kotlin packages and Python src layout. This avoids unnecessary build-module proliferation. Recovery/privacy areas expose existing responsibilities. No domain types or numerical policy constants are frozen. `docs/adr/` contains a template/index only; C01–C12 expansion stays in ARC-001. No new license is granted. The confidential architecture source stays external.
