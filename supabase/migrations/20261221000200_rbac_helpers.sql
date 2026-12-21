-- COMPANY GUARD — Phase 1 : fonctions utilitaires RBAC et isolation multi-entreprises
-- Toutes les fonctions sont SECURITY DEFINER avec search_path figé pour éviter
-- la récursion RLS sur company_members et toute injection de schéma.

BEGIN;

CREATE OR REPLACE FUNCTION public.safe_uuid(p_text TEXT)
RETURNS UUID
LANGUAGE sql
IMMUTABLE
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
AS $$
  SELECT auth.uid();
$$;

-- Rôle actif de l'utilisateur courant dans une entreprise (NULL si non membre).
CREATE OR REPLACE FUNCTION public.company_role(p_company UUID)
RETURNS TEXT
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT m.role
  FROM public.company_members m
  WHERE m.company_id = p_company
    AND m.user_id = auth.uid()
    AND m.is_active = true
  LIMIT 1;
$$;

CREATE OR REPLACE FUNCTION public.is_company_member(p_company UUID)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT p_company IS NOT NULL AND public.company_role(p_company) IS NOT NULL;
$$;

CREATE OR REPLACE FUNCTION public.has_company_role(p_company UUID, p_roles TEXT[])
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT p_company IS NOT NULL
     AND COALESCE(public.company_role(p_company) = ANY (COALESCE(p_roles, '{}'::text[])), false);
$$;

-- Écriture métier : PROPRIÉTAIRE, ADMIN, GESTIONNAIRE
CREATE OR REPLACE FUNCTION public.can_write_company(p_company UUID)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT public.has_company_role(p_company, ARRAY['PROPRIÉTAIRE', 'ADMIN', 'GESTIONNAIRE']);
$$;

-- Administration (membres, appareils, invitations, suppression) : PROPRIÉTAIRE, ADMIN
CREATE OR REPLACE FUNCTION public.can_manage_company(p_company UUID)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT public.has_company_role(p_company, ARRAY['PROPRIÉTAIRE', 'ADMIN']);
$$;

CREATE OR REPLACE FUNCTION public.is_company_owner(p_company UUID)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT public.has_company_role(p_company, ARRAY['PROPRIÉTAIRE']);
$$;

-- Type d'entité canonique (accepte les libellés français utilisés par la corbeille Windows/Android).
CREATE OR REPLACE FUNCTION public.normalize_entity_type(p_entity_type TEXT)
RETURNS TEXT
LANGUAGE sql
IMMUTABLE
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

-- Calcul exact HT / remise / TVA / TTC en centimes (miroir du serveur Node.js et des clients).
CREATE OR REPLACE FUNCTION public.compute_invoice_totals(
  p_subtotal_ht NUMERIC,
  p_discount_percent NUMERIC DEFAULT 0,
  p_vat_rate_percent NUMERIC DEFAULT 19
)
RETURNS TABLE (taxable_ht NUMERIC, vat_amount NUMERIC, total_ttc NUMERIC)
LANGUAGE plpgsql
IMMUTABLE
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

COMMIT;
