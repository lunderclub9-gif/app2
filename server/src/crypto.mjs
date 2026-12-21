import crypto from 'node:crypto';

export const PBKDF2_ITERATIONS = 210_000;
export const KEY_BYTES = 32;
export const MAX_ATTACHMENT_BYTES = 15 * 1024 * 1024;
export const PAIRING_TTL_MS = 5 * 60 * 1000;
export const MIN_PASSWORD_LEN = 8;

export function sha256Hex(bufferOrString) {
  return crypto.createHash('sha256').update(bufferOrString).digest('hex');
}

export function hashPassword(password) {
  const salt = crypto.randomBytes(16);
  const derived = crypto.pbkdf2Sync(String(password), salt, PBKDF2_ITERATIONS, KEY_BYTES, 'sha256');
  return {
    hashBase64: derived.toString('base64'),
    saltStored: `v2$${PBKDF2_ITERATIONS}$${salt.toString('base64')}`,
  };
}

export function verifyPassword(password, hashBase64, saltStored) {
  if (!password || !hashBase64 || !saltStored) return false;
  let iterations = 100_000;
  let saltB64 = saltStored;
  if (saltStored.startsWith('v2$')) {
    const parts = saltStored.split('$');
    if (parts.length !== 3) return false;
    iterations = Number(parts[1]);
    saltB64 = parts[2];
    if (!Number.isFinite(iterations) || iterations < 100_000 || iterations > 2_000_000) return false;
  }
  const salt = Buffer.from(saltB64, 'base64');
  const expected = Buffer.from(hashBase64, 'base64');
  const actual = crypto.pbkdf2Sync(String(password), salt, iterations, expected.length, 'sha256');
  return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}

function b64UrlEncode(input) {
  return Buffer.from(input).toString('base64url');
}

function b64UrlDecode(input) {
  return Buffer.from(input, 'base64url');
}

