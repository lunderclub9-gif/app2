-- REVÊTEMENT — Phase 4 : enforcement appareil pour synchronisation
-- Additif : remplace sync_push et sync_pull pour exiger un appareil actif et approuvé.
-- Aucun NULL ne contourne la validation.

BEGIN;

-- Supprimer l'ancienne surcharge (5 paramètres) pour éviter l'ambiguïté.
DROP FUNCTION IF EXISTS public.sync_pull(UUID, BIGINT, TEXT, TEXT, INTEGER);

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
  v_existing public.business_records%ROWTYPE;
  v_has_existing BOOLEAN;
  v_result JSONB;
  v_now BIGINT;
  v_next_version INTEGER;
  v_incoming_version INTEGER;
  v_totals RECORD;
  v_device public.connected_devices%ROWTYPE;
  v_applied_payload JSONB;
  v_status TEXT;
  v_message TEXT;
  v_seen_result JSONB;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Authentification requise.' USING ERRCODE = '28000';
  END IF;
  IF p_company_id IS NULL OR NOT public.can_write_company(p_company_id) THEN
    RAISE EXCEPTION 'Permission écriture requise pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF jsonb_typeof(v_ops) <> 'array' THEN
    RAISE EXCEPTION 'operations doit être un tableau JSON.' USING ERRCODE = '22023';
  END IF;
  IF jsonb_array_length(v_ops) > 500 THEN
    RAISE EXCEPTION 'Trop d''opérations dans un seul envoi (max 500).' USING ERRCODE = '22023';
  END IF;

  IF p_device_id IS NULL THEN
    RAISE EXCEPTION 'Identifiant appareil requis.' USING ERRCODE = '22023';
  END IF;
  SELECT * INTO v_device FROM public.connected_devices WHERE id = p_device_id;
  IF NOT FOUND OR v_device.company_id <> p_company_id OR v_device.user_id <> v_uid THEN
    RAISE EXCEPTION 'Appareil inconnu pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF v_device.is_revoked OR v_device.approval_status <> 'APPROUVÉ' THEN
    RAISE EXCEPTION 'Appareil non approuvé ou révoqué.' USING ERRCODE = '42501';
  END IF;
  UPDATE public.connected_devices SET last_seen_at = public.epoch_ms() WHERE id = p_device_id;

  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur') INTO v_actor FROM public.profiles WHERE id = v_uid;

  FOR v_op IN SELECT value FROM jsonb_array_elements(v_ops) LOOP
    v_outbox_id := COALESCE(v_op->>'id', '');
    v_idem := COALESCE(v_op->>'idempotencyKey', '');
    v_entity_type_raw := COALESCE(v_op->>'entityType', '');
    v_entity_type := NULL;
    v_entity_id := COALESCE(v_op->>'entityId', '');
    v_operation := upper(COALESCE(v_op->>'operation', ''));
    v_payload := CASE WHEN jsonb_typeof(v_op->'payload') = 'object' THEN v_op->'payload' ELSE '{}'::jsonb END;
    v_now := public.epoch_ms();
    v_status := 'REJECTED';
    v_message := NULL;
    v_next_version := NULL;
    v_has_existing := false;
    v_seen_result := NULL;

    BEGIN
      IF v_idem = '' OR char_length(v_idem) > 200 THEN
        v_message := 'idempotencyKey manquant ou invalide.';
      ELSE
        SELECT result_json INTO v_seen_result FROM public.sync_operations
         WHERE company_id = p_company_id AND idempotency_key = v_idem;
        IF FOUND THEN
          v_status := 'DUPLICATE';
          v_message := 'Opération déjà traitée.';
        ELSE
          v_entity_type := public.normalize_entity_type(v_entity_type_raw);
          IF v_entity_type IS NULL THEN
            v_message := format('Type d''entité invalide (%s).', left(v_entity_type_raw, 40));
          ELSIF v_entity_id = '' OR char_length(v_entity_id) > 100 THEN
            v_message := 'Identifiant entité invalide.';
          ELSIF v_operation NOT IN ('CREATE', 'UPDATE', 'UPSERT', 'SOFT_DELETE', 'RESTORE', 'HARD_DELETE') THEN
            v_message := 'Opération invalide.';
          ELSE
            SELECT * INTO v_existing FROM public.business_records
             WHERE company_id = p_company_id AND entity_type = v_entity_type AND id = v_entity_id
             FOR UPDATE;
            v_has_existing := FOUND;

            IF v_operation = 'SOFT_DELETE' THEN
              v_next_version := CASE WHEN v_has_existing THEN v_existing.version + 1 ELSE 1 END;
              INSERT INTO public.business_records (company_id, entity_type, id, payload_json, version, is_deleted, deleted_at, updated_at, created_by, updated_by)
              VALUES (p_company_id, v_entity_type, v_entity_id,
                      CASE WHEN v_has_existing THEN v_existing.payload_json ELSE v_payload END,
                      v_next_version, true, v_now, v_now, v_uid, v_uid)
              ON CONFLICT (company_id, entity_type, id) DO UPDATE SET
                version = excluded.version, is_deleted = true, deleted_at = excluded.deleted_at,
                updated_at = GREATEST(public.business_records.updated_at + 1, excluded.updated_at), updated_by = excluded.updated_by;
              v_status := 'APPLIED';

            ELSIF v_operation = 'RESTORE' THEN
              IF NOT v_has_existing THEN
                v_message := 'Enregistrement introuvable.';
              ELSE
                v_next_version := v_existing.version + 1;
                UPDATE public.business_records SET
                  is_deleted = false, deleted_at = NULL, version = v_next_version,
                  updated_at = GREATEST(v_existing.updated_at + 1, v_now), updated_by = v_uid
                WHERE company_id = p_company_id AND entity_type = v_entity_type AND id = v_entity_id;
                v_status := 'APPLIED';
              END IF;

            ELSIF v_operation = 'HARD_DELETE' THEN
              -- Compatibilité : une suppression définitive locale devient un tombstone
              -- côté serveur pour que les autres appareils la reçoivent (aucune perte silencieuse).
              v_next_version := CASE WHEN v_has_existing THEN v_existing.version + 1 ELSE 1 END;
              INSERT INTO public.business_records (company_id, entity_type, id, payload_json, version, is_deleted, deleted_at, updated_at, created_by, updated_by)
              VALUES (p_company_id, v_entity_type, v_entity_id,
                      CASE WHEN v_has_existing THEN v_existing.payload_json ELSE v_payload END,
                      v_next_version, true, v_now, v_now, v_uid, v_uid)
              ON CONFLICT (company_id, entity_type, id) DO UPDATE SET
                version = excluded.version, is_deleted = true, deleted_at = excluded.deleted_at,
                updated_at = GREATEST(public.business_records.updated_at + 1, excluded.updated_at), updated_by = excluded.updated_by;
              v_status := 'APPLIED';

            ELSE
              v_incoming_version := COALESCE(NULLIF(v_payload->>'version', '')::int, 1);
              IF v_has_existing AND v_incoming_version <= v_existing.version THEN
                v_status := 'CONFLICT';
                v_message := format('Conflit de version : serveur v%s, client v%s.', v_existing.version, v_incoming_version);
                v_next_version := v_existing.version;
                INSERT INTO public.sync_conflicts (company_id, entity_type, entity_id, local_payload, server_payload, client_version, server_version, device_id)
                VALUES (p_company_id, v_entity_type, v_entity_id, v_payload, v_existing.payload_json, v_incoming_version, v_existing.version, p_device_id);
              ELSE
                v_applied_payload := v_payload || jsonb_build_object('id', v_entity_id, 'companyId', p_company_id);
                IF v_entity_type = 'INVOICE' AND (v_applied_payload ? 'subtotalHt') THEN
                  SELECT * INTO v_totals FROM public.compute_invoice_totals(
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
                v_next_version := CASE WHEN v_has_existing THEN v_existing.version + 1 ELSE GREATEST(1, v_incoming_version) END;
                v_applied_payload := v_applied_payload || jsonb_build_object('version', v_next_version, 'updatedAt', v_now);
                INSERT INTO public.business_records (company_id, entity_type, id, payload_json, version, is_deleted, deleted_at, updated_at, created_by, updated_by)
                VALUES (p_company_id, v_entity_type, v_entity_id, v_applied_payload, v_next_version, false, NULL, v_now, v_uid, v_uid)
                ON CONFLICT (company_id, entity_type, id) DO UPDATE SET
                  payload_json = excluded.payload_json, version = excluded.version,
                  is_deleted = false, deleted_at = NULL,
                  updated_at = GREATEST(public.business_records.updated_at + 1, excluded.updated_at), updated_by = excluded.updated_by;
                v_status := 'APPLIED';
              END IF;
            END IF;

            IF v_status = 'APPLIED' THEN
              INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
              VALUES (p_company_id, v_uid, COALESCE(v_actor, 'Utilisateur'), v_entity_type, v_operation, v_entity_id, v_now);
            END IF;
          END IF;
        END IF;
      END IF;
    EXCEPTION WHEN OTHERS THEN
      v_status := 'REJECTED';
      v_message := COALESCE(v_message, 'Opération rejetée.');
    END;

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
      v_result := v_result || jsonb_build_object('serverVersion', v_existing.version);
    END IF;

    IF v_idem <> '' AND char_length(v_idem) <= 200 AND v_status IN ('APPLIED', 'CONFLICT') THEN
      INSERT INTO public.sync_operations (company_id, idempotency_key, device_id, entity_type, entity_id, operation, result_status, result_json, created_at)
      VALUES (p_company_id, v_idem, p_device_id, COALESCE(v_entity_type, v_entity_type_raw), left(v_entity_id, 100), v_operation, v_status, v_result, v_now)
      ON CONFLICT (company_id, idempotency_key) DO NOTHING;
    END IF;

    v_results := v_results || jsonb_build_array(v_result);
  END LOOP;

  RETURN jsonb_build_object('serverTime', public.epoch_ms(), 'results', v_results);
END;
$$;

-- Pull incrémental paginé. Curseur simple : p_since (updated_at).
-- Curseur sûr sans perte en cas d'égalité d'horodatage : p_since + p_since_type + p_since_id
-- (renvoyés dans nextCursor). L'application doit réappliquer les changements de façon idempotente.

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
STABLE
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

  SELECT * INTO v_dev FROM public.connected_devices WHERE id = p_device_id;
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
    SELECT updated_at, entity_type, id FROM page
    ORDER BY updated_at DESC, entity_type DESC, id DESC
    LIMIT 1
  )
  SELECT agg.changes, agg.cnt, last_row.updated_at, last_row.entity_type, last_row.id
    INTO v_changes, v_count, v_last_at, v_last_type, v_last_id
  FROM agg LEFT JOIN last_row ON true;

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

