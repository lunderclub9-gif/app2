import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { createTestDb, expectSqlError } from '../harness.mjs';

async function setup() {
  const ctx = await createTestDb();
  const owner = await ctx.testDb.createOwner('owner@alpha.dz', 'Alpha SARL', 'Karim');
  return { ...ctx, owner };
}

function op(overrides = {}) {
  const operation = overrides.operation ?? 'CREATE';
  const payload = { fullName: 'Employé', version: 1, ...(overrides.payload ?? {}) };
  const inferredBaseVersion = operation === 'CREATE'
    ? 0
    : Math.max(0, Number(overrides.payload?.version ?? 1) - 1);
  return {
    id: overrides.id ?? crypto.randomUUID(),
    idempotencyKey: overrides.idempotencyKey ?? crypto.randomUUID(),
    entityType: 'EMPLOYEE',
    entityId: overrides.entityId ?? crypto.randomUUID(),
    operation,
    baseVersion: overrides.baseVersion ?? inferredBaseVersion,
    payload,
    ...overrides,
  };
}

async function push(testDb, user, companyId, operations, deviceId = null) {
  if (!deviceId) {
    const reg = await testDb.asUser(user, (d) =>
      d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [companyId, 'TestPC', 'WINDOWS'])
    );
    deviceId = reg.rows[0].device_id;
  }
  const res = await testDb.asUser(user, (d) =>
    d.query('SELECT public.sync_push($1, $2, $3::jsonb) AS r', [companyId, deviceId, JSON.stringify(operations)])
  );
  return res.rows[0].r;
}

async function pull(testDb, user, companyId, opts = {}) {
  let deviceId = opts.deviceId;
  if (!deviceId) {
    const reg = await testDb.asUser(user, (d) =>
      d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [companyId, 'TestPC', 'WINDOWS'])
    );
    deviceId = reg.rows[0].device_id;
  }
  const res = await testDb.asUser(user, (d) =>
    d.query('SELECT public.sync_pull($1, $2, $3, $4, $5, $6) AS r', [
      companyId,
      opts.since ?? 0,
      opts.sinceType ?? '',
      opts.sinceId ?? '',
      opts.limit ?? 500,
      deviceId,
    ])
  );
  return res.rows[0].r;
}

