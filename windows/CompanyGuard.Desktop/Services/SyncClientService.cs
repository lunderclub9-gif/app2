using System.Net.Http;

namespace CompanyGuard.Desktop.Services;

public sealed record ServerHealthResult(bool Reachable, int StatusCode, long LatencyMs, string Message);

/// <summary>
/// Client réseau préparé pour le futur serveur Supabase auto-hébergé.
/// Aucune clé service_role n'est embarquée ; fonctionne totalement hors ligne.
/// </summary>
public sealed class SyncClientService
{
    private static readonly HttpClient Http = new()
    {
        Timeout = TimeSpan.FromSeconds(6)
    };

    public async Task<ServerHealthResult> TestHealthAsync(string rawUrl, CancellationToken ct = default)
    {
        var baseUrl = (rawUrl ?? "").Trim().TrimEnd('/');
        if (string.IsNullOrWhiteSpace(baseUrl))
            return new ServerHealthResult(false, 0, 0, "Aucune URL serveur configurée. Mode local actif.");

        if (!SecurityService.IsSafeHttpsUrl(baseUrl))
            return new ServerHealthResult(false, 0, 0, "URL non sécurisée. Utilisez HTTPS (ou réseau local privé).");

        var sw = System.Diagnostics.Stopwatch.StartNew();
        try
        {
            using var response = await Http.GetAsync($"{baseUrl}/auth/v1/health", ct);
            sw.Stop();
            var code = (int)response.StatusCode;
            return response.IsSuccessStatusCode
                ? new ServerHealthResult(true, code, sw.ElapsedMilliseconds, $"Serveur joignable ({code}) en {sw.ElapsedMilliseconds} ms.")
                : new ServerHealthResult(false, code, sw.ElapsedMilliseconds, $"Réponse HTTP {code} du serveur.");
        }
        catch (Exception ex)
        {
            sw.Stop();
            return new ServerHealthResult(false, 0, sw.ElapsedMilliseconds, $"Serveur inaccessible : {ex.Message}");
        }
    }
}
