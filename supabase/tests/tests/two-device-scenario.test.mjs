// Scénario réel de synchronisation multi-appareils (côté serveur, PostgreSQL 16 réel) :
// création sur "Windows", réception sur "Android", modification Android -> Windows,
// mode hors ligne des deux côtés puis reconvergence, idempotence, tombstones, révocation, conflits,
// et pagination complète du curseur composite sans perte.
import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { createTestDb, expectSqlError } from '../harness.mjs';

async function rpcAs(testDb, user, sql, params) {
  const res = await testDb.asUser(user, (d) => d.query(sql, params));
  return res.rows[0];
}

class SimulatedClient {
  constructor(testDb, user, companyId, deviceId) {
    this.testDb = testDb;
    this.user = user;
    this.companyId = companyId;
    this.deviceId = deviceId;
    this.records = new Map(); // `${type}:${id}` -> { type, id, version, payload, isDeleted, deletedAt, updatedAt }
    this.cursor = { at: 0, type: '', id: '' };
  }

  async push(outbox) {
    const ops = outbox.map((o) => ({
      id: o.id ?? crypto.randomUUID(),
      idempotencyKey: o.idempotencyKey ?? crypto.randomUUID(),
      entityType: o.entityType,
      entityId: o.entityId,
      operation: o.operation ?? 'UPDATE',
      baseVersion: o.baseVersion,
      payload: o.payload,
    }));
    const { r } = await rpcAs(
      this.testDb, this.user,
      'SELECT public.sync_push($1, $2, $3::jsonb) AS r',
      [this.companyId, this.deviceId, JSON.stringify(ops)]
    );
    return r.results;
  }

  async pullAll(pageLimit = 200) {
    let received = 0;
    for (let page = 0; page < 100; page++) {
      const { r } = await rpcAs(
        this.testDb, this.user,
        'SELECT public.sync_pull($1, $2, $3, $4, $5, $6) AS r',
        [this.companyId, this.cursor.at, this.cursor.type, this.cursor.id, pageLimit, this.deviceId]
      );
      for (const c of r.changes) {
        const key = `${c.entityType}:${c.id}`;
        // Ne jamais écraser une modification locale non résolue (même règle que les clients).
        const pending = [...this.outbox.values()].some((o) => o.entityId === c.id);
        if (pending) continue;
        this.records.set(key, {
          type: c.entityType, id: c.id, version: c.version, payload: c.payload,
          isDeleted: c.isDeleted, deletedAt: c.deletedAt, updatedAt: c.updatedAt,
        });
        received++;
      }
      if (r.nextCursor) this.cursor = { at: r.nextCursor.updatedAt, type: r.nextCursor.entityType, id: r.nextCursor.id };
      if (!r.hasMore) break;
    }
    return received;
  }

  // File d'attente locale (outbox) simulée
  outbox = new Map();
  conflicts = [];
  queue(entityType, entityId, operation, payload, idempotencyKey = crypto.randomUUID()) {
    const key = `${entityType}:${entityId}`;
    const existing = this.records.get(key);
    const pending = [...this.outbox.values()].find((item) => item.entityType === entityType && item.entityId === entityId);
    const baseVersion = pending ? pending.baseVersion : (existing?.version ?? 0);
    const version = existing ? existing.version + 1 : 1;
    const op = {
      id: crypto.randomUUID(), idempotencyKey, entityType, entityId, operation,
      baseVersion,
      payload: { ...payload, id: entityId, companyId: this.companyId, version },
    };
    this.outbox.set(op.id, op);
    // Application locale immédiate (optimiste), comme SQLite hors ligne
    this.records.set(key, {
      type: entityType, id: entityId, version, payload: op.payload,
      isDeleted: false, deletedAt: null, updatedAt: Date.now(),
    });
    return op;
  }

