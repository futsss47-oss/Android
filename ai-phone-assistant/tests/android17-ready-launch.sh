#!/usr/bin/env bash
set -euo pipefail
adb shell getprop ro.build.version.release
adb shell getconf PAGE_SIZE
adb shell df -h /data
ready=false
for attempt in {1..18}; do
  if adb shell cmd package path android 2>/dev/null | grep -q '^package:'; then
    sleep 12
    if adb shell cmd package path android 2>/dev/null | grep -q '^package:'; then ready=true; break; fi
  fi
  sleep 5
done
if ! $ready; then
  adb logcat -b crash -d
  exit 1
fi
# Allow PackageManager to finish initializing after the system boot flag flips.
installed=false
for attempt in {1..4}; do
  if adb install -r previous/app-release.apk; then installed=true; break; fi
  sleep 8
done
if ! $installed; then
  adb logcat -b crash -d
  exit 1
fi
bash ai-phone-assistant/tests/upgrade-launch.sh
