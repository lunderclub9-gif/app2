using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using CompanyGuard.Desktop.Models;

namespace CompanyGuard.Desktop.Services;

public sealed record ServerHealthResult(bool Reachable, int StatusCode, long LatencyMs, string Message);
public sealed record ServerLoginResult(bool Success, string AccessToken, string RemoteCompanyId, string RemoteDeviceId, string Message);
public sealed record SyncRunSummary(bool Success, int PushedApplied, int DuplicatesSkipped, int ConflictsDetected, int PulledRecords, string Message, long? SyncedAtMs = null);

/// <summary>
/// Client réseau réel compatible avec le serveur privé indépendant COMPANY GUARD (/api/auth/login, /api/sync/push, /api/sync/pull)
/// et la passerelle Supabase auto-hébergée (/auth/v1/health).
/// Aucune clé service_role n'est embarquée ; aucune URL serveur codée en dur ; aucune simulation.
/// </summary>
public sealed class SyncClientService
{
    private static readonly HttpClient Http = new()
    {
        Timeout = TimeSpan.FromSeconds(10)
    };

    public static (bool Ok, string BaseUrl, string Error) ComposeBaseUrl(string rawUrl, string rawPort = "")
    {
        var cleaned = (rawUrl ?? "").Trim().TrimEnd('/');
        if (string.IsNullOrWhiteSpace(cleaned))
            return (false, "", "Aucune URL serveur configurée. Mode local actif.");

        var withPort = cleaned;
        var portTrimmed = (rawPort ?? "").Trim();
        if (!string.IsNullOrEmpty(portTrimmed))
        {
            if (!int.TryParse(portTrimmed, out var portNum) || portNum < 1 || portNum > 65535)
                return (false, "", "Port invalide (1 à 65535).");
            if (!Uri.TryCreate(cleaned, UriKind.Absolute, out var uri) || string.IsNullOrEmpty(uri.Host))
                return (false, "", "Format d'URL invalide (ex. https://votre-serveur-prive).");
            if (uri.IsDefaultPort)
                withPort = $"{uri.Scheme}://{uri.Host}:{portNum}{uri.AbsolutePath.TrimEnd('/')}";
        }

        return SecurityService.IsSafeHttpsUrl(withPort)
            ? (true, withPort, "")
            : (false, "", "URL non sécurisée. Utilisez HTTPS (ou réseau local privé).");
    }

    public async Task<ServerHealthResult> TestHealthAsync(string rawUrl, string rawPort = "", CancellationToken ct = default)
    {
        var (ok, baseUrl, err) = ComposeBaseUrl(rawUrl, rawPort);
        if (!ok) return new ServerHealthResult(false, 0, 0, err);

        var sw = System.Diagnostics.Stopwatch.StartNew();
        try
        {
            string[] endpoints = [$"{baseUrl}/api/health", $"{baseUrl}/auth/v1/health"];
            var lastCode = 0;
            foreach (var ep in endpoints)
            {
                using var response = await Http.GetAsync(ep, ct);
                lastCode = (int)response.StatusCode;
                if (response.IsSuccessStatusCode)
                {
                    sw.Stop();
                    return new ServerHealthResult(true, lastCode, sw.ElapsedMilliseconds, $"Serveur joignable ({lastCode}) en {sw.ElapsedMilliseconds} ms.");
                }
            }
            sw.Stop();
            return new ServerHealthResult(false, lastCode, sw.ElapsedMilliseconds, $"Serveur joint mais réponse HTTP {lastCode}.");
        }
        catch (Exception ex)
        {
            sw.Stop();
            return new ServerHealthResult(false, 0, sw.ElapsedMilliseconds, $"Serveur inaccessible : {ex.Message}");
        }
    }

