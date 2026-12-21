// Harnais de test PostgreSQL réel (PGlite / WASM) pour les migrations Supabase.
// Reproduit le minimum de l'environnement Supabase (rôles, schémas auth et storage)
// puis applique TOUS les fichiers de supabase/migrations dans l'ordre.
// Les migrations elles-mêmes ne créent jamais auth/storage : ce bootstrap est réservé aux tests.

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { PGlite } from '@electric-sql/pglite';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const MIGRATIONS_DIR = path.resolve(__dirname, '..', 'migrations');

const BOOTSTRAP_SQL = `
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anon') THEN CREATE ROLE anon NOLOGIN NOINHERIT; END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'authenticated') THEN CREATE ROLE authenticated NOLOGIN NOINHERIT; END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'service_role') THEN CREATE ROLE service_role NOLOGIN NOINHERIT BYPASSRLS; END IF;
END $$;

CREATE SCHEMA IF NOT EXISTS auth;

CREATE TABLE IF NOT EXISTS auth.users (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  email TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE OR REPLACE FUNCTION auth.jwt() RETURNS JSONB LANGUAGE sql STABLE AS $$
  SELECT COALESCE(NULLIF(current_setting('request.jwt.claims', true), '')::jsonb, '{}'::jsonb);
$$;
CREATE OR REPLACE FUNCTION auth.uid() RETURNS UUID LANGUAGE sql STABLE AS $$
  SELECT CASE
    WHEN COALESCE(auth.jwt()->>'sub', '') ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
      THEN (auth.jwt()->>'sub')::uuid
    ELSE NULL
  END;
$$;
CREATE OR REPLACE FUNCTION auth.email() RETURNS TEXT LANGUAGE sql STABLE AS $$
  SELECT NULLIF(auth.jwt()->>'email', '');
$$;
CREATE OR REPLACE FUNCTION auth.role() RETURNS TEXT LANGUAGE sql STABLE AS $$
  SELECT NULLIF(auth.jwt()->>'role', '');
$$;

GRANT USAGE ON SCHEMA auth TO anon, authenticated, service_role;
GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA auth TO anon, authenticated, service_role;

CREATE SCHEMA IF NOT EXISTS storage;

CREATE TABLE IF NOT EXISTS storage.buckets (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  public BOOLEAN NOT NULL DEFAULT false,
  file_size_limit BIGINT,
  allowed_mime_types TEXT[],
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS storage.objects (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  bucket_id TEXT NOT NULL REFERENCES storage.buckets(id),
  name TEXT NOT NULL,
  owner UUID,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Même comportement que storage.foldername de Supabase : segments de dossier sans le nom du fichier.
CREATE OR REPLACE FUNCTION storage.foldername(p_name TEXT) RETURNS TEXT[] LANGUAGE sql IMMUTABLE AS $$
  SELECT CASE
    WHEN array_length(string_to_array(p_name, '/'), 1) <= 1 THEN '{}'::text[]
    ELSE (string_to_array(p_name, '/'))[1:array_length(string_to_array(p_name, '/'), 1) - 1]
  END;
$$;

ALTER TABLE storage.objects ENABLE ROW LEVEL SECURITY;
GRANT USAGE ON SCHEMA storage TO anon, authenticated, service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON storage.objects TO anon, authenticated;
GRANT SELECT ON storage.buckets TO anon, authenticated;
`;

export function listMigrationFiles() {
  return fs
    .readdirSync(MIGRATIONS_DIR)
    .filter((f) => f.endsWith('.sql'))
    .sort()
    .map((f) => ({ name: f, fullPath: path.join(MIGRATIONS_DIR, f), sql: fs.readFileSync(path.join(MIGRATIONS_DIR, f), 'utf8') }));
}

export class TestDb {
  constructor(db) {
    this.db = db;
  }

  async superuser(sql, params = []) {
    return this.db.query(sql, params);
  }

  async asSuperuser(sql, params = []) {
    return this.db.query(sql, params);
  }

  async execAsSuperuser(sql) {
    await this.db.exec(sql);
  }

  /** Exécute un callback SQL en tant que rôle PostgreSQL donné (RLS appliquée). */
  async asRole(role, claims, fn) {
    await this.db.exec('RESET ROLE');
    await this.db.query("SELECT set_config('request.jwt.claims', $1, false)", [JSON.stringify(claims ?? {})]);
    await this.db.exec(`SET ROLE ${role}`);
    try {
      return await fn(this.db);
    } finally {
      await this.db.exec('RESET ROLE');
      await this.db.query("SELECT set_config('request.jwt.claims', '', false)");
    }
  }

  /** Simule un utilisateur Supabase authentifié (auth.uid() + auth.email()). */
  async asUser(user, fn) {
    return this.asRole('authenticated', { sub: user.id, email: user.email, role: 'authenticated' }, fn);
  }

  async asAnon(fn) {
    return this.asRole('anon', {}, fn);
  }

  async asServiceRole(fn) {
    return this.asRole('service_role', { role: 'service_role' }, fn);
  }

  /** Crée un utilisateur auth.users (équivalent d'une inscription Supabase Auth). */
  async createAuthUser(email) {
    const clean = email.trim().toLowerCase();
    const res = await this.db.query('INSERT INTO auth.users (email) VALUES ($1) RETURNING id', [clean]);
    return { id: res.rows[0].id, email: clean };
  }

  /** Crée un utilisateur et son entreprise via la RPC create_company. */
  async createOwner(email, companyName, ownerName = 'Propriétaire') {
    const user = await this.createAuthUser(email);
    const res = await this.asUser(user, (db) =>
      db.query('SELECT public.create_company($1, $2) AS id', [companyName, ownerName])
    );
    return { user, companyId: res.rows[0].id };
  }

  /** Ajoute un membre via le flux réel invitation + acceptation. */
  async inviteAndJoin(owner, companyId, email, role) {
    const inv = await this.asUser(owner.user, (db) =>
      db.query('SELECT * FROM public.create_invitation($1, $2, $3)', [companyId, email, role])
    );
    const invitee = await this.createAuthUser(email);
    await this.asUser(invitee, (db) => db.query('SELECT public.redeem_invitation($1)', [inv.rows[0].token]));
    return { user: invitee, token: inv.rows[0].token };
  }

  /** Renvoie l'id de company_members pour un utilisateur. */
  async memberId(companyId, userId) {
    const res = await this.db.query(
      'SELECT id FROM public.company_members WHERE company_id = $1 AND user_id = $2',
      [companyId, userId]
    );
    return res.rows[0]?.id;
  }

  async close() {
    await this.db.close();
  }
}

export async function createTestDb({ applyMigrations = true } = {}) {
  const db = new PGlite();
  await db.exec(BOOTSTRAP_SQL);
  const migrations = listMigrationFiles();
  if (applyMigrations) {
    for (const migration of migrations) {
      try {
        await db.exec(migration.sql);
      } catch (err) {
        throw new Error(`Échec de la migration ${migration.name}: ${err.message}`);
      }
    }
  }
  return { db, testDb: new TestDb(db), migrations };
}

/** Vérifie qu'une requête échoue (erreur SQL ou 0 ligne modifiée) pour une violation RLS/RBAC. */
export async function expectSqlError(fn, pattern) {
  let failed = false;
  try {
    await fn();
  } catch (err) {
    failed = true;
    if (pattern && !pattern.test(String(err.message))) {
      throw new Error(`Erreur SQL inattendue : ${err.message} (attendu : ${pattern})`);
    }
  }
  if (!failed) throw new Error('La requête aurait dû être refusée.');
}
