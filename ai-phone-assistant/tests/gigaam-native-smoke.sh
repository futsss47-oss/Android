#!/usr/bin/env bash
set -euo pipefail

app=com.example.aiphoneassistant
fixture_dir="${GIGAAM_FIXTURE_DIR:?expected verified GigaAM fixture directory}"
echo "Installing the isolated debug fixture"
timeout 40s adb uninstall "$app"
timeout 60s adb install -t debug/app-debug.apk
timeout 40s adb install -t instrument/app-debug-androidTest.apk
store=no_backup/gigaam-v4-ctc-int8
adb shell run-as "$app" mkdir -p "$store" files
for blob in model.int8.onnx tokens.txt verified-v4; do
  echo "Copying pinned fixture: $blob"
  timeout 90s adb exec-in run-as "$app" tee "$store/$blob" < "$fixture_dir/$blob" > /dev/null
done
adb exec-in run-as "$app" tee files/gigaam-fixture.pcm < "$fixture_dir/russian.pcm" > /dev/null
timeout 125s adb shell am instrument -w "$app.test/$app.GigaAmInstrument" | tee /tmp/gigaam-instrument.log
grep -Fq 'GIGAAM_NATIVE_OK:' /tmp/gigaam-instrument.log
