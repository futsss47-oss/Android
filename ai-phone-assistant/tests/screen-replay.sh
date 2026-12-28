#!/usr/bin/env bash
set -euo pipefail

app=com.example.aiphoneassistant
timeout 70s adb install -t debug/app-debug.apk
timeout 40s adb install -t instrument/app-debug-androidTest.apk
# On a new emulator boot_completed can precede the launcher and Keyguard.
# Never bind the assistant before am instrument (it force-stops the target process).
timeout 75s bash -eu -o pipefail -c '
  until adb shell getprop sys.boot_completed | tr -d "\r" | grep -qx 1; do sleep 2; done
  adb shell wm dismiss-keyguard
  adb shell input keyevent KEYCODE_HOME
  until adb shell dumpsys activity activities | grep -Ei "(topResumedActivity|mResumedActivity).*(launcher|quickstep)"; do sleep 2; done
'
old_services="$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')"
old_enabled="$(adb shell settings get secure accessibility_enabled | tr -d '\r')"
restore() {
  if [[ "$old_services" == "null" ]]; then adb shell settings delete secure enabled_accessibility_services >/dev/null
  else adb shell settings put secure enabled_accessibility_services "$old_services"; fi
  if [[ "$old_enabled" == "null" ]]; then adb shell settings delete secure accessibility_enabled >/dev/null
  else adb shell settings put secure accessibility_enabled "$old_enabled"; fi
}
trap restore EXIT
if ! timeout 300s adb shell am instrument -w -e replay screen "$app.test/$app.GigaAmInstrument" | tee /tmp/aipa-screen-replay.log ||
   ! grep -Fq 'UI_REPLAY_OK:' /tmp/aipa-screen-replay.log; then
  adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' >&2 || true
  adb logcat -d -b crash -b main -b system -s AndroidRuntime:E ActivityTaskManager:I AccessibilityManagerService:I ReplayFixture:I | tail -180 >&2 || true
  exit 1
fi

for case in find_voice_nested find_voice_scroll find_voice_stale find_voice_ambiguous find_voice_blocked task_chain task_stop task_find find_below vision_review_no_send learned_route_consent_and_replay app_dynamic_catalog app_learn_and_forget app_lookup_exact app_lookup_choice app_lookup_guard app_lookup_installed goal_direct goal_route goal_missing goal_ambiguous voice_local voice_no_transition voice_stale voice_duplicate voice_checkout voice_guide missing_recipe_local adaptive_cancel_pending adaptive_replan adaptive_uncertain adaptive_icon adaptive_ocr adaptive_icon_duplicates adaptive_icon_secure read_buttons_pick_second same_geometry_changed_context_no_click checkout_readonly_no_numbered_click search_old search_advert search_late text_only_plan_blank_no_dispatch full_text_plan_no_partial_dispatch local_search_old local_search_advert local_search_late; do
  if ! grep -Fq "UI_CASE_OK: $case" /tmp/aipa-screen-replay.log; then
    echo "Missing required UI scenario: $case" >&2
    exit 1
  fi
done
