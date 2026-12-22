# REVÊTEMENT — Production readiness reconciliation (2026-12-22)

Repository: `lunderclub9-gif/app2`
Implementation branch: `feature/revetement-production-readiness` (created from latest `origin/main`)

## 1. Branch and PR reconciliation

| Ref | Relationship to `main` (`214650c`) | Decision |
|---|---|---|
| `main` | `214650c` (PR #32 merged; #33/#34 already in history) | Base. Never modified directly. |
| `feature/revetement-final-mvp-integration` | 15 commits ahead, 40 behind `main` | **Not merged.** Its 15 unique commits are the Ruby/Carbon/Ember identity + dashboard work. Preserve as PR #28 evidence. |
| `feature/revetement-complete-ui-redesign` / PR #28 (`90aada7`) | 11 commits ahead, 130 behind `main` | **Not merged.** Its useful Windows parts were reused by hand on this branch: Ruby Command palette (light + dark), light theme as default, and the dashboard financial command panel. Android changes from PR #28 were not taken. |
| PR #32 `feature/revetement-android-sync-contract`, #33 Windows sync contract, #34 PG17 gate | merged into `main` | Preserved by branching from `main`. |
| Other feature/fix branches | older, already superseded or merged | Not modified, not deleted. |

Remote state was refreshed with `git fetch --all --prune` and the GitHub REST API (open PR list: only PR #28).

## 2. Existing completed work (preserved)

- Supabase migrations 001–010, RLS, device enforcement, atomic pairing (`claim_pairing_token`), `sync_push`/`sync_pull`, conflict resolution, search-path pinning.
- Windows cloud-first bootstrap for existing cloud members, per-account isolated sessions (DPAPI), server-created pairing tokens (`create_pairing_token`), base-version tracking, conflict resolution via server RPC, backups.
- Android durable outbox with idempotency keys, base-version ledger, conflict snapshots, portable V3 backups, local notifications helper.
- CI workflows: Android tests/lint/APK, Windows build/tests/installer, database security CI.

## 3. Confirmed defects on `main` before this branch

| ID | Defect | Status in this branch |
|---|---|---|
| C1 | Android `CompanyGuardRepository.runBackgroundSync()` was empty while WorkManager called it every 15 min | **Fixed (code + CI build/tests requested)** |
| C2 | Android pairing UI created a local-only token; no `claim_pairing_token` call; technical text shown | **Fixed** — Android now submits the admin token to `claim_pairing_token`; local fake-token UI removed |
| C4 | Android login was local-only on first device use; registration created a local account even when Supabase signup failed | **Fixed** — first login requires Supabase authentication + workspace bootstrap; explicit registration requires server account creation before local data; server credential check when online with offline fallback for previously authenticated devices |
| C5 | Android logout kept the cloud session | **Fixed** — cloud session cleared on logout; reminders unscheduled |
| C7 | Android reminders were only posted manually; no alarm scheduling, no reboot restore, no sound severity channels | **Fixed** — AlarmManager scheduling per category lead days, BootReceiver, overdue-on-start, severity channels (normal/important/urgent/silent), sound/quiet-hours/mute/dedupe preferences |
| — | Windows had no system notifications for reminders, no password recovery UI, device approval not server-validated | **Implemented** — tray balloon notifications with system sound + quiet hours toggles, password reset via Supabase `/recover`, server `set_device_approval` call before local device change |

## 4. Still partial / not implemented

- Windows design refresh in progress: Ruby Command palette, shared control styles, filterable tables with status pills, redesigned settings page and modal forms are done. The auth screen, sidebar and remaining screens are not yet fully reviewed on a real Windows 11 display.
- PostgreSQL 17 isolated restore gate (needs owner-provided verified production backup; production was NOT touched).
- Android/iOS physical device acceptance, signed release APK with owner production key, Windows installer test on Windows 11, real sound verification on physical devices.
- Windows notifications only while the app process (tray icon) is running; no background autostart task.
- Android remote device list/approval UI is still local (server RPC available in `CloudSyncClient.setDeviceApproval`).

## 5. Verification evidence (CI, commit `184357e`)

- Android CI (success): https://github.com/lunderclub9-gif/app2/actions/runs/50954540104 — unit + Robolectric tests, lintVitalRelease, debug APK build, APK signature verification, test report upload.
- Windows CI (success): https://github.com/lunderclub9-gif/app2/actions/runs/50954540215 — Release build, xUnit tests, self-contained publish, Inno Setup installer build and checksum.
- New Android tests: `ReminderAndOfflinePolicyTest` (lead days per category, notification preferences, background-sync skip without session, server pairing short-token rejection).
- Windows redesign verification (success): https://github.com/lunderclub9-gif/app2/actions/runs/50960008057 (commit `7b0d584`, PR #35 branch) — Release build, xUnit tests, self-contained publish, Inno Setup installer and checksum. Two build failures before it were XAML-only (`Padding` on `ScrollViewer` and `StackPanel`) and fixed; the UI itself has not been viewed here (no Windows desktop in this environment).
- Not run in this environment: PostgreSQL 17 isolated restore, physical Android device, physical Windows 11 install/upgrade, release signing with owner key (blocked as documented).

## 6. Safety boundary

- `main` untouched; no force-push; no branch deleted; no production Supabase access or migration applied; no release published.
- Database tests run against PostgreSQL 16 in CI only; migration 010 remains gated on the PostgreSQL 17 restore evidence document.
