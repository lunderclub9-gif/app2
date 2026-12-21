using System.IO;
using System.Text.Json;
using System.Text.Json.Nodes;
using CompanyGuard.Desktop.Models;

namespace CompanyGuard.Desktop.Services;

public sealed record BackupPreview(
    BackupRecordEntity Record,
    bool FileIntegrityValid,
    bool AuthenticityValid,
    string CompanyId,
    string CompanyName,
    int EmployeesCount,
    int VehiclesCount,
    int EquipmentCount,
    int ContractsCount,
    int DocumentsCount,
    int AttachmentsIncludedCount,
    int TasksCount,
    int AppointmentsCount,
    int StockCount,
    int InvoicesCount,
    int OutboxCount,
    string EncryptionSummary
);

/// <summary>
/// Sauvegardes portables chiffrées V3 compatibles avec Android (BackupManager.kt).
/// </summary>
public sealed class BackupService(DatabaseService db)
{
    public BackupRecordEntity CreatePortableBackup(string companyId, string actorName, string password)
    {
        var company = db.GetCompanyById(companyId) ?? throw new InvalidOperationException("Entreprise introuvable.");
        var users = db.GetUsers(companyId);
        var devices = db.GetDevices(companyId);
        var employees = db.GetEmployees(companyId, includeDeleted: true);
        var vehicles = db.GetVehicles(companyId, includeDeleted: true);
        var equipment = db.GetEquipment(companyId, includeDeleted: true);
        var contracts = db.GetContracts(companyId, includeDeleted: true);
        var docs = db.GetDocuments(companyId, includeDeleted: true);
        var tasks = db.GetTasks(companyId, includeDeleted: true);
        var appts = db.GetAppointments(companyId, includeDeleted: true);
        var stock = db.GetStockItems(companyId, includeDeleted: true);
        var moves = db.GetStockMovements(companyId);
        var invoices = db.GetInvoices(companyId, includeDeleted: true);
        var reminders = db.GetReminderStates(companyId);
        var outbox = db.GetOutbox(companyId);
        var conflicts = db.GetConflicts(companyId);
        var audits = db.GetAuditLogs(companyId, 500);

        var createdAt = Formatters.NowMs();
        var docsArr = new JsonArray();
        var included = 0;
        foreach (var d in docs)
        {
            string? b64 = null;
            if (File.Exists(d.LocalPath) && new FileInfo(d.LocalPath).Length <= SecurityService.MaxAttachmentBytes)
            {
                var raw = File.ReadAllBytes(d.LocalPath);
                if (string.IsNullOrEmpty(d.Sha256Hash) || SecurityService.Sha256Hex(raw).Equals(d.Sha256Hash, StringComparison.OrdinalIgnoreCase))
                {
                    b64 = Convert.ToBase64String(raw);
                    included++;
                }
            }
            docsArr.Add(new JsonObject
            {
                ["id"] = d.Id, ["companyId"] = d.CompanyId, ["title"] = d.Title, ["fileName"] = d.FileName,
                ["fileType"] = d.FileType, ["category"] = d.Category, ["linkedEntityType"] = d.LinkedEntityType,
                ["linkedEntityName"] = d.LinkedEntityName, ["sizeBytes"] = d.SizeBytes, ["sha256Hash"] = d.Sha256Hash,
                ["version"] = d.Version, ["syncState"] = d.SyncState, ["isDeleted"] = d.IsDeleted,
                ["deletedAt"] = d.DeletedAt, ["createdAt"] = d.CreatedAt, ["contentB64"] = b64
            });
        }

        var payload = new JsonObject
        {
            ["format"] = "COMPANY_GUARD_BACKUP_PAYLOAD_V3",
            ["schemaVersion"] = 3,
            ["createdAt"] = createdAt,
            ["companyId"] = companyId,
            ["companyName"] = company.Name,
            ["company"] = JsonSerializer.SerializeToNode(company, CamelOpts),
            ["userAccounts"] = JsonSerializer.SerializeToNode(users, CamelOpts),
            ["devices"] = JsonSerializer.SerializeToNode(devices, CamelOpts),
            ["employees"] = JsonSerializer.SerializeToNode(employees, CamelOpts),
            ["vehicles"] = JsonSerializer.SerializeToNode(vehicles, CamelOpts),
            ["equipment"] = JsonSerializer.SerializeToNode(equipment, CamelOpts),
            ["contracts"] = JsonSerializer.SerializeToNode(contracts, CamelOpts),
            ["documents"] = docsArr,
            ["tasks"] = JsonSerializer.SerializeToNode(tasks, CamelOpts),
            ["appointments"] = JsonSerializer.SerializeToNode(appts, CamelOpts),
            ["stock"] = JsonSerializer.SerializeToNode(stock, CamelOpts),
            ["stockMovements"] = JsonSerializer.SerializeToNode(moves, CamelOpts),
            ["invoices"] = JsonSerializer.SerializeToNode(invoices, CamelOpts),
            ["reminderStates"] = JsonSerializer.SerializeToNode(reminders, CamelOpts),
            ["syncOutbox"] = JsonSerializer.SerializeToNode(outbox, CamelOpts),
            ["syncConflicts"] = JsonSerializer.SerializeToNode(conflicts, CamelOpts),
            ["auditLogs"] = JsonSerializer.SerializeToNode(audits, CamelOpts)
        };

        var encBytes = SecurityService.EncryptPortableBackup(payload.ToJsonString(), password, companyId, createdAt);
        var sha = SecurityService.Sha256Hex(encBytes);
        var dir = Path.Combine(db.BackupsDirectory, companyId);
        Directory.CreateDirectory(dir);
        var fileName = $"cg_portable_v3_{createdAt}.cgbak";
        var path = Path.Combine(dir, fileName);
        File.WriteAllBytes(path, encBytes);

        var count = employees.Count + vehicles.Count + equipment.Count + contracts.Count + docs.Count + tasks.Count + appts.Count + stock.Count + invoices.Count;
        var rec = new BackupRecordEntity(Formatters.NewUuid(), companyId, fileName, path, count, encBytes.Length, sha, true, true, 3, "PORTABLE_AES256GCM", $"PBKDF2-HMAC-SHA256 ({SecurityService.BackupKdfIterations} itér.)", createdAt);
        db.InsertBackupRecord(rec);
        db.LogAuditPublic(companyId, actorName, "SAUVEGARDE", "Sauvegarde portable V3 (AES-256-GCM)", $"{count} élém., {included}/{docs.Count} pièce(s)");
        return rec;
    }

