import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import pg from 'pg';
import { createTestDb, expectSqlError } from './harness.mjs';

const uid = () => crypto.randomUUID();
const execFileAsync = promisify(execFile);

const hasPgDump = await (async () => {
  try { await execFileAsync('pg_dump', ['--version']); return true; } catch { return false; }
})();
const hasDocker = await (async () => {
  try { await execFileAsync('docker', ['--version']); return true; } catch { return false; }
})();
let sequence = 0;

async function owner(testDb, label = 'Alpha') {
  sequence += 1;
  return testDb.createOwner(
    'owner-' + sequence + '@' + label.toLowerCase() + '.test',
    label + ' SARL',
    'Propriétaire ' + sequence,
  );
}

async function register(testDb, user, companyId, name = 'Test Device', platform = 'WINDOWS') {
  const result = await testDb.asUser(user, (db) =>
    db.query('SELECT * FROM public.register_device($1, $2, $3, $4)', [companyId, uid(), name, platform])
  );
  return result.rows[0];
}

function operation(entityId, action, baseVersion, payload = {}, idempotencyKey = uid()) {
  return {
    id: uid(),
    idempotencyKey,
    entityType: 'TASK',
    entityId,
    operation: action,
    baseVersion,
    payload,
  };
}

async function push(testDb, user, companyId, deviceId, operations) {
  const result = await testDb.asUser(user, (db) =>
    db.query('SELECT public.sync_push($1, $2, $3::jsonb) AS result', [
      companyId, deviceId, JSON.stringify(operations),
    ])
  );
  return result.rows[0].result.results;
}

async function pull(testDb, user, companyId, deviceId, cursor = { at: 0, type: '', id: '' }, limit = 100) {
  const result = await testDb.asUser(user, (db) =>
    db.query('SELECT public.sync_pull($1, $2, $3, $4, $5, $6) AS result', [
      companyId, cursor.at, cursor.type, cursor.id, limit, deviceId,
    ])
  );
  return result.rows[0].result;
}

async function claim(testDb, user, token, name = 'Paired phone') {
  const result = await testDb.asUser(user, (db) =>
    db.query("SELECT * FROM public.claim_pairing_token($1, $2, 'ANDROID')", [token, name])
  );
  return result.rows[0];
}

async function countRows(db, sql, params = []) {
  const result = await db.query(sql, params);
  return Number(result.rows[0].count);
}