-- ============================================================
-- Privilèges d'exécution
-- ============================================================

DO $$
DECLARE
  fn RECORD;
BEGIN
  FOR fn IN
    SELECT p.oid::regprocedure AS sig
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'public'
      AND p.proname IN (
        'epoch_ms', 'safe_uuid', 'current_user_id', 'company_role', 'is_company_member',
        'has_company_role', 'can_write_company', 'can_manage_company', 'is_company_owner',
        'normalize_entity_type', 'compute_invoice_totals', 'touch_business_record',
        'get_my_workspaces', 'create_company', 'update_company_settings',
        'create_invitation', 'revoke_invitation', 'redeem_invitation',
        'set_member_role', 'remove_member', 'register_device', 'set_device_approval',
        'create_pairing_token', 'revoke_pairing_token', 'claim_pairing_token',
        'register_document', 'sync_push', 'sync_pull'
      )
  LOOP
    EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC, anon', fn.sig);
    EXECUTE format('GRANT EXECUTE ON FUNCTION %s TO authenticated, service_role', fn.sig);
  END LOOP;
END;
$$;

COMMIT;

-- Mise à jour des privilèges pour la nouvelle signature sync_pull.
GRANT EXECUTE ON FUNCTION public.sync_push(UUID, UUID, JSONB) TO authenticated;
GRANT EXECUTE ON FUNCTION public.sync_pull(UUID, BIGINT, TEXT, TEXT, INTEGER, UUID) TO authenticated;

COMMIT;
