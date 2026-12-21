-- REVÊTEMENT — Phase 1 : durcissement sécurité Supabase (additif, idempotent)
-- Migration additive : ne réécrit aucune migration déjà déployée.
-- 1) Verrouillage de public.schema_migrations (RLS + révocation totale côté client).
-- 2) Pinning de search_path sur les 6 fonctions signalées.
-- 3) Séparation des RPC client (allowlist) des helpers internes : révocation EXECUTE.
-- 4) Conservation de l'accès pour le propriétaire/admin (connexion SUPABASE_DB_URL).

BEGIN;

-- ============================================================
-- 0. Table de suivi des migrations (créée si absente, pour portabilité)
-- ============================================================
CREATE TABLE IF NOT EXISTS public.schema_migrations (
  name TEXT PRIMARY KEY,
  applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ============================================================
-- 1. schema_migrations : historique de migration, réservé à l'admin
-- ============================================================
ALTER TABLE public.schema_migrations ENABLE ROW LEVEL SECURITY;

-- Aucune politique client : aucun accès via anon/authenticated.
-- (La connexion propriétaire/admin contourne RLS.)

-- Révocation complète pour tous les rôles client
REVOKE ALL ON TABLE public.schema_migrations FROM PUBLIC;
REVOKE ALL ON TABLE public.schema_migrations FROM anon;
REVOKE ALL ON TABLE public.schema_migrations FROM authenticated;

-- ============================================================
-- 2. Pinning search_path sur les 6 fonctions signalées
-- ============================================================

CREATE OR REPLACE FUNCTION public.safe_uuid(p_text TEXT)
RETURNS UUID
LANGUAGE sql
IMMUTABLE
SET search_path = public, pg_temp
AS $$
  SELECT CASE
    WHEN p_text ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
      THEN p_text::uuid
    ELSE NULL
  END;
$$;

CREATE OR REPLACE FUNCTION public.current_user_id()
RETURNS UUID
LANGUAGE sql
STABLE
SET search_path = public, pg_temp
AS $$
  SELECT auth.uid();
$$;

CREATE OR REPLACE FUNCTION public.epoch_ms()
RETURNS BIGINT
LANGUAGE sql
STABLE
SET search_path = public, pg_temp
AS $$
  SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint;
$$;

CREATE OR REPLACE FUNCTION public.normalize_entity_type(p_entity_type TEXT)
RETURNS TEXT
LANGUAGE sql
IMMUTABLE
SET search_path = public, pg_temp
AS $$
  SELECT CASE upper(btrim(COALESCE(p_entity_type, '')))
    WHEN 'COMPANY' THEN 'COMPANY'
    WHEN 'EMPLOYEE' THEN 'EMPLOYEE'
    WHEN 'EMPLOYÉ' THEN 'EMPLOYEE'
    WHEN 'VEHICLE' THEN 'VEHICLE'
    WHEN 'VÉHICULE' THEN 'VEHICLE'
    WHEN 'EQUIPMENT' THEN 'EQUIPMENT'
    WHEN 'ÉQUIPEMENT' THEN 'EQUIPMENT'
    WHEN 'CONTRACT' THEN 'CONTRACT'
    WHEN 'CONTRAT' THEN 'CONTRACT'
    WHEN 'DOCUMENT' THEN 'DOCUMENT'
    WHEN 'TASK' THEN 'TASK'
    WHEN 'TÂCHE' THEN 'TASK'
    WHEN 'APPOINTMENT' THEN 'APPOINTMENT'
    WHEN 'RENDEZ-VOUS' THEN 'APPOINTMENT'
    WHEN 'STOCK' THEN 'STOCK'
    WHEN 'INVOICE' THEN 'INVOICE'
    WHEN 'FACTURE' THEN 'INVOICE'
    ELSE NULL
  END;
$$;

CREATE OR REPLACE FUNCTION public.compute_invoice_totals(
  p_subtotal_ht NUMERIC,
  p_discount_percent NUMERIC DEFAULT 0,
  p_vat_rate_percent NUMERIC DEFAULT 19
)
RETURNS TABLE (taxable_ht NUMERIC, vat_amount NUMERIC, total_ttc NUMERIC)
LANGUAGE plpgsql
IMMUTABLE
SET search_path = public, pg_temp
AS $$
DECLARE
  sub_cents BIGINT;
  disc_bp BIGINT;
  vat_bp BIGINT;
  disc_cents BIGINT;
  taxable_cents BIGINT;
  vat_cents BIGINT;
  total_cents BIGINT;
BEGIN
  IF p_subtotal_ht IS NULL OR p_subtotal_ht < 0 THEN
    RAISE EXCEPTION 'Montant HT invalide.' USING ERRCODE = '22023';
  END IF;
  IF COALESCE(p_discount_percent, 0) < 0 OR COALESCE(p_discount_percent, 0) > 100 THEN
    RAISE EXCEPTION 'Remise invalide.' USING ERRCODE = '22023';
  END IF;
  IF COALESCE(p_vat_rate_percent, 0) < 0 OR COALESCE(p_vat_rate_percent, 0) > 50 THEN
    RAISE EXCEPTION 'Taux de TVA invalide.' USING ERRCODE = '22023';
  END IF;

  sub_cents := round(p_subtotal_ht * 100)::bigint;
  disc_bp := least(10000, greatest(0, round(COALESCE(p_discount_percent, 0) * 100)::bigint));
  vat_bp := least(5000, greatest(0, round(COALESCE(p_vat_rate_percent, 19) * 100)::bigint));

  disc_cents := (sub_cents * disc_bp + 5000) / 10000;
  taxable_cents := sub_cents - disc_cents;
  vat_cents := (taxable_cents * vat_bp + 5000) / 10000;
  total_cents := taxable_cents + vat_cents;

  taxable_ht := taxable_cents::numeric / 100;
  vat_amount := vat_cents::numeric / 100;
  total_ttc := total_cents::numeric / 100;
  RETURN NEXT;
END;
$$;

CREATE OR REPLACE FUNCTION public.touch_business_record()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    NEW.version := GREATEST(COALESCE(NEW.version, 1), 1);
    NEW.updated_at := GREATEST(COALESCE(NEW.updated_at, 0), public.epoch_ms());
    RETURN NEW;
  END IF;
  NEW.updated_at := GREATEST(COALESCE(NEW.updated_at, 0), OLD.updated_at + 1, public.epoch_ms());
  IF NEW.version IS NULL OR NEW.version <= OLD.version THEN
    NEW.version := OLD.version + 1;
  END IF;
  RETURN NEW;
END;
$$;

-- ============================================================
-- 3. Révocation EXECUTE sur les helpers internes
--    (anon + authenticated). Rôles RLS et RPC SECURITY DEFINER
--    conservent l'accès via le propriétaire.
-- ============================================================
REVOKE EXECUTE ON FUNCTION public.epoch_ms() FROM PUBLIC, anon;
REVOKE EXECUTE ON FUNCTION public.current_user_id() FROM PUBLIC, anon, authenticated;
REVOKE EXECUTE ON FUNCTION public.normalize_entity_type(TEXT) FROM PUBLIC, anon, authenticated;
REVOKE EXECUTE ON FUNCTION public.compute_invoice_totals(NUMERIC, NUMERIC, NUMERIC) FROM PUBLIC, anon, authenticated;
REVOKE EXECUTE ON FUNCTION public.touch_business_record() FROM PUBLIC, anon;

-- ============================================================
-- 4. Allowlist explicite des RPC client
-- ============================================================
-- Révoquer l'exécution publique par défaut sur toutes les fonctions,
-- puis accorder uniquement les 8 RPC client à authenticated.
DO $$
DECLARE
  f RECORD;
BEGIN
  FOR f IN
    SELECT p.oid::regprocedure AS sig
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'public'
  LOOP
    BEGIN
      EXECUTE format('REVOKE EXECUTE ON FUNCTION %s FROM PUBLIC, anon', f.sig);
    EXCEPTION WHEN OTHERS THEN
      -- Ignorer les fonctions sans privilège PUBLIC (trigger, etc.)
      NULL;
    END;
  END LOOP;
END $$;

GRANT EXECUTE ON FUNCTION public.get_my_workspaces() TO authenticated;
GRANT EXECUTE ON FUNCTION public.create_company(TEXT, TEXT, TEXT, TEXT, NUMERIC) TO authenticated;
GRANT EXECUTE ON FUNCTION public.create_invitation(UUID, TEXT, TEXT, INTEGER) TO authenticated;
GRANT EXECUTE ON FUNCTION public.redeem_invitation(TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.register_device(UUID, UUID, TEXT, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.register_document(UUID, UUID, TEXT, TEXT, TEXT, BIGINT, TEXT, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push(UUID, UUID, JSONB) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull(UUID, BIGINT, TEXT, TEXT, INTEGER) TO authenticated;

-- RPC client supplémentaires (appairage, membres, paramètres)
GRANT EXECUTE ON FUNCTION public.update_company_settings(UUID, TEXT, TEXT, TEXT, NUMERIC, BOOLEAN) TO authenticated;
GRANT EXECUTE ON FUNCTION public.revoke_invitation(UUID) TO authenticated;
GRANT EXECUTE ON FUNCTION public.set_member_role(UUID, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.remove_member(UUID) TO authenticated;
GRANT EXECUTE ON FUNCTION public.set_device_approval(UUID, BOOLEAN) TO authenticated;
GRANT EXECUTE ON FUNCTION public.create_pairing_token(UUID, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.revoke_pairing_token(UUID) TO authenticated;
GRANT EXECUTE ON FUNCTION public.claim_pairing_token(TEXT, TEXT, TEXT) TO authenticated;

-- Helpers RLS et triggers : accessibles à authenticated (requis par les politiques RLS, défauts et triggers)
GRANT EXECUTE ON FUNCTION public.epoch_ms() TO authenticated;
GRANT EXECUTE ON FUNCTION public.safe_uuid(TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.touch_business_record() TO authenticated;
GRANT EXECUTE ON FUNCTION public.company_role(UUID) TO authenticated;
GRANT EXECUTE ON FUNCTION public.is_company_member(UUID) TO authenticated;
GRANT EXECUTE ON FUNCTION public.has_company_role(UUID, TEXT[]) TO authenticated;
GRANT EXECUTE ON FUNCTION public.can_write_company(UUID) TO authenticated;
GRANT EXECUTE ON FUNCTION public.can_manage_company(UUID) TO authenticated;
GRANT EXECUTE ON FUNCTION public.is_company_owner(UUID) TO authenticated;

COMMIT;
