using System.IO;
using System.Text.Json;
using CompanyGuard.Desktop.Models;
using Microsoft.Data.Sqlite;

namespace CompanyGuard.Desktop.Services;

/// <summary>
/// Base locale SQLite (mode WAL) alignée sur le schéma Room Android et le contrat inter-plateformes.
/// Stockée dans %LocalAppData%\CompanyGuard\ pour survivre aux mises à jour de l'application.
/// </summary>
public sealed class DatabaseService
{
    public string DataDirectory { get; }
    public string DatabasePath { get; }
    public string DocumentsDirectory { get; }
    public string BackupsDirectory { get; }
    private readonly string _connectionString;

    public DatabaseService(string? customDataDir = null)
    {
        DataDirectory = customDataDir ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "CompanyGuard"
        );
        Directory.CreateDirectory(DataDirectory);
        DocumentsDirectory = Path.Combine(DataDirectory, "documents");
        BackupsDirectory = Path.Combine(DataDirectory, "backups");
        Directory.CreateDirectory(DocumentsDirectory);
        Directory.CreateDirectory(BackupsDirectory);

        DatabasePath = Path.Combine(DataDirectory, "company_guard_v2.db");
        _connectionString = new SqliteConnectionStringBuilder
        {
            DataSource = DatabasePath,
            Mode = SqliteOpenMode.ReadWriteCreate,
            Cache = SqliteCacheMode.Private,
            Pooling = false
        }.ToString();

