# REVÊTEMENT — Server security migration 010 recovery

## Scope and deployment gate

Migration `20261221001000_sync_security_and_conflict_safety.sql` is additive. It leaves migrations 001–009 unchanged and adds the server-side base-version contract, request fingerprints, device-revocation enforcement, direct-write restrictions, and conflict resolution RPC.

The current Windows and Android clients have not yet been updated to send `baseVersion` for every mutation. **Do not deploy migration 010 to the live service until the Windows and Android synchronization phases have shipped and passed acceptance.** Old clients may still create records, but mutations without a server-derived `baseVersion` are rejected deliberately rather than being allowed to overwrite newer data.

No production Supabase connection, secret, policy, setting, or data was used by this branch.

## Why there is no automatic down migration

A down migration that restores the previous `sync_push`, device-registration, or table-write permissions would reopen the vulnerabilities this migration closes. It could also silently reinterpret outbox requests that were accepted under the new version contract. For that reason, do not run a downgrade that re-enables direct writes or restores the old RPC definitions.

A failed migration transaction rolls back atomically. After a committed migration, recovery is forward-only: keep client writes disabled until the issue is understood, prepare a corrected additive migration, and validate it against a restored scratch database before considering any production change.

## Backup and restore recovery procedure

Before any eventual deployment:

1. Take a custom-format backup using the approved database operator's credentials:
   `pg_dump --format=custom --no-owner --no-acl --file revetement-before-010.dump "$DATABASE_URL"`
2. Verify the archive is readable:
   `pg_restore --list revetement-before-010.dump`
3. Restore into a **new, isolated** database; never overwrite the source database during validation:
   `createdb revetement_restore_check`
   `pg_restore --no-owner --no-acl --dbname revetement_restore_check revetement-before-010.dump`
4. Run the PostgreSQL 16 integration suite against that restored database, verify companies, business records, sync operation fingerprints, conflict snapshots, and device restrictions, then discard the scratch database.
5. If recovery is needed, restore to a new database/instance and switch traffic only after an operator-approved cutover. Preserve the original database and its backup until acceptance is complete.

The CI acceptance suite implements and runs the core recovery proof on an isolated PostgreSQL 16 service: it creates a company and record, runs `pg_dump`, restores with `pg_restore` into a separate temporary database, and asserts that business data, `request_hash`, and `resolve_sync_conflict` survived. The source and restore databases are dropped after the test. This is not a production restore or a production acceptance test.

## Environment compatibility

The isolated acceptance environment is PostgreSQL 16. Existing production drift notes identify a PostgreSQL 17 production service. PostgreSQL 16 CI is the requested reproducible integration baseline; it does **not** prove production compatibility. Before a future deployment, repeat the same migration, idempotency, security, and backup/restore checks against an isolated PostgreSQL 17 clone made from a verified backup. Never use production credentials in CI.


## PostgreSQL 17 owner-provided restore and migration-history gate

This gate is mandatory before migration 010 can be considered for the hosted service. It is deliberately performed by the database owner/operator in an isolated environment. The application team must not connect to production, request a production connection string, or receive production credentials.

### Evidence the owner/operator must provide

Provide a sanitized evidence bundle, not passwords, access tokens, service-role keys, or a live connection URL:

1. **Backup identity:** source environment label, database engine/version (expected PostgreSQL 17), UTC backup timestamp, operator, backup format (custom `.dump` preferred), and whether the backup includes schema, data, large objects, and required extensions.
2. **Integrity:** SHA-256 of the original backup, output of `pg_restore --list`, `pg_dump --version`, `pg_restore --version`, and confirmation that the backup was produced from a consistent snapshot.
3. **Migration provenance:** a read-only export of the Supabase migration-history table (normally `supabase_migrations.schema_migrations`), including version, name, and any available checksum; the exact repository commit/tag used by the deployed service; and a list of migrations applied manually or outside the repository.
4. **Schema evidence:** schema-only dump, installed extension/version list, role/grant inventory with secrets removed, RLS enabled/forced status, policy definitions, function signatures/owners/security-definer flags/search paths, and indexes/constraints relevant to `business_records`, `connected_devices`, `sync_operations`, and `sync_conflicts`.
5. **Data-preservation baseline:** pre-restore row counts and key aggregates for companies, memberships, business records by entity type, device states, pairing-token states, sync-operation statuses, conflict resolution states, documents metadata, and audit history. Include min/max timestamps and representative stable IDs or hashes where disclosure is permitted.

The owner should retain the raw backup in their controlled storage. If a transfer is essential, use an owner-approved encrypted channel and restricted access; do not attach the raw production backup to a public issue, pull request, or CI artifact.

### Isolated PostgreSQL 17 procedure

1. Provision a new, private PostgreSQL 17 instance/database with no production network route and no application traffic. Match production extensions and compatible versions. Record the exact server version using `SELECT version();`.
2. Verify the backup hash before restore and compare the archive listing with the owner-provided evidence. Restore to a new scratch database, never over the source or an existing production database:
   ```bash
   sha256sum --check revetement-before-010.sha256
   pg_restore --list revetement-before-010.dump
   createdb --template=template0 revetement_pg17_acceptance
   pg_restore --no-owner --no-acl --dbname revetement_pg17_acceptance revetement-before-010.dump
   ```
3. Export the restored migration-history table and compare it with the repository's migrations 001–010. Reconcile each migration by **version, name, checksum if recorded, and actual schema effect**. Identify missing, duplicate, renamed, modified, manually applied, or partially applied migrations.
4. Do not blindly insert rows into `schema_migrations`, delete history, or mark a migration applied merely because its SQL appears to have run. If history and schema disagree, stop and have the database owner approve a documented reconciliation plan. Prefer a forward-only corrective migration after reproducing the discrepancy on a disposable copy.
5. Confirm migrations 001–009 are unchanged and correspond to the restored schema. Apply migration 010 only to the scratch database, in the intended order, using the same migration runner/version intended for deployment. Capture command output and before/after migration-history exports.
6. Run the complete PostgreSQL test suite against PostgreSQL 17, not a PostgreSQL 16 substitute:
   ```bash
   cd supabase/tests
   TEST_DATABASE_URL='postgresql://…/revetement_pg17_acceptance' npm ci
   npm test
   ```
   The database URL above is a placeholder and must remain local to the operator's environment. The suite must cover migration idempotency/upgrade, RLS and tenant isolation, all security-definer RPCs and fixed search paths, device revocation and replacement pairing, token expiry/replay, version conflicts, idempotency fingerprints/races, cursor pagination, tombstones, conflict resolution, and backup/restore.
7. Create a second custom-format backup of the migrated scratch database, restore it into another fresh PostgreSQL 17 database, and repeat the security/sync smoke tests. Confirm that `request_hash`, conflict snapshots/resolution state, device revocation state, and existing sync history survived.
8. Compare post-migration row counts and aggregates with the baseline. Explain every expected difference (for example, newly added nullable/defaulted columns) and prove there was no unexplained loss or mutation of existing companies, records, documents metadata, audit rows, devices, sync operations, or conflicts.
9. Retain the evidence bundle: server versions, backup hashes/listings, migration-history diff, migration runner output, test TAP/JUnit report, RLS/privilege/function inventory, before/after data comparison, second backup/restore output, and operator sign-off.

### Acceptance decision

A PostgreSQL 16 CI pass is not PostgreSQL 17 evidence. Until the owner-provided backup has been restored and validated as above, the PostgreSQL 17 compatibility gate remains **UNPROVEN** and production deployment remains **NOT APPROVED**. No production migration or data change is authorized by this document.
