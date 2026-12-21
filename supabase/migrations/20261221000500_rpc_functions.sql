-- COMPANY GUARD — Phase 1 : RPC métier, sécurité et synchronisation réelle (push/pull)
-- Toutes les fonctions vérifient auth.uid(), l'appartenance à l'entreprise et le rôle.
-- Retour JSON compatible avec le contrat actuel des applications et du serveur Node.js.

BEGIN;

-- ============================================================
-- Organisation, membres, invitations
-- ============================================================

CREATE OR REPLACE FUNCTION public.get_my_workspaces()
RETURNS TABLE (company_id UUID, name TEXT, role TEXT, currency TEXT)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT c.id, c.name, m.role, c.currency
  FROM public.company_members m
  JOIN public.companies c ON c.id = m.company_id
  WHERE m.user_id = auth.uid() AND m.is_active = true
  ORDER BY c.created_at ASC;
$$;

CREATE OR REPLACE FUNCTION public.create_company(
  p_name TEXT,
  p_owner_name TEXT DEFAULT NULL,
  p_sector TEXT DEFAULT 'Services',
  p_currency TEXT DEFAULT 'DZD',
  p_vat_rate NUMERIC DEFAULT 19
)
RETURNS UUID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid UUID := auth.uid();
  v_email TEXT := lower(COALESCE(auth.email(), ''));
  v_owner TEXT := btrim(COALESCE(p_owner_name, ''));
  v_company UUID;
  v_now BIGINT := public.epoch_ms();
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Authentification requise.' USING ERRCODE = '28000';
  END IF;
  IF char_length(btrim(COALESCE(p_name, ''))) = 0 THEN
    RAISE EXCEPTION 'Nom de société requis.' USING ERRCODE = '22023';
  END IF;
  IF v_email = '' OR position('@' IN v_email) < 2 THEN
    RAISE EXCEPTION 'E-mail authentifié requis.' USING ERRCODE = '22023';
  END IF;
  IF v_owner = '' THEN
    v_owner := split_part(v_email, '@', 1);
  END IF;

  INSERT INTO public.profiles (id, full_name, email, created_at, updated_at)
  VALUES (v_uid, v_owner, v_email, v_now, v_now)
  ON CONFLICT (id) DO UPDATE
    SET email = excluded.email,
        full_name = CASE WHEN char_length(public.profiles.full_name) = 0 THEN excluded.full_name ELSE public.profiles.full_name END,
        updated_at = excluded.updated_at;

  INSERT INTO public.companies (name, sector, currency, default_vat_rate, created_at, updated_at)
  VALUES (
    btrim(p_name),
    COALESCE(NULLIF(btrim(COALESCE(p_sector, '')), ''), 'Services'),
    upper(COALESCE(NULLIF(btrim(COALESCE(p_currency, '')), ''), 'DZD')),
    COALESCE(p_vat_rate, 19),
    v_now,
    v_now
  )
  RETURNING id INTO v_company;

  INSERT INTO public.company_members (company_id, user_id, full_name, email, role, is_active, created_at, updated_at)
  VALUES (v_company, v_uid, v_owner, v_email, 'PROPRIÉTAIRE', true, v_now, v_now);

  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (v_company, v_uid, v_owner, 'SÉCURITÉ', 'CREATE_COMPANY', btrim(p_name), v_now);

  RETURN v_company;
END;
$$;

