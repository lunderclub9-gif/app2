using System.IO;
using CompanyGuard.Desktop.Models;
using CompanyGuard.Desktop.Services;
using Xunit;

namespace CompanyGuard.Tests;

public sealed class CoreLogicTests
{
    [Fact]
    public void CloudWorkspaceLinks_AreScopedToBothLocalAndSupabaseIdentity()
    {
        var dir = Path.Combine(Path.GetTempPath(), $"cg_cloud_links_{Guid.NewGuid():N}");
        try
        {
            var store = new CloudSessionStore(dir);
            var link = new CloudWorkspaceLink(
                "local-company",
                "cloud-company-A",
                "PROPRIÉTAIRE",
                "device-A",
                LocalUserId: "local-user-A",
                CloudUserId: "supabase-user-A",
                CloudEmail: "a@example.com");
            store.SaveLink(link);

            Assert.Equal(link, store.GetLink("local-company", "local-user-A", "supabase-user-A"));
            Assert.Null(store.GetLink("local-company", "local-user-B", "supabase-user-B"));
            Assert.Null(store.GetLink("local-company", "local-user-A", "supabase-user-B"));
        }
        finally
        {
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
    }

    [Fact]
    public void CloudBootstrapRoleMirror_UsesAuthoritativeRoleAndFailsClosedForUnknownRoles()
    {
        var dir = Path.Combine(Path.GetTempPath(), $"cg_cloud_role_{Guid.NewGuid():N}");
        try
        {
            var db = new DatabaseService(dir);
            var (owner, company) = db.RegisterOwnerWorkspace(
                "Cloud SARL", "Services", "Owner", "owner@cloud-role.dz", "StrongPass8!");

            Assert.True(db.HasLocalAccount("OWNER@CLOUD-ROLE.DZ"));
            Assert.False(db.HasLocalAccount("missing@cloud-role.dz"));

            var reader = db.SetLocalUserRoleFromCloud(company.Id, owner.Id, Roles.Viewer);
            Assert.Equal(Roles.Viewer, reader.Role);
            Assert.False(Roles.CanWriteBusinessRecords(reader.Role));

            var manager = db.SetLocalUserRoleFromCloud(company.Id, owner.Id, Roles.Manager);
            Assert.Equal(Roles.Manager, manager.Role);
            Assert.True(Roles.CanWriteBusinessRecords(manager.Role));

            var unknown = db.SetLocalUserRoleFromCloud(company.Id, owner.Id, "unexpected-admin");
            Assert.Equal(Roles.Viewer, unknown.Role);
        }
        finally
        {
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
    }

    [Fact]
    public void CloudSessionMatchesOnlyItsOwnEmailAndRequiresAUserId()
    {
        var session = new CloudSession("access", "refresh", 123456, "supabase-user-A", "A@Example.com");
        Assert.True(CloudSyncService.SessionMatchesEmail(session, "a@example.com"));
        Assert.False(CloudSyncService.SessionMatchesEmail(session, "b@example.com"));
        Assert.False(CloudSyncService.SessionMatchesEmail(session with { UserId = "" }, "a@example.com"));
    }

    [Fact]
    public void Outbox_CapturesServerBaseAndCoalescesOfflineEditsWithoutLosingLatestPayload()
    {
        var dir = Path.Combine(Path.GetTempPath(), $"cg_outbox_base_{Guid.NewGuid():N}");
        try
        {
            var db = new DatabaseService(dir);
            var (user, company) = db.RegisterOwnerWorkspace("Base SARL", "Services", "Karim", "base@outbox.dz", "StrongPass8!");
            var id = Formatters.NewUuid();
            db.SaveEmployee(new EmployeeEntity(id, company.Id, "Initial", "Technicien", "IT"), user.FullName, true);

            var created = db.GetOutbox(company.Id).Single(x => x.EntityId == id && x.Status == "EN_ATTENTE");
            Assert.Equal("CREATE", created.Operation);
            Assert.Equal(0, created.BaseVersion);

            var employee = db.GetEmployees(company.Id).Single(x => x.Id == id);
            db.SaveEmployee(employee with { FullName = "Modification hors ligne 1" }, user.FullName, false);
            employee = db.GetEmployees(company.Id).Single(x => x.Id == id);
            db.SaveEmployee(employee with { FullName = "Dernière modification hors ligne" }, user.FullName, false);

            db.CoalescePendingOutbox(company.Id);
            var pending = db.GetOutbox(company.Id)
                .Where(x => x.EntityId == id && x.Status == "EN_ATTENTE")
                .ToList();
            Assert.Single(pending);
            Assert.Equal("CREATE", pending[0].Operation);
            Assert.Equal(0, pending[0].BaseVersion);
            Assert.Contains("modification hors ligne", pending[0].PayloadJson);
            Assert.Contains("Derni", pending[0].PayloadJson);
            Assert.DoesNotContain("Modification hors ligne 1", pending[0].PayloadJson);
        }
        finally
        {
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
    }

    [Fact]
    public void Outbox_UpdateUsesLastKnownServerVersion_NotLocalEditCounter()
    {
        var dir = Path.Combine(Path.GetTempPath(), $"cg_outbox_server_v_{Guid.NewGuid():N}");
        try
        {
            var db = new DatabaseService(dir);
            var (user, company) = db.RegisterOwnerWorkspace("Version SARL", "Services", "Sara", "version@outbox.dz", "StrongPass8!");
            var id = Formatters.NewUuid();
            using var json = System.Text.Json.JsonDocument.Parse("""
                {"id":"placeholder","companyId":"placeholder","fullName":"Synchronisé","jobTitle":"Tech","department":"IT","version":7}
                """);
            Assert.True(db.ApplyRemoteChange(company.Id, "EMPLOYEE", id, json.RootElement, 7, false, null, Formatters.NowMs()));

            var remote = db.GetEmployees(company.Id).Single(x => x.Id == id);
            db.SaveEmployee(remote with { JobTitle = "Tech principal" }, user.FullName, false);

            var pending = db.GetOutbox(company.Id).Single(x => x.EntityId == id && x.Status == "EN_ATTENTE");
            Assert.Equal("UPDATE", pending.Operation);
            Assert.Equal(7, pending.BaseVersion);
            Assert.Contains("Tech principal", pending.PayloadJson);
        }
        finally
        {
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
    }

    [Fact]
    public void ServerVersionLedger_PreventsLocalEditCounterFromBecomingNextBaseVersion()
    {
        var dir = Path.Combine(Path.GetTempPath(), $"cg_server_version_ledger_{Guid.NewGuid():N}");
        try
        {
            var db = new DatabaseService(dir);
            var (user, company) = db.RegisterOwnerWorkspace("Ledger SARL", "Services", "Nadia", "ledger@outbox.dz", "StrongPass8!");
            var id = Formatters.NewUuid();
            using var json = System.Text.Json.JsonDocument.Parse("""
                {"fullName":"Remote","jobTitle":"Tech","department":"IT","version":5}
                """);
            Assert.True(db.ApplyRemoteChange(company.Id, "EMPLOYEE", id, json.RootElement, 5, false, null, Formatters.NowMs()));

            var employee = db.GetEmployees(company.Id).Single(x => x.Id == id);
            db.SaveEmployee(employee with { JobTitle = "Offline 1" }, user.FullName, false);
            employee = db.GetEmployees(company.Id).Single(x => x.Id == id);
            db.SaveEmployee(employee with { JobTitle = "Offline 2" }, user.FullName, false);
            db.CoalescePendingOutbox(company.Id);

            var coalesced = db.GetOutbox(company.Id).Single(x => x.EntityId == id && x.Status == "EN_ATTENTE");
            Assert.Equal(5, coalesced.BaseVersion);
            Assert.Contains("Offline 2", coalesced.PayloadJson);

            db.MarkOutboxStatus(coalesced.Id, "SYNCHRONISÉ");
            db.RecordServerVersion(company.Id, "EMPLOYEE", id, 6);
            employee = db.GetEmployees(company.Id).Single(x => x.Id == id);
            db.SaveEmployee(employee with { JobTitle = "Offline after accepted sync" }, user.FullName, false);

            var next = db.GetOutbox(company.Id).Single(x => x.EntityId == id && x.Status == "EN_ATTENTE");
            Assert.Equal(6, next.BaseVersion);
            Assert.True(employee.Version > 6);
        }
        finally
        {
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
    }

    [Fact]
    public void ConflictRebase_UsesFreshIdempotencyAndPreservesRemoteConflictIdAcrossPullUpdates()
    {
        var dir = Path.Combine(Path.GetTempPath(), $"cg_conflict_rebase_{Guid.NewGuid():N}");
        try
        {
            var db = new DatabaseService(dir);
            var (user, company) = db.RegisterOwnerWorkspace("Conflict SARL", "Services", "Ali", "conflict@outbox.dz", "StrongPass8!");
            var id = Formatters.NewUuid();
            db.SaveEmployee(new EmployeeEntity(id, company.Id, "Local", "Tech", "IT"), user.FullName, true);
            db.MarkOutboxStatus(db.GetOutbox(company.Id).Single(x => x.EntityId == id).Id, "CONFLIT", "Stale version");
            var conflict = new SyncConflictEntity(Formatters.NewUuid(), company.Id, "EMPLOYEE", id,
                "Local", "Payload local", "Payload serveur", false, "", Formatters.NowMs(), "remote-conflict-id", 0);
            db.RecordConflictForEntity(conflict);
            db.RecordConflictForEntity(conflict with { RemoteConflictId = "", BaseVersion = -1, ServerSummary = "Latest pull summary" });

            var current = db.GetConflicts(company.Id).Single(x => !x.Resolved && x.EntityId == id);
            Assert.Equal("remote-conflict-id", current.RemoteConflictId);
            Assert.Equal(0, current.BaseVersion);
            Assert.Equal("Latest pull summary", current.ServerSummary);

            Assert.True(db.RequeueLocalConflict(company.Id, user.FullName, current, serverRecordExists: true, serverVersion: 11));
            var active = db.GetOutbox(company.Id).Where(x => x.EntityId == id && x.Status == "EN_ATTENTE").Single();
            Assert.Equal("UPDATE", active.Operation);
            Assert.Equal(11, active.BaseVersion);
            Assert.NotEqual(conflict.RemoteConflictId, active.IdempotencyKey);
            Assert.Contains("Local", active.PayloadJson);
            Assert.Contains(db.GetOutbox(company.Id), x => x.EntityId == id && x.Status == "SUPERSEDED");
            Assert.True(db.GetConflicts(company.Id).Single(x => x.EntityId == id).Resolved);
        }
        finally
        {
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
    }

    [Fact]
    public void Outbox_PermanentDeleteAfterSoftDelete_DoesNotQueueSecondTombstone()
    {
        var dir = Path.Combine(Path.GetTempPath(), $"cg_delete_tombstone_{Guid.NewGuid():N}");
        try
        {
            var db = new DatabaseService(dir);
            var (user, company) = db.RegisterOwnerWorkspace("Delete SARL", "Services", "Nadia", "delete@outbox.dz", "StrongPass8!");
            var softDeletedId = Formatters.NewUuid();
            using var remote = System.Text.Json.JsonDocument.Parse("""
                {"fullName":"Soft deleted","jobTitle":"Tech","department":"IT"}
                """);
            Assert.True(db.ApplyRemoteChange(company.Id, "EMPLOYEE", softDeletedId, remote.RootElement, 7, false, null, Formatters.NowMs()));

            db.MoveToTrash(company.Id, user.FullName, "EMPLOYEE", softDeletedId, "Soft deleted");
            db.PermanentlyDelete(company.Id, user.FullName, "EMPLOYEE", softDeletedId, "Soft deleted");
            var softOps = db.GetOutbox(company.Id).Where(x => x.EntityId == softDeletedId).ToList();
            Assert.Single(softOps.Where(x => x.Operation == "SOFT_DELETE"));
            Assert.DoesNotContain(softOps, x => x.Operation == "HARD_DELETE");
            Assert.Empty(db.GetEmployees(company.Id).Where(x => x.Id == softDeletedId));

            var directDeleteId = Formatters.NewUuid();
            Assert.True(db.ApplyRemoteChange(company.Id, "EMPLOYEE", directDeleteId, remote.RootElement, 4, false, null, Formatters.NowMs()));
            db.PermanentlyDelete(company.Id, user.FullName, "EMPLOYEE", directDeleteId, "Direct delete");
            var hardDelete = db.GetOutbox(company.Id).Single(x => x.EntityId == directDeleteId && x.Operation == "HARD_DELETE");
            Assert.Equal(4, hardDelete.BaseVersion);
        }
        finally
        {
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
    }

    [Fact]
    public void PasswordHash_Uses210k_AndVerifiesLegacy100k()
    {
        var hashed = SecurityService.HashPassword("WindowsPass#2026");
        Assert.StartsWith("v2$210000$", hashed.SaltStored);
        Assert.True(SecurityService.VerifyPassword("WindowsPass#2026", hashed.HashBase64, hashed.SaltStored));
        Assert.False(SecurityService.VerifyPassword("WrongPass", hashed.HashBase64, hashed.SaltStored));

        var legacySalt = Enumerable.Range(0, 16).Select(i => (byte)i).ToArray();
        var legacy = SecurityService.HashPassword("OldPass", legacySalt, SecurityService.LegacyPbkdf2Iterations);
        Assert.True(SecurityService.NeedsPasswordRehash(legacy.SaltStored));
        Assert.True(SecurityService.VerifyPassword("OldPass", legacy.HashBase64, legacy.SaltStored));
    }

    [Fact]
    public void PortableBackupCrypto_RoundTrips_AndRejectsWrongPasswordOrTamper()
    {
        var enc = SecurityService.EncryptPortableBackup("{\"company\":\"Atlas\"}", "SecretBackup#2026", "cmp-1", 1700000000000);
        var dec = SecurityService.DecryptPortableBackup(enc, "SecretBackup#2026");
        Assert.Equal("{\"company\":\"Atlas\"}", dec.PlainJson);
        Assert.Equal("cmp-1", dec.CompanyId);
        Assert.Equal(210_000, dec.Iterations);

        Assert.ThrowsAny<Exception>(() => SecurityService.DecryptPortableBackup(enc, "WrongPassword!"));
        Assert.ThrowsAny<Exception>(() => SecurityService.DecryptPortableBackup("{\"format\":\"BAD\"}"u8.ToArray(), "SecretBackup#2026"));
    }

    [Fact]
    public void InvoiceTotals_AreExact_WithDiscountAndVat()
    {
        var t = Formatters.CalculateInvoiceTotals([(3m, 333.335m)], 7.5m, 19m);
        Assert.Equal(1000.01m, t.SubtotalHt);
        Assert.Equal(75.00m, t.DiscountAmount);
        Assert.Equal(925.01m, t.TaxableHt);
        Assert.Equal(175.75m, t.VatAmount);
        Assert.Equal(1100.76m, t.TotalTtc);
    }

    [Fact]
    public void PairingToken_EnforcesExpirySingleUseAndRevocation()
    {
        var (token, exp) = SecurityService.GenerateOneTimePairingToken();
        var session = new PairingTokenState(token, exp, "cmp-1");
        Assert.False(SecurityService.ValidatePairingToken(session, token, exp + 1).Ok);
        Assert.False(SecurityService.ValidatePairingToken(session with { Revoked = true }, token, exp - 1000).Ok);
        var first = SecurityService.ValidatePairingToken(session, token, exp - 1000);
        Assert.True(first.Ok);
        Assert.False(SecurityService.ValidatePairingToken(first.Updated, token, exp - 500).Ok);
    }

    [Fact]
    public void Database_CrudAndAtomicStock_PersistAcrossRestart()
    {
        var tempDir = Path.Combine(Path.GetTempPath(), $"cg_win_test_{Guid.NewGuid():N}");
        try
        {
            var db1 = new DatabaseService(tempDir);
            var (user, company) = db1.RegisterOwnerWorkspace("Win SARL", "IT", "Karim", "karim@win.dz", "WinPass#2026");
            var itemId = Formatters.NewUuid();
            db1.SaveStockItem(new StockItemEntity(itemId, company.Id, "Câble", "C-1", Quantity: 5), user.FullName, true);
            Assert.Throws<InvalidOperationException>(() => db1.RecordStockMovement(company.Id, user.FullName, itemId, "SORTIE", 9, "Trop"));
            db1.RecordStockMovement(company.Id, user.FullName, itemId, "SORTIE", 2, "Ok");

            // Réouverture sur le même dossier
            var db2 = new DatabaseService(tempDir);
            var stock = db2.GetStockItems(company.Id);
            Assert.Single(stock);
            Assert.Equal(3, stock[0].Quantity);
        }
        finally
        {
            if (Directory.Exists(tempDir)) Directory.Delete(tempDir, recursive: true);
        }
    }

    [Fact]
    public void RegisterWorkspace_StartsEmpty_AndRejectsShortPassword()
    {
        var tempDir = Path.Combine(Path.GetTempPath(), $"cg_win_empty_{Guid.NewGuid():N}");
        try
        {
            var db = new DatabaseService(tempDir);
            Assert.Throws<ArgumentException>(() =>
                db.RegisterOwnerWorkspace("Vide SARL", "IT", "Nabil", "nabil@vide.dz", "1234567"));

            var (_, company) = db.RegisterOwnerWorkspace("Vide SARL", "IT", "Nabil", "nabil@vide.dz", "StrongPass8");
            Assert.Empty(db.GetEmployees(company.Id));
            Assert.Empty(db.GetVehicles(company.Id));
            Assert.Empty(db.GetEquipment(company.Id));
            Assert.Empty(db.GetContracts(company.Id));
            Assert.Empty(db.GetDocuments(company.Id));
            Assert.Empty(db.GetTasks(company.Id));
            Assert.Empty(db.GetAppointments(company.Id));
            Assert.Empty(db.GetStockItems(company.Id));
            Assert.Empty(db.GetInvoices(company.Id));
            Assert.Empty(db.GetConflicts(company.Id));
        }
        finally
        {
            if (Directory.Exists(tempDir)) Directory.Delete(tempDir, recursive: true);
        }
    }

    [Fact]
    public void BackupService_RoundTripsIntoFreshDatabase_AndRejectsWrongPassword()
    {
        var dirSrc = Path.Combine(Path.GetTempPath(), $"cg_win_bk1_{Guid.NewGuid():N}");
        var dirDst = Path.Combine(Path.GetTempPath(), $"cg_win_bk2_{Guid.NewGuid():N}");
        try
        {
            var dbSrc = new DatabaseService(dirSrc);
            var (user, company) = dbSrc.RegisterOwnerWorkspace("Backup SARL", "Services", "Sara", "sara@bk.dz", "StrongPass8!");
            dbSrc.SaveEmployee(new EmployeeEntity(Formatters.NewUuid(), company.Id, "Ali B.", "Tech", "IT"), user.FullName, true);
            var outbox = dbSrc.GetOutbox(company.Id);
            Assert.NotEmpty(outbox);
            Assert.Contains("fullName", outbox[0].PayloadJson);

            var bkSrc = new BackupService(dbSrc);
            var rec = bkSrc.CreatePortableBackup(company.Id, user.FullName, "ArchivePass#2026");
            Assert.True(bkSrc.VerifyFileSha256(rec));
            Assert.ThrowsAny<Exception>(() => bkSrc.PreviewPortableBackup(rec, "WrongPass!"));

            var dbDst = new DatabaseService(dirDst);
            var bkDst = new BackupService(dbDst);
            var portable = rec with { Sha256Checksum = "" };
            var restoredCount = bkDst.RestorePortableBackup(portable, "ArchivePass#2026", "Restaurateur");
            Assert.True(restoredCount >= 1);
            Assert.Single(dbDst.GetEmployees(company.Id));
            Assert.Equal("Ali B.", dbDst.GetEmployees(company.Id)[0].FullName);
        }
        finally
        {
            if (Directory.Exists(dirSrc)) Directory.Delete(dirSrc, recursive: true);
            if (Directory.Exists(dirDst)) Directory.Delete(dirDst, recursive: true);
        }
    }
}
