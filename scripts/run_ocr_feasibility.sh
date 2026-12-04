#!/usr/bin/env bash
# Real SDK, synthetic in-memory labels only. No camera, screenshot, media or full logcat artifact.
set -euo pipefail
adb logcat -c
./gradlew --no-daemon --max-workers=2 :apps:android:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.beside.android.MlKitRoiOcrTest'
ocr_report="${RUNNER_TEMP:?}/ocr-feasibility.txt"
adb logcat -d -s System.out:I '*:S' | awk '/OCR_FEASIBILITY/ {print}' > "$ocr_report"
test -s "$ocr_report"
cat "$ocr_report"
adb shell getprop ro.build.version.sdk
adb shell getprop ro.product.cpu.abi
adb shell getprop ro.product.model
"$ANDROID_HOME/build-tools/35.0.0/aapt" dump permissions apps/android/build/outputs/apk/debug/android-debug.apk