test('REVÊTEMENT server security: pre-fix reproduction + PostgreSQL 16 acceptance', async (t) => {
  const baseline = await createTestDb({ migrationLimit: 9 });
  try {
    await t.test('RED baseline: S1 stale offline edit silently overwrites newer server value', async () => {
      const dbOwner = await owner(baseline.testDb, 'Baseline');
      const pc = await register(baseline.testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const phone = await register(baseline.testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');
      const recordId = uid();
      let result = await push(baseline.testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'CREATE', 0, { title: 'Original', version: 1 }),
      ]);
      assert.equal(result[0].status, 'APPLIED');
      result = await push(baseline.testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'UPDATE', 1, { title: 'PC new value', version: 2 }),
      ]);
      assert.equal(result[0].status, 'APPLIED');
      const stale1 = operation(recordId, 'UPDATE', 1, { title: 'Phone offline edit 1', version: 2 });
      const stale2 = operation(recordId, 'UPDATE', 1, { title: 'Phone offline edit 2', version: 3 });
      result = await push(baseline.testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [stale1, stale2]);
      assert.deepEqual(result.map((item) => item.status), ['CONFLICT', 'APPLIED']);
      const saved = await baseline.db.query(
        "SELECT payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', recordId],
      );
      assert.equal(saved.rows[0].title, 'Phone offline edit 2');
    });

    await t.test('RED baseline: S2 retrying an interrupted conflict is incorrectly acknowledged as DUPLICATE', async () => {
      const dbOwner = await owner(baseline.testDb, 'BaselineRetry');
      const pc = await register(baseline.testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const phone = await register(baseline.testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');
      const recordId = uid();
      await push(baseline.testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'CREATE', 0, { title: 'v1', version: 1 }),
      ]);
      await push(baseline.testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'UPDATE', 1, { title: 'v2', version: 2 }),
      ]);
      const interrupted = operation(recordId, 'UPDATE', 1, { title: 'offline value', version: 2 });
      const first = await push(baseline.testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [interrupted]);
      assert.equal(first[0].status, 'CONFLICT');
      const retry = { ...interrupted, id: uid() };
      const retried = await push(baseline.testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [retry]);
      assert.equal(retried[0].status, 'DUPLICATE');
    });

    await t.test('RED baseline: S3 a revoked user can register a new UUID without pairing', async () => {
      const dbOwner = await owner(baseline.testDb, 'BaselineRevoked');
      const device = await register(baseline.testDb, dbOwner.user, dbOwner.companyId, 'Old phone');
      await baseline.testDb.asUser(dbOwner.user, (db) =>
        db.query('SELECT public.set_device_approval($1, false)', [device.device_id])
      );
      const replacement = await register(baseline.testDb, dbOwner.user, dbOwner.companyId, 'New UUID phone');
      assert.equal(replacement.approval_status, 'APPROUVÉ');
      assert.notEqual(replacement.device_id, device.device_id);
    });

    await t.test('RED baseline: S4 authenticated writer can update business_records directly', async () => {
      const dbOwner = await owner(baseline.testDb, 'BaselineDirect');
      const device = await register(baseline.testDb, dbOwner.user, dbOwner.companyId);
      const recordId = uid();
      await push(baseline.testDb, dbOwner.user, dbOwner.companyId, device.device_id, [
        operation(recordId, 'CREATE', 0, { title: 'Before direct write', version: 1 }),
      ]);
      const direct = await baseline.testDb.asUser(dbOwner.user, (db) =>
        db.query(
          'UPDATE public.business_records SET payload_json=$1::jsonb WHERE company_id=$2 AND entity_type=$3 AND id=$4',
          [JSON.stringify({ title: 'Direct bypass' }), dbOwner.companyId, 'TASK', recordId],
        )
      );
      assert.equal(direct.rowCount, 1);
    });
  } finally {
    await baseline.close();
  }

  const upgradeCtx = await createTestDb({ migrationLimit: 9 });
  try {
    await t.test('migration 010 upgrades populated 001-009 schema without losing records, conflicts or devices', async () => {
      const dbOwner = await owner(upgradeCtx.testDb, 'ExistingData');
      const pc = await register(upgradeCtx.testDb, dbOwner.user, dbOwner.companyId, 'Existing PC');
      const phone = await register(upgradeCtx.testDb, dbOwner.user, dbOwner.companyId, 'Existing Phone', 'ANDROID');
      const recordId = uid();

      const created = await push(upgradeCtx.testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'CREATE', 0, { title: 'existing record v1', version: 1 }),
      ]);
      assert.equal(created[0].status, 'APPLIED');
      const updated = await push(upgradeCtx.testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'UPDATE', 1, { title: 'existing record v2', version: 2 }),
      ]);
      assert.equal(updated[0].status, 'APPLIED');
      const conflict = await push(upgradeCtx.testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [
        operation(recordId, 'UPDATE', 1, { title: 'recoverable legacy edit', version: 2 }),
      ]);
      assert.equal(conflict[0].status, 'CONFLICT');

      const before = await upgradeCtx.db.query(
        "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', recordId],
      );
      assert.equal(Number(before.rows[0].version), 2);
      assert.equal(before.rows[0].title, 'existing record v2');

      const migration010 = upgradeCtx.migrations.find((migration) =>
        migration.name === '20261221001000_sync_security_and_conflict_safety.sql'
      );
      assert.ok(migration010, 'migration 010 is present');
      await upgradeCtx.db.exec(migration010.sql);

      const preservedRecord = await upgradeCtx.db.query(
        "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', recordId],
      );
      assert.equal(Number(preservedRecord.rows[0].version), 2);
      assert.equal(preservedRecord.rows[0].title, 'existing record v2');

      const preservedDevice = await upgradeCtx.db.query(
        'SELECT approval_status, is_revoked FROM public.connected_devices WHERE id=$1',
        [pc.device_id],
      );
      assert.equal(preservedDevice.rows[0].approval_status, 'APPROUVÉ');
      assert.equal(preservedDevice.rows[0].is_revoked, false);

      const preservedConflict = await upgradeCtx.db.query(
        'SELECT operation, resolved FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2',
        [dbOwner.companyId, recordId],
      );
      assert.equal(preservedConflict.rows[0].operation, 'UPDATE');
      assert.equal(preservedConflict.rows[0].resolved, false);

      const legacyOperations = await upgradeCtx.db.query(
        "SELECT count(*)::int AS count FROM public.sync_operations WHERE company_id=$1 AND request_hash=''",
        [dbOwner.companyId],
      );
      assert.ok(legacyOperations.rows[0].count >= 3, 'legacy operation rows remain present with the safe empty-hash marker');

      const newWrite = await push(upgradeCtx.testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'UPDATE', 2, { title: 'existing record v3 after upgrade', version: 3 }),
      ]);
      assert.equal(newWrite[0].status, 'APPLIED');
      const after = await upgradeCtx.db.query(
        "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', recordId],
      );
      assert.equal(Number(after.rows[0].version), 3);
      assert.equal(after.rows[0].title, 'existing record v3 after upgrade');
    });
  } finally {
    await upgradeCtx.close();
  }

  const ctx = await createTestDb();
  const { db, testDb, migrations } = ctx;
  try {
    await t.test('migration 010 exists and all migrations apply twice on a clean database', async () => {
      assert.equal(migrations.length, 10);
      assert.match(migrations[9].name, /20261221001000_sync_security_and_conflict_safety\.sql/);
      for (const migration of migrations) await db.exec(migration.sql);
      const tables = await db.query(
        "SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_name IN ('companies','company_members','business_records','sync_operations','connected_devices','sync_conflicts')"
      );
      assert.equal(tables.rows.length, 6);
      const column = await db.query(
        "SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='sync_operations' AND column_name='request_hash'"
      );
      assert.equal(column.rowCount, 1);
      const functionAcl = await db.query(
        "SELECT has_function_privilege('anon', 'public.resolve_sync_conflict(uuid,uuid,text)', 'EXECUTE') AS anon_can_execute, has_function_privilege('authenticated', 'public.resolve_sync_conflict(uuid,uuid,text)', 'EXECUTE') AS authenticated_can_execute"
      );
      assert.equal(functionAcl.rows[0].anon_can_execute, false);
      assert.equal(functionAcl.rows[0].authenticated_can_execute, true);
      const pullSignatures = await db.query(
        "SELECT to_regprocedure('public.sync_pull(uuid,bigint,text,text,integer)') IS NULL AS legacy_overload_removed, to_regprocedure('public.sync_pull(uuid,bigint,text,text,integer,uuid)') IS NOT NULL AS secure_overload_present"
      );
      assert.equal(pullSignatures.rows[0].legacy_overload_removed, true);
      assert.equal(pullSignatures.rows[0].secure_overload_present, true);
      const pullAcl = await db.query(
        "SELECT has_function_privilege('anon', 'public.sync_pull(uuid,bigint,text,text,integer,uuid)', 'EXECUTE') AS anon_can_execute, has_function_privilege('authenticated', 'public.sync_pull(uuid,bigint,text,text,integer,uuid)', 'EXECUTE') AS authenticated_can_execute"
      );
      assert.equal(pullAcl.rows[0].anon_can_execute, false);
      assert.equal(pullAcl.rows[0].authenticated_can_execute, true);
    });

    await t.test('two simultaneous devices editing the same base version: one APPLIED, one CONFLICT', async () => {
      const dbOwner = await owner(testDb, 'Concurrent');
      const pc = await register(testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const phone = await register(testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');
      const recordId = uid();
      const created = await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'CREATE', 0, { title: 'Initial' }),
      ]);
      assert.equal(created[0].status, 'APPLIED');
      const a = operation(recordId, 'UPDATE', 1, { title: 'PC simultaneous edit' });
      const b = operation(recordId, 'UPDATE', 1, { title: 'Phone simultaneous edit' });
      const [ra, rb] = await Promise.all([
        push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [a]),
        push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [b]),
      ]);
      assert.deepEqual([ra[0].status, rb[0].status].sort(), ['APPLIED', 'CONFLICT']);
      const current = await db.query(
        "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', recordId],
      );
      assert.equal(Number(current.rows[0].version), 2);
      assert.ok(['PC simultaneous edit', 'Phone simultaneous edit'].includes(current.rows[0].title));
      assert.equal(await countRows(db, 'SELECT count(*) AS count FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2', [dbOwner.companyId, recordId]), 1);
    });

    await t.test('multiple offline edits retain their original base version and never overwrite server data', async () => {
      const dbOwner = await owner(testDb, 'Offline');
      const pc = await register(testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const phone = await register(testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');
      const recordId = uid();
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'CREATE', 0, { title: 'Initial' }),
      ]);
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(recordId, 'UPDATE', 1, { title: 'PC wins v2' }),
      ]);
      const offline1 = operation(recordId, 'UPDATE', 1, { title: 'offline edit A' });
      const offline2 = operation(recordId, 'UPDATE', 1, { title: 'offline edit B' });
      const results = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [offline1, offline2]);
      assert.deepEqual(results.map((item) => item.status), ['CONFLICT', 'CONFLICT']);
      const retry = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [{ ...offline1, id: uid() }]);
      assert.equal(retry[0].status, 'CONFLICT');
      assert.equal(retry[0].serverVersion, 2);
      const stored = await db.query(
        "SELECT payload_json->>'title' AS title, version FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', recordId],
      );
      assert.equal(stored.rows[0].title, 'PC wins v2');
      assert.equal(Number(stored.rows[0].version), 2);
      assert.equal(await countRows(db, 'SELECT count(*) AS count FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2', [dbOwner.companyId, recordId]), 2);
      const localConflicts = await db.query(
        "SELECT local_payload->>'title' AS title FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2 ORDER BY detected_at, id",
        [dbOwner.companyId, recordId],
      );
      assert.deepEqual(
        localConflicts.rows.map((row) => row.title).sort(),
        ['offline edit A', 'offline edit B'],
      );
    });

    await t.test('conflict retries are idempotent and changed content cannot reuse a key', async () => {
      const dbOwner = await owner(testDb, 'Idempotency');
      const pc = await register(testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const phone = await register(testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');
      const recordId = uid();
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [operation(recordId, 'CREATE', 0, { title: 'start' })]);
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [operation(recordId, 'UPDATE', 1, { title: 'server v2' })]);
      const conflicted = operation(recordId, 'UPDATE', 1, { title: 'local recoverable edit' });
      const first = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [conflicted]);
      assert.equal(first[0].status, 'CONFLICT');
      const second = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [{ ...conflicted, id: uid() }]);
      assert.equal(second[0].status, 'CONFLICT');
      assert.equal(second[0].serverVersion, first[0].serverVersion);
      assert.equal(await countRows(db, 'SELECT count(*) AS count FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2', [dbOwner.companyId, recordId]), 1);
      const third = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [
        { ...conflicted, id: uid(), payload: { title: 'different payload' } },
      ]);
      assert.equal(third[0].status, 'REJECTED');
      assert.match(third[0].message, /contenu différent/);
    });


    await t.test('conflicts can be resolved locally or with server data, but a stale resolution remains open', async () => {
      const dbOwner = await owner(testDb, 'ConflictResolution');
      const pc = await register(testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const phone = await register(testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');

      // KEEP_LOCAL: a conflict snapshot is accepted only while the server version is unchanged.
      const localId = uid();
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(localId, 'CREATE', 0, { title: 'initial' }),
      ]);
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(localId, 'UPDATE', 1, { title: 'server v2' }),
      ]);
      const localOp = operation(localId, 'UPDATE', 1, { title: 'recover local edit' });
      const localConflictResult = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [localOp]);
      assert.equal(localConflictResult[0].status, 'CONFLICT');
      const localConflict = await db.query(
        'SELECT id, operation, server_version FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2 AND resolved=false',
        [dbOwner.companyId, localId],
      );
      assert.equal(localConflict.rows[0].operation, 'UPDATE');

      // A newer server write after the conflict makes the old resolution unsafe.
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(localId, 'UPDATE', 2, { title: 'server v3' }),
      ]);
      await expectSqlError(
        () => testDb.asUser(dbOwner.user, (userDb) =>
          userDb.query(
            "SELECT public.resolve_sync_conflict($1, $2, 'KEEP_LOCAL')",
            [localConflict.rows[0].id, phone.device_id],
          )
        ),
        /serveur a changé/i,
      );
      const stillOpen = await db.query('SELECT resolved FROM public.sync_conflicts WHERE id=$1', [localConflict.rows[0].id]);
      assert.equal(stillOpen.rows[0].resolved, false);

      // New conflict based on server v3; KEEP_LOCAL safely increments version to v4.
      const freshLocalOp = operation(localId, 'UPDATE', 2, { title: 'approved local edit' });
      await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [freshLocalOp]);
      const freshConflict = await db.query(
        "SELECT id FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2 AND resolved=false AND server_version=3 AND local_payload->>'title'='approved local edit' LIMIT 1",
        [dbOwner.companyId, localId],
      );
      const localResolved = await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query(
          "SELECT public.resolve_sync_conflict($1, $2, 'KEEP_LOCAL') AS result",
          [freshConflict.rows[0].id, phone.device_id],
        )
      );
      assert.equal(localResolved.rows[0].result.resolved, true);
      assert.equal(localResolved.rows[0].result.version, 4);
      const retryLocal = await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query(
          "SELECT public.resolve_sync_conflict($1, $2, 'KEEP_LOCAL') AS result",
          [freshConflict.rows[0].id, phone.device_id],
        )
      );
      assert.equal(retryLocal.rows[0].result.alreadyResolved, true);
      assert.equal(retryLocal.rows[0].result.version, 4);
      const localRecord = await db.query(
        "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', localId],
      );
      assert.equal(Number(localRecord.rows[0].version), 4);
      assert.equal(localRecord.rows[0].title, 'approved local edit');

      // Missing server record: a stale UPDATE conflict can be kept locally as
      // version 1 only while the server record remains absent at serverVersion 0.
      const absentId = uid();
      const absentConflictResult = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [
        operation(absentId, 'UPDATE', 1, { title: 'local edit for missing record' }),
      ]);
      assert.equal(absentConflictResult[0].status, 'CONFLICT');
      assert.equal(absentConflictResult[0].serverVersion, 0);
      const absentConflict = await db.query(
        'SELECT id FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2 AND resolved=false',
        [dbOwner.companyId, absentId],
      );
      const absentResolved = await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query(
          "SELECT public.resolve_sync_conflict($1, $2, 'KEEP_LOCAL') AS result",
          [absentConflict.rows[0].id, phone.device_id],
        )
      );
      assert.equal(absentResolved.rows[0].result.resolved, true);
      assert.equal(absentResolved.rows[0].result.version, 1);
      const recoveredAbsent = await db.query(
        "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type='TASK' AND id=$2",
        [dbOwner.companyId, absentId],
      );
      assert.equal(recoveredAbsent.rowCount, 1);
      assert.equal(Number(recoveredAbsent.rows[0].version), 1);
      assert.equal(recoveredAbsent.rows[0].title, 'local edit for missing record');

      // If the server record appears after the conflict was captured, KEEP_LOCAL
      // must leave the conflict open rather than overwriting the new server row.
      const racedId = uid();
      const racedConflictResult = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [
        operation(racedId, 'UPDATE', 1, { title: 'stale local update' }),
      ]);
      assert.equal(racedConflictResult[0].status, 'CONFLICT');
      const racedConflict = await db.query(
        'SELECT id FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2 AND resolved=false',
        [dbOwner.companyId, racedId],
      );
      const serverCreate = await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(racedId, 'CREATE', 0, { title: 'server created after conflict' }),
      ]);
      assert.equal(serverCreate[0].status, 'APPLIED');
      await expectSqlError(
        () => testDb.asUser(dbOwner.user, (userDb) =>
          userDb.query(
            "SELECT public.resolve_sync_conflict($1, $2, 'KEEP_LOCAL')",
            [racedConflict.rows[0].id, phone.device_id],
          )
        ),
        /serveur a changé/i,
      );
      const racedState = await db.query(
        "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type='TASK' AND id=$2",
        [dbOwner.companyId, racedId],
      );
      assert.equal(Number(racedState.rows[0].version), 1);
      assert.equal(racedState.rows[0].title, 'server created after conflict');
      const racedStillOpen = await db.query('SELECT resolved FROM public.sync_conflicts WHERE id=$1', [racedConflict.rows[0].id]);
      assert.equal(racedStillOpen.rows[0].resolved, false);

      // KEEP_SERVER resolves without changing the authoritative server record.
      const serverId = uid();
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(serverId, 'CREATE', 0, { title: 'server initial' }),
      ]);
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(serverId, 'UPDATE', 1, { title: 'server authoritative' }),
      ]);
      const serverConflictResult = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [
        operation(serverId, 'UPDATE', 1, { title: 'discarded local edit' }),
      ]);
      assert.equal(serverConflictResult[0].status, 'CONFLICT');
      const serverConflict = await db.query(
        'SELECT id FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2 AND resolved=false',
        [dbOwner.companyId, serverId],
      );
      const serverResolved = await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query(
          "SELECT public.resolve_sync_conflict($1, $2, 'KEEP_SERVER') AS result",
          [serverConflict.rows[0].id, pc.device_id],
        )
      );
      assert.equal(serverResolved.rows[0].result.resolution, 'KEEP_SERVER');
      const retryServer = await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query(
          "SELECT public.resolve_sync_conflict($1, $2, 'KEEP_SERVER') AS result",
          [serverConflict.rows[0].id, pc.device_id],
        )
      );
      assert.equal(retryServer.rows[0].result.alreadyResolved, true);
      const serverRecord = await db.query(
        "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', serverId],
      );
      assert.equal(Number(serverRecord.rows[0].version), 2);
      assert.equal(serverRecord.rows[0].title, 'server authoritative');
    });

    await t.test('same idempotency key submitted concurrently is applied exactly once', async () => {
      const dbOwner = await owner(testDb, 'ConcurrentIdem');
      const a = await register(testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const b = await register(testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');
      const recordId = uid();
      const shared = operation(recordId, 'CREATE', 0, { title: 'one create' });
      const [ra, rb] = await Promise.all([
        push(testDb, dbOwner.user, dbOwner.companyId, a.device_id, [shared]),
        push(testDb, dbOwner.user, dbOwner.companyId, b.device_id, [{ ...shared, id: uid() }]),
      ]);
      assert.deepEqual([ra[0].status, rb[0].status].sort(), ['APPLIED', 'DUPLICATE']);
      assert.equal(await countRows(db, 'SELECT count(*) AS count FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3', [dbOwner.companyId, 'TASK', recordId]), 1);
      const row = await db.query('SELECT version FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3', [dbOwner.companyId, 'TASK', recordId]);
      assert.equal(Number(row.rows[0].version), 1);
    });

    await t.test('stale delete is rejected; tombstones cannot be resurrected by UPDATE', async () => {
      const dbOwner = await owner(testDb, 'DeleteVersion');
      const pc = await register(testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const phone = await register(testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');
      const recordId = uid();
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [operation(recordId, 'CREATE', 0, { title: 'live' })]);
      await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [operation(recordId, 'UPDATE', 1, { title: 'updated before delete' })]);
      const staleDelete = await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [operation(recordId, 'SOFT_DELETE', 1, {})]);
      assert.equal(staleDelete[0].status, 'CONFLICT');
      const deleteOk = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [operation(recordId, 'SOFT_DELETE', 2, {})]);
      assert.equal(deleteOk[0].status, 'APPLIED');
      const staleRevive = await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [operation(recordId, 'UPDATE', 2, { title: 'must not revive' })]);
      assert.equal(staleRevive[0].status, 'CONFLICT');
      const tombstone = await db.query(
        "SELECT is_deleted, version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3",
        [dbOwner.companyId, 'TASK', recordId],
      );
      assert.equal(tombstone.rows[0].is_deleted, true);
      assert.equal(Number(tombstone.rows[0].version), 3);
      assert.equal(tombstone.rows[0].title, 'updated before delete');
      const restore = await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [operation(recordId, 'RESTORE', 3, {})]);
      assert.equal(restore[0].status, 'APPLIED');
      const live = await db.query('SELECT is_deleted, version FROM public.business_records WHERE company_id=$1 AND entity_type=$2 AND id=$3', [dbOwner.companyId, 'TASK', recordId]);
      assert.equal(live.rows[0].is_deleted, false);
      assert.equal(Number(live.rows[0].version), 4);
    });

    await t.test('unauthorized direct INSERT, UPDATE and DELETE are denied', async () => {
      const dbOwner = await owner(testDb, 'DirectWrites');
      const device = await register(testDb, dbOwner.user, dbOwner.companyId);
      const recordId = uid();
      await push(testDb, dbOwner.user, dbOwner.companyId, device.device_id, [operation(recordId, 'CREATE', 0, { title: 'via RPC' })]);
      await testDb.asUser(dbOwner.user, async (userDb) => {
        await expectSqlError(
          () => userDb.query("INSERT INTO public.business_records (company_id, entity_type, id, payload_json) VALUES ($1, 'TASK', $2, '{}'::jsonb)", [dbOwner.companyId, uid()]),
          /permission denied|row-level security/i,
        );
        await expectSqlError(
          () => userDb.query("UPDATE public.business_records SET payload_json='{\"title\":\"bypass\"}' WHERE company_id=$1 AND entity_type='TASK' AND id=$2", [dbOwner.companyId, recordId]),
          /permission denied|row-level security/i,
        );
        await expectSqlError(
          () => userDb.query("DELETE FROM public.business_records WHERE company_id=$1 AND entity_type='TASK' AND id=$2", [dbOwner.companyId, recordId]),
          /permission denied|row-level security/i,
        );
        await expectSqlError(
          () => userDb.query("INSERT INTO public.sync_operations (company_id, idempotency_key) VALUES ($1, 'direct-write')", [dbOwner.companyId]),
          /permission denied|row-level security/i,
        );
        await expectSqlError(
          () => userDb.query(
            "UPDATE public.companies SET name='unauthorized change' WHERE id=$1",
            [dbOwner.companyId],
          ),
          /permission denied|row-level security/i,
        );
      });
    });

    await t.test('revoked device cannot re-register with its old or a new UUID; fresh one-time pairing is required', async () => {
      const dbOwner = await owner(testDb, 'Revocation');
      const device = await register(testDb, dbOwner.user, dbOwner.companyId, 'Lost phone', 'ANDROID');
      await testDb.asUser(dbOwner.user, (userDb) => userDb.query('SELECT public.set_device_approval($1, false)', [device.device_id]));
      await expectSqlError(
        () => push(testDb, dbOwner.user, dbOwner.companyId, device.device_id, [
          operation(uid(), 'CREATE', 0, { title: 'must be blocked after revoke' }),
        ]),
        /non approuvé ou révoqué/i,
      );
      await expectSqlError(
        () => pull(testDb, dbOwner.user, dbOwner.companyId, device.device_id),
        /non approuvé ou révoqué/i,
      );
      await expectSqlError(
        () => testDb.asUser(dbOwner.user, (userDb) =>
          userDb.query('SELECT * FROM public.register_device($1, $2, $3, $4)', [dbOwner.companyId, device.device_id, 'Lost phone', 'ANDROID'])
        ),
        /révoqué|nouvel appairage/i,
      );
      await expectSqlError(
        () => register(testDb, dbOwner.user, dbOwner.companyId, 'Forged new UUID', 'ANDROID'),
        /réinscription refusée|appairage/i,
      );
      await expectSqlError(
        () => testDb.asUser(dbOwner.user, (userDb) => userDb.query('SELECT public.set_device_approval($1, true)', [device.device_id])),
        /ne peut pas être réactivé/i,
      );
      const token = await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query('SELECT * FROM public.create_pairing_token($1, $2)', [dbOwner.companyId, 'GESTIONNAIRE'])
      );
      const replacement = await claim(testDb, dbOwner.user, token.rows[0].token, 'Replacement phone');
      assert.equal(replacement.approval_status, 'APPROUVÉ');
      const pullResult = await pull(testDb, dbOwner.user, dbOwner.companyId, replacement.device_id);
      assert.equal(pullResult.changes.length, 0);
    });

    await t.test('pairing token is atomic under concurrent claims and cannot be replayed', async () => {
      const dbOwner = await owner(testDb, 'AtomicPair');
      const created = await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query('SELECT * FROM public.create_pairing_token($1, $2)', [dbOwner.companyId, 'GESTIONNAIRE'])
      );
      const userA = await testDb.createAuthUser('pair-a-' + uid() + '@test.invalid');
      const userB = await testDb.createAuthUser('pair-b-' + uid() + '@test.invalid');
      const attempts = await Promise.allSettled([
        claim(testDb, userA, created.rows[0].token, 'Phone A'),
        claim(testDb, userB, created.rows[0].token, 'Phone B'),
      ]);
      assert.equal(attempts.filter((item) => item.status === 'fulfilled').length, 1);
      assert.equal(attempts.filter((item) => item.status === 'rejected').length, 1);
      const winner = attempts.find((item) => item.status === 'fulfilled').value;
      assert.ok(winner.device_id);
      const replayUser = await testDb.createAuthUser('pair-replay-' + uid() + '@test.invalid');
      await expectSqlError(
        () => claim(testDb, replayUser, created.rows[0].token, 'Replay phone'),
        /invalide|déjà utilisé|expiré/i,
      );
      assert.equal(await countRows(db, 'SELECT count(*) AS count FROM public.connected_devices WHERE company_id=$1', [dbOwner.companyId]), 1);
    });

    await t.test('expired pairing token cannot be claimed', async () => {
      const dbOwner = await owner(testDb, 'ExpiredPair');
      const created = await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query('SELECT * FROM public.create_pairing_token($1, $2)', [dbOwner.companyId, 'LECTEUR'])
      );
      await db.query('UPDATE public.pairing_tokens SET expires_at=$1 WHERE id=$2', [Date.now() - 1000, created.rows[0].id]);
      const phone = await testDb.createAuthUser('expired-' + uid() + '@test.invalid');
      await expectSqlError(() => claim(testDb, phone, created.rows[0].token, 'Expired phone'), /expiré|invalide/i);
    });

    await t.test('only a company owner/admin can approve a pending device', async () => {
      const dbOwner = await owner(testDb, 'Approval');
      await testDb.asUser(dbOwner.user, (userDb) =>
        userDb.query('SELECT public.update_company_settings($1, NULL, NULL, NULL, NULL, true)', [dbOwner.companyId])
      );
      const member = await testDb.inviteAndJoin(dbOwner, dbOwner.companyId, 'manager-' + uid() + '@test.invalid', 'GESTIONNAIRE');
      const pending = await register(testDb, member.user, dbOwner.companyId, 'Manager phone', 'ANDROID');
      assert.equal(pending.approval_status, 'EN_ATTENTE');
      await expectSqlError(
        () => testDb.asUser(member.user, (userDb) => userDb.query('SELECT public.set_device_approval($1, true)', [pending.device_id])),
        /Permission administrateur requise/i,
      );
      await testDb.asUser(dbOwner.user, (userDb) => userDb.query('SELECT public.set_device_approval($1, true)', [pending.device_id]));
      const result = await push(testDb, member.user, dbOwner.companyId, pending.device_id, []);
      assert.deepEqual(result, []);
    });

    await t.test('device registration requires current membership in the target company', async () => {
      const alpha = await owner(testDb, 'RegistrationAlpha');
      const beta = await owner(testDb, 'RegistrationBeta');
      await expectSqlError(
        () => testDb.asUser(beta.user, (userDb) =>
          userDb.query(
            "SELECT * FROM public.register_device($1, NULL, 'forged device', 'ANDROID')",
            [alpha.companyId],
          )
        ),
        /Accès refusé pour cette entreprise/i,
      );
      const count = await countRows(
        db,
        'SELECT count(*) AS count FROM public.connected_devices WHERE company_id=$1',
        [alpha.companyId],
      );
      assert.equal(count, 0);
    });

    await t.test('cross-company push, pull and table reads remain isolated', async () => {
      const alpha = await owner(testDb, 'TenantA');
      const beta = await owner(testDb, 'TenantB');
      const alphaDevice = await register(testDb, alpha.user, alpha.companyId, 'Alpha PC');
      const betaDevice = await register(testDb, beta.user, beta.companyId, 'Beta PC');
      const secretId = uid();
      await push(testDb, alpha.user, alpha.companyId, alphaDevice.device_id, [
        operation(secretId, 'CREATE', 0, { title: 'Alpha confidential' }),
      ]);
      await testDb.asUser(beta.user, async (userDb) => {
        const rows = await userDb.query('SELECT * FROM public.business_records WHERE company_id=$1', [alpha.companyId]);
        assert.equal(rows.rowCount, 0);
        await expectSqlError(
          () => userDb.query("SELECT public.sync_pull($1, 0, '', '', 100, $2)", [alpha.companyId, betaDevice.device_id]),
          /Permission lecture requise|Appareil inconnu/i,
        );
        await expectSqlError(
          () => userDb.query('SELECT public.sync_push($1, $2, $3::jsonb)', [
            alpha.companyId, betaDevice.device_id,
            JSON.stringify([operation(uid(), 'CREATE', 0, { title: 'attack' })]),
          ]),
          /Permission écriture requise|Appareil inconnu/i,
        );
      });
    });

    await t.test('an unresolved conflict does not block cursor progress or later changes', async () => {
      const dbOwner = await owner(testDb, 'Cursor');
      const pc = await register(testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const phone = await register(testDb, dbOwner.user, dbOwner.companyId, 'Phone', 'ANDROID');
      const ids = [uid(), uid(), uid()];
      await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id,
        ids.map((id, index) => operation(id, 'CREATE', 0, { title: 'row ' + index })));
      await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [
        operation(ids[0], 'UPDATE', 1, { title: 'phone v2' }),
      ]);
      const conflict = await push(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, [
        operation(ids[0], 'UPDATE', 1, { title: 'local stale edit' }),
      ]);
      assert.equal(conflict[0].status, 'CONFLICT');
      const firstPage = await pull(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, { at: 0, type: '', id: '' }, 1);
      assert.equal(firstPage.changes.length, 1);
      assert.ok(firstPage.nextCursor);
      assert.equal(firstPage.hasMore, true);

      const seen = [...firstPage.changes.map((row) => row.id)];
      let cursor = { at: firstPage.nextCursor.updatedAt, type: firstPage.nextCursor.entityType, id: firstPage.nextCursor.id };
      for (let page = 0; page < 10; page += 1) {
        const next = await pull(testDb, dbOwner.user, dbOwner.companyId, pc.device_id, cursor, 1);
        seen.push(...next.changes.map((row) => row.id));
        if (next.nextCursor) cursor = { at: next.nextCursor.updatedAt, type: next.nextCursor.entityType, id: next.nextCursor.id };
        if (!next.hasMore) break;
      }
      assert.equal(new Set(seen).size, 3);
      assert.equal(await countRows(db, 'SELECT count(*) AS count FROM public.sync_conflicts WHERE company_id=$1 AND entity_id=$2 AND resolved=false', [dbOwner.companyId, ids[0]]), 1);
      const freshId = uid();
      await push(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, [
        operation(freshId, 'CREATE', 0, { title: 'later record' }),
      ]);
      const afterCursor = await pull(testDb, dbOwner.user, dbOwner.companyId, phone.device_id, cursor, 100);
      assert.ok(afterCursor.changes.some((row) => row.id === freshId));
    });

    await t.test('account identity is isolated between authenticated sessions', async () => {
      const alpha = await owner(testDb, 'SessionA');
      const beta = await owner(testDb, 'SessionB');
      const first = await testDb.asUser(alpha.user, (userDb) => userDb.query('SELECT auth.uid() AS id, auth.email() AS email'));
      const second = await testDb.asUser(beta.user, (userDb) => userDb.query('SELECT auth.uid() AS id, auth.email() AS email'));
      assert.equal(first.rows[0].id, alpha.user.id);
      assert.equal(first.rows[0].email, alpha.user.email);
      assert.equal(second.rows[0].id, beta.user.id);
      assert.equal(second.rows[0].email, beta.user.email);
      assert.notEqual(first.rows[0].id, second.rows[0].id);
    });

    await t.test('sign-out clears server claims and switching account on the same connection cannot inherit company context', async () => {
      const alpha = await owner(testDb, 'AccountSwitchA');
      const beta = await owner(testDb, 'AccountSwitchB');
      const client = new pg.Client({ connectionString: ctx.connectionString });
      await client.connect();
      try {
        await client.query('SET ROLE authenticated');

        await client.query(
          "SELECT set_config('request.jwt.claims', $1, false)",
          [JSON.stringify({ sub: alpha.user.id, email: alpha.user.email, role: 'authenticated' })],
        );
        const alphaSession = await client.query('SELECT auth.uid() AS id, auth.email() AS email');
        assert.equal(alphaSession.rows[0].id, alpha.user.id);
        const alphaWorkspace = await client.query('SELECT company_id FROM public.get_my_workspaces()');
        assert.deepEqual(alphaWorkspace.rows.map((row) => row.company_id), [alpha.companyId]);

        // Sign-out: clear all claims on this very same connection.
        await client.query("SELECT set_config('request.jwt.claims', '{}', false)");
        const signedOut = await client.query('SELECT auth.uid() AS id, auth.email() AS email');
        assert.equal(signedOut.rows[0].id, null);
        assert.equal(signedOut.rows[0].email, null);
        const noWorkspace = await client.query('SELECT company_id FROM public.get_my_workspaces()');
        assert.equal(noWorkspace.rowCount, 0);
        const noCompanyData = await client.query(
          'SELECT id FROM public.business_records WHERE company_id=$1',
          [alpha.companyId],
        );
        assert.equal(noCompanyData.rowCount, 0);

        // A different login on the same connection sees only its own company.
        await client.query(
          "SELECT set_config('request.jwt.claims', $1, false)",
          [JSON.stringify({ sub: beta.user.id, email: beta.user.email, role: 'authenticated' })],
        );
        const betaSession = await client.query('SELECT auth.uid() AS id, auth.email() AS email');
        assert.equal(betaSession.rows[0].id, beta.user.id);
        assert.equal(betaSession.rows[0].email, beta.user.email);
        const betaWorkspace = await client.query('SELECT company_id FROM public.get_my_workspaces()');
        assert.deepEqual(betaWorkspace.rows.map((row) => row.company_id), [beta.companyId]);
        const noAlphaData = await client.query(
          'SELECT id FROM public.business_records WHERE company_id=$1',
          [alpha.companyId],
        );
        assert.equal(noAlphaData.rowCount, 0);
      } finally {
        try { await client.query('RESET ROLE'); } catch {}
        await client.end();
      }
    });

    await t.test('a fresh database connection after simulated restart resumes sync safely', async () => {
      const dbOwner = await owner(testDb, 'Restart');
      const device = await register(testDb, dbOwner.user, dbOwner.companyId, 'PC');
      const recordId = uid();
      await push(testDb, dbOwner.user, dbOwner.companyId, device.device_id, [
        operation(recordId, 'CREATE', 0, { title: 'before restart' }),
      ]);
      const resumed = await pull(testDb, dbOwner.user, dbOwner.companyId, device.device_id);
      assert.ok(resumed.changes.some((row) => row.id === recordId));
      const updated = await push(testDb, dbOwner.user, dbOwner.companyId, device.device_id, [
        operation(recordId, 'UPDATE', 1, { title: 'after restart' }),
      ]);
      assert.equal(updated[0].status, 'APPLIED');
    });

    await t.test('unknown devices cannot call either synchronization RPC and legacy five-argument pull cannot bypass device checks', async () => {
      const dbOwner = await owner(testDb, 'UnknownDevice');
      await expectSqlError(
        () => testDb.asUser(dbOwner.user, (userDb) =>
          userDb.query("SELECT public.sync_pull($1, 0, '', '', 100)", [dbOwner.companyId])
        ),
        /Identifiant appareil requis/i,
      );
      await expectSqlError(
        () => testDb.asUser(dbOwner.user, (userDb) => userDb.query("SELECT public.sync_push($1, $2, '[]'::jsonb)", [dbOwner.companyId, uid()])),
        /Appareil inconnu/i,
      );
      await expectSqlError(
        () => testDb.asUser(dbOwner.user, (userDb) => userDb.query("SELECT public.sync_pull($1, 0, '', '', 100, $2)", [dbOwner.companyId, uid()])),
        /Appareil inconnu/i,
      );
    });
  } finally {
    await ctx.close();
  }
});


