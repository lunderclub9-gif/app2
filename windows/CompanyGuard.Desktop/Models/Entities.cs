namespace CompanyGuard.Desktop.Models;

public static class SyncStates
{
    public const string LocalOnly = "LOCAL_ONLY";
    public const string PendingSync = "PENDING_SYNC";
    public const string Synced = "SYNCED";
    public const string Conflict = "CONFLICT";
    public const string Failed = "FAILED";
}

public static class Roles
{
    public const string Owner = "PROPRIÉTAIRE";
    public const string Admin = "ADMIN";
    public const string Manager = "GESTIONNAIRE";
    public const string Viewer = "LECTEUR";

    public static bool CanManageDevices(string role) => role is Owner or Admin;
    public static bool CanPermanentlyDelete(string role) => role is Owner or Admin;
    public static bool CanRestoreBackup(string role) => role is Owner or Admin;
    public static bool CanEditServerSettings(string role) => role is Owner or Admin;
    public static bool CanWriteBusinessRecords(string role) => role != Viewer;
}

public sealed record CompanyEntity(
    string Id,
    string Name,
    string Sector = "Services",
    string TaxId = "",
    string Address = "",
    string Phone = "",
    string Email = "",
    string Currency = "DZD",
    double DefaultVatRate = 19.0,
    string WorkspaceMode = SyncStates.LocalOnly,
    string ServerUrl = "",
    long CreatedAt = 0,
    long UpdatedAt = 0
);

public sealed record UserAccountEntity(
    string Id,
    string CompanyId,
    string FullName,
    string Email,
    string Role,
    string PasswordHash,
    string PasswordSalt,
    bool IsCentralAccount = false,
    bool IsActive = true,
    long LastLoginAt = 0,
    long CreatedAt = 0
);

public sealed record ConnectedDeviceEntity(
    string Id,
    string CompanyId,
    string UserId,
    string DeviceName,
    string Platform,
    string PairingCode = "",
    string ApprovalStatus = "APPROUVÉ",
    bool IsCurrentDevice = false,
    long LastSeenAt = 0,
    long? LastSyncAt = null,
    bool IsRevoked = false
);

public sealed record EmployeeEntity(
    string Id,
    string CompanyId,
    string FullName,
    string JobTitle,
    string Department = "Opérations",
    string Phone = "",
    string Email = "",
    string ContractType = "CDI",
    string Status = "ACTIF",
    long? DocumentExpiryAt = null,
    string Notes = "",
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long CreatedAt = 0,
    long UpdatedAt = 0
);

public sealed record VehicleEntity(
    string Id,
    string CompanyId,
    string RegistrationNumber,
    string Brand,
    string Model,
    int Year = 2024,
    int MileageKm = 0,
    string AssignedEmployee = "",
    string Status = "OPÉRATIONNEL",
    long? InsuranceExpiryAt = null,
    long? InspectionExpiryAt = null,
    long? NextMaintenanceAt = null,
    double TotalExpenses = 0,
    string Notes = "",
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long UpdatedAt = 0
);

public sealed record EquipmentEntity(
    string Id,
    string CompanyId,
    string Name,
    string Category = "Général",
    string SerialNumber = "",
    string Location = "",
    string AssignedEmployee = "",
    string ConditionStatus = "BON ÉTAT",
    long? NextMaintenanceAt = null,
    string Notes = "",
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long UpdatedAt = 0
);

public sealed record ContractEntity(
    string Id,
    string CompanyId,
    string Title,
    string PartyName,
    string ContractType = "CLIENT",
    long StartDateAt = 0,
    long? EndDateAt = null,
    bool AutoRenew = false,
    string Status = "ACTIF",
    double ValueAmount = 0,
    string Notes = "",
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long UpdatedAt = 0
);

public sealed record DocAttachmentEntity(
    string Id,
    string CompanyId,
    string Title,
    string FileName,
    string FileType,
    string Category = "Administratif",
    string LinkedEntityType = "GÉNÉRAL",
    string LinkedEntityName = "",
    long SizeBytes = 0,
    string LocalPath = "",
    string Sha256Hash = "",
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long CreatedAt = 0
);

public sealed record TaskEntity(
    string Id,
    string CompanyId,
    string Title,
    string Description = "",
    string AssigneeName = "",
    string Priority = "NORMALE",
    string Status = "À FAIRE",
    long? DueDateAt = null,
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long UpdatedAt = 0
);

