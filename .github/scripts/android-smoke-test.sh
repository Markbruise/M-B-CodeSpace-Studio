#!/usr/bin/env bash
set -eu

echo "Installing M-B CodeSpace Studio..."
adb install -r app/build/outputs/apk/debug/app-debug.apk

echo "Clearing previous Android logs..."
adb logcat -c

echo "Launching application..."
adb shell am start -W -n com.markbruise.codespace/.MainActivity

echo "Waiting for startup..."
sleep 10

echo "Checking for application crashes..."
crash_log="$(adb logcat -d -t 2000 | grep -A 40 -m 1 -F 'FATAL EXCEPTION' || true)"

if [ -n "$crash_log" ]; then
    echo "Application crashed during startup (full exception excerpt):"
    printf '%s\n' "$crash_log"
    exit 1
fi

echo "Checking MainActivity..."
adb shell dumpsys activity activities | grep -F 'com.markbruise.codespace/.MainActivity'

echo "M-B CodeSpace Studio startup smoke test PASSED."

echo "Running Android instrumentation tests on this API level..."
./gradlew --no-daemon connectedDebugAndroidTest --stacktrace

echo "M-B CodeSpace Studio startup and instrumentation tests PASSED."
