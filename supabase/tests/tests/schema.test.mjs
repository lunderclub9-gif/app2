import test from 'node:test';
import assert from 'node:assert/strict';
import { createTestDb, expectSqlError } from '../harness.mjs';

const EXPECTED_TABLES = [
  'profiles', 'companies', 'company_members', 'invitations', 'connected_devices',
  'pairing_tokens', 'business_records', 'sync_operations', 'sync_conflicts',
  'documents', 'reminder_states', 'audit_logs',
];

test('les migrations s’appliquent dans l’ordre et créent toutes les tables avec RLS', async () => {
  const { db, testDb, migrations } = await createTestDb();
  try {
    assert.ok(migrations.length >= 5, 'au moins 5 fichiers de migration attendus');
    const names = migrations.map((m) => m.name);
    assert.deepEqual(names, [...names].sort(), 'les migrations doivent être triées par nom');

    const tables = await db.query(
      `SELECT c.relname, c.relrowsecurity
         FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND c.relkind = 'r'`
    );
    const present = new Set(tables.rows.map((r) => r.relname));
    for (const t of EXPECTED_TABLES) assert.ok(present.has(t), `table manquante : ${t}`);

    for (const row of tables.rows) {
      if (!EXPECTED_TABLES.includes(row.relname)) continue;
      assert.equal(row.relrowsecurity, true, `RLS non activée sur ${row.relname}`);
      const policies = await db.query(
        `SELECT count(*)::int AS n FROM pg_policies WHERE schemaname = 'public' AND tablename = $1`,
        [row.relname]
      );
      assert.ok(policies.rows[0].n > 0, `aucune politique RLS sur ${row.relname}`);
    }

    // L'historique de déploiement existe, mais reste privé aux clients.
    const history = await db.query(
      `SELECT c.relrowsecurity
         FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND c.relname = 'schema_migrations'`
    );
    assert.equal(history.rows.length, 1, 'table schema_migrations manquante');
    assert.equal(history.rows[0].relrowsecurity, true, 'RLS non activée sur schema_migrations');
    const historyGrants = await db.query(
      `SELECT has_table_privilege('anon', 'public.schema_migrations', 'SELECT') AS anon_select,
              has_table_privilege('authenticated', 'public.schema_migrations', 'SELECT') AS auth_select,
              has_table_privilege('authenticated', 'public.schema_migrations', 'INSERT') AS auth_insert,
              has_table_privilege('authenticated', 'public.schema_migrations', 'UPDATE') AS auth_update,
              has_table_privilege('authenticated', 'public.schema_migrations', 'DELETE') AS auth_delete`
    );
    assert.deepEqual(historyGrants.rows[0], {
      anon_select: false,
      auth_select: false,
      auth_insert: false,
      auth_update: false,
      auth_delete: false,
    });

    // Le bucket privé existe avec la limite de 15 Mo.
    const bucket = await db.query(`SELECT id, public, file_size_limit FROM storage.buckets WHERE id = 'company-documents'`);
    assert.equal(bucket.rows.length, 1);
    assert.equal(bucket.rows[0].public, false);
    assert.equal(Number(bucket.rows[0].file_size_limit), 15728640);
  } finally {
    await db.close();
  }
});

test('anon ne peut lire aucune table publique', async () => {
  const { db, testDb } = await createTestDb();
  try {
    await testDb.createOwner('owner@alpha.dz', 'Alpha');
    for (const table of EXPECTED_TABLES) {
      await expectSqlError(
        () => testDb.asAnon((d) => d.query(`SELECT count(*) FROM public.${table}`)),
        /permission denied|row-level security/i
      );
    }
    // anon ne peut pas exécuter les RPC métier
    await expectSqlError(
      () => testDb.asAnon((d) => d.query(`SELECT public.sync_pull(gen_random_uuid())`)),
      /permission denied/i
    );
  } finally {
    await db.close();
  }
});

test('un utilisateur authentifié sans entreprise ne voit aucune donnée métier', async () => {
  const { db, testDb } = await createTestDb();
  try {
    const owner = await testDb.createOwner('owner@alpha.dz', 'Alpha');
    const ownerDev = await testDb.asUser(owner.user, async (d) => (await d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [owner.companyId, 'PC', 'WINDOWS'])).rows[0].device_id);
    await testDb.asUser(owner.user, (d) =>
      d.query('SELECT public.sync_push($1, $2, $3::jsonb)', [
        owner.companyId,
        ownerDev,
        JSON.stringify([{ id: 'o1', idempotencyKey: 'k1', entityType: 'EMPLOYEE', entityId: 'emp-1', operation: 'CREATE', baseVersion: 0, payload: { fullName: 'Sami', version: 1 } }]),
      ])
    );
    const stranger = await testDb.createAuthUser('stranger@none.dz');
    await testDb.asUser(stranger, async (d) => {
      for (const table of ['companies', 'company_members', 'business_records', 'invitations', 'connected_devices', 'pairing_tokens', 'documents', 'audit_logs', 'reminder_states', 'sync_operations', 'sync_conflicts']) {
        const res = await d.query(`SELECT count(*)::int AS n FROM public.${table}`);
        assert.equal(res.rows[0].n, 0, `${table} ne doit rien renvoyer à un non-membre`);
      }
      const ws = await d.query('SELECT * FROM public.get_my_workspaces()');
      assert.equal(ws.rows.length, 0);
      assert.equal((await d.query('SELECT public.is_company_member($1) AS m', [owner.companyId])).rows[0].m, false);
      assert.equal((await d.query('SELECT public.can_write_company($1) AS w', [owner.companyId])).rows[0].w, false);
    });
  } finally {
    await db.close();
  }
});

test('calcul exact des factures identique au serveur Node.js et aux clients', async () => {
  const { db, testDb } = await createTestDb();
  try {
    const simple = await db.query(`SELECT * FROM public.compute_invoice_totals(1000.01, 7.5, 19)`);
    assert.equal(Number(simple.rows[0].taxable_ht), 925.01);
    assert.equal(Number(simple.rows[0].vat_amount), 175.75);
    assert.equal(Number(simple.rows[0].total_ttc), 1100.76);

    const zero = await db.query(`SELECT * FROM public.compute_invoice_totals(100, 0, 0)`);
    assert.equal(Number(zero.rows[0].total_ttc), 100);

    const rounded = await db.query(`SELECT * FROM public.compute_invoice_totals(0.05, 0, 19)`);
    assert.equal(Number(rounded.rows[0].vat_amount), 0.01);
    assert.equal(Number(rounded.rows[0].total_ttc), 0.06);

    await expectSqlError(
      () => db.query(`SELECT * FROM public.compute_invoice_totals(-1, 0, 19)`),
      /Montant HT invalide/
    );
    await expectSqlError(
      () => db.query(`SELECT * FROM public.compute_invoice_totals(100, 150, 19)`),
      /Remise invalide/
    );
  } finally {
    await db.close();
  }
});
