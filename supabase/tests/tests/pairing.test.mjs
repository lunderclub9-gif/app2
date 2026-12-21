import test from 'node:test';
import assert from 'node:assert/strict';
import { createTestDb, expectSqlError } from '../harness.mjs';

async function setup() {
  const ctx = await createTestDb();
  const owner = await ctx.testDb.createOwner('owner@alpha.dz', 'Alpha SARL', 'Karim');
  return { ...ctx, owner };
}

test('appairage QR : jeton à usage unique, expiration 5 min, adhésion avec le rôle accordé', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const created = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.create_pairing_token($1, $2)', [owner.companyId, 'GESTIONNAIRE'])
    );
    const { id: tokenId, token, expires_at: expiresAt } = created.rows[0];
    assert.equal(token.length, 64);
    assert.ok(expiresAt > Date.now() && expiresAt <= Date.now() + 301000, 'validité 5 minutes');

    // Jeton stocké uniquement haché.
    const stored = await db.query('SELECT token_hash FROM public.pairing_tokens WHERE id = $1', [tokenId]);
    assert.notEqual(stored.rows[0].token_hash, token);

    // Un utilisateur non authentifié (anon) ne peut pas réclamer.
    await expectSqlError(
      () => testDb.asAnon((d) => d.query("SELECT * FROM public.claim_pairing_token($1, 'Phone', 'ANDROID')", [token])),
      /permission denied/i
    );

    // Un nouvel utilisateur authentifié réclame le jeton.
    const phoneUser = await testDb.createAuthUser('phone@alpha.dz');
    const claim = await testDb.asUser(phoneUser, (d) =>
      d.query("SELECT * FROM public.claim_pairing_token($1, 'Phone-1', 'ANDROID')", [token])
    );
    assert.equal(claim.rows[0].company_id, owner.companyId);
    assert.equal(claim.rows[0].granted_role, 'GESTIONNAIRE');
    assert.ok(claim.rows[0].device_id);

    const ws = await testDb.asUser(phoneUser, (d) => d.query('SELECT company_id, role FROM public.get_my_workspaces()'));
    assert.deepEqual(ws.rows, [{ company_id: owner.companyId, role: 'GESTIONNAIRE' }]);

    // Seconde réclamation du même jeton : refusée.
    const phone2 = await testDb.createAuthUser('phone2@alpha.dz');
    await expectSqlError(
      () => testDb.asUser(phone2, (d) => d.query("SELECT * FROM public.claim_pairing_token($1, 'Phone-2', 'ANDROID')", [token])),
      /déjà utilisé|invalide/
    );

    // Jeton expiré.
    const expired = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.create_pairing_token($1, $2)', [owner.companyId, 'LECTEUR'])
    );
    await db.query('UPDATE public.pairing_tokens SET expires_at = $1 WHERE id = $2', [Date.now() - 1, expired.rows[0].id]);
    const late = await testDb.createAuthUser('late@alpha.dz');
    await expectSqlError(
      () => testDb.asUser(late, (d) => d.query("SELECT * FROM public.claim_pairing_token($1, 'Phone-3', 'ANDROID')", [expired.rows[0].token])),
      /expiré/
    );

    // Jeton révoqué.
    const revoked = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.create_pairing_token($1, $2)', [owner.companyId, 'LECTEUR'])
    );
    await testDb.asUser(owner.user, (d) => d.query('SELECT public.revoke_pairing_token($1)', [revoked.rows[0].id]));
    await expectSqlError(
      () => testDb.asUser(late, (d) => d.query("SELECT * FROM public.claim_pairing_token($1, 'Phone-4', 'ANDROID')", [revoked.rows[0].token])),
      /révoqué/
    );

    // Un gestionnaire ne peut pas créer de jeton ; un jeton ne peut pas accorder PROPRIÉTAIRE.
    const managerMember = await testDb.inviteAndJoin(owner, owner.companyId, 'manager@alpha.dz', 'GESTIONNAIRE');
    await expectSqlError(
      () => testDb.asUser(managerMember.user, (d) => d.query('SELECT * FROM public.create_pairing_token($1, $2)', [owner.companyId, 'ADMIN'])),
      /Permission administrateur requise/
    );
    await expectSqlError(
      () => testDb.asUser(owner.user, (d) => d.query('SELECT * FROM public.create_pairing_token($1, $2)', [owner.companyId, 'PROPRIÉTAIRE'])),
      /Rôle d'appairage invalide/
    );

    // Plateforme invalide.
    const valid = await testDb.asUser(owner.user, (d) => d.query('SELECT * FROM public.create_pairing_token($1, $2)', [owner.companyId, 'ADMIN']));
    await expectSqlError(
      () => testDb.asUser(late, (d) => d.query("SELECT * FROM public.claim_pairing_token($1, 'Hack', 'LINUX')", [valid.rows[0].token])),
      /Plateforme invalide/
    );

    // Les jetons ne sont visibles que des administrateurs de l'entreprise.
    const beta = await testDb.createOwner('owner@beta.dz', 'Beta SPA', 'Nadia');
    await testDb.asUser(beta.user, async (d) => {
      assert.equal((await d.query('SELECT * FROM public.pairing_tokens')).rows.length, 0);
      assert.equal((await d.query('SELECT * FROM public.connected_devices')).rows.length, 0);
    });
  } finally {
    await db.close();
  }
});