    public bool VerifyFileSha256(BackupRecordEntity rec)
    {
        if (!File.Exists(rec.FilePath)) return false;
        return SecurityService.Sha256Hex(File.ReadAllBytes(rec.FilePath)).Equals(rec.Sha256Checksum, StringComparison.OrdinalIgnoreCase);
    }

    public BackupPreview PreviewPortableBackup(BackupRecordEntity rec, string password)
    {
        var (doc, env) = ReadAndDecrypt(rec, password);
        var root = doc.RootElement;
        var docsCount = root.TryGetProperty("documents", out var da) ? da.GetArrayLength() : 0;
        var attCount = 0;
        if (root.TryGetProperty("documents", out var da2))
        {
            foreach (var d in da2.EnumerateArray())
            {
                if (d.TryGetProperty("contentB64", out var b) && b.ValueKind == JsonValueKind.String && !string.IsNullOrEmpty(b.GetString()))
                    attCount++;
            }
        }
        return new BackupPreview(
            rec,
            true,
            true,
            env.CompanyId,
            root.TryGetProperty("companyName", out var cn) ? cn.GetString() ?? "" : "",
            ArrayLen(root, "employees"),
            ArrayLen(root, "vehicles"),
            ArrayLen(root, "equipment"),
            ArrayLen(root, "contracts"),
            docsCount,
            attCount,
            ArrayLen(root, "tasks"),
            ArrayLen(root, "appointments"),
            ArrayLen(root, "stock"),
            ArrayLen(root, "invoices"),
            ArrayLen(root, "syncOutbox"),
            $"{env.Cipher} • {env.Kdf} ({env.Iterations} itér.) • AAD vérifié"
        );
    }

