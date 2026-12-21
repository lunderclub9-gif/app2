package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.room.withTransaction
import com.example.data.local.*
import com.example.security.SecurityManager
import com.example.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class BackupIntegrityCheck(
    val fileExists: Boolean,
    val sha256Matches: Boolean,
    val expectedSha256: String,
    val actualSha256: String,
    val note: String
)

data class BackupPreview(
    val record: BackupRecordEntity,
    val fileIntegrityValid: Boolean,
    val authenticityValid: Boolean,
    val companyId: String,
    val companyName: String,
    val companyIncluded: Boolean,
    val employeesCount: Int,
    val vehiclesCount: Int,
    val equipmentCount: Int,
    val contractsCount: Int,
    val documentsCount: Int,
    val attachmentsIncludedCount: Int,
    val missingAttachmentsCount: Int,
    val tasksCount: Int,
    val appointmentsCount: Int,
    val stockCount: Int,
    val stockMovementsCount: Int,
    val invoicesCount: Int,
    val reminderStatesCount: Int,
    val outboxCount: Int,
    val conflictsCount: Int,
    val auditLogsCount: Int,
    val encryptionSummary: String
)

/**
 * Gestionnaire de sauvegardes portables chiffrées (format COMPANY_GUARD_ENC_V3).
 *
 * Distinction explicite :
 * - Intégrité fichier (SHA-256) : vérifie que le fichier .cgbak n'est pas tronqué ni corrompu.
 * - Chiffrement & Authenticité (PBKDF2-HMAC-SHA256 210 000 itér. + sel 256 bits + AES-256-GCM + AAD) :
 *   assure la confidentialité et bloque tout mot de passe erroné ou toute falsification.
 *
 * Compatible restauration après réinstallation et transfert inter-appareils (Android / Windows).
 */
