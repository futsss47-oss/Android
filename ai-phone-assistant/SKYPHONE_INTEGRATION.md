# AI Phone Assistant 0.10.0 — Skyphone integration candidate
Base: 40913198863a10bddee193066b1d4668261cb782 (0.9.17).
Donor: qybaihe/skyphone v0.3.2, 269df757e1fed748c7155892d43baa03032354d6, MIT.
The MIT text is packaged in assets/third_party/skyphone-LICENSE.txt. Local code adapts
the design patterns (ordered execution, per-step observation, scroll feedback, session controls,
marks); WebRTC, Skydive authentication, root backend, raw model coordinates and remote input are excluded.
The existing Worker protocol and production deployment are unchanged.

## Candidate features
- Explicit local workflows with up to 12 user-named actions across applications; resolve all apps before acting.
- Per-step foreground/transition observation; stop on ambiguity, inaccessible state, unconfirmed dispatch, app change or timeout.
- Local search-draft transitions and verified IME search on supported shops; compact-card results, bounded scroll and explicit price/rating filtering. No order, payment, login, message submission, or generic coordinate tap.
- One-phrase wake word, configurable idle time, exact local stop during command handling.
- Optional local floating panel, pause/stop, guide-only highlight, local preferences and explicit saved recipes. User-initiated visible 90-second safe tap recording in one chosen app, review before saving.
- Optional car mode: selected paired device, activation notification, permission-gated local message reading, media keys. No background microphone, automatic message sending, or cloud notification transmission.
- Optional vision review: explicitly capture one window, preview locally, enter a separately configured HTTPS vision provider and confirm one request. No automatic actions on model output. Provider credentials and image are not persisted.
- Explicit horizontal scroll and semantic long-press; map-only drag/pinch with fresh window check. No remote coordinate input.
- Pre-body transport reconnect only, not repeated uncertain requests.
- Optional bounded model-guided loop: after explicit task consent, sends only goal and allowlisted semantic navigation labels in the selected single app. Up to five revalidated transitions, stops on repeated/ambiguous/sensitive windows, no typed text or transactional actions.
- Ordinary commands do not export screenshot data, OCR, notifications, or stored memory. Optional vision transfers the reviewed screenshot only after confirmation; optional adaptive navigation transfers the approved goal and safe labels.

## Verification and release gate
- Exact existing 0.9.17 branch untouched; candidate source on a new local branch.
- Full Kotlin source compiled against platform Android 35, Kotlin 2.0.21, the existing AAR versions. AAPT2 resource link passed.
- Pure workflow, wake, price/rating, gesture, recording and car privacy checks passed. Three existing Worker mock suites passed; no production Worker changed.
- Standard Gradle build blocked in this environment by resolution of the Android Gradle plugin 8.7.3. Separate ARM64 preview assembled with AAPT2, Kotlin, D8, ZIP alignment and Android apksigner against the same source. Preview package com.example.aiphoneassistant.skyphone.preview, version 0.10.0-preview, independent debug signing. It coexists with the existing installed release; it is not an update or a validated production build.
- The regular signed APK needs the repository's existing release-signing CI, and user authorization to publish the dedicated branch.
- Physical Samsung Galaxy S25 Ultra acceptance remains open. Emulator replay added for the local search path; it has not run in this environment. No claim of full application execution, verified arbitrary screen navigation, or successful real Ozon/Wildberries, gestures, Bluetooth, notifications, or external vision requests until device checks.
- Search draft is not search results. Unsupported layouts, ambiguous transitions or unavailable permissions stop safely rather than invent results.
