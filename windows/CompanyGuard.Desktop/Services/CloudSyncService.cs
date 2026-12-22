using System.IO;
using System.Security.Cryptography;
using System.Text.Json;
using CompanyGuard.Desktop.Config;
using CompanyGuard.Desktop.Models;

namespace CompanyGuard.Desktop.Services;

public sealed record CloudConnectionResult(
    bool Connected,
    string Message,
    string CloudCompanyId = "",
    string Role = "",
    bool PendingApproval = false
);

public sealed record CloudBootstrapResult(
    bool Success,
    UserAccountEntity? User,
    CompanyEntity? Company,
    bool CloudConnected,
    bool PendingApproval,
    string Message
);

public sealed record CloudPairingResult(bool Success, PairingTokenState? Token, string Message);

public sealed record CloudSyncSummary(
    bool Success,
    int Pushed,
    int Duplicates,
    int Conflicts,
    int Pulled,
    int DocumentsUploaded,
    int DocumentsDownloaded,
    string Message,
    long? SyncedAtMs = null
);

/// <summary>
/// Connexion automatique et synchronisation bidirectionnelle avec Supabase.
/// - La session est conservée chiffrée (DPAPI) et renouvelée par refresh token.
/// - L'entreprise locale est associée une seule fois à une entreprise cloud (table company_members).
/// - La file locale sync_outbox reste la source de vérité hors ligne : rien n'est perdu sans réseau.
/// </summary>
public sealed class CloudSyncService
{
    private readonly SupabaseGateway _gateway = new();
    private readonly CloudSessionStore _store = new();

    private static readonly JsonSerializerOptions JsonOpts = new() { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };

    public bool IsConfigured => SupabaseConfig.IsConfigured;
    public CloudWorkspaceLink? GetLink(string localCompanyId) => _store.GetLink(localCompanyId);
    public CloudWorkspaceLink? GetLink(string localCompanyId, string localUserId)
    {
        var session = _store.LoadSession();
        return session is null ? null : _store.GetLink(localCompanyId, localUserId, session.UserId);
    }
    public bool HasStoredSession => _store.LoadSession() is not null;
    public void ClearSession() => _store.ClearSession();

    /// <summary>
    /// Clears the local credential first. Remote revocation is best-effort so offline
    /// sign-out never leaves a reusable credential on this Windows installation.
    /// </summary>
    public async Task SignOutAsync(CancellationToken ct = default)
    {
        var session = _store.LoadSession();
        _store.ClearSession();
        if (session is null || string.IsNullOrWhiteSpace(session.AccessToken)) return;
        try { await _gateway.SignOutAsync(session.AccessToken, ct); }
        catch { /* Local sign-out remains effective while offline. */ }
    }

    private async Task<(CloudSession? Session, string Message)> EnsureSessionAsync(
        string email, string? password, string fullName, bool allowSignUp, CancellationToken ct)
    {
        var expectedEmail = NormalizeEmail(email);
        if (string.IsNullOrWhiteSpace(expectedEmail))
            return (null, "Adresse e-mail requise pour la session cloud.");

        var existing = _store.LoadSession();
        if (existing is not null && !SessionMatchesEmail(existing, expectedEmail))
        {
            // A different local user must never inherit another Supabase account.
            _store.ClearSession();
            try { await _gateway.SignOutAsync(existing.AccessToken, ct); }
            catch { /* The old local token is already removed. */ }
            existing = null;
        }

        if (existing is not null && existing.ExpiresAtMs > Formatters.NowMs() + 5000)
            return (existing, "");

        if (existing is not null)
        {
            var refreshed = await _gateway.RefreshAsync(existing.RefreshToken, ct);
            if (refreshed.Ok && refreshed.Session is not null &&
                SessionMatchesEmail(refreshed.Session, expectedEmail))
            {
                _store.SaveSession(refreshed.Session);
                return (refreshed.Session, "");
            }

            _store.ClearSession();
            existing = null;
        }

        if (string.IsNullOrEmpty(password))
            return (null, "Session cloud expirée. Reconnectez-vous à l'application.");

        var signIn = await _gateway.SignInAsync(expectedEmail, password, ct);
        if (signIn.Ok && signIn.Session is not null)
        {
            if (!SessionMatchesEmail(signIn.Session, expectedEmail))
            {
                _store.ClearSession();
                try { await _gateway.SignOutAsync(signIn.Session.AccessToken, ct); } catch { }
                return (null, "Le compte cloud retourné ne correspond pas à l'adresse demandée.");
            }
            _store.SaveSession(signIn.Session);
            return (signIn.Session, "");
        }

        if (allowSignUp)
        {
            var signUp = await _gateway.SignUpAsync(expectedEmail, password, fullName, ct);
            if (signUp.Session is not null)
            {
                if (!SessionMatchesEmail(signUp.Session, expectedEmail))
                {
                    _store.ClearSession();
                    try { await _gateway.SignOutAsync(signUp.Session.AccessToken, ct); } catch { }
                    return (null, "Le compte cloud créé ne correspond pas à l'adresse demandée.");
                }
                _store.SaveSession(signUp.Session);
                return (signUp.Session, "");
            }
            if (signUp.Ok) return (null, signUp.Message); // confirmation e-mail requise
            return (null, "Connexion cloud impossible : " + signUp.Message);
        }

        return (null, "Connexion cloud impossible : " + signIn.Message);
    }

    private static string NormalizeEmail(string? email)
        => (email ?? "").Trim().ToLowerInvariant();

    public static bool SessionMatchesEmail(CloudSession session, string expectedEmail)
        => !string.IsNullOrWhiteSpace(session.UserId) &&
           string.Equals(NormalizeEmail(session.Email), NormalizeEmail(expectedEmail), StringComparison.Ordinal);

    private static string NormalizeEntityType(string raw) => (raw ?? "").Trim().ToUpperInvariant() switch
    {
        "EMPLOYÉ" => "EMPLOYEE",
        "VÉHICULE" => "VEHICLE",
        "ÉQUIPEMENT" => "EQUIPMENT",
        "CONTRAT" => "CONTRACT",
        "TÂCHE" => "TASK",
        "RENDEZ-VOUS" => "APPOINTMENT",
        "FACTURE" => "INVOICE",
        var other => other
    };

    // ===================== Connexion automatique =====================

