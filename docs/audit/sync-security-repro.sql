-- Reproduction of audit findings S1-S4. Run ONLY against a throwaway local PostgreSQL:
-- apply BOOTSTRAP_SQL from supabase/tests/harness.mjs, then supabase/migrations/*.sql, then:
--   psql -v ON_ERROR_STOP=1 -q -At -f docs/audit/sync-security-repro.sql
\set QUIET on
\pset footer off
INSERT INTO auth.users(id,email) VALUES ('11111111-1111-1111-1111-111111111111','owner@x.test') ON CONFLICT DO NOTHING;
SET request.jwt.claims = '{"sub":"11111111-1111-1111-1111-111111111111","email":"owner@x.test"}';
SET ROLE authenticated;
SELECT public.create_company('Demo','Owner','Services','DZD',19) AS cid \gset
SELECT device_id AS da FROM public.register_device(:'cid', gen_random_uuid(),'PC','WINDOWS') \gset
SELECT device_id AS db FROM public.register_device(:'cid', gen_random_uuid(),'Phone','ANDROID') \gset
\echo === 1. stale offline edits overwrite another device
SELECT public.sync_push(:'cid',:'da','[{"id":"1","idempotencyKey":"k1","entityType":"EMPLOYEE","entityId":"e1","operation":"CREATE","payload":{"version":1,"fullName":"original"}}]')->'results'->0->>'status';
SELECT public.sync_push(:'cid',:'da','[{"id":"2","idempotencyKey":"k2","entityType":"EMPLOYEE","entityId":"e1","operation":"UPDATE","payload":{"version":2,"fullName":"edit from PC"}}]')->'results'->0->>'status';
SELECT r->>'status' FROM jsonb_array_elements(public.sync_push(:'cid',:'db','[{"id":"3","idempotencyKey":"k3","entityType":"EMPLOYEE","entityId":"e1","operation":"UPDATE","payload":{"version":2,"fullName":"phone edit 1"}},{"id":"4","idempotencyKey":"k4","entityType":"EMPLOYEE","entityId":"e1","operation":"UPDATE","payload":{"version":3,"fullName":"phone edit 2"}}]')->'results') r;
SELECT version, payload_json->>'fullName' AS server_value FROM public.business_records WHERE id='e1';
\echo === 2. retry of a conflicted operation (lost response)
SELECT public.sync_push(:'cid',:'db','[{"id":"3","idempotencyKey":"k3","entityType":"EMPLOYEE","entityId":"e1","operation":"UPDATE","payload":{"version":2,"fullName":"phone edit 1"}}]')->'results'->0->>'status' AS retry_status;
\echo === 3. revoked device registers again under a new id
SELECT public.set_device_approval(:'db', false);
SELECT approval_status, device_id AS dc FROM public.register_device(:'cid', gen_random_uuid(),'Phone','ANDROID') \gset
\echo new device status: :approval_status
SELECT jsonb_array_length(public.sync_pull(:'cid',0,'','',200,:'dc')->'changes') AS records_readable;
\echo === 4. direct table write without any device
UPDATE public.business_records SET payload_json='{"fullName":"direct write"}' WHERE id='e1';
SELECT version, payload_json->>'fullName' AS server_value FROM public.business_records WHERE id='e1';
