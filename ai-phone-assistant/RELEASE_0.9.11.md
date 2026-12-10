# AI Phone Assistant 0.9.11 (23)

- The voice front end still decodes speech on the phone. The existing DeepSeek
  connection gets the transcript, up to two alternative transcriptions and the
  installed-app IDs/labels. No image or audio is sent.
- Added explicit VPN connect/disconnect planner actions. For «выключи ви пен
  через хаб», the expected plan is to disconnect via Happ. Android validates the
  direction and installed provider before executing through the existing VPN
  controller, then reports its observed status separately from model output.
  Gaming Hub and unrelated apps with a Happ-like name are not substitutes.
- Added terminal draft filling to the single-app sequence protocol. A chain can
  open the app, find a named permitted control and fill the dictated text in a
  named field, with no send/order/permission step. A missing control stops the
  chain rather than skipping it. Screen information is still read on-device.
- Existing clients opt out by default. The new app can label locally
  validated explicit VPN commands if connected to an older Worker.
- Release gates: mock Worker and Android planner tests, signed update and
  smoke checks on the emulator. These are not a physical Galaxy or live VPN test.
