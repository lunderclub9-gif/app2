import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import {
  MAX_ATTACHMENT_BYTES,
  MIN_PASSWORD_LEN,
  PAIRING_TTL_MS,
  calculateInvoiceTotalsExact,
  generateOpaqueToken,
  hashPassword,
  sha256Hex,
  signJwt,
  validateAttachmentBuffer,
  verifyJwt,
  verifyPassword,
} from './crypto.mjs';
import { openDatabase, writeAudit } from './db.mjs';

const ALLOWED_ENTITY_TYPES = new Set([
  'COMPANY',
  'EMPLOYEE',
  'VEHICLE',
  'EQUIPMENT',
  'CONTRACT',
  'DOCUMENT',
  'TASK',
  'APPOINTMENT',
  'STOCK',
  'INVOICE',
]);

const ROLE_CAN_MANAGE = new Set(['PROPRIÉTAIRE', 'ADMIN']);
const ROLE_CAN_WRITE = new Set(['PROPRIÉTAIRE', 'ADMIN', 'GESTIONNAIRE']);

const REFRESH_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const ACCESS_TTL_SECONDS = 3600;
const MAX_JSON_BODY_BYTES = 2 * 1024 * 1024;
const MAX_UPLOAD_JSON_BYTES = 22 * 1024 * 1024;

function sendJson(res, status, data, originHeader = null, allowedOrigins = []) {
  const body = JSON.stringify(data);
  const headers = {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    'X-Content-Type-Options': 'nosniff',
    'X-Frame-Options': 'DENY',
    'Referrer-Policy': 'no-referrer',
    'Cache-Control': 'no-store',
  };
  if (originHeader && allowedOrigins.includes(originHeader)) {
    headers['Access-Control-Allow-Origin'] = originHeader;
    headers['Vary'] = 'Origin';
    headers['Access-Control-Allow-Headers'] = 'Authorization, Content-Type';
    headers['Access-Control-Allow-Methods'] = 'GET, POST, PUT, DELETE, OPTIONS';
  }
  res.writeHead(status, headers);
  res.end(body);
}

function readJsonBody(req, maxBytes = MAX_JSON_BODY_BYTES) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        reject(Object.assign(new Error('Charge utile trop volumineuse.'), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (total === 0) return resolve({});
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')));
      } catch {
        reject(Object.assign(new Error('JSON invalide.'), { statusCode: 400 }));
      }
    });
    req.on('error', reject);
  });
}

function sanitizeFileName(name) {
  return String(name || 'document').replace(/[^a-zA-Z0-9._-]/g, '_').slice(0, 120);
}

function normalizeEmail(email) {
  return String(email || '').trim().toLowerCase();
}

