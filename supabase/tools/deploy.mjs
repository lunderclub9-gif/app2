#!/usr/bin/env node
// COMPANY GUARD — outil d'administration Supabase.
//
// 1) Déploiement des migrations (réservé à l'administrateur, jamais embarqué dans les clients) :
//      SUPABASE_DB_URL="postgresql://postgres.<ref>:<mot-de-passe>@<host>:5432/postgres" node deploy.mjs
//    - Lit les fichiers supabase/migrations/*.sql dans l'ordre des noms.
//    - Applique chaque migration dans sa propre transaction.
//    - Enregistre l'historique dans public.schema_migrations (idempotent : une migration déjà
//      enregistrée est ignorée).
//    - Le mot de passe n'est JAMAIS écrit dans un fichier ni affiché.
//
// 2) Vérification en lecture seule (sans aucun secret, clé publishable uniquement) :
//      node deploy.mjs --verify
//    - Vérifie Auth, les tables, les RPC et le bucket Storage attendus.

import { readFile, readdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { existsSync } from 'node:fs';

const CA_CERT_PATH = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'certs', 'prod-ca-2021.crt');

const PROJECT_URL = process.env.SUPABASE_URL || 'https://frmgxhcvtnugbbeubmck.supabase.co';
const PUBLISHABLE_KEY = process.env.SUPABASE_PUBLISHABLE_KEY || 'sb_publishable_olDsfOZGw88ryNGNRnMDKw_49kULGyL';
const MIGRATIONS_DIR = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'migrations');

async function loadCaCert() {
  // Certificat racine Supabase (public, non secret). Utilisé pour valider la chaîne TLS
  // du pooler plutôt que de désactiver la vérification.
  try {
    if (existsSync(CA_CERT_PATH)) {
      return await readFile(CA_CERT_PATH, 'utf8');
    }
  } catch {}
  return null;
}

async function sslConfig(url) {
  if (url.includes('sslmode=disable')) {
    throw new Error('sslmode=disable is not allowed for production deployments.');
  }
  const ca = await loadCaCert();
  if (ca) return { rejectUnauthorized: true, ca };
  // Repli sûr : si le certificat est absent, on refuse plutôt que de désactiver la vérification.
  return { rejectUnauthorized: true };
}

const EXPECTED_TABLES = [
  'profiles', 'companies', 'company_members', 'invitations', 'connected_devices',
  'pairing_tokens', 'documents', 'business_records', 'sync_operations', 'audit_logs',
  'reminder_states', 'sync_conflicts', 'schema_migrations'
];

const EXPECTED_RPCS = [
  'get_my_workspaces', 'create_company', 'create_invitation', 'redeem_invitation',
  'register_device', 'register_document', 'sync_push', 'sync_pull'
];

