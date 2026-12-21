// Native PostgreSQL integration harness. Each fixture owns a fresh database so tests
// run against PostgreSQL itself (not a PGlite compatibility layer).
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import pg from 'pg';

const { Client } = pg;
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const MIGRATIONS_DIR = path.resolve(__dirname, '..', 'migrations');
const DATABASE_URL = process.env.TEST_DATABASE_URL;

const BOOTSTRAP_SQL = [
  'CREATE EXTENSION IF NOT EXISTS pgcrypto;',
  'DO $$',
  'BEGIN',
  "  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anon') THEN CREATE ROLE anon NOLOGIN NOINHERIT; END IF;",
  "  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'authenticated') THEN CREATE ROLE authenticated NOLOGIN NOINHERIT; END IF;",
  "  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'service_role') THEN CREATE ROLE service_role NOLOGIN NOINHERIT BYPASSRLS; END IF;",
  'END $$;',
  'CREATE SCHEMA IF NOT EXISTS auth;',
  'CREATE TABLE IF NOT EXISTS auth.users (id UUID PRIMARY KEY DEFAULT gen_random_uuid(), email TEXT NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now());',
  "CREATE OR REPLACE FUNCTION auth.jwt() RETURNS JSONB LANGUAGE sql STABLE AS $$ SELECT COALESCE(NULLIF(current_setting('request.jwt.claims', true), '')::jsonb, '{}'::jsonb); $$;",
  "CREATE OR REPLACE FUNCTION auth.uid() RETURNS UUID LANGUAGE sql STABLE AS $$ SELECT CASE WHEN COALESCE(auth.jwt()->>'sub', '') ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN (auth.jwt()->>'sub')::uuid ELSE NULL END; $$;",
  "CREATE OR REPLACE FUNCTION auth.email() RETURNS TEXT LANGUAGE sql STABLE AS $$ SELECT NULLIF(auth.jwt()->>'email', ''); $$;",
  "CREATE OR REPLACE FUNCTION auth.role() RETURNS TEXT LANGUAGE sql STABLE AS $$ SELECT NULLIF(auth.jwt()->>'role', ''); $$;",
  'GRANT USAGE ON SCHEMA auth TO anon, authenticated, service_role;',
  'GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA auth TO anon, authenticated, service_role;',
  'CREATE SCHEMA IF NOT EXISTS storage;',
  'CREATE TABLE IF NOT EXISTS storage.buckets (id TEXT PRIMARY KEY, name TEXT NOT NULL, public BOOLEAN NOT NULL DEFAULT false, file_size_limit BIGINT, allowed_mime_types TEXT[], created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now());',
  'CREATE TABLE IF NOT EXISTS storage.objects (id UUID PRIMARY KEY DEFAULT gen_random_uuid(), bucket_id TEXT NOT NULL REFERENCES storage.buckets(id), name TEXT NOT NULL, owner UUID, created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now());',
  "CREATE OR REPLACE FUNCTION storage.foldername(p_name TEXT) RETURNS TEXT[] LANGUAGE sql IMMUTABLE AS $$ SELECT CASE WHEN array_length(string_to_array(p_name, '/'), 1) <= 1 THEN '{}'::text[] ELSE (string_to_array(p_name, '/'))[1:array_length(string_to_array(p_name, '/'), 1) - 1] END; $$;",
  'ALTER TABLE storage.objects ENABLE ROW LEVEL SECURITY;',
  'GRANT USAGE ON SCHEMA storage TO anon, authenticated, service_role;',
  'GRANT SELECT, INSERT, UPDATE, DELETE ON storage.objects TO anon, authenticated;',
  'GRANT SELECT ON storage.buckets TO anon, authenticated;'
].join('\n');

export function listMigrationFiles() {
  return fs.readdirSync(MIGRATIONS_DIR)
    .filter((file) => file.endsWith('.sql'))
    .sort()
    .map((name) => ({
      name,
      fullPath: path.join(MIGRATIONS_DIR, name),
      sql: fs.readFileSync(path.join(MIGRATIONS_DIR, name), 'utf8'),
    }));
}

class SqlClient {
  constructor(client, onClose = null) {
    this.client = client;
    this.onClose = onClose;
    this.closed = false;
  }
  async query(sql, params = []) {
    const result = await this.client.query(sql, params);
    // Preserve pg's native rowCount while supporting legacy test assertions
    // written against the former PGlite adapter's affectedRows property.
    return { ...result, affectedRows: result.rowCount };
  }
  exec(sql) { return this.query(sql); }
  async close() {
    if (this.closed) return;
    this.closed = true;
    await this.client.end();
    if (this.onClose) await this.onClose();
  }
}

class TestDb {
  constructor(connectionString) {
    this.connectionString = connectionString;
    this.db = null;
  }
  async close() {
    if (this.db) await this.db.close();
  }

  async asRole(role, claims, fn) {
    if (!['anon', 'authenticated', 'service_role'].includes(role)) {
      throw new Error('Unsupported test role: ' + role);
    }
    const client = new Client({ connectionString: this.connectionString });
    await client.connect();
    try {
      await client.query("SELECT set_config('request.jwt.claims', $1, false)", [JSON.stringify(claims ?? {})]);
      await client.query('SET ROLE ' + role);
      return await fn(new SqlClient(client));
    } finally {
      try { await client.query('RESET ROLE'); } catch {}
      try { await client.query("SELECT set_config('request.jwt.claims', '', false)"); } catch {}
      await client.end();
    }
  }

