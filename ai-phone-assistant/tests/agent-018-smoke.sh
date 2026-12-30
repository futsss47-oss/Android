#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
src=app/src/main/java/com/example/aiphoneassistant
out=$(mktemp -d)
trap 'rm -f "$out/smoke.jar"; rmdir "$out"' EXIT
suites=(AgentGoal LearnedRouteLedger NavigationRecovery AppNameIndex NavigationGoal ScreenCommand DialogueTurnMachine VoiceFollowUp DialogueStandby DialogueControls VoiceScreenGuard SystemSettings DropdownCommand)
files=("$src/AgentPlanner.kt" "$src/NavigationTask.kt" "$src/ElementSearch.kt" "$src/TaxiAddressMatch.kt")
for suite in "${suites[@]}"; do
  sourceName="$suite"
  if [[ "$suite" == SystemSettings ]]; then sourceName=SystemSettingsCommand; fi
  files+=("$src/$sourceName.kt" "tests/${suite}Smoke.kt")
done
kotlinc "${files[@]}" -include-runtime -d "$out/smoke.jar"
for suite in "${suites[@]}"; do
  java -cp "$out/smoke.jar" "com.example.aiphoneassistant.${suite}SmokeKt"
done
for suite in tests/*.mjs; do node "$suite"; done
