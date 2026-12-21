-- COMPANY GUARD V2 — Politiques Supabase Storage (bucket privé company-documents)
-- Format du chemin : <company_id>/<document_uuid>_<nom_fichier_assaini>

INSERT INTO storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
VALUES (
    'company-documents',
    'company-documents',
    false,
    15728640, -- 15 Mo (identique à SecurityManager.MAX_ATTACHMENT_BYTES)
    ARRAY['application/pdf','image/png','image/jpeg','text/plain','text/csv',
          'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
          'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet']
)
ON CONFLICT (id) DO NOTHING;

CREATE POLICY cg_storage_select ON storage.objects
    FOR SELECT USING (
        bucket_id = 'company-documents'
        AND public.is_company_member((string_to_array(name, '/'))[1]::uuid)
    );

CREATE POLICY cg_storage_insert ON storage.objects
    FOR INSERT WITH CHECK (
        bucket_id = 'company-documents'
        AND public.is_company_member((string_to_array(name, '/'))[1]::uuid)
    );

CREATE POLICY cg_storage_delete ON storage.objects
    FOR DELETE USING (
        bucket_id = 'company-documents'
        AND public.is_company_member((string_to_array(name, '/'))[1]::uuid)
    );
-- COMPANY GUARD V2 — Configuration Supabase Realtime
-- Les notifications instantanées accélèrent la synchro ; l'outbox SQLite reste la source durable.

ALTER PUBLICATION supabase_realtime ADD TABLE
    employees,
    vehicles,
    equipment,
    contracts,
    doc_attachments,
    tasks,
    appointments,
    stock_items,
    invoices,
    connected_devices;