  asUser(user, fn) {
    return this.asRole('authenticated', {
      sub: user.id, email: user.email, role: 'authenticated',
    }, fn);
  }
  asAnon(fn) { return this.asRole('anon', {}, fn); }
  asServiceRole(fn) { return this.asRole('service_role', { role: 'service_role' }, fn); }
  async memberId(companyId, userId) {
    const result = await this.asServiceRole((db) =>
      db.query(
        'SELECT id FROM public.company_members WHERE company_id = $1 AND user_id = $2',
        [companyId, userId],
      )
    );
    if (!result.rows[0]) {
      throw new Error('Company membership not found for the requested user.');
    }
    return result.rows[0].id;
  }

  async asSuperuser(work) {
    const client = new Client({ connectionString: this.connectionString });
    await client.connect();
    try {
      const db = new SqlClient(client);
      return typeof work === 'function' ? await work(db) : await db.query(work);
    } finally {
      await client.end();
    }
  }

  async createAuthUser(email) {
    const clean = email.trim().toLowerCase();
    const client = new Client({ connectionString: this.connectionString });
    await client.connect();
    try {
      const result = await client.query('INSERT INTO auth.users (email) VALUES ($1) RETURNING id', [clean]);
      return { id: result.rows[0].id, email: clean };
    } finally {
      await client.end();
    }
  }

  async createOwner(email, companyName, ownerName = 'Propriétaire') {
    const user = await this.createAuthUser(email);
    const result = await this.asUser(user, (db) =>
      db.query('SELECT public.create_company($1, $2) AS id', [companyName, ownerName])
    );
    return { user, companyId: result.rows[0].id };
  }

  async inviteAndJoin(owner, companyId, email, role) {
    const invitation = await this.asUser(owner.user, (db) =>
      db.query('SELECT * FROM public.create_invitation($1, $2, $3)', [companyId, email, role])
    );
    const invitee = await this.createAuthUser(email);
    await this.asUser(invitee, (db) =>
      db.query('SELECT public.redeem_invitation($1)', [invitation.rows[0].token])
    );
    return { user: invitee, token: invitation.rows[0].token };
  }
}

export async function createTestDb({ applyMigrations = true, migrationLimit = Infinity } = {}) {
  if (!DATABASE_URL) throw new Error('TEST_DATABASE_URL is required for isolated PostgreSQL 16 tests.');
  const admin = new Client({ connectionString: DATABASE_URL });
  await admin.connect();
  const databaseName = 'revetement_' + crypto.randomUUID().replaceAll('-', '');
  const quotedName = '"' + databaseName + '"';
  let testClient;
  let connectionString;
  try {
    await admin.query('CREATE DATABASE ' + quotedName);
    const parsed = new URL(DATABASE_URL);
    parsed.pathname = '/' + databaseName;
    connectionString = parsed.toString();
    testClient = new Client({ connectionString });
    await testClient.connect();
    await testClient.query(BOOTSTRAP_SQL);

    const migrations = listMigrationFiles();
    if (applyMigrations) {
      for (const migration of migrations.slice(0, migrationLimit)) {
        try {
          await testClient.query(migration.sql);
        } catch (error) {
          throw new Error('Migration ' + migration.name + ' failed on PostgreSQL 16: ' + error.message, { cause: error });
        }
      }
    }
    await testClient.end();
    testClient = null;
    await admin.end();

    const dbClient = new Client({ connectionString });
    await dbClient.connect();
    let closed = false;
    const cleanupDatabase = async () => {
      if (closed) return;
      closed = true;
      const cleanup = new Client({ connectionString: DATABASE_URL });
      await cleanup.connect();
      try {
        await cleanup.query(
          'SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = $1 AND pid <> pg_backend_pid()',
          [databaseName],
        );
        await cleanup.query('DROP DATABASE ' + quotedName);
      } finally {
        await cleanup.end();
      }
    };
    const db = new SqlClient(dbClient, cleanupDatabase);
    const testDb = new TestDb(connectionString);
    testDb.db = db;
    return {
      db, testDb, migrations, databaseName, connectionString,
      async close() { await db.close(); },
    };
  } catch (error) {
    if (testClient) { try { await testClient.end(); } catch {} }
    try {
      await admin.query(
        'SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = $1 AND pid <> pg_backend_pid()',
        [databaseName],
      );
    } catch {}
    try { await admin.query('DROP DATABASE IF EXISTS ' + quotedName); } catch {}
    try { await admin.end(); } catch {}
    throw error;
  }
}

export async function expectSqlError(fn, pattern) {
  let failed = false;
  try {
    await fn();
  } catch (error) {
    failed = true;
    if (pattern && !pattern.test(String(error.message))) {
      throw new Error('Unexpected SQL error: ' + error.message + '; expected ' + pattern);
    }
  }
  if (!failed) throw new Error('Expected SQL operation to be rejected.');
}