    public int RestorePortableBackup(BackupRecordEntity rec, string password, string actorName)
    {
        var (doc, env) = ReadAndDecrypt(rec, password);
        var root = doc.RootElement;
        var cid = env.CompanyId;
        var stagingDir = Path.Combine(Path.GetTempPath(), $"cg_restore_{Formatters.NewUuid()}");
        var finalDocsDir = Path.Combine(db.DocumentsDirectory, cid);
        Directory.CreateDirectory(finalDocsDir);
        var staged = new List<(string DocId, string TempPath, string FinalPath)>();
        var finalMap = new Dictionary<string, string>();
        var restored = 0;

        try
        {
            if (root.TryGetProperty("documents", out var docsArr))
            {
                Directory.CreateDirectory(stagingDir);
                foreach (var o in docsArr.EnumerateArray())
                {
                    if (o.TryGetProperty("contentB64", out var b) && b.ValueKind == JsonValueKind.String && !string.IsNullOrEmpty(b.GetString()))
                    {
                        var rawDocId = o.GetProperty("id").GetString() ?? "";
                        var safeDocId = new string(rawDocId.Select(ch => char.IsLetterOrDigit(ch) || ch is '-' or '_' ? ch : '_').ToArray());
                        if (string.IsNullOrWhiteSpace(safeDocId))
                            throw new InvalidDataException("Identifiant document invalide dans la sauvegarde.");
                        var rawName = o.GetProperty("fileName").GetString() ?? "doc";
                        var safeName = new string(rawName.Select(ch => char.IsLetterOrDigit(ch) || ch is '.' or '_' or '-' ? ch : '_').ToArray());
                        var bytes = Convert.FromBase64String(b.GetString()!);
                        var expected = o.TryGetProperty("sha256Hash", out var h) ? h.GetString() ?? "" : "";
                        if (!string.IsNullOrEmpty(expected) && !SecurityService.Sha256Hex(bytes).Equals(expected, StringComparison.OrdinalIgnoreCase))
                            throw new InvalidDataException($"Pièce jointe corrompue : {rawName}");

                        var stagingRoot = Path.GetFullPath(stagingDir) + Path.DirectorySeparatorChar;
                        var finalRoot = Path.GetFullPath(finalDocsDir) + Path.DirectorySeparatorChar;
                        var tempPath = Path.GetFullPath(Path.Combine(stagingDir, $"{safeDocId}_{safeName}"));
                        var finalPath = Path.GetFullPath(Path.Combine(finalDocsDir, $"{safeDocId}_{safeName}"));
                        if (!tempPath.StartsWith(stagingRoot, StringComparison.OrdinalIgnoreCase) ||
                            !finalPath.StartsWith(finalRoot, StringComparison.OrdinalIgnoreCase))
                            throw new InvalidDataException($"Chemin pièce jointe refusé (traversée bloquée) : {rawName}");

                        File.WriteAllBytes(tempPath, bytes);
                        staged.Add((rawDocId, tempPath, finalPath));
                        finalMap[rawDocId] = finalPath;
                    }
                }
            }

            using var conn = db.OpenConnection();
            using var tx = conn.BeginTransaction();

            if (root.TryGetProperty("company", out var co) && co.ValueKind == JsonValueKind.Object)
            {
                var company = JsonSerializer.Deserialize<CompanyEntity>(co.GetRawText(), CamelOpts);
                if (company is not null) DatabaseService.UpsertCompany(conn, tx, company with { Id = cid });
            }
            RestoreList<UserAccountEntity>(root, "userAccounts", x => DatabaseService.UpsertUser(conn, tx, x with { CompanyId = cid }));
            RestoreList<ConnectedDeviceEntity>(root, "devices", x => DatabaseService.UpsertDevice(conn, tx, x with { CompanyId = cid, IsCurrentDevice = false }));
            restored += RestoreList<EmployeeEntity>(root, "employees", x => DatabaseService.UpsertEmployee(conn, tx, x with { CompanyId = cid }));
            restored += RestoreList<VehicleEntity>(root, "vehicles", x => DatabaseService.UpsertVehicle(conn, tx, x with { CompanyId = cid }));
            restored += RestoreList<EquipmentEntity>(root, "equipment", x => DatabaseService.UpsertEquipment(conn, tx, x with { CompanyId = cid }));
            restored += RestoreList<ContractEntity>(root, "contracts", x => DatabaseService.UpsertContract(conn, tx, x with { CompanyId = cid }));
            if (root.TryGetProperty("documents", out var docsArr2))
            {
                foreach (var o in docsArr2.EnumerateArray())
                {
                    var docId = o.GetProperty("id").GetString()!;
                    var entity = new DocAttachmentEntity(
                        docId, cid,
                        o.GetProperty("title").GetString() ?? "",
                        o.GetProperty("fileName").GetString() ?? "",
                        o.GetProperty("fileType").GetString() ?? "PDF",
                        o.TryGetProperty("category", out var c1) ? c1.GetString() ?? "Administratif" : "Administratif",
                        o.TryGetProperty("linkedEntityType", out var c2) ? c2.GetString() ?? "GÉNÉRAL" : "GÉNÉRAL",
                        o.TryGetProperty("linkedEntityName", out var c3) ? c3.GetString() ?? "" : "",
                        o.TryGetProperty("sizeBytes", out var c4) ? c4.GetInt64() : 0,
                        finalMap.TryGetValue(docId, out var fp) ? fp : "",
                        o.TryGetProperty("sha256Hash", out var c5) ? c5.GetString() ?? "" : "",
                        o.TryGetProperty("version", out var c6) ? c6.GetInt32() : 1,
                        o.TryGetProperty("syncState", out var c7) ? c7.GetString() ?? SyncStates.LocalOnly : SyncStates.LocalOnly,
                        o.TryGetProperty("isDeleted", out var c8) && c8.GetBoolean(),
                        o.TryGetProperty("deletedAt", out var c9) && c9.ValueKind == JsonValueKind.Number ? c9.GetInt64() : null,
                        o.TryGetProperty("createdAt", out var c10) ? c10.GetInt64() : Formatters.NowMs()
                    );
                    DatabaseService.UpsertDocument(conn, tx, entity);
                    restored++;
                }
            }
            restored += RestoreList<TaskEntity>(root, "tasks", x => DatabaseService.UpsertTask(conn, tx, x with { CompanyId = cid }));
            restored += RestoreList<AppointmentEntity>(root, "appointments", x => DatabaseService.UpsertAppointment(conn, tx, x with { CompanyId = cid }));
            restored += RestoreList<StockItemEntity>(root, "stock", x => DatabaseService.UpsertStockItem(conn, tx, x with { CompanyId = cid }));
            RestoreList<StockMovementEntity>(root, "stockMovements", x => DatabaseService.InsertStockMovement(conn, tx, x with { CompanyId = cid }));
            restored += RestoreList<InvoiceEntity>(root, "invoices", x => DatabaseService.UpsertInvoice(conn, tx, x with { CompanyId = cid }));
            RestoreList<ReminderStateEntity>(root, "reminderStates", x => DatabaseService.UpsertReminderState(conn, tx, x with { CompanyId = cid }));
            RestoreList<SyncOutboxEntity>(root, "syncOutbox", x => DatabaseService.InsertOutboxDirect(conn, tx, x with { CompanyId = cid }));
            RestoreList<SyncConflictEntity>(root, "syncConflicts", x => DatabaseService.UpsertConflict(conn, tx, x with { CompanyId = cid }));
            RestoreList<AuditLogEntity>(root, "auditLogs", x => DatabaseService.InsertAuditDirect(conn, tx, x with { CompanyId = cid }));
            DatabaseService.InsertAudit(conn, tx, cid, actorName, "SAUVEGARDE", "Restauration portable V3 réussie", $"{restored} élém., {staged.Count} pièce(s)");
            tx.Commit();

            foreach (var (_, tempPath, finalPath) in staged)
                File.Copy(tempPath, finalPath, overwrite: true);

            return restored;
        }
        finally
        {
            doc.Dispose();
            if (Directory.Exists(stagingDir)) Directory.Delete(stagingDir, recursive: true);
        }
    }

