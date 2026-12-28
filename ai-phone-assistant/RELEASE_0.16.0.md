# AI Phone Assistant 0.16.0 — learned routes
Cumulative release, based on 0.15.0's consent-reviewed multimodal analysis.
- Optional local «Изученные маршруты» storage. After a successful supported navigation task, return to the assistant and explicitly save the verified sequence of safe controls within five minutes.
- The ledger is bounded, deduplicated and stored in app-local no-backup files, with exact package/version, record revision, stable names and local verification guards. No screenshots, raw screen text, secret keys or cloud memory.
- Replaying a selected route is local (no model) and checks the current app, version, revision and fresh unique controls before each action. Stale, changed, ambiguous or uncertain states abort. No repeat after a potentially dispatched action.
- Scroll-dependent traces, partial or failed routes are not eligible for learning; this is intentionally a verified subset, not arbitrary task automation.
- Review/delete routes individually or disable memory and clear all. Regression includes actual file restart/corruption and Android UI consent/replay/stale/uncertain/deleted/scroll checks.
