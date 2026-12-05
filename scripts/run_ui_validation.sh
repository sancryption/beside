#!/usr/bin/env bash
# Real app captures on a fresh emulator. No physical scene, OCR text or full logcat artifact.
set -euo pipefail
output="${RUNNER_TEMP:?}/ui-validation"
mkdir -p "$output"
trap 'adb exec-out screencap -p > "$output/final-state.png"; adb logcat -d -s System.out:I "*:S" | awk "/UI_FRAME|IRIS_PIXELS/ {print}" > "$output/measurements.txt"' EXIT
adb shell settings put global animator_duration_scale 1
adb shell settings put system font_scale 1.0
adb shell wm size 1080x1920
adb shell wm density 420
adb logcat -c
./gradlew --no-daemon --max-workers=2 :apps:android:installDebug :apps:android:installDebugAndroidTest
adb shell am force-stop com.beside.android
adb shell am start -W -n com.beside.android/.MainActivity
sleep 2
adb exec-out screencap -p > "$output/main-screen.png"
# Separate bounded processes identify the failing check and preserve captures on timeout.
for spec in 'VisualValidationTest:1:90' 'IrisRenderingTest:1:90' 'SessionScreenTest:5:240'; do
  IFS=: read -r test_class count seconds <<< "$spec"
  if ! timeout "$seconds" adb shell am instrument -w -e timeout_msec 60000 -e class "com.beside.android.$test_class" com.beside.android.test/androidx.test.runner.AndroidJUnitRunner > "$output/$test_class.txt"; then
    cat "$output/$test_class.txt"; exit 1
  fi
  if ! grep -Eq "OK \\($count tests?\\)" "$output/$test_class.txt"; then cat "$output/$test_class.txt"; exit 1; fi
  cat "$output/$test_class.txt"
done
adb pull /sdcard/Android/data/com.beside.android/files/ui-validation/main-screen.png "$output/main-screen-instrumented.png"
# Compact display and enlarged fonts: actual native layout, with existing controls exercised again.
adb shell settings put system font_scale 1.6
adb shell wm size 720x1280
adb shell wm density 320
adb shell am force-stop com.beside.android
timeout 240s adb shell am instrument -w -e timeout_msec 60000 -e class com.beside.android.SessionScreenTest com.beside.android.test/androidx.test.runner.AndroidJUnitRunner > "$output/large-font-tests.txt"
if ! grep -Eq 'OK \(5 tests\)' "$output/large-font-tests.txt"; then cat "$output/large-font-tests.txt"; exit 1; fi
adb pull /sdcard/Android/data/com.beside.android/files/ui-validation "$output/instrumented"
adb shell am start -W -n com.beside.android/.MainActivity
sleep 2
adb exec-out screencap -p > "$output/compact-large-font.png"
adb shell settings put system font_scale 1.0
adb shell wm size 1200x2400
adb shell wm density 420
adb shell am force-stop com.beside.android
adb shell am start -W -n com.beside.android/.MainActivity
sleep 2
adb exec-out screencap -p > "$output/tall-screen.png"
adb shell getprop ro.build.version.sdk >> "$output/measurements.txt"
adb shell getprop ro.product.cpu.abi >> "$output/measurements.txt"
cat "$output/measurements.txt"

# Record the idle default-display preview after collecting the instrumentation results.
adb shell wm size 1080x1920
adb shell wm density 420
adb shell am force-stop com.beside.android
adb shell am start -W -n com.beside.android/.MainActivity
sleep 2
adb shell dumpsys gfxinfo com.beside.android reset > /dev/null
adb shell screenrecord --time-limit 6 /sdcard/beside-iris.mp4
adb pull /sdcard/beside-iris.mp4 "$output/iris-animation.mp4"
adb shell rm /sdcard/beside-iris.mp4
adb shell dumpsys gfxinfo com.beside.android > "$output/gfxinfo.txt"