    public async Task<CloudConnectionResult> ConnectAsync(
        DatabaseService db,
        CompanyEntity localCompany,
        UserAccountEntity user,
        string? password,
        bool allowSignUp,
        CancellationToken ct = default)
    {
        if (!IsConfigured)
            return new CloudConnectionResult(false, "Synchronisation non configurée sur cette version.");

        var (session, sessionError) = await EnsureSessionAsync(user.Email, password, user.FullName, allowSignUp, ct);
        if (session is null) return new CloudConnectionResult(false, sessionError);

        var workspaces = await FetchWorkspacesAsync(session.AccessToken, ct);
        if (!workspaces.Ok) return new CloudConnectionResult(false, workspaces.Error);

        var existingLink = _store.GetLink(localCompany.Id, user.Id, session.UserId);
        if (workspaces.Items.Count == 0)
        {
            var created = await _gateway.RpcAsync("create_company", new
            {
                p_name = localCompany.Name,
                p_owner_name = user.FullName,
                p_sector = localCompany.Sector,
                p_currency = localCompany.Currency,
                p_vat_rate = localCompany.DefaultVatRate
            }, session.AccessToken, ct);
            if (!created.Ok)
                return new CloudConnectionResult(false, "Création de l'espace cloud impossible : " + created.Error);
            workspaces = await FetchWorkspacesAsync(session.AccessToken, ct);
            if (!workspaces.Ok || workspaces.Items.Count == 0)
                return new CloudConnectionResult(false, "Espace cloud introuvable après création.");
        }

        // Fail closed: never attach a local company to an arbitrary workspace.
        (string CompanyId, string Name, string Role, string Currency) chosen;
        if (existingLink is not null)
        {
            chosen = workspaces.Items.FirstOrDefault(w => w.CompanyId == existingLink.CloudCompanyId);
            if (string.IsNullOrWhiteSpace(chosen.CompanyId))
                return new CloudConnectionResult(false,
                    "L'espace cloud déjà associé n'est plus accessible. Aucune réassociation automatique n'a été effectuée. Vérifiez le compte ou demandez une réparation du lien.");
        }
        else
        {
            if (workspaces.Items.Count != 1)
                return new CloudConnectionResult(false,
                    "Plusieurs espaces cloud sont disponibles. Sélectionnez explicitement l'entreprise à associer avant de continuer.");
            chosen = workspaces.Items[0];
        }
        var deviceId = string.IsNullOrWhiteSpace(existingLink?.CloudDeviceId)
            ? Guid.NewGuid().ToString()
            : existingLink!.CloudDeviceId;

        var reg = await _gateway.RpcAsync("register_device", new
        {
            p_company_id = chosen.CompanyId,
            p_device_id = deviceId,
            p_device_name = Environment.MachineName,
            p_platform = "WINDOWS"
        }, session.AccessToken, ct);
        if (!reg.Ok)
            return new CloudConnectionResult(false, "Appareil refusé : " + reg.Error);

        // L'identifiant effectif est celui renvoyé par la base (source de vérité) :
        // on conserve l'ID réellement enregistré pour les sync_push ultérieurs.
        var dbDeviceId = deviceId;
        string? dbApproval = null;
        if (reg.Data is { ValueKind: JsonValueKind.Array } arr && arr.GetArrayLength() > 0)
        {
            var row = arr[0];
            if (row.TryGetProperty("device_id", out var didEl) && didEl.ValueKind == JsonValueKind.String)
            {
                var parsed = didEl.GetString();
                if (!string.IsNullOrWhiteSpace(parsed)) dbDeviceId = parsed!;
            }
            if (row.TryGetProperty("approval_status", out var stEl) && stEl.ValueKind == JsonValueKind.String)
                dbApproval = stEl.GetString();
        }
        var approval = dbApproval ?? "APPROUVÉ";

        var link = new CloudWorkspaceLink(
            localCompany.Id, chosen.CompanyId, chosen.Role, dbDeviceId,
            existingLink?.CursorUpdatedAt ?? 0, existingLink?.CursorEntityType ?? "", existingLink?.CursorId ?? "",
            user.Id, session.UserId, session.Email);
        _store.SaveLink(link);

        if (approval == "EN_ATTENTE")
            return new CloudConnectionResult(false, "Cet appareil attend l'approbation d'un administrateur.", chosen.CompanyId, chosen.Role, true);

        return new CloudConnectionResult(true,
            $"Connecté à l'espace « {chosen.Name} » ({chosen.Role}).", chosen.CompanyId, chosen.Role);
    }

    /// <summary>
    /// First sign-in on a clean Windows installation for a pre-existing cloud member.
    /// Creates a local cache only after confirming exactly one active cloud workspace;
    /// the local role is copied from the server, never assumed to be Owner.
    /// </summary>
    public async Task<CloudBootstrapResult> BootstrapSingleWorkspaceAsync(
        DatabaseService db, string email, string password, string fullName, CancellationToken ct = default)
    {
        if (!IsConfigured)
            return new CloudBootstrapResult(false, null, null, false, false,
                "Connexion cloud non configurée sur cette version.");

        var normalizedEmail = (email ?? "").Trim().ToLowerInvariant();
        if (db.HasLocalAccount(normalizedEmail))
            return new CloudBootstrapResult(false, null, null, false, false,
                "Ce compte existe déjà localement. Utilisez la connexion locale.");

        var (session, sessionError) = await EnsureSessionAsync(
            normalizedEmail, password, fullName, allowSignUp: false, ct);
        if (session is null)
            return new CloudBootstrapResult(false, null, null, false, false, sessionError);

        var workspaces = await FetchWorkspacesAsync(session.AccessToken, ct);
        if (!workspaces.Ok)
            return new CloudBootstrapResult(false, null, null, false, false,
                "Compte cloud authentifié, mais impossible de lire ses entreprises : " + workspaces.Error);

        if (workspaces.Items.Count == 0)
            return new CloudBootstrapResult(false, null, null, false, false,
                "Compte cloud reconnu, mais aucun espace entreprise ne lui est associé. Demandez au propriétaire une invitation ou un jeton d'appairage. Aucun espace local n'a été créé.");

        if (workspaces.Items.Count > 1)
            return new CloudBootstrapResult(false, null, null, false, false,
                "Ce compte appartient à plusieurs entreprises. La sélection multi-entreprise sur un nouvel appareil n'est pas encore disponible. Aucun lien arbitraire ni espace local n'a été créé.");

        var workspace = workspaces.Items[0];
        (UserAccountEntity User, CompanyEntity Company) local;
        try
        {
            local = db.RegisterOwnerWorkspace(
                workspace.Name,
                "Services",
                string.IsNullOrWhiteSpace(fullName) ? normalizedEmail.Split('@')[0] : fullName.Trim(),
                normalizedEmail,
                password,
                workspace.Currency);
            var mirroredUser = db.SetLocalUserRoleFromCloud(local.Company.Id, local.User.Id, workspace.Role);
            local = (mirroredUser, local.Company);
        }
        catch (Exception ex)
        {
            return new CloudBootstrapResult(false, null, null, false, false,
                "Authentification cloud réussie, mais création du cache local impossible : " + ex.Message);
        }

        var connection = await ConnectAsync(db, local.Company, local.User, password, allowSignUp: false, ct);
        if (connection.Connected)
        {
            var sync = await SyncAsync(db, local.Company.Id, local.User.FullName, local.User.Id, ct);
            var message = sync.Success
                ? $"{connection.Message} {sync.Message}"
                : $"{connection.Message} Synchronisation différée : {sync.Message}";
            return new CloudBootstrapResult(true, local.User, local.Company, true, false, message);
        }

        if (connection.PendingApproval)
            return new CloudBootstrapResult(true, local.User, local.Company, false, true,
                connection.Message + " Les données locales sont prêtes ; la synchronisation attend l'approbation.");

        return new CloudBootstrapResult(true, local.User, local.Company, false, false,
            "Compte et entreprise récupérés localement. Connexion cloud différée : " + connection.Message);
    }

