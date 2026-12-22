# REVÊTEMENT — Production readiness reconciliation (2026-12-22, update 4)

Repository: `lunderclub9-gif/app2`  
Implementation branch: `feature/revetement-mvp-completion`  
Reviewed branch HEAD: `a7ee66bfcfbf0d5f15bac8ab318eb614a6bc8feb` (plus documentation commits on this branch tip)  
Current base: `main` at `301964da04d0c3f35ad36b6bc1ba79e03216d4c3`

## 1. Branch, PR and preservation

| Ref | State | Evidence |
|---|---|---|
| `main` | SHA `301964d` | PR #37 merge commit. No direct writes to main. |
| PR #37 | Closed / merged | https://github.com/lunderclub9-gif/app2/pull/37 |
| PR #39 | Open (do not merge) | https://github.com/lunderclub9-gif/app2/pull/39; base `main`; head on `feature/revetement-mvp-completion` |
| `feature/revetement-mvp-completion` | Active | 13 commits ahead of `origin/main`; normal commits only, no force-push/history rewrite. |
| `backup/revetement-production-readiness-68bc3f3` | Preserved | Prior HEAD `68bc3f3`. |
| PR #28 | Preserved, not merged | Partial redesign only; no blind merge. |

Safety boundary:
- No direct commit to `main`.
- No force-push, history rewrite or branch deletion.
- PR #39 is kept open for review; it is not merged by this work.
- Production Supabase was not accessed or changed; migration 010 was not deployed.
- No public release was published.
- No temporary validation signing key is used as production credentials.

## 2. Executed validation evidence

### Windows (GitHub Actions, CI run 51042527018, head `424ce34` at that time)
- Release build: PASS.
- xUnit: 21 executed, 0 failed, 0 skipped (15 CoreLogic + 6 WPF UI).
- Self-contained win-x64 publish: PASS.
- Inno Setup installer: PASS (size and SHA-256 recorded in CI).
- 30 Windows screenshots uploaded as CI artifacts.
- Current branch adds deterministic 10 s `TimeoutException` watchdog in `RunModal` and French `fr-FR` UI fixture culture.

### Server compatibility API (local)
- Command: `node --test server/tests/api.test.mjs`
- Result: 5 tests, 5 pass, 0 fail.
- Tests: health/readiness/setup/login/refresh/logout; atomic single-use QR pairing and device revocation; sync push/pull idempotency, conflict detection, tenant isolation, server-side invoice math; document upload magic-byte/SHA-256/HTML blocking; cross-platform crypto and invoice math.

### Supabase / PostgreSQL (isolated local PostgreSQL 16.16)
- `verify-postgres.mjs`: PASS (server_version 16.16).
- Command: `npm --prefix supabase/tests test` (TEST_DATABASE_URL pointed at disposable local cluster).
- Result: 50 tests, 49 pass, 1 fail.
- The single failure is environment-only: `isolated recovery: PostgreSQL custom backup restores REVÊTEMENT data and secured RPCs` fails with `spawn docker ENOENT` because the test shells out to a `postgres:16` Docker image. It is BLOCKED on Docker/pg_dump tooling in this runner, not a product defect. All other migration, RBAC, tenant isolation, storage, pairing, sync, and two-device scenario tests pass.
- PostgreSQL 17 acceptance remains BLOCKED on owner-approved backup restore (see `docs/POSTGRESQL17_ISOLATED_RESTORE_ACCEPTANCE.md`); migration 010 is not deployed.

### Android
- Reported by prior CI evidence: 60 tests, 0 failures, 0 errors, 0 skipped; lint and APK build/signature validation recorded in CI.
- Physical Android device, Doze/audio/notification and reboot-restoration checks are BLOCKED (no device available).

## 3. Status of MVP workstreams

| Workstream | Status | Evidence / limitation |
|---|---|---|
| WPF UI interaction tests | PASS (CI) | 6 WPF UI tests green on runner; screenshots captured. Unserved-change dialog, Stay/Discard, hover/selected states, ComboBox/DatePicker popups, DataGrid header sorting and row actions are targets for further test expansion (NOT IMPLEMENTED yet as explicit tests). |
| Authentication, pairing, two-way sync (code) | PASS in fake-server/unit tests; real cross-device BLOCKED | Server API tests prove pairing revocation, idempotency, conflict, tenant isolation. Windows↔Android on a real shared workspace remains unproven. |
| Company business workflows | PARTIAL | Screens and CRUD exist for employees, vehicles, equipment, contracts, documents, tasks/appointments, stock, invoices, search, trash. Requirement-to-code-and-test matrix still to be finalized; some row actions/empty/loading states need audit. |
| Reminders and notifications | PARTIAL | Persisted schedules, tray lifecycle, snooze/mark-read, boot restoration implemented and unit-tested. Physical audio/Doze/force-stop BLOCKED. Windows notifications after explicit exit are NOT guaranteed (by design). |
| Backup and restore | PARTIAL | Encrypted backup create/verify/restore logic implemented. Full lifecycle (wrong password, corrupted/incomplete backup, missing attachments, conflicts, interruption, format compat, pending outbox preservation) needs explicit tests; PG17 restore BLOCKED. Live SQLite encryption is NOT IMPLEMENTED (do not claim). |
| Windows/Android usability | PARTIAL | Ruby/Carbon/Ember light+dark themes implemented; full screen-by-screen audit and accessibility pass still open. |
| Windows UI test determinism | PASS | 10 s watchdog with informative `TimeoutException`; culture fixed to `fr-FR`. |

## 4. Remaining blockers

- BLOCKED: Physical Windows 11 visual/keyboard/accessibility/installation and N100/4 GB performance checks.
- BLOCKED: Physical Android device tests, notification audio, Doze, force-stop, reboot restoration.
- BLOCKED: Isolated PostgreSQL 17 / Supabase migration 010 acceptance (owner backup + approval required); production not touched.
- BLOCKED: Owner-approved production signing and public release.
- BLOCKED: Docker/pg_dump tooling for the PG backup-restore test in this runner (environment limitation).
- NOT IMPLEMENTED: Live SQLite encryption; Windows notifications after explicit application exit.
- NOT IMPLEMENTED (tests): Explicit WPF tests for unsaved-change Stay/Discard via real dialog, ComboBox/DatePicker popup screenshots in both themes, hover/selected states, long-list dropdown scroll and keyboard nav, DatePicker placement/Escape/outside-click, DataGrid sorting by header click, row actions across modules; 4 xUnit analyzer warnings to be resolved.

## 5. Release workflow boundary

Validation/publish jobs run for pull requests. Public `publish-release` requires manual `workflow_dispatch` with `publish_release=true`; it was not invoked. PR workflow artifacts are temporary validation artifacts, not an official public release.

## 6. Exact installation and same-workspace testing

- Server: `node --test server/tests/api.test.mjs` (Node >= 22.5).
- Supabase: install `npm --prefix supabase/tests ci`, set `TEST_DATABASE_URL` to a disposable PostgreSQL 16+ instance, run `npm --prefix supabase/tests test` and `node supabase/tests/verify-postgres.mjs`.
- Windows: requires .NET SDK with Windows targeting or GitHub Actions: `dotnet test windows/CompanyGuard.Tests/CompanyGuard.Tests.csproj -c Release`.
- Android: requires Android SDK: `./gradlew :app:testDebugUnitTest --no-daemon`, plus lint and APK tasks.
- Never use production customer data or production Supabase credentials for these tests.
path: docs/REVETEMENT_PRODUCTION_READINESS_RECONCILIATION.md