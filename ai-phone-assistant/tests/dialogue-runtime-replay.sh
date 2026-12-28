#!/usr/bin/env bash
# Run after screen-replay.sh in the disposable emulator. It installed both test packages.
set -euo pipefail
app=com.example.aiphoneassistant
log=$(mktemp)
trap 'rm -f "$log"' EXIT
adb shell pm grant "$app" android.permission.RECORD_AUDIO
adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
timeout 110s adb shell am instrument -w -e replay dialogue "$app.test/$app.GigaAmInstrument" | tee "$log"
grep -Fq 'DIALOGUE_RUNTIME_OK: echo, partial, amendment, stale, overlap, uncertain, stop, withdrawn cue, replacement, local search' "$log"
