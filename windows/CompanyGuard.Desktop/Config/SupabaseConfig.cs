namespace CompanyGuard.Desktop.Config;

/// <summary>
/// Configuration centralisée de la plateforme REVÊTEMENT.
/// Même projet Supabase que l'application Android (voir SupabaseConfig.kt).
/// Seule la clé publishable (publique, protégée par RLS) est embarquée.
/// Aucune clé secrète / service_role / mot de passe base de données ici.
/// Pour migrer de serveur : remplacer ProjectUrl et PublishableKey, puis publier une nouvelle version.
/// </summary>
public static class SupabaseConfig
{
    public const string ProjectUrl = "https://frmgxhcvtnugbbeubmck.supabase.co";
    public const string PublishableKey = "sb_publishable_olDsfOZGw88ryNGNRnMDKw_49kULGyL";
    public const string DocumentsBucket = "company-documents";

    public static string AuthBase => $"{ProjectUrl}/auth/v1";
    public static string RestBase => $"{ProjectUrl}/rest/v1";
    public static string StorageBase => $"{ProjectUrl}/storage/v1";

    // COMPANYGUARD_DISABLE_CLOUD=1 is used only by isolated tests; production never sets it.
    public static bool IsConfigured =>
        Environment.GetEnvironmentVariable("COMPANYGUARD_DISABLE_CLOUD") != "1" &&
        !string.IsNullOrWhiteSpace(ProjectUrl) && !string.IsNullOrWhiteSpace(PublishableKey);
}