test('push : application, idempotence, conflit de version, recalcul facture et validation', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const key = crypto.randomUUID();
    const empId = crypto.randomUUID();
    const first = await push(testDb, owner.user, owner.companyId, [
      op({ idempotencyKey: key, entityId: empId, payload: { fullName: 'Sami', version: 1 } }),
    ]);
    assert.equal(first.results[0].status, 'APPLIED');
    assert.equal(first.results[0].version, 1);
    assert.equal(first.results[0].idempotencyKey, key);

    // Rejeu de la même clé : DUPLICATE, pas de nouvelle version.
    const dup = await push(testDb, owner.user, owner.companyId, [
      op({ idempotencyKey: key, entityId: empId, payload: { fullName: 'Sami', version: 1 } }),
    ]);
    assert.equal(dup.results[0].status, 'DUPLICATE');
    const rec = await db.query('SELECT version, payload_json FROM public.business_records WHERE entity_type = $1 AND id = $2', ['EMPLOYEE', empId]);
    assert.equal(rec.rows[0].version, 1);
    assert.equal(rec.rows[0].payload_json.fullName, 'Sami');

    // Version obsolète avec nouvelle clé : CONFLICT + trace dans sync_conflicts.
    const staleKey = crypto.randomUUID();
    const conflict = await push(testDb, owner.user, owner.companyId, [
      op({ idempotencyKey: staleKey, entityId: empId, operation: 'UPDATE', payload: { fullName: 'Ancien', version: 1 } }),
    ]);
    assert.equal(conflict.results[0].status, 'CONFLICT');
    assert.equal(conflict.results[0].serverVersion, 1);
    const conflicts = await db.query('SELECT count(*)::int AS n FROM public.sync_conflicts WHERE company_id = $1', [owner.companyId]);
    assert.equal(conflicts.rows[0].n, 1);

    // Version supérieure : APPLIED, version incrémentée.
    const upd = await push(testDb, owner.user, owner.companyId, [
      op({ entityId: empId, operation: 'UPDATE', payload: { fullName: 'Sami 2', version: 2 } }),
    ]);
    assert.equal(upd.results[0].status, 'APPLIED');
    assert.equal(upd.results[0].version, 2);

    // Facture : le serveur ignore les totaux falsifiés et recalcule exactement.
    const invId = crypto.randomUUID();
    const invoice = await push(testDb, owner.user, owner.companyId, [
      op({
        entityType: 'INVOICE',
        entityId: invId,
        payload: { invoiceNumber: 'FA-1', subtotalHt: 1000.01, discountPercent: 7.5, vatRatePercent: 19, vatAmount: 0, totalTtc: 1, version: 1 },
      }),
    ]);
    assert.equal(invoice.results[0].status, 'APPLIED');
    const inv = await db.query('SELECT payload_json FROM public.business_records WHERE entity_type = $1 AND id = $2', ['INVOICE', invId]);
    assert.equal(inv.rows[0].payload_json.subtotalHt, 925.01);
    assert.equal(inv.rows[0].payload_json.vatAmount, 175.75);
    assert.equal(inv.rows[0].payload_json.totalTtc, 1100.76);

    // Facture avec montant négatif : REJECTED.
    const badInv = await push(testDb, owner.user, owner.companyId, [
      op({ entityType: 'INVOICE', payload: { subtotalHt: -5, version: 1 } }),
    ]);
    assert.equal(badInv.results[0].status, 'REJECTED');

    // Opérations invalides varies : REJECTED sans bloquer les autres.
    const mixed = await push(testDb, owner.user, owner.companyId, [
      { id: 'x1', idempotencyKey: crypto.randomUUID(), entityType: 'UNKNOWN', entityId: 'abc', operation: 'CREATE', payload: {} },
      { id: 'x2', idempotencyKey: '', entityType: 'TASK', entityId: 'abc', operation: 'CREATE', payload: {} },
      { id: 'x3', idempotencyKey: crypto.randomUUID(), entityType: 'TASK', entityId: '', operation: 'CREATE', payload: {} },
      { id: 'x4', idempotencyKey: crypto.randomUUID(), entityType: 'TASK', entityId: 'ok-1', operation: 'DROP', payload: {} },
      op({ id: 'x5', entityType: 'TASK', entityId: 'task-ok', payload: { title: 'OK', version: 1 } }),
    ]);
    assert.deepEqual(mixed.results.map((r) => r.status), ['REJECTED', 'REJECTED', 'REJECTED', 'REJECTED', 'APPLIED']);

    // RESTORE d'un enregistrement inexistant : REJECTED.
    const restoreMissing = await push(testDb, owner.user, owner.companyId, [
      { id: 'r1', idempotencyKey: crypto.randomUUID(), entityType: 'TASK', entityId: 'missing-id', operation: 'RESTORE', baseVersion: 0, payload: {} },
    ]);
    assert.equal(restoreMissing.results[0].status, 'REJECTED');

    // Limite de 500 opérations par envoi.
    const tooMany = Array.from({ length: 501 }, () => op({ entityType: 'TASK' }));
    await expectSqlError(
      () => push(testDb, owner.user, owner.companyId, tooMany),
      /Trop d'opérations/
    );
  } finally {
    await db.close();
  }
});

test('libellés français de la corbeille, suppression logique, restauration et suppression définitive', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const empId = crypto.randomUUID();
    await push(testDb, owner.user, owner.companyId, [op({ entityId: empId, entityType: 'EMPLOYEE' })]);

    // Le client Windows envoie "EMPLOYÉ" depuis la corbeille : normalisé en EMPLOYEE.
    const del = await push(testDb, owner.user, owner.companyId, [
      { id: 'd1', idempotencyKey: crypto.randomUUID(), entityType: 'EMPLOYÉ', entityId: empId, operation: 'SOFT_DELETE', baseVersion: 1, payload: { label: 'Employé' } },
    ]);
    assert.equal(del.results[0].status, 'APPLIED');
    assert.equal(del.results[0].entityType, 'EMPLOYEE');
    let row = await db.query('SELECT is_deleted, version FROM public.business_records WHERE entity_type = $1 AND id = $2', ['EMPLOYEE', empId]);
    assert.equal(row.rows[0].is_deleted, true);
    assert.equal(row.rows[0].version, 2);
    // Le payload d'origine est conservé (aucune perte de données).
    row = await db.query('SELECT payload_json FROM public.business_records WHERE entity_type = $1 AND id = $2', ['EMPLOYEE', empId]);
    assert.equal(row.rows[0].payload_json.fullName, 'Employé');

    // Restauration.
    const restore = await push(testDb, owner.user, owner.companyId, [
      { id: 'r1', idempotencyKey: crypto.randomUUID(), entityType: 'EMPLOYÉ', entityId: empId, operation: 'RESTORE', baseVersion: 2, payload: {} },
    ]);
    assert.equal(restore.results[0].status, 'APPLIED');
    row = await db.query('SELECT is_deleted, version FROM public.business_records WHERE entity_type = $1 AND id = $2', ['EMPLOYEE', empId]);
    assert.equal(row.rows[0].is_deleted, false);
    assert.equal(row.rows[0].version, 3);

    // Suppression définitive : transformée en tombstone pour être propagée aux autres appareils.
    const hard = await push(testDb, owner.user, owner.companyId, [
      { id: 'h1', idempotencyKey: crypto.randomUUID(), entityType: 'EMPLOYÉ', entityId: empId, operation: 'HARD_DELETE', baseVersion: 3, payload: {} },
    ]);
    assert.equal(hard.results[0].status, 'APPLIED');
    row = await db.query('SELECT is_deleted, deleted_at FROM public.business_records WHERE entity_type = $1 AND id = $2', ['EMPLOYEE', empId]);
    assert.equal(row.rows[0].is_deleted, true);
    assert.ok(row.rows[0].deleted_at > 0);
  } finally {
    await db.close();
  }
});

