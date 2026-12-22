using System.IO;

namespace CompanyGuard.Desktop.Services;

/// <summary>
/// Emplacements de stockage local. En production : %LocalAppData%\CompanyGuard.
/// La variable d'environnement COMPANYGUARD_DATA_DIR permet aux tests isolés
/// d'utiliser un dossier temporaire sans toucher aux données réelles.
/// </summary>
public static class AppPaths
{
    public static string? DataDirOverride
    {
        get
        {
            var value = Environment.GetEnvironmentVariable("COMPANYGUARD_DATA_DIR");
            return string.IsNullOrWhiteSpace(value) ? null : value.Trim();
        }
    }

    public static string DataRoot => DataDirOverride ?? Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "CompanyGuard");
}
