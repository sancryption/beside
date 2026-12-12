#!/usr/bin/env bash
set -euo pipefail
output="${RUNNER_TEMP:?}/ui-validation"
mkdir -p "$output"
python scripts/stage_handset_models.py "$RUNNER_TEMP/beside-models"
adb logcat -c
adb shell dumpsys gfxinfo com.beside.android reset >/dev/null
status=0
timeout 240s adb shell am instrument -w -e timeout_msec 90000 -e handsetPerception true \
  -e class com.beside.android.HandsetPerceptionTest com.beside.android.test/androidx.test.runner.AndroidJUnitRunner \
  >"$output/handset-instrumentation.txt" || status=$?
iris_status=0
timeout 120s adb shell am instrument -w -e timeout_msec 70000 -e handsetPerception true \
  -e class com.beside.android.HandsetIrisWorkloadTest com.beside.android.test/androidx.test.runner.AndroidJUnitRunner \
  >"$output/handset-iris-instrumentation.txt" || iris_status=$?
adb logcat -d -s System.out:I BesideHandsetTest:I '*:S' | awk '/HANDSET_BENCH|HANDSET_LIVE|HANDSET_IRIS|HANDSET_OCR_EXPIRED|SPA_LIVE|EVI_LIVE|WM_LIVE/ {print}' >"$output/handset-measurements.txt"
adb shell dumpsys gfxinfo com.beside.android >"$output/handset-gfxinfo.txt"
for screenshot in handset-diagnostics.png handset-candidate-map.png; do
  if adb shell run-as com.beside.android test -f "files/$screenshot"; then
    adb exec-out run-as com.beside.android cat "files/$screenshot" >"$output/$screenshot"
  fi
done
cat "$output/handset-measurements.txt" "$output/handset-instrumentation.txt" "$output/handset-iris-instrumentation.txt"
test "$status" -eq 0
test "$iris_status" -eq 0
grep -Eq 'OK \(4 tests\)' "$output/handset-instrumentation.txt"
grep -Eq 'OK \(1 test\)' "$output/handset-iris-instrumentation.txt"