  async sync() {
    let pushed = 0, conflicts = 0, failed = 0;
    const pending = [...this.outbox.values()];
    if (pending.length > 0) {
      const results = await this.push(pending);
      for (const r of results) {
        const op = this.outbox.get(r.id);
        if (!op) continue;
        if (r.status === 'APPLIED' || r.status === 'DUPLICATE') {
          pushed++;
          this.outbox.delete(r.id);
          const key = `${op.entityType}:${op.entityId}`;
          const rec = this.records.get(key);
          if (rec && r.version) rec.version = r.version;
        } else if (r.status === 'CONFLICT') {
          conflicts++;
          this.conflicts.push({ operation: op, serverVersion: r.serverVersion });
          this.outbox.delete(r.id);
        } else {
          failed++;
        }
      }
    }
    const pulled = await this.pullAll();
    return { pushed, pulled, conflicts, failed };
  }
}

async function setupDevice(testDb, user, companyId, platform, name) {
  const deviceId = crypto.randomUUID();
  const { device_id, approval_status } = await rpcAs(
    testDb, user,
    'SELECT * FROM public.register_device($1, $2, $3, $4)',
    [companyId, deviceId, name, platform]
  );
  assert.equal(approval_status, 'APPROUVÉ');
  const client = new SimulatedClient(testDb, user, companyId, device_id);
  client.outbox = new Map();
  return client;
}

