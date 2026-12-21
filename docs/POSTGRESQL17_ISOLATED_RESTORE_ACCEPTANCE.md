# REVÊTEMENT — PostgreSQL 17 isolated production-compatibility gate

## Status and non-negotiable boundary

This document is a pre-deployment evidence checklist, not proof that PostgreSQL 17 has been tested. The hosted production database must not be contacted by this procedure. Do not use a production URL, service-role key, database password, or production Supabase CLI link in a developer shell, CI job, or test fixture.

Migration 010 is not approved for hosted deployment until this gate is completed against an owner-provided, verified backup restored into a separate PostgreSQL 17 instance. PostgreSQL 16 CI remains useful regression evidence, but is not a substitute.

## 1. Evidence required from the database owner

Obtain the following through the owner's approved secure backup-transfer process:

1. A PostgreSQL custom-format backup made from the intended production database, with the backup time (UTC), source PostgreSQL exact version, pg_dump version, backup operator, and database identity recorded.
2. The backup's SHA-256 checksum and the checksum verified after transfer.
3. A successful pg_restore --list output, retained with the test record.
4. The migration provenance evidence:
   - the exact migration files and release/repository commit that the owner believes were applied;
   - a read-only export of the migration-history table(s), including their actual table definitions and rows;
   - any manual SQL changes, dashboard edits, hotfixes, extensions, custom roles, grants, RLS policies, triggers, or functions not represented by migration files;
   - the known differences between the deployed schema and repository migrations 001–009.
5. A written owner confirmation that the backup is complete, restorable, and approved for isolated testing. No credentials are included in that confirmation.

Do not infer migration history from filenames alone. Do not assume the migration-history table's schema; inspect it after restore. If history is missing, inconsistent, or cannot be tied to an exact deployed state, stop and request an owner-led reconciliation.

## 2. Restore into a disposable PostgreSQL 17 environment

Use a dedicated, isolated host or container with no route to production. Pin the exact PostgreSQL 17 minor version used for the test and record it. Example using Docker on a machine where Docker is installed:

    sha256sum --check owner-backup.dump.sha256
    pg_restore --list owner-backup.dump > backup-contents.txt

    docker volume create revetement-pg17-scratch
    docker run --name revetement-pg17-scratch \
      --detach \
      --network none \
      --env POSTGRES_PASSWORD='local-test-only-password' \
      --env POSTGRES_DB=revetement_scratch \
      --mount source=revetement-pg17-scratch,target=/var/lib/postgresql/data \
      postgres:17

    # Wait for pg_isready, then restore only into this new scratch database:
    pg_restore --verbose --no-owner --no-acl \
      --dbname='postgresql://postgres:local-test-only-password@localhost:5432/revetement_scratch' \
      owner-backup.dump

The example password is disposable and must never be reused. In a stricter environment, use a private Unix socket or isolated network namespace rather than publishing a port. Preserve the original backup unchanged. Never restore over an existing database.

Record:
- exact server version from SHOW server_version;
- database encoding, locale/collation, installed extensions and versions;
- restore exit code and logs;
- source and restored backup SHA-256 values;
- counts and stable checksums/summaries for companies, members, business records, documents, connected devices, pairing tokens, sync operations, and sync conflicts.

Do not publish business data in CI logs or attach a raw production backup to a GitHub artifact.

## 3. Reconcile migration provenance before applying anything

On the restored scratch database only:

1. Inspect the migration-history table's schema and rows. Determine which migrations 001–009 were actually applied, and whether their recorded names/versions match the repository.
2. Compare the restored schema with the exact SQL definitions from the owner's deployed release. Inspect tables, columns, constraints, indexes, functions, triggers, RLS enablement and policies, grants, and extensions.
3. Identify out-of-band changes and record each as either:
   - already present and equivalent;
   - intentionally different and requiring an additive reconciliation migration; or
   - unknown, in which case stop.
4. Do not edit migration files 001–009. Do not use supabase migration repair, manually insert migration-history rows, or mark migrations as applied merely to make the CLI output green.
5. Have the owner and database operator approve a written reconciliation map before proceeding.

If the database already contains some or all of migration 010's effects, do not apply 010 blindly. Compare the actual definitions and data changes with migration 010 and create an owner-reviewed forward-only reconciliation plan. Never run a down migration that restores unsafe direct writes or the old sync RPC contract.

## 4. Apply migration 010 on the isolated restored database

Only after provenance is reconciled:

1. Save a second pre-migration scratch backup.
2. Apply migration 010 to the restored scratch database using the exact SQL from the reviewed branch commit. Record the commit SHA, migration checksum, command, timestamp, and output.
3. Confirm migrations 001–009 remain byte-for-byte unchanged in the repository history.
4. Re-run the migration idempotency check against scratch. A second application must either be intentionally idempotent or be refused in a documented way; do not conceal partial failures.
5. Compare row counts and data checksums before and after. Verify that existing business data, document metadata, sync history, device history, and unresolved conflict snapshots are preserved.

## 5. Required PostgreSQL 17 test evidence

Run the full server suite against the restored PostgreSQL 17 scratch database, not an empty schema alone. The evidence package must include:

- tenant isolation and cross-company access denial;
- RLS and direct table-write denial;
- SECURITY DEFINER function execution privileges and fixed search paths;
- device identity binding, approval and revocation;
- revoked-device re-enrolment denial;
- atomic one-time pairing, replay denial and expiry;
- stale base-version conflict detection;
- same-key retry idempotency and different-content key-reuse rejection;
- concurrent push, pull, revoke, pairing and conflict-resolution race tests;
- KEEP_LOCAL and KEEP_SERVER, including retries and stale-resolution refusal;
- cursor pagination with equal timestamps and tombstone propagation;
- account sign-out/switch isolation;
- backup/restore after migration, with sync operation fingerprints and conflict snapshots intact.

Capture exact totals (passed, failed, skipped), test command, PostgreSQL version, commit SHA, and CI/run URL. Redact tenant data, tokens, connection strings, and personal information.

## 6. Final acceptance and deployment decision

The owner/operator must sign off on all of the following:

- backup checksum and restore verified;
- migration provenance reconciled and documented;
- migration 010 applied successfully to the isolated PostgreSQL 17 restore;
- all PostgreSQL 17 security/sync tests pass with zero unexplained skips;
- before/after data-preservation checks pass;
- rollback/recovery is forward-only and tested using a separate restored copy;
- Windows and Android clients pass the complete baseVersion/deviceId/conflict contract tests against the same isolated server;
- no unresolved critical security finding remains.

Only then may a separate deployment proposal be prepared. This document does not authorize deployment, migration-history repair, production access, release publication, or a merge to main.