class BackupManager(
    private val context: Context,
    private val db: AppDatabase
) {
    private fun JSONObject.optLongOrNull(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key)

    private fun JSONObject.putNullableLong(key: String, value: Long?): JSONObject =
        put(key, value ?: JSONObject.NULL)

    suspend fun createPortableBackup(
        companyId: String,
        actorName: String,
        password: CharArray
    ): Result<BackupRecordEntity> = withContext(Dispatchers.IO) {
        try {
            if (password.size < SecurityManager.BACKUP_MIN_PASSWORD_LEN) {
                password.fill('\u0000')
                return@withContext Result.failure(
                    IllegalArgumentException("Mot de passe trop court (minimum ${SecurityManager.BACKUP_MIN_PASSWORD_LEN} caractères).")
                )
            }

            val company = db.companyDao().getById(companyId)
                ?: return@withContext Result.failure(IllegalStateException("Espace entreprise introuvable."))
            val users = db.userAccountDao().getAllSnapshot(companyId)
            val devices = db.deviceDao().getAllSnapshot(companyId)
            val employees = db.employeeDao().getAllSnapshot(companyId)
            val vehicles = db.vehicleDao().getAllSnapshot(companyId)
            val equipment = db.equipmentDao().getAllSnapshot(companyId)
            val contracts = db.contractDao().getAllSnapshot(companyId)
            val documents = db.documentDao().getAllSnapshot(companyId)
            val tasks = db.taskDao().getAllSnapshot(companyId)
            val appointments = db.appointmentDao().getAllSnapshot(companyId)
            val stock = db.stockDao().getAllSnapshot(companyId)
            val stockMovements = db.stockDao().getAllMovementsSnapshot(companyId)
            val invoices = db.invoiceDao().getAllSnapshot(companyId)
            val reminderStates = db.reminderStateDao().getAllSnapshot(companyId)
            val outbox = db.syncDao().getAllOutboxSnapshot(companyId)
            val conflicts = db.syncDao().getAllConflictsSnapshot(companyId)
            val auditLogs = db.auditDao().getAllSnapshot(companyId)

            val createdAtMs = System.currentTimeMillis()
            val attachmentsIncluded = mutableListOf<String>()
            val missingAttachments = mutableListOf<String>()

            val docsJson = JSONArray()
            for (d in documents) {
                val file = File(d.localPath)
                var contentB64: String? = null
                if (file.exists() && file.length() <= SecurityManager.MAX_ATTACHMENT_BYTES) {
                    val fileBytes = file.readBytes()
                    val actualHash = SecurityManager.sha256Hex(fileBytes)
                    if (actualHash.equals(d.sha256Hash, ignoreCase = true) || d.sha256Hash.isBlank()) {
                        contentB64 = Base64.encodeToString(fileBytes, Base64.NO_WRAP)
                        attachmentsIncluded.add(d.id)
                    } else {
                        missingAttachments.add(d.fileName)
                    }
                } else {
                    missingAttachments.add(d.fileName)
                }
                docsJson.put(
                    JSONObject()
                        .put("id", d.id)
                        .put("companyId", d.companyId)
                        .put("title", d.title)
                        .put("fileName", d.fileName)
                        .put("fileType", d.fileType)
                        .put("category", d.category)
                        .put("linkedEntityType", d.linkedEntityType)
                        .put("linkedEntityName", d.linkedEntityName)
                        .put("sizeBytes", d.sizeBytes)
                        .put("sha256Hash", d.sha256Hash)
                        .put("version", d.version)
                        .put("syncState", d.syncState)
                        .put("isDeleted", d.isDeleted)
                        .putNullableLong("deletedAt", d.deletedAt)
                        .put("createdAt", d.createdAt)
                        .put("contentB64", contentB64 ?: JSONObject.NULL)
                )
            }

            val payload = JSONObject().apply {
                put("format", "COMPANY_GUARD_BACKUP_PAYLOAD_V3")
                put("schemaVersion", 3)
                put("createdAt", createdAtMs)
                put("companyId", companyId)
                put("companyName", company.name)
                put("company", JSONObject()
                    .put("id", company.id)
                    .put("name", company.name)
                    .put("sector", company.sector)
                    .put("taxId", company.taxId)
                    .put("address", company.address)
                    .put("phone", company.phone)
                    .put("email", company.email)
                    .put("currency", company.currency)
                    .put("defaultVatRate", company.defaultVatRate)
                    .put("workspaceMode", company.workspaceMode)
                    .put("serverUrl", company.serverUrl)
                    .put("createdAt", company.createdAt)
                    .put("updatedAt", company.updatedAt)
                )
                put("userAccounts", JSONArray(users.map { u ->
                    JSONObject()
                        .put("id", u.id).put("companyId", u.companyId)
                        .put("fullName", u.fullName).put("email", u.email)
                        .put("role", u.role).put("passwordHash", u.passwordHash)
                        .put("passwordSalt", u.passwordSalt)
                        .put("isCentralAccount", u.isCentralAccount)
                        .put("isActive", u.isActive)
                        .put("lastLoginAt", u.lastLoginAt).put("createdAt", u.createdAt)
                }))
                put("devices", JSONArray(devices.map { dv ->
                    JSONObject()
                        .put("id", dv.id).put("companyId", dv.companyId).put("userId", dv.userId)
                        .put("deviceName", dv.deviceName).put("platform", dv.platform)
                        .put("pairingCode", dv.pairingCode).put("approvalStatus", dv.approvalStatus)
                        .put("isCurrentDevice", false).put("lastSeenAt", dv.lastSeenAt)
                        .putNullableLong("lastSyncAt", dv.lastSyncAt).put("isRevoked", dv.isRevoked)
                }))
                put("employees", JSONArray(employees.map { e ->
                    JSONObject()
                        .put("id", e.id).put("fullName", e.fullName).put("jobTitle", e.jobTitle)
                        .put("department", e.department).put("phone", e.phone).put("email", e.email)
                        .put("contractType", e.contractType).put("status", e.status)
                        .putNullableLong("documentExpiryAt", e.documentExpiryAt)
                        .put("notes", e.notes).put("version", e.version).put("syncState", e.syncState)
                        .put("isDeleted", e.isDeleted).putNullableLong("deletedAt", e.deletedAt)
                        .put("createdAt", e.createdAt).put("updatedAt", e.updatedAt)
                }))
                put("vehicles", JSONArray(vehicles.map { v ->
                    JSONObject()
                        .put("id", v.id).put("registrationNumber", v.registrationNumber)
                        .put("brand", v.brand).put("model", v.model).put("year", v.year)
                        .put("mileageKm", v.mileageKm).put("assignedEmployee", v.assignedEmployee)
                        .put("status", v.status)
                        .putNullableLong("insuranceExpiryAt", v.insuranceExpiryAt)
                        .putNullableLong("inspectionExpiryAt", v.inspectionExpiryAt)
                        .putNullableLong("nextMaintenanceAt", v.nextMaintenanceAt)
                        .put("totalExpenses", v.totalExpenses).put("notes", v.notes)
                        .put("version", v.version).put("syncState", v.syncState)
                        .put("isDeleted", v.isDeleted).putNullableLong("deletedAt", v.deletedAt)
                        .put("updatedAt", v.updatedAt)
                }))
                put("equipment", JSONArray(equipment.map { q ->
                    JSONObject()
                        .put("id", q.id).put("name", q.name).put("category", q.category)
                        .put("serialNumber", q.serialNumber).put("location", q.location)
                        .put("assignedEmployee", q.assignedEmployee).put("conditionStatus", q.conditionStatus)
                        .putNullableLong("nextMaintenanceAt", q.nextMaintenanceAt)
                        .put("notes", q.notes).put("version", q.version).put("syncState", q.syncState)
                        .put("isDeleted", q.isDeleted).putNullableLong("deletedAt", q.deletedAt)
                        .put("updatedAt", q.updatedAt)
                }))
                put("contracts", JSONArray(contracts.map { c ->
                    JSONObject()
                        .put("id", c.id).put("title", c.title).put("partyName", c.partyName)
                        .put("contractType", c.contractType).put("startDateAt", c.startDateAt)
                        .putNullableLong("endDateAt", c.endDateAt).put("autoRenew", c.autoRenew)
                        .put("status", c.status).put("valueAmount", c.valueAmount).put("notes", c.notes)
                        .put("version", c.version).put("syncState", c.syncState)
                        .put("isDeleted", c.isDeleted).putNullableLong("deletedAt", c.deletedAt)
                        .put("updatedAt", c.updatedAt)
                }))
                put("documents", docsJson)
                put("missingAttachmentsCount", missingAttachments.size)
                put("tasks", JSONArray(tasks.map { t ->
                    JSONObject()
                        .put("id", t.id).put("title", t.title).put("description", t.description)
                        .put("assigneeName", t.assigneeName).put("priority", t.priority)
                        .put("status", t.status).putNullableLong("dueDateAt", t.dueDateAt)
                        .put("version", t.version).put("syncState", t.syncState)
                        .put("isDeleted", t.isDeleted).putNullableLong("deletedAt", t.deletedAt)
                        .put("updatedAt", t.updatedAt)
                }))
                put("appointments", JSONArray(appointments.map { a ->
                    JSONObject()
                        .put("id", a.id).put("title", a.title).put("location", a.location)
                        .put("assignedEmployee", a.assignedEmployee).put("startsAt", a.startsAt)
                        .put("durationMinutes", a.durationMinutes).put("recurrence", a.recurrence)
                        .put("notes", a.notes).put("version", a.version).put("syncState", a.syncState)
                        .put("isDeleted", a.isDeleted).putNullableLong("deletedAt", a.deletedAt)
                        .put("updatedAt", a.updatedAt)
                }))
                put("stock", JSONArray(stock.map { s ->
                    JSONObject()
                        .put("id", s.id).put("name", s.name).put("sku", s.sku)
                        .put("category", s.category).put("unit", s.unit).put("quantity", s.quantity)
                        .put("minThreshold", s.minThreshold).put("location", s.location)
                        .put("supplierName", s.supplierName).put("unitPrice", s.unitPrice)
                        .put("version", s.version).put("syncState", s.syncState)
                        .put("isDeleted", s.isDeleted).putNullableLong("deletedAt", s.deletedAt)
                        .put("updatedAt", s.updatedAt)
                }))
                put("stockMovements", JSONArray(stockMovements.map { m ->
                    JSONObject()
                        .put("id", m.id).put("stockItemId", m.stockItemId).put("itemName", m.itemName)
                        .put("movementType", m.movementType).put("quantityDelta", m.quantityDelta)
                        .put("resultingQuantity", m.resultingQuantity).put("reason", m.reason)
                        .put("createdAt", m.createdAt)
                }))
                put("invoices", JSONArray(invoices.map { i ->
                    JSONObject()
                        .put("id", i.id).put("invoiceNumber", i.invoiceNumber).put("customerName", i.customerName)
                        .put("itemsSummary", i.itemsSummary).put("subtotalHt", i.subtotalHt)
                        .put("discountPercent", i.discountPercent).put("vatRatePercent", i.vatRatePercent)
                        .put("vatAmount", i.vatAmount).put("totalTtc", i.totalTtc).put("currency", i.currency)
                        .put("status", i.status).put("issueDateAt", i.issueDateAt)
                        .putNullableLong("dueDateAt", i.dueDateAt)
                        .putNullableLong("paidAt", i.paidAt).put("version", i.version)
                        .put("syncState", i.syncState).put("isDeleted", i.isDeleted)
                        .putNullableLong("deletedAt", i.deletedAt).put("updatedAt", i.updatedAt)
                }))
                put("reminderStates", JSONArray(reminderStates.map { r ->
                    JSONObject()
                        .put("id", r.id).put("isRead", r.isRead)
                        .putNullableLong("snoozedUntilAt", r.snoozedUntilAt).put("updatedAt", r.updatedAt)
                }))
                put("syncOutbox", JSONArray(outbox.map { o ->
                    JSONObject()
                        .put("id", o.id).put("entityType", o.entityType).put("entityId", o.entityId)
                        .put("operation", o.operation).put("payloadJson", o.payloadJson)
                        .put("idempotencyKey", o.idempotencyKey).put("status", o.status)
                        .put("attempts", o.attempts).put("lastError", o.lastError).put("createdAt", o.createdAt)
                }))
                put("syncConflicts", JSONArray(conflicts.map { cf ->
                    JSONObject()
                        .put("id", cf.id).put("entityType", cf.entityType).put("entityId", cf.entityId)
                        .put("recordTitle", cf.recordTitle).put("localSummary", cf.localSummary)
                        .put("serverSummary", cf.serverSummary).put("resolved", cf.resolved)
                        .put("resolution", cf.resolution).put("detectedAt", cf.detectedAt)
                }))
                put("auditLogs", JSONArray(auditLogs.map { l ->
                    JSONObject()
                        .put("id", l.id).put("actorName", l.actorName).put("module", l.module)
                        .put("action", l.action).put("targetLabel", l.targetLabel).put("createdAt", l.createdAt)
                }))
            }

            val encryptedBytes = SecurityManager.encryptPortableBackup(
                plainJson = payload.toString(),
                password = password,
                companyId = companyId,
                createdAtMs = createdAtMs
            ).getOrThrow()

            val fileSha256 = SecurityManager.sha256Hex(encryptedBytes)
            val dir = File(context.filesDir, "backups/$companyId").apply { mkdirs() }
            val fileName = "cg_portable_v3_$createdAtMs.cgbak"
            val file = File(dir, fileName)
            file.writeBytes(encryptedBytes)

            val totalRecords = employees.size + vehicles.size + equipment.size + contracts.size +
                documents.size + tasks.size + appointments.size + stock.size + invoices.size

            val record = BackupRecordEntity(
                id = Formatters.newUuid(),
                companyId = companyId,
                fileName = fileName,
                filePath = file.absolutePath,
                recordCount = totalRecords,
                sizeBytes = encryptedBytes.size.toLong(),
                sha256Checksum = fileSha256,
                encrypted = true,
                verified = true,
                formatVersion = SecurityManager.BACKUP_SCHEMA_VERSION,
                encryptionMode = "PORTABLE_AES256GCM",
                kdfInfo = "PBKDF2-HMAC-SHA256 (${SecurityManager.BACKUP_KDF_ITERATIONS} itér.)",
                createdAt = createdAtMs
            )
            db.backupDao().insert(record)
            db.auditDao().insert(
                AuditLogEntity(
                    id = Formatters.newUuid(),
                    companyId = companyId,
                    actorName = actorName,
                    module = "SAUVEGARDE",
                    action = "Sauvegarde portable chiffrée (AES-256-GCM)",
                    targetLabel = "$totalRecords élém., ${attachmentsIncluded.size}/${documents.size} pièce(s), ${outbox.size} op. outbox"
                )
            )
            Result.success(record)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkBackupFileIntegrity(record: BackupRecordEntity): BackupIntegrityCheck =
        withContext(Dispatchers.IO) {
            val file = File(record.filePath)
            if (!file.exists()) {
                return@withContext BackupIntegrityCheck(
                    fileExists = false,
                    sha256Matches = false,
                    expectedSha256 = record.sha256Checksum,
                    actualSha256 = "",
                    note = "Fichier introuvable sur le stockage local."
                )
            }
            val actualHash = SecurityManager.sha256Hex(file.readBytes())
            val matches = record.sha256Checksum.isNotBlank() &&
                actualHash.equals(record.sha256Checksum, ignoreCase = true)
            val note = if (matches) {
                "Empreinte SHA-256 intacte (aucune troncature ni altération détectée). Note : la confidentialité et l'authenticité reposent sur AES-256-GCM + mot de passe."
            } else {
                "ALERTE : l'empreinte SHA-256 ne correspond plus. Le fichier a été modifié ou tronqué."
            }
            BackupIntegrityCheck(true, matches, record.sha256Checksum, actualHash, note)
        }

    suspend fun exportBackupToUri(record: BackupRecordEntity, destUri: Uri): Result<Long> =
        withContext(Dispatchers.IO) {
            try {
                val src = File(record.filePath)
                if (!src.exists()) {
                    return@withContext Result.failure(IllegalStateException("Fichier de sauvegarde introuvable."))
                }
                val bytes = src.readBytes()
                val out = context.contentResolver.openOutputStream(destUri)
                    ?: return@withContext Result.failure(IllegalStateException("Destination inaccessible."))
                out.use { it.write(bytes) }
                Result.success(bytes.size.toLong())
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun importBackupFileFromUri(
        companyId: String,
        actorName: String,
        srcUri: Uri
    ): Result<BackupRecordEntity> = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            var displayName = "import_${System.currentTimeMillis()}.cgbak"
            resolver.query(srcUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) displayName = c.getString(idx) ?: displayName
                }
            }
            val bytes = resolver.openInputStream(srcUri)?.use { it.readBytes() }
                ?: return@withContext Result.failure(IllegalStateException("Lecture du fichier impossible."))
            if (bytes.isEmpty() || bytes.size.toLong() > SecurityManager.MAX_BACKUP_ENVELOPE_BYTES) {
                return@withContext Result.failure(IllegalArgumentException("Taille de sauvegarde invalide."))
            }
            val dir = File(context.filesDir, "backups/$companyId").apply { mkdirs() }
            val cleanName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val dest = File(dir, "imp_${System.currentTimeMillis()}_$cleanName")
            dest.writeBytes(bytes)
            val hash = SecurityManager.sha256Hex(bytes)

            val record = BackupRecordEntity(
                id = Formatters.newUuid(),
                companyId = companyId,
                fileName = cleanName,
                filePath = dest.absolutePath,
                recordCount = 0,
                sizeBytes = bytes.size.toLong(),
                sha256Checksum = hash,
                encrypted = true,
                verified = false,
                formatVersion = SecurityManager.BACKUP_SCHEMA_VERSION,
                encryptionMode = "PORTABLE_AES256GCM",
                kdfInfo = "En attente de vérification mot de passe"
            )
            db.backupDao().insert(record)
            db.auditDao().insert(
                AuditLogEntity(
                    id = Formatters.newUuid(),
                    companyId = companyId,
                    actorName = actorName,
                    module = "SAUVEGARDE",
                    action = "Import fichier externe (.cgbak)",
                    targetLabel = "$cleanName (${Formatters.formatFileSize(bytes.size.toLong())})"
                )
            )
            Result.success(record)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun readAndDecryptPortable(
        record: BackupRecordEntity,
        password: CharArray
    ): Result<Pair<JSONObject, SecurityManager.DecryptedBackupEnvelope>> {
        val file = File(record.filePath)
        if (!file.exists()) {
            password.fill('\u0000')
            return Result.failure(IllegalStateException("Fichier de sauvegarde introuvable."))
        }
        val bytes = file.readBytes()
        if (record.sha256Checksum.isNotBlank()) {
            val actualHash = SecurityManager.sha256Hex(bytes)
            if (!actualHash.equals(record.sha256Checksum, ignoreCase = true)) {
                password.fill('\u0000')
                return Result.failure(
                    SecurityException("Intégrité fichier SHA-256 invalide : sauvegarde tronquée ou altérée.")
                )
            }
        }
        val envelope = SecurityManager.decryptPortableBackup(bytes, password).getOrElse {
            return Result.failure(it)
        }
        val json = try {
            JSONObject(envelope.plainJson)
        } catch (_: Exception) {
            return Result.failure(IllegalArgumentException("Contenu interne JSON corrompu."))
        }
        val fmt = json.optString("format")
        if (fmt != "COMPANY_GUARD_BACKUP_PAYLOAD_V3") {
            return Result.failure(IllegalArgumentException("Format interne de sauvegarde incompatible ($fmt)."))
        }
        return Result.success(json to envelope)
    }

    suspend fun previewPortableBackup(
        record: BackupRecordEntity,
        password: CharArray
    ): Result<BackupPreview> = withContext(Dispatchers.IO) {
        try {
            val (json, env) = readAndDecryptPortable(record, password).getOrThrow()
            val docs = json.optJSONArray("documents")
            var includedAttachments = 0
            if (docs != null) {
                for (i in 0 until docs.length()) {
                    val d = docs.getJSONObject(i)
                    if (!d.isNull("contentB64") && d.optString("contentB64").isNotBlank()) {
                        includedAttachments++
                    }
                }
            }
            Result.success(
                BackupPreview(
                    record = record,
                    fileIntegrityValid = true,
                    authenticityValid = true,
                    companyId = env.companyId,
                    companyName = json.optString("companyName"),
                    companyIncluded = json.has("company") && !json.isNull("company"),
                    employeesCount = json.optJSONArray("employees")?.length() ?: 0,
                    vehiclesCount = json.optJSONArray("vehicles")?.length() ?: 0,
                    equipmentCount = json.optJSONArray("equipment")?.length() ?: 0,
                    contractsCount = json.optJSONArray("contracts")?.length() ?: 0,
                    documentsCount = docs?.length() ?: 0,
                    attachmentsIncludedCount = includedAttachments,
                    missingAttachmentsCount = json.optInt("missingAttachmentsCount", 0),
                    tasksCount = json.optJSONArray("tasks")?.length() ?: 0,
                    appointmentsCount = json.optJSONArray("appointments")?.length() ?: 0,
                    stockCount = json.optJSONArray("stock")?.length() ?: 0,
                    stockMovementsCount = json.optJSONArray("stockMovements")?.length() ?: 0,
                    invoicesCount = json.optJSONArray("invoices")?.length() ?: 0,
                    reminderStatesCount = json.optJSONArray("reminderStates")?.length() ?: 0,
                    outboxCount = json.optJSONArray("syncOutbox")?.length() ?: 0,
                    conflictsCount = json.optJSONArray("syncConflicts")?.length() ?: 0,
                    auditLogsCount = json.optJSONArray("auditLogs")?.length() ?: 0,
                    encryptionSummary = "${env.cipher} • ${env.kdf} (${env.iterations} itér.) • AAD vérifié"
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Restauration atomique complète :
     * 1. Vérifie SHA-256 + déchiffre & authentifie AES-256-GCM.
     * 2. Prépare et contrôle tous les fichiers joints dans un répertoire temporaire.
     * 3. Applique tous les enregistrements dans une seule transaction SQLite atomique.
     * 4. Déplace les fichiers joints validés uniquement après succès de la transaction.
     */
    suspend fun restorePortableBackup(
        record: BackupRecordEntity,
        password: CharArray,
        actorName: String,
        targetCompanyId: String? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        val stagingDir = File(context.cacheDir, "cg_restore_staging_${Formatters.newUuid()}")
        try {
            val (json, env) = readAndDecryptPortable(record, password).getOrThrow()
            val cid = targetCompanyId ?: env.companyId

            // Étape 1 : staging & validation SHA-256 des pièces jointes avant toute écriture en base
            val stagedFiles = mutableListOf<Triple<String, File, File>>() // (docId, staged, final)
            val docsDir = File(context.filesDir, "documents/$cid").apply { mkdirs() }
            val docsArr = json.optJSONArray("documents")
            if (docsArr != null) {
                stagingDir.mkdirs()
                for (i in 0 until docsArr.length()) {
                    val o = docsArr.getJSONObject(i)
                    val b64 = if (o.isNull("contentB64")) "" else o.optString("contentB64")
                    if (b64.isNotBlank()) {
                        val docId = o.getString("id")
                        val safeDocId = docId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                        val fileName = o.getString("fileName").replace(Regex("[^a-zA-Z0-9._-]"), "_")
                        val expectedHash = o.optString("sha256Hash")
                        val rawBytes = Base64.decode(b64, Base64.NO_WRAP)
                        if (expectedHash.isNotBlank()) {
                            val actualHash = SecurityManager.sha256Hex(rawBytes)
                            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                                throw SecurityException("Pièce jointe corrompue dans la sauvegarde : ${o.optString("fileName")}")
                            }
                        }
                        val tempFile = File(stagingDir, "${safeDocId}_$fileName")
                        if (!tempFile.canonicalPath.startsWith(stagingDir.canonicalPath + File.separator)) {
                            throw SecurityException("Chemin de pièce jointe invalide dans la sauvegarde.")
                        }
                        tempFile.writeBytes(rawBytes)
                        val finalFile = File(docsDir, "${safeDocId}_$fileName")
                        if (!finalFile.canonicalPath.startsWith(docsDir.canonicalPath + File.separator)) {
                            throw SecurityException("Chemin de destination invalide dans la sauvegarde.")
                        }
                        stagedFiles.add(Triple(docId, tempFile, finalFile))
                    }
                }
            }
            val finalPathByDocId = stagedFiles.associate { (docId, _, finalFile) -> docId to finalFile.absolutePath }

            // Étape 2 : transaction SQLite atomique (tout ou rien)
            var restored = 0
            db.withTransaction {
                json.optJSONObject("company")?.let { co ->
                    db.companyDao().upsert(
                        CompanyEntity(
                            id = cid,
                            name = co.getString("name"),
                            sector = co.optString("sector", "Services"),
                            taxId = co.optString("taxId"),
                            address = co.optString("address"),
                            phone = co.optString("phone"),
                            email = co.optString("email"),
                            currency = co.optString("currency", "DZD"),
                            defaultVatRate = co.optDouble("defaultVatRate", 19.0),
                            workspaceMode = co.optString("workspaceMode", SyncStates.LOCAL_ONLY),
                            serverUrl = co.optString("serverUrl"),
                            createdAt = co.optLong("createdAt", System.currentTimeMillis()),
                            updatedAt = co.optLong("updatedAt", System.currentTimeMillis())
                        )
                    )
                }
                json.optJSONArray("userAccounts")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.userAccountDao().upsert(
                            UserAccountEntity(
                                id = o.getString("id"),
                                companyId = cid,
                                fullName = o.getString("fullName"),
                                email = o.getString("email"),
                                role = o.optString("role", "PROPRIÉTAIRE"),
                                passwordHash = o.getString("passwordHash"),
                                passwordSalt = o.getString("passwordSalt"),
                                isCentralAccount = o.optBoolean("isCentralAccount", false),
                                isActive = o.optBoolean("isActive", true),
                                lastLoginAt = o.optLong("lastLoginAt", System.currentTimeMillis()),
                                createdAt = o.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                json.optJSONArray("devices")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.deviceDao().upsert(
                            ConnectedDeviceEntity(
                                id = o.getString("id"), companyId = cid,
                                userId = o.getString("userId"),
                                deviceName = o.getString("deviceName"),
                                platform = o.getString("platform"),
                                pairingCode = o.optString("pairingCode"),
                                approvalStatus = o.optString("approvalStatus", "EN_ATTENTE"),
                                isCurrentDevice = false,
                                lastSeenAt = o.optLong("lastSeenAt", System.currentTimeMillis()),
                                lastSyncAt = o.optLongOrNull("lastSyncAt"),
                                isRevoked = o.optBoolean("isRevoked", false)
                            )
                        )
                    }
                }
                json.optJSONArray("employees")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.employeeDao().upsert(
                            EmployeeEntity(
                                id = o.getString("id"), companyId = cid,
                                fullName = o.getString("fullName"), jobTitle = o.getString("jobTitle"),
                                department = o.optString("department", "Opérations"),
                                phone = o.optString("phone"), email = o.optString("email"),
                                contractType = o.optString("contractType", "CDI"),
                                status = o.optString("status", "ACTIF"),
                                documentExpiryAt = o.optLongOrNull("documentExpiryAt"),
                                notes = o.optString("notes"), version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                json.optJSONArray("vehicles")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.vehicleDao().upsert(
                            VehicleEntity(
                                id = o.getString("id"), companyId = cid,
                                registrationNumber = o.getString("registrationNumber"),
                                brand = o.getString("brand"), model = o.getString("model"),
                                year = o.optInt("year", 2024), mileageKm = o.optInt("mileageKm", 0),
                                assignedEmployee = o.optString("assignedEmployee"),
                                status = o.optString("status", "OPÉRATIONNEL"),
                                insuranceExpiryAt = o.optLongOrNull("insuranceExpiryAt"),
                                inspectionExpiryAt = o.optLongOrNull("inspectionExpiryAt"),
                                nextMaintenanceAt = o.optLongOrNull("nextMaintenanceAt"),
                                totalExpenses = o.optDouble("totalExpenses", 0.0),
                                notes = o.optString("notes"), version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                json.optJSONArray("equipment")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.equipmentDao().upsert(
                            EquipmentEntity(
                                id = o.getString("id"), companyId = cid,
                                name = o.getString("name"), category = o.optString("category", "Général"),
                                serialNumber = o.optString("serialNumber"), location = o.optString("location"),
                                assignedEmployee = o.optString("assignedEmployee"),
                                conditionStatus = o.optString("conditionStatus", "BON ÉTAT"),
                                nextMaintenanceAt = o.optLongOrNull("nextMaintenanceAt"),
                                notes = o.optString("notes"), version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                json.optJSONArray("contracts")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.contractDao().upsert(
                            ContractEntity(
                                id = o.getString("id"), companyId = cid,
                                title = o.getString("title"), partyName = o.getString("partyName"),
                                contractType = o.optString("contractType", "CLIENT"),
                                startDateAt = o.optLong("startDateAt", System.currentTimeMillis()),
                                endDateAt = o.optLongOrNull("endDateAt"),
                                autoRenew = o.optBoolean("autoRenew", false),
                                status = o.optString("status", "ACTIF"),
                                valueAmount = o.optDouble("valueAmount", 0.0),
                                notes = o.optString("notes"), version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                docsArr?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val docId = o.getString("id")
                        db.documentDao().upsert(
                            DocAttachmentEntity(
                                id = docId, companyId = cid,
                                title = o.getString("title"), fileName = o.getString("fileName"),
                                fileType = o.getString("fileType"),
                                category = o.optString("category", "Administratif"),
                                linkedEntityType = o.optString("linkedEntityType", "GÉNÉRAL"),
                                linkedEntityName = o.optString("linkedEntityName"),
                                sizeBytes = o.optLong("sizeBytes", 0L),
                                localPath = finalPathByDocId[docId] ?: "",
                                sha256Hash = o.optString("sha256Hash"),
                                version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                createdAt = o.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                json.optJSONArray("tasks")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.taskDao().upsert(
                            TaskEntity(
                                id = o.getString("id"), companyId = cid,
                                title = o.getString("title"), description = o.optString("description"),
                                assigneeName = o.optString("assigneeName"),
                                priority = o.optString("priority", "NORMALE"),
                                status = o.optString("status", "À FAIRE"),
                                dueDateAt = o.optLongOrNull("dueDateAt"),
                                version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                json.optJSONArray("appointments")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.appointmentDao().upsert(
                            AppointmentEntity(
                                id = o.getString("id"), companyId = cid,
                                title = o.getString("title"), location = o.optString("location"),
                                assignedEmployee = o.optString("assignedEmployee"),
                                startsAt = o.getLong("startsAt"),
                                durationMinutes = o.optInt("durationMinutes", 60),
                                recurrence = o.optString("recurrence", "AUCUNE"),
                                notes = o.optString("notes"), version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                json.optJSONArray("stock")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.stockDao().upsertItem(
                            StockItemEntity(
                                id = o.getString("id"), companyId = cid,
                                name = o.getString("name"), sku = o.optString("sku"),
                                category = o.optString("category", "Général"),
                                unit = o.optString("unit", "unité"),
                                quantity = o.optDouble("quantity", 0.0),
                                minThreshold = o.optDouble("minThreshold", 5.0),
                                location = o.optString("location"),
                                supplierName = o.optString("supplierName"),
                                unitPrice = o.optDouble("unitPrice", 0.0),
                                version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                json.optJSONArray("stockMovements")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.stockDao().insertMovement(
                            StockMovementEntity(
                                id = o.getString("id"), companyId = cid,
                                stockItemId = o.getString("stockItemId"),
                                itemName = o.getString("itemName"),
                                movementType = o.getString("movementType"),
                                quantityDelta = o.getDouble("quantityDelta"),
                                resultingQuantity = o.getDouble("resultingQuantity"),
                                reason = o.optString("reason"),
                                createdAt = o.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                json.optJSONArray("invoices")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.invoiceDao().upsert(
                            InvoiceEntity(
                                id = o.getString("id"), companyId = cid,
                                invoiceNumber = o.getString("invoiceNumber"),
                                customerName = o.getString("customerName"),
                                itemsSummary = o.optString("itemsSummary"),
                                subtotalHt = o.optDouble("subtotalHt", 0.0),
                                discountPercent = o.optDouble("discountPercent", 0.0),
                                vatRatePercent = o.optDouble("vatRatePercent", 19.0),
                                vatAmount = o.optDouble("vatAmount", 0.0),
                                totalTtc = o.optDouble("totalTtc", 0.0),
                                currency = o.optString("currency", "DZD"),
                                status = o.optString("status", "EN ATTENTE"),
                                issueDateAt = o.optLong("issueDateAt", System.currentTimeMillis()),
                                dueDateAt = o.optLongOrNull("dueDateAt"),
                                paidAt = o.optLongOrNull("paidAt"),
                                version = o.optInt("version", 1),
                                syncState = o.optString("syncState", SyncStates.LOCAL_ONLY),
                                isDeleted = o.optBoolean("isDeleted", false),
                                deletedAt = o.optLongOrNull("deletedAt"),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                        restored++
                    }
                }
                json.optJSONArray("reminderStates")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.reminderStateDao().upsert(
                            ReminderStateEntity(
                                id = o.getString("id"), companyId = cid,
                                isRead = o.optBoolean("isRead", false),
                                snoozedUntilAt = o.optLongOrNull("snoozedUntilAt"),
                                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                json.optJSONArray("syncOutbox")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.syncDao().insertOutbox(
                            SyncOutboxEntity(
                                id = o.getString("id"), companyId = cid,
                                entityType = o.getString("entityType"),
                                entityId = o.getString("entityId"),
                                operation = o.getString("operation"),
                                payloadJson = o.optString("payloadJson"),
                                idempotencyKey = o.getString("idempotencyKey"),
                                status = o.optString("status", "EN_ATTENTE"),
                                attempts = o.optInt("attempts", 0),
                                lastError = o.optString("lastError"),
                                createdAt = o.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                json.optJSONArray("syncConflicts")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.syncDao().upsertConflict(
                            SyncConflictEntity(
                                id = o.getString("id"), companyId = cid,
                                entityType = o.getString("entityType"),
                                entityId = o.getString("entityId"),
                                recordTitle = o.getString("recordTitle"),
                                localSummary = o.optString("localSummary"),
                                serverSummary = o.optString("serverSummary"),
                                resolved = o.optBoolean("resolved", false),
                                resolution = o.optString("resolution"),
                                detectedAt = o.optLong("detectedAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                json.optJSONArray("auditLogs")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        db.auditDao().insert(
                            AuditLogEntity(
                                id = o.getString("id"), companyId = cid,
                                actorName = o.getString("actorName"),
                                module = o.getString("module"),
                                action = o.getString("action"),
                                targetLabel = o.optString("targetLabel"),
                                createdAt = o.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                db.auditDao().insert(
                    AuditLogEntity(
                        id = Formatters.newUuid(),
                        companyId = cid,
                        actorName = actorName,
                        module = "SAUVEGARDE",
                        action = "Restauration portable vérifiée (AES-256-GCM)",
                        targetLabel = "$restored élém., ${stagedFiles.size} pièce(s) restaurée(s)"
                    )
                )
            }

            // Étape 3 : commit des fichiers joints seulement après succès SQLite
            for ((_, tempFile, finalFile) in stagedFiles) {
                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                }
            }
            Result.success(restored)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (stagingDir.exists()) stagingDir.deleteRecursively()
        }
    }
}
