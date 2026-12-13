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

echo "Collecting editor performance baseline..."
performance_log="$(adb logcat -d -s MBCS_PERF_BASELINE:I '*:S' | grep -F 'MBCS_PERF_BASELINE' || true)"
if [ -z "$performance_log" ]; then
    echo "::error::Editor performance instrumentation produced no MBCS_PERF_BASELINE log output."
    exit 1
fi
printf '%s\n' "$performance_log"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    {
        echo "### Editor performance baseline"
        echo '```text'
        printf '%s\n' "$performance_log"
        echo '```'
    } >> "$GITHUB_STEP_SUMMARY"
fi