    public async Task<ServerLoginResult> LoginAsync(string rawUrl, string rawPort, string email, string password, string deviceName, CancellationToken ct = default)
    {
        var (ok, baseUrl, err) = ComposeBaseUrl(rawUrl, rawPort);
        if (!ok) return new ServerLoginResult(false, "", "", "", err);
        if (string.IsNullOrWhiteSpace(email) || string.IsNullOrEmpty(password))
            return new ServerLoginResult(false, "", "", "", "E-mail et mot de passe serveur requis.");

        try
        {
            var body = JsonSerializer.Serialize(new
            {
                email = email.Trim().ToLowerInvariant(),
                password,
                deviceName,
                platform = "WINDOWS"
            });
            using var res = await Http.PostAsync($"{baseUrl}/api/auth/login", new StringContent(body, Encoding.UTF8, "application/json"), ct);
            var raw = await res.Content.ReadAsStringAsync(ct);
            if (!res.IsSuccessStatusCode)
            {
                var errMsg = "";
                try
                {
                    using var errDoc = JsonDocument.Parse(raw);
                    if (errDoc.RootElement.TryGetProperty("error", out var el)) errMsg = el.GetString() ?? "";
                }
                catch { }
                return new ServerLoginResult(false, "", "", "", !string.IsNullOrEmpty(errMsg) ? $"Connexion refusée : {errMsg}" : $"Échec connexion serveur (HTTP {(int)res.StatusCode}).");
            }
            using var doc = JsonDocument.Parse(raw);
            var token = doc.RootElement.TryGetProperty("accessToken", out var tEl) ? tEl.GetString() ?? "" : "";
            var devId = doc.RootElement.TryGetProperty("deviceId", out var dEl) ? dEl.GetString() ?? "" : "";
            var cid = "";
            if (doc.RootElement.TryGetProperty("user", out var uEl) && uEl.TryGetProperty("companyId", out var cEl))
                cid = cEl.GetString() ?? "";
            if (string.IsNullOrWhiteSpace(token))
                return new ServerLoginResult(false, "", "", "", "Réponse serveur invalide (jeton absent).");

            return new ServerLoginResult(true, token, cid, devId, "Connecté au serveur privé.");
        }
        catch (Exception ex)
        {
            return new ServerLoginResult(false, "", "", "", $"Serveur inaccessible : {ex.Message}");
        }
    }

