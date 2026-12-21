using System.IO;
using CompanyGuard.Desktop.Models;
using CompanyGuard.Desktop.Services;
using Xunit;

namespace CompanyGuard.Tests;

public sealed class CoreLogicTests
{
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
}