    private async Task<(CloudSession? Session, CloudWorkspaceLink? Link, string Error)> GetLinkedSessionAsync(
        string localCompanyId, string localUserId, CancellationToken ct)
    {
        var stored = _store.LoadSession();
        if (stored is null || string.IsNullOrWhiteSpace(stored.UserId))
            return (null, null, "Session cloud absente. Reconnectez-vous.");
        var (session, error) = await EnsureSessionAsync(stored.Email, null, "", allowSignUp: false, ct);
        if (session is null) return (null, null, error);
        var link = _store.GetLink(localCompanyId, localUserId, session.UserId);
        return link is null
            ? (session, null, "Aucun lien cloud pour ce compte et cette entreprise.")
            : (session, link, "");
    }

    public async Task<CloudPairingResult> CreatePairingTokenAsync(
        string localCompanyId, string localUserId, string roleToGrant = "GESTIONNAIRE",
        CancellationToken ct = default)
    {
        var (session, link, error) = await GetLinkedSessionAsync(localCompanyId, localUserId, ct);
        if (session is null || link is null)
            return new CloudPairingResult(false, null, error);

        var role = roleToGrant is "ADMIN" or "GESTIONNAIRE" or "LECTEUR"
            ? roleToGrant : "GESTIONNAIRE";
        var result = await _gateway.RpcAsync("create_pairing_token", new
        {
            p_company_id = link.CloudCompanyId,
            p_role_to_grant = role
        }, session.AccessToken, ct);
        if (!result.Ok || result.Data is not { ValueKind: JsonValueKind.Array } rows || rows.GetArrayLength() == 0)
            return new CloudPairingResult(false, null,
                "Création du jeton refusée par le serveur : " + (result.Error.Length == 0 ? "Réponse invalide." : result.Error));

        var row = rows[0];
        var id = row.TryGetProperty("id", out var idElement) ? idElement.GetString() ?? "" : "";
        var token = row.TryGetProperty("token", out var tokenElement) ? tokenElement.GetString() ?? "" : "";
        var expiresAt = row.TryGetProperty("expires_at", out var expiresElement) && expiresElement.TryGetInt64(out var value)
            ? value : 0;
        if (string.IsNullOrWhiteSpace(id) || string.IsNullOrWhiteSpace(token) || expiresAt <= Formatters.NowMs())
            return new CloudPairingResult(false, null, "Le serveur a renvoyé un jeton d'appairage invalide.");

        return new CloudPairingResult(true,
            new PairingTokenState(token, expiresAt, localCompanyId, RemoteTokenId: id),
            $"Jeton d'appairage créé sur le serveur (rôle : {role}). Expiration dans 5 minutes.");
    }

    public async Task<(bool Success, string Message)> RecoverPasswordAsync(string email)
    {
        if (!IsConfigured) return (false, "Service cloud non configuré sur cette version.");
        if (string.IsNullOrWhiteSpace(email)) return (false, "Adresse e-mail requise.");
        return await _gateway.RecoverPasswordAsync(email);
    }

    public async Task<(bool Success, string Message)> SetDeviceApprovalAsync(
        string localCompanyId, string localUserId, string deviceId, bool approve, CancellationToken ct = default)
    {
        var (session, link, error) = await GetLinkedSessionAsync(localCompanyId, localUserId, ct);
        if (session is null || link is null) return (false, error);
        if (!Guid.TryParse(deviceId, out var deviceGuid))
            return (false, "Identifiant d'appareil serveur invalide : synchronisez les appareils avant de modifier l'approbation.");
        var result = await _gateway.RpcAsync("set_device_approval",
            new { p_device_id = deviceGuid, p_approved = approve }, session.AccessToken, ct);
        if (!result.Ok)
            return (false, "Le serveur a refusé l'opération : " + result.Error);
        return (true, approve ? "Appareil approuvé sur le serveur." : "Appareil révoqué sur le serveur. La synchronisation cloud de cet appareil est bloquée.");
    }

    public async Task<(bool Success, string Message)> RevokePairingTokenAsync(
        string localCompanyId, string localUserId, PairingTokenState pairing, CancellationToken ct = default)
    {
        if (string.IsNullOrWhiteSpace(pairing.RemoteTokenId))
            return (false, "Ce jeton n'a pas d'identifiant serveur ; aucun faux succès n'a été affiché.");

        var (session, link, error) = await GetLinkedSessionAsync(localCompanyId, localUserId, ct);
        if (session is null || link is null) return (false, error);

        var result = await _gateway.RpcAsync("revoke_pairing_token",
            new { p_id = pairing.RemoteTokenId }, session.AccessToken, ct);
        return result.Ok
            ? (true, "Jeton d'appairage révoqué sur le serveur.")
            : (false, "Révocation refusée par le serveur : " + result.Error);
    }

