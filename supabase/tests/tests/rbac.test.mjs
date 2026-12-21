import test from 'node:test';
import assert from 'node:assert/strict';
import { createTestDb, expectSqlError } from '../harness.mjs';

async function setup() {
  const ctx = await createTestDb();
  const owner = await ctx.testDb.createOwner('owner@alpha.dz', 'Alpha SARL', 'Karim');
  return { ...ctx, owner };
}

test('invitation : acceptation par le bon e-mail, rôle accordé, réutilisation/expiration/révocation refusées', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const inv = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [owner.companyId, 'Sami@Alpha.DZ', 'GESTIONNAIRE'])
    );
    assert.equal(inv.rows.length, 1);
    const token = inv.rows[0].token;
    assert.equal(token.length, 64);
    // Le jeton n'est stocké que haché.
    const stored = await db.query('SELECT token_hash, email FROM public.invitations WHERE id = $1', [inv.rows[0].id]);
    assert.notEqual(stored.rows[0].token_hash, token);
    assert.equal(stored.rows[0].token_hash.length, 64);
    assert.equal(stored.rows[0].email, 'sami@alpha.dz');

    // Mauvais e-mail authentifié : refus.
    const wrong = await testDb.createAuthUser('intrus@other.dz');
    await expectSqlError(
      () => testDb.asUser(wrong, (d) => d.query('SELECT public.redeem_invitation($1)', [token])),
      /ne correspond pas/
    );

    // Bon e-mail : acceptation.
    const invited = await testDb.createAuthUser('sami@alpha.dz');
    const redeemed = await testDb.asUser(invited, (d) => d.query('SELECT public.redeem_invitation($1) AS cid', [token]));
    assert.equal(redeemed.rows[0].cid, owner.companyId);

    const ws = await testDb.asUser(invited, (d) => d.query('SELECT company_id, role FROM public.get_my_workspaces()'));
    assert.deepEqual(ws.rows, [{ company_id: owner.companyId, role: 'GESTIONNAIRE' }]);

    // Réutilisation : refus.
    await expectSqlError(
      () => testDb.asUser(invited, (d) => d.query('SELECT public.redeem_invitation($1)', [token])),
      /déjà utilisée/
    );

    // Invitation expirée.
    const inv2 = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [owner.companyId, 'late@alpha.dz', 'LECTEUR'])
    );
    await db.query('UPDATE public.invitations SET expires_at = $1 WHERE id = $2', [Date.now() - 1000, inv2.rows[0].id]);
    const late = await testDb.createAuthUser('late@alpha.dz');
    await expectSqlError(
      () => testDb.asUser(late, (d) => d.query('SELECT public.redeem_invitation($1)', [inv2.rows[0].token])),
      /expirée/
    );

    // Invitation révoquée.
    const inv3 = await testDb.asUser(owner.user, (d) =>
      d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [owner.companyId, 'revoked@alpha.dz', 'LECTEUR'])
    );
    await testDb.asUser(owner.user, (d) => d.query('SELECT public.revoke_invitation($1)', [inv3.rows[0].id]));
    const revoked = await testDb.createAuthUser('revoked@alpha.dz');
    await expectSqlError(
      () => testDb.asUser(revoked, (d) => d.query('SELECT public.redeem_invitation($1)', [inv3.rows[0].token])),
      /révoquée/
    );
  } finally {
    await db.close();
  }
});

