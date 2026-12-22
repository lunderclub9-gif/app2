# REVÊTEMENT — Production readiness reconciliation (2026-12-22, update 2)

Repository: `lunderclub9-gif/app2`
Implementation branch: `feature/revetement-production-readiness`
Current HEAD: `93e3ad3bbf955dda52a5c2350876be9a91690672`
Base: `main` at `05858579703c6817cd12226a4a235371ca9e41c0`

## 1. Branch, PR and remote state

| Ref | SHA | Note |
|---|---|---|
| `main` (remote) | `0585857` | PR #35 was merged into `main` by the repository owner at 2026-12-22T02:41:49Z. The merge contains code up to `5a7e610`. |
| PR #35 | merged | https://github.com/lunderclub9-gif/app2/pull/35 — **merged, not open**. It does not contain the later commits below. |
| `feature/revetement-production-readiness` | `93e3ad3` | Contains redesign commits (`2c15fa6`…`2e5c1fe`) plus the new pairing/sync/notification/lifecycle commits. A new PR to `main` is needed. |
| PR #28 (`feature/revetement-complete-ui-redesign`) | open | Not merged. Its Windows palette, light default and financial dashboard panel were reused by hand. |

Commits added after the previous report (`5a7e610`):

- `2c15fa6` Windows settings, tables and forms redesign (Ruby Command palette, shared control styles, filters, status pills, sectioned settings, polished modal forms).
- `9fc1aca`, `7b0d584` XAML fixes (`Padding` is not valid on `ScrollViewer`/`StackPanel`).
- `2e5c1fe` reconciliation document update.
- `6b74b25` Android server-validated pairing bootstrap and fake-server tests.
- `5ceff60` Android notification snooze / mark-read actions and delivery tests.
- `93e3ad3` Windows persistent reminder lifecycle, tray behaviour, startup option and tests.

`main` was **not modified by this work**. It changed only because the owner merged PR #35.

## 2. Priority status

| Priority | Status | Evidence / limit |
|---|---|---|
| 1. Account and pairing flow (Android) | **PASS (code + tests)** | New `loginOrPair` returns `PairingRequired` when a server account has no workspace, and shows a pairing step. `completePairingAfterLogin` calls `claim_pairing_token` and creates the local company/user/device/link only after server success, using the server company ID, granted role, device ID and approval status. Pending approval gives a restricted state without a local session. Invalid, expired, reused, revoked and outage cases are tested. Verified by fake HTTP/RPC tests only, not on a real Supabase project or device. |
| 2. Background sync proof | **PASS for deterministic fake server; BLOCKED for physical cross-device** | `CloudPairingAndSyncTest` proves push, pull, cursor advance, duplicate handling, lost response, server 503, revoked device (non-retryable failure), token refresh and Worker result mapping. Real Windows↔Android sync on one workspace is not run here. |
| 3. Android notifications | **PASS for Robolectric delivery tests; BLOCKED for physical audio/force-stop** | Added real "Reporter 24 h" and "Marquer comme lu" actions, snooze alarm re-fire, read removal, boot reschedule. Tests check NotificationManager posting, channels, mute, quiet hours, permission denial, dedupe, alarm receiver, boot receiver and snooze re-fire. Real device sound, Doze and force-stop behaviour are not tested. |
| 3. Windows notifications | **PASS (build + unit tests); real audio not tested** | Persisted reminder schedule (`reminder_schedule.json`), restart recovery, tray icon with menu (open reminders, snooze all 24 h, quit), closing the window hides to tray and keeps alerts active, optional "start with Windows" registry entry, category lead windows, INFO/ATTENTION/URGENT levels, configurable quiet hours. Balloon click opens Reminders. Alerts stop only on "Quitter REVÊTEMENT", Windows shutdown or crash. Audio playback on a real Windows 11 machine is not measured. |
| 4. Full Windows redesign | **NOT IMPLEMENTED (partial)** | Done: Ruby Command palette (light/dark), light default, dashboard financial panel, filterable tables with status pills and row sorting/virtualization, sectioned Settings page, restyled modal forms and shared controls. Not done: complete redesign of login/recovery, every module screen, row actions, detail views, empty/loading/error states, attachment preview, destructive confirmations. **No screenshots** and no interaction testing on Windows were possible (no Windows desktop in this environment). |
| 5. Supabase security / PostgreSQL 17 | **BLOCKED (restore gate); independent review only** | Migration 010 is NOT deployed. The isolated PostgreSQL 17 restore needs an owner-provided verified backup and access, which are not available. Repository SQL tests already cover idempotency, RLS, tenant isolation, pairing expiry/replay/revocation/pending, RBAC and sync; they were not re-run against a restored production copy because no backup exists here. |
| 6. Remaining acceptance | **BLOCKED** | No physical Android device, no physical Windows 11 install/upgrade, no audio verification, no real cross-device run, no backup/restore of production, no N100/4 GB measurements, no owner release signing key, no version bump/release. |

## 3. Test counts (source on `93e3ad3`)

- Android unit/Robolectric tests: **60** `@Test` methods in 11 files, including `CloudPairingAndSyncTest` (17) and `NotificationDeliveryTest` (9). The job log is not readable without GitHub auth; the CI job passed all test steps.
- Windows xUnit tests: **21** `[Fact]`/`[Theory]` (15 in `CoreLogicTests`, 6 in `ReminderLifecycleTests`).
- No PostgreSQL tests were run in this environment.

## 4. CI evidence (commit `93e3ad3`)

- Android CI: **success** — https://github.com/lunderclub9-gif/app2/actions/runs/50968139283 (unit + Robolectric tests, lintVitalRelease, debug APK, APK signature check).
- Windows CI: **success** — https://github.com/lunderclub9-gif/app2/actions/runs/50968139184 (Release build, xUnit tests, self-contained win-x64 publish, Inno Setup installer, checksum).
- Earlier Windows redesign verification (success): https://github.com/lunderclub9-gif/app2/actions/runs/50960008057.
- Android CI runs `50964847657` and `50965949062` failed on test assertions in the new tests (fake token email and `SYNCED` state constant); both were fixed before `93e3ad3`.

## 5. Verified limitations and remaining blockers

- Windows screenshots and UI interaction evidence: **BLOCKED** — WPF cannot run or be captured in this Linux environment.
- Physical Android testing (real alarm delivery, audio, reboot, force-stop): **BLOCKED** — no device or emulator with Google APIs here.
- Physical Windows 11 install/upgrade, tray audio, N100/4 GB measurements: **BLOCKED** — no Windows host.
- Real cross-device sync between Windows and Android: **BLOCKED** — only fake-server proof exists.
- PostgreSQL 17 isolated restore gate: **BLOCKED** — needs owner-verified backup, scratch database access and approval of the migration provenance map (`docs/POSTGRESQL17_ISOLATED_RESTORE_ACCEPTANCE.md`).
- Release signing with owner key, versionCode/versionName update and release publication: **BLOCKED** — not done; no release published.
- Windows notifications require the app process (tray icon) to be running. Closing the window keeps it running in the tray; "Quitter REVÊTEMENT" ends alerts until the next start. Start-with-Windows is opt-in.

## 6. Safety boundary

- `main` was not written or force-pushed by this work. Production Supabase was not accessed and migration 010 was not applied. No release was published and no branch was deleted.