    private async Task<(bool Ok, List<(string CompanyId, string Name, string Role, string Currency)> Items, string Error)> FetchWorkspacesAsync(string token, CancellationToken ct)
    {
        var items = new List<(string, string, string, string)>();
        var res = await _gateway.RpcAsync("get_my_workspaces", new { }, token, ct);
        if (!res.Ok) return (false, items, res.Error);
        if (res.Data is { ValueKind: JsonValueKind.Array } arr)
        {
            foreach (var w in arr.EnumerateArray())
            {
                var cid = w.TryGetProperty("company_id", out var c) ? c.GetString() ?? "" : "";
                var name = w.TryGetProperty("name", out var n) ? n.GetString() ?? "" : "";
                var role = w.TryGetProperty("role", out var r) ? r.GetString() ?? "LECTEUR" : "LECTEUR";
                var currency = w.TryGetProperty("currency", out var cur) ? cur.GetString() ?? "DZD" : "DZD";
                if (!string.IsNullOrWhiteSpace(cid)) items.Add((cid, name, role, currency));
            }
        }
        return (true, items, "");
    }

    // ===================== Synchronisation bidirectionnelle =====================

    public async Task<CloudSyncSummary> SyncAsync(
        DatabaseService db,
        string localCompanyId,
        string actorName,
        string localUserId,
        CancellationToken ct = default)
    {
        if (!IsConfigured)
            return new CloudSyncSummary(false, 0, 0, 0, 0, 0, 0, "Synchronisation non configurée.");
        var session = _store.LoadSession();
        if (session is null || string.IsNullOrWhiteSpace(session.UserId))
            return new CloudSyncSummary(false, 0, 0, 0, 0, 0, 0, "Session expirée. Reconnectez-vous à l'application.");
        var link = _store.GetLink(localCompanyId, localUserId, session.UserId);
        if (link is null)
            return new CloudSyncSummary(false, 0, 0, 0, 0, 0, 0, "Lien cloud introuvable pour ce compte. Reconnectez-vous.");

        if (session.ExpiresAtMs <= Formatters.NowMs() + 5000)
        {
            var refreshed = await _gateway.RefreshAsync(session.RefreshToken, ct);
            if (!refreshed.Ok || refreshed.Session is null ||
                !string.Equals(refreshed.Session.UserId, session.UserId, StringComparison.Ordinal) ||
                !SessionMatchesEmail(refreshed.Session, session.Email))
            {
                _store.ClearSession();
                return new CloudSyncSummary(false, 0, 0, 0, 0, 0, 0, "Session cloud renouvelée pour une autre identité ou expirée. Reconnectez-vous.");
            }
            session = refreshed.Session;
            _store.SaveSession(session);
        }

        int pushed = 0, duplicates = 0, conflicts = 0, pulled = 0, docsUp = 0, docsDown = 0;
        var token = session.AccessToken;

        // Preserve legacy/unknown outbox entries instead of guessing a server base version.
        db.CoalescePendingOutbox(localCompanyId);
        foreach (var unbased in db.GetOutbox(localCompanyId)
                     .Where(o => (o.Status == "EN_ATTENTE" || o.Status == "ÉCHEC") && o.BaseVersion < 0))
        {
            db.MarkOutboxStatus(unbased.Id, "CONFLIT",
                "Version serveur de référence inconnue. La modification locale est conservée et doit être réconciliée.");
            db.RecordConflictForEntity(new SyncConflictEntity(
                Formatters.NewUuid(), localCompanyId, NormalizeEntityType(unbased.EntityType), unbased.EntityId,
                $"{unbased.EntityType} {unbased.EntityId[..Math.Min(8, unbased.EntityId.Length)]}",
                unbased.PayloadJson,
                "Base serveur inconnue : aucune écriture automatique n'a été tentée.",
                false, "", Formatters.NowMs(), "", -1));
            conflicts++;
        }

        // ----- 1) Push des opérations locales en attente -----
        for (var batch = 0; batch < 10; batch++)
        {
            var pending = db.GetOutbox(localCompanyId)
                .Where(o => (o.Status == "EN_ATTENTE" || o.Status == "ÉCHEC") && o.BaseVersion >= 0)
                .OrderBy(o => o.CreatedAt)
                .Take(200)
                .ToList();
            if (pending.Count == 0) break;

            var operations = pending.Select(o => new
            {
                id = o.Id,
                entityType = NormalizeEntityType(o.EntityType),
                entityId = o.EntityId,
                operation = o.Operation,
                idempotencyKey = o.IdempotencyKey,
                baseVersion = o.BaseVersion,
                payload = ParsePayload(o.PayloadJson)
            }).ToList();

            var pushRes = await _gateway.RpcAsync("sync_push", new
            {
                p_company_id = link.CloudCompanyId,
                p_device_id = Guid.TryParse(link.CloudDeviceId, out var devGuid) ? devGuid : (Guid?)null,
                p_operations = operations
            }, token, ct);

            if (!pushRes.Ok)
            {
                await TryRefreshAfterUnauthorizedAsync(pushRes.StatusCode, session, ct);
                return new CloudSyncSummary(false, pushed, duplicates, conflicts, pulled, docsUp, docsDown,
                    $"Connexion perdue pendant l'envoi : {pushRes.Error} Vos modifications restent en attente.");
            }

            var results = new Dictionary<string, JsonElement>();
            if (pushRes.Data is { ValueKind: JsonValueKind.Object } root &&
                root.TryGetProperty("results", out var resArr) && resArr.ValueKind == JsonValueKind.Array)
            {
                foreach (var item in resArr.EnumerateArray())
                {
                    var key = item.TryGetProperty("id", out var idEl) ? idEl.GetString() ?? "" : "";
                    if (!string.IsNullOrEmpty(key)) results[key] = item;
                }
            }

            foreach (var op in pending)
            {
                if (!results.TryGetValue(op.Id, out var item)) continue;
                var status = item.TryGetProperty("status", out var stEl) ? stEl.GetString() ?? "" : "";
                var message = item.TryGetProperty("message", out var mEl) ? mEl.GetString() ?? "" : "";
                if (status is "APPLIED" or "DUPLICATE" or "CONFLICT")
                {
                    var serverVersion = item.TryGetProperty("version", out var serverVersionElement) &&
                                        serverVersionElement.TryGetInt32(out var parsedVersion)
                        ? parsedVersion
                        : item.TryGetProperty("serverVersion", out var serverVersionFallback) &&
                          serverVersionFallback.TryGetInt32(out var fallbackVersion)
                            ? fallbackVersion : -1;
                    if (serverVersion >= 0)
                        db.RecordServerVersion(localCompanyId, NormalizeEntityType(op.EntityType), op.EntityId, serverVersion);
                }
                switch (status)
                {
                    case "APPLIED":
                        if (NormalizeEntityType(op.EntityType) == "DOCUMENT")
                        {
                            var (okDoc, errDoc) = await UploadDocumentAsync(db, link, token, op, ct);
                            if (okDoc) { db.MarkOutboxStatus(op.Id, "SYNCHRONISÉ"); docsUp++; pushed++; }
                            else db.MarkOutboxStatus(op.Id, "ÉCHEC", errDoc);
                        }
                        else
                        {
                            db.MarkOutboxStatus(op.Id, "SYNCHRONISÉ");
                            pushed++;
                        }
                        break;
                    case "DUPLICATE":
                        if (NormalizeEntityType(op.EntityType) == "DOCUMENT")
                        {
                            var (okDoc, errDoc) = await UploadDocumentAsync(db, link, token, op, ct);
                            if (!okDoc)
                            {
                                db.MarkOutboxStatus(op.Id, "ÉCHEC", errDoc);
                                break;
                            }
                            docsUp++;
                        }
                        db.MarkOutboxStatus(op.Id, "SYNCHRONISÉ");
                        duplicates++;
                        break;
                    case "CONFLICT":
                    {
                        var eType = item.TryGetProperty("entityType", out var etEl) ? etEl.GetString() ?? "" : op.EntityType;
                        var eId = item.TryGetProperty("entityId", out var eiEl) ? eiEl.GetString() ?? "" : op.EntityId;
                        var serverConflict = await FindServerConflictAsync(
                            link.CloudCompanyId, NormalizeEntityType(eType), eId, link.CloudDeviceId, token, ct);
                        var messageText = string.IsNullOrWhiteSpace(message) ? "Version divergente" : message;
                        db.MarkOutboxEntityStatus(localCompanyId, eId, "CONFLIT", messageText);
                        db.RecordConflictForEntity(new SyncConflictEntity(
                            Formatters.NewUuid(), localCompanyId, eType, eId,
                            $"{eType} {eId[..Math.Min(8, eId.Length)]}",
                            op.PayloadJson,
                            serverConflict.ServerSummary ?? messageText,
                            false, "", Formatters.NowMs(), serverConflict.ConflictId, op.BaseVersion));
                        conflicts++;
                        break;
                    }
                    default:
                        db.MarkOutboxStatus(op.Id, "ÉCHEC", string.IsNullOrWhiteSpace(message) ? "Rejeté par le serveur" : message);
                        break;
                }
            }
        }

        // ----- 2) Pull des changements distants et application locale -----
        var cursorAt = link.CursorUpdatedAt;
        var cursorType = link.CursorEntityType;
        var cursorId = link.CursorId;
        for (var page = 0; page < 50; page++)
        {
            var pullRes = await _gateway.RpcAsync("sync_pull", new
            {
                p_company_id = link.CloudCompanyId,
                p_since = cursorAt,
                p_since_type = cursorType,
                p_since_id = cursorId,
                p_limit = 200,
                p_device_id = Guid.TryParse(link.CloudDeviceId, out var pullDevGuid) ? pullDevGuid : (Guid?)null
            }, token, ct);

            if (!pullRes.Ok)
                return new CloudSyncSummary(false, pushed, duplicates, conflicts, pulled, docsUp, docsDown,
                    $"Envoi OK ({pushed}), mais réception interrompue : {pullRes.Error}");

            if (pullRes.Data is not { ValueKind: JsonValueKind.Object } body)
                return new CloudSyncSummary(false, pushed, duplicates, conflicts, pulled, docsUp, docsDown,
                    "Réponse de réception invalide : format JSON inattendu.");
            var changes = body.TryGetProperty("changes", out var chEl) && chEl.ValueKind == JsonValueKind.Array ? chEl : default;
            var lastAppliedAt = cursorAt;
            var lastAppliedType = cursorType;
            var lastAppliedId = cursorId;
            if (changes.ValueKind == JsonValueKind.Array)
            {
                foreach (var change in changes.EnumerateArray())
                {
                    if (change.ValueKind != JsonValueKind.Object)
                        return new CloudSyncSummary(false, pushed, duplicates, conflicts, pulled, docsUp, docsDown,
                            "Changement cloud invalide : objet manquant.");
                    var entityType = change.TryGetProperty("entityType", out var et) ? et.GetString() ?? "" : "";
                    var id = change.TryGetProperty("id", out var idEl) ? idEl.GetString() ?? "" : "";
                    if (string.IsNullOrEmpty(entityType) || string.IsNullOrEmpty(id))
                        return new CloudSyncSummary(false, pushed, duplicates, conflicts, pulled, docsUp, docsDown,
                            "Changement cloud invalide : identifiant ou type manquant.");
                    // Keep local edits, but never block later records/pages behind this conflict.
                    if (db.HasPendingOutboxForEntity(localCompanyId, id))
                    {
                        var localOutbox = db.GetOutbox(localCompanyId)
                            .Where(o => o.EntityId == id && (o.Status == "EN_ATTENTE" || o.Status == "ÉCHEC" || o.Status == "CONFLIT"))
                            .OrderBy(o => o.CreatedAt)
                            .FirstOrDefault();
                        var remoteVersion = change.TryGetProperty("version", out var remoteVersionEl) &&
                                            remoteVersionEl.TryGetInt32(out var remoteVersionValue)
                            ? remoteVersionValue : 0;
                        var remotePayload = change.TryGetProperty("payload", out var remotePayloadEl) &&
                                            remotePayloadEl.ValueKind == JsonValueKind.Object
                            ? remotePayloadEl.GetRawText() : "{}";
                        db.RecordConflictForEntity(new SyncConflictEntity(
                            Formatters.NewUuid(), localCompanyId, entityType, id,
                            $"{entityType} {id[..Math.Min(8, id.Length)]}",
                            localOutbox?.PayloadJson ?? "Modification locale en attente",
                            remotePayload,
                            false, "", Formatters.NowMs(), "", localOutbox?.BaseVersion ?? -1));
                        lastAppliedAt = change.TryGetProperty("updatedAt", out var pendingAt) && pendingAt.TryGetInt64(out var pendingAtValue)
                            ? pendingAtValue : lastAppliedAt;
                        lastAppliedType = entityType;
                        lastAppliedId = id;
                        conflicts++;
                        continue;
                    }
                    var payload = change.TryGetProperty("payload", out var pEl) ? pEl : default;
                    if (payload.ValueKind != JsonValueKind.Object)
                        return new CloudSyncSummary(false, pushed, duplicates, conflicts, pulled, docsUp, docsDown,
                            $"Changement cloud invalide : contenu manquant pour {entityType}/{id}.");
                    var version = change.TryGetProperty("version", out var vEl) && vEl.TryGetInt32(out var v) ? v : 1;
                    var isDeleted = change.TryGetProperty("isDeleted", out var dEl) && dEl.ValueKind == JsonValueKind.True;
                    long? deletedAt = change.TryGetProperty("deletedAt", out var daEl) && daEl.ValueKind == JsonValueKind.Number && daEl.TryGetInt64(out var da) ? da : null;
                    var updatedAt = change.TryGetProperty("updatedAt", out var uEl) && uEl.TryGetInt64(out var u) ? u : Formatters.NowMs();
                    if (db.ApplyRemoteChange(localCompanyId, entityType, id, payload, version, isDeleted, deletedAt, updatedAt))
                        pulled++;
                    lastAppliedAt = updatedAt;
                    lastAppliedType = entityType;
                    lastAppliedId = id;
                }
            }

            if (body.TryGetProperty("nextCursor", out var nc) && nc.ValueKind == JsonValueKind.Object)
            {
                cursorAt = nc.TryGetProperty("updatedAt", out var cu) && cu.TryGetInt64(out var cuv) ? cuv : cursorAt;
                cursorType = nc.TryGetProperty("entityType", out var ctEl) ? ctEl.GetString() ?? cursorType : cursorType;
                cursorId = nc.TryGetProperty("id", out var ciEl) ? ciEl.GetString() ?? cursorId : cursorId;
            }
            var hasMore = body.TryGetProperty("hasMore", out var hm) && hm.ValueKind == JsonValueKind.True;
            link = link with { CursorUpdatedAt = cursorAt, CursorEntityType = cursorType, CursorId = cursorId };
            _store.SaveLink(link);
            if (!hasMore) break;
        }

        // ----- 3) Documents : téléchargement des pièces manquantes -----
        var docsFailed = 0;
        try
        {
            var docsRes = await _gateway.SelectAsync(
                $"documents?select=id,title,file_name,file_type,size_bytes,sha256_hash,storage_path,created_at&company_id=eq.{link.CloudCompanyId}&order=created_at.desc&limit=500",
                token, ct);
            if (docsRes.Ok && docsRes.Data is { ValueKind: JsonValueKind.Array } docsArr)
            {
                var localDocs = db.GetDocuments(localCompanyId, includeDeleted: true).ToDictionary(d => d.Id);
                foreach (var d in docsArr.EnumerateArray())
                {
                    var id = d.TryGetProperty("id", out var idEl) ? idEl.GetString() ?? "" : "";
                    if (string.IsNullOrEmpty(id)) continue;
                    if (localDocs.TryGetValue(id, out var existing) && !string.IsNullOrEmpty(existing.LocalPath) && File.Exists(existing.LocalPath))
                        continue;
                    var storagePath = d.TryGetProperty("storage_path", out var spEl) ? spEl.GetString() ?? "" : "";
                    var fileName = d.TryGetProperty("file_name", out var fnEl) ? fnEl.GetString() ?? "document" : "document";
                    var hash = d.TryGetProperty("sha256_hash", out var hsEl) ? hsEl.GetString() ?? "" : "";
                    if (string.IsNullOrEmpty(storagePath)) continue;
                    var dl = await _gateway.DownloadDocumentAsync(storagePath, token, ct);
                    if (!dl.Ok || dl.Bytes is null) { docsFailed++; continue; }
                    if (!string.IsNullOrEmpty(hash) && !SecurityService.Sha256Hex(dl.Bytes).Equals(hash, StringComparison.OrdinalIgnoreCase))
                    { docsFailed++; continue; } // fichier altéré : ignoré
                    var safeName = new string(fileName.Select(ch => char.IsLetterOrDigit(ch) || ch is '.' or '_' or '-' ? ch : '_').ToArray());
                    var dir = Path.Combine(db.DocumentsDirectory, localCompanyId);
                    Directory.CreateDirectory(dir);
                    var dest = Path.GetFullPath(Path.Combine(dir, $"{id}_{safeName}"));
                    if (!dest.StartsWith(Path.GetFullPath(dir) + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase)) { docsFailed++; continue; }
                    File.WriteAllBytes(dest, dl.Bytes);
                    var created = d.TryGetProperty("created_at", out var crEl) && crEl.TryGetInt64(out var cr) ? cr : Formatters.NowMs();
                    db.UpsertRemoteDocument(new DocAttachmentEntity(
                        id, localCompanyId,
                        d.TryGetProperty("title", out var tEl) ? tEl.GetString() ?? fileName : fileName,
                        fileName,
                        d.TryGetProperty("file_type", out var ftEl) ? ftEl.GetString() ?? "UNKNOWN" : "UNKNOWN",
                        "Administratif", "GÉNÉRAL", "", dl.Bytes.Length, dest, hash, 1, SyncStates.Synced, false, null, created));
                    docsDown++;
                }
            }
            else
            {
                docsFailed++;
            }
        }
        catch
        {
            // Une erreur de pièce jointe ne doit jamais être annoncée comme une synchronisation complète.
            docsFailed++;
        }

        var syncedAt = Formatters.NowMs();
        var msg = $"Synchronisation {(docsFailed == 0 ? "terminée" : "partielle")} : {pushed} envoyé(s), {duplicates} doublon(s), {conflicts} conflit(s), {pulled} reçu(s)" +
                  (docsDown > 0 ? $", {docsDown} document(s) téléchargé(s)" : "") +
                  (docsFailed > 0 ? $", {docsFailed} échec(s) de téléchargement" : "") + ".";
        return new CloudSyncSummary(docsFailed == 0, pushed, duplicates, conflicts, pulled, docsUp, docsDown, msg, docsFailed == 0 ? syncedAt : null);
    }

