-- REVÊTEMENT — Explicitly pin search_path on the six functions flagged by Supabase.
-- This migration is intentionally limited to function configuration; it does not
-- alter function bodies, grants, table data, or application behavior.

BEGIN;

ALTER FUNCTION public.safe_uuid(TEXT) SET search_path = public, pg_temp;
ALTER FUNCTION public.current_user_id() SET search_path = public, pg_temp;
ALTER FUNCTION public.epoch_ms() SET search_path = public, pg_temp;
ALTER FUNCTION public.normalize_entity_type(TEXT) SET search_path = public, pg_temp;
ALTER FUNCTION public.compute_invoice_totals(NUMERIC, NUMERIC, NUMERIC) SET search_path = public, pg_temp;
ALTER FUNCTION public.touch_business_record() SET search_path = public, pg_temp;

COMMIT;
