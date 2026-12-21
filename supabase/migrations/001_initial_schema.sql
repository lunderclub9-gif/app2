-- COMPANY GUARD V2 — Schéma PostgreSQL / Supabase auto-hébergé (v2 aligné sur Room Android)
-- Ne nécessite AUCUN serveur pendant le développement.

CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE IF NOT EXISTS companies (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL,
    sector TEXT NOT NULL DEFAULT 'Services',
    tax_id TEXT DEFAULT '',
    address TEXT DEFAULT '',
    phone TEXT DEFAULT '',
    email TEXT DEFAULT '',
    currency TEXT NOT NULL DEFAULT 'DZD',
    default_vat_rate NUMERIC(5,2) NOT NULL DEFAULT 19.00,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS company_members (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    full_name TEXT NOT NULL,
    email TEXT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('PROPRIÉTAIRE','ADMIN','GESTIONNAIRE','LECTEUR')),
    is_active BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(company_id, user_id)
);

CREATE TABLE IF NOT EXISTS connected_devices (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    device_name TEXT NOT NULL,
    platform TEXT NOT NULL CHECK (platform IN ('WINDOWS','ANDROID')),
    pairing_code TEXT DEFAULT '',
    approval_status TEXT NOT NULL DEFAULT 'EN_ATTENTE' CHECK (approval_status IN ('APPROUVÉ','EN_ATTENTE','RÉVOQUÉ')),
    is_revoked BOOLEAN NOT NULL DEFAULT false,
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_sync_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS pairing_sessions (
    token_hash TEXT PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    created_by UUID NOT NULL REFERENCES auth.users(id),
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS employees (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    full_name TEXT NOT NULL,
    job_title TEXT NOT NULL,
    department TEXT NOT NULL DEFAULT 'Opérations',
    phone TEXT DEFAULT '',
    email TEXT DEFAULT '',
    contract_type TEXT DEFAULT 'CDI',
    status TEXT DEFAULT 'ACTIF',
    document_expiry_at TIMESTAMPTZ,
    notes TEXT DEFAULT '',
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS vehicles (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    registration_number TEXT NOT NULL,
    brand TEXT NOT NULL,
    model TEXT NOT NULL,
    year INT DEFAULT 2024,
    mileage_km INT DEFAULT 0,
    assigned_employee TEXT DEFAULT '',
    status TEXT DEFAULT 'OPÉRATIONNEL',
    insurance_expiry_at TIMESTAMPTZ,
    inspection_expiry_at TIMESTAMPTZ,
    next_maintenance_at TIMESTAMPTZ,
    total_expenses NUMERIC(14,2) DEFAULT 0,
    notes TEXT DEFAULT '',
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS equipment (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    category TEXT NOT NULL,
    serial_number TEXT DEFAULT '',
    location TEXT DEFAULT '',
    assigned_employee TEXT DEFAULT '',
    condition_status TEXT DEFAULT 'BON ÉTAT',
    next_maintenance_at TIMESTAMPTZ,
    notes TEXT DEFAULT '',
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS contracts (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    title TEXT NOT NULL,
    party_name TEXT NOT NULL,
    contract_type TEXT NOT NULL,
    start_date_at TIMESTAMPTZ,
    end_date_at TIMESTAMPTZ,
    auto_renew BOOLEAN DEFAULT false,
    status TEXT DEFAULT 'ACTIF',
    value_amount NUMERIC(14,2) DEFAULT 0,
    notes TEXT DEFAULT '',
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS doc_attachments (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    title TEXT NOT NULL,
    file_name TEXT NOT NULL,
    file_type TEXT NOT NULL,
    category TEXT DEFAULT 'Administratif',
    linked_entity_type TEXT DEFAULT 'GÉNÉRAL',
    linked_entity_name TEXT DEFAULT '',
    size_bytes BIGINT NOT NULL DEFAULT 0,
    storage_object_path TEXT DEFAULT '',
    sha256_hash TEXT NOT NULL,
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS tasks (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    title TEXT NOT NULL,
    description TEXT DEFAULT '',
    assignee_name TEXT DEFAULT '',
    priority TEXT NOT NULL DEFAULT 'NORMALE',
    status TEXT NOT NULL DEFAULT 'À FAIRE',
    due_date_at TIMESTAMPTZ,
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS appointments (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    title TEXT NOT NULL,
    location TEXT DEFAULT '',
    assigned_employee TEXT DEFAULT '',
    starts_at TIMESTAMPTZ NOT NULL,
    duration_minutes INT NOT NULL DEFAULT 60,
    recurrence TEXT NOT NULL DEFAULT 'AUCUNE',
    notes TEXT DEFAULT '',
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS stock_items (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    sku TEXT DEFAULT '',
    category TEXT DEFAULT 'Général',
    unit TEXT DEFAULT 'unité',
    quantity NUMERIC(14,3) NOT NULL DEFAULT 0,
    min_threshold NUMERIC(14,3) NOT NULL DEFAULT 5,
    location TEXT DEFAULT '',
    supplier_name TEXT DEFAULT '',
    unit_price NUMERIC(14,2) DEFAULT 0,
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS stock_movements (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    stock_item_id UUID NOT NULL REFERENCES stock_items(id) ON DELETE CASCADE,
    item_name TEXT NOT NULL,
    movement_type TEXT NOT NULL CHECK (movement_type IN ('ENTRÉE','SORTIE','AJUSTEMENT')),
    quantity_delta NUMERIC(14,3) NOT NULL,
    resulting_quantity NUMERIC(14,3) NOT NULL,
    reason TEXT DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS invoices (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    invoice_number TEXT NOT NULL,
    customer_name TEXT NOT NULL,
    items_summary TEXT NOT NULL,
    subtotal_ht NUMERIC(14,2) NOT NULL,
    discount_percent NUMERIC(5,2) DEFAULT 0,
    vat_rate_percent NUMERIC(5,2) DEFAULT 19.00,
    vat_amount NUMERIC(14,2) NOT NULL,
    total_ttc NUMERIC(14,2) NOT NULL,
    currency TEXT NOT NULL DEFAULT 'DZD',
    status TEXT NOT NULL DEFAULT 'EN ATTENTE',
    issue_date_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    due_date_at TIMESTAMPTZ,
    paid_at TIMESTAMPTZ,
    version INT NOT NULL DEFAULT 1,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    deleted_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(company_id, invoice_number)
);

CREATE TABLE IF NOT EXISTS sync_operations (
    idempotency_key UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    device_id UUID REFERENCES connected_devices(id),
    entity_type TEXT NOT NULL,
    entity_id UUID NOT NULL,
    operation TEXT NOT NULL,
    client_version INT NOT NULL DEFAULT 1,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS audit_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    actor_name TEXT NOT NULL,
    module TEXT NOT NULL,
    action TEXT NOT NULL,
    target_label TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_employees_company ON employees(company_id, updated_at);
CREATE INDEX IF NOT EXISTS idx_vehicles_company ON vehicles(company_id, updated_at);
CREATE INDEX IF NOT EXISTS idx_equipment_company ON equipment(company_id, updated_at);
CREATE INDEX IF NOT EXISTS idx_contracts_company ON contracts(company_id, end_date_at);
CREATE INDEX IF NOT EXISTS idx_docs_company ON doc_attachments(company_id, created_at);
CREATE INDEX IF NOT EXISTS idx_tasks_company ON tasks(company_id, due_date_at);
CREATE INDEX IF NOT EXISTS idx_appts_company ON appointments(company_id, starts_at);
CREATE INDEX IF NOT EXISTS idx_stock_company ON stock_items(company_id);
CREATE INDEX IF NOT EXISTS idx_stock_mov_item ON stock_movements(stock_item_id, created_at);
CREATE INDEX IF NOT EXISTS idx_invoices_company ON invoices(company_id, issue_date_at);
CREATE INDEX IF NOT EXISTS idx_sync_ops_company ON sync_operations(company_id, applied_at);
CREATE INDEX IF NOT EXISTS idx_pairing_company_exp ON pairing_sessions(company_id, expires_at);

-- ============================================================
-- RPC serveur atomiques (sécurité renforcée côté PostgreSQL)
-- ============================================================

-- Consommation atomique et à usage unique d'un jeton QR (validité 5 min).
-- Le jeton en clair n'est jamais stocké : seul son SHA-256 hex (token_hash) est persisté.
CREATE OR REPLACE FUNCTION public.claim_pairing_token(
    p_token_hash TEXT,
    p_device_name TEXT,
    p_platform TEXT
)
RETURNS TABLE(device_id UUID, company_id UUID, approval_status TEXT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_session public.pairing_sessions%ROWTYPE;
    v_device_id UUID := gen_random_uuid();
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'Authentification requise pour consommer un jeton d''appairage.';
    END IF;
    IF p_platform NOT IN ('WINDOWS', 'ANDROID') THEN
        RAISE EXCEPTION 'Plateforme invalide : %', p_platform;
    END IF;

    -- Mise à jour atomique conditionnelle : empêche toute double utilisation concurrente.
    UPDATE public.pairing_sessions
    SET consumed_at = now()
    WHERE token_hash = lower(trim(p_token_hash))
      AND consumed_at IS NULL
      AND revoked_at IS NULL
      AND expires_at > now()
    RETURNING * INTO v_session;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Jeton d''appairage invalide, expiré, révoqué ou déjà utilisé.';
    END IF;

    INSERT INTO public.connected_devices (
        id, company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at
    ) VALUES (
        v_device_id, v_session.company_id, auth.uid(),
        left(coalesce(nullif(trim(p_device_name), ''), 'Appareil'), 120),
        p_platform, 'EN_ATTENTE', false, now()
    );

    INSERT INTO public.audit_logs (company_id, actor_name, module, action, target_label)
    VALUES (v_session.company_id, auth.uid()::text, 'APPAREILS', 'Consommation jeton QR atomique', p_platform || ' — ' || p_device_name);

    RETURN QUERY SELECT v_device_id, v_session.company_id, 'EN_ATTENTE'::TEXT;
END;
$$;

-- Révocation immédiate d'un jeton d'appairage (réservée PROPRIÉTAIRE / ADMIN).
CREATE OR REPLACE FUNCTION public.revoke_pairing_token(p_token_hash TEXT)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_updated INT;
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'Authentification requise.';
    END IF;

    UPDATE public.pairing_sessions ps
    SET revoked_at = now()
    WHERE ps.token_hash = lower(trim(p_token_hash))
      AND ps.revoked_at IS NULL
      AND EXISTS (
          SELECT 1 FROM public.company_members cm
          WHERE cm.company_id = ps.company_id
            AND cm.user_id = auth.uid()
            AND cm.is_active = true
            AND cm.role IN ('PROPRIÉTAIRE', 'ADMIN')
      );

    GET DIAGNOSTICS v_updated = ROW_COUNT;
    RETURN v_updated > 0;
END;
$$;

-- Enregistrement idempotent d'une opération de synchronisation issue de sync_outbox.
CREATE OR REPLACE FUNCTION public.record_sync_operation(
    p_idempotency_key UUID,
    p_company_id UUID,
    p_device_id UUID,
    p_entity_type TEXT,
    p_entity_id UUID,
    p_operation TEXT,
    p_client_version INT
)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF auth.uid() IS NULL OR NOT public.is_company_writer(p_company_id) THEN
        RAISE EXCEPTION 'Accès refusé pour cette entreprise.';
    END IF;

    INSERT INTO public.sync_operations (
        idempotency_key, company_id, device_id, entity_type, entity_id, operation, client_version
    ) VALUES (
        p_idempotency_key, p_company_id, p_device_id, p_entity_type, p_entity_id, p_operation, p_client_version
    )
    ON CONFLICT (idempotency_key) DO NOTHING;

    RETURN FOUND;
END;
$$;

REVOKE ALL ON FUNCTION public.claim_pairing_token(TEXT, TEXT, TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.revoke_pairing_token(TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.record_sync_operation(UUID, UUID, UUID, TEXT, UUID, TEXT, INT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.claim_pairing_token(TEXT, TEXT, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.revoke_pairing_token(TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.record_sync_operation(UUID, UUID, UUID, TEXT, UUID, TEXT, INT) TO authenticated;

