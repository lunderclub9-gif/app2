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
    public void CloudSessionMatchesOnlyItsOwnEmailAndRequiresAUserId()
    {
        var session = new CloudSession("access", "refresh", 123456, "supabase-user-A", "A@Example.com");
        Assert.True(CloudSyncService.SessionMatchesEmail(session, "a@example.com"));
        Assert.False(CloudSyncService.SessionMatchesEmail(session, "b@example.com"));
        Assert.False(CloudSyncService.SessionMatchesEmail(session with { UserId = "" }, "a@example.com"));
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
