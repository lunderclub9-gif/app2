using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace CompanyGuard.Desktop.Services;

public sealed record CloudSession(
    string AccessToken,
    string RefreshToken,
    long ExpiresAtMs,
    string UserId,
    string Email
);

public sealed record CloudWorkspaceLink(
    string LocalCompanyId,
    string CloudCompanyId,
    string Role = "LECTEUR",
    string CloudDeviceId = "",
    long CursorUpdatedAt = 0,
    string CursorEntityType = "",
    string CursorId = "",
    string LocalUserId = "",
    string CloudUserId = "",
    string CloudEmail = ""
);

/// <summary>
/// Stockage local des jetons Supabase (chiffrés DPAPI, portée utilisateur Windows)
/// et des liens entre entreprises locales et entreprises cloud.
/// </summary>
public sealed class CloudSessionStore
{
    private static readonly JsonSerializerOptions JsonOpts = new() { WriteIndented = true };
    private static readonly object Gate = new();

    public string CloudDir { get; }
    private string SessionPath => Path.Combine(CloudDir, "session.dat");
    private string LinksPath => Path.Combine(CloudDir, "links.json");

    public CloudSessionStore(string? cloudDir = null)
    {
        CloudDir = cloudDir ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "CompanyGuard", "cloud");
        Directory.CreateDirectory(CloudDir);
    }

    public CloudSession? LoadSession()
    {
        try
        {
            lock (Gate)
            {
                if (!File.Exists(SessionPath)) return null;
                var protectedBytes = File.ReadAllBytes(SessionPath);
                var plain = ProtectedData.Unprotect(protectedBytes, null, DataProtectionScope.CurrentUser);
                var json = Encoding.UTF8.GetString(plain);
                var session = JsonSerializer.Deserialize<CloudSession>(json);
                if (session is null) return null;
                return string.IsNullOrWhiteSpace(session.RefreshToken) ? null : session;
            }
        }
        catch
        {
            return null;
        }
    }

    public void SaveSession(CloudSession session)
    {
        try
        {
            lock (Gate)
            {
                var plain = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(session, JsonOpts));
                var enc = ProtectedData.Protect(plain, null, DataProtectionScope.CurrentUser);
                File.WriteAllBytes(SessionPath, enc);
            }
        }
        catch
        {
            // Ne jamais bloquer l'application si l'écriture échoue.
        }
    }

    public void ClearSession()
    {
        try
        {
            lock (Gate)
            {
                if (File.Exists(SessionPath)) File.Delete(SessionPath);
            }
        }
        catch { }
    }

    public Dictionary<string, CloudWorkspaceLink> LoadLinks()
    {
        try
        {
            lock (Gate)
            {
                if (!File.Exists(LinksPath)) return new Dictionary<string, CloudWorkspaceLink>();
                var parsed = JsonSerializer.Deserialize<Dictionary<string, CloudWorkspaceLink>>(File.ReadAllText(LinksPath));
                return parsed ?? new Dictionary<string, CloudWorkspaceLink>();
            }
        }
        catch
        {
            return new Dictionary<string, CloudWorkspaceLink>();
        }
    }

    public CloudWorkspaceLink? GetLink(string localCompanyId)
    {
        return LoadLinks().Values.FirstOrDefault(link =>
            string.Equals(link.LocalCompanyId, localCompanyId, StringComparison.Ordinal));
    }

    /// <summary>
    /// Returns a binding only when both the local account and Supabase identity match.
    /// Legacy bindings without identity metadata are deliberately not trusted.
    /// </summary>
    public CloudWorkspaceLink? GetLink(string localCompanyId, string localUserId, string cloudUserId)
    {
        if (string.IsNullOrWhiteSpace(localUserId) || string.IsNullOrWhiteSpace(cloudUserId))
            return null;

        return LoadLinks().Values.FirstOrDefault(link =>
            string.Equals(link.LocalCompanyId, localCompanyId, StringComparison.Ordinal) &&
            string.Equals(link.LocalUserId, localUserId, StringComparison.Ordinal) &&
            string.Equals(link.CloudUserId, cloudUserId, StringComparison.Ordinal));
    }

    public void SaveLink(CloudWorkspaceLink link)
    {
        if (string.IsNullOrWhiteSpace(link.LocalUserId) || string.IsNullOrWhiteSpace(link.CloudUserId))
            throw new ArgumentException("Un lien cloud doit être associé à une identité locale et distante.");

        try
        {
            lock (Gate)
            {
                var links = LoadLinks();
                var key = $"{link.LocalCompanyId}|{link.LocalUserId}|{link.CloudUserId}";
                links[key] = link;
                File.WriteAllText(LinksPath, JsonSerializer.Serialize(links, JsonOpts));
            }
        }
        catch { }
    }
}
