-- COMPANY GUARD — Phase 1 Supabase (PostgreSQL) : schéma cœur
-- Compatible avec les données actuelles de COMPANY GUARD :
--   * identifiants UUID v4 (TEXT côté SQLite/Room, UUID côté PostgreSQL)
--   * dates en millisecondes epoch BIGINT (comme SQLite/Room/Node.js)
--   * montants et quantités en NUMERIC exact (au lieu de REAL flottant)
--   * les entités métier restent stockées dans business_records (payload JSONB
--     camelCase identique aux applications Windows/Android et au serveur Node.js)
--
-- Aucune extension externe n'est requise (pas de pgcrypto) : gen_random_uuid() est natif.

BEGIN;

CREATE OR REPLACE FUNCTION public.epoch_ms()
RETURNS BIGINT
LANGUAGE sql
STABLE
AS $$
  SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint;
$$;

-- ============================================================
-- Organisations, profils et appartenances
-- ============================================================

CREATE TABLE IF NOT EXISTS public.profiles (
  id UUID PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  full_name TEXT NOT NULL DEFAULT '',
  email TEXT NOT NULL DEFAULT '',
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  updated_at BIGINT NOT NULL DEFAULT public.epoch_ms()
);

CREATE TABLE IF NOT EXISTS public.companies (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  name TEXT NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 160),
  sector TEXT NOT NULL DEFAULT 'Services',
  currency TEXT NOT NULL DEFAULT 'DZD' CHECK (char_length(currency) = 3),
  default_vat_rate NUMERIC(5,2) NOT NULL DEFAULT 19.00 CHECK (default_vat_rate BETWEEN 0 AND 50),
  require_device_approval BOOLEAN NOT NULL DEFAULT false,
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  updated_at BIGINT NOT NULL DEFAULT public.epoch_ms()
);

CREATE TABLE IF NOT EXISTS public.company_members (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  full_name TEXT NOT NULL DEFAULT '',
  email TEXT NOT NULL,
  role TEXT NOT NULL CHECK (role IN ('PROPRIÉTAIRE', 'ADMIN', 'GESTIONNAIRE', 'LECTEUR')),
  is_active BOOLEAN NOT NULL DEFAULT true,
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  updated_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  CONSTRAINT company_members_company_user_key UNIQUE (company_id, user_id),
  CONSTRAINT company_members_email_lower_chk CHECK (email = lower(email))
);

CREATE INDEX IF NOT EXISTS idx_company_members_user ON public.company_members(user_id) WHERE is_active;
CREATE INDEX IF NOT EXISTS idx_company_members_company ON public.company_members(company_id) WHERE is_active;

-- Invitations : jeton aléatoire à usage unique, stocké uniquement sous forme SHA-256.
CREATE TABLE IF NOT EXISTS public.invitations (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  email TEXT NOT NULL CHECK (email = lower(email) AND position('@' IN email) > 1),
  role TEXT NOT NULL CHECK (role IN ('ADMIN', 'GESTIONNAIRE', 'LECTEUR')),
  token_hash TEXT NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
  invited_by UUID REFERENCES auth.users(id) ON DELETE SET NULL,
  expires_at BIGINT NOT NULL,
  accepted_at BIGINT,
  accepted_by UUID REFERENCES auth.users(id) ON DELETE SET NULL,
  revoked_at BIGINT,
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms()
);

CREATE INDEX IF NOT EXISTS idx_invitations_company ON public.invitations(company_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_invitations_email ON public.invitations(email);

-- ============================================================
-- Appareils et appairage QR
-- ============================================================

CREATE TABLE IF NOT EXISTS public.connected_devices (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  device_name TEXT NOT NULL DEFAULT 'Appareil',
  platform TEXT NOT NULL DEFAULT 'UNKNOWN' CHECK (platform IN ('WINDOWS', 'ANDROID', 'SERVER', 'UNKNOWN')),
  approval_status TEXT NOT NULL DEFAULT 'APPROUVÉ' CHECK (approval_status IN ('APPROUVÉ', 'EN_ATTENTE', 'RÉVOQUÉ')),
  is_revoked BOOLEAN NOT NULL DEFAULT false,
  last_seen_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms()
);

CREATE INDEX IF NOT EXISTS idx_devices_company ON public.connected_devices(company_id, last_seen_at DESC);
CREATE INDEX IF NOT EXISTS idx_devices_user ON public.connected_devices(user_id);

CREATE TABLE IF NOT EXISTS public.pairing_tokens (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  created_by_user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  token_hash TEXT NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
  role_to_grant TEXT NOT NULL DEFAULT 'GESTIONNAIRE' CHECK (role_to_grant IN ('ADMIN', 'GESTIONNAIRE', 'LECTEUR')),
  expires_at BIGINT NOT NULL,
  consumed_at BIGINT,
  consumed_by_device_id UUID REFERENCES public.connected_devices(id) ON DELETE SET NULL,
  revoked_at BIGINT,
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms()
);

CREATE INDEX IF NOT EXISTS idx_pairing_tokens_company ON public.pairing_tokens(company_id, expires_at);

-- ============================================================
-- Enregistrements métier (source de vérité de la synchronisation)
-- Même contrat que le serveur Node.js actuel : payload JSONB camelCase,
-- version optimiste, suppression logique (tombstone).
-- ============================================================

CREATE TABLE IF NOT EXISTS public.business_records (
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  entity_type TEXT NOT NULL CHECK (entity_type IN (
    'COMPANY', 'EMPLOYEE', 'VEHICLE', 'EQUIPMENT', 'CONTRACT',
    'DOCUMENT', 'TASK', 'APPOINTMENT', 'STOCK', 'INVOICE'
  )),
  id TEXT NOT NULL CHECK (char_length(id) BETWEEN 1 AND 100),
  payload_json JSONB NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(payload_json) = 'object'),
  version INTEGER NOT NULL DEFAULT 1 CHECK (version >= 1),
  is_deleted BOOLEAN NOT NULL DEFAULT false,
  deleted_at BIGINT,
  updated_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  created_by UUID REFERENCES auth.users(id) ON DELETE SET NULL,
  updated_by UUID REFERENCES auth.users(id) ON DELETE SET NULL,
  PRIMARY KEY (company_id, entity_type, id)
);