        InitializeSchema();
    }

    internal SqliteConnection OpenConnection()
    {
        var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var pragma = conn.CreateCommand();
        pragma.CommandText = "PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;";
        pragma.ExecuteNonQuery();
        return conn;
    }

    private void InitializeSchema()
    {
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = """
            CREATE TABLE IF NOT EXISTS companies (
                id TEXT PRIMARY KEY, name TEXT NOT NULL, sector TEXT NOT NULL DEFAULT 'Services',
                taxId TEXT NOT NULL DEFAULT '', address TEXT NOT NULL DEFAULT '', phone TEXT NOT NULL DEFAULT '',
                email TEXT NOT NULL DEFAULT '', currency TEXT NOT NULL DEFAULT 'DZD',
                defaultVatRate REAL NOT NULL DEFAULT 19.0, workspaceMode TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
                serverUrl TEXT NOT NULL DEFAULT '', createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS user_accounts (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, fullName TEXT NOT NULL, email TEXT NOT NULL UNIQUE,
                role TEXT NOT NULL, passwordHash TEXT NOT NULL, passwordSalt TEXT NOT NULL,
                isCentralAccount INTEGER NOT NULL DEFAULT 0, isActive INTEGER NOT NULL DEFAULT 1,
                lastLoginAt INTEGER NOT NULL, createdAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS connected_devices (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, userId TEXT NOT NULL, deviceName TEXT NOT NULL,
                platform TEXT NOT NULL, pairingCode TEXT NOT NULL DEFAULT '', approvalStatus TEXT NOT NULL DEFAULT 'APPROUVÉ',
                isCurrentDevice INTEGER NOT NULL DEFAULT 0, lastSeenAt INTEGER NOT NULL, lastSyncAt INTEGER,
                isRevoked INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS employees (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, fullName TEXT NOT NULL, jobTitle TEXT NOT NULL,
                department TEXT NOT NULL DEFAULT 'Opérations', phone TEXT NOT NULL DEFAULT '', email TEXT NOT NULL DEFAULT '',
                contractType TEXT NOT NULL DEFAULT 'CDI', status TEXT NOT NULL DEFAULT 'ACTIF', documentExpiryAt INTEGER,
                notes TEXT NOT NULL DEFAULT '', version INTEGER NOT NULL DEFAULT 1, syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
                isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS vehicles (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, registrationNumber TEXT NOT NULL, brand TEXT NOT NULL,
                model TEXT NOT NULL, year INTEGER NOT NULL DEFAULT 2024, mileageKm INTEGER NOT NULL DEFAULT 0,
                assignedEmployee TEXT NOT NULL DEFAULT '', status TEXT NOT NULL DEFAULT 'OPÉRATIONNEL',
                insuranceExpiryAt INTEGER, inspectionExpiryAt INTEGER, nextMaintenanceAt INTEGER,
                totalExpenses REAL NOT NULL DEFAULT 0, notes TEXT NOT NULL DEFAULT '', version INTEGER NOT NULL DEFAULT 1,
                syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY', isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER,
                updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS equipment (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, name TEXT NOT NULL, category TEXT NOT NULL DEFAULT 'Général',
                serialNumber TEXT NOT NULL DEFAULT '', location TEXT NOT NULL DEFAULT '', assignedEmployee TEXT NOT NULL DEFAULT '',
                conditionStatus TEXT NOT NULL DEFAULT 'BON ÉTAT', nextMaintenanceAt INTEGER, notes TEXT NOT NULL DEFAULT '',
                version INTEGER NOT NULL DEFAULT 1, syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
                isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER, updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS contracts (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, title TEXT NOT NULL, partyName TEXT NOT NULL,
                contractType TEXT NOT NULL DEFAULT 'CLIENT', startDateAt INTEGER NOT NULL, endDateAt INTEGER,
                autoRenew INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT 'ACTIF', valueAmount REAL NOT NULL DEFAULT 0,
                notes TEXT NOT NULL DEFAULT '', version INTEGER NOT NULL DEFAULT 1, syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
                isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER, updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS doc_attachments (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, title TEXT NOT NULL, fileName TEXT NOT NULL,
                fileType TEXT NOT NULL, category TEXT NOT NULL DEFAULT 'Administratif',
                linkedEntityType TEXT NOT NULL DEFAULT 'GÉNÉRAL', linkedEntityName TEXT NOT NULL DEFAULT '',
                sizeBytes INTEGER NOT NULL DEFAULT 0, localPath TEXT NOT NULL DEFAULT '', sha256Hash TEXT NOT NULL DEFAULT '',
                version INTEGER NOT NULL DEFAULT 1, syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
                isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER, createdAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS tasks (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '',
                assigneeName TEXT NOT NULL DEFAULT '', priority TEXT NOT NULL DEFAULT 'NORMALE',
                status TEXT NOT NULL DEFAULT 'À FAIRE', dueDateAt INTEGER, version INTEGER NOT NULL DEFAULT 1,
                syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY', isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER,
                updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS appointments (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, title TEXT NOT NULL, location TEXT NOT NULL DEFAULT '',
                assignedEmployee TEXT NOT NULL DEFAULT '', startsAt INTEGER NOT NULL, durationMinutes INTEGER NOT NULL DEFAULT 60,
                recurrence TEXT NOT NULL DEFAULT 'AUCUNE', notes TEXT NOT NULL DEFAULT '', version INTEGER NOT NULL DEFAULT 1,
                syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY', isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER,
                updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS stock_items (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, name TEXT NOT NULL, sku TEXT NOT NULL DEFAULT '',
                category TEXT NOT NULL DEFAULT 'Général', unit TEXT NOT NULL DEFAULT 'unité', quantity REAL NOT NULL DEFAULT 0,
                minThreshold REAL NOT NULL DEFAULT 5, location TEXT NOT NULL DEFAULT 'Dépôt principal',
                supplierName TEXT NOT NULL DEFAULT '', unitPrice REAL NOT NULL DEFAULT 0, version INTEGER NOT NULL DEFAULT 1,
                syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY', isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER,
                updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS stock_movements (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, stockItemId TEXT NOT NULL, itemName TEXT NOT NULL,
                movementType TEXT NOT NULL, quantityDelta REAL NOT NULL, resultingQuantity REAL NOT NULL,
                reason TEXT NOT NULL DEFAULT '', createdAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS invoices (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, invoiceNumber TEXT NOT NULL, customerName TEXT NOT NULL,
                itemsSummary TEXT NOT NULL, subtotalHt REAL NOT NULL, discountPercent REAL NOT NULL DEFAULT 0,
                vatRatePercent REAL NOT NULL DEFAULT 19.0, vatAmount REAL NOT NULL, totalTtc REAL NOT NULL,
                currency TEXT NOT NULL DEFAULT 'DZD', status TEXT NOT NULL DEFAULT 'EN ATTENTE',
                issueDateAt INTEGER NOT NULL, dueDateAt INTEGER, paidAt INTEGER, version INTEGER NOT NULL DEFAULT 1,
                syncState TEXT NOT NULL DEFAULT 'LOCAL_ONLY', isDeleted INTEGER NOT NULL DEFAULT 0, deletedAt INTEGER,
                updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS reminder_states (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, isRead INTEGER NOT NULL DEFAULT 0,
                snoozedUntilAt INTEGER, updatedAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS sync_outbox (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL,
                operation TEXT NOT NULL, payloadJson TEXT NOT NULL, idempotencyKey TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'EN_ATTENTE', attempts INTEGER NOT NULL DEFAULT 0,
                lastError TEXT NOT NULL DEFAULT '', createdAt INTEGER NOT NULL,
                baseVersion INTEGER NOT NULL DEFAULT -1
            );
            CREATE TABLE IF NOT EXISTS sync_conflicts (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL,
                recordTitle TEXT NOT NULL, localSummary TEXT NOT NULL, serverSummary TEXT NOT NULL,
                resolved INTEGER NOT NULL DEFAULT 0, resolution TEXT NOT NULL DEFAULT '', detectedAt INTEGER NOT NULL,
                remoteConflictId TEXT NOT NULL DEFAULT '', baseVersion INTEGER NOT NULL DEFAULT -1
            );
            CREATE TABLE IF NOT EXISTS sync_server_versions (
                companyId TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL,
                serverVersion INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                PRIMARY KEY(companyId, entityType, entityId)
            );
            CREATE TABLE IF NOT EXISTS audit_logs (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, actorName TEXT NOT NULL, module TEXT NOT NULL,
                action TEXT NOT NULL, targetLabel TEXT NOT NULL, createdAt INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS backup_records (
                id TEXT PRIMARY KEY, companyId TEXT NOT NULL, fileName TEXT NOT NULL, filePath TEXT NOT NULL,
                recordCount INTEGER NOT NULL, sizeBytes INTEGER NOT NULL, sha256Checksum TEXT NOT NULL,
                encrypted INTEGER NOT NULL DEFAULT 1, verified INTEGER NOT NULL DEFAULT 1,
                formatVersion INTEGER NOT NULL DEFAULT 3, encryptionMode TEXT NOT NULL DEFAULT 'PORTABLE_AES256GCM',
                kdfInfo TEXT NOT NULL DEFAULT 'PBKDF2-HMAC-SHA256 (210 000 itér.)', createdAt INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_emp_cid ON employees(companyId, isDeleted);
            CREATE INDEX IF NOT EXISTS idx_veh_cid ON vehicles(companyId, isDeleted);
            CREATE INDEX IF NOT EXISTS idx_inv_cid ON invoices(companyId, isDeleted);
            CREATE INDEX IF NOT EXISTS idx_outbox_cid ON sync_outbox(companyId, status);
            """;
        cmd.ExecuteNonQuery();

        // Additive local-schema migration for installations created by older builds.
        EnsureColumn(conn, "sync_outbox", "baseVersion", "INTEGER NOT NULL DEFAULT -1");
        EnsureColumn(conn, "sync_conflicts", "remoteConflictId", "TEXT NOT NULL DEFAULT ''");
        EnsureColumn(conn, "sync_conflicts", "baseVersion", "INTEGER NOT NULL DEFAULT -1");
        using var serverVersions = conn.CreateCommand();
        serverVersions.CommandText = """
            CREATE TABLE IF NOT EXISTS sync_server_versions (
                companyId TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL,
                serverVersion INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                PRIMARY KEY(companyId, entityType, entityId)
            )
            """;
        serverVersions.ExecuteNonQuery();
    }

    private static void EnsureColumn(SqliteConnection conn, string table, string column, string definition)
    {
        using var check = conn.CreateCommand();
        check.CommandText = $"PRAGMA table_info({table})";
        using (var reader = check.ExecuteReader())
        {
            while (reader.Read())
            {
                if (string.Equals(reader.GetString(1), column, StringComparison.OrdinalIgnoreCase))
                    return;
            }
        }

        using var alter = conn.CreateCommand();
        alter.CommandText = $"ALTER TABLE {table} ADD COLUMN {column} {definition}";
        alter.ExecuteNonQuery();
    }

    private static object DbVal(long? v) => v.HasValue ? v.Value : DBNull.Value;
    private static long? GetLongOrNull(SqliteDataReader r, int i) => r.IsDBNull(i) ? null : r.GetInt64(i);

    public bool HasAnyLocalAccount()
    {
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT COUNT(*) FROM user_accounts";
        return Convert.ToInt32(cmd.ExecuteScalar()) > 0;
    }

    public bool HasLocalAccount(string email)
    {
        var cleanEmail = (email ?? "").Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(cleanEmail)) return false;
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT COUNT(*) FROM user_accounts WHERE LOWER(email)=$e";
        cmd.Parameters.AddWithValue("$e", cleanEmail);
        return Convert.ToInt32(cmd.ExecuteScalar()) > 0;
    }

    /// <summary>
    /// Mirrors the authoritative cloud role onto a freshly-created local account.
    /// Unknown roles are always mapped to read-only; never default to Owner/Admin.
    /// </summary>
    public UserAccountEntity SetLocalUserRoleFromCloud(string companyId, string userId, string cloudRole)
    {
        var safeRole = cloudRole switch
        {
            Roles.Owner => Roles.Owner,
            Roles.Admin => Roles.Admin,
            Roles.Manager => Roles.Manager,
            Roles.Viewer => Roles.Viewer,
            _ => Roles.Viewer
        };

        using var conn = OpenConnection();
        UserAccountEntity user;
        using (var find = conn.CreateCommand())
        {
            find.CommandText = """
                SELECT id,companyId,fullName,email,role,passwordHash,passwordSalt,
                       isCentralAccount,isActive,lastLoginAt,createdAt
                FROM user_accounts WHERE id=$u AND companyId=$c LIMIT 1
                """;
            find.Parameters.AddWithValue("$u", userId);
            find.Parameters.AddWithValue("$c", companyId);
            using var reader = find.ExecuteReader();
            if (!reader.Read()) throw new InvalidOperationException("Compte local miroir introuvable.");
            user = new UserAccountEntity(
                reader.GetString(0), reader.GetString(1), reader.GetString(2), reader.GetString(3),
                reader.GetString(4), reader.GetString(5), reader.GetString(6),
                reader.GetInt32(7) == 1, reader.GetInt32(8) == 1, reader.GetInt64(9), reader.GetInt64(10));
        }

        var updated = user with { Role = safeRole };
        using var tx = conn.BeginTransaction();
        UpsertUser(conn, tx, updated);
        InsertAudit(conn, tx, companyId, user.FullName, "SÉCURITÉ",
            "Synchronisation du rôle cloud", $"{user.Email} → {safeRole}");
        tx.Commit();
        return updated;
    }

    public (UserAccountEntity User, CompanyEntity Company) RegisterOwnerWorkspace(
        string companyName, string sector, string ownerName, string email, string password,
        string currency = "DZD")
    {
        var cleanEmail = email.Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(cleanEmail) || !cleanEmail.Contains('@'))
            throw new ArgumentException("Adresse e-mail invalide.");
        if (password.Length < 8)
            throw new ArgumentException("Le mot de passe doit contenir au moins 8 caractères.");

        using var conn = OpenConnection();
        using (var check = conn.CreateCommand())
        {
            check.CommandText = "SELECT COUNT(*) FROM user_accounts WHERE LOWER(email) = $e";
            check.Parameters.AddWithValue("$e", cleanEmail);
            if (Convert.ToInt32(check.ExecuteScalar()) > 0)
                throw new InvalidOperationException("Un compte utilise déjà cet e-mail localement.");
        }

        var now = Formatters.NowMs();
        var companyId = Formatters.NewUuid();
        var userId = Formatters.NewUuid();
        var hashed = SecurityService.HashPassword(password);

        var company = new CompanyEntity(companyId, companyName.Trim(), sector.Trim(), Email: cleanEmail, Currency: currency, CreatedAt: now, UpdatedAt: now);
        var user = new UserAccountEntity(userId, companyId, ownerName.Trim(), cleanEmail, Roles.Owner, hashed.HashBase64, hashed.SaltStored, LastLoginAt: now, CreatedAt: now);
        var device = new ConnectedDeviceEntity(Formatters.NewUuid(), companyId, userId, Environment.MachineName, "WINDOWS", SecurityService.GenerateDeviceCode(), "APPROUVÉ", true, now);

        using var tx = conn.BeginTransaction();
        UpsertCompany(conn, tx, company);
        UpsertUser(conn, tx, user);
        UpsertDevice(conn, tx, device);
        InsertAudit(conn, tx, companyId, user.FullName, "SÉCURITÉ", "Création espace entreprise", company.Name);
        tx.Commit();

        return (user, company);
    }

    public UserAccountEntity CreateLocalUser(string cid, string actorName, string fullName, string email, string role, string password)
    {
        var cleanEmail = email.Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(fullName)) throw new ArgumentException("Nom complet requis.");
        if (string.IsNullOrWhiteSpace(cleanEmail) || !cleanEmail.Contains('@')) throw new ArgumentException("Adresse e-mail invalide.");
        if (password.Length < 8) throw new ArgumentException("Le mot de passe doit contenir au moins 8 caractères.");
        var safeRole = role is Roles.Admin or Roles.Manager or Roles.Viewer ? role : Roles.Viewer;

        using var conn = OpenConnection();
        using (var check = conn.CreateCommand())
        {
            check.CommandText = "SELECT COUNT(*) FROM user_accounts WHERE LOWER(email) = $e";
            check.Parameters.AddWithValue("$e", cleanEmail);
            if (Convert.ToInt32(check.ExecuteScalar()) > 0)
                throw new InvalidOperationException("Un compte utilise déjà cet e-mail.");
        }

        var now = Formatters.NowMs();
        var hashed = SecurityService.HashPassword(password);
        var user = new UserAccountEntity(Formatters.NewUuid(), cid, fullName.Trim(), cleanEmail, safeRole, hashed.HashBase64, hashed.SaltStored, false, true, now, now);
        using var tx = conn.BeginTransaction();
        UpsertUser(conn, tx, user);
        InsertAudit(conn, tx, cid, actorName, "UTILISATEURS", $"Création compte ({safeRole})", cleanEmail);
        tx.Commit();
        return user;
    }

    public void ChangePassword(string cid, string userId, string actorName, string currentPassword, string newPassword)
    {
        if (newPassword.Length < 8) throw new ArgumentException("Le nouveau mot de passe doit contenir au moins 8 caractères.");
        var user = GetUsers(cid).FirstOrDefault(u => u.Id == userId) ?? throw new InvalidOperationException("Utilisateur introuvable.");
        if (!SecurityService.VerifyPassword(currentPassword, user.PasswordHash, user.PasswordSalt))
            throw new UnauthorizedAccessException("Mot de passe actuel incorrect.");
        var hashed = SecurityService.HashPassword(newPassword);
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertUser(conn, tx, user with { PasswordHash = hashed.HashBase64, PasswordSalt = hashed.SaltStored });
        InsertAudit(conn, tx, cid, actorName, "SÉCURITÉ", "Changement de mot de passe", user.Email);
        tx.Commit();
    }

    public (UserAccountEntity User, CompanyEntity Company) Login(string email, string password)
    {
        var cleanEmail = email.Trim().ToLowerInvariant();
        using var conn = OpenConnection();
        UserAccountEntity? user = null;
        using (var cmd = conn.CreateCommand())
        {
            cmd.CommandText = "SELECT id,companyId,fullName,email,role,passwordHash,passwordSalt,isCentralAccount,isActive,lastLoginAt,createdAt FROM user_accounts WHERE LOWER(email)=$e LIMIT 1";
            cmd.Parameters.AddWithValue("$e", cleanEmail);
            using var r = cmd.ExecuteReader();
            if (r.Read())
                user = new UserAccountEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetString(6), r.GetInt32(7) == 1, r.GetInt32(8) == 1, r.GetInt64(9), r.GetInt64(10));
        }
        if (user is null) throw new InvalidOperationException("Aucun compte local trouvé pour cet e-mail.");
        if (!user.IsActive) throw new InvalidOperationException("Ce compte est désactivé.");
        if (!SecurityService.VerifyPassword(password, user.PasswordHash, user.PasswordSalt))
            throw new UnauthorizedAccessException("Mot de passe incorrect.");

        var company = GetCompanyById(user.CompanyId) ?? throw new InvalidOperationException("Espace entreprise introuvable.");
        var now = Formatters.NowMs();
        UserAccountEntity updated;
        if (SecurityService.NeedsPasswordRehash(user.PasswordSalt))
        {
            var rehashed = SecurityService.HashPassword(password);
            updated = user with { PasswordHash = rehashed.HashBase64, PasswordSalt = rehashed.SaltStored, LastLoginAt = now };
        }
        else
        {
            updated = user with { LastLoginAt = now };
        }

        using var tx = conn.BeginTransaction();
        UpsertUser(conn, tx, updated);
        InsertAudit(conn, tx, company.Id, updated.FullName, "SÉCURITÉ", "Connexion locale réussie", updated.Email);
        tx.Commit();
        return (updated, company);
    }

    public CompanyEntity? GetCompanyById(string companyId)
    {
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT id,name,sector,taxId,address,phone,email,currency,defaultVatRate,workspaceMode,serverUrl,createdAt,updatedAt FROM companies WHERE id=$id LIMIT 1";
        cmd.Parameters.AddWithValue("$id", companyId);
        using var r = cmd.ExecuteReader();
        if (!r.Read()) return null;
        return new CompanyEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetString(6), r.GetString(7), r.GetDouble(8), r.GetString(9), r.GetString(10), r.GetInt64(11), r.GetInt64(12));
    }

    public void UpdateCompany(CompanyEntity company, string actorName)
    {
        var updated = company with { UpdatedAt = Formatters.NowMs() };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertCompany(conn, tx, updated);
        EnqueueOutbox(conn, tx, updated.Id, "COMPANY", updated.Id, "UPDATE", SerializeCanonical(updated));
        InsertAudit(conn, tx, updated.Id, actorName, "PARAMÈTRES", "Mise à jour société", updated.Name);
        tx.Commit();
    }

    // --- Employees ---
    public List<EmployeeEntity> GetEmployees(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<EmployeeEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted
            ? "SELECT * FROM employees WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted
                ? "SELECT * FROM employees WHERE companyId=$c"
                : "SELECT * FROM employees WHERE companyId=$c AND isDeleted=0 ORDER BY fullName ASC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new EmployeeEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetString(6), r.GetString(7), r.GetString(8), GetLongOrNull(r, 9), r.GetString(10), r.GetInt32(11), r.GetString(12), r.GetInt32(13) == 1, GetLongOrNull(r, 14), r.GetInt64(15), r.GetInt64(16)));
        return list;
    }

    public void SaveEmployee(EmployeeEntity e, string actorName, bool isNew)
    {
        var now = Formatters.NowMs();
        var saved = e with { Version = isNew ? 1 : e.Version + 1, SyncState = SyncStateFor(e.CompanyId), CreatedAt = isNew ? now : e.CreatedAt, UpdatedAt = now };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertEmployee(conn, tx, saved);
        EnqueueOutbox(conn, tx, saved.CompanyId, "EMPLOYEE", saved.Id, isNew ? "CREATE" : "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, saved.CompanyId, actorName, "EMPLOYÉS", isNew ? "Ajout" : "Modification", saved.FullName);
        tx.Commit();
    }

    // --- Vehicles ---
    public List<VehicleEntity> GetVehicles(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<VehicleEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted ? "SELECT * FROM vehicles WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted ? "SELECT * FROM vehicles WHERE companyId=$c"
            : "SELECT * FROM vehicles WHERE companyId=$c AND isDeleted=0 ORDER BY brand,model";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new VehicleEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetInt32(5), r.GetInt32(6), r.GetString(7), r.GetString(8), GetLongOrNull(r, 9), GetLongOrNull(r, 10), GetLongOrNull(r, 11), r.GetDouble(12), r.GetString(13), r.GetInt32(14), r.GetString(15), r.GetInt32(16) == 1, GetLongOrNull(r, 17), r.GetInt64(18)));
        return list;
    }

    public void SaveVehicle(VehicleEntity v, string actorName, bool isNew)
    {
        var saved = v with { Version = isNew ? 1 : v.Version + 1, SyncState = SyncStateFor(v.CompanyId), UpdatedAt = Formatters.NowMs() };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertVehicle(conn, tx, saved);
        EnqueueOutbox(conn, tx, saved.CompanyId, "VEHICLE", saved.Id, isNew ? "CREATE" : "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, saved.CompanyId, actorName, "FLOTTE", isNew ? "Ajout véhicule" : "Modification véhicule", $"{saved.Brand} {saved.Model}");
        tx.Commit();
    }

    // --- Equipment ---
    public List<EquipmentEntity> GetEquipment(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<EquipmentEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted ? "SELECT * FROM equipment WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted ? "SELECT * FROM equipment WHERE companyId=$c"
            : "SELECT * FROM equipment WHERE companyId=$c AND isDeleted=0 ORDER BY name";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new EquipmentEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetString(6), r.GetString(7), GetLongOrNull(r, 8), r.GetString(9), r.GetInt32(10), r.GetString(11), r.GetInt32(12) == 1, GetLongOrNull(r, 13), r.GetInt64(14)));
        return list;
    }

    public void SaveEquipment(EquipmentEntity q, string actorName, bool isNew)
    {
        var saved = q with { Version = isNew ? 1 : q.Version + 1, SyncState = SyncStateFor(q.CompanyId), UpdatedAt = Formatters.NowMs() };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertEquipment(conn, tx, saved);
        EnqueueOutbox(conn, tx, saved.CompanyId, "EQUIPMENT", saved.Id, isNew ? "CREATE" : "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, saved.CompanyId, actorName, "ÉQUIPEMENTS", isNew ? "Ajout" : "Modification", saved.Name);
        tx.Commit();
    }

    // --- Contracts ---
    public List<ContractEntity> GetContracts(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<ContractEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted ? "SELECT * FROM contracts WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted ? "SELECT * FROM contracts WHERE companyId=$c"
            : "SELECT * FROM contracts WHERE companyId=$c AND isDeleted=0 ORDER BY endDateAt ASC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new ContractEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetInt64(5), GetLongOrNull(r, 6), r.GetInt32(7) == 1, r.GetString(8), r.GetDouble(9), r.GetString(10), r.GetInt32(11), r.GetString(12), r.GetInt32(13) == 1, GetLongOrNull(r, 14), r.GetInt64(15)));
        return list;
    }

    public void SaveContract(ContractEntity c, string actorName, bool isNew)
    {
        var saved = c with { Version = isNew ? 1 : c.Version + 1, SyncState = SyncStateFor(c.CompanyId), UpdatedAt = Formatters.NowMs() };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertContract(conn, tx, saved);
        EnqueueOutbox(conn, tx, saved.CompanyId, "CONTRACT", saved.Id, isNew ? "CREATE" : "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, saved.CompanyId, actorName, "CONTRATS", isNew ? "Création" : "Modification", saved.Title);
        tx.Commit();
    }

    // --- Documents ---
    public List<DocAttachmentEntity> GetDocuments(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<DocAttachmentEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted ? "SELECT * FROM doc_attachments WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted ? "SELECT * FROM doc_attachments WHERE companyId=$c"
            : "SELECT * FROM doc_attachments WHERE companyId=$c AND isDeleted=0 ORDER BY createdAt DESC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new DocAttachmentEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetString(6), r.GetString(7), r.GetInt64(8), r.GetString(9), r.GetString(10), r.GetInt32(11), r.GetString(12), r.GetInt32(13) == 1, GetLongOrNull(r, 14), r.GetInt64(15)));
        return list;
    }

    public DocAttachmentEntity ImportDocument(string cid, string actorName, string title, string category, string sourcePath)
    {
        var fi = new FileInfo(sourcePath);
        if (!fi.Exists) throw new FileNotFoundException("Fichier source introuvable.", sourcePath);
        using (var fs = File.OpenRead(sourcePath))
        {
            var check = SecurityService.ValidateAttachment(fi.Name, fi.Length, fs);
            if (!check.Valid) throw new InvalidOperationException(check.ErrorMessage ?? "Fichier refusé.");
            var dir = Path.Combine(DocumentsDirectory, cid);
            Directory.CreateDirectory(dir);
            var docId = Formatters.NewUuid();
            var safeName = new string(fi.Name.Select(ch => char.IsLetterOrDigit(ch) || ch is '.' or '_' or '-' ? ch : '_').ToArray());
            var baseDir = Path.GetFullPath(dir) + Path.DirectorySeparatorChar;
            var destPath = Path.GetFullPath(Path.Combine(dir, $"{docId}_{safeName}"));
            if (!destPath.StartsWith(baseDir, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("Nom de fichier document invalide.");
            var bytes = File.ReadAllBytes(sourcePath);
            File.WriteAllBytes(destPath, bytes);
            var hash = SecurityService.Sha256Hex(bytes);

            var doc = new DocAttachmentEntity(docId, cid, string.IsNullOrWhiteSpace(title) ? fi.Name : title.Trim(), fi.Name, check.DetectedType, category, "GÉNÉRAL", "", bytes.Length, destPath, hash, 1, SyncStateFor(cid), false, null, Formatters.NowMs());
            using var conn = OpenConnection();
            using var tx = conn.BeginTransaction();
            UpsertDocument(conn, tx, doc);
            EnqueueOutbox(conn, tx, cid, "DOCUMENT", doc.Id, "CREATE", SerializeCanonical(doc));
            InsertAudit(conn, tx, cid, actorName, "DOCUMENTS", $"Import sécurisé ({check.DetectedType})", doc.Title);
            tx.Commit();
            return doc;
        }
    }

    public bool VerifyDocumentIntegrity(DocAttachmentEntity doc)
    {
        if (!File.Exists(doc.LocalPath)) throw new FileNotFoundException("Fichier local introuvable.");
        return SecurityService.Sha256Hex(File.ReadAllBytes(doc.LocalPath)).Equals(doc.Sha256Hash, StringComparison.OrdinalIgnoreCase);
    }

    // --- Tasks & Appointments ---
    public List<TaskEntity> GetTasks(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<TaskEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted ? "SELECT * FROM tasks WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted ? "SELECT * FROM tasks WHERE companyId=$c"
            : "SELECT * FROM tasks WHERE companyId=$c AND isDeleted=0 ORDER BY dueDateAt ASC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new TaskEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetString(6), GetLongOrNull(r, 7), r.GetInt32(8), r.GetString(9), r.GetInt32(10) == 1, GetLongOrNull(r, 11), r.GetInt64(12)));
        return list;
    }

    public void SaveTask(TaskEntity t, string actorName, bool isNew)
    {
        var saved = t with { Version = isNew ? 1 : t.Version + 1, SyncState = SyncStateFor(t.CompanyId), UpdatedAt = Formatters.NowMs() };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertTask(conn, tx, saved);
        EnqueueOutbox(conn, tx, saved.CompanyId, "TASK", saved.Id, isNew ? "CREATE" : "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, saved.CompanyId, actorName, "TÂCHES", isNew ? "Création" : "Mise à jour", saved.Title);
        tx.Commit();
    }

    public List<AppointmentEntity> GetAppointments(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<AppointmentEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted ? "SELECT * FROM appointments WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted ? "SELECT * FROM appointments WHERE companyId=$c"
            : "SELECT * FROM appointments WHERE companyId=$c AND isDeleted=0 ORDER BY startsAt ASC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new AppointmentEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetInt64(5), r.GetInt32(6), r.GetString(7), r.GetString(8), r.GetInt32(9), r.GetString(10), r.GetInt32(11) == 1, GetLongOrNull(r, 12), r.GetInt64(13)));
        return list;
    }

    public void SaveAppointment(AppointmentEntity a, string actorName, bool isNew)
    {
        var saved = a with { Version = isNew ? 1 : a.Version + 1, SyncState = SyncStateFor(a.CompanyId), UpdatedAt = Formatters.NowMs() };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertAppointment(conn, tx, saved);
        EnqueueOutbox(conn, tx, saved.CompanyId, "APPOINTMENT", saved.Id, isNew ? "CREATE" : "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, saved.CompanyId, actorName, "AGENDA", isNew ? "Planification" : "Modification", saved.Title);
        tx.Commit();
    }

    // --- Stock & atomic movements ---
    public List<StockItemEntity> GetStockItems(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<StockItemEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted ? "SELECT * FROM stock_items WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted ? "SELECT * FROM stock_items WHERE companyId=$c"
            : "SELECT * FROM stock_items WHERE companyId=$c AND isDeleted=0 ORDER BY name ASC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new StockItemEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetDouble(6), r.GetDouble(7), r.GetString(8), r.GetString(9), r.GetDouble(10), r.GetInt32(11), r.GetString(12), r.GetInt32(13) == 1, GetLongOrNull(r, 14), r.GetInt64(15)));
        return list;
    }

    public List<StockMovementEntity> GetStockMovements(string cid)
    {
        var list = new List<StockMovementEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT * FROM stock_movements WHERE companyId=$c ORDER BY createdAt DESC LIMIT 200";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new StockMovementEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetDouble(5), r.GetDouble(6), r.GetString(7), r.GetInt64(8)));
        return list;
    }

    public void SaveStockItem(StockItemEntity s, string actorName, bool isNew)
    {
        var saved = s with { Version = isNew ? 1 : s.Version + 1, SyncState = SyncStateFor(s.CompanyId), UpdatedAt = Formatters.NowMs() };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertStockItem(conn, tx, saved);
        EnqueueOutbox(conn, tx, saved.CompanyId, "STOCK", saved.Id, isNew ? "CREATE" : "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, saved.CompanyId, actorName, "STOCK", isNew ? "Ajout article" : "Modification article", saved.Name);
        tx.Commit();
    }

    public StockItemEntity RecordStockMovement(string cid, string actorName, string itemId, string movementType, double quantityInput, string reason)
    {
        if (quantityInput < 0) throw new ArgumentException("La quantité doit être positive.");
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        StockItemEntity? item = null;
        using (var cmd = conn.CreateCommand())
        {
            cmd.Transaction = tx;
            cmd.CommandText = "SELECT * FROM stock_items WHERE id=$id AND companyId=$c LIMIT 1";
            cmd.Parameters.AddWithValue("$id", itemId);
            cmd.Parameters.AddWithValue("$c", cid);
            using var r = cmd.ExecuteReader();
            if (r.Read())
                item = new StockItemEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetDouble(6), r.GetDouble(7), r.GetString(8), r.GetString(9), r.GetDouble(10), r.GetInt32(11), r.GetString(12), r.GetInt32(13) == 1, GetLongOrNull(r, 14), r.GetInt64(15));
        }
        if (item is null) throw new InvalidOperationException("Article introuvable.");
        var newQty = movementType switch
        {
            "ENTRÉE" => item.Quantity + quantityInput,
            "SORTIE" => item.Quantity - quantityInput >= 0 ? item.Quantity - quantityInput : throw new InvalidOperationException($"Stock insuffisant (disponible : {item.Quantity} {item.Unit})."),
            _ => quantityInput
        };
        var saved = item with { Quantity = newQty, Version = item.Version + 1, SyncState = SyncStateFor(cid), UpdatedAt = Formatters.NowMs() };
        UpsertStockItem(conn, tx, saved);
        var mov = new StockMovementEntity(Formatters.NewUuid(), cid, item.Id, item.Name, movementType, newQty - item.Quantity, newQty, reason.Trim(), Formatters.NowMs());
        InsertStockMovement(conn, tx, mov);
        EnqueueOutbox(conn, tx, cid, "STOCK", item.Id, "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, cid, actorName, "STOCK", $"Mouvement {movementType}", $"{item.Name} -> {newQty} {item.Unit}");
        tx.Commit();
        return saved;
    }

    // --- Invoices ---
    public List<InvoiceEntity> GetInvoices(string cid, bool includeDeleted = false, bool onlyDeleted = false)
    {
        var list = new List<InvoiceEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = onlyDeleted ? "SELECT * FROM invoices WHERE companyId=$c AND isDeleted=1 ORDER BY deletedAt DESC"
            : includeDeleted ? "SELECT * FROM invoices WHERE companyId=$c"
            : "SELECT * FROM invoices WHERE companyId=$c AND isDeleted=0 ORDER BY issueDateAt DESC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new InvoiceEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetDouble(5), r.GetDouble(6), r.GetDouble(7), r.GetDouble(8), r.GetDouble(9), r.GetString(10), r.GetString(11), r.GetInt64(12), GetLongOrNull(r, 13), GetLongOrNull(r, 14), r.GetInt32(15), r.GetString(16), r.GetInt32(17) == 1, GetLongOrNull(r, 18), r.GetInt64(19)));
        return list;
    }

    public string NextInvoiceNumber(string cid)
    {
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT COUNT(*) FROM invoices WHERE companyId=$c";
        cmd.Parameters.AddWithValue("$c", cid);
        var count = Convert.ToInt32(cmd.ExecuteScalar()) + 1;
        return $"FA-{DateTime.Now.Year}-{count:D4}";
    }

    public void SaveInvoice(InvoiceEntity inv, string actorName, bool isNew)
    {
        var saved = inv with { Version = isNew ? 1 : inv.Version + 1, SyncState = SyncStateFor(inv.CompanyId), UpdatedAt = Formatters.NowMs() };
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertInvoice(conn, tx, saved);
        EnqueueOutbox(conn, tx, saved.CompanyId, "INVOICE", saved.Id, isNew ? "CREATE" : "UPDATE", SerializeCanonical(saved));
        InsertAudit(conn, tx, saved.CompanyId, actorName, "FACTURATION", isNew ? "Création facture" : "Mise à jour", $"{saved.InvoiceNumber} — {saved.CustomerName}");
        tx.Commit();
    }

    // --- Trash ---
    private static string? TableForEntity(string entityType) => entityType switch
    {
        "EMPLOYÉ" => "employees",
        "VÉHICULE" => "vehicles",
        "ÉQUIPEMENT" => "equipment",
        "CONTRAT" => "contracts",
        "DOCUMENT" => "doc_attachments",
        "TÂCHE" => "tasks",
        "RENDEZ-VOUS" => "appointments",
        "STOCK" => "stock_items",
        "FACTURE" => "invoices",
        _ => null
    };

    private static int GetEntityVersion(SqliteConnection conn, SqliteTransaction tx, string table, string companyId, string entityId)
    {
        using (var lookup = conn.CreateCommand())
        {
            lookup.Transaction = tx;
            lookup.CommandText = $"SELECT entityType FROM sync_outbox WHERE companyId=$c AND entityId=$e ORDER BY createdAt DESC LIMIT 1";
            lookup.Parameters.AddWithValue("$c", companyId);
            lookup.Parameters.AddWithValue("$e", entityId);
            var queuedType = lookup.ExecuteScalar()?.ToString();
            if (!string.IsNullOrWhiteSpace(queuedType))
            {
                var known = GetKnownServerVersion(conn, tx, companyId, queuedType, entityId);
                if (known.HasValue) return known.Value;
                var pending = GetPendingBaseVersion(conn, tx, companyId, entityId);
                if (pending.HasValue) return pending.Value;
                return 0;
            }
        }

        using (var lookup = conn.CreateCommand())
        {
            lookup.Transaction = tx;
            lookup.CommandText = $"SELECT serverVersion FROM sync_server_versions WHERE companyId=$c AND entityId=$e LIMIT 1";
            lookup.Parameters.AddWithValue("$c", companyId);
            lookup.Parameters.AddWithValue("$e", entityId);
            var value = lookup.ExecuteScalar();
            if (value is not null && value != DBNull.Value) return Convert.ToInt32(value);
        }
        return 0;
    }

    public void MoveToTrash(string cid, string actorName, string entityType, string entityId, string label)
    {
        var table = TableForEntity(entityType) ?? throw new ArgumentException("Type inconnu.");
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        var baseVersion = GetEntityVersion(conn, tx, table, cid, entityId);
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        var updateCol = table == "doc_attachments" ? "" : ", updatedAt=$now";
        cmd.CommandText = $"UPDATE {table} SET isDeleted=1, deletedAt=$now, version=version+1{updateCol}, syncState=$s WHERE id=$id AND companyId=$c";
        cmd.Parameters.AddWithValue("$now", Formatters.NowMs());
        cmd.Parameters.AddWithValue("$s", SyncStateFor(cid));
        cmd.Parameters.AddWithValue("$id", entityId);
        cmd.Parameters.AddWithValue("$c", cid);
        cmd.ExecuteNonQuery();
        EnqueueOutbox(conn, tx, cid, entityType, entityId, "SOFT_DELETE", JsonSerializer.Serialize(new { label }), baseVersion);
        InsertAudit(conn, tx, cid, actorName, "CORBEILLE", $"Mise à la corbeille ({entityType})", label);
        tx.Commit();
    }

    public void RestoreFromTrash(string cid, string actorName, string entityType, string entityId, string label)
    {
        var table = TableForEntity(entityType) ?? throw new ArgumentException("Type inconnu.");
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        var baseVersion = GetEntityVersion(conn, tx, table, cid, entityId);
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        var updateCol = table == "doc_attachments" ? "" : ", updatedAt=$now";
        cmd.CommandText = $"UPDATE {table} SET isDeleted=0, deletedAt=NULL, version=version+1{updateCol}, syncState=$s WHERE id=$id AND companyId=$c";
        cmd.Parameters.AddWithValue("$now", Formatters.NowMs());
        cmd.Parameters.AddWithValue("$s", SyncStateFor(cid));
        cmd.Parameters.AddWithValue("$id", entityId);
        cmd.Parameters.AddWithValue("$c", cid);
        cmd.ExecuteNonQuery();
        EnqueueOutbox(conn, tx, cid, entityType, entityId, "RESTORE", JsonSerializer.Serialize(new { label }), baseVersion);
        InsertAudit(conn, tx, cid, actorName, "CORBEILLE", $"Restauration ({entityType})", label);
        tx.Commit();
    }

    public void PermanentlyDelete(string cid, string actorName, string entityType, string entityId, string label)
    {
        var table = TableForEntity(entityType) ?? throw new ArgumentException("Type inconnu.");
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        var baseVersion = GetEntityVersion(conn, tx, table, cid, entityId);
        // A prior SOFT_DELETE already represents permanent removal on the server:
        // server synchronization keeps a tombstone, not a physical row deletion.
        // Avoid enqueueing a second HARD_DELETE against that same pre-delete version.
        var alreadyDeleted = false;
        using (var check = conn.CreateCommand())
        {
            check.Transaction = tx;
            check.CommandText = $"SELECT isDeleted FROM {table} WHERE id=$id AND companyId=$c LIMIT 1";
            check.Parameters.AddWithValue("$id", entityId);
            check.Parameters.AddWithValue("$c", cid);
            var value = check.ExecuteScalar();
            alreadyDeleted = value is not null && value != DBNull.Value && Convert.ToInt32(value) != 0;
        }
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = $"DELETE FROM {table} WHERE id=$id AND companyId=$c";
        cmd.Parameters.AddWithValue("$id", entityId);
        cmd.Parameters.AddWithValue("$c", cid);
        cmd.ExecuteNonQuery();
        if (!alreadyDeleted)
            EnqueueOutbox(conn, tx, cid, entityType, entityId, "HARD_DELETE", JsonSerializer.Serialize(new { label }), baseVersion);
        InsertAudit(conn, tx, cid, actorName, "CORBEILLE", $"Suppression définitive ({entityType})", label);
        tx.Commit();
    }

    // --- Devices, Reminders, Sync, Audit, Backups, Diagnostics ---
    public List<UserAccountEntity> GetUsers(string cid)
    {
        var list = new List<UserAccountEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT * FROM user_accounts WHERE companyId=$c ORDER BY createdAt ASC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new UserAccountEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetString(6), r.GetInt32(7) == 1, r.GetInt32(8) == 1, r.GetInt64(9), r.GetInt64(10)));
        return list;
    }

    public List<ConnectedDeviceEntity> GetDevices(string cid)
    {
        var list = new List<ConnectedDeviceEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT * FROM connected_devices WHERE companyId=$c ORDER BY lastSeenAt DESC";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new ConnectedDeviceEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetString(6), r.GetInt32(7) == 1, r.GetInt64(8), GetLongOrNull(r, 9), r.GetInt32(10) == 1));
        return list;
    }

    public void ToggleDeviceApproval(string cid, string actorName, string deviceId, bool approve)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = "UPDATE connected_devices SET approvalStatus=$s, isRevoked=$r WHERE id=$id AND companyId=$c";
        cmd.Parameters.AddWithValue("$s", approve ? "APPROUVÉ" : "RÉVOQUÉ");
        cmd.Parameters.AddWithValue("$r", approve ? 0 : 1);
        cmd.Parameters.AddWithValue("$id", deviceId);
        cmd.Parameters.AddWithValue("$c", cid);
        cmd.ExecuteNonQuery();
        InsertAudit(conn, tx, cid, actorName, "APPAREILS", approve ? "Approbation appareil" : "Révocation appareil", deviceId[..Math.Min(8, deviceId.Length)]);
        tx.Commit();
    }

    public List<ReminderStateEntity> GetReminderStates(string cid)
    {
        var list = new List<ReminderStateEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT * FROM reminder_states WHERE companyId=$c";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new ReminderStateEntity(r.GetString(0), r.GetString(1), r.GetInt32(2) == 1, GetLongOrNull(r, 3), r.GetInt64(4)));
        return list;
    }

    public void SetReminderState(ReminderStateEntity st)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertReminderState(conn, tx, st);
        tx.Commit();
    }

    public List<SyncOutboxEntity> GetOutbox(string cid)
    {
        var list = new List<SyncOutboxEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = """
            SELECT id, companyId, entityType, entityId, operation, payloadJson, idempotencyKey,
                   status, attempts, lastError, createdAt, baseVersion
            FROM sync_outbox WHERE companyId=$c ORDER BY createdAt ASC, rowid ASC
            """;
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new SyncOutboxEntity(
                r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4),
                r.GetString(5), r.GetString(6), r.GetString(7), r.GetInt32(8), r.GetString(9),
                r.GetInt64(10), r.GetInt32(11)));
        return list;
    }

    public List<SyncConflictEntity> GetConflicts(string cid)
    {
        var list = new List<SyncConflictEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = """
            SELECT id, companyId, entityType, entityId, recordTitle, localSummary, serverSummary,
                   resolved, resolution, detectedAt, remoteConflictId, baseVersion
            FROM sync_conflicts WHERE companyId=$c ORDER BY resolved ASC, detectedAt DESC
            """;
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new SyncConflictEntity(
                r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4),
                r.GetString(5), r.GetString(6), r.GetInt32(7) == 1, r.GetString(8), r.GetInt64(9),
                r.GetString(10), r.GetInt32(11)));
        return list;
    }

    public void ResolveConflict(string cid, string actorName, SyncConflictEntity conflict, string choice)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertConflict(conn, tx, conflict with { Resolved = true, Resolution = choice });
        // Outbox status is changed by the authenticated cloud-resolution workflow after
        // the server has accepted KEEP_LOCAL / KEEP_SERVER. This method only closes the UI row.
        InsertAudit(conn, tx, cid, actorName, "SYNC", $"Résolution conflit ({choice})", conflict.RecordTitle);
        tx.Commit();
    }

    public List<AuditLogEntity> GetAuditLogs(string cid, int limit = 150)
    {
        var list = new List<AuditLogEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT * FROM audit_logs WHERE companyId=$c ORDER BY createdAt DESC LIMIT $l";
        cmd.Parameters.AddWithValue("$c", cid);
        cmd.Parameters.AddWithValue("$l", limit);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new AuditLogEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5), r.GetInt64(6)));
        return list;
    }

    public List<BackupRecordEntity> GetBackups(string cid)
    {
        var list = new List<BackupRecordEntity>();
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT * FROM backup_records WHERE companyId=$c ORDER BY createdAt DESC LIMIT 50";
        cmd.Parameters.AddWithValue("$c", cid);
        using var r = cmd.ExecuteReader();
        while (r.Read())
            list.Add(new BackupRecordEntity(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetInt32(4), r.GetInt64(5), r.GetString(6), r.GetInt32(7) == 1, r.GetInt32(8) == 1, r.GetInt32(9), r.GetString(10), r.GetString(11), r.GetInt64(12)));
        return list;
    }

    public void InsertBackupRecord(BackupRecordEntity b)
    {
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "INSERT OR REPLACE INTO backup_records VALUES ($id,$c,$fn,$fp,$rc,$sb,$sha,$enc,$ver,$fv,$em,$kdf,$ca)";
        cmd.Parameters.AddWithValue("$id", b.Id);
        cmd.Parameters.AddWithValue("$c", b.CompanyId);
        cmd.Parameters.AddWithValue("$fn", b.FileName);
        cmd.Parameters.AddWithValue("$fp", b.FilePath);
        cmd.Parameters.AddWithValue("$rc", b.RecordCount);
        cmd.Parameters.AddWithValue("$sb", b.SizeBytes);
        cmd.Parameters.AddWithValue("$sha", b.Sha256Checksum);
        cmd.Parameters.AddWithValue("$enc", b.Encrypted ? 1 : 0);
        cmd.Parameters.AddWithValue("$ver", b.Verified ? 1 : 0);
        cmd.Parameters.AddWithValue("$fv", b.FormatVersion);
        cmd.Parameters.AddWithValue("$em", b.EncryptionMode);
        cmd.Parameters.AddWithValue("$kdf", b.KdfInfo);
        cmd.Parameters.AddWithValue("$ca", b.CreatedAt);
        cmd.ExecuteNonQuery();
    }

    public DatabaseDiagnostics GetDiagnostics(string cid)
    {
        var fi = new FileInfo(DatabasePath);
        var wsMb = Environment.WorkingSet / (1024L * 1024L);
        var pending = GetOutbox(cid).Count(x => x.Status == "EN_ATTENTE");
        var conflicts = GetConflicts(cid).Count(x => !x.Resolved);
        return new DatabaseDiagnostics(fi.Exists ? fi.Length : 0, wsMb, pending, conflicts, DatabasePath);
    }

    public void LogAuditPublic(string cid, string actorName, string module, string action, string targetLabel)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        InsertAudit(conn, tx, cid, actorName, module, action, targetLabel);
        tx.Commit();
    }

    // --- Internal transactional upserts (reused by BackupService) ---
    private string SyncStateFor(string companyId) =>
        GetCompanyById(companyId)?.WorkspaceMode == "CENTRAL_LINKED" ? SyncStates.PendingSync : SyncStates.LocalOnly;

    internal static void UpsertCompany(SqliteConnection c, SqliteTransaction tx, CompanyEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO companies VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.Name); cmd.Parameters.AddWithValue("$2", x.Sector);
        cmd.Parameters.AddWithValue("$3", x.TaxId); cmd.Parameters.AddWithValue("$4", x.Address); cmd.Parameters.AddWithValue("$5", x.Phone);
        cmd.Parameters.AddWithValue("$6", x.Email); cmd.Parameters.AddWithValue("$7", x.Currency); cmd.Parameters.AddWithValue("$8", x.DefaultVatRate);
        cmd.Parameters.AddWithValue("$9", x.WorkspaceMode); cmd.Parameters.AddWithValue("$10", x.ServerUrl);
        cmd.Parameters.AddWithValue("$11", x.CreatedAt); cmd.Parameters.AddWithValue("$12", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertUser(SqliteConnection c, SqliteTransaction tx, UserAccountEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO user_accounts VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.FullName);
        cmd.Parameters.AddWithValue("$3", x.Email); cmd.Parameters.AddWithValue("$4", x.Role); cmd.Parameters.AddWithValue("$5", x.PasswordHash);
        cmd.Parameters.AddWithValue("$6", x.PasswordSalt); cmd.Parameters.AddWithValue("$7", x.IsCentralAccount ? 1 : 0);
        cmd.Parameters.AddWithValue("$8", x.IsActive ? 1 : 0); cmd.Parameters.AddWithValue("$9", x.LastLoginAt); cmd.Parameters.AddWithValue("$10", x.CreatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertDevice(SqliteConnection c, SqliteTransaction tx, ConnectedDeviceEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO connected_devices VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.UserId);
        cmd.Parameters.AddWithValue("$3", x.DeviceName); cmd.Parameters.AddWithValue("$4", x.Platform); cmd.Parameters.AddWithValue("$5", x.PairingCode);
        cmd.Parameters.AddWithValue("$6", x.ApprovalStatus); cmd.Parameters.AddWithValue("$7", x.IsCurrentDevice ? 1 : 0);
        cmd.Parameters.AddWithValue("$8", x.LastSeenAt); cmd.Parameters.AddWithValue("$9", DbVal(x.LastSyncAt)); cmd.Parameters.AddWithValue("$10", x.IsRevoked ? 1 : 0);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertEmployee(SqliteConnection c, SqliteTransaction tx, EmployeeEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO employees VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.FullName);
        cmd.Parameters.AddWithValue("$3", x.JobTitle); cmd.Parameters.AddWithValue("$4", x.Department); cmd.Parameters.AddWithValue("$5", x.Phone);
        cmd.Parameters.AddWithValue("$6", x.Email); cmd.Parameters.AddWithValue("$7", x.ContractType); cmd.Parameters.AddWithValue("$8", x.Status);
        cmd.Parameters.AddWithValue("$9", DbVal(x.DocumentExpiryAt)); cmd.Parameters.AddWithValue("$10", x.Notes);
        cmd.Parameters.AddWithValue("$11", x.Version); cmd.Parameters.AddWithValue("$12", x.SyncState);
        cmd.Parameters.AddWithValue("$13", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$14", DbVal(x.DeletedAt));
        cmd.Parameters.AddWithValue("$15", x.CreatedAt); cmd.Parameters.AddWithValue("$16", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertVehicle(SqliteConnection c, SqliteTransaction tx, VehicleEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO vehicles VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16,$17,$18)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.RegistrationNumber);
        cmd.Parameters.AddWithValue("$3", x.Brand); cmd.Parameters.AddWithValue("$4", x.Model); cmd.Parameters.AddWithValue("$5", x.Year);
        cmd.Parameters.AddWithValue("$6", x.MileageKm); cmd.Parameters.AddWithValue("$7", x.AssignedEmployee); cmd.Parameters.AddWithValue("$8", x.Status);
        cmd.Parameters.AddWithValue("$9", DbVal(x.InsuranceExpiryAt)); cmd.Parameters.AddWithValue("$10", DbVal(x.InspectionExpiryAt));
        cmd.Parameters.AddWithValue("$11", DbVal(x.NextMaintenanceAt)); cmd.Parameters.AddWithValue("$12", x.TotalExpenses);
        cmd.Parameters.AddWithValue("$13", x.Notes); cmd.Parameters.AddWithValue("$14", x.Version); cmd.Parameters.AddWithValue("$15", x.SyncState);
        cmd.Parameters.AddWithValue("$16", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$17", DbVal(x.DeletedAt)); cmd.Parameters.AddWithValue("$18", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertEquipment(SqliteConnection c, SqliteTransaction tx, EquipmentEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO equipment VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.Name);
        cmd.Parameters.AddWithValue("$3", x.Category); cmd.Parameters.AddWithValue("$4", x.SerialNumber); cmd.Parameters.AddWithValue("$5", x.Location);
        cmd.Parameters.AddWithValue("$6", x.AssignedEmployee); cmd.Parameters.AddWithValue("$7", x.ConditionStatus);
        cmd.Parameters.AddWithValue("$8", DbVal(x.NextMaintenanceAt)); cmd.Parameters.AddWithValue("$9", x.Notes);
        cmd.Parameters.AddWithValue("$10", x.Version); cmd.Parameters.AddWithValue("$11", x.SyncState);
        cmd.Parameters.AddWithValue("$12", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$13", DbVal(x.DeletedAt)); cmd.Parameters.AddWithValue("$14", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertContract(SqliteConnection c, SqliteTransaction tx, ContractEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO contracts VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.Title);
        cmd.Parameters.AddWithValue("$3", x.PartyName); cmd.Parameters.AddWithValue("$4", x.ContractType); cmd.Parameters.AddWithValue("$5", x.StartDateAt);
        cmd.Parameters.AddWithValue("$6", DbVal(x.EndDateAt)); cmd.Parameters.AddWithValue("$7", x.AutoRenew ? 1 : 0); cmd.Parameters.AddWithValue("$8", x.Status);
        cmd.Parameters.AddWithValue("$9", x.ValueAmount); cmd.Parameters.AddWithValue("$10", x.Notes); cmd.Parameters.AddWithValue("$11", x.Version);
        cmd.Parameters.AddWithValue("$12", x.SyncState); cmd.Parameters.AddWithValue("$13", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$14", DbVal(x.DeletedAt));
        cmd.Parameters.AddWithValue("$15", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertDocument(SqliteConnection c, SqliteTransaction tx, DocAttachmentEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO doc_attachments VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.Title);
        cmd.Parameters.AddWithValue("$3", x.FileName); cmd.Parameters.AddWithValue("$4", x.FileType); cmd.Parameters.AddWithValue("$5", x.Category);
        cmd.Parameters.AddWithValue("$6", x.LinkedEntityType); cmd.Parameters.AddWithValue("$7", x.LinkedEntityName);
        cmd.Parameters.AddWithValue("$8", x.SizeBytes); cmd.Parameters.AddWithValue("$9", x.LocalPath); cmd.Parameters.AddWithValue("$10", x.Sha256Hash);
        cmd.Parameters.AddWithValue("$11", x.Version); cmd.Parameters.AddWithValue("$12", x.SyncState);
        cmd.Parameters.AddWithValue("$13", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$14", DbVal(x.DeletedAt)); cmd.Parameters.AddWithValue("$15", x.CreatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertTask(SqliteConnection c, SqliteTransaction tx, TaskEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO tasks VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.Title);
        cmd.Parameters.AddWithValue("$3", x.Description); cmd.Parameters.AddWithValue("$4", x.AssigneeName); cmd.Parameters.AddWithValue("$5", x.Priority);
        cmd.Parameters.AddWithValue("$6", x.Status); cmd.Parameters.AddWithValue("$7", DbVal(x.DueDateAt)); cmd.Parameters.AddWithValue("$8", x.Version);
        cmd.Parameters.AddWithValue("$9", x.SyncState); cmd.Parameters.AddWithValue("$10", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$11", DbVal(x.DeletedAt));
        cmd.Parameters.AddWithValue("$12", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertAppointment(SqliteConnection c, SqliteTransaction tx, AppointmentEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO appointments VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.Title);
        cmd.Parameters.AddWithValue("$3", x.Location); cmd.Parameters.AddWithValue("$4", x.AssignedEmployee); cmd.Parameters.AddWithValue("$5", x.StartsAt);
        cmd.Parameters.AddWithValue("$6", x.DurationMinutes); cmd.Parameters.AddWithValue("$7", x.Recurrence); cmd.Parameters.AddWithValue("$8", x.Notes);
        cmd.Parameters.AddWithValue("$9", x.Version); cmd.Parameters.AddWithValue("$10", x.SyncState);
        cmd.Parameters.AddWithValue("$11", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$12", DbVal(x.DeletedAt)); cmd.Parameters.AddWithValue("$13", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertStockItem(SqliteConnection c, SqliteTransaction tx, StockItemEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO stock_items VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.Name);
        cmd.Parameters.AddWithValue("$3", x.Sku); cmd.Parameters.AddWithValue("$4", x.Category); cmd.Parameters.AddWithValue("$5", x.Unit);
        cmd.Parameters.AddWithValue("$6", x.Quantity); cmd.Parameters.AddWithValue("$7", x.MinThreshold); cmd.Parameters.AddWithValue("$8", x.Location);
        cmd.Parameters.AddWithValue("$9", x.SupplierName); cmd.Parameters.AddWithValue("$10", x.UnitPrice); cmd.Parameters.AddWithValue("$11", x.Version);
        cmd.Parameters.AddWithValue("$12", x.SyncState); cmd.Parameters.AddWithValue("$13", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$14", DbVal(x.DeletedAt));
        cmd.Parameters.AddWithValue("$15", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void InsertStockMovement(SqliteConnection c, SqliteTransaction tx, StockMovementEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO stock_movements VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.StockItemId);
        cmd.Parameters.AddWithValue("$3", x.ItemName); cmd.Parameters.AddWithValue("$4", x.MovementType); cmd.Parameters.AddWithValue("$5", x.QuantityDelta);
        cmd.Parameters.AddWithValue("$6", x.ResultingQuantity); cmd.Parameters.AddWithValue("$7", x.Reason); cmd.Parameters.AddWithValue("$8", x.CreatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertInvoice(SqliteConnection c, SqliteTransaction tx, InvoiceEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO invoices VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16,$17,$18,$19)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.InvoiceNumber);
        cmd.Parameters.AddWithValue("$3", x.CustomerName); cmd.Parameters.AddWithValue("$4", x.ItemsSummary); cmd.Parameters.AddWithValue("$5", x.SubtotalHt);
        cmd.Parameters.AddWithValue("$6", x.DiscountPercent); cmd.Parameters.AddWithValue("$7", x.VatRatePercent); cmd.Parameters.AddWithValue("$8", x.VatAmount);
        cmd.Parameters.AddWithValue("$9", x.TotalTtc); cmd.Parameters.AddWithValue("$10", x.Currency); cmd.Parameters.AddWithValue("$11", x.Status);
        cmd.Parameters.AddWithValue("$12", x.IssueDateAt); cmd.Parameters.AddWithValue("$13", DbVal(x.DueDateAt)); cmd.Parameters.AddWithValue("$14", DbVal(x.PaidAt));
        cmd.Parameters.AddWithValue("$15", x.Version); cmd.Parameters.AddWithValue("$16", x.SyncState);
        cmd.Parameters.AddWithValue("$17", x.IsDeleted ? 1 : 0); cmd.Parameters.AddWithValue("$18", DbVal(x.DeletedAt)); cmd.Parameters.AddWithValue("$19", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void UpsertReminderState(SqliteConnection c, SqliteTransaction tx, ReminderStateEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO reminder_states VALUES ($0,$1,$2,$3,$4)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId);
        cmd.Parameters.AddWithValue("$2", x.IsRead ? 1 : 0); cmd.Parameters.AddWithValue("$3", DbVal(x.SnoozedUntilAt)); cmd.Parameters.AddWithValue("$4", x.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    internal static void InsertOutboxDirect(SqliteConnection c, SqliteTransaction tx, SyncOutboxEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT OR REPLACE INTO sync_outbox
                (id, companyId, entityType, entityId, operation, payloadJson, idempotencyKey,
                 status, attempts, lastError, createdAt, baseVersion)
            VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11)
            """;
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.EntityType);
        cmd.Parameters.AddWithValue("$3", x.EntityId); cmd.Parameters.AddWithValue("$4", x.Operation); cmd.Parameters.AddWithValue("$5", x.PayloadJson);
        cmd.Parameters.AddWithValue("$6", x.IdempotencyKey); cmd.Parameters.AddWithValue("$7", x.Status);
        cmd.Parameters.AddWithValue("$8", x.Attempts); cmd.Parameters.AddWithValue("$9", x.LastError);
        cmd.Parameters.AddWithValue("$10", x.CreatedAt); cmd.Parameters.AddWithValue("$11", x.BaseVersion);
        cmd.ExecuteNonQuery();
    }

    private static string NormalizeSyncEntityType(string entityType) => (entityType ?? "").Trim().ToUpperInvariant() switch
    {
        "EMPLOYÉ" => "EMPLOYEE",
        "VÉHICULE" => "VEHICLE",
        "ÉQUIPEMENT" => "EQUIPMENT",
        "CONTRAT" => "CONTRACT",
        "TÂCHE" => "TASK",
        "RENDEZ-VOUS" => "APPOINTMENT",
        "FACTURE" => "INVOICE",
        var value => value
    };

    private static int? GetKnownServerVersion(SqliteConnection conn, SqliteTransaction tx,
        string companyId, string entityType, string entityId)
    {
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            SELECT serverVersion FROM sync_server_versions
            WHERE companyId=$c AND entityType=$t AND entityId=$e
            """;
        cmd.Parameters.AddWithValue("$c", companyId);
        cmd.Parameters.AddWithValue("$t", NormalizeSyncEntityType(entityType));
        cmd.Parameters.AddWithValue("$e", entityId);
        var value = cmd.ExecuteScalar();
        return value is null || value == DBNull.Value ? null : Convert.ToInt32(value);
    }

    private static int? GetPendingBaseVersion(SqliteConnection conn, SqliteTransaction tx,
        string companyId, string entityId)
    {
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            SELECT MIN(CASE WHEN baseVersion >= 0 THEN baseVersion END)
            FROM sync_outbox
            WHERE companyId=$c AND entityId=$e
              AND status IN ('EN_ATTENTE','ÉCHEC','CONFLIT')
            """;
        cmd.Parameters.AddWithValue("$c", companyId);
        cmd.Parameters.AddWithValue("$e", entityId);
        var value = cmd.ExecuteScalar();
        return value is null || value == DBNull.Value ? null : Convert.ToInt32(value);
    }

    private static void RecordServerVersion(SqliteConnection conn, SqliteTransaction tx,
        string companyId, string entityType, string entityId, int serverVersion, long updatedAt)
    {
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO sync_server_versions(companyId, entityType, entityId, serverVersion, updatedAt)
            VALUES ($c,$t,$e,$v,$u)
            ON CONFLICT(companyId, entityType, entityId) DO UPDATE SET
                serverVersion=excluded.serverVersion,
                updatedAt=excluded.updatedAt
            WHERE excluded.serverVersion >= sync_server_versions.serverVersion
            """;
        cmd.Parameters.AddWithValue("$c", companyId);
        cmd.Parameters.AddWithValue("$t", NormalizeSyncEntityType(entityType));
        cmd.Parameters.AddWithValue("$e", entityId);
        cmd.Parameters.AddWithValue("$v", Math.Max(0, serverVersion));
        cmd.Parameters.AddWithValue("$u", updatedAt);
        cmd.ExecuteNonQuery();
    }

    public void RecordServerVersion(string companyId, string entityType, string entityId, int serverVersion, long? updatedAt = null)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        RecordServerVersion(conn, tx, companyId, entityType, entityId, serverVersion, updatedAt ?? Formatters.NowMs());
        tx.Commit();
    }

    private static int InferBaseVersion(string operation, string payloadJson)
    {
        if (string.Equals(operation, "CREATE", StringComparison.OrdinalIgnoreCase)) return 0;
        try
        {
            using var doc = JsonDocument.Parse(string.IsNullOrWhiteSpace(payloadJson) ? "{}" : payloadJson);
            var root = doc.RootElement;
            if (root.TryGetProperty("baseVersion", out var baseElement) && baseElement.TryGetInt32(out var explicitBase))
                return explicitBase;
            if (root.TryGetProperty("version", out var versionElement) && versionElement.TryGetInt32(out var version))
                return Math.Max(0, version - 1);
        }
        catch { }
        return -1;
    }

    private static void EnqueueOutbox(
        SqliteConnection c,
        SqliteTransaction tx,
        string cid,
        string entityType,
        string entityId,
        string op,
        string json,
        int? explicitBaseVersion = null)
    {
        var baseVersion = GetKnownServerVersion(c, tx, cid, entityType, entityId)
            ?? GetPendingBaseVersion(c, tx, cid, entityId)
            ?? explicitBaseVersion
            ?? InferBaseVersion(op, json);
        // Unknown historical baselines use zero deliberately. The server will turn this
        // into a conflict for any existing row, never into an unchecked overwrite.
        baseVersion = Math.Max(0, baseVersion);
        var queuedBase = GetPendingBaseVersion(c, tx, cid, entityId);
        if (queuedBase.HasValue) baseVersion = Math.Min(baseVersion, queuedBase.Value);

        InsertOutboxDirect(c, tx, new SyncOutboxEntity(
            Formatters.NewUuid(), cid, entityType, entityId, op, json,
            Formatters.NewUuid(), "EN_ATTENTE", 0, "", Formatters.NowMs(), baseVersion));
    }

    /// <summary>
    /// Coalesces unsent edits for one record into its latest complete snapshot while retaining
    /// the earliest known server base. For state transitions that cannot be combined safely,
    /// every queued operation receives the same base so a later operation cannot overwrite
    /// a conflict created by an earlier one.
    /// </summary>
    public int CoalescePendingOutbox(string cid)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        var pending = new List<SyncOutboxEntity>();
        using (var cmd = conn.CreateCommand())
        {
            cmd.Transaction = tx;
            cmd.CommandText = """
                SELECT id, companyId, entityType, entityId, operation, payloadJson, idempotencyKey,
                       status, attempts, lastError, createdAt, baseVersion
                FROM sync_outbox
                WHERE companyId=$c AND status IN ('EN_ATTENTE','ÉCHEC')
                ORDER BY createdAt ASC, rowid ASC
                """;
            cmd.Parameters.AddWithValue("$c", cid);
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
                pending.Add(new SyncOutboxEntity(
                    reader.GetString(0), reader.GetString(1), reader.GetString(2), reader.GetString(3),
                    reader.GetString(4), reader.GetString(5), reader.GetString(6), reader.GetString(7),
                    reader.GetInt32(8), reader.GetString(9), reader.GetInt64(10), reader.GetInt32(11)));
        }

        var changed = 0;
        for (var i = 0; i < pending.Count; i++)
        {
            if (pending[i].BaseVersion >= 0) continue;
            using var rebaseLegacy = conn.CreateCommand();
            rebaseLegacy.Transaction = tx;
            rebaseLegacy.CommandText = "UPDATE sync_outbox SET baseVersion=0 WHERE id=$id AND baseVersion<0";
            rebaseLegacy.Parameters.AddWithValue("$id", pending[i].Id);
            changed += rebaseLegacy.ExecuteNonQuery();
            pending[i] = pending[i] with { BaseVersion = 0 };
        }

        foreach (var group in pending.GroupBy(x => (x.EntityType, x.EntityId)))
        {
            var rows = group.ToList();
            if (rows.Count < 2) continue;

            var earliestBase = rows.Where(x => x.BaseVersion >= 0).Select(x => x.BaseVersion).DefaultIfEmpty(0).Min();
            var first = rows[0];
            var last = rows[^1];
            var allStateEdits = rows.All(x => x.Operation is "CREATE" or "UPDATE" or "UPSERT");
            var allSameOperation = rows.All(x => string.Equals(x.Operation, first.Operation, StringComparison.OrdinalIgnoreCase));

            if (first.Operation == "CREATE" &&
                rows.All(x => x.Attempts == 0) &&
                last.Operation is "SOFT_DELETE" or "HARD_DELETE")
            {
                using var supersede = conn.CreateCommand();
                supersede.Transaction = tx;
                supersede.CommandText = """
                    UPDATE sync_outbox SET status='SUPERSEDED', lastError='Création puis suppression locale avant synchronisation'
                    WHERE companyId=$c AND entityId=$e AND status IN ('EN_ATTENTE','ÉCHEC')
                    """;
                supersede.Parameters.AddWithValue("$c", cid);
                supersede.Parameters.AddWithValue("$e", first.EntityId);
                changed += supersede.ExecuteNonQuery();
                continue;
            }

            if (rows.All(x => x.Attempts == 0) && (allStateEdits || allSameOperation))
            {
                var finalOperation = first.Operation == "CREATE" && allStateEdits
                    ? "CREATE"
                    : last.Operation;
                using var keepLatest = conn.CreateCommand();
                keepLatest.Transaction = tx;
                keepLatest.CommandText = """
                    UPDATE sync_outbox
                    SET operation=$op, baseVersion=$base
                    WHERE id=$id
                    """;
                keepLatest.Parameters.AddWithValue("$op", finalOperation);
                keepLatest.Parameters.AddWithValue("$base", earliestBase);
                keepLatest.Parameters.AddWithValue("$id", last.Id);
                keepLatest.ExecuteNonQuery();

                using var supersede = conn.CreateCommand();
                supersede.Transaction = tx;
                supersede.CommandText = """
                    UPDATE sync_outbox SET status='SUPERSEDED', lastError='Fusionné dans la dernière modification locale'
                    WHERE companyId=$c AND entityId=$e AND id<>$id
                      AND status IN ('EN_ATTENTE','ÉCHEC')
                    """;
                supersede.Parameters.AddWithValue("$c", cid);
                supersede.Parameters.AddWithValue("$e", first.EntityId);
                supersede.Parameters.AddWithValue("$id", last.Id);
                changed += supersede.ExecuteNonQuery() + 1;
            }
            else
            {
                using var preserveBase = conn.CreateCommand();
                preserveBase.Transaction = tx;
                preserveBase.CommandText = """
                    UPDATE sync_outbox SET baseVersion=$base
                    WHERE companyId=$c AND entityId=$e AND status IN ('EN_ATTENTE','ÉCHEC')
                    """;
                preserveBase.Parameters.AddWithValue("$base", earliestBase);
                preserveBase.Parameters.AddWithValue("$c", cid);
                preserveBase.Parameters.AddWithValue("$e", first.EntityId);
                changed += preserveBase.ExecuteNonQuery();
            }
        }

        tx.Commit();
        return changed;
    }

    internal static void UpsertConflict(SqliteConnection c, SqliteTransaction tx, SyncConflictEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT OR REPLACE INTO sync_conflicts
                (id, companyId, entityType, entityId, recordTitle, localSummary, serverSummary,
                 resolved, resolution, detectedAt, remoteConflictId, baseVersion)
            VALUES ($0,$1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11)
            """;
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.EntityType);
        cmd.Parameters.AddWithValue("$3", x.EntityId); cmd.Parameters.AddWithValue("$4", x.RecordTitle); cmd.Parameters.AddWithValue("$5", x.LocalSummary);
        cmd.Parameters.AddWithValue("$6", x.ServerSummary); cmd.Parameters.AddWithValue("$7", x.Resolved ? 1 : 0); cmd.Parameters.AddWithValue("$8", x.Resolution);
        cmd.Parameters.AddWithValue("$9", x.DetectedAt); cmd.Parameters.AddWithValue("$10", x.RemoteConflictId); cmd.Parameters.AddWithValue("$11", x.BaseVersion);
        cmd.ExecuteNonQuery();
    }

    internal static void InsertAudit(SqliteConnection c, SqliteTransaction tx, string cid, string actorName, string module, string action, string targetLabel)
        => InsertAuditDirect(c, tx, new AuditLogEntity(Formatters.NewUuid(), cid, actorName, module, action, targetLabel, Formatters.NowMs()));

    internal static void InsertAuditDirect(SqliteConnection c, SqliteTransaction tx, AuditLogEntity x)
    {
        using var cmd = c.CreateCommand(); cmd.Transaction = tx;
        cmd.CommandText = "INSERT OR REPLACE INTO audit_logs VALUES ($0,$1,$2,$3,$4,$5,$6)";
        cmd.Parameters.AddWithValue("$0", x.Id); cmd.Parameters.AddWithValue("$1", x.CompanyId); cmd.Parameters.AddWithValue("$2", x.ActorName);
        cmd.Parameters.AddWithValue("$3", x.Module); cmd.Parameters.AddWithValue("$4", x.Action); cmd.Parameters.AddWithValue("$5", x.TargetLabel);
        cmd.Parameters.AddWithValue("$6", x.CreatedAt);
        cmd.ExecuteNonQuery();
    }

    public void MarkOutboxStatus(string outboxId, string status, string lastError = "")
    {
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "UPDATE sync_outbox SET status=$s, attempts=attempts+1, lastError=$e WHERE id=$id";
        cmd.Parameters.AddWithValue("$s", status);
        cmd.Parameters.AddWithValue("$e", lastError);
        cmd.Parameters.AddWithValue("$id", outboxId);
        cmd.ExecuteNonQuery();
    }

    public void RecordConflict(SyncConflictEntity conflict)
    {
        RecordConflictForEntity(conflict);
    }

    /// <summary>
    /// Keeps a single active local conflict per company/entity. A later pull without a
    /// remote conflict ID must not erase an ID already obtained from sync_push.
    /// </summary>
    public void RecordConflictForEntity(SyncConflictEntity conflict)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();

        string? existingId = null;
        string existingRemoteId = "";
        var existingBaseVersion = -1;
        using (var find = conn.CreateCommand())
        {
            find.Transaction = tx;
            find.CommandText = """
                SELECT id, remoteConflictId, baseVersion
                FROM sync_conflicts
                WHERE companyId=$c AND entityType=$t AND entityId=$e AND resolved=0
                ORDER BY detectedAt DESC LIMIT 1
                """;
            find.Parameters.AddWithValue("$c", conflict.CompanyId);
            find.Parameters.AddWithValue("$t", conflict.EntityType);
            find.Parameters.AddWithValue("$e", conflict.EntityId);
            using var reader = find.ExecuteReader();
            if (reader.Read())
            {
                existingId = reader.GetString(0);
                existingRemoteId = reader.GetString(1);
                existingBaseVersion = reader.GetInt32(2);
            }
        }

        var saved = existingId is null
            ? conflict
            : conflict with
            {
                Id = existingId,
                RemoteConflictId = string.IsNullOrWhiteSpace(conflict.RemoteConflictId)
                    ? existingRemoteId : conflict.RemoteConflictId,
                BaseVersion = conflict.BaseVersion < 0 ? existingBaseVersion : conflict.BaseVersion
            };
        UpsertConflict(conn, tx, saved);
        tx.Commit();
    }

    public void MarkOutboxEntityStatus(string companyId, string entityId, string status, string lastError = "")
    {
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = """
            UPDATE sync_outbox
            SET status=$s, attempts=attempts+1, lastError=$e
            WHERE companyId=$c AND entityId=$id
              AND status IN ('EN_ATTENTE','ÉCHEC','CONFLIT')
            """;
        cmd.Parameters.AddWithValue("$s", status);
        cmd.Parameters.AddWithValue("$e", lastError);
        cmd.Parameters.AddWithValue("$c", companyId);
        cmd.Parameters.AddWithValue("$id", entityId);
        cmd.ExecuteNonQuery();
    }

    /// <summary>
    /// Explicitly rebases a user-approved local conflict on the currently observed server
    /// version. The new operation gets a fresh idempotency key; the original payload is kept.
    /// A race after this read is still protected by the server's baseVersion comparison.
    /// </summary>
    public bool RequeueLocalConflict(string companyId, string actorName, SyncConflictEntity conflict,
        bool serverRecordExists, int serverVersion)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();

        SyncOutboxEntity? pending = null;
        using (var find = conn.CreateCommand())
        {
            find.Transaction = tx;
            find.CommandText = """
                SELECT id, companyId, entityType, entityId, operation, payloadJson, idempotencyKey,
                       status, attempts, lastError, createdAt, baseVersion
                FROM sync_outbox
                WHERE companyId=$c AND entityId=$e AND status='CONFLIT'
                ORDER BY createdAt DESC, rowid DESC LIMIT 1
                """;
            find.Parameters.AddWithValue("$c", companyId);
            find.Parameters.AddWithValue("$e", conflict.EntityId);
            using var reader = find.ExecuteReader();
            if (reader.Read())
                pending = new SyncOutboxEntity(
                    reader.GetString(0), reader.GetString(1), reader.GetString(2), reader.GetString(3),
                    reader.GetString(4), reader.GetString(5), reader.GetString(6), reader.GetString(7),
                    reader.GetInt32(8), reader.GetString(9), reader.GetInt64(10), reader.GetInt32(11));
        }

        if (pending is null)
        {
            tx.Rollback();
            return false;
        }

        var operation = pending.Operation;
        if (operation == "CREATE" && serverRecordExists) operation = "UPDATE";
        else if (operation == "UPDATE" && !serverRecordExists) operation = "CREATE";
        else if (operation is not ("CREATE" or "UPDATE" or "UPSERT" or "SOFT_DELETE" or "RESTORE" or "HARD_DELETE"))
            operation = serverRecordExists ? "UPDATE" : "CREATE";

        using (var supersede = conn.CreateCommand())
        {
            supersede.Transaction = tx;
            supersede.CommandText = """
                UPDATE sync_outbox
                SET status='SUPERSEDED', lastError='Remplacé après choix explicite de garder la modification locale'
                WHERE companyId=$c AND entityId=$e AND status IN ('EN_ATTENTE','ÉCHEC','CONFLIT')
                """;
            supersede.Parameters.AddWithValue("$c", companyId);
            supersede.Parameters.AddWithValue("$e", conflict.EntityId);
            supersede.ExecuteNonQuery();
        }

        var next = new SyncOutboxEntity(
            Formatters.NewUuid(), companyId, pending.EntityType, pending.EntityId,
            operation, pending.PayloadJson, Formatters.NewUuid(),
            "EN_ATTENTE", 0, "", Formatters.NowMs(), serverRecordExists ? serverVersion : 0);
        InsertOutboxDirect(conn, tx, next);
        UpsertConflict(conn, tx, conflict with { Resolved = true, Resolution = "KEEP_LOCAL_REBASED" });
        InsertAudit(conn, tx, companyId, actorName, "SYNC", "Résolution conflit (KEEP_LOCAL_REBASED)", conflict.RecordTitle);
        tx.Commit();
        return true;
    }

    public void RemoveLocalEntityForConflict(string companyId, string entityType, string entityId)
    {
        var table = (entityType ?? "").Trim().ToUpperInvariant() switch
        {
            "EMPLOYEE" or "EMPLOYÉ" => "employees",
            "VEHICLE" or "VÉHICULE" => "vehicles",
            "EQUIPMENT" or "ÉQUIPEMENT" => "equipment",
            "CONTRACT" or "CONTRAT" => "contracts",
            "DOCUMENT" => "doc_attachments",
            "TASK" or "TÂCHE" => "tasks",
            "APPOINTMENT" or "RENDEZ-VOUS" => "appointments",
            "STOCK" => "stock_items",
            "INVOICE" or "FACTURE" => "invoices",
            _ => null
        };
        if (table is null) throw new ArgumentException("Type d'entité non pris en charge.", nameof(entityType));

        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        using var cmd = conn.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = $"DELETE FROM {table} WHERE companyId=$c AND id=$id";
        cmd.Parameters.AddWithValue("$c", companyId);
        cmd.Parameters.AddWithValue("$id", entityId);
        cmd.ExecuteNonQuery();
        tx.Commit();
    }

    private static readonly JsonSerializerOptions CanonicalJsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase
    };

    private static string SerializeCanonical<T>(T value) => JsonSerializer.Serialize(value, CanonicalJsonOptions);

    // ===================== Synchronisation cloud entrante (pull) =====================

    public bool HasPendingOutboxForEntity(string cid, string entityId)
    {
        using var conn = OpenConnection();
        using var cmd = conn.CreateCommand();
        cmd.CommandText = "SELECT COUNT(*) FROM sync_outbox WHERE companyId=$c AND entityId=$e AND status IN ('EN_ATTENTE','ÉCHEC','CONFLIT')";
        cmd.Parameters.AddWithValue("$c", cid);
        cmd.Parameters.AddWithValue("$e", entityId);
        return Convert.ToInt32(cmd.ExecuteScalar()) > 0;
    }

    public void UpsertRemoteDocument(DocAttachmentEntity doc)
    {
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        UpsertDocument(conn, tx, doc);
        tx.Commit();
    }

    private static string JStr(JsonElement p, string name, string fallback = "") =>
        p.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? fallback : fallback;

    private static long JLong(JsonElement p, string name, long fallback = 0)
    {
        if (!p.TryGetProperty(name, out var v)) return fallback;
        if (v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out var l)) return l;
        if (v.ValueKind == JsonValueKind.String && long.TryParse(v.GetString(), out var ls)) return ls;
        if (v.ValueKind == JsonValueKind.Number && v.TryGetDouble(out var d)) return (long)d;
        return fallback;
    }

    private static long? JLongN(JsonElement p, string name)
    {
        if (!p.TryGetProperty(name, out var v) || v.ValueKind is JsonValueKind.Null or JsonValueKind.Undefined) return null;
        return JLong(p, name, 0);
    }

    private static int JInt(JsonElement p, string name, int fallback = 0)
    {
        if (!p.TryGetProperty(name, out var v)) return fallback;
        if (v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out var i)) return i;
        if (v.ValueKind == JsonValueKind.String && int.TryParse(v.GetString(), out var s)) return s;
        return fallback;
    }

    private static double JDouble(JsonElement p, string name, double fallback = 0)
    {
        if (!p.TryGetProperty(name, out var v)) return fallback;
        if (v.ValueKind == JsonValueKind.Number && v.TryGetDouble(out var d)) return d;
        if (v.ValueKind == JsonValueKind.String && double.TryParse(v.GetString(), System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out var s)) return s;
        return fallback;
    }

    private static bool JBool(JsonElement p, string name, bool fallback = false)
    {
        if (!p.TryGetProperty(name, out var v)) return fallback;
        if (v.ValueKind == JsonValueKind.True) return true;
        if (v.ValueKind == JsonValueKind.False) return false;
        return fallback;
    }

    /// <summary>
    /// Applique un enregistrement reçu du serveur (sync_pull) dans la base locale.
    /// Retourne false si le type n'est pas géré localement.
    /// </summary>
    public bool ApplyRemoteChange(string localCompanyId, string entityType, string entityId, JsonElement p,
        int version, bool isDeleted, long? deletedAt, long updatedAt)
    {
        var type = (entityType ?? "").Trim().ToUpperInvariant();
        using var conn = OpenConnection();
        using var tx = conn.BeginTransaction();
        switch (type)
        {
            case "COMPANY":
                UpsertCompany(conn, tx, new CompanyEntity(
                    entityId,
                    JStr(p, "name"),
                    JStr(p, "sector", "Services"),
                    JStr(p, "taxId"),
                    JStr(p, "address"),
                    JStr(p, "phone"),
                    JStr(p, "email"),
                    JStr(p, "currency", "DZD"),
                    JDouble(p, "defaultVatRate", 19),
                    UpdatedAt: updatedAt));
                break;
            case "EMPLOYEE":
                UpsertEmployee(conn, tx, new EmployeeEntity(
                    entityId, localCompanyId, JStr(p, "fullName"), JStr(p, "jobTitle"),
                    JStr(p, "department", "Opérations"), JStr(p, "phone"), JStr(p, "email"),
                    JStr(p, "contractType", "CDI"), JStr(p, "status", "ACTIF"), JLongN(p, "documentExpiryAt"),
                    JStr(p, "notes"), version, SyncStates.Synced, isDeleted, deletedAt,
                    JLong(p, "createdAt", updatedAt), updatedAt));
                break;
            case "VEHICLE":
                UpsertVehicle(conn, tx, new VehicleEntity(
                    entityId, localCompanyId, JStr(p, "registrationNumber"), JStr(p, "brand"), JStr(p, "model"),
                    JInt(p, "year", 2024), JInt(p, "mileageKm"), JStr(p, "assignedEmployee"), JStr(p, "status", "OPÉRATIONNEL"),
                    JLongN(p, "insuranceExpiryAt"), JLongN(p, "inspectionExpiryAt"), JLongN(p, "nextMaintenanceAt"),
                    JDouble(p, "totalExpenses"), JStr(p, "notes"), version, SyncStates.Synced, isDeleted, deletedAt, updatedAt));
                break;
            case "EQUIPMENT":
                UpsertEquipment(conn, tx, new EquipmentEntity(
                    entityId, localCompanyId, JStr(p, "name"), JStr(p, "category", "Général"),
                    JStr(p, "serialNumber"), JStr(p, "location"), JStr(p, "assignedEmployee"),
                    JStr(p, "conditionStatus", "BON ÉTAT"), JLongN(p, "nextMaintenanceAt"), JStr(p, "notes"),
                    version, SyncStates.Synced, isDeleted, deletedAt, updatedAt));
                break;
            case "CONTRACT":
                UpsertContract(conn, tx, new ContractEntity(
                    entityId, localCompanyId, JStr(p, "title"), JStr(p, "partyName"), JStr(p, "contractType", "CLIENT"),
                    JLong(p, "startDateAt", updatedAt), JLongN(p, "endDateAt"), JBool(p, "autoRenew"),
                    JStr(p, "status", "ACTIF"), JDouble(p, "valueAmount"), JStr(p, "notes"),
                    version, SyncStates.Synced, isDeleted, deletedAt, updatedAt));
                break;
            case "DOCUMENT":
            {
                var existingPath = GetDocuments(localCompanyId, includeDeleted: true).FirstOrDefault(d => d.Id == entityId)?.LocalPath ?? "";
                UpsertDocument(conn, tx, new DocAttachmentEntity(
                    entityId, localCompanyId, JStr(p, "title", JStr(p, "fileName", "Document")), JStr(p, "fileName", "document"),
                    JStr(p, "fileType", "UNKNOWN"), JStr(p, "category", "Administratif"),
                    JStr(p, "linkedEntityType", "GÉNÉRAL"), JStr(p, "linkedEntityName"), JLong(p, "sizeBytes"),
                    existingPath, JStr(p, "sha256Hash"), version, SyncStates.Synced, isDeleted, deletedAt,
                    JLong(p, "createdAt", updatedAt)));
                break;
            }
            case "TASK":
                UpsertTask(conn, tx, new TaskEntity(
                    entityId, localCompanyId, JStr(p, "title"), JStr(p, "description"), JStr(p, "assigneeName"),
                    JStr(p, "priority", "NORMALE"), JStr(p, "status", "À FAIRE"), JLongN(p, "dueDateAt"),
                    version, SyncStates.Synced, isDeleted, deletedAt, updatedAt));
                break;
            case "APPOINTMENT":
                UpsertAppointment(conn, tx, new AppointmentEntity(
                    entityId, localCompanyId, JStr(p, "title"), JStr(p, "location"), JStr(p, "assignedEmployee"),
                    JLong(p, "startsAt", updatedAt), JInt(p, "durationMinutes", 60), JStr(p, "recurrence", "AUCUNE"),
                    JStr(p, "notes"), version, SyncStates.Synced, isDeleted, deletedAt, updatedAt));
                break;
            case "STOCK":
                UpsertStockItem(conn, tx, new StockItemEntity(
                    entityId, localCompanyId, JStr(p, "name"), JStr(p, "sku"), JStr(p, "category", "Général"),
                    JStr(p, "unit", "unité"), JDouble(p, "quantity"), JDouble(p, "minThreshold", 5),
                    JStr(p, "location", "Dépôt principal"), JStr(p, "supplierName"), JDouble(p, "unitPrice"),
                    version, SyncStates.Synced, isDeleted, deletedAt, updatedAt));
                break;
            case "INVOICE":
                UpsertInvoice(conn, tx, new InvoiceEntity(
                    entityId, localCompanyId, JStr(p, "invoiceNumber"), JStr(p, "customerName"), JStr(p, "itemsSummary"),
                    JDouble(p, "subtotalHt"), JDouble(p, "discountPercent"), JDouble(p, "vatRatePercent", 19),
                    JDouble(p, "vatAmount"), JDouble(p, "totalTtc"), JStr(p, "currency", "DZD"),
                    JStr(p, "status", "EN ATTENTE"), JLong(p, "issueDateAt", updatedAt), JLongN(p, "dueDateAt"),
                    JLongN(p, "paidAt"), version, SyncStates.Synced, isDeleted, deletedAt, updatedAt));
                break;
            default:
                tx.Rollback();
                return false;
        }
        RecordServerVersion(conn, tx, localCompanyId, type, entityId, version, updatedAt);
        tx.Commit();
        return true;
    }
}