async function verify() {
  let failures = 0;
  const report = (ok, label, detail = '') => {
    console.log(`${ok ? 'OK  ' : 'FAIL'} ${label}${detail ? ' — ' + detail : ''}`);
    if (!ok) failures++;
  };

  const headers = { apikey: PUBLISHABLE_KEY, Authorization: `Bearer ${PUBLISHABLE_KEY}` };

  // Auth
  try {
    const health = await fetch(`${PROJECT_URL}/auth/v1/health`, { headers });
    report(health.ok, 'Auth /health', `HTTP ${health.status}`);
    const settingsRes = await fetch(`${PROJECT_URL}/auth/v1/settings`, { headers });
    if (settingsRes.ok) {
      const s = await settingsRes.json();
      report(true, 'Auth /settings', `email=${s.external?.email}, mailer_autoconfirm=${s.mailer_autoconfirm}, disable_signup=${s.disable_signup}`);
      if (s.mailer_autoconfirm === false) {
        console.log('     INFO confirmation e-mail active (mailer_autoconfirm=false) : inscription hébergée bloquée sans SMTP.');
      }
    } else {
      report(false, 'Auth /settings', `HTTP ${settingsRes.status}`);
    }
  } catch (e) {
    report(false, 'Auth', e.message);
  }

  // Tables (une table absente renvoie HTTP 404 PGRST205 ; une table protégée par RLS sans JWT renvoie 401/403)
  let tablesReady = 0;
  for (const table of EXPECTED_TABLES) {
    try {
      const res = await fetch(`${PROJECT_URL}/rest/v1/${table}?select=*&limit=1`, { headers });
      const body = await res.text();
      const missing = res.status === 404 || body.includes('PGRST205');
      if (missing) report(false, `Table ${table}`, 'absente (migration non appliquée)');
      else { report(true, `Table ${table}`, `HTTP ${res.status} (RLS/grants actifs)`); tablesReady++; }
    } catch (e) {
      report(false, `Table ${table}`, e.message);
    }
  }

  // RPC (fonction absente => 404 PGRST202 ; existante sans droit anon => 401/403/42501)
  let rpcsReady = 0;
  const rpcPayloads = {
    get_my_workspaces: {},
    create_company: { p_name: 'Vérification' },
    create_invitation: { p_company_id: '00000000-0000-0000-0000-000000000000', p_email: 'verify@example.com' },
    redeem_invitation: { p_token: '0'.repeat(32) },
    register_device: { p_company_id: '00000000-0000-0000-0000-000000000000', p_device_id: '00000000-0000-0000-0000-000000000000', p_device_name: 'verify', p_platform: 'UNKNOWN' },
    register_document: { p_id: '00000000-0000-0000-0000-000000000000', p_company_id: '00000000-0000-0000-0000-000000000000', p_title: 'verify', p_file_name: 'verify.txt', p_file_type: 'TXT', p_size_bytes: 1, p_sha256_hash: '0'.repeat(64), p_storage_path: '00000000-0000-0000-0000-000000000000/verify.txt' },
    sync_push: { p_company_id: '00000000-0000-0000-0000-000000000000', p_device_id: '00000000-0000-0000-0000-000000000000', p_operations: [] },
    sync_pull: { p_company_id: '00000000-0000-0000-0000-000000000000' }
  };
  for (const fn of EXPECTED_RPCS) {
    try {
      const payload = rpcPayloads[fn] || {};
      const res = await fetch(`${PROJECT_URL}/rest/v1/rpc/${fn}`, {
        method: 'POST', headers: { ...headers, 'Content-Type': 'application/json' }, body: JSON.stringify(payload)
      });
      const body = await res.text();
      const missing = res.status === 404 && body.includes('PGRST202');
      if (missing) report(false, `RPC ${fn}`, 'absente (PostgREST cache)');
      else { report(true, `RPC ${fn}`, `HTTP ${res.status}`); rpcsReady++; }
    } catch (e) {
      report(false, `RPC ${fn}`, e.message);
    }
  }

  // Vérification directe en base si SUPABASE_DB_URL est disponible
  const dbUrl = process.env.SUPABASE_DB_URL || process.env.DATABASE_URL;
  if (dbUrl) {
    try {
      const pg = (await import('pg')).default;
      const client = new pg.Client({ connectionString: dbUrl, ssl: await sslConfig(dbUrl) });
      await client.connect();
      const r = await client.query(`SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname=ANY($1)`, [EXPECTED_RPCS]);
      const dbFns = r.rows.map(x => x.proname);
      console.log(`\n  Vérification directe DB : ${dbFns.length}/${EXPECTED_RPCS.length} RPC présentes en base (${dbFns.join(', ')})`);
      const missingInDb = EXPECTED_RPCS.filter(f => !dbFns.includes(f));
      if (missingInDb.length > 0) {
        console.log(`  ⚠ RPC manquantes en base : ${missingInDb.join(', ')}`);
      } else {
        console.log('  ✓ Toutes les RPC existent en base de données.');
      }
      await client.end();
    } catch (e) {
      console.log(`  INFO vérification DB directe impossible : ${e.message}`);
    }
  }

  // Storage : information seulement (la clé publishable ne permet pas de lister un bucket privé).
  try {
    const res = await fetch(`${PROJECT_URL}/storage/v1/object/list/company-documents`, {
      method: 'POST', headers: { ...headers, 'Content-Type': 'application/json' }, body: JSON.stringify({ prefix: '', limit: 1 })
    });
    const text = await res.text();
    console.log(`INFO Storage /object/list/company-documents — HTTP ${res.status} ${text.slice(0, 80)}`);
    console.log('     Le bucket et ses politiques sont créés par la migration 20261221000400_storage_policies.sql.');
  } catch (e) {
    console.log(`INFO Storage — ${e.message}`);
  }

  console.log(`\nRésumé vérification : ${tablesReady}/${EXPECTED_TABLES.length} tables, ${rpcsReady}/${EXPECTED_RPCS.length} RPC.`);
  if (failures > 0) {
    console.log('Le schéma hébergé est incomplet. Un administrateur doit définir le secret projet SUPABASE_DB_URL puis exécuter :');
    console.log('  npm --prefix supabase/tools run deploy');
    process.exitCode = 1;
  } else {
    console.log('Schéma hébergé vérifié.');
  }
}

