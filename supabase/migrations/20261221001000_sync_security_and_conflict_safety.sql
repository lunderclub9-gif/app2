-- REVÊTEMENT — Phase 5: fail-safe synchronization, device re-enrolment and write isolation.
-- Additive only: migrations 001-009 remain immutable. Apply on an isolated database first.
BEGIN;

-- The five-argument overload from migration 005 has no device parameter and
-- remains executable by authenticated members after 007 adds the secure six-arg
-- overload. Remove it so legacy calls resolve only to the six-arg function,
-- whose NULL default device ID is rejected.
DROP FUNCTION IF EXISTS public.sync_pull(UUID, BIGINT, TEXT, TEXT, INTEGER);

-- Preserve request identity so a reused idempotency key cannot acknowledge different content.
ALTER TABLE public.sync_operations
  ADD COLUMN IF NOT EXISTS request_hash TEXT NOT NULL DEFAULT '';

ALTER TABLE public.sync_conflicts
  ADD COLUMN IF NOT EXISTS operation TEXT NOT NULL DEFAULT 'UPDATE';

-- A revoked installation cannot mint a new device UUID by calling register_device again.
-- Recovery onto a genuinely new installation requires a fresh, manager-created pairing token.
CREATE OR REPLACE FUNCTION public.register_device(
  p_company_id UUID,
  p_device_id UUID,
  p_device_name TEXT,
  p_platform TEXT
)
RETURNS TABLE (device_id UUID, approval_status TEXT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid UUID := auth.uid();
  v_platform TEXT := upper(btrim(COALESCE(p_platform, 'UNKNOWN')));
  v_device public.connected_devices%ROWTYPE;
  v_requires_approval BOOLEAN;
  v_name TEXT := left(COALESCE(NULLIF(btrim(COALESCE(p_device_name, '')), ''), 'Appareil'), 120);
  v_now BIGINT := public.epoch_ms();
  v_new_id UUID;
  v_status TEXT;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Authentification requise.' USING ERRCODE = '28000';
  END IF;
  IF p_company_id IS NULL OR NOT public.is_company_member(p_company_id) THEN
    RAISE EXCEPTION 'Accès refusé pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF v_platform NOT IN ('WINDOWS', 'ANDROID', 'SERVER', 'UNKNOWN') THEN
    v_platform := 'UNKNOWN';
  END IF;

  -- Serialize enrolment decisions for this account/company pair.
  PERFORM pg_advisory_xact_lock(
    hashtextextended('device-enrolment:' || p_company_id::text || ':' || v_uid::text, 2)
  );

  IF p_device_id IS NOT NULL THEN
    SELECT * INTO v_device
      FROM public.connected_devices
     WHERE id = p_device_id
     FOR UPDATE;
    IF FOUND THEN
      IF v_device.company_id <> p_company_id OR v_device.user_id <> v_uid THEN
        RAISE EXCEPTION 'Identifiant d''appareil en conflit.' USING ERRCODE = '42501';
      END IF;
      IF v_device.is_revoked OR v_device.approval_status = 'RÉVOQUÉ' THEN
        RAISE EXCEPTION 'Appareil révoqué. Un nouvel appairage autorisé est requis.' USING ERRCODE = '42501';
      END IF;
      UPDATE public.connected_devices
         SET last_seen_at = v_now, device_name = v_name, platform = v_platform
       WHERE id = p_device_id;
      RETURN QUERY SELECT p_device_id, v_device.approval_status;
      RETURN;
    END IF;
  END IF;

  -- Do not permit a revoked account/device to evade revocation by choosing another UUID.
  -- A fresh, single-use pairing token is the only re-enrolment path.
  IF EXISTS (
    SELECT 1
      FROM public.connected_devices d
     WHERE d.company_id = p_company_id
       AND d.user_id = v_uid
       AND (d.is_revoked OR d.approval_status = 'RÉVOQUÉ')
  ) THEN
    RAISE EXCEPTION 'Réinscription refusée après révocation. Demandez un nouvel appairage au propriétaire.' USING ERRCODE = '42501';
  END IF;

  SELECT require_device_approval
    INTO v_requires_approval
    FROM public.companies
   WHERE id = p_company_id;
  v_status := CASE WHEN COALESCE(v_requires_approval, false) THEN 'EN_ATTENTE' ELSE 'APPROUVÉ' END;

  INSERT INTO public.connected_devices
    (company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at, created_at)
  VALUES
    (p_company_id, v_uid, v_name, v_platform, v_status, false, v_now, v_now)
  RETURNING id INTO v_new_id;

  INSERT INTO public.audit_logs
    (company_id, actor_id, actor_name, module, action, target_label, created_at)
  SELECT
    p_company_id, v_uid, COALESCE(NULLIF(p.full_name, ''), 'Utilisateur'),
    'APPAREILS', 'REGISTER_DEVICE', v_name, v_now
  FROM (SELECT 1) x
  LEFT JOIN public.profiles p ON p.id = v_uid;

  RETURN QUERY SELECT v_new_id, v_status;
END;
$$;

-- Revocation is terminal for a device identity. A replacement device must be paired anew.
CREATE OR REPLACE FUNCTION public.set_device_approval(p_device_id UUID, p_approved BOOLEAN)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_device public.connected_devices%ROWTYPE;
  v_now BIGINT := public.epoch_ms();
  v_actor TEXT;
BEGIN
  SELECT * INTO v_device
    FROM public.connected_devices
   WHERE id = p_device_id
   FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Appareil introuvable.' USING ERRCODE = 'P0002';
  END IF;
  IF NOT public.can_manage_company(v_device.company_id) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  IF (v_device.is_revoked OR v_device.approval_status = 'RÉVOQUÉ')
     AND COALESCE(p_approved, false) THEN
    RAISE EXCEPTION 'Un appareil révoqué ne peut pas être réactivé. Créez un nouvel appairage.' USING ERRCODE = '42501';
  END IF;

  UPDATE public.connected_devices
     SET approval_status = CASE WHEN COALESCE(p_approved, false) THEN 'APPROUVÉ' ELSE 'RÉVOQUÉ' END,
         is_revoked = NOT COALESCE(p_approved, false),
         last_seen_at = v_now
   WHERE id = p_device_id;

  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur')
    INTO v_actor
    FROM public.profiles
   WHERE id = auth.uid();
  INSERT INTO public.audit_logs
    (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES
    (v_device.company_id, auth.uid(), COALESCE(v_actor, 'Utilisateur'), 'APPAREILS',
     CASE WHEN COALESCE(p_approved, false) THEN 'APPROVE_DEVICE' ELSE 'REVOKE_DEVICE' END,
     v_device.device_name, v_now);
END;
$$;

-- Push: compare the server version captured when an offline edit began, not a local edit counter.
-- baseVersion is mandatory for mutations to an existing row. CREATE uses baseVersion=0.
-- Conflict rows and their idempotency result are committed atomically in the same transaction.
CREATE OR REPLACE FUNCTION public.sync_push(
  p_company_id UUID,
  p_device_id UUID,
  p_operations JSONB
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid UUID := auth.uid();
  v_actor TEXT;
  v_ops JSONB := COALESCE(p_operations, '[]'::jsonb);
  v_op JSONB;
  v_results JSONB := '[]'::jsonb;
  v_outbox_id TEXT;
  v_idem TEXT;
  v_entity_type_raw TEXT;
  v_entity_type TEXT;
  v_entity_id TEXT;
  v_operation TEXT;
  v_payload JSONB;
  v_base_raw TEXT;
  v_base_version INTEGER;
  v_request_hash TEXT;
  v_seen_request_hash TEXT;
  v_existing public.business_records%ROWTYPE;
  v_has_existing BOOLEAN;
  v_result JSONB;
  v_now BIGINT;
  v_next_version INTEGER;
  v_totals RECORD;
  v_device public.connected_devices%ROWTYPE;
  v_applied_payload JSONB;
  v_status TEXT;
  v_message TEXT;
  v_seen_result JSONB;
  v_server_version INTEGER;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Authentification requise.' USING ERRCODE = '28000';
  END IF;
  IF p_company_id IS NULL OR NOT public.can_write_company(p_company_id) THEN
    RAISE EXCEPTION 'Permission écriture requise pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF p_device_id IS NULL THEN
    RAISE EXCEPTION 'Identifiant appareil requis.' USING ERRCODE = '22023';
  END IF;
  IF jsonb_typeof(v_ops) <> 'array' THEN
    RAISE EXCEPTION 'operations doit être un tableau JSON.' USING ERRCODE = '22023';
  END IF;
  IF jsonb_array_length(v_ops) > 500 THEN
    RAISE EXCEPTION 'Trop d''opérations dans un seul envoi (max 500).' USING ERRCODE = '22023';
  END IF;

  -- Lock the device row until this transaction commits. Revocation cannot race a write.
  SELECT * INTO v_device
    FROM public.connected_devices
   WHERE id = p_device_id
   FOR UPDATE;
  IF NOT FOUND OR v_device.company_id <> p_company_id OR v_device.user_id <> v_uid THEN
    RAISE EXCEPTION 'Appareil inconnu pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF v_device.is_revoked OR v_device.approval_status <> 'APPROUVÉ' THEN
    RAISE EXCEPTION 'Appareil non approuvé ou révoqué.' USING ERRCODE = '42501';
  END IF;
  UPDATE public.connected_devices
     SET last_seen_at = public.epoch_ms()
   WHERE id = p_device_id;

  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur')
    INTO v_actor
    FROM public.profiles
   WHERE id = v_uid;

  FOR v_op IN SELECT value FROM jsonb_array_elements(v_ops) LOOP
    v_outbox_id := COALESCE(v_op->>'id', '');
    v_idem := COALESCE(v_op->>'idempotencyKey', '');
    v_entity_type_raw := COALESCE(v_op->>'entityType', '');
    v_entity_type := NULL;
    v_entity_id := COALESCE(v_op->>'entityId', '');
    v_operation := upper(COALESCE(v_op->>'operation', ''));
    v_payload := CASE
      WHEN jsonb_typeof(v_op->'payload') = 'object' THEN v_op->'payload'
      ELSE '{}'::jsonb
    END;
    v_base_raw := COALESCE(v_op->>'baseVersion', v_payload->>'baseVersion');
    v_base_version := NULL;
    v_request_hash := encode(sha256(convert_to(
      CASE WHEN jsonb_typeof(v_op) = 'object' THEN (v_op - 'id')::text ELSE v_op::text END,
      'UTF8'
    )), 'hex');
    v_seen_request_hash := NULL;
    v_now := public.epoch_ms();
    v_status := 'REJECTED';
    v_message := NULL;
    v_next_version := NULL;
    v_server_version := NULL;
    v_has_existing := false;
    v_seen_result := NULL;
    v_result := NULL;

    BEGIN
      IF v_idem = '' OR char_length(v_idem) > 200 THEN
        v_message := 'idempotencyKey manquant ou invalide.';
      ELSE
        -- Serialize identical keys even when two devices submit them concurrently.
        PERFORM pg_advisory_xact_lock(
          hashtextextended('sync-idempotency:' || p_company_id::text || ':' || v_idem, 0)
        );
        SELECT result_json, request_hash
          INTO v_seen_result, v_seen_request_hash
          FROM public.sync_operations
         WHERE company_id = p_company_id
           AND idempotency_key = v_idem
         FOR UPDATE;

        IF FOUND THEN
          IF COALESCE(v_seen_request_hash, '') = '' THEN
            -- Legacy rows predate request hashes. Do not guess whether a replay
            -- carries the same payload: force reconciliation rather than acknowledging it.
            v_status := 'REJECTED';
            v_message := 'Résultat historique sans empreinte de requête : rechargez et réconciliez avant nouvel envoi.';
          ELSIF v_seen_request_hash <> v_request_hash THEN
            v_status := 'REJECTED';
            v_message := 'Clé idempotente déjà utilisée avec un contenu différent.';
          ELSE
            -- A lost response for a conflict must remain a conflict on retry.
            v_status := CASE
              WHEN v_seen_result->>'status' = 'CONFLICT' THEN 'CONFLICT'
              ELSE 'DUPLICATE'
            END;
            v_result := v_seen_result || jsonb_build_object(
              'id', v_outbox_id,
              'idempotencyKey', v_idem,
              'status', v_status
            );
          END IF;
        ELSE
          v_entity_type := public.normalize_entity_type(v_entity_type_raw);
          IF v_entity_type IS NULL THEN
            v_message := format('Type d''entité invalide (%s).', left(v_entity_type_raw, 40));
          ELSIF v_entity_id = '' OR char_length(v_entity_id) > 100 THEN
            v_message := 'Identifiant entité invalide.';
          ELSIF v_operation NOT IN ('CREATE', 'UPDATE', 'UPSERT', 'SOFT_DELETE', 'RESTORE', 'HARD_DELETE') THEN
            v_message := 'Opération invalide.';
          ELSE
            IF v_operation = 'CREATE' AND v_base_raw IS NULL THEN
              v_base_version := 0;
            ELSIF v_base_raw ~ '^(0|[1-9][0-9]*)$' THEN
              v_base_version := v_base_raw::integer;
            ELSE
              v_message := 'baseVersion serveur requis et invalide.';
            END IF;

            IF v_message IS NULL AND v_base_version < 0 THEN
              v_message := 'baseVersion serveur invalide.';
            END IF;

            IF v_message IS NULL THEN
              -- Serialize first-write races as well as updates to rows that already exist.
              PERFORM pg_advisory_xact_lock(
                hashtextextended(
                  'sync-record:' || p_company_id::text || ':' || v_entity_type || ':' || v_entity_id,
                  1
                )
              );
              SELECT * INTO v_existing
                FROM public.business_records
               WHERE company_id = p_company_id
                 AND entity_type = v_entity_type
                 AND id = v_entity_id
               FOR UPDATE;
              v_has_existing := FOUND;
              v_server_version := CASE WHEN v_has_existing THEN v_existing.version ELSE 0 END;

              IF v_operation = 'CREATE' THEN
                IF v_base_version <> 0 THEN
                  v_message := 'CREATE doit utiliser baseVersion=0.';
                ELSIF v_has_existing THEN
                  v_status := 'CONFLICT';
                  v_message := format('Enregistrement déjà présent (serveur v%s).', v_existing.version);
                ELSE
                  v_status := 'APPLIED';
                END IF;

              ELSIF v_operation IN ('SOFT_DELETE', 'HARD_DELETE') THEN
                IF NOT v_has_existing THEN
                  v_message := 'Enregistrement introuvable pour suppression.';
                ELSIF v_existing.is_deleted THEN
                  v_status := 'CONFLICT';
                  v_message := format('Enregistrement déjà supprimé (serveur v%s).', v_existing.version);
                ELSIF v_base_version <> v_existing.version THEN
                  v_status := 'CONFLICT';
                  v_message := format('Conflit de suppression : serveur v%s, base locale v%s.', v_existing.version, v_base_version);
                ELSE
                  v_status := 'APPLIED';
                END IF;

              ELSIF v_operation = 'RESTORE' THEN
                IF NOT v_has_existing OR NOT v_existing.is_deleted THEN
                  v_message := 'Enregistrement supprimé introuvable.';
                ELSIF v_base_version <> v_existing.version THEN
                  v_status := 'CONFLICT';
                  v_message := format('Conflit de restauration : serveur v%s, base locale v%s.', v_existing.version, v_base_version);
                ELSE
                  v_status := 'APPLIED';
                END IF;

              ELSE
                -- UPDATE never resurrects a tombstone. RESTORE is explicit and version checked.
                IF NOT v_has_existing THEN
                  IF v_operation = 'UPSERT' AND v_base_version = 0 THEN
                    v_status := 'APPLIED';
                  ELSE
                    v_status := 'CONFLICT';
                    v_message := 'Enregistrement absent côté serveur; synchronisation à réconcilier.';
                  END IF;
                ELSIF v_existing.is_deleted THEN
                  v_status := 'CONFLICT';
                  v_message := format('Enregistrement supprimé côté serveur (v%s); RESTORE explicite requis.', v_existing.version);
                ELSIF v_base_version <> v_existing.version THEN
                  v_status := 'CONFLICT';
                  v_message := format('Conflit de version : serveur v%s, base locale v%s.', v_existing.version, v_base_version);
                ELSE
                  v_status := 'APPLIED';
                END IF;
              END IF;

              IF v_status = 'CONFLICT' THEN
                INSERT INTO public.sync_conflicts
                  (company_id, entity_type, entity_id, operation, local_payload, server_payload,
                   client_version, server_version, device_id)
                VALUES
                  (p_company_id, v_entity_type, v_entity_id, v_operation,
                   v_payload || jsonb_build_object('_baseVersion', v_base_version),
                   CASE WHEN v_has_existing THEN v_existing.payload_json ELSE '{}'::jsonb END,
                   v_base_version, v_server_version, p_device_id);
                v_next_version := v_server_version;
              ELSIF v_status = 'APPLIED' THEN
                v_next_version := CASE WHEN v_has_existing THEN v_existing.version + 1 ELSE 1 END;

                IF v_operation IN ('SOFT_DELETE', 'HARD_DELETE') THEN
                  UPDATE public.business_records
                     SET version = v_next_version,
                         is_deleted = true,
                         deleted_at = v_now,
                         updated_at = GREATEST(v_existing.updated_at + 1, v_now),
                         updated_by = v_uid
                   WHERE company_id = p_company_id
                     AND entity_type = v_entity_type
                     AND id = v_entity_id;
                ELSIF v_operation = 'RESTORE' THEN
                  UPDATE public.business_records
                     SET version = v_next_version,
                         is_deleted = false,
                         deleted_at = NULL,
                         updated_at = GREATEST(v_existing.updated_at + 1, v_now),
                         updated_by = v_uid
                   WHERE company_id = p_company_id
                     AND entity_type = v_entity_type
                     AND id = v_entity_id;
                ELSE
                  v_applied_payload := (v_payload - 'baseVersion') ||
                    jsonb_build_object('id', v_entity_id, 'companyId', p_company_id);

                  IF v_entity_type = 'INVOICE' AND (v_applied_payload ? 'subtotalHt') THEN
                    SELECT * INTO v_totals
                      FROM public.compute_invoice_totals(
                        (v_applied_payload->>'subtotalHt')::numeric,
                        COALESCE(NULLIF(v_applied_payload->>'discountPercent', '')::numeric, 0),
                        COALESCE(NULLIF(v_applied_payload->>'vatRatePercent', '')::numeric, 19)
                      );
                    v_applied_payload := v_applied_payload || jsonb_build_object(
                      'subtotalHt', v_totals.taxable_ht,
                      'vatAmount', v_totals.vat_amount,
                      'totalTtc', v_totals.total_ttc
                    );
                  END IF;

                  v_applied_payload := v_applied_payload ||
                    jsonb_build_object('version', v_next_version, 'updatedAt', v_now);
                  INSERT INTO public.business_records
                    (company_id, entity_type, id, payload_json, version, is_deleted,
                     deleted_at, updated_at, created_by, updated_by)
                  VALUES
                    (p_company_id, v_entity_type, v_entity_id, v_applied_payload,
                     v_next_version, false, NULL, v_now, v_uid, v_uid)
                  ON CONFLICT (company_id, entity_type, id) DO UPDATE SET
                    payload_json = excluded.payload_json,
                    version = excluded.version,
                    is_deleted = false,
                    deleted_at = NULL,
                    updated_at = GREATEST(public.business_records.updated_at + 1, excluded.updated_at),
                    updated_by = excluded.updated_by;
                END IF;

                INSERT INTO public.audit_logs
                  (company_id, actor_id, actor_name, module, action, target_label, created_at)
                VALUES
                  (p_company_id, v_uid, COALESCE(v_actor, 'Utilisateur'),
                   v_entity_type, v_operation, v_entity_id, v_now);
              END IF;
            END IF;
          END IF;
        END IF;
      END IF;
    EXCEPTION WHEN OTHERS THEN
      v_status := 'REJECTED';
      v_message := COALESCE(v_message, 'Opération rejetée.');
      v_result := NULL;
    END;

    IF v_result IS NULL THEN
      v_result := jsonb_build_object(
        'id', v_outbox_id,
        'idempotencyKey', v_idem,
        'status', v_status,
        'entityType', COALESCE(v_entity_type, v_entity_type_raw),
        'entityId', v_entity_id
      );
      IF v_next_version IS NOT NULL THEN
        v_result := v_result || jsonb_build_object('version', v_next_version);
      END IF;
      IF v_message IS NOT NULL THEN
        v_result := v_result || jsonb_build_object('message', v_message);
      END IF;
      IF v_status = 'CONFLICT' THEN
        v_result := v_result || jsonb_build_object('serverVersion', COALESCE(v_server_version, 0));
      END IF;

      -- Conflict state and its replayable result are persisted atomically.
      IF v_idem <> '' AND char_length(v_idem) <= 200 AND v_status IN ('APPLIED', 'CONFLICT') THEN
        INSERT INTO public.sync_operations
          (company_id, idempotency_key, device_id, entity_type, entity_id,
           operation, result_status, result_json, request_hash, created_at)
        VALUES
          (p_company_id, v_idem, p_device_id,
           COALESCE(v_entity_type, v_entity_type_raw), left(v_entity_id, 100),
           v_operation, v_status, v_result, v_request_hash, v_now)
        ON CONFLICT (company_id, idempotency_key) DO NOTHING;
      END IF;
    END IF;

    v_results := v_results || jsonb_build_array(v_result);
  END LOOP;

  RETURN jsonb_build_object('serverTime', public.epoch_ms(), 'results', v_results);
END;
$$;

-- Pull takes a shared lock on the device row so revocation and in-flight downloads have
-- a clear transaction order. It is intentionally VOLATILE because SELECT FOR SHARE locks.
CREATE OR REPLACE FUNCTION public.sync_pull(
  p_company_id UUID,
  p_since BIGINT DEFAULT 0,
  p_since_type TEXT DEFAULT '',
  p_since_id TEXT DEFAULT '',
  p_limit INTEGER DEFAULT 500,
  p_device_id UUID DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_limit INTEGER := LEAST(GREATEST(COALESCE(p_limit, 500), 1), 1000);
  v_since BIGINT := GREATEST(COALESCE(p_since, 0), 0);
  v_type TEXT := COALESCE(p_since_type, '');
  v_id TEXT := COALESCE(p_since_id, '');
  v_dev public.connected_devices%ROWTYPE;
  v_changes JSONB;
  v_count INTEGER;
  v_last_at BIGINT;
  v_last_type TEXT;
  v_last_id TEXT;
BEGIN
  IF p_company_id IS NULL OR NOT public.is_company_member(p_company_id) THEN
    RAISE EXCEPTION 'Permission lecture requise pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF p_device_id IS NULL THEN
    RAISE EXCEPTION 'Identifiant appareil requis.' USING ERRCODE = '22023';
  END IF;

  SELECT * INTO v_dev
    FROM public.connected_devices
   WHERE id = p_device_id
   FOR SHARE;
  IF NOT FOUND OR v_dev.company_id <> p_company_id OR v_dev.user_id <> auth.uid() THEN
    RAISE EXCEPTION 'Appareil inconnu pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF v_dev.is_revoked OR v_dev.approval_status <> 'APPROUVÉ' THEN
    RAISE EXCEPTION 'Appareil non approuvé ou révoqué.' USING ERRCODE = '42501';
  END IF;

  WITH page AS (
    SELECT entity_type, id, payload_json, version, is_deleted, deleted_at, updated_at
      FROM public.business_records
     WHERE company_id = p_company_id
       AND (
         updated_at > v_since
         OR (updated_at = v_since AND (entity_type, id) > (v_type, v_id))
       )
     ORDER BY updated_at ASC, entity_type ASC, id ASC
     LIMIT v_limit
  ),
  agg AS (
    SELECT
      COALESCE(jsonb_agg(jsonb_build_object(
        'entityType', entity_type,
        'id', id,
        'version', version,
        'isDeleted', is_deleted,
        'deletedAt', deleted_at,
        'updatedAt', updated_at,
        'payload', payload_json
      ) ORDER BY updated_at ASC, entity_type ASC, id ASC), '[]'::jsonb) AS changes,
      COUNT(*)::int AS cnt
    FROM page
  ),
  last_row AS (
    SELECT updated_at, entity_type, id
      FROM page
     ORDER BY updated_at DESC, entity_type DESC, id DESC
     LIMIT 1
  )
  SELECT agg.changes, agg.cnt, last_row.updated_at, last_row.entity_type, last_row.id
    INTO v_changes, v_count, v_last_at, v_last_type, v_last_id
    FROM agg
    LEFT JOIN last_row ON true;

  RETURN jsonb_build_object(
    'serverTime', public.epoch_ms(),
    'changes', v_changes,
    'count', v_count,
    'hasMore', v_count = v_limit,
    'nextCursor', CASE WHEN v_last_at IS NULL THEN NULL ELSE jsonb_build_object(
      'updatedAt', v_last_at, 'entityType', v_last_type, 'id', v_last_id
    ) END
  );
END;
$$;

-- Resolve a stored conflict without allowing a stale resolution to overwrite
-- a newer server version. Client table UPDATE permissions remain revoked.
CREATE OR REPLACE FUNCTION public.resolve_sync_conflict(
  p_conflict_id UUID,
  p_device_id UUID,
  p_resolution TEXT
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid UUID := auth.uid();
  v_resolution TEXT := upper(btrim(COALESCE(p_resolution, '')));
  v_device public.connected_devices%ROWTYPE;
  v_conflict public.sync_conflicts%ROWTYPE;
  v_record public.business_records%ROWTYPE;
  v_local_payload JSONB;
  v_next_version INTEGER;
  v_now BIGINT := public.epoch_ms();
  v_totals RECORD;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Authentification requise.' USING ERRCODE = '28000';
  END IF;
  IF v_resolution NOT IN ('KEEP_LOCAL', 'KEEP_SERVER') THEN
    RAISE EXCEPTION 'Résolution invalide.' USING ERRCODE = '22023';
  END IF;

  -- Device lock serializes conflict resolution with revocation.
  SELECT * INTO v_device
    FROM public.connected_devices
   WHERE id = p_device_id
   FOR UPDATE;
  IF NOT FOUND OR v_device.user_id <> v_uid THEN
    RAISE EXCEPTION 'Appareil inconnu pour cette session.' USING ERRCODE = '42501';
  END IF;
  IF v_device.is_revoked OR v_device.approval_status <> 'APPROUVÉ' THEN
    RAISE EXCEPTION 'Appareil non approuvé ou révoqué.' USING ERRCODE = '42501';
  END IF;

  SELECT * INTO v_conflict
    FROM public.sync_conflicts
   WHERE id = p_conflict_id
   FOR UPDATE;
  IF NOT FOUND OR v_conflict.company_id <> v_device.company_id THEN
    RAISE EXCEPTION 'Conflit introuvable pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF NOT public.can_write_company(v_conflict.company_id) THEN
    RAISE EXCEPTION 'Permission écriture requise pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF v_conflict.resolved THEN
    IF v_conflict.resolution <> v_resolution THEN
      RAISE EXCEPTION 'Conflit déjà résolu avec une décision différente.' USING ERRCODE = '23505';
    END IF;
    SELECT br.version INTO v_next_version
      FROM public.business_records br
     WHERE br.company_id = v_conflict.company_id
       AND br.entity_type = v_conflict.entity_type
       AND br.id = v_conflict.entity_id;
    RETURN jsonb_build_object(
      'conflictId', p_conflict_id,
      'resolution', v_resolution,
      'resolved', true,
      'alreadyResolved', true,
      'version', COALESCE(v_next_version, v_conflict.server_version, 0)
    );
  END IF;

  IF v_resolution = 'KEEP_LOCAL' THEN
    PERFORM pg_advisory_xact_lock(
      hashtextextended(
        'sync-record:' || v_conflict.company_id::text || ':' ||
        v_conflict.entity_type || ':' || v_conflict.entity_id,
        1
      )
    );
    SELECT * INTO v_record
      FROM public.business_records
     WHERE company_id = v_conflict.company_id
       AND entity_type = v_conflict.entity_type
       AND id = v_conflict.entity_id
     FOR UPDATE;

    IF NOT FOUND THEN
      -- A missing-record UPDATE can be reconciled as CREATE only while the
      -- recorded server version is still zero and the record remains absent.
      IF COALESCE(v_conflict.server_version, 0) <> 0
         OR v_conflict.operation NOT IN ('CREATE', 'UPDATE', 'UPSERT') THEN
        RAISE EXCEPTION 'Le serveur a changé depuis le conflit. Gardez le conflit ouvert et rechargez la version actuelle.'
          USING ERRCODE = '40001';
      END IF;
      v_next_version := 1;
      v_local_payload := (v_conflict.local_payload - '_baseVersion' - 'baseVersion') ||
        jsonb_build_object(
          'id', v_conflict.entity_id,
          'companyId', v_conflict.company_id,
          'version', v_next_version,
          'updatedAt', v_now
        );
      IF v_conflict.entity_type = 'INVOICE' AND (v_local_payload ? 'subtotalHt') THEN
        SELECT * INTO v_totals
          FROM public.compute_invoice_totals(
            (v_local_payload->>'subtotalHt')::numeric,
            COALESCE(NULLIF(v_local_payload->>'discountPercent', '')::numeric, 0),
            COALESCE(NULLIF(v_local_payload->>'vatRatePercent', '')::numeric, 19)
          );
        v_local_payload := v_local_payload || jsonb_build_object(
          'subtotalHt', v_totals.taxable_ht,
          'vatAmount', v_totals.vat_amount,
          'totalTtc', v_totals.total_ttc
        );
      END IF;
      INSERT INTO public.business_records
        (company_id, entity_type, id, payload_json, version, is_deleted,
         deleted_at, updated_at, created_by, updated_by)
      VALUES
        (v_conflict.company_id, v_conflict.entity_type, v_conflict.entity_id,
         v_local_payload, v_next_version, false, NULL, v_now, v_uid, v_uid);
    ELSE
      IF v_record.version <> COALESCE(v_conflict.server_version, 0) THEN
        RAISE EXCEPTION 'Le serveur a changé depuis le conflit. Gardez le conflit ouvert et rechargez la version actuelle.'
          USING ERRCODE = '40001';
      END IF;
      v_next_version := v_record.version + 1;
      IF v_conflict.operation IN ('SOFT_DELETE', 'HARD_DELETE') THEN
        IF v_record.is_deleted THEN
          RAISE EXCEPTION 'L''enregistrement est déjà supprimé.' USING ERRCODE = '40001';
        END IF;
        UPDATE public.business_records
           SET version = v_next_version,
               is_deleted = true,
               deleted_at = v_now,
               updated_at = GREATEST(v_record.updated_at + 1, v_now),
               updated_by = v_uid
         WHERE company_id = v_conflict.company_id
           AND entity_type = v_conflict.entity_type
           AND id = v_conflict.entity_id;
      ELSIF v_conflict.operation = 'RESTORE' THEN
        IF NOT v_record.is_deleted THEN
          RAISE EXCEPTION 'L''enregistrement a déjà été restauré ou modifié.' USING ERRCODE = '40001';
        END IF;
        UPDATE public.business_records
           SET version = v_next_version,
               is_deleted = false,
               deleted_at = NULL,
               updated_at = GREATEST(v_record.updated_at + 1, v_now),
               updated_by = v_uid
         WHERE company_id = v_conflict.company_id
           AND entity_type = v_conflict.entity_type
           AND id = v_conflict.entity_id;
      ELSE
        IF v_record.is_deleted THEN
          RAISE EXCEPTION 'L''enregistrement est supprimé. Une restauration explicite est requise.' USING ERRCODE = '40001';
        END IF;
        v_local_payload := (v_conflict.local_payload - '_baseVersion' - 'baseVersion') ||
          jsonb_build_object(
            'id', v_conflict.entity_id,
            'companyId', v_conflict.company_id,
            'version', v_next_version,
            'updatedAt', v_now
          );
        IF v_conflict.entity_type = 'INVOICE' AND (v_local_payload ? 'subtotalHt') THEN
          SELECT * INTO v_totals
            FROM public.compute_invoice_totals(
              (v_local_payload->>'subtotalHt')::numeric,
              COALESCE(NULLIF(v_local_payload->>'discountPercent', '')::numeric, 0),
              COALESCE(NULLIF(v_local_payload->>'vatRatePercent', '')::numeric, 19)
            );
          v_local_payload := v_local_payload || jsonb_build_object(
            'subtotalHt', v_totals.taxable_ht,
            'vatAmount', v_totals.vat_amount,
            'totalTtc', v_totals.total_ttc
          );
        END IF;
        UPDATE public.business_records
           SET payload_json = v_local_payload,
               version = v_next_version,
               updated_at = GREATEST(v_record.updated_at + 1, v_now),
               updated_by = v_uid
         WHERE company_id = v_conflict.company_id
           AND entity_type = v_conflict.entity_type
           AND id = v_conflict.entity_id;
      END IF;
    END IF;

    INSERT INTO public.audit_logs
      (company_id, actor_id, actor_name, module, action, target_label, created_at)
    SELECT
      v_conflict.company_id, v_uid, COALESCE(NULLIF(p.full_name, ''), 'Utilisateur'),
      'SYNCHRONISATION', 'RESOLVE_CONFLICT_KEEP_LOCAL',
      v_conflict.entity_type || ':' || v_conflict.entity_id, v_now
    FROM (SELECT 1) x
    LEFT JOIN public.profiles p ON p.id = v_uid;
  END IF;

  UPDATE public.sync_conflicts
     SET resolved = true,
         resolution = v_resolution,
         resolved_at = v_now
   WHERE id = p_conflict_id;

  RETURN jsonb_build_object(
    'conflictId', p_conflict_id,
    'resolution', v_resolution,
    'resolved', true,
    'version', CASE WHEN v_resolution = 'KEEP_LOCAL' THEN v_next_version ELSE v_conflict.server_version END
  );
END;
$$;

-- No authenticated client may write around sync_push's device, tenant, version and
-- conflict checks. SECURITY DEFINER RPCs retain their owner privileges.
DROP POLICY IF EXISTS business_records_insert_writer ON public.business_records;
DROP POLICY IF EXISTS business_records_update_writer ON public.business_records;
DROP POLICY IF EXISTS business_records_delete_manager ON public.business_records;
DROP POLICY IF EXISTS sync_conflicts_update_manager ON public.sync_conflicts;
-- Company settings also have a SECURITY DEFINER RPC; do not allow direct writes
-- that bypass the audited settings path.
DROP POLICY IF EXISTS companies_update_manager ON public.companies;

REVOKE INSERT, UPDATE, DELETE ON TABLE public.companies FROM PUBLIC, anon, authenticated;
GRANT SELECT ON TABLE public.companies TO authenticated;
REVOKE INSERT, UPDATE, DELETE ON TABLE public.business_records FROM PUBLIC, anon, authenticated;
REVOKE INSERT, UPDATE, DELETE ON TABLE public.sync_operations FROM PUBLIC, anon, authenticated;
REVOKE INSERT, UPDATE, DELETE ON TABLE public.sync_conflicts FROM PUBLIC, anon, authenticated;
GRANT SELECT ON TABLE public.business_records, public.sync_operations, public.sync_conflicts TO authenticated;

GRANT EXECUTE ON FUNCTION public.register_device(UUID, UUID, TEXT, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.set_device_approval(UUID, BOOLEAN) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_push(UUID, UUID, JSONB) TO authenticated;
REVOKE EXECUTE ON FUNCTION public.sync_pull(UUID, BIGINT, TEXT, TEXT, INTEGER, UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.sync_pull(UUID, BIGINT, TEXT, TEXT, INTEGER, UUID) TO authenticated;
REVOKE EXECUTE ON FUNCTION public.resolve_sync_conflict(UUID, UUID, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.resolve_sync_conflict(UUID, UUID, TEXT) TO authenticated;

COMMIT;