    private static readonly JsonSerializerOptions CamelOpts = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true
    };

    private static (JsonDocument Doc, SecurityService.DecryptedBackupEnvelope Env) ReadAndDecrypt(BackupRecordEntity rec, string password)
    {
        if (!File.Exists(rec.FilePath)) throw new FileNotFoundException("Fichier de sauvegarde introuvable.");
        var bytes = File.ReadAllBytes(rec.FilePath);
        if (!string.IsNullOrEmpty(rec.Sha256Checksum) &&
            !SecurityService.Sha256Hex(bytes).Equals(rec.Sha256Checksum, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Empreinte SHA-256 invalide : sauvegarde tronquée ou altérée.");

        var env = SecurityService.DecryptPortableBackup(bytes, password);
        var doc = JsonDocument.Parse(env.PlainJson);
        var fmt = doc.RootElement.TryGetProperty("format", out var fp) ? fp.GetString() : "";
        if (fmt != "COMPANY_GUARD_BACKUP_PAYLOAD_V3")
        {
            doc.Dispose();
            throw new InvalidDataException($"Format interne incompatible ({fmt}).");
        }
        return (doc, env);
    }

    private static int ArrayLen(JsonElement root, string prop)
        => root.TryGetProperty(prop, out var el) && el.ValueKind == JsonValueKind.Array ? el.GetArrayLength() : 0;

    private static int RestoreList<T>(JsonElement root, string prop, Action<T> apply)
    {
        if (!root.TryGetProperty(prop, out var arr) || arr.ValueKind != JsonValueKind.Array) return 0;
        var count = 0;
        foreach (var el in arr.EnumerateArray())
        {
            var item = JsonSerializer.Deserialize<T>(el.GetRawText(), CamelOpts);
            if (item is not null)
            {
                apply(item);
                count++;
            }
        }
        return count;
    }
}