async function deploy() {
  const url = process.env.SUPABASE_DB_URL || process.env.DATABASE_URL;
  if (!url) {
    console.error('SUPABASE_DB_URL manquant. Définissez-le comme secret de projet (jamais dans un fichier ni dans le chat),');
    console.error('ex. : postgresql://postgres.<ref>:<mot-de-passe>@<host>:5432/postgres?sslmode=require');
    process.exit(2);
  }
  let pg;
  try {
    pg = (await import('pg')).default;
  } catch {
    console.error('Dépendance "pg" absente. Exécutez : npm --prefix supabase/tools install');
    process.exit(2);
  }
  const files = (await readdir(MIGRATIONS_DIR)).filter(f => f.endsWith('.sql')).sort();
  if (files.length === 0) {
    console.error('Aucune migration trouvée dans supabase/migrations.');
    process.exit(2);
  }
  const client = new pg.Client({
    connectionString: url,
    ssl: await sslConfig(url)
  });
  await client.connect();
  try {
    await client.query(`CREATE TABLE IF NOT EXISTS public.schema_migrations (
      name TEXT PRIMARY KEY,
      applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
    )`);
    for (const file of files) {
      const applied = await client.query('SELECT 1 FROM public.schema_migrations WHERE name = $1', [file]);
      if (applied.rowCount > 0) {
        console.log(`SKIP ${file} (déjà appliquée)`);
        continue;
      }
      const sql = await readFile(path.join(MIGRATIONS_DIR, file), 'utf8');
      console.log(`APPLY ${file} …`);
      try {
        await client.query('BEGIN');
        await client.query(sql);
        await client.query('INSERT INTO public.schema_migrations (name) VALUES ($1)', [file]);
        await client.query('COMMIT');
        console.log(`OK    ${file}`);
      } catch (e) {
        await client.query('ROLLBACK');
        console.error(`ÉCHEC ${file} : ${e.message}`);
        process.exitCode = 1;
        return;
      }
    }
    await client.query("NOTIFY pgrst, 'reload schema'");
    await client.query("NOTIFY pgrst, 'reload config'");
    // Vérifier que les fonctions RPC existent dans la base
    const rpcCheck = await client.query(`
      SELECT p.proname FROM pg_proc p
      JOIN pg_namespace n ON n.oid = p.pronamespace
      WHERE n.nspname = 'public'
        AND p.proname IN ('get_my_workspaces', 'create_company', 'create_invitation', 'redeem_invitation',
                          'register_device', 'register_document', 'sync_push', 'sync_pull')
      ORDER BY p.proname
    `);
    console.log('RPC dans la base : ' + rpcCheck.rows.map(r => r.proname).join(', '));
    console.log('Migrations terminées. Schéma PostgREST rechargé.');
  } finally {
    await client.end();
  }
}

if (process.argv.includes('--verify')) await verify();
else await deploy();
