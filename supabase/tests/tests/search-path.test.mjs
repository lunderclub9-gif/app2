import test from 'node:test';
import assert from 'node:assert/strict';
import { createTestDb } from '../harness.mjs';

const PINNED_FUNCTIONS = [
  'safe_uuid',
  'current_user_id',
  'epoch_ms',
  'normalize_entity_type',
  'compute_invoice_totals',
  'touch_business_record',
];

test('les six fonctions sensibles utilisent un search_path fixe', async () => {
  const { db } = await createTestDb();
  try {
    const result = await db.query(
      `SELECT p.proname, p.proconfig
         FROM pg_proc p
         JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE n.nspname = 'public'
          AND p.proname = ANY($1::text[])`,
      [PINNED_FUNCTIONS]
    );

    const byName = new Map(result.rows.map((row) => [row.proname, row]));
    for (const name of PINNED_FUNCTIONS) {
      const row = byName.get(name);
      assert.ok(row, `fonction manquante : ${name}`);
      assert.ok(
        (row.proconfig ?? []).some((setting) => setting.replace(/\\s+/g, ' ').includes('search_path=public, pg_temp')),
        `search_path non fixé sur ${name}: ${JSON.stringify(row.proconfig)}`
      );
    }
  } finally {
    await db.close();
  }
});
