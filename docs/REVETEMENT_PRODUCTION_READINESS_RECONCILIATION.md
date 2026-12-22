# REVÊTEMENT — Production readiness reconciliation (2026-12-22, update 5)

Repository: `lunderclub9-gif/app2`  
Implementation branch: `feature/revetement-mvp-completion`  
Reviewed branch HEAD: `bc060958db2d25ad41cbbfba7a2f707dcf9d8437`  
Current base: `main` at `301964da04d0c3f35ad36b6bc1ba79e03216d4c3`

## 1. Branch, PR and preservation

| Ref | State | Evidence |
|---|---|---|
| `main` | SHA `301964d` | PR #37 merge commit. No direct writes to main. |
| PR #37 | Closed / merged | https://github.com/lunderclub9-gif/app2/pull/37 |
| PR #39 | Open (do not merge) | https://github.com/lunderclub9-gif/app2/pull/39; base `main` (`301964d`); head `bc06095`; mergeable=false, mergeable_state="dirty", rebaseable=false (GitHub-side stale computation; local `git merge origin/main` = "Already up to date", no real conflicts). |
| `feature/revetement-mvp-completion` | Active | 15 commits ahead of `origin/main` (HEAD `bc06095`); normal commits only, no force-push/history rewrite. |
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

### Windows (GitHub Actions)
- CI run 51056070683 (workflow_dispatch, head `bc06095`): https://github.com/lunderclub9-gif/app2/actions/runs/51056070683 — SUCCESS (all 31 steps green, including xUnit step 6 and installer build).
- Prior CI run 51042527018 (head `424ce34`): 21 xUnit tests executed, 0 failed, 0 skipped (15 CoreLogic + 6 WPF UI); self-contained win-x64 publish PASS; Inno Setup installer PASS (size + SHA-256); 30 screenshots uploaded.
- Current branch adds deterministic 10 s `TimeoutException` watchdog in `RunModal` and French `fr-FR` UI fixture culture.

### Server compatibility API (local)
- Command: `node --test server/tests/api.test.mjs`
- Result: 5 tests, 5 pass, 0 fail.
- Tests: health/readiness/setup/login/refresh/logout; atomic single-use QR pairing and device revocation; sync push/pull idempotency, conflict detection, tenant isolation, server-side invoice math; document upload magic-byte/SHA-256/HTML blocking; cross-platform crypto and invoice math.

### Supabase / PostgreSQL (isolated local PostgreSQL 16.16)
- `verify-postgres.mjs`: PASS (server_version 16.16).
- Command: `npm --prefix supabase/tests test` (TEST_DATABASE_URL pointed at disposable local cluster).
- Result: 50 tests, 50 pass, 0 fail.
- Backup/restore test runs via `postgres:16` Docker image in CI (50/50 pass). A hybrid local/Docker attempt (top-level await) was reverted because it broke CI (run 51053877193 step 8 failed); Docker-based version restored (run 51055647041 success). Also passes locally when `pg_dump`/`pg_restore` are on PATH. All migration, RBAC, tenant isolation, storage, pairing, sync, two-device scenario and backup/restore tests pass.
- PostgreSQL 17 acceptance remains BLOCKED on owner-approved backup restore (see `docs/POSTGRESQL17_ISOLATED_RESTORE_ACCEPTANCE.md`); migration 010 is not deployed.
- CI: Database & Supabase Security CI run 51055647008 (https://github.com/lunderclub9-gif/app2/actions/runs/51055647008) SUCCESS; Supabase Phase 1 Migrations CI run 51055647041 (https://github.com/lunderclub9-gif/app2/actions/runs/51055647041) SUCCESS (both at head `bc06095`). Prior failing run 51053877193 (head `9b4a197`, step 8) superseded by the revert.

### Android
- CI run 51056070390 (workflow_dispatch, head `bc06095`): https://github.com/lunderclub9-gif/app2/actions/runs/51056070390 — SUCCESS (unit & Robolectric tests step 6 pass; lintVitalRelease step 9 pass; debug APK assembled and SHA-256 recorded; test reports uploaded).
- Prior reported: 60 tests, 0 failures, 0 errors, 0 skipped; lint and APK build/signature validation recorded in CI.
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
- BLOCKED: PR #39 mergeability — GitHub reports mergeable=false / mergeable_state="dirty" / rebaseable=false despite local `git merge origin/main` being "Already up to date" (no real conflicts). Cause: stale GitHub mergeability computation cached from earlier stale branch ref; not force-pushed or base-changed per safety rules. Owner may need to re-trigger mergeability (e.g. close/reopen PR) outside this agent.
- BLOCKED: Physical Android device tests, notification audio, Doze, force-stop, reboot restoration.
- BLOCKED: Isolated PostgreSQL 17 / Supabase migration 010 acceptance (owner backup + approval required); production not touched.
- BLOCKED: Owner-approved production signing and public release.
- RESOLVED: PG backup/restore test runs via Docker `postgres:16` in CI (50/50 pass); also passes locally when `pg_dump`/`pg_restore` are on PATH. No production Supabase touched.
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