    private sealed record RemoteRecord(
        bool Exists,
        string EntityType,
        string Id,
        JsonElement Payload,
        int Version,
        bool IsDeleted,
        long? DeletedAt,
        long UpdatedAt);

    private async Task<(bool Ok, RemoteRecord? Record, string Error)> GetServerRecordAsync(
        string cloudCompanyId,
        string entityType,
        string entityId,
        string token,
        CancellationToken ct)
    {
        var query =
            "business_records?select=entity_type,id,payload_json,version,is_deleted,deleted_at,updated_at" +
            $"&company_id=eq.{Uri.EscapeDataString(cloudCompanyId)}" +
            $"&entity_type=eq.{Uri.EscapeDataString(NormalizeEntityType(entityType))}" +
            $"&id=eq.{Uri.EscapeDataString(entityId)}&limit=1";
        var result = await _gateway.SelectAsync(query, token, ct);
        if (!result.Ok) return (false, null, result.Error);
        if (result.Data is not { ValueKind: JsonValueKind.Array } rows || rows.GetArrayLength() == 0)
            return (true, new RemoteRecord(false, NormalizeEntityType(entityType), entityId, default, 0, false, null, 0), "");
        var row = rows[0];
        var payload = row.TryGetProperty("payload_json", out var payloadElement) ? payloadElement.Clone() : default;
        var version = row.TryGetProperty("version", out var versionElement) && versionElement.TryGetInt32(out var versionValue)
            ? versionValue : 0;
        var deleted = row.TryGetProperty("is_deleted", out var deletedElement) && deletedElement.ValueKind == JsonValueKind.True;
        long? deletedAt = row.TryGetProperty("deleted_at", out var deletedAtElement) &&
                          deletedAtElement.ValueKind == JsonValueKind.Number &&
                          deletedAtElement.TryGetInt64(out var deletedAtValue)
            ? deletedAtValue : null;
        var updatedAt = row.TryGetProperty("updated_at", out var updatedElement) && updatedElement.TryGetInt64(out var updatedValue)
            ? updatedValue : Formatters.NowMs();
        return (true, new RemoteRecord(true, NormalizeEntityType(entityType), entityId, payload, version, deleted, deletedAt, updatedAt), "");
    }

