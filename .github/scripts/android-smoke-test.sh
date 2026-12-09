#!/usr/bin/env bash
set -euo pipefail

APK="app/build/outputs/apk/debug/app-debug.apk"
ACTIVITY="com.markbruise.codespace/.MainActivity"

echo "Checking APK..."
test -f "$APK"

echo "Installing M-B CodeSpace Studio..."
adb install -r "$APK"

echo "Clearing old Android logs..."
adb logcat -c

echo "Launching MainActivity..."
adb shell am start -W -n "$ACTIVITY"

echo "Waiting for startup..."
sleep 10

echo "Reading Android crash log..."
logcat_output="$(adb logcat -d -t 2000)"
crash_log="$(printf '%s\n' "$logcat_output" | grep -F "FATAL EXCEPTION" || true)"

if [ -n "$crash_log" ]; then
  echo "Application crash detected. Last 250 Android log lines follow:"
  printf '%s\n' "$logcat_output" | tail -n 250
  echo "Application crashed during startup."
  exit 1
fi

echo "Verifying MainActivity is present..."
adb shell dumpsys activity activities | grep -F "$ACTIVITY"

echo "M-B CodeSpace Studio smoke test PASSED."