test('appairage respecte require_device_approval et bloque la synchronisation avant approbation', async () => {
  const { db, testDb, owner } = await setup();
  try {
    await db.query('UPDATE public.companies SET require_device_approval = true WHERE id = $1', [owner.companyId]);

    const created = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.create_pairing_token($1, $2)', [owner.companyId, 'GESTIONNAIRE'])
    );
    const phoneUser = await testDb.createAuthUser('pending-phone@alpha.dz');
    const claim = await testDb.asUser(phoneUser, (d) =>
      d.query("SELECT * FROM public.claim_pairing_token($1, 'Pending Phone', 'ANDROID')", [created.rows[0].token])
    );

    assert.equal(claim.rows[0].approval_status, 'EN_ATTENTE');
    assert.ok(claim.rows[0].device_id);

    // Pending devices must not sync, even though the user has company membership.
    await expectSqlError(
      () => testDb.asUser(phoneUser, (d) =>
        d.query("SELECT public.sync_push($1, $2, '[]'::jsonb)", [owner.companyId, claim.rows[0].device_id])
      ),
      /Appareil non approuvé ou révoqué/
    );

    await expectSqlError(
      () => testDb.asUser(phoneUser, (d) =>
        d.query("SELECT public.sync_pull($1, 0, '', '', 500, $2)", [owner.companyId, claim.rows[0].device_id])
      ),
      /Appareil non approuvé ou révoqué/
    );

    // An owner/admin approves the device; the same device can then sync.
    await testDb.asUser(owner.user, (d) =>
      d.query('SELECT public.set_device_approval($1, true)', [claim.rows[0].device_id])
    );
    const sync = await testDb.asUser(phoneUser, (d) =>
      d.query("SELECT public.sync_push($1, $2, '[]'::jsonb) AS result", [owner.companyId, claim.rows[0].device_id])
    );
    assert.deepEqual(sync.rows[0].result.results, []);
  } finally {
    await db.close();
  }
});


test('la synchronisation refuse un identifiant appareil NULL', async () => {
  const { db, testDb, owner } = await setup();
  try {
    await expectSqlError(
      () => testDb.asUser(owner.user, (d) =>
        d.query("SELECT public.sync_push($1, NULL, '[]'::jsonb)", [owner.companyId])
      ),
      /Identifiant appareil requis/
    );
    await expectSqlError(
      () => testDb.asUser(owner.user, (d) =>
        d.query("SELECT public.sync_pull($1, 0, '', '', 500, NULL)", [owner.companyId])
      ),
      /Identifiant appareil requis/
    );
  } finally {
    await db.close();
  }
});