test('pull : incrémental, pagination sans perte avec horodatages égaux, isolation entre entreprises', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const beta = await testDb.createOwner('owner@beta.dz', 'Beta SPA', 'Nadia');

    const ops = Array.from({ length: 25 }, (_, i) =>
      op({ id: `o-${i}`, entityType: 'TASK', entityId: `task-${String(i).padStart(2, '0')}`, payload: { title: `Tâche ${i}`, version: 1 } })
    );
    const pushed = await push(testDb, owner.user, owner.companyId, ops);
    assert.ok(pushed.results.every((r) => r.status === 'APPLIED'));

    // Pagination par 7 avec curseur composite.
    const seen = [];
    let cursor = { since: 0, sinceType: '', sinceId: '' };
    let pages = 0;
    for (;;) {
      const page = await pull(testDb, owner.user, owner.companyId, { ...cursor, limit: 7 });
      pages += 1;
      for (const ch of page.changes) seen.push(ch.id);
      if (page.nextCursor) {
        cursor = { since: page.nextCursor.updatedAt, sinceType: page.nextCursor.entityType, sinceId: page.nextCursor.id };
      }
      if (!page.hasMore) break;
      assert.ok(page.nextCursor, 'nextCursor requis quand hasMore = true');
      assert.ok(pages < 20, 'boucle de pagination infinie');
    }
    assert.equal(seen.length, 25);
    assert.equal(new Set(seen).size, 25, 'aucun doublon entre les pages');

    // Curseur à la fin : plus rien.
    const lastCursor = cursor;
    const empty = await pull(testDb, owner.user, owner.companyId, {
      since: lastCursor.since, sinceType: lastCursor.sinceType, sinceId: lastCursor.sinceId,
    });
    assert.equal(empty.changes.length, 0);

    // Nouvelle modification après le curseur : seul le changement récent remonte.
    await push(testDb, owner.user, owner.companyId, [
      op({ entityType: 'TASK', entityId: 'task-00', operation: 'UPDATE', payload: { title: 'Tâche 0 modifiée', version: 2 } }),
    ]);
    const delta = await pull(testDb, owner.user, owner.companyId, {
      since: lastCursor.since, sinceType: lastCursor.sinceType, sinceId: lastCursor.id ?? lastCursor.sinceId,
    });
    assert.equal(delta.changes.length, 1);
    assert.equal(delta.changes[0].id, 'task-00');
    assert.equal(delta.changes[0].payload.title, 'Tâche 0 modifiée');

    // Curseur simple "since" (compatibilité anciens clients) : renvoie tous les changements récents.
    const simple = await pull(testDb, owner.user, owner.companyId, { since: lastCursor.since - 1 });
    assert.ok(simple.changes.length >= 1);

    // Beta ne voit rien d'Alpha.
    const betaPull = await pull(testDb, beta.user, beta.companyId);
    assert.equal(betaPull.changes.length, 0);
  } finally {
    await db.close();
  }
});

