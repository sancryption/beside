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
adb logcat -d -s System.out:I '*:S' | awk '/HANDSET_BENCH|HANDSET_LIVE/ {print}' >"$output/handset-measurements.txt"
adb shell dumpsys gfxinfo com.beside.android >"$output/handset-gfxinfo.txt"
if adb shell run-as com.beside.android test -f files/handset-diagnostics.png; then
  adb exec-out run-as com.beside.android cat files/handset-diagnostics.png >"$output/handset-diagnostics.png"
fi
cat "$output/handset-measurements.txt" "$output/handset-instrumentation.txt"
test "$status" -eq 0
grep -Eq 'OK \(3 tests\)' "$output/handset-instrumentation.txt"
