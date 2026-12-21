import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { createTestDb, expectSqlError } from '../harness.mjs';

async function setup() {
  const ctx = await createTestDb();
  const alpha = await ctx.testDb.createOwner('owner@alpha.dz', 'Alpha SARL', 'Karim');
  const beta = await ctx.testDb.createOwner('owner@beta.dz', 'Beta SPA', 'Nadia');
  const manager = await ctx.testDb.inviteAndJoin(alpha, alpha.companyId, 'manager@alpha.dz', 'GESTIONNAIRE');
  const viewer = await ctx.testDb.inviteAndJoin(alpha, alpha.companyId, 'viewer@alpha.dz', 'LECTEUR');
  return { ...ctx, alpha, beta, manager, viewer };
}

test('Storage : bucket privé, téléversement limité à son entreprise et aux rôles d’écriture', async () => {
  const { db, testDb, alpha, beta, manager, viewer } = await setup();
  try {
    // Un gestionnaire d'Alpha téléverse dans le dossier d'Alpha : OK.
    await testDb.asUser(manager.user, async (d) => {
      await d.query("INSERT INTO storage.objects (bucket_id, name, owner) VALUES ('company-documents', $1, $2)", [
        `${alpha.companyId}/doc-1_contrat.pdf`, manager.user.id,
      ]);
    });

    // Un lecteur d'Alpha ne peut pas téléverser.
    await expectSqlError(
      () => testDb.asUser(viewer.user, (d) =>
        d.query("INSERT INTO storage.objects (bucket_id, name) VALUES ('company-documents', $1)", [`${alpha.companyId}/doc-2_x.pdf`])
      ),
      /row-level security/i
    );

    // Alpha ne peut pas téléverser dans le dossier de Beta.
    await expectSqlError(
      () => testDb.asUser(alpha.user, (d) =>
        d.query("INSERT INTO storage.objects (bucket_id, name) VALUES ('company-documents', $1)", [`${beta.companyId}/intrusion.pdf`])
      ),
      /row-level security/i
    );

    // Nom sans UUID d'entreprise en premier segment : refusé.
    await expectSqlError(
      () => testDb.asUser(alpha.user, (d) =>
        d.query("INSERT INTO storage.objects (bucket_id, name) VALUES ('company-documents', 'racine/fichier.pdf')")
      ),
      /row-level security/i
    );

    // Bucket différent : refusé.
    await testDb.asSuperuser("INSERT INTO storage.buckets (id, name) VALUES ('autre-bucket', 'autre-bucket')");
    await expectSqlError(
      () => testDb.asUser(alpha.user, (d) =>
        d.query("INSERT INTO storage.objects (bucket_id, name) VALUES ('autre-bucket', $1)", [`${alpha.companyId}/x.pdf`])
      ),
      /row-level security/i
    );

    // Beta ne voit pas l'objet d'Alpha.
    await testDb.asUser(beta.user, async (d) => {
      const res = await d.query("SELECT * FROM storage.objects WHERE bucket_id = 'company-documents'");
      assert.equal(res.rows.length, 0);
    });

    // Alpha (membre) voit l'objet.
    await testDb.asUser(viewer.user, async (d) => {
      const res = await d.query("SELECT * FROM storage.objects WHERE bucket_id = 'company-documents'");
      assert.equal(res.rows.length, 1);
    });

    // Beta ne peut pas modifier un objet d'Alpha (0 ligne).
    await testDb.asUser(beta.user, async (d) => {
      const upd = await d.query("UPDATE storage.objects SET name = 'hack.pdf' WHERE name LIKE $1", [`${alpha.companyId}/%`]);
      assert.equal(upd.affectedRows, 0);
    });

    // Un gestionnaire ne peut pas supprimer (réservé PROPRIÉTAIRE / ADMIN).
    await testDb.asUser(manager.user, async (d) => {
      const del = await d.query("DELETE FROM storage.objects WHERE name LIKE $1", [`${alpha.companyId}/%`]);
      assert.equal(del.affectedRows, 0);
    });

    // Le propriétaire d'Alpha peut supprimer son objet.
    await testDb.asUser(alpha.user, async (d) => {
      const del = await d.query("DELETE FROM storage.objects WHERE name LIKE $1", [`${alpha.companyId}/%`]);
      assert.equal(del.affectedRows, 1);
    });

    // anon ne voit aucun objet et ne peut rien téléverser.
    await testDb.asAnon(async (d) => {
      const res = await d.query("SELECT * FROM storage.objects");
      assert.equal(res.rows.length, 0);
    });
    await expectSqlError(
      () => testDb.asAnon((d) =>
        d.query("INSERT INTO storage.objects (bucket_id, name) VALUES ('company-documents', $1)", [`${alpha.companyId}/anon.pdf`])
      ),
      /row-level security|permission denied/i
    );
  } finally {
    await db.close();
  }
});

