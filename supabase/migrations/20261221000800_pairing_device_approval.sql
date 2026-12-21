-- REVÊTEMENT — Require explicit device approval when enabled by the company.
-- A pairing token grants membership, but it must not bypass the company's
-- require_device_approval setting. Pending devices cannot sync until approved.

BEGIN;

CREATE OR REPLACE FUNCTION public.claim_pairing_token(
  p_token TEXT,
  p_device_name TEXT,
  p_platform TEXT
)
RETURNS TABLE(company_id UUID, device_id UUID, granted_role TEXT, approval_status TEXT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid UUID := auth.uid();
  v_email TEXT := lower(COALESCE(auth.email(), ''));
  v_platform TEXT := upper(btrim(COALESCE(p_platform, 'ANDROID')));
  v_hash TEXT;
  v_token public.pairing_tokens%ROWTYPE;
  v_now BIGINT := public.epoch_ms();
  v_device UUID;
  v_role TEXT;
  v_name TEXT;
  v_actor TEXT;
  v_status TEXT;
  v_requires_approval BOOLEAN := false;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Authentification requise avant appairage.' USING ERRCODE = '28000';
  END IF;
  IF v_platform NOT IN ('WINDOWS', 'ANDROID') THEN
    RAISE EXCEPTION 'Plateforme invalide.' USING ERRCODE = '22023';
  END IF;
  IF char_length(COALESCE(p_token, '')) < 16 THEN
    RAISE EXCEPTION 'Jeton d''appairage invalide.' USING ERRCODE = '22023';
  END IF;
  v_hash := encode(sha256(convert_to(p_token, 'UTF8')), 'hex');

  UPDATE public.pairing_tokens
     SET consumed_at = v_now
   WHERE token_hash = v_hash
     AND consumed_at IS NULL
     AND revoked_at IS NULL
     AND expires_at > v_now
  RETURNING * INTO v_token;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Jeton d''appairage invalide, expiré, révoqué ou déjà utilisé.' USING ERRCODE = '22023';
  END IF;

  SELECT COALESCE(c.require_device_approval, false)
    INTO v_requires_approval
    FROM public.companies c
   WHERE c.id = v_token.company_id;
  v_status := CASE WHEN v_requires_approval THEN 'EN_ATTENTE' ELSE 'APPROUVÉ' END;

  v_name := left(COALESCE(NULLIF(btrim(COALESCE(p_device_name, '')), ''), 'Appareil appairé'), 120);
  INSERT INTO public.connected_devices
    (company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at, created_at)
  VALUES
    (v_token.company_id, v_uid, v_name, v_platform, v_status, false, v_now, v_now)
  RETURNING id INTO v_device;

  UPDATE public.pairing_tokens
     SET consumed_by_device_id = v_device
   WHERE id = v_token.id;

  INSERT INTO public.profiles (id, full_name, email, created_at, updated_at)
  VALUES (v_uid, split_part(v_email, '@', 1), v_email, v_now, v_now)
  ON CONFLICT (id) DO UPDATE SET email = excluded.email, updated_at = excluded.updated_at;
  SELECT COALESCE(NULLIF(full_name, ''), split_part(v_email, '@', 1))
    INTO v_actor
    FROM public.profiles
   WHERE id = v_uid;

  SELECT m.role INTO v_role
    FROM public.company_members m
   WHERE m.company_id = v_token.company_id AND m.user_id = v_uid;
  IF v_role IS NULL THEN
    INSERT INTO public.company_members
      (company_id, user_id, full_name, email, role, is_active, created_at, updated_at)
    VALUES
      (v_token.company_id, v_uid, v_actor, v_email, v_token.role_to_grant, true, v_now, v_now);
    v_role := v_token.role_to_grant;
  ELSIF NOT EXISTS (
    SELECT 1
      FROM public.company_members m
     WHERE m.company_id = v_token.company_id
       AND m.user_id = v_uid
       AND m.is_active
  ) THEN
    UPDATE public.company_members
       SET is_active = true, updated_at = v_now
     WHERE company_id = v_token.company_id AND user_id = v_uid;
  END IF;

  INSERT INTO public.audit_logs
    (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES
    (v_token.company_id, v_uid, v_actor, 'APPAREILS',
     CASE WHEN v_requires_approval THEN 'CLAIM_QR_PAIRING_PENDING' ELSE 'CLAIM_QR_PAIRING' END,
     v_name, v_now);

  RETURN QUERY SELECT v_token.company_id, v_device, v_role, v_status;
END;
$$;

COMMIT;