    private static void ApplyServerRecord(DatabaseService db, string localCompanyId, RemoteRecord record)
    {
        if (record.Exists && record.Payload.ValueKind == JsonValueKind.Object)
        {
            db.ApplyRemoteChange(localCompanyId, record.EntityType, record.Id, record.Payload,
                record.Version, record.IsDeleted, record.DeletedAt, record.UpdatedAt);
        }
        else
        {
            db.RemoveLocalEntityForConflict(localCompanyId, record.EntityType, record.Id);
        }
    }

    /// <summary>
    /// Resolves a local conflict through the server RPC when a server conflict row exists.
    /// Legacy/local-only conflicts are explicitly rebased on the version read from the server;
    /// the next push remains protected by the server's atomic baseVersion check.
    /// </summary>
    public async Task<CloudSyncSummary> ResolveConflictAsync(
        DatabaseService db,
        string localCompanyId,
        string localUserId,
        string actorName,
        SyncConflictEntity conflict,
        bool keepLocal,
        CancellationToken ct = default)
    {
        var session = _store.LoadSession();
        if (session is null || string.IsNullOrWhiteSpace(session.UserId) ||
            !SessionMatchesEmail(session, session.Email))
            return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0, "Session cloud absente ou invalide. Reconnectez-vous.");

        var link = _store.GetLink(localCompanyId, localUserId, session.UserId);
        if (link is null)
            return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0, "Lien cloud de ce compte introuvable.");
        if (!Guid.TryParse(link.CloudDeviceId, out var deviceId))
            return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0, "Identifiant de l'appareil cloud invalide.");

        if (session.ExpiresAtMs <= Formatters.NowMs() + 5000)
        {
            var refreshed = await _gateway.RefreshAsync(session.RefreshToken, ct);
            if (!refreshed.Ok || refreshed.Session is null ||
                !string.Equals(refreshed.Session.UserId, session.UserId, StringComparison.Ordinal) ||
                !SessionMatchesEmail(refreshed.Session, session.Email))
            {
                _store.ClearSession();
                return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0, "Session expirée ou identité différente. Reconnectez-vous.");
            }
            session = refreshed.Session;
            _store.SaveSession(session);
        }

        var server = await GetServerRecordAsync(link.CloudCompanyId, conflict.EntityType, conflict.EntityId, session.AccessToken, ct);
        if (!server.Ok || server.Record is null)
            return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0, "Lecture de la version serveur impossible : " + server.Error);

        if (!string.IsNullOrWhiteSpace(conflict.RemoteConflictId) &&
            Guid.TryParse(conflict.RemoteConflictId, out var conflictId))
        {
            var resolution = keepLocal ? "KEEP_LOCAL" : "KEEP_SERVER";
            var resolved = await _gateway.RpcAsync("resolve_sync_conflict", new
            {
                p_conflict_id = conflictId,
                p_device_id = deviceId,
                p_resolution = resolution
            }, session.AccessToken, ct);
            if (!resolved.Ok)
                return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0,
                    "Le serveur a refusé la résolution. Le conflit local est conservé : " + resolved.Error);

            // The RPC is authoritative. Re-read its resulting record before changing local state.
            var latest = await GetServerRecordAsync(link.CloudCompanyId, conflict.EntityType, conflict.EntityId, session.AccessToken, ct);
            if (!latest.Ok || latest.Record is null)
                return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0,
                    "Résolution serveur acceptée, mais récupération de l'enregistrement interrompue. Le conflit local reste disponible.");
            if (latest.Record.Exists)
                ApplyServerRecord(db, localCompanyId, latest.Record);
            else if (!keepLocal)
                ApplyServerRecord(db, localCompanyId, latest.Record);
            else
                return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0,
                    "Le serveur n'a pas retourné la ligne après KEEP_LOCAL. La copie locale est conservée pour une nouvelle vérification.");
            db.MarkOutboxEntityStatus(localCompanyId, conflict.EntityId,
                keepLocal ? "SYNCHRONISÉ" : "SUPERSEDED",
                keepLocal ? "Résolution serveur KEEP_LOCAL" : "Résolution serveur KEEP_SERVER");
            db.ResolveConflict(localCompanyId, actorName, conflict, keepLocal ? "GARDER_LOCAL" : "GARDER_SERVEUR");
            return new CloudSyncSummary(true, keepLocal ? 1 : 0, 0, 0, 1, 0, 0,
                keepLocal ? "Conflit résolu : modification locale appliquée au serveur." : "Conflit résolu : version serveur restaurée.",
                Formatters.NowMs());
        }

        if (keepLocal)
        {
            var queued = db.RequeueLocalConflict(localCompanyId, actorName, conflict,
                server.Record.Exists, server.Record.Version);
            if (!queued)
                return new CloudSyncSummary(false, 0, 0, 1, 0, 0, 0,
                    "Aucune modification locale en attente à rebaser. Les données du conflit sont conservées.");
            return await SyncAsync(db, localCompanyId, actorName, localUserId, ct);
        }

        // A local-only conflict can still be resolved by deliberately accepting the current
        // server snapshot. If no server row exists, the explicit choice removes only the
        // conflicted local entity; it does not delete any other record.
        ApplyServerRecord(db, localCompanyId, server.Record);
        db.MarkOutboxEntityStatus(localCompanyId, conflict.EntityId, "SUPERSEDED", "Résolu : garder la version serveur");
        db.ResolveConflict(localCompanyId, actorName, conflict, "GARDER_SERVEUR");
        return new CloudSyncSummary(true, 0, 0, 0, 1, 0, 0,
            "Conflit résolu : version serveur restaurée.", Formatters.NowMs());
    }

    private async Task<(string ConflictId, string? ServerSummary)> FindServerConflictAsync(
        string cloudCompanyId,
        string entityType,
        string entityId,
        string deviceId,
        string token,
        CancellationToken ct)
    {
        if (!Guid.TryParse(deviceId, out var deviceGuid)) return ("", null);
        var query =
            "sync_conflicts?select=id,server_version,local_payload,server_payload,operation,detected_at" +
            $"&company_id=eq.{Uri.EscapeDataString(cloudCompanyId)}" +
            $"&entity_type=eq.{Uri.EscapeDataString(entityType)}" +
            $"&entity_id=eq.{Uri.EscapeDataString(entityId)}" +
            $"&device_id=eq.{deviceGuid:D}&resolved=eq.false&order=detected_at.desc&limit=1";
        var result = await _gateway.SelectAsync(query, token, ct);
        if (!result.Ok || result.Data is not { ValueKind: JsonValueKind.Array } rows || rows.GetArrayLength() == 0)
            return ("", null);

        var row = rows[0];
        var id = row.TryGetProperty("id", out var idElement) ? idElement.GetString() ?? "" : "";
        var serverSummary = row.TryGetProperty("server_payload", out var payloadElement)
            ? payloadElement.GetRawText()
            : null;
        return (id, serverSummary);
    }

    private async Task<(bool Ok, string Error)> UploadDocumentAsync(
        DatabaseService db, CloudWorkspaceLink link, string token, SyncOutboxEntity op, CancellationToken ct)
    {
        try
        {
            var doc = db.GetDocuments(link.LocalCompanyId, includeDeleted: true).FirstOrDefault(d => d.Id == op.EntityId);
            if (doc is null) return (false, "Document local introuvable.");
            if (string.IsNullOrWhiteSpace(doc.LocalPath) || !File.Exists(doc.LocalPath))
                return (false, "Fichier local introuvable.");
            var bytes = File.ReadAllBytes(doc.LocalPath);
            var sha = SecurityService.Sha256Hex(bytes);
            if (!string.IsNullOrEmpty(doc.Sha256Hash) && !sha.Equals(doc.Sha256Hash, StringComparison.OrdinalIgnoreCase))
                return (false, "Empreinte SHA-256 locale non conforme.");
            var safeName = new string(doc.FileName.Select(ch => char.IsLetterOrDigit(ch) || ch is '.' or '_' or '-' ? ch : '_').ToArray());
            var objectPath = $"{link.CloudCompanyId}/{doc.Id}_{safeName}";
            var up = await _gateway.UploadDocumentAsync(objectPath, bytes, ContentTypeFor(doc.FileType), token, ct);
            if (!up.Ok) return (false, up.Error);
            var reg = await _gateway.RpcAsync("register_document", new
            {
                p_id = doc.Id,
                p_company_id = link.CloudCompanyId,
                p_title = doc.Title,
                p_file_name = doc.FileName,
                p_file_type = doc.FileType,
                p_size_bytes = bytes.Length,
                p_sha256_hash = sha,
                p_storage_path = objectPath
            }, token, ct);
            if (!reg.Ok && !reg.Error.Contains("duplicate key", StringComparison.OrdinalIgnoreCase) &&
                !reg.Error.Contains("existe déjà", StringComparison.OrdinalIgnoreCase))
                return (false, reg.Error);
            return (true, "");
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }
    }

    private static string ContentTypeFor(string fileType) => (fileType ?? "").ToUpperInvariant() switch
    {
        "PDF" => "application/pdf",
        "PNG" => "image/png",
        "JPEG" => "image/jpeg",
        "DOCX" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "XLSX" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "TXT" => "text/plain",
        "CSV" => "text/csv",
        _ => "application/octet-stream"
    };

    private static JsonElement ParsePayload(string raw)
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

    private async Task TryRefreshAfterUnauthorizedAsync(int statusCode, CloudSession session, CancellationToken ct)
    {
        if (statusCode != 401) return;
        var refreshed = await _gateway.RefreshAsync(session.RefreshToken, ct);
        if (refreshed.Ok && refreshed.Session is not null &&
            string.Equals(refreshed.Session.UserId, session.UserId, StringComparison.Ordinal) &&
            SessionMatchesEmail(refreshed.Session, session.Email))
            _store.SaveSession(refreshed.Session);
        else
            _store.ClearSession();
    }
}