CREATE OR REPLACE FUNCTION public.update_company_settings(
  p_company_id UUID,
  p_name TEXT DEFAULT NULL,
  p_sector TEXT DEFAULT NULL,
  p_currency TEXT DEFAULT NULL,
  p_vat_rate NUMERIC DEFAULT NULL,
  p_require_device_approval BOOLEAN DEFAULT NULL
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_now BIGINT := public.epoch_ms();
  v_actor TEXT;
BEGIN
  IF NOT public.can_manage_company(p_company_id) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  UPDATE public.companies SET
    name = COALESCE(NULLIF(btrim(COALESCE(p_name, '')), ''), name),
    sector = COALESCE(NULLIF(btrim(COALESCE(p_sector, '')), ''), sector),
    currency = COALESCE(NULLIF(upper(btrim(COALESCE(p_currency, ''))), ''), currency),
    default_vat_rate = COALESCE(p_vat_rate, default_vat_rate),
    require_device_approval = COALESCE(p_require_device_approval, require_device_approval),
    updated_at = v_now
  WHERE id = p_company_id;

  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur') INTO v_actor FROM public.profiles p WHERE p.id = auth.uid();
  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (p_company_id, auth.uid(), COALESCE(v_actor, 'Utilisateur'), 'PARAMÈTRES', 'UPDATE_COMPANY', COALESCE(p_name, p_company_id::text), v_now);
END;
$$;

-- Jeton d'invitation : 256 bits aléatoires issus de deux UUID v4, seul le SHA-256 est stocké.
CREATE OR REPLACE FUNCTION public.create_invitation(
  p_company_id UUID,
  p_email TEXT,
  p_role TEXT DEFAULT 'GESTIONNAIRE',
  p_ttl_hours INTEGER DEFAULT 72
)
RETURNS TABLE (id UUID, token TEXT, expires_at BIGINT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_email TEXT := lower(btrim(COALESCE(p_email, '')));
  v_role TEXT := upper(btrim(COALESCE(p_role, 'GESTIONNAIRE')));
  v_token TEXT;
  v_id UUID;
  v_expires BIGINT;
  v_now BIGINT := public.epoch_ms();
  v_actor TEXT;
BEGIN
  IF NOT public.can_manage_company(p_company_id) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  IF v_email = '' OR position('@' IN v_email) < 2 THEN
    RAISE EXCEPTION 'Adresse e-mail invalide.' USING ERRCODE = '22023';
  END IF;
  IF v_role NOT IN ('ADMIN', 'GESTIONNAIRE', 'LECTEUR') THEN
    RAISE EXCEPTION 'Rôle invité invalide.' USING ERRCODE = '22023';
  END IF;
  IF p_ttl_hours IS NULL OR p_ttl_hours < 1 OR p_ttl_hours > 720 THEN
    RAISE EXCEPTION 'Durée de validité invalide (1 à 720 heures).' USING ERRCODE = '22023';
  END IF;

  v_token := replace(gen_random_uuid()::text, '-', '') || replace(gen_random_uuid()::text, '-', '');
  v_expires := v_now + (p_ttl_hours::bigint * 3600000);

  DELETE FROM public.invitations i
   WHERE i.company_id = p_company_id AND i.email = v_email AND i.accepted_at IS NULL AND i.revoked_at IS NULL AND i.expires_at <= v_now;

  INSERT INTO public.invitations (company_id, email, role, token_hash, invited_by, expires_at, created_at)
  VALUES (p_company_id, v_email, v_role, encode(sha256(convert_to(v_token, 'UTF8')), 'hex'), auth.uid(), v_expires, v_now)
  RETURNING invitations.id INTO v_id;

  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur') INTO v_actor FROM public.profiles p WHERE p.id = auth.uid();
  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (p_company_id, auth.uid(), COALESCE(v_actor, 'Utilisateur'), 'UTILISATEURS', 'INVITATION', v_email || ' (' || v_role || ')', v_now);

  RETURN QUERY SELECT v_id, v_token, v_expires;
END;
$$;

CREATE OR REPLACE FUNCTION public.revoke_invitation(p_invitation_id UUID)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_company UUID;
BEGIN
  SELECT company_id INTO v_company FROM public.invitations WHERE id = p_invitation_id FOR UPDATE;
  IF v_company IS NULL THEN
    RAISE EXCEPTION 'Invitation introuvable.' USING ERRCODE = 'P0002';
  END IF;
  IF NOT public.can_manage_company(v_company) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  UPDATE public.invitations SET revoked_at = public.epoch_ms()
   WHERE id = p_invitation_id AND accepted_at IS NULL AND revoked_at IS NULL;
END;
$$;

CREATE OR REPLACE FUNCTION public.redeem_invitation(p_token TEXT)
RETURNS UUID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid UUID := auth.uid();
  v_email TEXT := lower(COALESCE(auth.email(), ''));
  v_hash TEXT;
  v_inv public.invitations%ROWTYPE;
  v_now BIGINT := public.epoch_ms();
  v_name TEXT;
  v_existing_role TEXT;
  v_granted TEXT;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Authentification requise.' USING ERRCODE = '28000';
  END IF;
  IF char_length(COALESCE(p_token, '')) < 16 THEN
    RAISE EXCEPTION 'Jeton d''invitation invalide.' USING ERRCODE = '22023';
  END IF;
  v_hash := encode(sha256(convert_to(p_token, 'UTF8')), 'hex');

  SELECT * INTO v_inv FROM public.invitations WHERE token_hash = v_hash FOR UPDATE;
  IF NOT FOUND OR v_inv.revoked_at IS NOT NULL THEN
    RAISE EXCEPTION 'Invitation invalide ou révoquée.' USING ERRCODE = '22023';
  END IF;
  IF v_inv.accepted_at IS NOT NULL THEN
    RAISE EXCEPTION 'Invitation déjà utilisée.' USING ERRCODE = '23505';
  END IF;
  IF v_inv.expires_at <= v_now THEN
    RAISE EXCEPTION 'Invitation expirée.' USING ERRCODE = '22023';
  END IF;
  IF v_email = '' OR v_email <> v_inv.email THEN
    RAISE EXCEPTION 'Cette invitation ne correspond pas à votre adresse e-mail.' USING ERRCODE = '42501';
  END IF;

  v_name := split_part(v_email, '@', 1);
  INSERT INTO public.profiles (id, full_name, email, created_at, updated_at)
  VALUES (v_uid, v_name, v_email, v_now, v_now)
  ON CONFLICT (id) DO UPDATE SET email = excluded.email, updated_at = excluded.updated_at;
  SELECT COALESCE(NULLIF(full_name, ''), v_name) INTO v_name FROM public.profiles WHERE id = v_uid;

  SELECT m.role INTO v_existing_role
    FROM public.company_members m
   WHERE m.company_id = v_inv.company_id AND m.user_id = v_uid;
  IF v_existing_role IS NULL THEN
    INSERT INTO public.company_members (company_id, user_id, full_name, email, role, is_active, created_at, updated_at)
    VALUES (v_inv.company_id, v_uid, v_name, v_email, v_inv.role, true, v_now, v_now);
    v_granted := v_inv.role;
  ELSE
    UPDATE public.company_members SET is_active = true, full_name = v_name, updated_at = v_now
     WHERE company_id = v_inv.company_id AND user_id = v_uid;
    v_granted := v_existing_role;
  END IF;

  UPDATE public.invitations SET accepted_at = v_now, accepted_by = v_uid WHERE id = v_inv.id;

  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (v_inv.company_id, v_uid, v_name, 'UTILISATEURS', 'ACCEPT_INVITATION', v_email || ' (' || v_granted || ')', v_now);

  RETURN v_inv.company_id;
END;
$$;

CREATE OR REPLACE FUNCTION public.set_member_role(p_member_id UUID, p_role TEXT)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_target public.company_members%ROWTYPE;
  v_new_role TEXT := upper(btrim(COALESCE(p_role, '')));
  v_actor_role TEXT;
  v_other_owners INT;
  v_now BIGINT := public.epoch_ms();
  v_actor TEXT;
BEGIN
  SELECT * INTO v_target FROM public.company_members WHERE id = p_member_id FOR UPDATE;
  IF NOT FOUND OR NOT v_target.is_active THEN
    RAISE EXCEPTION 'Membre introuvable.' USING ERRCODE = 'P0002';
  END IF;
  IF NOT public.can_manage_company(v_target.company_id) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  IF v_new_role NOT IN ('PROPRIÉTAIRE', 'ADMIN', 'GESTIONNAIRE', 'LECTEUR') THEN
    RAISE EXCEPTION 'Rôle invalide.' USING ERRCODE = '22023';
  END IF;
  v_actor_role := public.company_role(v_target.company_id);
  IF v_actor_role <> 'PROPRIÉTAIRE' AND (v_target.role IN ('PROPRIÉTAIRE', 'ADMIN') OR v_new_role IN ('PROPRIÉTAIRE', 'ADMIN')) THEN
    RAISE EXCEPTION 'Seul le propriétaire peut gérer les rôles administrateur/propriétaire.' USING ERRCODE = '42501';
  END IF;
  IF v_target.role = 'PROPRIÉTAIRE' AND v_new_role <> 'PROPRIÉTAIRE' THEN
    SELECT COUNT(*) INTO v_other_owners FROM public.company_members
     WHERE company_id = v_target.company_id AND role = 'PROPRIÉTAIRE' AND is_active AND id <> v_target.id;
    IF v_other_owners = 0 THEN
      RAISE EXCEPTION 'Impossible de rétrograder le dernier propriétaire.' USING ERRCODE = '23514';
    END IF;
  END IF;

  UPDATE public.company_members SET role = v_new_role, updated_at = v_now WHERE id = p_member_id;
  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur') INTO v_actor FROM public.profiles p WHERE p.id = auth.uid();
  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (v_target.company_id, auth.uid(), COALESCE(v_actor, 'Utilisateur'), 'UTILISATEURS', 'CHANGE_ROLE', v_target.email || ' -> ' || v_new_role, v_now);
END;
$$;

CREATE OR REPLACE FUNCTION public.remove_member(p_member_id UUID)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_target public.company_members%ROWTYPE;
  v_actor_role TEXT;
  v_other_owners INT;
  v_now BIGINT := public.epoch_ms();
  v_actor TEXT;
BEGIN
  SELECT * INTO v_target FROM public.company_members WHERE id = p_member_id FOR UPDATE;
  IF NOT FOUND OR NOT v_target.is_active THEN
    RAISE EXCEPTION 'Membre introuvable.' USING ERRCODE = 'P0002';
  END IF;
  v_actor_role := public.company_role(v_target.company_id);
  IF NOT public.can_manage_company(v_target.company_id) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  IF v_target.role IN ('PROPRIÉTAIRE', 'ADMIN') AND v_actor_role <> 'PROPRIÉTAIRE' THEN
    RAISE EXCEPTION 'Seul le propriétaire peut retirer un administrateur.' USING ERRCODE = '42501';
  END IF;
  IF v_target.role = 'PROPRIÉTAIRE' THEN
    SELECT COUNT(*) INTO v_other_owners FROM public.company_members
     WHERE company_id = v_target.company_id AND role = 'PROPRIÉTAIRE' AND is_active AND id <> v_target.id;
    IF v_other_owners = 0 THEN
      RAISE EXCEPTION 'Impossible de retirer le dernier propriétaire.' USING ERRCODE = '23514';
    END IF;
  END IF;

  UPDATE public.company_members SET is_active = false, updated_at = v_now WHERE id = p_member_id;
  UPDATE public.connected_devices SET is_revoked = true, approval_status = 'RÉVOQUÉ'
   WHERE company_id = v_target.company_id AND user_id = v_target.user_id;
  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur') INTO v_actor FROM public.profiles p WHERE p.id = auth.uid();
  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (v_target.company_id, auth.uid(), COALESCE(v_actor, 'Utilisateur'), 'UTILISATEURS', 'REMOVE_MEMBER', v_target.email, v_now);
END;
$$;

-- ============================================================
-- Appareils et appairage QR
-- ============================================================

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
  IF NOT public.is_company_member(p_company_id) THEN
    RAISE EXCEPTION 'Accès refusé pour cette entreprise.' USING ERRCODE = '42501';
  END IF;
  IF v_platform NOT IN ('WINDOWS', 'ANDROID', 'SERVER', 'UNKNOWN') THEN
    v_platform := 'UNKNOWN';
  END IF;

  IF p_device_id IS NOT NULL THEN
    SELECT * INTO v_device FROM public.connected_devices WHERE id = p_device_id FOR UPDATE;
    IF FOUND THEN
      IF v_device.company_id <> p_company_id OR v_device.user_id <> v_uid THEN
        RAISE EXCEPTION 'Identifiant d''appareil en conflit.' USING ERRCODE = '42501';
      END IF;
      IF v_device.is_revoked OR v_device.approval_status = 'RÉVOQUÉ' THEN
        RAISE EXCEPTION 'Appareil révoqué.' USING ERRCODE = '42501';
      END IF;
      UPDATE public.connected_devices SET last_seen_at = v_now, device_name = v_name, platform = v_platform
       WHERE id = p_device_id;
      RETURN QUERY SELECT p_device_id, v_device.approval_status;
      RETURN;
    END IF;
  END IF;

  SELECT require_device_approval INTO v_requires_approval FROM public.companies WHERE id = p_company_id;
  v_status := CASE WHEN COALESCE(v_requires_approval, false) THEN 'EN_ATTENTE' ELSE 'APPROUVÉ' END;
  INSERT INTO public.connected_devices (company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at, created_at)
  VALUES (p_company_id, v_uid, v_name, v_platform, v_status, false, v_now, v_now)
  RETURNING id INTO v_new_id;

  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  SELECT p_company_id, v_uid, COALESCE(NULLIF(p.full_name, ''), 'Utilisateur'), 'APPAREILS', 'REGISTER_DEVICE', v_name, v_now
  FROM (SELECT 1) x LEFT JOIN public.profiles p ON p.id = v_uid;

  RETURN QUERY SELECT v_new_id, v_status;
END;
$$;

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
  SELECT * INTO v_device FROM public.connected_devices WHERE id = p_device_id FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Appareil introuvable.' USING ERRCODE = 'P0002';
  END IF;
  IF NOT public.can_manage_company(v_device.company_id) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  UPDATE public.connected_devices SET
    approval_status = CASE WHEN p_approved THEN 'APPROUVÉ' ELSE 'RÉVOQUÉ' END,
    is_revoked = NOT COALESCE(p_approved, false),
    last_seen_at = v_now
  WHERE id = p_device_id;

  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur') INTO v_actor FROM public.profiles p WHERE p.id = auth.uid();
  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (v_device.company_id, auth.uid(), COALESCE(v_actor, 'Utilisateur'), 'APPAREILS',
          CASE WHEN p_approved THEN 'APPROVE_DEVICE' ELSE 'REVOKE_DEVICE' END, v_device.device_name, v_now);
END;
$$;

CREATE OR REPLACE FUNCTION public.create_pairing_token(
  p_company_id UUID,
  p_role_to_grant TEXT DEFAULT 'GESTIONNAIRE'
)
RETURNS TABLE (id UUID, token TEXT, expires_at BIGINT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_role TEXT := upper(btrim(COALESCE(p_role_to_grant, 'GESTIONNAIRE')));
  v_token TEXT;
  v_id UUID;
  v_expires BIGINT;
  v_now BIGINT := public.epoch_ms();
  v_actor TEXT;
BEGIN
  IF NOT public.can_manage_company(p_company_id) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  IF v_role NOT IN ('ADMIN', 'GESTIONNAIRE', 'LECTEUR') THEN
    RAISE EXCEPTION 'Rôle d''appairage invalide.' USING ERRCODE = '22023';
  END IF;
  v_token := replace(gen_random_uuid()::text, '-', '') || replace(gen_random_uuid()::text, '-', '');
  v_expires := v_now + 300000; -- 5 minutes
  INSERT INTO public.pairing_tokens (company_id, created_by_user_id, token_hash, role_to_grant, expires_at, created_at)
  VALUES (p_company_id, auth.uid(), encode(sha256(convert_to(v_token, 'UTF8')), 'hex'), v_role, v_expires, v_now)
  RETURNING pairing_tokens.id INTO v_id;

  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur') INTO v_actor FROM public.profiles p WHERE p.id = auth.uid();
  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (p_company_id, auth.uid(), COALESCE(v_actor, 'Utilisateur'), 'APPAREILS', 'CREATE_QR_PAIRING', v_id::text, v_now);

  RETURN QUERY SELECT v_id, v_token, v_expires;
END;
$$;

CREATE OR REPLACE FUNCTION public.revoke_pairing_token(p_id UUID)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_company UUID;
BEGIN
  SELECT company_id INTO v_company FROM public.pairing_tokens WHERE id = p_id FOR UPDATE;
  IF v_company IS NULL THEN
    RAISE EXCEPTION 'Jeton introuvable.' USING ERRCODE = 'P0002';
  END IF;
  IF NOT public.can_manage_company(v_company) THEN
    RAISE EXCEPTION 'Permission administrateur requise.' USING ERRCODE = '42501';
  END IF;
  UPDATE public.pairing_tokens SET revoked_at = public.epoch_ms()
   WHERE id = p_id AND consumed_at IS NULL AND revoked_at IS NULL;
END;
$$;

-- Consommation atomique : l'utilisateur doit être authentifié (e-mail/mot de passe Supabase).
-- Si le jeton est valide, l'appareil est enregistré et l'utilisateur rejoint l'entreprise
-- avec le rôle accordé s'il n'en est pas déjà membre.
CREATE OR REPLACE FUNCTION public.claim_pairing_token(
  p_token TEXT,
  p_device_name TEXT,
  p_platform TEXT
)
RETURNS TABLE (company_id UUID, device_id UUID, granted_role TEXT, approval_status TEXT)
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

  v_name := left(COALESCE(NULLIF(btrim(COALESCE(p_device_name, '')), ''), 'Appareil appairé'), 120);
  INSERT INTO public.connected_devices (company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at, created_at)
  VALUES (v_token.company_id, v_uid, v_name, v_platform, 'APPROUVÉ', false, v_now, v_now)
  RETURNING id INTO v_device;

  UPDATE public.pairing_tokens SET consumed_by_device_id = v_device WHERE id = v_token.id;

  INSERT INTO public.profiles (id, full_name, email, created_at, updated_at)
  VALUES (v_uid, split_part(v_email, '@', 1), v_email, v_now, v_now)
  ON CONFLICT (id) DO UPDATE SET email = excluded.email, updated_at = excluded.updated_at;
  SELECT COALESCE(NULLIF(full_name, ''), split_part(v_email, '@', 1)) INTO v_actor FROM public.profiles WHERE id = v_uid;

  SELECT m.role INTO v_role FROM public.company_members m WHERE m.company_id = v_token.company_id AND m.user_id = v_uid;
  IF v_role IS NULL THEN
    INSERT INTO public.company_members (company_id, user_id, full_name, email, role, is_active, created_at, updated_at)
    VALUES (v_token.company_id, v_uid, v_actor, v_email, v_token.role_to_grant, true, v_now, v_now);
    v_role := v_token.role_to_grant;
  ELSIF NOT EXISTS (
    SELECT 1 FROM public.company_members m WHERE m.company_id = v_token.company_id AND m.user_id = v_uid AND m.is_active
  ) THEN
    UPDATE public.company_members SET is_active = true, updated_at = v_now
     WHERE company_id = v_token.company_id AND user_id = v_uid;
  END IF;

  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (v_token.company_id, v_uid, v_actor, 'APPAREILS', 'CLAIM_QR_PAIRING', v_name, v_now);

  v_status := 'APPROUVÉ';
  RETURN QUERY SELECT v_token.company_id, v_device, v_role, v_status;
END;
$$;

-- ============================================================
-- Documents (métadonnées après upload Storage vérifié)
-- ============================================================

CREATE OR REPLACE FUNCTION public.register_document(
  p_id UUID,
  p_company_id UUID,
  p_title TEXT,
  p_file_name TEXT,
  p_file_type TEXT,
  p_size_bytes BIGINT,
  p_sha256_hash TEXT,
  p_storage_path TEXT
)
RETURNS UUID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
  v_uid UUID := auth.uid();
  v_actor TEXT;
  v_now BIGINT := public.epoch_ms();
  v_file TEXT := left(COALESCE(NULLIF(btrim(COALESCE(p_file_name, '')), ''), 'document'), 200);
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Authentification requise.' USING ERRCODE = '28000';
  END IF;
  IF p_id IS NULL THEN
    RAISE EXCEPTION 'Identifiant document requis.' USING ERRCODE = '22023';
  END IF;
  IF NOT public.can_write_company(p_company_id) THEN
    RAISE EXCEPTION 'Permission écriture requise.' USING ERRCODE = '42501';
  END IF;
  IF p_storage_path IS NULL OR left(p_storage_path, char_length(p_company_id::text) + 1) <> (p_company_id::text || '/') THEN
    RAISE EXCEPTION 'Chemin de stockage interdit.' USING ERRCODE = '22023';
  END IF;
  IF p_sha256_hash IS NULL OR p_sha256_hash !~* '^[0-9a-f]{64}$' THEN
    RAISE EXCEPTION 'Empreinte SHA-256 invalide.' USING ERRCODE = '22023';
  END IF;
  IF p_size_bytes IS NULL OR p_size_bytes < 1 OR p_size_bytes > 15728640 THEN
    RAISE EXCEPTION 'Taille de fichier invalide (max 15 Mo).' USING ERRCODE = '22023';
  END IF;

  INSERT INTO public.profiles (id, full_name, email, created_at, updated_at)
  VALUES (v_uid, split_part(lower(COALESCE(auth.email(), '')), '@', 1), lower(COALESCE(auth.email(), '')), v_now, v_now)
  ON CONFLICT (id) DO NOTHING;
  SELECT COALESCE(NULLIF(full_name, ''), 'Utilisateur') INTO v_actor FROM public.profiles WHERE id = v_uid;

  INSERT INTO public.documents (id, company_id, title, file_name, file_type, size_bytes, sha256_hash, storage_path, uploaded_by, uploaded_by_id, created_at)
  VALUES (
    p_id, p_company_id,
    left(COALESCE(NULLIF(btrim(COALESCE(p_title, '')), ''), v_file), 200),
    v_file,
    left(COALESCE(NULLIF(btrim(COALESCE(p_file_type, '')), ''), 'UNKNOWN'), 20),
    p_size_bytes, lower(p_sha256_hash), p_storage_path,
    COALESCE(v_actor, 'Utilisateur'), v_uid, v_now
  );

  INSERT INTO public.audit_logs (company_id, actor_id, actor_name, module, action, target_label, created_at)
  VALUES (p_company_id, v_uid, COALESCE(v_actor, 'Utilisateur'), 'DOCUMENTS', 'UPLOAD', v_file, v_now);

  RETURN p_id;
END;
$$;

-- ============================================================
-- Synchronisation réelle : push idempotent + pull incrémental
-- ============================================================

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

  IF p_device_id IS NOT NULL THEN
    SELECT * INTO v_device FROM public.connected_devices WHERE id = p_device_id;
    IF NOT FOUND OR v_device.company_id <> p_company_id OR v_device.user_id <> v_uid THEN
      RAISE EXCEPTION 'Appareil inconnu pour cette entreprise.' USING ERRCODE = '42501';
    END IF;
    IF v_device.is_revoked OR v_device.approval_status <> 'APPROUVÉ' THEN
      RAISE EXCEPTION 'Appareil non approuvé ou révoqué.' USING ERRCODE = '42501';
    END IF;
    UPDATE public.connected_devices SET last_seen_at = public.epoch_ms() WHERE id = p_device_id;
  END IF;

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
  p_limit INTEGER DEFAULT 500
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
  v_changes JSONB;
  v_count INTEGER;
  v_last_at BIGINT;
  v_last_type TEXT;
  v_last_id TEXT;
BEGIN
  IF p_company_id IS NULL OR NOT public.is_company_member(p_company_id) THEN
    RAISE EXCEPTION 'Permission lecture requise pour cette entreprise.' USING ERRCODE = '42501';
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
