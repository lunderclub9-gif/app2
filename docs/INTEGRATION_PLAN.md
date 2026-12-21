# Integration plan — feature branches (NOT merged)

Owner approval is required before any merge. No merge is performed by this plan.

## Branches and tips

| Branch | Tip commit | Scope | Depends on |
|---|---|---|---|
| feature/supabase-phase1-schema-rls | (merged via PR #4) | Migrations + RLS | main |
| feature/supabase-client-integration | (merged via PR #5) | Client sync code | main |
| feature/automatic-release-pipeline | (merged via PR #6) | CI release | main |
| feature/company-guard-cloud-connectivity-repair | eaaf9cc | Cloud sync fixes + tests + reconciliation | main |
| feature/windows-desktop-redesign | f9451af | BLUE COMMAND theme (XAML only) | main |
| feature/android-premium-redesign | 2abaeeb | REVÊTEMENT palette + branding (Color.kt, strings.xml, screens) | main |
| feature/revetement-rebranding | a607b41 | Empty (blocked on logo asset) | main |
| feature/production-code-signing | 050b739 | Signing CI + docs | main |
| feature/phase2-hosted-supabase | 2d9c4af | deploy.mjs + docs + idempotency test | main |

## Overlapping files (reconcile on merge)

1. `.github/workflows/server-ci.yml`
   - Modified by: feature/phase2-hosted-supabase (grep-based OpenAPI check) and feature/company-guard-cloud-connectivity-repair (python3-based check).
   - Resolution: keep the cloud-repair version (python3). It avoids the YAML colon-space parsing issue and is more robust.

2. `supabase/tests/tests/migrations-idempotency.test.mjs`
   - Modified by: feature/phase2-hosted-supabase (simple version) and feature/company-guard-cloud-connectivity-repair (comprehensive version: 2 tests, 6 tables + 5 RPCs + file count).
   - Resolution: keep the cloud-repair version.

3. `app/build.gradle.kts`
   - Modified by: feature/production-code-signing (KEY_ALIAS env var).
   - No conflict with other branches.

## Recommended merge order

1. feature/company-guard-cloud-connectivity-repair (cloud fixes + reconciliation) — first, because it contains the verifier and test updates.
2. feature/phase2-hosted-supabase — after, resolving the two overlapping files by keeping cloud-repair versions.
3. feature/windows-desktop-redesign — independent (XAML only).
4. feature/android-premium-redesign — independent (UI only).
5. feature/production-code-signing — independent (CI + docs).
6. feature/revetement-rebranding — only after the REVÊTEMENT logo asset is provided.
7. feature/supabase-client-integration and feature/supabase-phase1-schema-rls — already merged.

## Isolation rules

- Branding (REVÊTEMENT) changes must not touch cloud sync, database, or Supabase code.
- Cloud/database changes must not touch theme or branding files.
- Code-signing changes must not touch app logic.
- The Android `applicationId` and data-storage identifiers must not change (per rebranding rule).

## What is verified vs code-complete vs blocked

### Verified (ran locally)
- PGlite test suite: 20/20 pass (including new idempotency test).
- Server API tests: 5/5 pass.
- Windows Release build: 0 errors.
- All 6 GitHub Actions YAML files parse.
- Hosted verify: 12/13 tables, 1/8 RPCs (read-only, publishable key only).
- Idempotency: migrations re-apply cleanly (tested).

### Code-complete (not run)
- Android build (no JDK in environment).
- Windows tests (WindowsDesktop runtime missing on Linux).
- Cloud-first auth rewrite (not started).
- Real pairing UI wiring (not started).
- SQLCipher at-rest encryption (not started).
- "Garder serveur" re-download (not started).

### Blocked (owner action required)
- Hosted migration deployment (needs SUPABASE_DB_URL secret).
- Real E2E cross-network sync (needs deployed schema + devices).
- Android signing (needs ANDROID_RELEASE_KEYSTORE_BASE64 + passwords).
- Windows Authenticode (needs WINDOWS_CERT_BASE64 + password; optional).
- REVÊTEMENT logo asset (missing; visual rebrand blocked).
- Email confirmation SMTP (if keeping confirm-email enabled).

## Owner actions before integration
1. Save SUPABASE_DB_URL as a project secret.
2. Run deploy + verify on hosted DB.
3. Run acceptance tests TEST A–F on real devices on different networks.
4. (Optional) Add Android signing secrets and Windows cert secrets.
5. Provide the REVÊTEMENT logo asset.
6. Approve each PR merge individually.