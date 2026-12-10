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
package_service=""
for attempt in $(seq 1 150); do
  boot_complete="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  package_service="$(adb shell service check package 2>/dev/null | tr -d '\r' || true)"
  if [ "$boot_complete" = "1" ] && printf '%s\n' "$package_service" | grep -Eq '^Service package: found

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
; then
    break
  fi
  sleep 2
done

if [ "$boot_complete" != "1" ] || ! printf '%s\n' "$package_service" | grep -Eq '^Service package: found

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
; then
  echo "Android emulator or package manager did not finish booting."
  echo "sys.boot_completed=$boot_complete"
  echo "package service: $package_service"
  adb devices -l || true
  adb logcat -d -t 300 | tail -n 150 || true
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
