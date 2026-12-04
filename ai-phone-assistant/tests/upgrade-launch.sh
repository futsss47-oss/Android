#!/usr/bin/env bash
set -euo pipefail

app=com.example.aiphoneassistant
component="$app/.MainActivity"
expected_version="${EXPECTED_VERSION:-0.8.1}"

launch_and_dump() {
  local name=$1
  adb shell am force-stop "$app"
  adb logcat -c
  adb shell am start -W -n "$component"
  sleep 3
  adb logcat -b crash -d
  adb shell pidof "$app"
  adb shell uiautomator dump "/sdcard/$name.xml"
  adb pull "/sdcard/$name.xml" "$name.xml"
}

adb install -r previous/app-release.apk
# The previous launch may crash; show its log but continue with the upgrade.
launch_and_dump previous || true
adb install -r candidate/app-release.apk
[[ $(adb shell dumpsys package "$app" | grep -m1 'versionName=' | tr -d '\r') == *"versionName=$expected_version" ]]
launch_and_dump candidate
grep -q 'text="AI Phone Assistant"' candidate.xml
grep -q 'text="Начать диалог"' candidate.xml
adb shell input keyevent KEYCODE_HOME
launch_and_dump cold-restart
grep -q 'text="Начать диалог"' cold-restart.xml
echo 'Launch and cold restart passed after upgrade, without uninstalling the previous build.'
