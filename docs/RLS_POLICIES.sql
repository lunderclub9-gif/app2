-- COMPANY GUARD V2 — Politiques Row Level Security (RLS) multi-tenant
-- Isolation stricte par company_id — ne jamais exposer service_role au client

ALTER TABLE companies ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE connected_devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE employees ENABLE ROW LEVEL SECURITY;
ALTER TABLE vehicles ENABLE ROW LEVEL SECURITY;
ALTER TABLE equipment ENABLE ROW LEVEL SECURITY;
ALTER TABLE contracts ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoices ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_logs ENABLE ROW LEVEL SECURITY;

CREATE OR REPLACE FUNCTION public.is_company_member(target_company UUID)
RETURNS BOOLEAN LANGUAGE sql STABLE SECURITY DEFINER AS $$
    SELECT EXISTS (
        SELECT 1 FROM public.company_members
        WHERE company_id = target_company
          AND user_id = auth.uid()
          AND is_active = true
    );
$$;

CREATE POLICY tenant_employees_rw ON employees
    FOR ALL USING (public.is_company_member(company_id))
    WITH CHECK (public.is_company_member(company_id));

CREATE POLICY tenant_vehicles_rw ON vehicles
    FOR ALL USING (public.is_company_member(company_id))
    WITH CHECK (public.is_company_member(company_id));

CREATE POLICY tenant_equipment_rw ON equipment
    FOR ALL USING (public.is_company_member(company_id))
    WITH CHECK (public.is_company_member(company_id));

CREATE POLICY tenant_contracts_rw ON contracts
    FOR ALL USING (public.is_company_member(company_id))
    WITH CHECK (public.is_company_member(company_id));

CREATE POLICY tenant_stock_rw ON stock_items
    FOR ALL USING (public.is_company_member(company_id))
    WITH CHECK (public.is_company_member(company_id));

CREATE POLICY tenant_invoices_rw ON invoices
    FOR ALL USING (public.is_company_member(company_id))
    WITH CHECK (public.is_company_member(company_id));

CREATE POLICY tenant_devices_rw ON connected_devices
    FOR ALL USING (public.is_company_member(company_id))
    WITH CHECK (public.is_company_member(company_id));

CREATE POLICY tenant_audit_read ON audit_logs
    FOR SELECT USING (public.is_company_member(company_id));

CREATE POLICY tenant_audit_insert ON audit_logs
    FOR INSERT WITH CHECK (public.is_company_member(company_id));
