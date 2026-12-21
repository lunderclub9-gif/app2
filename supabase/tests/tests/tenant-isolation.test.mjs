import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { createTestDb, expectSqlError } from '../harness.mjs';

async function setupTwoCompanies() {
  const ctx = await createTestDb();
  const { testDb } = ctx;
  const alpha = await testDb.createOwner('owner@alpha.dz', 'Alpha SARL', 'Karim');
  const beta = await testDb.createOwner('owner@beta.dz', 'Beta SPA', 'Nadia');
  const alphaDev = await testDb.asUser(alpha.user, async (d) => (await d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [alpha.companyId, 'PC', 'WINDOWS'])).rows[0].device_id);
  const betaDev = await testDb.asUser(beta.user, async (d) => (await d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [beta.companyId, 'PC', 'WINDOWS'])).rows[0].device_id);

  // Alpha crée deux enregistrements (employé + facture) via la RPC de synchronisation.
  const pushAlpha = await testDb.asUser(alpha.user, (d) =>
    d.query('SELECT public.sync_push($1, $2, $3::jsonb) AS r', [
      alpha.companyId,
      alphaDev,
      JSON.stringify([
        { id: 'a1', idempotencyKey: 'alpha-k1', entityType: 'EMPLOYEE', entityId: 'emp-alpha', operation: 'CREATE', baseVersion: 0, payload: { fullName: 'Employé Alpha', version: 1 } },
        { id: 'a2', idempotencyKey: 'alpha-k2', entityType: 'INVOICE', entityId: 'inv-alpha', operation: 'CREATE', baseVersion: 0, payload: { invoiceNumber: 'A-001', subtotalHt: 100, vatRatePercent: 19, version: 1 } },
      ]),
    ])
  );
  assert.deepEqual(pushAlpha.rows[0].r.results.map((r) => r.status), ['APPLIED', 'APPLIED']);

  // Beta crée son propre enregistrement.
  const pushBeta = await testDb.asUser(beta.user, (d) =>
    d.query('SELECT public.sync_push($1, $2, $3::jsonb) AS r', [
      beta.companyId,
      betaDev,
      JSON.stringify([
        { id: 'b1', idempotencyKey: 'beta-k1', entityType: 'EMPLOYEE', entityId: 'emp-beta', operation: 'CREATE', baseVersion: 0, payload: { fullName: 'Employé Beta', version: 1 } },
      ]),
    ])
  );
  assert.equal(pushBeta.rows[0].r.results[0].status, 'APPLIED');
  return { ...ctx, alpha, beta };
}

test('isolation des enregistrements métier : lecture, écriture, suppression croisées refusées', async () => {
  const { db, testDb, alpha, beta } = await setupTwoCompanies();
  try {
    await testDb.asUser(alpha.user, async (d) => {
      // Alpha ne voit que ses 2 enregistrements.
      const mine = await d.query('SELECT entity_type, id FROM public.business_records ORDER BY id');
      assert.deepEqual(mine.rows.map((r) => r.id), ['emp-alpha', 'inv-alpha']);

      // Lecture ciblée de Beta : 0 ligne.
      const peek = await d.query('SELECT * FROM public.business_records WHERE id = $1', ['emp-beta']);
      assert.equal(peek.rows.length, 0);

      // Modification / suppression de Beta : 0 ligne affectée.
      await expectSqlError(
        () => d.query("UPDATE public.business_records SET payload_json = jsonb_build_object('hacked', true) WHERE company_id = $1", [beta.companyId]),
        /permission denied|row-level security/i
      );
      await expectSqlError(
        () => d.query('DELETE FROM public.business_records WHERE company_id = $1', [beta.companyId]),
        /permission denied|row-level security/i
      );

      // Insertion directe dans Beta : refusée par RLS.
      await expectSqlError(
        () => d.query(
          `INSERT INTO public.business_records (company_id, entity_type, id, payload_json) VALUES ($1, 'TASK', 'x1', '{}'::jsonb)`,
          [beta.companyId]
        ),
        /permission denied|row-level security/i
      );

      // Déplacement d'un propre enregistrement vers Beta : refusé (WITH CHECK).
      await expectSqlError(
        () => d.query("UPDATE public.business_records SET company_id = $1 WHERE id = 'emp-alpha'", [beta.companyId]),
        /permission denied|row-level security/i
      );
    });

    // Beta ne voit que le sien.
    await testDb.asUser(beta.user, async (d) => {
      const mine = await d.query('SELECT entity_type, id FROM public.business_records ORDER BY id');
      assert.deepEqual(mine.rows.map((r) => r.id), ['emp-beta']);
    });

    // service_role (Edge Functions / administration) voit tout.
    await testDb.asServiceRole(async (d) => {
      const all = await d.query('SELECT id FROM public.business_records ORDER BY id');
      assert.deepEqual(all.rows.map((r) => r.id), ['emp-alpha', 'emp-beta', 'inv-alpha']);
    });
  } finally {
    await db.close();
  }
});