test('scénario 2 appareils : création, réception, modification, hors ligne, reconvergence sans doublon ni perte', async () => {
  const { db, testDb } = await createTestDb();
  try {
    const owner = await testDb.createOwner('patron@guard.dz', 'Guard Services', 'Karim');
    const member = await testDb.inviteAndJoin(owner, owner.companyId, 'agent@guard.dz', 'GESTIONNAIRE');
    const windows = await setupDevice(testDb, owner.user, owner.companyId, 'WINDOWS', 'PC-Bureau');
    const android = await setupDevice(testDb, member.user, owner.companyId, 'ANDROID', 'Pixel-8');

    // 1) Création sur Windows (employé + facture) puis synchro.
    const empId = crypto.randomUUID();
    const invId = crypto.randomUUID();
    const vehId = crypto.randomUUID();
    windows.queue('EMPLOYEE', empId, 'CREATE', { fullName: 'Amina', jobTitle: 'Comptable', department: 'Finance', status: 'ACTIF' });
    windows.queue('INVOICE', invId, 'CREATE', {
      invoiceNumber: 'F-2026-001', customerName: 'Client A', itemsSummary: 'Prestation',
      subtotalHt: 10000, discountPercent: 10, vatRatePercent: 19, status: 'EN ATTENTE', currency: 'DZD',
      issueDateAt: Date.now(),
    });
    const s1 = await windows.sync();
    assert.equal(s1.pushed, 2);
    assert.equal(s1.failed, 0);

    // 2) Android reçoit les deux enregistrements, avec recalcul TVA/TTC côté serveur.
    const s2 = await android.sync();
    assert.equal(s2.pulled, 2);
    const androidInvoice = android.records.get(`INVOICE:${invId}`);
    assert.ok(androidInvoice, 'Facture reçue sur Android');
    assert.equal(Number(androidInvoice.payload.subtotalHt), 9000); // 10000 - 10 %
    assert.equal(Number(androidInvoice.payload.vatAmount), 1710);
    assert.equal(Number(androidInvoice.payload.totalTtc), 10710);
    assert.equal(android.records.get(`EMPLOYEE:${empId}`).payload.fullName, 'Amina');

    // 3) Modification sur Android -> Windows reçoit la modification.
    android.queue('EMPLOYEE', empId, 'UPDATE', { ...android.records.get(`EMPLOYEE:${empId}`).payload, jobTitle: 'Chef comptable' });
    const s3 = await android.sync();
    assert.equal(s3.pushed, 1);
    const s4 = await windows.sync();
    assert.ok(s4.pulled >= 1);
    assert.equal(windows.records.get(`EMPLOYEE:${empId}`).payload.jobTitle, 'Chef comptable');
    assert.equal(windows.records.get(`EMPLOYEE:${empId}`).version, 2);

    // 4) Coupure Internet : chacun crée et modifie hors ligne (aucun push).
    const taskId = crypto.randomUUID();
    windows.queue('VEHICLE', vehId, 'CREATE', { registrationNumber: '12345-116', brand: 'Renault', model: 'Kangoo', year: 2022, status: 'OPÉRATIONNEL' });
    windows.queue('EMPLOYEE', empId, 'UPDATE', { ...windows.records.get(`EMPLOYEE:${empId}`).payload, department: 'Direction financière' });
    android.queue('TASK', taskId, 'CREATE', { title: 'Relancer fournisseur', status: 'À FAIRE', priority: 'HAUTE', assigneeName: 'Amina' });
    // Les deux files locales contiennent encore les opérations non envoyées
    assert.equal(windows.outbox.size, 2);
    assert.equal(android.outbox.size, 1);

    // 5) Retour d'Internet : reconvergence (Android d'abord, puis Windows, puis Android).
    const r1 = await windows.sync();
    assert.equal(r1.pushed, 2);
    const r2 = await android.sync();
    assert.equal(r2.pushed, 1);
    assert.ok(r2.pulled >= 2, 'Android reçoit véhicule + modification employé');
    const r3 = await windows.sync();
    assert.ok(r3.pulled >= 1, 'Windows reçoit la tâche créée sur Android');

    // Aucune perte : chaque appareil possède les 4 enregistrements, versions identiques.
    for (const key of [`EMPLOYEE:${empId}`, `INVOICE:${invId}`, `VEHICLE:${vehId}`, `TASK:${taskId}`]) {
      assert.ok(windows.records.has(key), `Windows possède ${key}`);
      assert.ok(android.records.has(key), `Android possède ${key}`);
      assert.equal(windows.records.get(key).version, android.records.get(key).version, `Versions alignées pour ${key}`);
    }
    assert.equal(windows.records.get(`EMPLOYEE:${empId}`).payload.jobTitle, 'Chef comptable');
    assert.equal(windows.records.get(`EMPLOYEE:${empId}`).payload.department, 'Direction financière');
    assert.equal(android.records.get(`EMPLOYEE:${empId}`).payload.department, 'Direction financière');

    // Aucun doublon en base : 4 enregistrements exactement.
    const count = await db.query(
      'SELECT count(*)::int AS n FROM public.business_records WHERE company_id = $1 AND entity_type IN ($2,$3,$4,$5)',
      [owner.companyId, 'EMPLOYEE', 'INVOICE', 'VEHICLE', 'TASK']
    );
    assert.equal(count.rows[0].n, 4);
    assert.equal(windows.outbox.size, 0);
    assert.equal(android.outbox.size, 0);

    // 6) Rejeu d'une opération déjà traitée (même clé d'idempotence) : DUPLICATE, aucune nouvelle version.
    const replayKey = crypto.randomUUID();
    const replayOp = windows.queue('TASK', taskId, 'UPDATE', { title: 'Rejeu idempotent', status: 'À FAIRE', assigneeName: 'Amina' }, replayKey);
    const firstReplay = await windows.push([replayOp]);
    assert.equal(firstReplay[0].status, 'APPLIED');
    const replayOp2 = { ...replayOp, id: crypto.randomUUID() };
    const replayResults = await windows.push([replayOp2]);
    assert.equal(replayResults[0].status, 'DUPLICATE');
    assert.equal(replayResults[0].id, replayOp2.id);
    assert.ok(replayOp.id);

    // 7) Tombstone : suppression Windows -> Android reçoit la suppression (isDeleted + deletedAt).
    windows.queue('VEHICLE', vehId, 'SOFT_DELETE', { label: '12345-116' });
    await windows.sync();
    const afterDelete = await android.sync();
    assert.ok(afterDelete.pulled >= 1);
    const tomb = android.records.get(`VEHICLE:${vehId}`);
    assert.equal(tomb.isDeleted, true);
    assert.ok(tomb.deletedAt > 0);
    assert.equal(tomb.payload.registrationNumber, '12345-116'); // payload conservé pour la corbeille

    // 8) Conflit : Android modifie avec une version obsolète -> CONFLICT, serveur non écrasé.
    const latestServerVersion = windows.records.get(`EMPLOYEE:${empId}`).version;
    // Deliberately send the version that was current before the latest Windows edit.
    const staleBaseVersion = Math.max(0, latestServerVersion - 1);
    assert.ok(staleBaseVersion < latestServerVersion, 'Android request must carry a genuinely stale server version');
    const conflictOp = {
      id: crypto.randomUUID(), idempotencyKey: crypto.randomUUID(),
      entityType: 'EMPLOYEE', entityId: empId, operation: 'UPDATE',
      baseVersion: staleBaseVersion,
      payload: { ...android.records.get(`EMPLOYEE:${empId}`).payload, jobTitle: 'Version obsolète' },
    };
    const conflictRes = await android.push([conflictOp]);
    assert.equal(conflictRes[0].status, 'CONFLICT');
    android.conflicts.push({ operation: conflictOp, serverVersion: conflictRes[0].serverVersion });
    assert.equal(conflictRes[0].serverVersion, latestServerVersion);
    const serverEmp = await testDb.asUser(member.user, (d) =>
      d.query('SELECT payload_json, version FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3', [owner.companyId, 'EMPLOYEE', empId])
    );
    assert.equal(serverEmp.rows[0].payload_json.jobTitle, 'Chef comptable');
    assert.equal(serverEmp.rows[0].version, latestServerVersion);
    const conflictCount = await db.query('SELECT count(*)::int AS n FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2', [owner.companyId, empId]);
    assert.ok(conflictCount.rows[0].n >= 1);
    assert.ok(android.conflicts.some((item) => item.operation.payload.jobTitle === 'Version obsolète'));

    // 9) Isolation : un autre propriétaire ne voit ni ne reçoit rien de cette entreprise.
    const other = await testDb.createOwner('autre@concurrent.dz', 'Concurrent SARL', 'Nadia');
    const otherDevice = await testDb.asUser(other.user, async (d) => {
      const r = await d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [other.companyId, 'PC', 'WINDOWS']);
      return r.rows[0].device_id;
    });
    await testDb.asUser(other.user, async (d) => {
      const pullOther = await d.query('SELECT public.sync_pull($1, 0, \'\', \'\', 200, $2) AS r', [other.companyId, otherDevice]);
      assert.equal(pullOther.rows[0].r.changes.length, 0);
      await expectSqlError(
        () => d.query('SELECT public.sync_pull($1, 0, \'\', \'\', 200)', [owner.companyId]),
        /Permission lecture requise/
      );
    });

    // 10) Révocation d'appareil perdu : Android révoqué par le propriétaire -> push refusé.
    await testDb.asUser(owner.user, (d) => d.query('SELECT public.set_device_approval($1, false)', [android.deviceId]));
    const revokedOp = {
      id: crypto.randomUUID(), idempotencyKey: crypto.randomUUID(),
      entityType: 'TASK', entityId: crypto.randomUUID(), operation: 'CREATE',
      payload: { title: 'Après révocation', status: 'À FAIRE', version: 1 },
    };
    await testDb.asUser(member.user, async (d) => {
      await expectSqlError(
        () => d.query('SELECT public.sync_push($1, $2, $3::jsonb)', [owner.companyId, android.deviceId, JSON.stringify([revokedOp])]),
        /Appareil non approuvé ou révoqué/
      );
    });

    // 11) Curseur composite : pull paginé par 1 sans perte ni doublon pour un nouvel appareil.
    const fresh = await setupDevice(testDb, owner.user, owner.companyId, 'WINDOWS', 'PC-Sauvegarde');
    let pages = 0;
    let total = 0;
    for (let i = 0; i < 100; i++) {
      const { r } = await rpcAs(testDb, owner.user, 'SELECT public.sync_pull($1, $2, $3, $4, 1, $5) AS r',
        [owner.companyId, fresh.cursor.at, fresh.cursor.type, fresh.cursor.id, fresh.deviceId]);
      pages++;
      total += r.changes.length;
      for (const c of r.changes) {
        const key = `${c.entityType}:${c.id}`;
        assert.ok(!fresh.records.has(key), `Aucun doublon reçu pour ${key}`);
        fresh.records.set(key, c);
      }
      if (r.nextCursor) fresh.cursor = { at: r.nextCursor.updatedAt, type: r.nextCursor.entityType, id: r.nextCursor.id };
      if (!r.hasMore) break;
    }
    const serverCount = await db.query('SELECT count(*)::int AS n FROM public.business_records WHERE company_id = $1', [owner.companyId]);
    assert.equal(total, serverCount.rows[0].n);
    assert.equal(fresh.records.size, serverCount.rows[0].n);
    assert.ok(pages >= serverCount.rows[0].n);
  } finally {
    await testDb.close();
  }
});
