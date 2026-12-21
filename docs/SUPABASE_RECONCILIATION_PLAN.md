# Supabase Hosted Database — Reconciliation Plan

## Current hosted state (verified 2026-12-21)

Project: `frmgxhcvtnugbbeubmck` (`https://frmgxhcvtnugbbeubmck.supabase.co`)

Verification command: `node supabase/tools/deploy.mjs --verify`

Results:
- Auth health: OK (email signup enabled, email confirmation ON).
- Tables: 10/13 present (`reminder_states`, `sync_conflicts`, `schema_migrations` missing).
- RPCs: 1/8 callable (`get_my_workspaces`); `create_company`, `create_invitation`, `redeem_invitation`, `register_device`, `register_document`, `sync_push`, `sync_pull` absent (PGRST202).
- Storage bucket `company-documents`: present, empty.

## Drift analysis

The hosted database has only the early migrations applied. The migration files in `supabase/migrations/` (5 files) are idempotent (`CREATE TABLE IF NOT EXISTS`, `CREATE OR REPLACE FUNCTION`, etc.). Re-running them will:
- Create the missing `schema_migrations` table.
- Create the missing RPC functions (sync, device, document, company, invitation).
- Apply storage policies.
- NOT modify or delete existing data (all statements are additive or idempotent).

## Safe reconciliation steps (NO destructive operations)

1. **Back up first.** Before any production schema change, take a logical backup:
   `pg_dump "$SUPABASE_DB_URL" --format=custom --file=backup-$(date +%Y%m%d).dump`
   Verify the backup restores to a fresh PGlite/Postgres instance.
2. **Verify current state** with `node supabase/tools/deploy.mjs --verify` (already done).
3. **Apply migrations idempotently** using the deploy tool:
   `npm --prefix supabase/tools install`
   `npm --prefix supabase/tools run deploy`
   The deploy tool applies each migration file in order; idempotent statements skip existing objects.
4. **Re-verify** with `node supabase/tools/deploy.mjs --verify`. Expected: 13/13 tables (12 public + schema_migrations), 8/8 client-facing RPCs (28 functions total).
5. **Record migration tracking.** The `schema_migrations` table will be created by the migrations themselves; do not manually insert rows claiming unapplied migrations succeeded.
6. **Test with real users** (TEST A–F acceptance procedure) on different networks.

## What must NOT happen
- No `DROP TABLE`, `DROP FUNCTION`, `TRUNCATE`, or `DELETE` on production data.
- No database reset or project recreation.
- No service_role key in clients.
- No migration marked as applied without actually running it.

## Blockers
- `SUPABASE_DB_URL` (or `SUPABASE_ACCESS_TOKEN` + `SUPABASE_DB_PASSWORD`) is not available in this environment. The owner must save it as a project secret, then run the deploy commands above.