export function signJwt(payload, secret, expiresInSeconds = 3600) {
  const nowSec = Math.floor(Date.now() / 1000);
  const header = b64UrlEncode(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const body = b64UrlEncode(JSON.stringify({ ...payload, iat: nowSec, exp: nowSec + expiresInSeconds }));
  const sig = crypto.createHmac('sha256', secret).update(`${header}.${body}`).digest('base64url');
  return `${header}.${body}.${sig}`;
}

export function verifyJwt(token, secret) {
  if (typeof token !== 'string') return null;
  const parts = token.split('.');
  if (parts.length !== 3) return null;
  const [header, body, sig] = parts;
  const expectedSig = crypto.createHmac('sha256', secret).update(`${header}.${body}`).digest('base64url');
  const a = Buffer.from(sig);
  const b = Buffer.from(expectedSig);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  try {
    const parsedHeader = JSON.parse(b64UrlDecode(header).toString('utf8'));
    if (parsedHeader.alg !== 'HS256') return null;
    const payload = JSON.parse(b64UrlDecode(body).toString('utf8'));
    if (typeof payload.exp !== 'number' || payload.exp <= Math.floor(Date.now() / 1000)) return null;
    return payload;
  } catch {
    return null;
  }
}

export function generateOpaqueToken(byteLen = 24) {
  return crypto.randomBytes(byteLen).toString('base64url');
}

/**
 * Calcul décimal exact HT / remise / TVA / TTC en centimes (BigInt) pour éviter les erreurs IEEE 754.
 */
export function calculateInvoiceTotalsExact(subtotalHt, discountPercent = 0, vatRatePercent = 19) {
  const toHundredths = (val) => {
    const n = Number(val);
    if (!Number.isFinite(n) || n < 0) throw new Error('Montant ou taux négatif/invalide.');
    return BigInt(Math.round(n * 100));
  };
  const roundDivHalfUp = (num, den) => {
    return (num + den / 2n) / den;
  };
  const subCents = toHundredths(subtotalHt);
  const discBp = BigInt(Math.min(10000, Math.max(0, Math.round(Number(discountPercent) * 100))));
  const vatBp = BigInt(Math.min(5000, Math.max(0, Math.round(Number(vatRatePercent) * 100))));

  const discountCents = roundDivHalfUp(subCents * discBp, 10000n);
  const taxableCents = subCents - discountCents;
  const vatCents = roundDivHalfUp(taxableCents * vatBp, 10000n);
  const totalCents = taxableCents + vatCents;

  return {
    subtotalHt: Number(subCents) / 100,
    discountAmount: Number(discountCents) / 100,
    taxableHt: Number(taxableCents) / 100,
    vatAmount: Number(vatCents) / 100,
    totalTtc: Number(totalCents) / 100,
  };
}

/**
 * Validation stricte des octets magiques des pièces jointes (rejet exécutables/HTML/SVG).
 */
export function validateAttachmentBuffer(fileName, buffer) {
  if (!buffer || buffer.length === 0) return { valid: false, error: 'Fichier vide.' };
  if (buffer.length > MAX_ATTACHMENT_BYTES) return { valid: false, error: 'Taille supérieure à 15 Mo.' };

  const ext = String(fileName || '').toLowerCase().split('.').pop();
  const allowedExts = new Set(['pdf', 'png', 'jpg', 'jpeg', 'docx', 'xlsx', 'txt', 'csv']);
  if (!allowedExts.has(ext)) return { valid: false, error: `Extension non autorisée (.${ext}).` };

  const startsWith = (bytes) => bytes.every((b, i) => buffer.length > i && buffer[i] === b);
  if (ext === 'pdf' && startsWith([0x25, 0x50, 0x44, 0x46, 0x2d])) return { valid: true, detectedType: 'PDF' };
  if (ext === 'png' && startsWith([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) return { valid: true, detectedType: 'PNG' };
  if ((ext === 'jpg' || ext === 'jpeg') && startsWith([0xff, 0xd8, 0xff])) return { valid: true, detectedType: 'JPEG' };
  if ((ext === 'docx' || ext === 'xlsx') && startsWith([0x50, 0x4b, 0x03, 0x04])) return { valid: true, detectedType: ext.toUpperCase() };
  if (ext === 'txt' || ext === 'csv') {
    const sample = buffer.subarray(0, Math.min(buffer.length, 4096));
    if (sample.includes(0x00)) return { valid: false, error: 'Contenu binaire détecté dans un fichier texte.' };
    const head = sample.toString('utf8').trimStart().toLowerCase();
    if (head.startsWith('<script') || head.startsWith('<!doctype html') || head.startsWith('<svg')) {
      return { valid: false, error: 'Contenu actif HTML/SVG refusé.' };
    }
    return { valid: true, detectedType: ext.toUpperCase() };
  }
  return { valid: false, error: 'Signature binaire incompatible avec l’extension déclarée.' };
}

/**
 * Chiffrement / déchiffrement portable V3 compatible octet par octet avec Android/Windows.
 */
export function encryptPortableBackupV3(plainJson, password, companyId, createdAt) {
  if (!password || password.length < MIN_PASSWORD_LEN) {
    throw new Error(`Mot de passe sauvegarde >= ${MIN_PASSWORD_LEN} caractères requis.`);
  }
  const salt = crypto.randomBytes(16);
  const iv = crypto.randomBytes(12);
  const key = crypto.pbkdf2Sync(password, salt, PBKDF2_ITERATIONS, 32, 'sha256');
  const aad = Buffer.from(`COMPANY_GUARD_ENC_V3|${companyId}|${createdAt}`, 'utf8');
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  cipher.setAAD(aad);
  const ct = Buffer.concat([cipher.update(Buffer.from(plainJson, 'utf8')), cipher.final()]);
  const tag = cipher.getAuthTag();
  const payload = Buffer.concat([ct, tag]);
  return Buffer.from(JSON.stringify({
    format: 'COMPANY_GUARD_ENC_V3',
    formatVersion: 3,
    kdf: 'PBKDF2-HMAC-SHA256',
    iterations: PBKDF2_ITERATIONS,
    cipher: 'AES-256-GCM',
    companyId,
    createdAt,
    saltB64: salt.toString('base64'),
    ivB64: iv.toString('base64'),
    ciphertextB64: payload.toString('base64'),
  }), 'utf8');
}

export function decryptPortableBackupV3(envelopeBytes, password) {
  const env = JSON.parse(Buffer.from(envelopeBytes).toString('utf8'));
  if (env.format !== 'COMPANY_GUARD_ENC_V3' || env.cipher !== 'AES-256-GCM' || env.kdf !== 'PBKDF2-HMAC-SHA256') {
    throw new Error('Format de sauvegarde incompatible.');
  }
  const iterations = Number(env.iterations);
  if (!Number.isFinite(iterations) || iterations < 100_000 || iterations > 2_000_000) {
    throw new Error('Paramètres KDF invalides.');
  }
  const salt = Buffer.from(env.saltB64, 'base64');
  const iv = Buffer.from(env.ivB64, 'base64');
  const raw = Buffer.from(env.ciphertextB64, 'base64');
  if (raw.length < 17) throw new Error('Archive chiffrée tronquée.');
  const ct = raw.subarray(0, raw.length - 16);
  const tag = raw.subarray(raw.length - 16);
  const key = crypto.pbkdf2Sync(password, salt, iterations, 32, 'sha256');
  const aad = Buffer.from(`COMPANY_GUARD_ENC_V3|${env.companyId}|${env.createdAt}`, 'utf8');
  const decipher = crypto.createDecipheriv('aes-256-gcm', key, iv);
  decipher.setAAD(aad);
  decipher.setAuthTag(tag);
  const plain = Buffer.concat([decipher.update(ct), decipher.final()]).toString('utf8');
  return { plainJson: plain, companyId: env.companyId, createdAt: env.createdAt, iterations };
}
