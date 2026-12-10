# AI Phone Assistant 0.9.13 (25)

Nightly regression fixes since 0.9.12:
- Don't confuse same street and house in different separately labelled cities.
  Distinguish house 11 from 11А, including a space before the suffix.
- Don't skip an unlabeled or unsafe first suggestion and select the second.
  Re-check a named click against the live screen before using a recycled node.
- Reject a switch between explicitly named Ozon and Wildberries, text invented
  by the planner, and a model-chosen background app for a current-screen click.
- Allow a leading ASR filler word with an otherwise exact voice stop command.
  When recognising a phrase, listen locally for Stop only, not for new commands.
- The Worker source rejects unsuitable model completion statuses. This Worker
  fix needs a separate deployment; it is not part of the Android APK.

Tests use offline PCM fixtures, an emulated UI or the Android code with mocked
model responses. These are not verified real Yandex Go, merchant, Galaxy or
active VPN operations. Main upgrade target remains the signed 0.9.11 APK.
