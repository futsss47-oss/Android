#!/usr/bin/env bash
set -euo pipefail

app=com.example.aiphoneassistant
service="$app/.PhoneAccessibilityService"
timeout 70s adb install -t debug/app-debug.apk
timeout 40s adb install -t instrument/app-debug-androidTest.apk
old_services="$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')"
old_enabled="$(adb shell settings get secure accessibility_enabled | tr -d '\r')"
restore() {
  if [[ "$old_services" == "null" ]]; then adb shell settings delete secure enabled_accessibility_services >/dev/null
  else adb shell settings put secure enabled_accessibility_services "$old_services"; fi
  if [[ "$old_enabled" == "null" ]]; then adb shell settings delete secure accessibility_enabled >/dev/null
  else adb shell settings put secure accessibility_enabled "$old_enabled"; fi
}
trap restore EXIT
adb shell settings put secure enabled_accessibility_services "$service"
adb shell settings put secure accessibility_enabled 1
if ! timeout 120s adb shell am instrument -w -e replay screen "$app.test/$app.GigaAmInstrument" | tee /tmp/aipa-screen-replay.log ||
   ! grep -Fq 'UI_REPLAY_OK:' /tmp/aipa-screen-replay.log; then
  adb logcat -d -b crash -b main -b system -s AndroidRuntime:E ActivityTaskManager:I ReplayFixture:I | tail -180 >&2 || true
  exit 1
fi
