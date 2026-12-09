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

echo "Checking for fatal application crashes..."
crash_log="$(adb logcat -d -t 2000 | grep -F "FATAL EXCEPTION" || true)"
if [ -n "$crash_log" ]; then
  printf '%s\n' "$crash_log"
  echo "Application crashed during startup."
  exit 1
fi

echo "Verifying MainActivity is present..."
adb shell dumpsys activity activities | grep -F "$ACTIVITY"

echo "M-B CodeSpace Studio smoke test PASSED."
