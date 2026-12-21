# REVÊTEMENT — Complete audit and baseline (Phase 0)

Date: 2026-12-21 · Audited commit: `fd502584faf5eb681797af73bdcef07ab21d5041` (`main`)

**Decision: NOT READY — REQUIRED WORK REMAINS.**

Evidence levels used below: **[run]** reproduced by executing it · **[CI]** read from a GitHub Actions log · **[code]** found by reading the source, not executed.

Coverage limits: the core sync, auth, pairing, RLS, CI and branding paths were read. Screen-by-screen UI, backup/restore internals, the legacy `server/` code and most business forms were **not** reviewed line by line; they are marked "not verified".

## 1. Starting state

| Item | State |
|---|---|
| `main` | `fd50258`, merge of PR #24. Branch is **not protected** |
| Open pull requests | none |
| PR #24 | merged by the repository owner 2026-12-21 21:44 UTC |
| Run 50905625672 (PR #24) | success. Uses a temporary keystore, so it does not check the approved certificate; publish job skipped |
| Run 50906484445 (`main`) | success. **[CI]** release APK signer = keystore = `f122d57c…bc75a9e4`; publish job skipped |
| Public release | only `v1.0.0-build.1`, "COMPANY GUARD", old branding |
| Workflows | android-ci, automatic-release, build-windows, database-security-ci, server-ci, supabase-phase1-ci |

## 2. Architecture

- **Windows**: .NET 10 WPF (`windows/CompanyGuard.Desktop`), SQLite, DPAPI session file, Inno Setup installer.
- **Android**: Kotlin, Compose, Room (schema v2 with a 1→2 migration), WorkManager, Keystore-encrypted session.
- **Cloud**: one Supabase project for both clients; publishable key only. Business data is stored as JSON in `business_records`, synced through `sync_push` / `sync_pull`.
- **Legacy**: a private Node server in `server/` and client code for it still exist alongside Supabase.
- **Local data**: `%LocalAppData%\CompanyGuard\`; Android package `com.aistudio.companyguard.kxmpzq`.

## 3. What works (within the evidence available)

- Windows and Android builds, 7 Windows tests and 29 Android unit/Robolectric tests pass **[CI]**.
- Release APK is signed with the approved certificate **[CI]**.
- Server-side pairing token claim is atomic and single-use **[code]**.
- `sync_push` / `sync_pull` reject a missing, unknown or revoked device ID **[code]** (but see S3, S4).
- Sessions are encrypted at rest on both platforms **[code]**.

## 4. Critical findings

### Data loss and security (server)

Reproduced on local PostgreSQL 16 with migrations 001–009 (production is PostgreSQL 17 and its migration history differs; production was not touched). Script: `docs/audit/sync-security-repro.sql`.

| ID | Finding | Observed **[run]** |
|---|---|---|
| S1 | The client version is a local edit counter, not the server version it was based on. A device with two offline edits silently overwrites another device | first edit `CONFLICT`, second `APPLIED`; the other device's value is gone |
| S2 | Retrying a conflicted operation returns `DUPLICATE`, which both clients treat as success. A lost response silently discards the local change | `DUPLICATE` |
| S3 | A revoked device can register again under a new ID and is approved when company approval is off (the default) | new device `APPROUVÉ`, can pull records |
| S4 | RLS lets any writer update `business_records` directly, bypassing device checks, versioning and invoice recalculation | direct write succeeded |

Also **[code]**: a delete has no version check, so it beats a newer edit; an update with a higher counter revives a deleted record.

### Client

| ID | Finding **[code]** |
|---|---|
| C1 | Android background sync does nothing: `runBackgroundSync()` is empty |
| C2 | No client calls `create_pairing_token` or `claim_pairing_token`. The pairing UI creates a local token that pairs nothing, and shows technical text and a hash |
| C3 | Both clients stop downloading at the first record with an unsent, failed or conflicted local change. "Keep local" never clears the conflict, so all later changes are blocked permanently |
| C4 | Login is local-first: it needs a local account, so an existing cloud user cannot simply sign in on a new device (they must "create" a company first) |
| C5 | Sign-out keeps the cloud session, and a stored unexpired session is reused without checking the email. A second account on the same machine can be linked to the first account's workspace |
| C6 | No password reset, invitation or device-approval UI calls were found (`RecoverPasswordAsync` exists on Windows but no caller was found) |
| C7 | Android notifications are only posted from the ViewModel; no alarm scheduling or reboot rescheduling exists |
| C8 | No automatic backup was found on either platform |

## 5. UX and branding problems **[code]**

- "COMPANY GUARD" on the Windows login and sidebar, dialog titles, invoice printout, backup file filter and `.ico` path; executable name `CompanyGuard.exe`.
- Technical wording on ordinary screens: SHA-256, PBKDF2, AES-GCM, "Outbox", "SQLite locale", "Supabase", "claim_pairing_token".
- Android login text says the cloud connection is optional, which contradicts the product.
- No Connected Devices screen in the Windows navigation.

## 6. Compatibility risks

Keep unchanged: Android `applicationId`, signing certificate, Inno `AppId`, install directory, `%LocalAppData%\CompanyGuard`, database names, mutex name, `.cgbak` extension and format.
Renaming `CompanyGuard.exe` needs an upgrade step that removes the old file and updates shortcuts.
Server fixes must be new additive migrations. Old clients will be affected by S1/S4 fixes, so client and server changes must ship together.
**No production migration** until a restore of a production backup has been proven (`docs/SUPABASE_RECONCILIATION_PLAN.md`).

## 7. Build and test baseline

| Suite | Result | Source |
|---|---|---|
| Windows `dotnet test` | 7 passed, 0 failed, 0 skipped | run 50906484445 |
| Android `:app:testDebugUnitTest` | 29 passed, 0 failed, 0 skipped | run 50906484445 |
| Database & Supabase CI | success (test count not extracted) | runs 50893933679, 50893933666 |
| Real device, installer, cross-device sync | not run | — |

The existing database tests pass while S1–S4 are present.

## 8. Files to change

- Server: new migration `supabase/migrations/…010_*.sql` (base-version conflicts, delete/update rules, retry result, revocation, read-only table grants) and tests in `supabase/tests/`.
- Sync/auth: `CloudSyncService.cs`, `SupabaseGateway.cs`, `DatabaseService.cs`, `MainViewModel.cs` (Windows); `CloudSyncClient.kt`, `CompanyGuardRepository.kt`, `CloudSyncWorker.kt` (Android).
- UI/branding: `MainWindow.xaml`, `FormDialogs.cs`, `InvoicePrintService.cs`, installer `.iss`, `.csproj`; Android `res/`, `AuthScreen.kt`, `SettingsSyncScreen.kt`.

## 9. Recommended order

1. Branding (Phase 1).
2. **Server data-safety fixes S1–S4 with tests**, pulled forward ahead of the redesigns, in a separate branch.
3. Cloud-first authentication (C4–C6), then pairing (C2), then sync (C1, C3).
4. Windows and Android redesign on top of the corrected flows.
5. Modules, backup, performance, security review, testing, release.

Redesigning screens before steps 2–3 would mean rebuilding the login, device and sync screens twice.

## 10. Requirements traceability matrix

"Final status" stays open until there is test evidence.

| Requirement | Existing status | Required change | Test evidence | Final status |
|---|---|---|---|---|
| Branding, both platforms | partial | names, icons, guidelines | none | Open |
| Windows redesign | not done to spec | all screens | none | Open |
| Android redesign | not verified | all screens | none | Open |
| No technical text for users | failing (§5) | rewrite labels | none | Open |
| Cloud registration / login | local-first (C4) | cloud-first | none | Open |
| Secure session storage | implemented | keep | code only | Open |
| Password reset | no caller found | add UI, both | none | Open |
| Company isolation / RLS | policies exist; S4 | restrict writes | existing CI tests; S4 repro | Open |
| Device pairing | not connected (C2) | wire to RPCs, new UI | DB tests only | Open |
| Device revocation | bypassable (S3) | bind and block | S3 repro | Open |
| Sync both directions | partial (C1, C3) | fix | none on devices | Open |
| Conflict safety | failing (S1, S2) | base version | repro | Open |
| Deletion propagation | unsafe ordering | version check | code only | Open |
| Offline changes kept | partial (S1, S2) | fix | none | Open |
| Business modules CRUD | screens exist | verify each | not verified | Open |
| Reminders / notifications | partial (C7) | scheduling | none | Open |
| Attachments | upload/download code exists; download limit 500 | verify, paging, delete sync | none | Open |
| Backup / restore | manual code exists (C8) | automatic, prove restore | 1 Windows round-trip test | Open |
| Performance report | absent | measure on target hardware | none | Open |
| Security review | partial (this audit) | full review, dependencies | none | Open |
| Windows installer | builds; unsigned | verify install/upgrade | CI build only | Open |
| Android release APK | builds, pinned certificate | install/launch test | CI signature check | Open |
| Documentation (§16 of plan) | partial | complete | — | Open |

## 11. Blockers needing the owner

- Windows 11 PC and Android phone (or emulator) for acceptance tests.
- A restored-and-verified backup of the production database before any production migration.
- Approval of an official logo (a temporary one will be labelled as such).
- Optional Windows code-signing certificate.