CREATE INDEX IF NOT EXISTS idx_business_records_pull
  ON public.business_records(company_id, updated_at, entity_type, id);
CREATE INDEX IF NOT EXISTS idx_business_records_payload
  ON public.business_records USING gin(payload_json);

-- Horodatage strictement croissant par enregistrement + version monotone.
CREATE OR REPLACE FUNCTION public.touch_business_record()
RETURNS TRIGGER
LANGUAGE plpgsql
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

DROP TRIGGER IF EXISTS trg_business_records_touch ON public.business_records;
CREATE TRIGGER trg_business_records_touch
  BEFORE INSERT OR UPDATE ON public.business_records
  FOR EACH ROW EXECUTE FUNCTION public.touch_business_record();

-- Idempotence de la synchronisation (équivalent de sync_idempotency du serveur Node.js)
CREATE TABLE IF NOT EXISTS public.sync_operations (
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  idempotency_key TEXT NOT NULL CHECK (char_length(idempotency_key) BETWEEN 1 AND 200),
  device_id UUID REFERENCES public.connected_devices(id) ON DELETE SET NULL,
  entity_type TEXT NOT NULL DEFAULT '',
  entity_id TEXT NOT NULL DEFAULT '',
  operation TEXT NOT NULL DEFAULT '',
  result_status TEXT NOT NULL DEFAULT '',
  result_json JSONB NOT NULL DEFAULT '{}'::jsonb,
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  PRIMARY KEY (company_id, idempotency_key)
);

CREATE TABLE IF NOT EXISTS public.sync_conflicts (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  entity_type TEXT NOT NULL,
  entity_id TEXT NOT NULL,
  local_payload JSONB NOT NULL DEFAULT '{}'::jsonb,
  server_payload JSONB NOT NULL DEFAULT '{}'::jsonb,
  client_version INTEGER,
  server_version INTEGER,
  device_id UUID REFERENCES public.connected_devices(id) ON DELETE SET NULL,
  resolved BOOLEAN NOT NULL DEFAULT false,
  resolution TEXT NOT NULL DEFAULT '',
  detected_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  resolved_at BIGINT
);

CREATE INDEX IF NOT EXISTS idx_sync_conflicts_company ON public.sync_conflicts(company_id, resolved, detected_at DESC);

-- ============================================================
-- Documents (métadonnées ; octets dans Storage bucket company-documents)
-- ============================================================

CREATE TABLE IF NOT EXISTS public.documents (
  id UUID PRIMARY KEY,
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  title TEXT NOT NULL,
  file_name TEXT NOT NULL,
  file_type TEXT NOT NULL DEFAULT 'UNKNOWN',
  size_bytes BIGINT NOT NULL CHECK (size_bytes BETWEEN 1 AND 15728640),
  sha256_hash TEXT NOT NULL CHECK (sha256_hash ~ '^[0-9a-f]{64}$'),
  storage_path TEXT NOT NULL,
  uploaded_by TEXT NOT NULL DEFAULT '',
  uploaded_by_id UUID REFERENCES auth.users(id) ON DELETE SET NULL,
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  CONSTRAINT documents_company_path_chk CHECK (storage_path LIKE company_id::text || '/%')
);

CREATE INDEX IF NOT EXISTS idx_documents_company ON public.documents(company_id, created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS idx_documents_storage_path ON public.documents(storage_path);

-- ============================================================
-- États de rappels et journal d'audit
-- ============================================================

CREATE TABLE IF NOT EXISTS public.reminder_states (
  id TEXT NOT NULL CHECK (char_length(id) BETWEEN 1 AND 160),
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  is_read BOOLEAN NOT NULL DEFAULT false,
  snoozed_until_at BIGINT,
  updated_at BIGINT NOT NULL DEFAULT public.epoch_ms(),
  PRIMARY KEY (company_id, id)
);

CREATE TABLE IF NOT EXISTS public.audit_logs (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  company_id UUID NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  actor_id UUID REFERENCES auth.users(id) ON DELETE SET NULL,
  actor_name TEXT NOT NULL DEFAULT '',
  module TEXT NOT NULL DEFAULT '',
  action TEXT NOT NULL DEFAULT '',
  target_label TEXT NOT NULL DEFAULT '',
  created_at BIGINT NOT NULL DEFAULT public.epoch_ms()
);

CREATE INDEX IF NOT EXISTS idx_audit_logs_company ON public.audit_logs(company_id, created_at DESC);

COMMIT;