public sealed record AppointmentEntity(
    string Id,
    string CompanyId,
    string Title,
    string Location = "",
    string AssignedEmployee = "",
    long StartsAt = 0,
    int DurationMinutes = 60,
    string Recurrence = "AUCUNE",
    string Notes = "",
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long UpdatedAt = 0
);

public sealed record StockItemEntity(
    string Id,
    string CompanyId,
    string Name,
    string Sku = "",
    string Category = "Général",
    string Unit = "unité",
    double Quantity = 0,
    double MinThreshold = 5,
    string Location = "Dépôt principal",
    string SupplierName = "",
    double UnitPrice = 0,
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long UpdatedAt = 0
);

public sealed record StockMovementEntity(
    string Id,
    string CompanyId,
    string StockItemId,
    string ItemName,
    string MovementType,
    double QuantityDelta,
    double ResultingQuantity,
    string Reason = "",
    long CreatedAt = 0
);

public sealed record InvoiceEntity(
    string Id,
    string CompanyId,
    string InvoiceNumber,
    string CustomerName,
    string ItemsSummary,
    double SubtotalHt,
    double DiscountPercent = 0,
    double VatRatePercent = 19.0,
    double VatAmount = 0,
    double TotalTtc = 0,
    string Currency = "DZD",
    string Status = "EN ATTENTE",
    long IssueDateAt = 0,
    long? DueDateAt = null,
    long? PaidAt = null,
    int Version = 1,
    string SyncState = SyncStates.LocalOnly,
    bool IsDeleted = false,
    long? DeletedAt = null,
    long UpdatedAt = 0
);

public sealed record ReminderStateEntity(
    string Id,
    string CompanyId,
    bool IsRead = false,
    long? SnoozedUntilAt = null,
    long UpdatedAt = 0
);

public sealed record SyncOutboxEntity(
    string Id,
    string CompanyId,
    string EntityType,
    string EntityId,
    string Operation,
    string PayloadJson,
    string IdempotencyKey,
    string Status = "EN_ATTENTE",
    int Attempts = 0,
    string LastError = "",
    long CreatedAt = 0,
    int BaseVersion = -1
);

public sealed record SyncConflictEntity(
    string Id,
    string CompanyId,
    string EntityType,
    string EntityId,
    string RecordTitle,
    string LocalSummary,
    string ServerSummary,
    bool Resolved = false,
    string Resolution = "",
    long DetectedAt = 0,
    string RemoteConflictId = "",
    int BaseVersion = -1
);

public sealed record AuditLogEntity(
    string Id,
    string CompanyId,
    string ActorName,
    string Module,
    string Action,
    string TargetLabel,
    long CreatedAt = 0
);

public sealed record BackupRecordEntity(
    string Id,
    string CompanyId,
    string FileName,
    string FilePath,
    int RecordCount,
    long SizeBytes,
    string Sha256Checksum,
    bool Encrypted = true,
    bool Verified = true,
    int FormatVersion = 3,
    string EncryptionMode = "PORTABLE_AES256GCM",
    string KdfInfo = "PBKDF2-HMAC-SHA256 (210 000 itér.)",
    long CreatedAt = 0
);

public sealed record DerivedReminder(
    string Id,
    string Title,
    string Subtitle,
    string Category,
    long? DueAt,
    string Severity,
    bool IsRead = false,
    bool IsSnoozed = false
);

public sealed record TrashEntry(
    string Id,
    string EntityType,
    string Title,
    string Subtitle,
    long DeletedAt
);

public sealed record SearchResultItem(
    string Id,
    string Category,
    string Title,
    string Subtitle,
    string TargetModule
);

public sealed record InvoiceTotals(
    decimal SubtotalHt,
    decimal DiscountAmount,
    decimal TaxableHt,
    decimal VatAmount,
    decimal TotalTtc
);

public sealed record PairingTokenState(
    string Token,
    long ExpiresAt,
    string CompanyId,
    bool Consumed = false,
    bool Revoked = false,
    string RemoteTokenId = ""
)
{
    public bool IsExpired(long? nowMs = null) => (nowMs ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) >= ExpiresAt;
    public bool IsUsable(long? nowMs = null) => !Consumed && !Revoked && !IsExpired(nowMs);
}

public sealed record DatabaseDiagnostics(
    long DbSizeBytes,
    long WorkingSetMb,
    int PendingOutboxCount,
    int OpenConflictsCount,
    string DbPath
);
