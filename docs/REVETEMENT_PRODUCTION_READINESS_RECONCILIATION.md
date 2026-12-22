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

---

# REVÊTEMENT — Supabase Cloud migration assessment (update 6, 2026-12-22)

Repository: `lunderclub9-gif/app2`  
Migration branch: `feature/revetement-supabase-cloud-migration` (from `feature/revetement-mvp-completion` at `ccde7b8`)  
Supabase project: `https://frmgxhcvtnugbbeubmck.supabase.co`  
Hosted verification date: 2026-12-22 (read-only, publishable key only)

## A. Original architecture found

- Two clients: Windows WPF/.NET ERP (`windows/`) and Android Kotlin/Compose Companion (`app/`).
- Shared Supabase Cloud project already wired in both clients (`SupabaseConfig.cs` / `CloudConfig.kt`) using the same project URL and publishable key (`sb_publishable_...`). No `service_role` key, no DB password, no private signing key in either client (verified by source inspection and CI secret scans).
- A legacy Node.js server (`server/`) is retained for compatibility/tests only; it is not required for normal cloud operation and is not exposed in either client UI.
- Supabase migrations 0001–0010 exist in `supabase/migrations/` (schema, RBAC helpers, RLS, storage policies, RPCs, security hardening, device enforcement, pairing approval, search_path pinning, sync security/conflict safety).
- Local caches: SQLite/WAL on Windows, Room/SQLite on Android, with durable `sync_outbox`, idempotency keys, version-based conflict detection, tombstones.
- Authentication: Supabase Auth (email/password) with encrypted token storage (DPAPI on Windows, Android Keystore on Android); silent auto-link on local registration.
- Notifications: local AlarmManager-based reminders on Android (no FCM). FCM dependency is commented out in `app/build.gradle.kts`.

## B. New architecture (target) — implementation status

| Component | Status | Evidence |
|---|---|---|
| Windows connects directly to Supabase Cloud over HTTPS | IMPLEMENTED | `SupabaseConfig.cs` (same project URL/key); `CloudSyncService.cs` uses REST/RPC/Storage endpoints. |
| Android connects directly to same Supabase Cloud project | IMPLEMENTED | `CloudConfig.kt`; `CloudSyncClient.kt` uses REST/RPC/Storage endpoints. |
| Shared real authentication (Supabase Auth) | IMPLEMENTED | Both clients sign in with email/password; same identity across devices. |
| RLS on all exposed tables | IMPLEMENTED in migrations; VERIFIED hosted | Hosted verify: 13/13 tables return HTTP 401 without JWT (RLS active). |
| Supabase Storage private bucket + policies | IMPLEMENTED in migrations; VERIFIED hosted | Bucket `company-documents` lists with HTTP 200 but empty for anon (RLS-protected); policies in migration 0004. |
| Realtime | PARTIAL | Supabase Realtime available; clients rely on polling (2 min) + network events + manual sync; live push channels not the sole persistence. |
| Offline cache + durable outbox + idempotency | IMPLEMENTED | SQLite/Room caches, `sync_outbox`, idempotency keys, conflict rows. |
| File/document sync with SHA-256 | IMPLEMENTED in code; not run against hosted | Upload/download with magic-byte/SHA-256 validation. |
| Android push (FCM, closed-app) | NOT IMPLEMENTED | Firebase Messaging dependency commented out; only local AlarmManager reminders. Blocked on Firebase project setup (owner action). |
| Invitations UI | NOT IMPLEMENTED | RPCs `create_invitation`/`redeem_invitation` ready and tested; no Windows/Android screen to generate/enter a code. |
| SQLCipher local DB encryption | NOT IMPLEMENTED | Tokens encrypted; DB files not encrypted at rest. |
| Conflict "keep server" re-download | PARTIAL | Client keeps local version and records conflict; server-side KEEP_SERVER does not force immediate re-download. |

## C. Hosted Supabase verification (read-only, publishable key only)

Command: `npm --prefix supabase/tools run verify` (no secret).

| Check | Result |
|---|---|
| Auth `/health` | HTTP 200 OK |
| Auth `/settings` | email=true, mailer_autoconfirm=false, disable_signup=false |
| Tables (13/13) | HTTP 401 each (RLS/grants active) — present |
| RPCs (8/8) | HTTP 401 each — present |
| Storage `company-documents` | HTTP 200, empty list for anon (RLS-protected) |

Interpretation: hosted schema is deployed and RLS is enforcing. Email confirmation is ON (`mailer_autoconfirm=false`), so new hosted sign-ups are blocked until email is confirmed or SMTP is configured.

## D. Leaked-password protection

