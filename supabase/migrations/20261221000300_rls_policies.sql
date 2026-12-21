-- COMPANY GUARD — Phase 1 : Row Level Security (isolation multi-entreprises + RBAC)
-- Principes :
--   * anon n'a AUCUN accès aux tables publiques.
--   * authenticated ne voit que les lignes des entreprises dont il est membre actif.
--   * les écritures sensibles (création d'entreprise, invitations, rôles, appareils,
--     appairage, synchronisation, documents) passent par des RPC SECURITY DEFINER
--     qui revérifient l'appartenance et le rôle.

BEGIN;

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.companies ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.company_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.invitations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.connected_devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.pairing_tokens ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.business_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sync_operations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sync_conflicts ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.documents ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.reminder_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.audit_logs ENABLE ROW LEVEL SECURITY;

-- ---------- profiles ----------
DROP POLICY IF EXISTS profiles_select_self ON public.profiles;
CREATE POLICY profiles_select_self ON public.profiles
  FOR SELECT TO authenticated
  USING (id = auth.uid());

DROP POLICY IF EXISTS profiles_update_self ON public.profiles;
CREATE POLICY profiles_update_self ON public.profiles
  FOR UPDATE TO authenticated
  USING (id = auth.uid())
  WITH CHECK (id = auth.uid());

-- ---------- companies ----------
DROP POLICY IF EXISTS companies_select_member ON public.companies;
CREATE POLICY companies_select_member ON public.companies
  FOR SELECT TO authenticated
  USING (public.is_company_member(id));

DROP POLICY IF EXISTS companies_update_manager ON public.companies;
CREATE POLICY companies_update_manager ON public.companies
  FOR UPDATE TO authenticated
  USING (public.can_manage_company(id))
  WITH CHECK (public.can_manage_company(id));
-- INSERT/DELETE : uniquement via create_company() / service_role.

-- ---------- company_members ----------
DROP POLICY IF EXISTS company_members_select_member ON public.company_members;
CREATE POLICY company_members_select_member ON public.company_members
  FOR SELECT TO authenticated
  USING (public.is_company_member(company_id));
-- Écritures : RPC create_company / redeem_invitation / set_member_role / remove_member.

-- ---------- invitations ----------
DROP POLICY IF EXISTS invitations_select_manager ON public.invitations;
CREATE POLICY invitations_select_manager ON public.invitations
  FOR SELECT TO authenticated
  USING (public.can_manage_company(company_id));
-- Écritures : RPC create_invitation / revoke_invitation / redeem_invitation.

-- ---------- connected_devices ----------
DROP POLICY IF EXISTS connected_devices_select_member ON public.connected_devices;
CREATE POLICY connected_devices_select_member ON public.connected_devices
  FOR SELECT TO authenticated
  USING (public.is_company_member(company_id));
-- Écritures : RPC register_device / set_device_approval / claim_pairing_token.

-- ---------- pairing_tokens ----------
DROP POLICY IF EXISTS pairing_tokens_select_manager ON public.pairing_tokens;
CREATE POLICY pairing_tokens_select_manager ON public.pairing_tokens
  FOR SELECT TO authenticated
  USING (public.can_manage_company(company_id));
-- Écritures : RPC create_pairing_token / revoke_pairing_token / claim_pairing_token.

-- ---------- business_records ----------
DROP POLICY IF EXISTS business_records_select_member ON public.business_records;
CREATE POLICY business_records_select_member ON public.business_records
  FOR SELECT TO authenticated
  USING (public.is_company_member(company_id));

DROP POLICY IF EXISTS business_records_insert_writer ON public.business_records;
CREATE POLICY business_records_insert_writer ON public.business_records
  FOR INSERT TO authenticated
  WITH CHECK (public.can_write_company(company_id));

DROP POLICY IF EXISTS business_records_update_writer ON public.business_records;
CREATE POLICY business_records_update_writer ON public.business_records
  FOR UPDATE TO authenticated
  USING (public.can_write_company(company_id))
  WITH CHECK (public.can_write_company(company_id));

DROP POLICY IF EXISTS business_records_delete_manager ON public.business_records;
CREATE POLICY business_records_delete_manager ON public.business_records
  FOR DELETE TO authenticated
  USING (public.can_manage_company(company_id));

-- ---------- sync_operations (écriture via sync_push uniquement) ----------
DROP POLICY IF EXISTS sync_operations_select_member ON public.sync_operations;
CREATE POLICY sync_operations_select_member ON public.sync_operations
  FOR SELECT TO authenticated
  USING (public.is_company_member(company_id));

-- ---------- sync_conflicts ----------
DROP POLICY IF EXISTS sync_conflicts_select_member ON public.sync_conflicts;
CREATE POLICY sync_conflicts_select_member ON public.sync_conflicts
  FOR SELECT TO authenticated
  USING (public.is_company_member(company_id));

DROP POLICY IF EXISTS sync_conflicts_update_manager ON public.sync_conflicts;
CREATE POLICY sync_conflicts_update_manager ON public.sync_conflicts
  FOR UPDATE TO authenticated
  USING (public.can_manage_company(company_id))
  WITH CHECK (public.can_manage_company(company_id));

-- ---------- documents ----------
DROP POLICY IF EXISTS documents_select_member ON public.documents;
CREATE POLICY documents_select_member ON public.documents
  FOR SELECT TO authenticated
  USING (public.is_company_member(company_id));

DROP POLICY IF EXISTS documents_delete_manager ON public.documents;
CREATE POLICY documents_delete_manager ON public.documents
  FOR DELETE TO authenticated
  USING (public.can_manage_company(company_id));
-- INSERT : uniquement via register_document() après téléversement Storage vérifié.

-- ---------- reminder_states ----------
DROP POLICY IF EXISTS reminder_states_select_member ON public.reminder_states;
CREATE POLICY reminder_states_select_member ON public.reminder_states
  FOR SELECT TO authenticated
  USING (public.is_company_member(company_id));

DROP POLICY IF EXISTS reminder_states_insert_member ON public.reminder_states;
CREATE POLICY reminder_states_insert_member ON public.reminder_states
  FOR INSERT TO authenticated
  WITH CHECK (public.is_company_member(company_id));

DROP POLICY IF EXISTS reminder_states_update_member ON public.reminder_states;
CREATE POLICY reminder_states_update_member ON public.reminder_states
  FOR UPDATE TO authenticated
  USING (public.is_company_member(company_id))
  WITH CHECK (public.is_company_member(company_id));

DROP POLICY IF EXISTS reminder_states_delete_member ON public.reminder_states;
CREATE POLICY reminder_states_delete_member ON public.reminder_states
  FOR DELETE TO authenticated
  USING (public.is_company_member(company_id));

-- ---------- audit_logs (lecture membres, ajout via RPC uniquement) ----------
DROP POLICY IF EXISTS audit_logs_select_member ON public.audit_logs;
CREATE POLICY audit_logs_select_member ON public.audit_logs
  FOR SELECT TO authenticated
  USING (public.is_company_member(company_id));

-- ---------- Privilèges de table ----------
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM anon, public;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO authenticated;
GRANT ALL ON ALL TABLES IN SCHEMA public TO service_role;

COMMIT;