test('documents : métadonnées liées au chemin Storage de la même entreprise', async () => {
  const { db, testDb, alpha, beta, manager, viewer } = await setup();
  try {
    const payload = Buffer.from('%PDF-1.7\nContrat Alpha\n%%EOF', 'utf8');
    const sha = crypto.createHash('sha256').update(payload).digest('hex');
    const docId = crypto.randomUUID();
    const path = `${alpha.companyId}/${docId}_contrat.pdf`;

    // Téléversement Storage + enregistrement métadonnées par le gestionnaire.
    await testDb.asUser(manager.user, async (d) => {
      await d.query("INSERT INTO storage.objects (bucket_id, name, owner) VALUES ('company-documents', $1, $2)", [path, manager.user.id]);
      const reg = await d.query(
        'SELECT public.register_document($1, $2, $3, $4, $5, $6, $7, $8) AS id',
        [docId, alpha.companyId, 'Contrat signé', 'contrat.pdf', 'PDF', payload.length, sha, path]
      );
      assert.equal(reg.rows[0].id, docId);
    });

    // Alpha lit ses métadonnées ; Beta ne voit rien.
    await testDb.asUser(alpha.user, async (d) => {
      const rows = await d.query('SELECT id, sha256_hash, size_bytes FROM public.documents');
      assert.equal(rows.rows.length, 1);
      assert.equal(rows.rows[0].sha256_hash, sha);
    });
    await testDb.asUser(beta.user, async (d) => {
      const rows = await d.query('SELECT * FROM public.documents');
      assert.equal(rows.rows.length, 0);
    });

    // Un lecteur ne peut pas enregistrer de document.
    await expectSqlError(
      () => testDb.asUser(viewer.user, (d) =>
        d.query(
          'SELECT public.register_document($1, $2, $3, $4, $5, $6, $7, $8)',
          [crypto.randomUUID(), alpha.companyId, 'X', 'x.pdf', 'PDF', 10, sha, `${alpha.companyId}/x.pdf`]
        )
      ),
      /Permission écriture requise/
    );

    // Même propriétaire : chemin d'une autre entreprise refusé.
    await expectSqlError(
      () => testDb.asUser(alpha.user, (d) =>
        d.query(
          'SELECT public.register_document($1, $2, $3, $4, $5, $6, $7, $8)',
          [crypto.randomUUID(), alpha.companyId, 'X', 'x.pdf', 'PDF', 10, sha, `${beta.companyId}/x.pdf`]
        )
      ),
      /Chemin de stockage interdit/
    );

    // Contrainte de table : le chemin doit commencer par l'UUID de l'entreprise.
    await expectSqlError(
      () => db.query(
        "INSERT INTO public.documents (id, company_id, title, file_name, size_bytes, sha256_hash, storage_path) VALUES (gen_random_uuid(), $1, 'T', 't.pdf', 10, $2, $3)",
        [beta.companyId, sha, `${alpha.companyId}/wrong-company.pdf`]
      ),
      /documents_company_path_chk|check constraint/i
    );
  } finally {
    await db.close();
  }
});
