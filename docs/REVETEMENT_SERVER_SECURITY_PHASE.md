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
