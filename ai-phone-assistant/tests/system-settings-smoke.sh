#!/usr/bin/env bash
set -euo pipefail

app=com.example.aiphoneassistant
view_xml="$(mktemp)"
trap 'rm -f "$view_xml"' EXIT

dump_ui() {
  adb shell uiautomator dump /sdcard/assistant-settings-test.xml >/dev/null
  adb exec-out cat /sdcard/assistant-settings-test.xml > "$view_xml"
}

tap_node() {
  local field="$1" value="$2" coords
  dump_ui
  coords="$(python3 - "$view_xml" "$field" "$value" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET
nodes = [node for node in ET.parse(sys.argv[1]).iter("node")
         if node.get(sys.argv[2]) == sys.argv[3] and node.get("enabled") == "true"]
if len(nodes) != 1:
    raise SystemExit("Assistant control missing or ambiguous: " + sys.argv[3])
left, top, right, bottom = map(int, re.findall(r"\d+", nodes[0].get("bounds", "")))
print((left + right) // 2, (top + bottom) // 2)
PY
)"
  read -r x y <<< "$coords"
  adb shell input tap "$x" "$y"
}

adb shell am start -W -n "$app/.MainActivity"
tap_node class android.widget.EditText
adb shell input text open%ssettings
if [[ "$(adb shell dumpsys input_method)" == *"mInputShown=true"* ]]; then
  adb shell input keyevent KEYCODE_BACK
fi
tap_node text "Выполнить без ИИ"
for attempt in {1..15}; do
  resumed="$(adb shell dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' || true)"
  if [[ "$resumed" == *"com.android.settings/"* ]]; then
    echo "The Android entry point opened native Settings via the one-shot screen."
    exit 0
  fi
  sleep 1
done
echo "The Android entry point did not reach native Settings." >&2
exit 1