export function createCompanyGuardServer(options = {}) {
  const dbPath = options.dbPath ?? process.env.DB_PATH ?? './data/company_guard_server.db';
  const uploadDir = path.resolve(options.uploadDir ?? process.env.UPLOAD_DIR ?? './data/uploads');
  fs.mkdirSync(uploadDir, { recursive: true });

  const jwtSecret = options.jwtSecret || process.env.JWT_SECRET || crypto.randomBytes(32).toString('base64');
  const allowedOrigins = (options.allowedOrigins ?? process.env.ALLOWED_ORIGINS ?? '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);
  const trustProxy = options.trustProxy ?? process.env.TRUST_PROXY === 'true';
  const rateLimitMax = options.rateLimitMax ?? 120;
  const rateLimitWindowMs = options.rateLimitWindowMs ?? 60_000;

  const db = openDatabase(dbPath);
  const rateBuckets = new Map();

  function checkRateLimit(key) {
    const now = Date.now();
    let bucket = rateBuckets.get(key);
    if (!bucket || now >= bucket.resetAt) {
      bucket = { count: 0, resetAt: now + rateLimitWindowMs };
      rateBuckets.set(key, bucket);
    }
    bucket.count += 1;
    return bucket.count <= rateLimitMax;
  }

  function clientIp(req) {
    if (trustProxy && typeof req.headers['x-forwarded-for'] === 'string') {
      return req.headers['x-forwarded-for'].split(',')[0].trim();
    }
    return req.socket.remoteAddress || 'unknown';
  }

  function issueSessionTokens(user, deviceId) {
    const refreshToken = generateOpaqueToken(32);
    const refreshHash = sha256Hex(refreshToken);
    const sessionId = crypto.randomUUID();
    const now = Date.now();
    db.prepare(
      'INSERT INTO sessions (id, user_id, company_id, device_id, refresh_token_hash, expires_at, revoked_at, created_at) VALUES (?, ?, ?, ?, ?, ?, NULL, ?)'
    ).run(sessionId, user.id, user.company_id, deviceId, refreshHash, now + REFRESH_TTL_MS, now);

    const accessToken = signJwt({
      sub: user.id,
      companyId: user.company_id,
      role: user.role,
      email: user.email,
      fullName: user.full_name,
      deviceId,
      sid: sessionId,
    }, jwtSecret, ACCESS_TTL_SECONDS);

    return { accessToken, refreshToken, expiresIn: ACCESS_TTL_SECONDS };
  }

  function authenticate(req) {
    const auth = req.headers.authorization || '';
    if (!auth.startsWith('Bearer ')) return null;
    const token = auth.slice(7).trim();
    const claims = verifyJwt(token, jwtSecret);
    if (!claims) return null;

    const session = db.prepare(
      'SELECT revoked_at, expires_at FROM sessions WHERE id = ? AND user_id = ? LIMIT 1'
    ).get(claims.sid, claims.sub);
    if (!session || session.revoked_at !== null || session.expires_at <= Date.now()) return null;

    const user = db.prepare(
      'SELECT id, company_id, full_name, email, role, is_active FROM users WHERE id = ? LIMIT 1'
    ).get(claims.sub);
    if (!user || !user.is_active) return null;

    if (claims.deviceId) {
      const dev = db.prepare(
        'SELECT is_revoked FROM devices WHERE id = ? AND company_id = ? LIMIT 1'
      ).get(claims.deviceId, user.company_id);
      if (dev && dev.is_revoked === 1) return null;
    }

    return { user, deviceId: claims.deviceId, sessionId: claims.sid };
  }

  function applyRecordMutation(companyId, actorName, entityType, entityId, operation, payload) {
    const now = Date.now();
    const normalizedType = String(entityType || '').toUpperCase();
    if (!ALLOWED_ENTITY_TYPES.has(normalizedType)) {
      return { status: 'REJECTED', message: `Type d'entité invalide (${normalizedType}).` };
    }
    if (!entityId || String(entityId).length > 100) {
      return { status: 'REJECTED', message: 'Identifiant entité invalide.' };
    }

    const existing = db.prepare(
      'SELECT version, payload_json, is_deleted FROM business_records WHERE company_id = ? AND entity_type = ? AND id = ? LIMIT 1'
    ).get(companyId, normalizedType, entityId);

    if (operation === 'SOFT_DELETE') {
      const nextVersion = existing ? existing.version + 1 : 1;
      db.prepare(`
        INSERT INTO business_records (company_id, entity_type, id, payload_json, version, is_deleted, deleted_at, updated_at)
        VALUES (?, ?, ?, ?, ?, 1, ?, ?)
        ON CONFLICT(company_id, entity_type, id) DO UPDATE SET
          version = excluded.version, is_deleted = 1, deleted_at = excluded.deleted_at, updated_at = excluded.updated_at
      `).run(companyId, normalizedType, entityId, existing ? existing.payload_json : JSON.stringify(payload || {}), nextVersion, now, now);
      writeAudit(db, companyId, actorName, normalizedType, 'SOFT_DELETE', entityId);
      return { status: 'APPLIED', entityType: normalizedType, entityId, version: nextVersion };
    }

    if (operation === 'RESTORE') {
      if (!existing) return { status: 'REJECTED', message: 'Enregistrement introuvable.' };
      const nextVersion = existing.version + 1;
      db.prepare(
        'UPDATE business_records SET is_deleted = 0, deleted_at = NULL, version = ?, updated_at = ? WHERE company_id = ? AND entity_type = ? AND id = ?'
      ).run(nextVersion, now, companyId, normalizedType, entityId);
      writeAudit(db, companyId, actorName, normalizedType, 'RESTORE', entityId);
      return { status: 'APPLIED', entityType: normalizedType, entityId, version: nextVersion };
    }

    if (operation === 'HARD_DELETE') {
      db.prepare('DELETE FROM business_records WHERE company_id = ? AND entity_type = ? AND id = ?').run(companyId, normalizedType, entityId);
      writeAudit(db, companyId, actorName, normalizedType, 'HARD_DELETE', entityId);
      return { status: 'APPLIED', entityType: normalizedType, entityId, version: existing ? existing.version + 1 : 1 };
    }

    const incomingVersion = Number(payload?.version ?? 1);
    if (existing && Number.isFinite(incomingVersion) && incomingVersion <= existing.version) {
      return {
        status: 'CONFLICT',
        entityType: normalizedType,
        entityId,
        serverVersion: existing.version,
        message: `Conflit de version : serveur v${existing.version}, client v${incomingVersion}.`,
      };
    }

    const finalPayload = { ...(payload || {}), id: entityId, companyId };
    // Recalcul serveur autoritatif pour les factures (ne jamais faire confiance aux totaux client)
    if (normalizedType === 'INVOICE' && finalPayload.subtotalHt !== undefined) {
      try {
        const totals = calculateInvoiceTotalsExact(
          finalPayload.subtotalHt,
          finalPayload.discountPercent ?? 0,
          finalPayload.vatRatePercent ?? 19
        );
        finalPayload.subtotalHt = totals.taxableHt;
        finalPayload.vatAmount = totals.vatAmount;
        finalPayload.totalTtc = totals.totalTtc;
      } catch (err) {
        return { status: 'REJECTED', message: err.message };
      }
    }

    const nextVersion = existing ? existing.version + 1 : Math.max(1, Number.isFinite(incomingVersion) ? incomingVersion : 1);
    finalPayload.version = nextVersion;
    finalPayload.updatedAt = now;

    db.prepare(`
      INSERT INTO business_records (company_id, entity_type, id, payload_json, version, is_deleted, deleted_at, updated_at)
      VALUES (?, ?, ?, ?, ?, 0, NULL, ?)
      ON CONFLICT(company_id, entity_type, id) DO UPDATE SET
        payload_json = excluded.payload_json,
        version = excluded.version,
        is_deleted = 0,
        deleted_at = NULL,
        updated_at = excluded.updated_at
    `).run(companyId, normalizedType, entityId, JSON.stringify(finalPayload), nextVersion, now);

    writeAudit(db, companyId, actorName, normalizedType, operation || 'UPSERT', entityId);
    return { status: 'APPLIED', entityType: normalizedType, entityId, version: nextVersion, record: finalPayload };
  }

  const server = http.createServer(async (req, res) => {
    const origin = typeof req.headers.origin === 'string' ? req.headers.origin : null;
    const reply = (status, data) => sendJson(res, status, data, origin, allowedOrigins);

    if (req.method === 'OPTIONS') {
      return reply(204, {});
    }

    const ip = clientIp(req);
    if (!checkRateLimit(ip)) {
      return reply(429, { error: 'Trop de requêtes. Réessayez dans une minute.' });
    }

    const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const pathname = url.pathname;

    try {
      // --- Health & readiness ---
      if (req.method === 'GET' && (pathname === '/api/health' || pathname === '/auth/v1/health')) {
        return reply(200, { status: 'ok', service: 'company-guard-api', version: '2.0.0', timestamp: Date.now() });
      }
      if (req.method === 'GET' && pathname === '/api/ready') {
        db.prepare('SELECT 1 AS ok').get();
        return reply(200, { ready: true, database: 'sqlite-wal' });
      }

      // --- One-time Owner Bootstrap ---
      if (req.method === 'POST' && pathname === '/api/auth/setup-owner') {
        const existingUsers = db.prepare('SELECT COUNT(*) AS cnt FROM users').get();
        if (existingUsers.cnt > 0) {
          return reply(409, { error: 'Initialisation déjà effectuée. Utilisez /api/auth/login.' });
        }
        const body = await readJsonBody(req);
        const email = normalizeEmail(body.email);
        const password = String(body.password || '');
        const companyName = String(body.companyName || '').trim();
        const ownerName = String(body.ownerName || '').trim();
        if (!companyName || !ownerName || !email.includes('@')) {
          return reply(400, { error: 'Champs société, nom propriétaire et e-mail valides requis.' });
        }
        if (password.length < MIN_PASSWORD_LEN) {
          return reply(400, { error: `Le mot de passe doit contenir au moins ${MIN_PASSWORD_LEN} caractères.` });
        }

        const now = Date.now();
        const companyId = crypto.randomUUID();
        const userId = crypto.randomUUID();
        const deviceId = crypto.randomUUID();
        const { hashBase64, saltStored } = hashPassword(password);

        db.exec('BEGIN IMMEDIATE');
        try {
          db.prepare('INSERT INTO companies (id, name, sector, currency, default_vat_rate, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)')
            .run(companyId, companyName, String(body.sector || 'Services'), String(body.currency || 'DZD'), Number(body.defaultVatRate ?? 19), now, now);
          db.prepare('INSERT INTO users (id, company_id, full_name, email, role, password_hash, password_salt, is_active, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?)')
            .run(userId, companyId, ownerName, email, 'PROPRIÉTAIRE', hashBase64, saltStored, now);
          db.prepare('INSERT INTO devices (id, company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at, created_at) VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)')
            .run(deviceId, companyId, userId, String(body.deviceName || 'Poste Propriétaire'), String(body.platform || 'UNKNOWN'), 'APPROUVÉ', now, now);
          writeAudit(db, companyId, ownerName, 'SÉCURITÉ', 'BOOTSTRAP_OWNER', companyName);
          db.exec('COMMIT');
        } catch (err) {
          db.exec('ROLLBACK');
          throw err;
        }

        const user = db.prepare('SELECT id, company_id, full_name, email, role, is_active FROM users WHERE id = ?').get(userId);
        const tokens = issueSessionTokens(user, deviceId);
        return reply(201, {
          user: { id: user.id, companyId: user.company_id, fullName: user.full_name, email: user.email, role: user.role },
          deviceId,
          ...tokens,
        });
      }

      // --- Login ---
      if (req.method === 'POST' && pathname === '/api/auth/login') {
        const body = await readJsonBody(req);
        const email = normalizeEmail(body.email);
        const password = String(body.password || '');
        const user = db.prepare('SELECT * FROM users WHERE LOWER(email) = ? LIMIT 1').get(email);
        if (!user || !user.is_active || !verifyPassword(password, user.password_hash, user.password_salt)) {
          return reply(401, { error: 'Identifiants invalides.' });
        }
        const now = Date.now();
        let deviceId = body.deviceId ? String(body.deviceId) : null;
        if (deviceId) {
          const dev = db.prepare('SELECT * FROM devices WHERE id = ? AND company_id = ? LIMIT 1').get(deviceId, user.company_id);
          if (dev && dev.is_revoked === 1) return reply(403, { error: 'Appareil révoqué.' });
          if (dev) {
            db.prepare('UPDATE devices SET last_seen_at = ? WHERE id = ?').run(now, deviceId);
          } else {
            deviceId = crypto.randomUUID();
            db.prepare('INSERT INTO devices (id, company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at, created_at) VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)')
              .run(deviceId, user.company_id, user.id, String(body.deviceName || 'Client'), String(body.platform || 'UNKNOWN'), 'APPROUVÉ', now, now);
          }
        } else {
          deviceId = crypto.randomUUID();
          db.prepare('INSERT INTO devices (id, company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at, created_at) VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)')
            .run(deviceId, user.company_id, user.id, String(body.deviceName || 'Client'), String(body.platform || 'UNKNOWN'), 'APPROUVÉ', now, now);
        }
        const tokens = issueSessionTokens(user, deviceId);
        return reply(200, {
          user: { id: user.id, companyId: user.company_id, fullName: user.full_name, email: user.email, role: user.role },
          deviceId,
          ...tokens,
        });
      }

      // --- Refresh token ---
      if (req.method === 'POST' && pathname === '/api/auth/refresh') {
        const body = await readJsonBody(req);
        const refreshToken = String(body.refreshToken || '');
        if (!refreshToken) return reply(400, { error: 'refreshToken requis.' });
        const hash = sha256Hex(refreshToken);
        const session = db.prepare('SELECT * FROM sessions WHERE refresh_token_hash = ? LIMIT 1').get(hash);
        if (!session || session.revoked_at !== null || session.expires_at <= Date.now()) {
          return reply(401, { error: 'Session expirée ou révoquée.' });
        }
        const user = db.prepare('SELECT id, company_id, full_name, email, role, is_active FROM users WHERE id = ? LIMIT 1').get(session.user_id);
        if (!user || !user.is_active) return reply(401, { error: 'Compte inactif.' });

        db.prepare('UPDATE sessions SET revoked_at = ? WHERE id = ?').run(Date.now(), session.id);
        const tokens = issueSessionTokens(user, session.device_id);
        return reply(200, tokens);
      }

      // --- Atomic QR Pairing Claim (public endpoint, single-use token required) ---
      if (req.method === 'POST' && pathname === '/api/pairing/claim') {
        const body = await readJsonBody(req);
        const rawToken = String(body.token || '');
        if (!rawToken) return reply(400, { error: 'Jeton QR requis.' });
        const tokenHash = sha256Hex(rawToken);
        const now = Date.now();
        const deviceId = crypto.randomUUID();
        const deviceName = String(body.deviceName || 'Appareil appairé');
        const platform = String(body.platform || 'ANDROID');

        db.exec('BEGIN IMMEDIATE');
        let claimed;
        try {
          const row = db.prepare('SELECT * FROM pairing_tokens WHERE token_hash = ? LIMIT 1').get(tokenHash);
          if (!row) {
            db.exec('ROLLBACK');
            return reply(404, { error: 'Jeton d’appairage inconnu.' });
          }
          if (row.revoked_at !== null) {
            db.exec('ROLLBACK');
            return reply(410, { error: 'Jeton révoqué.' });
          }
          if (row.consumed_at !== null) {
            db.exec('ROLLBACK');
            return reply(409, { error: 'Jeton déjà utilisé (usage unique).' });
          }
          if (row.expires_at <= now) {
            db.exec('ROLLBACK');
            return reply(410, { error: 'Jeton expiré (validité 5 minutes).' });
          }
          const resUpd = db.prepare(
            'UPDATE pairing_tokens SET consumed_at = ?, consumed_by_device_id = ? WHERE id = ? AND consumed_at IS NULL AND revoked_at IS NULL'
          ).run(now, deviceId, row.id);
          if (resUpd.changes !== 1) {
            db.exec('ROLLBACK');
            return reply(409, { error: 'Jeton déjà consommé.' });
          }

          db.prepare('INSERT INTO devices (id, company_id, user_id, device_name, platform, approval_status, is_revoked, last_seen_at, created_at) VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)')
            .run(deviceId, row.company_id, row.created_by_user_id, deviceName, platform, 'APPROUVÉ', now, now);
          writeAudit(db, row.company_id, deviceName, 'APPAREILS', 'CLAIM_QR_PAIRING', deviceId);
          claimed = row;
          db.exec('COMMIT');
        } catch (err) {
          db.exec('ROLLBACK');
          throw err;
        }

        const owner = db.prepare('SELECT id, company_id, full_name, email, role FROM users WHERE id = ? LIMIT 1').get(claimed.created_by_user_id);
        return reply(200, {
          companyId: claimed.company_id,
          deviceId,
          grantedRole: claimed.role_to_grant,
          message: 'Appareil appairé avec succès (jeton consommé de façon atomique).',
          linkedBy: owner?.full_name || '',
        });
      }

      // === All routes below require valid Bearer authentication ===
      const ctx = authenticate(req);
      if (!ctx) return reply(401, { error: 'Authentification Bearer requise.' });
      const { user, deviceId, sessionId } = ctx;
      const cid = user.company_id;

      if (req.method === 'GET' && pathname === '/api/auth/me') {
        const company = db.prepare('SELECT id, name, sector, currency, default_vat_rate FROM companies WHERE id = ?').get(cid);
        return reply(200, {
          user: { id: user.id, companyId: cid, fullName: user.full_name, email: user.email, role: user.role },
          company,
          deviceId,
        });
      }

      if (req.method === 'POST' && pathname === '/api/auth/logout') {
        db.prepare('UPDATE sessions SET revoked_at = ? WHERE id = ?').run(Date.now(), sessionId);
        return reply(200, { ok: true });
      }

      // --- Create / revoke QR pairing tokens ---
      if (req.method === 'POST' && pathname === '/api/pairing/create') {
        if (!ROLE_CAN_MANAGE.has(user.role)) return reply(403, { error: 'Rôle administrateur requis.' });
        const body = await readJsonBody(req);
        const token = generateOpaqueToken(24);
        const now = Date.now();
        const expiresAt = now + PAIRING_TTL_MS;
        const id = crypto.randomUUID();
        const roleToGrant = ['ADMIN', 'GESTIONNAIRE', 'LECTEUR'].includes(body.roleToGrant) ? body.roleToGrant : 'GESTIONNAIRE';
        db.prepare(
          'INSERT INTO pairing_tokens (id, company_id, created_by_user_id, token_hash, role_to_grant, expires_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)'
        ).run(id, cid, user.id, sha256Hex(token), roleToGrant, expiresAt, now);
        writeAudit(db, cid, user.full_name, 'APPAREILS', 'CREATE_QR_PAIRING', id);
        return reply(201, { id, token, expiresAt, roleToGrant });
      }

      if (req.method === 'POST' && pathname === '/api/pairing/revoke') {
        if (!ROLE_CAN_MANAGE.has(user.role)) return reply(403, { error: 'Rôle administrateur requis.' });
        const body = await readJsonBody(req);
        db.prepare('UPDATE pairing_tokens SET revoked_at = ? WHERE id = ? AND company_id = ?').run(Date.now(), String(body.id || ''), cid);
        return reply(200, { ok: true });
      }

      // --- Devices ---
      if (req.method === 'GET' && pathname === '/api/devices') {
        const devices = db.prepare('SELECT id, company_id AS companyId, user_id AS userId, device_name AS deviceName, platform, approval_status AS approvalStatus, is_revoked AS isRevoked, last_seen_at AS lastSeenAt FROM devices WHERE company_id = ? ORDER BY last_seen_at DESC').all(cid);
        return reply(200, { devices });
      }

      const revokeDevMatch = pathname.match(/^\/api\/devices\/([^/]+)\/revoke$/);
      if (req.method === 'POST' && revokeDevMatch) {
        if (!ROLE_CAN_MANAGE.has(user.role)) return reply(403, { error: 'Rôle administrateur requis.' });
        const targetId = decodeURIComponent(revokeDevMatch[1]);
        db.prepare("UPDATE devices SET is_revoked = 1, approval_status = 'RÉVOQUÉ' WHERE id = ? AND company_id = ?").run(targetId, cid);
        db.prepare('UPDATE sessions SET revoked_at = ? WHERE device_id = ? AND company_id = ?').run(Date.now(), targetId, cid);
        writeAudit(db, cid, user.full_name, 'APPAREILS', 'REVOKE_DEVICE', targetId);
        return reply(200, { ok: true });
      }

      // --- Sync Engine: Push (idempotent + optimistic locking) ---
      if (req.method === 'POST' && pathname === '/api/sync/push') {
        if (!ROLE_CAN_WRITE.has(user.role)) return reply(403, { error: 'Permission écriture requise.' });
        const body = await readJsonBody(req);
        if (body.companyId && body.companyId !== cid) {
          return reply(403, { error: 'Isolation multi-société violée.' });
        }
        const operations = Array.isArray(body.operations) ? body.operations : [];
        const results = [];

        db.exec('BEGIN IMMEDIATE');
        try {
          for (const op of operations) {
            const outboxId = String(op.id || '');
            const idempKey = String(op.idempotencyKey || '');
            if (!idempKey) {
              results.push({ id: outboxId, status: 'REJECTED', message: 'idempotencyKey manquant.' });
              continue;
            }
            const seen = db.prepare(
              'SELECT result_json FROM sync_idempotency WHERE company_id = ? AND idempotency_key = ? LIMIT 1'
            ).get(cid, idempKey);
            if (seen) {
              results.push({ id: outboxId, idempotencyKey: idempKey, status: 'DUPLICATE', message: 'Opération déjà traitée.' });
              continue;
            }
            const outcome = applyRecordMutation(cid, user.full_name, op.entityType, op.entityId, op.operation, op.payload);
            const resultEntry = { id: outboxId, idempotencyKey: idempKey, ...outcome };
            db.prepare('INSERT INTO sync_idempotency (company_id, idempotency_key, result_json, created_at) VALUES (?, ?, ?, ?)')
              .run(cid, idempKey, JSON.stringify(resultEntry), Date.now());
            results.push(resultEntry);
          }
          db.exec('COMMIT');
        } catch (err) {
          db.exec('ROLLBACK');
          throw err;
        }
        return reply(200, { serverTime: Date.now(), results });
      }

      // --- Sync Engine: Pull ---
      if (req.method === 'GET' && pathname === '/api/sync/pull') {
        const reqCompany = url.searchParams.get('companyId');
        if (reqCompany && reqCompany !== cid) {
          return reply(403, { error: 'Isolation multi-société violée.' });
        }
        const since = Number(url.searchParams.get('since') || 0);
        const rows = db.prepare(
          'SELECT entity_type AS entityType, id, payload_json AS payloadJson, version, is_deleted AS isDeleted, deleted_at AS deletedAt, updated_at AS updatedAt FROM business_records WHERE company_id = ? AND updated_at > ? ORDER BY updated_at ASC LIMIT 500'
        ).all(cid, Number.isFinite(since) ? since : 0);
        const changes = rows.map((r) => ({
          entityType: r.entityType,
          id: r.id,
          version: r.version,
          isDeleted: r.isDeleted === 1,
          deletedAt: r.deletedAt,
          updatedAt: r.updatedAt,
          payload: JSON.parse(r.payloadJson),
        }));
        return reply(200, { serverTime: Date.now(), changes });
      }

      // --- Business CRUD endpoints (/api/records/:entityType) ---
      const recMatch = pathname.match(/^\/api\/records\/([A-Za-z_]+)(?:\/([^/]+))?$/);
      if (recMatch) {
        const entityType = recMatch[1].toUpperCase();
        const recordId = recMatch[2] ? decodeURIComponent(recMatch[2]) : null;
        if (!ALLOWED_ENTITY_TYPES.has(entityType)) return reply(404, { error: 'Type de module inconnu.' });

        if (req.method === 'GET') {
          const rows = db.prepare(
            'SELECT id, payload_json, version, is_deleted, updated_at FROM business_records WHERE company_id = ? AND entity_type = ? AND is_deleted = 0 ORDER BY updated_at DESC'
          ).all(cid, entityType);
          return reply(200, { records: rows.map((r) => ({ ...JSON.parse(r.payload_json), id: r.id, version: r.version, updatedAt: r.updated_at })) });
        }
        if (!ROLE_CAN_WRITE.has(user.role)) return reply(403, { error: 'Permission écriture requise.' });

        if (req.method === 'POST' || req.method === 'PUT') {
          const body = await readJsonBody(req);
          const id = recordId || String(body.id || crypto.randomUUID());
          const out = applyRecordMutation(cid, user.full_name, entityType, id, req.method === 'POST' ? 'CREATE' : 'UPDATE', body);
          const status = out.status === 'APPLIED' ? (req.method === 'POST' ? 201 : 200) : out.status === 'CONFLICT' ? 409 : 400;
          return reply(status, out);
        }
        if (req.method === 'DELETE' && recordId) {
          const out = applyRecordMutation(cid, user.full_name, entityType, recordId, 'SOFT_DELETE', {});
          return reply(200, out);
        }
      }

      // --- Document upload / download (magic bytes + SHA-256 + path confinement) ---
      if (req.method === 'POST' && pathname === '/api/documents/upload') {
        if (!ROLE_CAN_WRITE.has(user.role)) return reply(403, { error: 'Permission écriture requise.' });
        const body = await readJsonBody(req, MAX_UPLOAD_JSON_BYTES);
        const fileName = sanitizeFileName(body.fileName);
        const contentB64 = String(body.contentBase64 || '');
        if (!contentB64) return reply(400, { error: 'Contenu base64 requis.' });
        const buf = Buffer.from(contentB64, 'base64');
        if (buf.length > MAX_ATTACHMENT_BYTES) return reply(413, { error: 'Fichier supérieur à 15 Mo.' });
        const check = validateAttachmentBuffer(fileName, buf);
        if (!check.valid) return reply(400, { error: check.error });

        const hash = sha256Hex(buf);
        if (body.expectedSha256 && body.expectedSha256.toLowerCase() !== hash.toLowerCase()) {
          return reply(400, { error: 'Empreinte SHA-256 non conforme.' });
        }

        const companyUploadDir = path.resolve(uploadDir, cid);
        fs.mkdirSync(companyUploadDir, { recursive: true });
        const docId = crypto.randomUUID();
        const destPath = path.resolve(companyUploadDir, `${docId}_${fileName}`);
        if (!destPath.startsWith(companyUploadDir + path.sep)) {
          return reply(400, { error: 'Chemin de destination interdit.' });
        }
        fs.writeFileSync(destPath, buf);
        const now = Date.now();
        db.prepare(
          'INSERT INTO documents (id, company_id, title, file_name, file_type, size_bytes, sha256_hash, storage_path, uploaded_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)'
        ).run(docId, cid, String(body.title || fileName), fileName, check.detectedType, buf.length, hash, destPath, user.full_name, now);
        writeAudit(db, cid, user.full_name, 'DOCUMENTS', 'UPLOAD', fileName);
        return reply(201, { id: docId, fileName, fileType: check.detectedType, sizeBytes: buf.length, sha256Hash: hash });
      }

      const dlMatch = pathname.match(/^\/api\/documents\/([^/]+)\/download$/);
      if (req.method === 'GET' && dlMatch) {
        const docId = decodeURIComponent(dlMatch[1]);
        const doc = db.prepare('SELECT * FROM documents WHERE id = ? AND company_id = ? LIMIT 1').get(docId, cid);
        if (!doc || !fs.existsSync(doc.storage_path)) return reply(404, { error: 'Document introuvable.' });
        const companyUploadDir = path.resolve(uploadDir, cid);
        const resolved = path.resolve(doc.storage_path);
        if (!resolved.startsWith(companyUploadDir + path.sep)) return reply(403, { error: 'Accès interdit.' });
        const data = fs.readFileSync(resolved);
        res.writeHead(200, {
          'Content-Type': 'application/octet-stream',
          'Content-Disposition': `attachment; filename="${sanitizeFileName(doc.file_name)}"`,
          'X-Content-Type-Options': 'nosniff',
          'X-SHA256': doc.sha256_hash,
          'Content-Length': data.length,
        });
        res.end(data);
        return;
      }

      // --- Audit logs ---
      if (req.method === 'GET' && pathname === '/api/audit') {
        const logs = db.prepare('SELECT id, actor_name AS actorName, module, action, target_label AS targetLabel, created_at AS createdAt FROM audit_logs WHERE company_id = ? ORDER BY created_at DESC LIMIT 200').all(cid);
        return reply(200, { logs });
      }

      return reply(404, { error: 'Route API introuvable.' });
    } catch (err) {
      const code = Number(err?.statusCode) || 500;
      return reply(code, { error: code >= 500 ? 'Erreur interne serveur.' : err.message });
    }
  });

  return { server, db, close: () => new Promise((resolve) => server.close(() => { db.close(); resolve(); })) };
}