test('deux appareils : conflit de versions et propagation du tombstone', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const register = async (name) => {
      const res = await testDb.asUser(owner.user, (d) =>
        d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [owner.companyId, name, 'WINDOWS'])
      );
      return res.rows[0].device_id;
    };
    const deviceA = await register('PC-A');
    const deviceB = await register('PC-B');
    const entityId = crypto.randomUUID();

    const created = await push(testDb, owner.user, owner.companyId, [
      op({ entityId, payload: { title: 'Initial', version: 1 } }),
    ], deviceA);
    assert.equal(created.results[0].status, 'APPLIED');

    const initialPull = await pull(testDb, owner.user, owner.companyId, { deviceId: deviceB });
    assert.ok(initialPull.changes.some((c) => c.id === entityId && c.payload.title === 'Initial'));

    const updateA = await push(testDb, owner.user, owner.companyId, [
      op({ entityId, operation: 'UPDATE', payload: { title: 'Modifié sur A', version: 2 } }),
    ], deviceA);
    assert.equal(updateA.results[0].status, 'APPLIED');

    // B envoie encore sa version 1 : le serveur doit refuser l'écrasement.
    const staleB = await push(testDb, owner.user, owner.companyId, [
      op({ entityId, operation: 'UPDATE', payload: { title: 'Ancien sur B', version: 1 } }),
    ], deviceB);
    assert.equal(staleB.results[0].status, 'CONFLICT');
    const saved = await db.query(
      'SELECT payload_json, version FROM public.business_records WHERE company_id = $1 AND entity_type = $2 AND id = $3',
      [owner.companyId, 'EMPLOYEE', entityId]
    );
    assert.equal(saved.rows[0].payload_json.title, 'Modifié sur A');
    assert.equal(saved.rows[0].version, 2);

    const deleted = await push(testDb, owner.user, owner.companyId, [
      op({ entityId, operation: 'HARD_DELETE', baseVersion: 2, payload: { version: 2 } }),
    ], deviceA);
    assert.equal(deleted.results[0].status, 'APPLIED');

    const tombstones = await pull(testDb, owner.user, owner.companyId, { deviceId: deviceB });
    const tombstone = tombstones.changes.find((c) => c.id === entityId);
    assert.ok(tombstone, 'le tombstone doit être transmis au second appareil');
    assert.equal(tombstone.isDeleted, true);
    assert.ok(tombstone.deletedAt > 0);
    assert.equal(tombstone.version, 3);
  } finally {
    await db.close();
  }
});

test('appareils : enregistrement, approbation, révocation et blocage de synchronisation', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const reg = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [owner.companyId, 'PC-Atelier', 'WINDOWS'])
    );
    assert.equal(reg.rows[0].approval_status, 'APPROUVÉ');
    const deviceId = reg.rows[0].device_id;

    // Mise à jour du même appareil (même id) : pas de doublon.
    const reg2 = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.register_device($1, $2, $3, $4)', [owner.companyId, deviceId, 'PC-Atelier', 'WINDOWS'])
    );
    assert.equal(reg2.rows[0].device_id, deviceId);
    const count = await db.query('SELECT count(*)::int AS n FROM public.connected_devices WHERE company_id = $1', [owner.companyId]);
    assert.equal(count.rows[0].n, 1);

    // Push avec appareil approuvé : OK.
    const ok = await push(testDb, owner.user, owner.companyId, [op({ entityType: 'TASK', entityId: 'devtask-1' })], deviceId);
    assert.equal(ok.results[0].status, 'APPLIED');

    // Un autre utilisateur ne peut pas utiliser l'appareil d'Alpha.
    const intruder = await testDb.createOwner('owner@beta.dz', 'Beta SPA', 'Nadia');
    await expectSqlError(
      () => push(testDb, intruder.user, owner.companyId, [], deviceId),
      /Permission écriture requise/
    );

    // Révocation par le propriétaire.
    await testDb.asUser(owner.user, (d) => d.query('SELECT public.set_device_approval($1, false)', [deviceId]));
    await expectSqlError(
      () => push(testDb, owner.user, owner.companyId, [op({ entityType: 'TASK', entityId: 'devtask-2' })], deviceId),
      /révoqué/
    );
    // Réenregistrer un appareil révoqué échoue.
    await expectSqlError(
      () => testDb.asUser(owner.user, (d) => d.query('SELECT * FROM public.register_device($1, $2, $3, $4)', [owner.companyId, deviceId, 'PC', 'WINDOWS'])),
      /révoqué/
    );

    // Mode approbation manuelle : un appareil révoqué ne peut pas se réinscrire seul.
    // Un nouvel appareil doit réclamer un jeton créé explicitement par le propriétaire.
    await testDb.asUser(owner.user, (d) => d.query('SELECT public.update_company_settings($1, NULL, NULL, NULL, NULL, true)', [owner.companyId]));
    const token = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.create_pairing_token($1, $2)', [owner.companyId, 'GESTIONNAIRE'])
    );
    const pendingUser = await testDb.createAuthUser('pending-device@alpha.dz');
    const pending = await testDb.asUser(pendingUser, (d) =>
      d.query("SELECT * FROM public.claim_pairing_token($1, 'Téléphone', 'ANDROID')", [token.rows[0].token])
    );
    assert.equal(pending.rows[0].approval_status, 'EN_ATTENTE');
    const pendingId = pending.rows[0].device_id;
    await expectSqlError(
      () => push(testDb, pendingUser, owner.companyId, [], pendingId),
      /non approuvé/
    );
    await testDb.asUser(owner.user, (d) => d.query('SELECT public.set_device_approval($1, true)', [pendingId]));
    const approved = await push(testDb, pendingUser, owner.companyId, [op({ entityType: 'TASK', entityId: 'devtask-3' })], pendingId);
    assert.equal(approved.results[0].status, 'APPLIED');
  } finally {
    await db.close();
  }
});
