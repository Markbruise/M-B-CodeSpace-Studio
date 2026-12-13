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

echo "Preparing a clean install for Android instrumentation..."
# The startup smoke install and Gradle's test install can use different signing
# contexts. Remove both packages so PackageManager cannot reject an update.
adb uninstall com.markbruise.codespace >/dev/null 2>&1 || true
adb uninstall com.markbruise.codespace.test >/dev/null 2>&1 || true

echo "Installing the app and instrumentation APKs..."
./gradlew --no-daemon :app:installDebug :app:installDebugAndroidTest --stacktrace

echo "Discovering the installed instrumentation runner..."
instrumentation_component="$(adb shell pm list instrumentation | tr -d '\r' | sed -n 's/^instrumentation:\([^ ]*\).*target=com.markbruise.codespace.*/\1/p' | head -n 1)"
if [ -z "$instrumentation_component" ]; then
    echo "::error::Could not discover the app instrumentation runner."
    adb shell pm list instrumentation
    exit 1
fi
echo "Running $instrumentation_component directly (avoids the API 21 Gradle output collector bug)..."
instrumentation_output="$(adb shell am instrument -w -r "$instrumentation_component" 2>&1)" || {
    printf '%s\n' "$instrumentation_output"
    exit 1
}
printf '%s\n' "$instrumentation_output"
# AndroidJUnitRunner reports -1 when any test fails. Require an explicit
# successful JUnit summary and reject every non-zero instrumentation code.
if printf '%s\n' "$instrumentation_output" | grep -Eq 'INSTRUMENTATION_CODE: -[1-9][0-9]*'; then
    echo "::error::Android instrumentation reported a failure."
    exit 1
fi
if ! printf '%s\n' "$instrumentation_output" | grep -Eq 'OK \([0-9]+ tests?\)'; then
    echo "::error::Instrumentation runner did not report an explicit successful JUnit summary."
    exit 1
fi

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