test('isolation des entreprises, membres, invitations et audit', async () => {
  const { db, testDb, alpha, beta } = await setupTwoCompanies();
  try {
    // Invitation réelle dans Alpha.
    const inv = await testDb.asUser(alpha.user, (d) =>
      d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [alpha.companyId, 'new@alpha.dz', 'GESTIONNAIRE'])
    );
    assert.equal(inv.rows.length, 1);

    await testDb.asUser(alpha.user, async (d) => {
      const companies = await d.query('SELECT id, name FROM public.companies');
      assert.deepEqual(companies.rows, [{ id: alpha.companyId, name: 'Alpha SARL' }]);

      // Les paramètres société se modifient uniquement via les RPC administratives.
      await expectSqlError(
        () => d.query("UPDATE public.companies SET name = 'Hack' WHERE id = $1", [beta.companyId]),
        /permission denied|row-level security/i
      );
      await expectSqlError(
        () => d.query("INSERT INTO public.companies (name) VALUES ('Fake')"),
        /row-level security|permission denied/i
      );

      const members = await d.query('SELECT company_id FROM public.company_members');
      assert.ok(members.rows.every((r) => r.company_id === alpha.companyId));

      const invitations = await d.query('SELECT company_id FROM public.invitations');
      assert.ok(invitations.rows.every((r) => r.company_id === alpha.companyId));

      const workspaces = await d.query('SELECT company_id, role FROM public.get_my_workspaces()');
      assert.deepEqual(workspaces.rows, [{ company_id: alpha.companyId, role: 'PROPRIÉTAIRE' }]);
    });

    await testDb.asUser(beta.user, async (d) => {
      assert.equal((await d.query('SELECT * FROM public.invitations')).rows.length, 0);
      assert.equal((await d.query('SELECT * FROM public.audit_logs WHERE company_id = $1', [alpha.companyId])).rows.length, 0);
      assert.equal((await d.query('SELECT * FROM public.company_members WHERE company_id = $1', [alpha.companyId])).rows.length, 0);

      // Créer une invitation pour Alpha alors qu'on est propriétaire de Beta : refusé.
      await expectSqlError(
        () => d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [alpha.companyId, 'x@beta.dz', 'ADMIN']),
        /Permission administrateur requise/
      );
      // Inviter avec un rôle propriétaire : interdit.
      await expectSqlError(
        () => d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [beta.companyId, 'x@beta.dz', 'PROPRIÉTAIRE']),
        /Rôle invité invalide/
      );
    });

    // Aucun client ne peut écrire directement dans audit_logs ni company_members.
    await testDb.asUser(alpha.user, async (d) => {
      await expectSqlError(
        () => d.query("INSERT INTO public.audit_logs (company_id, action) VALUES ($1, 'FAKE')", [alpha.companyId]),
        /row-level security|permission denied/i
      );
      await expectSqlError(
        () => d.query("INSERT INTO public.company_members (company_id, user_id, email, role) VALUES ($1, gen_random_uuid(), 'x@x.dz', 'PROPRIÉTAIRE')", [alpha.companyId]),
        /row-level security|permission denied/i
      );
      // Même un administrateur ne peut pas s'auto-promouvoir en modifiant directement la table.
      const upd = await d.query("UPDATE public.company_members SET role = 'PROPRIÉTAIRE'");
      assert.equal(upd.affectedRows, 0);
    });
  } finally {
    await db.close();
  }
});

