-- COMPANY GUARD V2 — Politiques Row Level Security (RLS) multi-tenant complètes
-- Isolation stricte par company_id + contrôle de rôle RBAC — ne jamais exposer service_role au client

ALTER TABLE companies ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE connected_devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE pairing_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE employees ENABLE ROW LEVEL SECURITY;
ALTER TABLE vehicles ENABLE ROW LEVEL SECURITY;
ALTER TABLE equipment ENABLE ROW LEVEL SECURITY;
ALTER TABLE contracts ENABLE ROW LEVEL SECURITY;
ALTER TABLE doc_attachments ENABLE ROW LEVEL SECURITY;
ALTER TABLE tasks ENABLE ROW LEVEL SECURITY;
ALTER TABLE appointments ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_movements ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoices ENABLE ROW LEVEL SECURITY;
ALTER TABLE sync_operations ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_logs ENABLE ROW LEVEL SECURITY;

-- Fonctions utilitaires sécurisées
CREATE OR REPLACE FUNCTION public.is_company_member(target_company UUID)
RETURNS BOOLEAN LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
    SELECT EXISTS (
        SELECT 1 FROM public.company_members
        WHERE company_id = target_company
          AND user_id = auth.uid()
          AND is_active = true
    );
$$;

CREATE OR REPLACE FUNCTION public.is_company_writer(target_company UUID)
RETURNS BOOLEAN LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
    SELECT EXISTS (
        SELECT 1 FROM public.company_members
        WHERE company_id = target_company
          AND user_id = auth.uid()
          AND is_active = true
          AND role IN ('PROPRIÉTAIRE', 'ADMIN', 'GESTIONNAIRE')
    );
$$;

CREATE OR REPLACE FUNCTION public.is_company_admin(target_company UUID)
RETURNS BOOLEAN LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
    SELECT EXISTS (
        SELECT 1 FROM public.company_members
        WHERE company_id = target_company
          AND user_id = auth.uid()
          AND is_active = true
          AND role IN ('PROPRIÉTAIRE', 'ADMIN')
    );
$$;

-- Sociétés
CREATE POLICY tenant_companies_read ON companies
    FOR SELECT USING (public.is_company_member(id));
CREATE POLICY tenant_companies_update ON companies
    FOR UPDATE USING (public.is_company_admin(id)) WITH CHECK (public.is_company_admin(id));

-- Membres
CREATE POLICY tenant_members_read ON company_members
    FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_members_admin_write ON company_members
    FOR ALL USING (public.is_company_admin(company_id)) WITH CHECK (public.is_company_admin(company_id));

-- Appareils connectés (lecture membres, gestion admin)
CREATE POLICY tenant_devices_read ON connected_devices
    FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_devices_admin_write ON connected_devices
    FOR ALL USING (public.is_company_admin(company_id)) WITH CHECK (public.is_company_admin(company_id));

-- Sessions d'appairage QR (admin uniquement — consommation via RPC atomique claim_pairing_token)
CREATE POLICY tenant_pairing_admin_all ON pairing_sessions
    FOR ALL USING (public.is_company_admin(company_id)) WITH CHECK (public.is_company_admin(company_id));

-- Modules métiers (lecture membre, écriture PROPRIÉTAIRE / ADMIN / GESTIONNAIRE)
CREATE POLICY tenant_employees_read ON employees FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_employees_write ON employees FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_employees_update ON employees FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_employees_delete ON employees FOR DELETE USING (public.is_company_admin(company_id));

CREATE POLICY tenant_vehicles_read ON vehicles FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_vehicles_write ON vehicles FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_vehicles_update ON vehicles FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_vehicles_delete ON vehicles FOR DELETE USING (public.is_company_admin(company_id));

CREATE POLICY tenant_equipment_read ON equipment FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_equipment_write ON equipment FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_equipment_update ON equipment FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_equipment_delete ON equipment FOR DELETE USING (public.is_company_admin(company_id));

CREATE POLICY tenant_contracts_read ON contracts FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_contracts_write ON contracts FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_contracts_update ON contracts FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_contracts_delete ON contracts FOR DELETE USING (public.is_company_admin(company_id));

CREATE POLICY tenant_docs_read ON doc_attachments FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_docs_write ON doc_attachments FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_docs_update ON doc_attachments FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_docs_delete ON doc_attachments FOR DELETE USING (public.is_company_admin(company_id));

CREATE POLICY tenant_tasks_read ON tasks FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_tasks_write ON tasks FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_tasks_update ON tasks FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_tasks_delete ON tasks FOR DELETE USING (public.is_company_admin(company_id));

CREATE POLICY tenant_appts_read ON appointments FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_appts_write ON appointments FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_appts_update ON appointments FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_appts_delete ON appointments FOR DELETE USING (public.is_company_admin(company_id));

CREATE POLICY tenant_stock_read ON stock_items FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_stock_write ON stock_items FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_stock_update ON stock_items FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_stock_delete ON stock_items FOR DELETE USING (public.is_company_admin(company_id));

CREATE POLICY tenant_stock_mov_read ON stock_movements FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_stock_mov_insert ON stock_movements FOR INSERT WITH CHECK (public.is_company_writer(company_id));

CREATE POLICY tenant_invoices_read ON invoices FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_invoices_write ON invoices FOR INSERT WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_invoices_update ON invoices FOR UPDATE USING (public.is_company_writer(company_id)) WITH CHECK (public.is_company_writer(company_id));
CREATE POLICY tenant_invoices_delete ON invoices FOR DELETE USING (public.is_company_admin(company_id));

-- Journal de synchronisation idempotent
CREATE POLICY tenant_sync_ops_read ON sync_operations FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_sync_ops_insert ON sync_operations FOR INSERT WITH CHECK (public.is_company_writer(company_id));

-- Journal d'audit en ajout seul (immutabilité : pas de UPDATE/DELETE client)
CREATE POLICY tenant_audit_read ON audit_logs FOR SELECT USING (public.is_company_member(company_id));
CREATE POLICY tenant_audit_insert ON audit_logs FOR INSERT WITH CHECK (public.is_company_member(company_id));