test('isolated recovery: PostgreSQL custom backup restores REVÊTEMENT data and secured RPCs', async () => {
  const ctx = await createTestDb();
  const { db, testDb, connectionString } = ctx;
  const admin = new pg.Client({ connectionString: process.env.TEST_DATABASE_URL });
  let targetName;
  let restored;
  let tempDir;
  let adminConnected = false;

  try {
    await admin.connect();
    adminConnected = true;

    const dbOwner = await owner(testDb, 'Recovery');
    const device = await register(testDb, dbOwner.user, dbOwner.companyId, 'Recovery PC');
    const recordId = uid();
    const created = await push(testDb, dbOwner.user, dbOwner.companyId, device.device_id, [
      operation(recordId, 'CREATE', 0, { title: 'backup survives restore' }),
    ]);
    assert.equal(created[0].status, 'APPLIED');

    tempDir = await fs.mkdtemp(path.join(os.tmpdir(), 'revetement-pg16-'));
    const dumpFile = path.join(tempDir, 'revetement-backup.dump');
    if (hasPgDump) {
      await execFileAsync('pg_dump', [
        '--format=custom',
        '--no-owner',
        '--no-acl',
        '--file', dumpFile,
        connectionString,
      ]);
    } else {
      const runnerUid = typeof process.getuid === 'function' ? process.getuid() : 1000;
      const runnerGid = typeof process.getgid === 'function' ? process.getgid() : 1000;
      const dockerPg16 = [
        'run', '--rm', '--network', 'host',
        '--user', runnerUid + ':' + runnerGid,
        '--volume', tempDir + ':/backup',
        'postgres:16',
      ];
      await execFileAsync('docker', [
        ...dockerPg16,
        'pg_dump',
        '--format=custom',
        '--no-owner',
        '--no-acl',
        '--file', '/backup/revetement-backup.dump',
        connectionString,
      ]);
    }
    await fs.access(dumpFile);
    if (hasPgDump) {
      await execFileAsync('pg_restore', ['--list', dumpFile]);
    } else {
      const runnerUid = typeof process.getuid === 'function' ? process.getuid() : 1000;
      const runnerGid = typeof process.getgid === 'function' ? process.getgid() : 1000;
      const dockerPg16 = [
        'run', '--rm', '--network', 'host',
        '--user', runnerUid + ':' + runnerGid,
        '--volume', tempDir + ':/backup',
        'postgres:16',
      ];
      await execFileAsync('docker', [...dockerPg16, 'pg_restore', '--list', '/backup/revetement-backup.dump']);
    }

    targetName = 'revetement_restore_' + uid().replaceAll('-', '');
    await admin.query('CREATE DATABASE "' + targetName + '"');
    const targetUrl = new URL(connectionString);
    targetUrl.pathname = '/' + targetName;
    if (hasPgDump) {
      await execFileAsync('pg_restore', [
        '--no-owner',
        '--no-acl',
        '--dbname', targetUrl.toString(),
        dumpFile,
      ]);
    } else {
      const runnerUid = typeof process.getuid === 'function' ? process.getuid() : 1000;
      const runnerGid = typeof process.getgid === 'function' ? process.getgid() : 1000;
      const dockerPg16 = [
        'run', '--rm', '--network', 'host',
        '--user', runnerUid + ':' + runnerGid,
        '--volume', tempDir + ':/backup',
        'postgres:16',
      ];
      await execFileAsync('docker', [
        ...dockerPg16,
        'pg_restore',
        '--no-owner',
        '--no-acl',
        '--dbname', targetUrl.toString(),
        '/backup/revetement-backup.dump',
      ]);
    }

    restored = new pg.Client({ connectionString: targetUrl.toString() });
    await restored.connect();
    const row = await restored.query(
      "SELECT version, payload_json->>'title' AS title FROM public.business_records WHERE company_id=$1 AND entity_type='TASK' AND id=$2",
      [dbOwner.companyId, recordId],
    );
    assert.equal(row.rowCount, 1);
    assert.equal(row.rows[0].title, 'backup survives restore');
    assert.equal(Number(row.rows[0].version), 1);

    const resolver = await restored.query(
      "SELECT to_regprocedure('public.resolve_sync_conflict(uuid,uuid,text)') IS NOT NULL AS present",
    );
    assert.equal(resolver.rows[0].present, true);
    const requestHash = await restored.query(
      "SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='sync_operations' AND column_name='request_hash'",
    );
    assert.equal(requestHash.rowCount, 1);
  } finally {
    if (restored) await restored.end();
    if (adminConnected && targetName) {
      await admin.query(
        'SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname=$1 AND pid<>pg_backend_pid()',
        [targetName],
      );
      await admin.query('DROP DATABASE IF EXISTS "' + targetName + '"');
    }
    if (adminConnected) await admin.end();
    await ctx.close();
    if (tempDir) await fs.rm(tempDir, { recursive: true, force: true });
  }
});
