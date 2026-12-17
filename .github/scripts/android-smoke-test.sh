#!/usr/bin/env bash
set -eu

APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
AAPT="$ANDROID_HOME/build-tools/36.0.0/aapt"
APP_ID="$("$AAPT" dump badging "$APK_PATH" | awk -F"'" '/^package: name=/{print $2; exit}')"

if [ -z "$APP_ID" ]; then
    echo "::error::Could not read the application ID from the built APK."
    exit 1
fi

echo "Installing M-B CodeSpace Studio test build ($APP_ID)..."
adb install -r "$APK_PATH"

echo "Clearing previous Android logs..."
adb logcat -c

echo "Discovering launcher activity..."
LAUNCHER_ACTIVITY="$("$AAPT" dump badging "$APK_PATH" | sed -n "s/^launchable-activity: name='\\([^']*\\)'.*/\\1/p" | head -n 1)"
if [ -z "$LAUNCHER_ACTIVITY" ]; then
    echo "::error::Could not discover the APK launcher activity."
    exit 1
fi

echo "Launching application ($LAUNCHER_ACTIVITY)..."
adb shell am start -W -n "$APP_ID/$LAUNCHER_ACTIVITY"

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
adb shell dumpsys activity activities | grep -F "$LAUNCHER_ACTIVITY"

echo "M-B CodeSpace Studio startup smoke test PASSED."

echo "Preparing a clean install for Android instrumentation..."
# Remove only this build's app and test packages. Never uninstall the user's
# production package while validating a side-by-side debug installation.
adb uninstall "$APP_ID" >/dev/null 2>&1 || true
adb uninstall "$APP_ID.test" >/dev/null 2>&1 || true

echo "Installing the app and instrumentation APKs..."
./gradlew --no-daemon :app:installDebug :app:installDebugAndroidTest --stacktrace

echo "Discovering the installed instrumentation runner..."
instrumentation_component="$(adb shell pm list instrumentation | tr -d '\r' | grep -F "target=$APP_ID" | head -n 1 | awk '{sub(/^instrumentation:/, ""); sub(/ .*/, ""); print}')"
if [ -z "$instrumentation_component" ]; then
    echo "::error::Could not discover the app instrumentation runner."
    adb shell pm list instrumentation
    exit 1
fi
run_navigation_regression() {
    local test_method="$1"
    echo "Running AI Studio / Extensions navigation regression: $test_method..."
    local output
    output="$(adb shell am instrument -w -r -e class "com.markbruise.codespace.StudioNavigationTest#$test_method" "$instrumentation_component" 2>&1)" || {
        printf '%s\\n' "$output"
        return 1
    }
    printf '%s\\n' "$output"
    if printf '%s\\n' "$output" | grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_CODE: -[2-9][0-9]*'; then
        echo "::error::Navigation regression failed: $test_method."
        return 1
    fi
    if ! printf '%s\\n' "$output" | grep -Eq 'OK \\([1-9][0-9]* tests?\\)'; then
        echo "::error::Navigation regression did not report a successful JUnit summary: $test_method."
        return 1
    fi
}

run_navigation_regression "aiStudioNavigationOpensAndRendersWithoutCrashing"
run_navigation_regression "extensionManagementIsReachableAndRejectsInsecureMarketplaceUrls"

echo "Running the isolated editor performance instrumentation test..."
instrumentation_output="$(adb shell am instrument -w -r -e class com.markbruise.codespace.EditorPerformanceBaselineTest "$instrumentation_component" 2>&1)" || {
    printf '%s\n' "$instrumentation_output"
    exit 1
}
printf '%s\n' "$instrumentation_output"
if printf '%s\n' "$instrumentation_output" | grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_CODE: -[2-9][0-9]*'; then
    echo "::error::Editor performance instrumentation reported a failure."
    exit 1
fi
if ! printf '%s\n' "$instrumentation_output" | grep -Eq 'OK \([1-9][0-9]* tests?\)'; then
    echo "::error::Editor performance test did not report an explicit successful JUnit summary."
    exit 1
fi

echo "Editor performance instrumentation PASSED."

echo "Running secure execution service instrumentation tests..."
secure_execution_output="$(adb shell am instrument -w -r -e class com.markbruise.codespace.SecureExecutionInstrumentationTest "$instrumentation_component" 2>&1)" || {
    printf '%s\n' "$secure_execution_output"
    exit 1
}
printf '%s\n' "$secure_execution_output"
if printf '%s\n' "$secure_execution_output" | grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_CODE: -[2-9][0-9]*'; then
    echo "::error::Secure execution instrumentation reported a failure."
    exit 1
fi
if ! printf '%s\n' "$secure_execution_output" | grep -Eq 'OK \([1-9][0-9]* tests?\)'; then
    echo "::error::Secure execution instrumentation did not report an explicit successful JUnit summary."
    exit 1
fi

echo "Secure execution service instrumentation PASSED."

echo "Collecting editor performance baseline..."
performance_log="$(adb logcat -d -s MBCS_PERF_BASELINE:I '*:S' | grep -F 'MBCS_PERF_BASELINE' || true)"
adaptive_performance_log="$(adb logcat -d -s MBCS_PERF_ADAPTIVE:I '*:S' | grep -F 'MBCS_PERF_ADAPTIVE' || true)"
if [ -z "$performance_log" ]; then
    echo "::error::Editor performance instrumentation produced no MBCS_PERF_BASELINE log output."
    exit 1
fi
printf '%s\n' "$performance_log"
if [ -n "$adaptive_performance_log" ]; then
  printf '%s\n' "$adaptive_performance_log"
fi
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    {
        echo "### Editor performance baseline"
        printf '%s\n' "$performance_log"
        if [ -n "$adaptive_performance_log" ]; then
          printf '%s\n' "$adaptive_performance_log"
        fi
    } >> "$GITHUB_STEP_SUMMARY"
fi
