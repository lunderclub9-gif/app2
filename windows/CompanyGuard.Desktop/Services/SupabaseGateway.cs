using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using CompanyGuard.Desktop.Config;

namespace CompanyGuard.Desktop.Services;

public sealed record CloudSessionResult(bool Ok, CloudSession? Session, string Message);

/// <summary>
/// Accès HTTPS à Supabase (Auth, PostgREST/RPC, Storage) avec la clé publishable uniquement.
/// Aucune clé d'administration n'est utilisée côté client.
/// </summary>
public sealed class SupabaseGateway
{
    private static readonly HttpClient Http = new()
    {
        Timeout = TimeSpan.FromSeconds(20)
    };

    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase
    };

    // ---------- Authentification ----------

    public async Task<CloudSessionResult> SignInAsync(string email, string password, CancellationToken ct = default)
    {
        var res = await SendAuthAsync("/token?grant_type=password", new { email = email.Trim().ToLowerInvariant(), password }, null, ct);
        return ParseSessionResponse(res, "Connexion réussie.");
    }

    public async Task<CloudSessionResult> SignUpAsync(string email, string password, string fullName, CancellationToken ct = default)
    {
        var res = await SendAuthAsync("/signup", new { email = email.Trim().ToLowerInvariant(), password, data = new { full_name = fullName } }, null, ct);
        if (res.StatusCode is >= 200 and < 300)
        {
            using var doc = JsonDocument.Parse(res.Body);
            if (doc.RootElement.TryGetProperty("access_token", out _))
                return ParseSessionResponse(res, "Compte cloud créé et connecté.");
            return new CloudSessionResult(true, null,
                "Compte créé. Confirmez votre adresse e-mail (lien reçu par e-mail), puis reconnectez-vous pour activer la synchronisation.");
        }
        return new CloudSessionResult(false, null, ExtractError(res.Body, res.StatusCode, "Inscription cloud impossible."));
    }

    public async Task<CloudSessionResult> RefreshAsync(string refreshToken, CancellationToken ct = default)
    {
        var res = await SendAuthAsync("/token?grant_type=refresh_token", new { refresh_token = refreshToken }, null, ct);
        return ParseSessionResponse(res, "Session renouvelée.");
    }

    public async Task<(bool Ok, string Message)> RecoverPasswordAsync(string email, CancellationToken ct = default)
    {
        var res = await SendAuthAsync("/recover", new { email = email.Trim().ToLowerInvariant() }, null, ct);
        return res.StatusCode is >= 200 and < 300
            ? (true, "Si un compte existe pour cet e-mail, un lien de réinitialisation a été envoyé.")
            : (false, ExtractError(res.Body, res.StatusCode, "Envoi impossible."));
    }

    public async Task SignOutAsync(string accessToken, CancellationToken ct = default)
    {
        await SendAuthAsync("/logout", new { }, accessToken, ct);
    }

    private static async Task<(int StatusCode, string Body)> SendAuthAsync(string path, object body, string? accessToken, CancellationToken ct)
    {
        using var req = BuildRequest(HttpMethod.Post, $"{SupabaseConfig.AuthBase}{path}", accessToken);
        req.Content = new StringContent(JsonSerializer.Serialize(body, JsonOpts), Encoding.UTF8, "application/json");
        try
        {
            using var res = await Http.SendAsync(req, ct);
            return ((int)res.StatusCode, await res.Content.ReadAsStringAsync(ct));
        }
        catch (Exception ex)
        {
            return (0, JsonSerializer.Serialize(new { message = $"Serveur inaccessible : {ex.Message}" }));
        }
    }

    private static CloudSessionResult ParseSessionResponse((int StatusCode, string Body) res, string successMessage)
    {
        if (res.StatusCode is < 200 or >= 300)
            return new CloudSessionResult(false, null, ExtractError(res.Body, res.StatusCode, "Authentification refusée."));
        try
        {
            using var doc = JsonDocument.Parse(res.Body);
            var root = doc.RootElement;
            var access = GetString(root, "access_token");
            var refresh = GetString(root, "refresh_token");
            var expiresIn = root.TryGetProperty("expires_in", out var expEl) && expEl.TryGetInt64(out var exp) ? exp : 3600;
            var userId = "";
            var email = "";
            if (root.TryGetProperty("user", out var userEl) && userEl.ValueKind == JsonValueKind.Object)
            {
                userId = GetString(userEl, "id");
                email = GetString(userEl, "email");
            }
            if (string.IsNullOrWhiteSpace(access) || string.IsNullOrWhiteSpace(refresh))
                return new CloudSessionResult(false, null, "Réponse d'authentification invalide.");
            var session = new CloudSession(access, refresh, Formatters.NowMs() + expiresIn * 1000 - 30_000, userId, email);
            return new CloudSessionResult(true, session, successMessage);
        }
        catch
        {
            return new CloudSessionResult(false, null, "Réponse d'authentification illisible.");
        }
    }

    // ---------- PostgREST / RPC ----------

    public async Task<(bool Ok, JsonElement? Data, string Error, int StatusCode)> RpcAsync(
        string functionName, object? payload, string accessToken, CancellationToken ct = default)
    {
        using var req = BuildRequest(HttpMethod.Post, $"{SupabaseConfig.RestBase}/rpc/{functionName}", accessToken);
        req.Content = new StringContent(JsonSerializer.Serialize(payload ?? new { }, JsonOpts), Encoding.UTF8, "application/json");
        return await SendJsonAsync(req, ct);
    }

    public async Task<(bool Ok, JsonElement? Data, string Error, int StatusCode)> SelectAsync(
        string tableAndQuery, string accessToken, CancellationToken ct = default)
    {
        using var req = BuildRequest(HttpMethod.Get, $"{SupabaseConfig.RestBase}/{tableAndQuery}", accessToken);
        req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        return await SendJsonAsync(req, ct);
    }

    private static async Task<(bool Ok, JsonElement? Data, string Error, int StatusCode)> SendJsonAsync(HttpRequestMessage req, CancellationToken ct)
    {
        try
        {
            using var res = await Http.SendAsync(req, ct);
            var body = await res.Content.ReadAsStringAsync(ct);
            if (res.IsSuccessStatusCode)
            {
                if (string.IsNullOrWhiteSpace(body)) return (true, null, "", (int)res.StatusCode);
                using var doc = JsonDocument.Parse(body);
                return (true, doc.RootElement.Clone(), "", (int)res.StatusCode);
            }
            return (false, null, ExtractError(body, (int)res.StatusCode, $"Erreur serveur (HTTP {(int)res.StatusCode})."), (int)res.StatusCode);
        }
        catch (Exception ex)
        {
            return (false, null, $"Connexion perdue : {ex.Message}", 0);
        }
    }

    // ---------- Storage ----------

    public async Task<(bool Ok, string Error)> UploadDocumentAsync(string objectPath, byte[] bytes, string contentType, string accessToken, CancellationToken ct = default)
    {
        try
        {
            using var req = BuildRequest(HttpMethod.Post, $"{SupabaseConfig.StorageBase}/object/{SupabaseConfig.DocumentsBucket}/{EscapePath(objectPath)}", accessToken);
            req.Headers.TryAddWithoutValidation("x-upsert", "true");
            req.Content = new ByteArrayContent(bytes);
            req.Content.Headers.ContentType = new MediaTypeHeaderValue(string.IsNullOrWhiteSpace(contentType) ? "application/octet-stream" : contentType);
            using var res = await Http.SendAsync(req, ct);
            var body = await res.Content.ReadAsStringAsync(ct);
            return res.IsSuccessStatusCode
                ? (true, "")
                : (false, ExtractError(body, (int)res.StatusCode, $"Téléversement refusé (HTTP {(int)res.StatusCode})."));
        }
        catch (Exception ex)
        {
            return (false, $"Connexion perdue : {ex.Message}");
        }
    }

    public async Task<(bool Ok, byte[]? Bytes, string Error)> DownloadDocumentAsync(string objectPath, string accessToken, CancellationToken ct = default)
    {
        try
        {
            using var req = BuildRequest(HttpMethod.Get, $"{SupabaseConfig.StorageBase}/object/authenticated/{SupabaseConfig.DocumentsBucket}/{EscapePath(objectPath)}", accessToken);
            using var res = await Http.SendAsync(req, ct);
            if (!res.IsSuccessStatusCode)
            {
                var body = await res.Content.ReadAsStringAsync(ct);
                return (false, null, ExtractError(body, (int)res.StatusCode, $"Téléchargement impossible (HTTP {(int)res.StatusCode})."));
            }
            var bytes = await res.Content.ReadAsByteArrayAsync(ct);
            return (true, bytes, "");
        }
        catch (Exception ex)
        {
            return (false, null, $"Connexion perdue : {ex.Message}");
        }
    }

    private static string EscapePath(string objectPath) =>
        string.Join("/", objectPath.Split('/', StringSplitOptions.RemoveEmptyEntries).Select(Uri.EscapeDataString));

    private static HttpRequestMessage BuildRequest(HttpMethod method, string url, string? accessToken)
    {
        var req = new HttpRequestMessage(method, url);
        req.Headers.TryAddWithoutValidation("apikey", SupabaseConfig.PublishableKey);
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", string.IsNullOrWhiteSpace(accessToken) ? SupabaseConfig.PublishableKey : accessToken);
        return req;
    }

    private static string GetString(JsonElement el, string name) =>
        el.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";

    private static string ExtractError(string body, int statusCode, string fallback)
    {
        try
        {
            using var doc = JsonDocument.Parse(body);
            var root = doc.RootElement;
            foreach (var key in new[] { "error_description", "msg", "message", "error" })
            {
                if (root.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.String && !string.IsNullOrWhiteSpace(v.GetString()))
                    return v.GetString()!;
            }
        }
        catch { }
        return statusCode == 0 ? fallback : $"{fallback} (HTTP {statusCode})";
    }
}
