package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object SyncStates {
    const val LOCAL_ONLY = "LOCAL_ONLY"
    const val PENDING_SYNC = "PENDING_SYNC"
    const val SYNCED = "SYNCED"
    const val CONFLICT = "CONFLICT"
    const val FAILED = "FAILED"
}

@Entity(tableName = "companies")
data class CompanyEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sector: String = "Services",
    val taxId: String = "",
    val address: String = "",
    val phone: String = "",
    val email: String = "",
    val currency: String = "DZD",
    val defaultVatRate: Double = 19.0,
    val workspaceMode: String = SyncStates.LOCAL_ONLY, // LOCAL_ONLY | CENTRAL_LINKED
    val serverUrl: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "user_accounts",
    indices = [Index(value = ["email"], unique = true)]
)
data class UserAccountEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val fullName: String,
    val email: String,
    val role: String = "PROPRIÉTAIRE", // PROPRIÉTAIRE | ADMIN | GESTIONNAIRE | LECTEUR
    val passwordHash: String,
    val passwordSalt: String,
    val isCentralAccount: Boolean = false,
    val isActive: Boolean = true,
    val lastLoginAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "connected_devices")
data class ConnectedDeviceEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val userId: String,
    val deviceName: String,
    val platform: String, // ANDROID | WINDOWS
    val pairingCode: String = "",
    val approvalStatus: String = "APPROUVÉ", // APPROUVÉ | EN_ATTENTE | RÉVOQUÉ
    val isCurrentDevice: Boolean = false,
    val lastSeenAt: Long = System.currentTimeMillis(),
    val lastSyncAt: Long? = null,
    val isRevoked: Boolean = false
)

@Entity(
    tableName = "employees",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class EmployeeEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val fullName: String,
    val jobTitle: String,
    val department: String,
    val phone: String = "",
    val email: String = "",
    val contractType: String = "CDI",
    val status: String = "ACTIF", // ACTIF | CONGÉ | INACTIF
    val documentExpiryAt: Long? = null,
    val notes: String = "",
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "vehicles",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class VehicleEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val registrationNumber: String,
    val brand: String,
    val model: String,
    val year: Int = 2024,
    val mileageKm: Int = 0,
    val assignedEmployee: String = "",
    val status: String = "OPÉRATIONNEL", // OPÉRATIONNEL | MAINTENANCE | IMMOBILISÉ
    val insuranceExpiryAt: Long? = null,
    val inspectionExpiryAt: Long? = null,
    val nextMaintenanceAt: Long? = null,
    val totalExpenses: Double = 0.0,
    val notes: String = "",
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "equipment",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class EquipmentEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val category: String,
    val serialNumber: String = "",
    val location: String = "",
    val assignedEmployee: String = "",
    val conditionStatus: String = "BON ÉTAT", // BON ÉTAT | À VÉRIFIER | EN PANNE
    val nextMaintenanceAt: Long? = null,
    val notes: String = "",
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "contracts",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class ContractEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val partyName: String,
    val contractType: String = "CLIENT", // CLIENT | FOURNISSEUR | EMPLOYÉ
    val startDateAt: Long = System.currentTimeMillis(),
    val endDateAt: Long? = null,
    val autoRenew: Boolean = false,
    val status: String = "ACTIF", // ACTIF | EXPIRANT | EXPIRÉ | RÉSILIÉ
    val valueAmount: Double = 0.0,
    val notes: String = "",
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "doc_attachments",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class DocAttachmentEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val fileName: String,
    val fileType: String, // PDF | PNG | JPEG | OFFICE | TEXTE
    val category: String = "Administratif",
    val linkedEntityType: String = "GÉNÉRAL",
    val linkedEntityName: String = "",
    val sizeBytes: Long = 0L,
    val localPath: String = "",
    val sha256Hash: String = "",
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "tasks",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val description: String = "",
    val assigneeName: String = "",
    val priority: String = "NORMALE", // HAUTE | NORMALE | BASSE
    val status: String = "À FAIRE", // À FAIRE | EN COURS | TERMINÉE
    val dueDateAt: Long? = null,
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "appointments",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class AppointmentEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val location: String = "",
    val assignedEmployee: String = "",
    val startsAt: Long,
    val durationMinutes: Int = 60,
    val recurrence: String = "AUCUNE", // AUCUNE | HEBDO | MENSUEL
    val notes: String = "",
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "stock_items",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class StockItemEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val sku: String = "",
    val category: String = "Général",
    val unit: String = "unité",
    val quantity: Double = 0.0,
    val minThreshold: Double = 5.0,
    val location: String = "Dépôt principal",
    val supplierName: String = "",
    val unitPrice: Double = 0.0,
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "stock_movements",
    indices = [Index("companyId"), Index("stockItemId")]
)
data class StockMovementEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val stockItemId: String,
    val itemName: String,
    val movementType: String, // ENTRÉE | SORTIE | AJUSTEMENT
    val quantityDelta: Double,
    val resultingQuantity: Double,
    val reason: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "invoices",
    indices = [Index("companyId"), Index("isDeleted")]
)
data class InvoiceEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val invoiceNumber: String,
    val customerName: String,
    val itemsSummary: String,
    val subtotalHt: Double,
    val discountPercent: Double = 0.0,
    val vatRatePercent: Double = 19.0,
    val vatAmount: Double,
    val totalTtc: Double,
    val currency: String = "DZD",
    val status: String = "EN ATTENTE", // BROUILLON | EN ATTENTE | PAYÉE | EN RETARD
    val issueDateAt: Long = System.currentTimeMillis(),
    val dueDateAt: Long? = null,
    val paidAt: Long? = null,
    val version: Int = 1,
    val syncState: String = SyncStates.LOCAL_ONLY,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "reminder_states")
data class ReminderStateEntity(
    @PrimaryKey val id: String, // Stable deterministic key like "contract:<uuid>"
    val companyId: String,
    val isRead: Boolean = false,
    val snoozedUntilAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "sync_outbox")
data class SyncOutboxEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val entityType: String,
    val entityId: String,
    val operation: String, // CREATE | UPDATE | SOFT_DELETE | RESTORE | HARD_DELETE
    val payloadJson: String,
    val idempotencyKey: String,
    val baseVersion: Int = 0,
    val remoteConflictId: String = "",
    val status: String = "EN_ATTENTE", // EN_ATTENTE | ENVOYÉ | ÉCHEC
    val attempts: Int = 0,
    val lastError: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "sync_server_versions", indices = [Index("companyId"), Index("entityType", "entityId")])
data class SyncServerVersionEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val entityType: String,
    val entityId: String,
    val serverVersion: Int,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "sync_conflicts")
data class SyncConflictEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val entityType: String,
    val entityId: String,
    val recordTitle: String,
    val localSummary: String,
    val serverSummary: String,
    val remoteConflictId: String = "",
    val operation: String = "UPDATE",
    val serverVersion: Int = 0,
    val localPayloadJson: String = "{}",
    val serverPayloadJson: String = "{}",
    val resolved: Boolean = false,
    val resolution: String = "",
    val detectedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val actorName: String,
    val module: String,
    val action: String,
    val targetLabel: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "backup_records")
data class BackupRecordEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val fileName: String,
    val filePath: String,
    val recordCount: Int,
    val sizeBytes: Long,
    val sha256Checksum: String,
    val encrypted: Boolean = true,
    val verified: Boolean = true,
    val formatVersion: Int = 3,
    val encryptionMode: String = "PORTABLE_AES256GCM",
    val kdfInfo: String = "PBKDF2-HMAC-SHA256 (210 000 itér.)",
    val createdAt: Long = System.currentTimeMillis()
)
