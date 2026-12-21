-- COMPANY GUARD — Phase 1 : bucket Storage privé et politiques par entreprise
-- Convention de chemin obligatoire : <company_id>/<document_id>_<nom_fichier>
-- Toute lecture/écriture est limitée aux membres actifs de l'entreprise et aux rôles autorisés.
-- Aucun accès public (bucket privé) : le téléchargement passe par le client authentifié.

BEGIN;

INSERT INTO storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
VALUES (
  'company-documents',
  'company-documents',
  false,
  15728640,
  ARRAY[
    'application/pdf',
    'image/png',
    'image/jpeg',
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    'text/plain',
    'text/csv',
    'application/octet-stream'
  ]
)
ON CONFLICT (id) DO UPDATE SET
  public = false,
  file_size_limit = EXCLUDED.file_size_limit,
  allowed_mime_types = EXCLUDED.allowed_mime_types;

-- Le nom d'objet contient l'UUID de l'entreprise en premier segment.
DROP POLICY IF EXISTS cg_documents_select_member ON storage.objects;
CREATE POLICY cg_documents_select_member ON storage.objects
  FOR SELECT TO authenticated
  USING (
    bucket_id = 'company-documents'
    AND public.is_company_member(public.safe_uuid((storage.foldername(name))[1]))
  );

DROP POLICY IF EXISTS cg_documents_insert_writer ON storage.objects;
CREATE POLICY cg_documents_insert_writer ON storage.objects
  FOR INSERT TO authenticated
  WITH CHECK (
    bucket_id = 'company-documents'
    AND public.can_write_company(public.safe_uuid((storage.foldername(name))[1]))
  );

DROP POLICY IF EXISTS cg_documents_update_writer ON storage.objects;
CREATE POLICY cg_documents_update_writer ON storage.objects
  FOR UPDATE TO authenticated
  USING (
    bucket_id = 'company-documents'
    AND public.can_write_company(public.safe_uuid((storage.foldername(name))[1]))
  )
  WITH CHECK (
    bucket_id = 'company-documents'
    AND public.can_write_company(public.safe_uuid((storage.foldername(name))[1]))
  );

DROP POLICY IF EXISTS cg_documents_delete_manager ON storage.objects;
CREATE POLICY cg_documents_delete_manager ON storage.objects
  FOR DELETE TO authenticated
  USING (
    bucket_id = 'company-documents'
    AND public.can_manage_company(public.safe_uuid((storage.foldername(name))[1]))
  );

COMMIT;
