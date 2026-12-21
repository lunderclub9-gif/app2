# REVÊTEMENT — Post-merge verification audit (2026-12-21)

Repository: `lunderclub9-gif/app2`  
Audited branch: `main`  
Audited commit: `bc8bd90aa3ed673cd45f42f832ceb4d68ef56fdd`  
Supabase project: `frmgxhcvtnugbbeubmck` (`compny`, eu-west-1)  
Audit mode: read-only for Supabase production. No SQL writes, migrations, releases, or production data changes were made.

## 1. Main build run

Workflow: [Automatic Windows + Android Releases](https://github.com/lunderclub9-gif/app2/actions/runs/50897961722)

### Windows
- Job completed successfully.
- Restore, Release build, tests, self-contained publish, and Inno Setup installer creation passed.
- Artifact: `windows-release` (45 MB installer plus SHA-256 file).
- Installer: `Revetement-Setup-1.0.0.exe`.
- Installer SHA-256: `cad3c1496a9541accb1d7d6e6bbf94b80f9d3ac5d2e07faa4133c6bc1b60681c`.
- The checksum computed after downloading and extracting the artifact matched the accompanying `.sha256` file.
- Authenticode certificate is not configured. The workflow explicitly reports that the installer is unsigned; Windows SmartScreen warnings are expected. Do not describe the installer as Authenticode-signed.
- The separate Windows-only workflow also completed successfully: **7/7 xUnit tests passed, 0 failed, 0 errors**, installer size/hash validation passed, and the installer artifact was uploaded.
- Separate Windows-only artifact SHA-256: `b082168c2eca5794c995cd255c7d4114a7f0b1173567fc90bc5e308d736ce8c8` (its own build output; do not confuse it with the combined workflow artifact hash above).

### Android
- Job completed with failure at **Verify APK signatures and compute SHA-256**.
- Android unit/Robolectric tests: **29 passed, 0 failed, 0 errors, 0 skipped**, independently counted from the uploaded JUnit XML files.
- Android lint passed.
- Debug APK and release APK Gradle tasks both completed successfully.
- The permanent keystore secret was decoded successfully and APK signature verification reported one signer and a valid v2 signature.
- The release APK signer certificate fingerprint did **not** match the permanent owner certificate fingerprint pinned by the workflow. The artifact upload steps were skipped because this check failed.
- Do not distribute the generated APKs. Do not weaken or bypass the certificate check. Resolve by verifying the configured permanent keystore secret against the owner's original signing certificate and correcting the mismatched GitHub secret/configuration only after the owner confirms the intended certificate.

Android test artifact: `android-test-results` (retained for seven days).

### Separate Windows workflow
Workflow: [Build Windows Desktop V1](https://github.com/lunderclub9-gif/app2/actions/runs/50897960786)

The independent Windows packaging workflow completed successfully, including Inno Setup compilation, installer size/SHA-256 verification, and upload of both installer and test-result artifacts. The standalone Windows artifact was downloaded; its included checksum file matched the computed installer SHA-256.

No GitHub Release was published by the combined workflow.

## 2. Supabase production state — fresh read-only inspection

Project `frmgxhcvtnugbbeubmck` is `ACTIVE_HEALTHY`, PostgreSQL `17.12.0.010`, region `eu-west-1`.

The earlier reconciliation document stated that production RPCs were still missing or insecure. A fresh query of the live `pg_proc` definitions shows that those specific statements are now stale:

- `claim_pairing_token(text,text,text)` reads `companies.require_device_approval` and returns `EN_ATTENTE` when approval is required.
- `sync_push(uuid,uuid,jsonb)` rejects a NULL device ID and validates device company, owner, revocation, and approval status.
- `sync_pull(uuid,bigint,text,text,integer,uuid)` exposes six parameters, requires a device ID, and validates device company, owner, revocation, and approval status.
- The six previously flagged helpers (`safe_uuid`, `current_user_id`, `epoch_ms`, `normalize_entity_type`, `compute_invoice_totals`, `touch_business_record`) currently have `search_path=public, pg_temp`.

These checks establish the current function definitions, not a full end-to-end Windows↔Android synchronization test.

### Migration history is still unreconciled

- `public.schema_migrations` contains the five initial entries 001–005.
- Supabase CLI migration history lists `20261221201412 protect_schema_migrations` only. This is a separate history from the custom `public.schema_migrations` table.
- The live RPC definitions contain later device-approval and device-bound sync behavior even though the custom migration history still records only 001–005. Therefore the live database contains changes whose migration provenance is not fully documented.
- Do not mark migrations as applied manually or replay DDL blindly. First identify the exact migration files and compare their SQL with the live definitions, then establish a clean migration-history reconciliation plan.

### Security and performance findings

- Critical security findings: **0** in the current Supabase security issue check.
- The security advisor reports **22 public SECURITY DEFINER functions executable by authenticated**. This is not automatically a vulnerability: the RPCs may intentionally be callable by authenticated users and enforce company ownership/role checks internally. Review each function body and grants individually; do not revoke all functions globally.
- The `public.schema_migrations` table has RLS enabled and no policies. This is an informational finding and is consistent with a private migration ledger if grants remain restricted.
- Performance advisor: two RLS init-plan warnings on `profiles_select_self` and `profiles_update_self`, plus ten unindexed foreign keys. These are optimization tasks, not proof of broken synchronization.
- Unused-index notices are informational; do not drop indexes solely because a new/empty project has not used them yet.

The key RPCs and six helper search paths were inspected directly from `pg_proc`. No test rows were inserted. The principal business tables inspected contained zero rows at audit time.

## 3. Backup and restore status

The repository's `supabase/scripts/backup.sh` and `restore.sh` use the local Docker Compose PostgreSQL container. They create an encrypted local dump (AES-256-CBC with PBKDF2) and verify SHA-256 when the sidecar exists.

This is not proof of a complete backup/restore of the hosted Supabase PostgreSQL 17 project. No production dump was downloaded, no production data was restored, and no hosted data was changed during this audit.

Before calling Backup/Restore complete:
1. Obtain an owner-controlled logical backup of the hosted PostgreSQL 17 database without putting its connection string or password in chat, source control, or CI logs.
2. Verify the archive and checksum.
3. Restore it into an isolated PostgreSQL 17 instance.
4. Verify schemas, tables, constraints, expected row counts, functions, and representative application queries.
5. Record the restore result and elapsed time.
6. Only then plan any production DDL or migration-history repair, with explicit owner approval.

## 4. Remaining blockers

1. **Android signing:** resolve the permanent certificate fingerprint mismatch without bypassing verification, then rerun the Android workflow and verify the new APK signatures and SHA-256 files.
2. **Windows signing:** optional Authenticode signing is not configured. The current installer is valid by build/checksum but unsigned.
3. **Supabase migration provenance:** reconcile the five custom migration records, one CLI migration record, and live RPC definitions. No production migration should be replayed blindly.
4. **Backup/Restore:** prove a hosted PostgreSQL 17 backup restoration in isolation.
5. **Real device acceptance:** install on the owner's Windows 11 PC and Android phone; test login, pairing, approvals, offline edits, sync in both directions, documents, reminders, and conflict handling.
6. **Release:** no public GitHub Release is authorized or published by this audit.

## 5. Safety boundary

This audit did not:
- modify the production Supabase database;
- apply or mark migrations;
- rotate or replace signing keys;
- weaken APK fingerprint verification;
- publish a GitHub Release;
- merge any pull request or modify `main`.

All production and release changes remain gated on explicit owner approval and the required verification evidence.