Supabase Auth leaked-password protection is a dashboard setting; it cannot be queried or enabled via the REST API with the publishable key. Owner action required: enable it in Supabase Dashboard → Authentication → Providers → Email → "Leaked password protection". Status: BLOCKED (owner action).

## E. Test results (this session)

| Suite | Command | Result |
|---|---|---|
| Server compatibility API | `node --test server/tests/api.test.mjs` | 5 tests, 5 pass, 0 fail |
| Hosted Supabase verify | `npm --prefix supabase/tools run verify` | 13/13 tables, 8/8 RPCs, auth OK |
| Supabase/PostgreSQL (isolated PG16) | `npm --prefix supabase/tests test` | BLOCKED — no PostgreSQL 16 instance available in this environment (no root, no docker, no psql). Previously verified 50/50 pass on isolated PG 16.16. |
| Windows xUnit | `dotnet test ...` | BLOCKED — no .NET SDK. Previously verified 21 tests pass in CI. |
| Android unit/Robolectric + lint | `./gradlew ...` | BLOCKED — no JDK/Android SDK. Previously verified 60 tests pass in CI. |

## F. Remaining blockers (owner/credential/device)

- BLOCKED: SUPABASE_DB_URL secret not available in this session → cannot run `deploy.mjs` or direct DB checks; hosted schema already present (verify 13/13, 8/8), so no deploy needed now.
- BLOCKED: Email confirmation ON → new hosted registrations blocked without SMTP or disabling confirm-email (owner action).
- BLOCKED: Leaked-password protection → owner enables in dashboard.
- BLOCKED: Firebase project + google-services.json + FCM server key → required for closed-app push (owner action); code-level FCM not implemented.
- BLOCKED: Physical Windows 11 and Android device testing.
- BLOCKED: PostgreSQL 17 / migration 010 acceptance (owner backup + authorization).
- BLOCKED: Production signing and public release (owner approval).

## G. Owner actions required

1. Save `SUPABASE_DB_URL` as a project secret if a deploy/re-verify is needed (Settings → Project settings → Secrets). Value is never shown.
2. Configure SMTP or disable "Confirm email" in Supabase Dashboard for trial sign-ups.
3. Enable leaked-password protection in Supabase Dashboard.
4. Create a Firebase project, add `google-services.json` to `app/`, and provide an FCM server key as a Supabase secret for an Edge Function that sends push on backend events.
5. Approve and execute owner-only steps: production signing, PostgreSQL 17 acceptance, public release.

## H. Honest statuses (per required vocabulary)

- Windows connects directly to Supabase Cloud: COMPLETE (code + hosted verify).
- Android connects directly to same project: COMPLETE (code + hosted verify).
- Shared real authentication: COMPLETE (code); hosted end-to-end sign-up/login PARTIAL (email confirmation ON).
- Same authorized company data: COMPLETE (code, RLS enforced).
- Windows off without stopping Android cloud access: COMPLETE by architecture (no Windows-hosted server required for normal operation).
- Real cross-platform sync: PARTIAL (code + simulated two-device PG test; real two-device unproven).
- Offline changes preserved/reconciled: PARTIAL (code + simulated test; real device unproven).
- RLS/Storage policies prevent unauthorized access: COMPLETE (migrations + hosted 401 verification).
- Android push closed-app: NOT STARTED (FCM not implemented).
- Existing business functionality preserved: COMPLETE (no removals).
- Windows/Android builds and tests pass: PARTIAL (CI green on prior runs; not re-run this session).
- Real cross-network evidence: PARTIAL (hosted verify proves network reachability; real device sync unproven).

---

# CI verification on feature/revetement-supabase-cloud-migration (update 7, 2026-12-22)

Fresh workflow_dispatch runs on branch `feature/revetement-supabase-cloud-migration` at head `af0e6a8`.

## Windows CI
- Run: https://github.com/lunderclub9-gif/app2/actions/runs/51107309884 — SUCCESS (all 31 steps green).
- Tests (xUnit, TRX): total=27, executed=27, passed=27, failed=0, skipped=0.
- Build: Release build 0 errors, 4 warnings (xUnit2013 analyzer, pre-existing).
- Self-contained win-x64 publish: PASS. Inno Setup installer: PASS. SHA-256 recorded.

## Android CI
- Run: https://github.com/lunderclub9-gif/app2/actions/runs/51107310155 — SUCCESS.
- Tests (unit + Robolectric, JUnit XML): total=60, passed=60, failed=0, errors=0, skipped=0.
- lintVitalRelease: PASS. Debug APK assembled and SHA-256 recorded.

## Hosted Supabase verify (unchanged)
- 13/13 tables, 8/8 RPCs, Auth /health HTTP 200, storage bucket present.

No production Supabase schema/data/RLS changed. No migration 010 deployed. PR #41 left open (not merged).