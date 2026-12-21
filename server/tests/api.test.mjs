import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { createCompanyGuardServer } from '../src/app.mjs';
import {
  calculateInvoiceTotalsExact,
  decryptPortableBackupV3,
  encryptPortableBackupV3,
  sha256Hex,
} from '../src/crypto.mjs';

async function startTempServer() {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'cg-api-test-'));
  const srv = createCompanyGuardServer({
    dbPath: path.join(tmpDir, 'test.db'),
    uploadDir: path.join(tmpDir, 'uploads'),
    jwtSecret: crypto.randomBytes(32).toString('base64'),
    allowedOrigins: 'https://app.company-guard.local',
    rateLimitMax: 500,
  });
  await new Promise((resolve) => srv.server.listen(0, '127.0.0.1', resolve));
  const { port } = srv.server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  return {
    baseUrl,
    srv,
    cleanup: async () => {
      await srv.close();
      fs.rmSync(tmpDir, { recursive: true, force: true });
    },
  };
}

async function jsonReq(baseUrl, method, route, body = undefined, token = null) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(`${baseUrl}${route}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  return { status: res.status, headers: res.headers, json: text ? JSON.parse(text) : {} };
}

test('health, readiness, one-time setup, login, refresh, logout', async () => {
  const { baseUrl, cleanup } = await startTempServer();
  try {
    const h = await jsonReq(baseUrl, 'GET', '/api/health');
    assert.equal(h.status, 200);
    assert.equal(h.json.status, 'ok');
    assert.equal(h.headers.get('x-content-type-options'), 'nosniff');

    const r = await jsonReq(baseUrl, 'GET', '/api/ready');
    assert.equal(r.status, 200);
    assert.equal(r.json.ready, true);

    // Mot de passe < 8 caractères refusé
    const weak = await jsonReq(baseUrl, 'POST', '/api/auth/setup-owner', {
      companyName: 'Atlas SARL', ownerName: 'Karim', email: 'karim@atlas.dz', password: 'short',
    });
    assert.equal(weak.status, 400);

    // Bootstrap unique OK
    const setup = await jsonReq(baseUrl, 'POST', '/api/auth/setup-owner', {
      companyName: 'Atlas SARL', ownerName: 'Karim', email: 'karim@atlas.dz', password: 'StrongPassword#2026', deviceName: 'PC-Atlas', platform: 'WINDOWS',
    });
    assert.equal(setup.status, 201);
    assert.ok(setup.json.accessToken);
    assert.ok(setup.json.refreshToken);

    // Second bootstrap refusé (409)
    const setup2 = await jsonReq(baseUrl, 'POST', '/api/auth/setup-owner', {
      companyName: 'Autre', ownerName: 'X', email: 'x@autre.dz', password: 'StrongPassword#2026',
    });
    assert.equal(setup2.status, 409);

    // Route protégée sans token refusée (401)
    assert.equal((await jsonReq(baseUrl, 'GET', '/api/auth/me')).status, 401);

    // Login invalide / valide
    assert.equal((await jsonReq(baseUrl, 'POST', '/api/auth/login', { email: 'karim@atlas.dz', password: 'wrong' })).status, 401);
    const login = await jsonReq(baseUrl, 'POST', '/api/auth/login', { email: 'karim@atlas.dz', password: 'StrongPassword#2026', deviceName: 'Android-1', platform: 'ANDROID' });
    assert.equal(login.status, 200);

    // Refresh rotatif
    const ref = await jsonReq(baseUrl, 'POST', '/api/auth/refresh', { refreshToken: login.json.refreshToken });
    assert.equal(ref.status, 200);
    // Ancien refresh révoqué
    assert.equal((await jsonReq(baseUrl, 'POST', '/api/auth/refresh', { refreshToken: login.json.refreshToken })).status, 401);

    // Logout révoque immédiatement le JWT access token
    assert.equal((await jsonReq(baseUrl, 'POST', '/api/auth/logout', {}, ref.json.accessToken)).status, 200);
    assert.equal((await jsonReq(baseUrl, 'GET', '/api/auth/me', undefined, ref.json.accessToken)).status, 401);
  } finally {
    await cleanup();
  }
});

test('atomic single-use QR pairing and device revocation', async () => {
  const { baseUrl, cleanup } = await startTempServer();
  try {
    const setup = await jsonReq(baseUrl, 'POST', '/api/auth/setup-owner', {
      companyName: 'QR SARL', ownerName: 'Nadia', email: 'nadia@qr.dz', password: 'StrongPassword#2026',
    });
    const token = setup.json.accessToken;

    const qr = await jsonReq(baseUrl, 'POST', '/api/pairing/create', { roleToGrant: 'GESTIONNAIRE' }, token);
    assert.equal(qr.status, 201);

    // Première réclamation réussit
    const claim1 = await jsonReq(baseUrl, 'POST', '/api/pairing/claim', { token: qr.json.token, deviceName: 'Phone-1', platform: 'ANDROID' });
    assert.equal(claim1.status, 200);
    assert.equal(claim1.json.companyId, setup.json.user.companyId);

    // Seconde réclamation du même jeton refusée (409)
    const claim2 = await jsonReq(baseUrl, 'POST', '/api/pairing/claim', { token: qr.json.token, deviceName: 'Phone-2', platform: 'ANDROID' });
    assert.equal(claim2.status, 409);

    // Révocation appareil
    const rev = await jsonReq(baseUrl, 'POST', `/api/devices/${claim1.json.deviceId}/revoke`, {}, token);
    assert.equal(rev.status, 200);
    const list = await jsonReq(baseUrl, 'GET', '/api/devices', undefined, token);
    const revokedDev = list.json.devices.find((d) => d.id === claim1.json.deviceId);
    assert.equal(revokedDev.isRevoked, 1);

    // Révocation d'un jeton avant usage
    const qr2 = await jsonReq(baseUrl, 'POST', '/api/pairing/create', {}, token);
    await jsonReq(baseUrl, 'POST', '/api/pairing/revoke', { id: qr2.json.id }, token);
    assert.equal((await jsonReq(baseUrl, 'POST', '/api/pairing/claim', { token: qr2.json.token })).status, 410);
  } finally {
    await cleanup();
  }
});

test('sync push/pull idempotency, conflict detection, tenant isolation and server-side invoice math', async () => {
  const { baseUrl, cleanup } = await startTempServer();
  try {
    const setup = await jsonReq(baseUrl, 'POST', '/api/auth/setup-owner', {
      companyName: 'Sync SARL', ownerName: 'Amine', email: 'amine@sync.dz', password: 'StrongPassword#2026',
    });
    const token = setup.json.accessToken;
    const cid = setup.json.user.companyId;
    const empId = crypto.randomUUID();
    const idempKey = crypto.randomUUID();

    // Rejet isolation multi-société
    const badTenant = await jsonReq(baseUrl, 'POST', '/api/sync/push', { companyId: 'other-company', operations: [] }, token);
    assert.equal(badTenant.status, 403);

    // Push initial -> APPLIED
    const push1 = await jsonReq(baseUrl, 'POST', '/api/sync/push', {
      companyId: cid,
      operations: [{ id: 'ob-1', entityType: 'EMPLOYEE', entityId: empId, operation: 'CREATE', idempotencyKey: idempKey, payload: { fullName: 'Sami', version: 1 } }],
    }, token);
    assert.equal(push1.status, 200);
    assert.equal(push1.json.results[0].status, 'APPLIED');
    assert.equal(push1.json.results[0].idempotencyKey, idempKey);

    // Rejeu même clé d'idempotence -> DUPLICATE
    const pushDup = await jsonReq(baseUrl, 'POST', '/api/sync/push', {
      companyId: cid,
      operations: [{ id: 'ob-1', entityType: 'EMPLOYEE', entityId: empId, operation: 'CREATE', idempotencyKey: idempKey, payload: { fullName: 'Sami', version: 1 } }],
    }, token);
    assert.equal(pushDup.json.results[0].status, 'DUPLICATE');
    assert.equal(pushDup.json.results[0].idempotencyKey, idempKey);

    // Version obsolète avec nouvelle clé -> CONFLICT
    const conflictKey = crypto.randomUUID();
    const pushConflict = await jsonReq(baseUrl, 'POST', '/api/sync/push', {
      companyId: cid,
      operations: [{ id: 'ob-2', entityType: 'EMPLOYEE', entityId: empId, operation: 'UPDATE', idempotencyKey: conflictKey, payload: { fullName: 'Sami Old', version: 1 } }],
    }, token);
    assert.equal(pushConflict.json.results[0].status, 'CONFLICT');
    assert.equal(pushConflict.json.results[0].idempotencyKey, conflictKey);

    // Facture : le serveur recalcule HT / TVA / TTC (ne fait jamais confiance au client)
    const inv = await jsonReq(baseUrl, 'POST', '/api/records/INVOICE', {
      invoiceNumber: 'FA-2026-0001',
      customerName: 'SPA Test',
      subtotalHt: 1000.01,
      discountPercent: 0,
      vatRatePercent: 19,
      vatAmount: 0, // falsifié par le client
      totalTtc: 1,  // falsifié par le client
    }, token);
    assert.equal(inv.status, 201);
    assert.equal(inv.json.record.vatAmount, 190);
    assert.equal(inv.json.record.totalTtc, 1190.01);

    // Pull incrémental
    const pull = await jsonReq(baseUrl, 'GET', `/api/sync/pull?companyId=${cid}&since=0`, undefined, token);
    assert.equal(pull.status, 200);
    assert.equal(pull.json.changes.length, 2);
  } finally {
    await cleanup();
  }
});

test('document upload validates magic bytes, SHA-256 and blocks HTML/executables', async () => {
  const { baseUrl, cleanup } = await startTempServer();
  try {
    const setup = await jsonReq(baseUrl, 'POST', '/api/auth/setup-owner', {
      companyName: 'Docs SARL', ownerName: 'Ali', email: 'ali@docs.dz', password: 'StrongPassword#2026',
    });
    const token = setup.json.accessToken;

    // PDF déguisé / faux magic bytes rejeté
    const badPdf = await jsonReq(baseUrl, 'POST', '/api/documents/upload', {
      fileName: 'malicious.pdf',
      contentBase64: Buffer.from('<script>alert(1)</script>').toString('base64'),
    }, token);
    assert.equal(badPdf.status, 400);

    // Vrai PDF accepté + téléchargeable avec SHA-256 identique
    const pdfBuf = Buffer.from('%PDF-1.7\nContrat valide\n%%EOF', 'utf8');
    const up = await jsonReq(baseUrl, 'POST', '/api/documents/upload', {
      title: 'Contrat signé',
      fileName: '../../contrat.pdf',
      contentBase64: pdfBuf.toString('base64'),
      expectedSha256: sha256Hex(pdfBuf),
    }, token);
    assert.equal(up.status, 201);
    assert.equal(up.json.fileType, 'PDF');

    const dl = await fetch(`${baseUrl}/api/documents/${up.json.id}/download`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    assert.equal(dl.status, 200);
    assert.equal(dl.headers.get('x-sha256'), sha256Hex(pdfBuf));
    const dlBuf = Buffer.from(await dl.arrayBuffer());
    assert.equal(sha256Hex(dlBuf), sha256Hex(pdfBuf));
  } finally {
    await cleanup();
  }
});

test('cross-platform COMPANY_GUARD_ENC_V3 crypto and exact invoice math', () => {
  const exact = calculateInvoiceTotalsExact(1000.01, 7.5, 19);
  assert.equal(exact.discountAmount, 75);
  assert.equal(exact.taxableHt, 925.01);
  assert.equal(exact.vatAmount, 175.75);
  assert.equal(exact.totalTtc, 1100.76);

  const enc = encryptPortableBackupV3('{"format":"COMPANY_GUARD_BACKUP_PAYLOAD_V3","companyName":"Atlas"}', 'BackupSecret#2026', 'cmp-1', 1734700000000);
  const dec = decryptPortableBackupV3(enc, 'BackupSecret#2026');
  assert.equal(dec.companyId, 'cmp-1');
  assert.equal(dec.iterations, 210_000);
  assert.throws(() => decryptPortableBackupV3(enc, 'WrongPassword!'));

  // Falsification AAD (companyId) rejetée par AES-GCM
  const parsed = JSON.parse(enc.toString('utf8'));
  parsed.companyId = 'cmp-evil';
  assert.throws(() => decryptPortableBackupV3(Buffer.from(JSON.stringify(parsed)), 'BackupSecret#2026'));
});