    public async Task<SyncRunSummary> PushAndPullAsync(
        DatabaseService db,
        string companyId,
        string rawServerUrl,
        string bearerToken,
        string deviceId,
        string rawPort = "",
        string remoteCompanyId = "",
        long sinceMs = 0,
        CancellationToken ct = default)
    {
        var (ok, baseUrl, err) = ComposeBaseUrl(rawServerUrl, rawPort);
        if (!ok) return new SyncRunSummary(false, 0, 0, 0, 0, err);
        if (string.IsNullOrWhiteSpace(bearerToken))
            return new SyncRunSummary(false, 0, 0, 0, 0, "Non connecté au serveur. Utilisez « Connecter ».");

        var targetCompanyId = string.IsNullOrWhiteSpace(remoteCompanyId) ? companyId : remoteCompanyId;
        var pending = db.GetOutbox(companyId).Where(o => o.Status == "EN_ATTENTE").ToList();
        var applied = 0;
        var duplicates = 0;
        var conflicts = 0;

        try
        {
            if (pending.Count > 0)
            {
                var bodyObj = new
                {
                    companyId = targetCompanyId,
                    deviceId,
                    operations = pending.Select(o => new
                    {
                        id = o.Id,
                        entityType = o.EntityType,
                        entityId = o.EntityId,
                        operation = o.Operation,
                        idempotencyKey = o.IdempotencyKey,
                        payload = ParseJsonOrEmpty(o.PayloadJson)
                    })
                };
                using var req = new HttpRequestMessage(HttpMethod.Post, $"{baseUrl}/api/sync/push")
                {
                    Content = new StringContent(JsonSerializer.Serialize(bodyObj), Encoding.UTF8, "application/json")
                };
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", bearerToken);

                using var res = await Http.SendAsync(req, ct);
                var raw = await res.Content.ReadAsStringAsync(ct);
                if (!res.IsSuccessStatusCode)
                    return new SyncRunSummary(false, 0, 0, 0, 0, $"Échec push HTTP {(int)res.StatusCode}.");

                var byKey = pending.ToDictionary(p => p.IdempotencyKey);
                using var doc = JsonDocument.Parse(raw);
                if (doc.RootElement.TryGetProperty("results", out var results) && results.ValueKind == JsonValueKind.Array)
                {
                    foreach (var item in results.EnumerateArray())
                    {
                        var outboxId = item.TryGetProperty("id", out var idEl) ? idEl.GetString() ?? "" : "";
                        var idempKey = item.TryGetProperty("idempotencyKey", out var kEl) ? kEl.GetString() ?? "" : "";
                        if (string.IsNullOrEmpty(outboxId) && byKey.TryGetValue(idempKey, out var matched))
                            outboxId = matched.Id;
                        var status = item.TryGetProperty("status", out var stEl) ? stEl.GetString() ?? "" : "";
                        switch (status)
                        {
                            case "APPLIED":
                                db.MarkOutboxStatus(outboxId, "SYNCHRONISÉ");
                                applied++;
                                break;
                            case "DUPLICATE":
                                db.MarkOutboxStatus(outboxId, "SYNCHRONISÉ");
                                duplicates++;
                                break;
                            case "CONFLICT":
                                db.MarkOutboxStatus(outboxId, "CONFLIT", "Version divergente");
                                var eType = item.TryGetProperty("entityType", out var etEl) ? etEl.GetString() ?? "" : "";
                                var eId = item.TryGetProperty("entityId", out var eiEl) ? eiEl.GetString() ?? "" : "";
                                db.RecordConflict(new SyncConflictEntity(
                                    Formatters.NewUuid(), companyId, eType, eId,
                                    $"{eType} {eId[..Math.Min(8, eId.Length)]}",
                                    "Modification locale en attente",
                                    item.TryGetProperty("message", out var msgEl) ? msgEl.GetString() ?? "Version serveur plus récente" : "Version serveur plus récente",
                                    false, "", Formatters.NowMs()
                                ));
                                conflicts++;
                                break;
                            default:
                                db.MarkOutboxStatus(outboxId, "EN_ATTENTE", item.TryGetProperty("message", out var errEl) ? errEl.GetString() ?? "Rejeté" : "Rejeté");
                                break;
                        }
                    }
                }
            }

            using var pullReq = new HttpRequestMessage(HttpMethod.Get, $"{baseUrl}/api/sync/pull?companyId={Uri.EscapeDataString(targetCompanyId)}&since={sinceMs}");
            pullReq.Headers.Authorization = new AuthenticationHeaderValue("Bearer", bearerToken);
            using var pullRes = await Http.SendAsync(pullReq, ct);
            if (!pullRes.IsSuccessStatusCode)
                return new SyncRunSummary(false, applied, duplicates, conflicts, 0, $"Push OK ({applied}), mais échec pull HTTP {(int)pullRes.StatusCode}.");

            var pullJson = await pullRes.Content.ReadAsStringAsync(ct);
            using var pullDoc = JsonDocument.Parse(pullJson);
            var pulled = pullDoc.RootElement.TryGetProperty("changes", out var ch) && ch.ValueKind == JsonValueKind.Array ? ch.GetArrayLength() : 0;
            var syncedAt = Formatters.NowMs();

            return new SyncRunSummary(true, applied, duplicates, conflicts, pulled,
                $"Synchronisation terminée : {applied} appliqué(s), {duplicates} doublon(s), {conflicts} conflit(s), {pulled} changement(s) serveur.",
                syncedAt);
        }
        catch (Exception ex)
        {
            return new SyncRunSummary(false, applied, duplicates, conflicts, 0, $"Erreur réseau : {ex.Message}");
        }
    }

    private static JsonElement ParseJsonOrEmpty(string raw)
    {
        try
        {
            using var doc = JsonDocument.Parse(string.IsNullOrWhiteSpace(raw) ? "{}" : raw);
            return doc.RootElement.Clone();
        }
        catch
        {
            using var doc = JsonDocument.Parse("{}");
            return doc.RootElement.Clone();
        }
    }
}
