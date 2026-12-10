#!/usr/bin/env bash
set -euo pipefail

app=com.example.aiphoneassistant
view_xml="$(mktemp)"
trap 'rm -f "$view_xml"' EXIT

dump_ui() {
  adb shell uiautomator dump /sdcard/assistant-standby.xml >/dev/null &&
    adb exec-out cat /sdcard/assistant-standby.xml > "$view_xml"
}

tap_text() {
  local label="$1" coords
  dump_ui
  coords="$(python3 - "$view_xml" "$label" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET

for node in ET.parse(sys.argv[1]).iter("node"):
    if node.get("text") == sys.argv[2] and node.get("clickable") == "true":
        left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((left + right) // 2, (top + bottom) // 2)
        break
else:
    raise SystemExit("Assistant button not found: " + sys.argv[2])
PY
)"
  read -r x y <<< "$coords"
  adb shell input tap "$x" "$y"
}

wait_for_text() {
  local phrase="$1"
  for attempt in {1..12}; do
    if dump_ui && grep -Fq "$phrase" "$view_xml"; then return 0; fi
    sleep 1
  done
  echo "Assistant status did not appear: $phrase" >&2
  adb logcat -b crash -d
  return 1
}

adb shell pm grant "$app" android.permission.RECORD_AUDIO
adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
adb shell am start -W -n "$app/.MainActivity"
wait_for_text "Начать диалог"
tap_text "Начать диалог"
wait_for_text "Режим ожидания"
tap_text "Остановить диалог"
wait_for_text "Диалог завершён"
wait_for_text "Начать диалог"
echo "The Android entry point reaches quiet standby and can stop the dialogue."