test('rôles : LECTEUR lecture seule, GESTIONNAIRE écrit sans administrer, ADMIN gère sans toucher aux propriétaires', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const viewer = await testDb.inviteAndJoin(owner, owner.companyId, 'viewer@alpha.dz', 'LECTEUR');
    const manager = await testDb.inviteAndJoin(owner, owner.companyId, 'manager@alpha.dz', 'GESTIONNAIRE');
    const admin = await testDb.inviteAndJoin(owner, owner.companyId, 'admin@alpha.dz', 'ADMIN');

    // --- LECTEUR ---
    await testDb.asUser(viewer.user, async (d) => {
      assert.equal((await d.query('SELECT * FROM public.business_records')).rows.length, 0);
      await expectSqlError(
        () => d.query('SELECT public.sync_push($1, null, $2::jsonb)', [owner.companyId, '[]']),
        /Permission écriture requise/
      );
      await expectSqlError(
        () => d.query("INSERT INTO public.business_records (company_id, entity_type, id) VALUES ($1, 'TASK', 't1')", [owner.companyId]),
        /permission denied|row-level security/i
      );
      await expectSqlError(
        () => d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [owner.companyId, 'x@alpha.dz', 'LECTEUR']),
        /Permission administrateur requise/
      );
    });

    const mgrDevice = await testDb.asUser(manager.user, async (d) => {
      const r = await d.query('SELECT * FROM public.register_device($1, NULL, $2, $3)', [owner.companyId, 'PC-Mgr', 'WINDOWS']);
      return r.rows[0].device_id;
    });
    // --- GESTIONNAIRE ---
    await testDb.asUser(manager.user, async (d) => {
      const push = await d.query('SELECT public.sync_push($1, $2, $3::jsonb) AS r', [
        owner.companyId,
        mgrDevice,
        JSON.stringify([{ id: 'm1', idempotencyKey: 'mgr-k1', entityType: 'TASK', entityId: 'task-1', operation: 'CREATE', baseVersion: 0, payload: { title: 'Tâche', version: 1 } }]),
      ]);
      assert.equal(push.rows[0].r.results[0].status, 'APPLIED');
      // Lecture OK.
      assert.equal((await d.query('SELECT count(*)::int AS n FROM public.business_records')).rows[0].n, 1);
      // Pas d'administration.
      await expectSqlError(
        () => d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [owner.companyId, 'x@alpha.dz', 'LECTEUR']),
        /Permission administrateur requise/
      );
      await expectSqlError(
        () => d.query("SELECT public.update_company_settings($1, 'Nouveau nom')", [owner.companyId]),
        /Permission administrateur requise/
      );
      // Les écritures directes sont réservées à la RPC sync_push.
      await expectSqlError(
        () => d.query('DELETE FROM public.business_records WHERE id = $1', ['task-1']),
        /permission denied|row-level security/i
      );
    });

    // --- ADMIN ---
    await testDb.asUser(admin.user, async (d) => {
      // Peut inviter et gérer les rôles subalternes.
      const inv = await d.query('SELECT * FROM public.create_invitation($1, $2, $3)', [owner.companyId, 'new2@alpha.dz', 'LECTEUR']);
      assert.equal(inv.rows.length, 1);
      const viewerMember = await testDb.memberId(owner.companyId, viewer.user.id);
      await d.query('SELECT public.set_member_role($1, $2)', [viewerMember, 'GESTIONNAIRE']);
      // Ne peut pas nommer ADMIN ni PROPRIÉTAIRE.
      for (const role of ['ADMIN', 'PROPRIÉTAIRE']) {
        await expectSqlError(
          () => d.query('SELECT public.set_member_role($1, $2)', [viewerMember, role]),
          /Seul le propriétaire/
        );
      }
      // Ne peut pas rétrograder ni retirer le propriétaire.
      const ownerMember = await testDb.memberId(owner.companyId, owner.user.id);
      await expectSqlError(
        () => d.query('SELECT public.set_member_role($1, $2)', [ownerMember, 'ADMIN']),
        /Seul le propriétaire/
      );
      await expectSqlError(
        () => d.query('SELECT public.remove_member($1)', [ownerMember]),
        /Seul le propriétaire/
      );
      // Peut modifier les paramètres de l'entreprise.
      await d.query("SELECT public.update_company_settings($1, NULL, NULL, NULL, 20)", [owner.companyId]);
      // Aucune écriture directe sur company_members.
      const direct = await d.query("UPDATE public.company_members SET role = 'LECTEUR' WHERE user_id = $1", [manager.user.id]);
      assert.equal(direct.affectedRows, 0);
    });

    const company = await db.query('SELECT default_vat_rate FROM public.companies WHERE id = $1', [owner.companyId]);
    assert.equal(Number(company.rows[0].default_vat_rate), 20);
  } finally {
    await db.close();
  }
});

test('propriétaire : promotion, protection du dernier propriétaire, retrait d’un membre', async () => {
  const { db, testDb, owner } = await setup();
  try {
    const manager = await testDb.inviteAndJoin(owner, owner.companyId, 'manager@alpha.dz', 'GESTIONNAIRE');
    const viewer = await testDb.inviteAndJoin(owner, owner.companyId, 'viewer@alpha.dz', 'LECTEUR');

    const ownerMember = await testDb.memberId(owner.companyId, owner.user.id);
    const managerMember = await testDb.memberId(owner.companyId, manager.user.id);
    const viewerMember = await testDb.memberId(owner.companyId, viewer.user.id);

    // Dernier propriétaire : ni rétrogradation ni retrait.
    await testDb.asUser(owner.user, async (d) => {
      await expectSqlError(
        () => d.query('SELECT public.set_member_role($1, $2)', [ownerMember, 'ADMIN']),
        /dernier propriétaire/
      );
      await expectSqlError(
        () => d.query('SELECT public.remove_member($1)', [ownerMember]),
        /dernier propriétaire/
      );
      // Promotion d'un second propriétaire.
      await d.query('SELECT public.set_member_role($1, $2)', [managerMember, 'PROPRIÉTAIRE']);
    });

    // Le nouveau propriétaire peut rétrograder l'ancien.
    await testDb.asUser(manager.user, (d) => d.query('SELECT public.set_member_role($1, $2)', [ownerMember, 'ADMIN']));
    const roles = await db.query(
      'SELECT user_id, role, is_active FROM public.company_members WHERE company_id = $1 ORDER BY role',
      [owner.companyId]
    );
    assert.equal(roles.rows.find((r) => r.user_id === owner.user.id).role, 'ADMIN');
    assert.equal(roles.rows.find((r) => r.user_id === manager.user.id).role, 'PROPRIÉTAIRE');

    // Retrait du lecteur : accès perdu immédiatement.
    await testDb.asUser(viewer.user, async (d) => {
      assert.equal((await d.query('SELECT * FROM public.business_records')).rows.length, 0);
      await expectSqlError(
        () => d.query("SELECT public.sync_push($1, null, '[]')", [owner.companyId]),
        /Permission écriture requise/
      );
    });
    await testDb.asUser(manager.user, (d) => d.query('SELECT public.remove_member($1)', [viewerMember]));
    await testDb.asUser(viewer.user, async (d) => {
      await expectSqlError(
        () => d.query("SELECT public.sync_push($1, null, '[]')", [owner.companyId]),
        /Permission écriture requise/
      );
      assert.equal((await d.query('SELECT * FROM public.company_members WHERE user_id = $1', [viewer.user.id])).rows.length, 0);
      assert.equal((await d.query('SELECT * FROM public.get_my_workspaces()')).rows.length, 0);
    });
  } finally {
    await db.close();
  }
});
