#!/usr/bin/env bash
set -euo pipefail

APK="app/build/outputs/apk/debug/app-debug.apk"
DEVICE_APK="/data/local/tmp/m-b-codespace-debug.apk"
ACTIVITY="com.markbruise.codespace/.MainActivity"

echo "Checking APK..."
test -s "$APK"

echo "Waiting for Android device..."
adb wait-for-device

echo "Waiting for Android boot and package manager..."
boot_complete=""
for attempt in $(seq 1 90); do
  boot_complete="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  package_service="$(adb shell service check package 2>/dev/null || true)"
  if [ "$boot_complete" = "1" ] && printf '%s' "$package_service" | grep -q "found"; then
    break
  fi
  sleep 2
done

if [ "$boot_complete" != "1" ]; then
  echo "Android emulator did not finish booting."
  adb devices -l || true
  exit 1
fi

echo "Clearing old Android logs..."
adb logcat -c

echo "Pushing APK without streamed install..."
adb push "$APK" "$DEVICE_APK"

echo "Installing APK through the device package manager..."
adb shell pm install -r "$DEVICE_APK"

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
