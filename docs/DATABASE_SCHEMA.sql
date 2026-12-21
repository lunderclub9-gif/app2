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