test('isolation des documents, états de rappel et synchronisation', async () => {
  const { db, testDb, alpha, beta } = await setupTwoCompanies();
  try {
    const sha = crypto.createHash('sha256').update('contrat alpha').digest('hex');
    const docId = crypto.randomUUID();

    await testDb.asUser(alpha.user, async (d) => {
      // Enregistrement valide dans le dossier de son entreprise.
      const ok = await d.query(
        'SELECT public.register_document($1, $2, $3, $4, $5, $6, $7, $8) AS id',
        [docId, alpha.companyId, 'Contrat', 'contrat.pdf', 'PDF', 13, sha, `${alpha.companyId}/${docId}_contrat.pdf`]
      );
      assert.equal(ok.rows[0].id, docId);

      // Chemin pointant vers le dossier de Beta : refusé.
      await expectSqlError(
        () => d.query(
          'SELECT public.register_document($1, $2, $3, $4, $5, $6, $7, $8)',
          [crypto.randomUUID(), alpha.companyId, 'X', 'x.pdf', 'PDF', 10, sha, `${beta.companyId}/x.pdf`]
        ),
        /Chemin de stockage interdit/
      );
      // Empreinte SHA-256 invalide.
      await expectSqlError(
        () => d.query(
          'SELECT public.register_document($1, $2, $3, $4, $5, $6, $7, $8)',
          [crypto.randomUUID(), alpha.companyId, 'X', 'x.pdf', 'PDF', 10, 'abc', `${alpha.companyId}/x.pdf`]
        ),
        /SHA-256 invalide/
      );
      // Fichier > 15 Mo.
      await expectSqlError(
        () => d.query(
          'SELECT public.register_document($1, $2, $3, $4, $5, $6, $7, $8)',
          [crypto.randomUUID(), alpha.companyId, 'X', 'x.pdf', 'PDF', 15728641, sha, `${alpha.companyId}/big.pdf`]
        ),
        /Taille de fichier invalide/
      );
      // Insertion directe dans documents : interdite (passe par la RPC).
      await expectSqlError(
        () => d.query(
          "INSERT INTO public.documents (id, company_id, title, file_name, size_bytes, sha256_hash, storage_path) VALUES (gen_random_uuid(), $1, 'T', 't.pdf', 5, $2, $3)",
          [alpha.companyId, sha, `${alpha.companyId}/direct.pdf`]
        ),
        /row-level security|permission denied/i
      );

      // États de rappel de son entreprise.
      await d.query("INSERT INTO public.reminder_states (company_id, id, is_read) VALUES ($1, 'contract:c1', true)", [alpha.companyId]);
    });

    await testDb.asUser(beta.user, async (d) => {
      assert.equal((await d.query('SELECT * FROM public.documents')).rows.length, 0);
      assert.equal((await d.query('SELECT * FROM public.reminder_states WHERE company_id = $1', [alpha.companyId])).rows.length, 0);
      await expectSqlError(
        () => d.query("INSERT INTO public.reminder_states (company_id, id) VALUES ($1, 'x')", [alpha.companyId]),
        /permission denied|row-level security/i
      );
      // Enregistrement document pour Alpha refusé.
      await expectSqlError(
        () => d.query(
          'SELECT public.register_document($1, $2, $3, $4, $5, $6, $7, $8)',
          [crypto.randomUUID(), alpha.companyId, 'X', 'x.pdf', 'PDF', 10, sha, `${alpha.companyId}/x.pdf`]
        ),
        /Permission écriture requise/
      );

      // Pull synchronisation d'Alpha refusé.
      await expectSqlError(
        () => d.query('SELECT public.sync_pull($1)', [alpha.companyId]),
        /Permission lecture requise/
      );
      // Push vers Alpha refusé.
      await expectSqlError(
        () => d.query('SELECT public.sync_push($1, null, $2::jsonb)', [alpha.companyId, '[]']),
        /Permission écriture requise/
      );
      // Lecture des opérations de synchronisation d'Alpha : 0 ligne.
      const ops = await d.query('SELECT * FROM public.sync_operations WHERE company_id = $1', [alpha.companyId]);
      assert.equal(ops.rows.length, 0);
    });

    // Alpha ne voit pas les opérations de Beta et ne peut pas en insérer directement.
    await testDb.asUser(alpha.user, async (d) => {
      await expectSqlError(
        () => d.query(
          "INSERT INTO public.sync_operations (company_id, idempotency_key) VALUES ($1, 'direct')",
          [alpha.companyId]
        ),
        /row-level security|permission denied/i
      );
    });
  } finally {
    await db.close();
  }
});
