// Test de régression : toutes les migrations doivent être ré-appliquables sans erreur (idempotence).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createTestDb, listMigrationFiles } from '../harness.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

test('migrations : application initiale puis ré-application complète sans erreur', async () => {
  const { db } = await createTestDb({ applyMigrations: false });
  try {
    const migrations = listMigrationFiles();
    assert.ok(migrations.length >= 5, `au moins 5 migrations attendues, reçu ${migrations.length}`);

    // Première passe : application complète.
    for (const migration of migrations) {
      await db.exec(migration.sql);
    }

    // Deuxième passe : ré-application complète (idempotence).
    for (const migration of migrations) {
      await db.exec(migration.sql);
    }

    // Vérification : les tables et fonctions clés existent.
    const tables = await db.query(`
      SELECT table_name FROM information_schema.tables
      WHERE table_schema = 'public'
        AND table_name IN ('companies','company_members','business_records','sync_operations','connected_devices','documents')
    `);
    assert.equal(tables.rows.length, 6, 'toutes les tables clés doivent exister');

    const rpcs = await db.query(`
      SELECT proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
      WHERE n.nspname = 'public' AND proname IN ('sync_push','sync_pull','register_device','create_company','get_my_workspaces')
    `);
    assert.equal(rpcs.rows.length, 5, 'toutes les RPC clés doivent exister');

    const pullSignatures = await db.query(`
      SELECT
        to_regprocedure('public.sync_pull(uuid,bigint,text,text,integer)') IS NULL AS old_overload_removed,
        to_regprocedure('public.sync_pull(uuid,bigint,text,text,integer,uuid)') IS NOT NULL AS device_bound_overload_present
    `);
    assert.equal(pullSignatures.rows[0].old_overload_removed, true);
    assert.equal(pullSignatures.rows[0].device_bound_overload_present, true);
  } finally {
    await db.close();
  }
});

test('migrations : le nombre de fichiers correspond au catalogue attendu (10)', () => {
  const migrations = listMigrationFiles();
  assert.equal(migrations.length, 10, `attendu 10 migrations, reçu ${migrations.length}`);
  const names = migrations.map((m) => m.name);
  assert.ok(names.some((n) => n.includes('core_schema')), 'core_schema présent');
  assert.ok(names.some((n) => n.includes('rbac')), 'rbac présent');
  assert.ok(names.some((n) => n.includes('rls')), 'rls présent');
  assert.ok(names.some((n) => n.includes('storage')), 'storage présent');
  assert.ok(names.some((n) => n.includes('rpc_functions')), 'rpc_functions présent');
  assert.ok(names.some((n) => n.includes('security_hardening')), 'security_hardening présent');
  assert.ok(names.some((n) => n.includes('device_enforcement')), 'device_enforcement présent');
  assert.ok(names.some((n) => n.includes('pairing_device_approval')), 'pairing_device_approval présent');
  assert.ok(names.some((n) => n.includes('pin_search_path')), 'pin_search_path présent');
  assert.ok(names.some((n) => n.includes('sync_security_and_conflict_safety')), 'sync_security_and_conflict_safety présent');
});