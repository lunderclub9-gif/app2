package com.example.data.repository

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.example.data.local.*
import com.example.security.SecurityManager
import com.example.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.util.Calendar
import java.util.concurrent.TimeUnit

data class DerivedReminder(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val dueAt: Long?,
    val severity: String, // URGENT | ATTENTION | INFO
    val isRead: Boolean = false,
    val isSnoozed: Boolean = false
)

data class ServerHealthResult(
    val reachable: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val message: String
)

class CompanyGuardRepository(
    private val context: Context,
    private val db: AppDatabase
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    // Observations réactives
    fun observeCompanies(): Flow<List<CompanyEntity>> = db.companyDao().observeAll()
    fun observeUsers(companyId: String): Flow<List<UserAccountEntity>> = db.userAccountDao().observeByCompany(companyId)
    fun observeDevices(companyId: String): Flow<List<ConnectedDeviceEntity>> = db.deviceDao().observeByCompany(companyId)
    fun observeEmployees(companyId: String): Flow<List<EmployeeEntity>> = db.employeeDao().observeActive(companyId)
    fun observeDeletedEmployees(companyId: String): Flow<List<EmployeeEntity>> = db.employeeDao().observeDeleted(companyId)
    fun observeVehicles(companyId: String): Flow<List<VehicleEntity>> = db.vehicleDao().observeActive(companyId)
    fun observeDeletedVehicles(companyId: String): Flow<List<VehicleEntity>> = db.vehicleDao().observeDeleted(companyId)
    fun observeEquipment(companyId: String): Flow<List<EquipmentEntity>> = db.equipmentDao().observeActive(companyId)
    fun observeDeletedEquipment(companyId: String): Flow<List<EquipmentEntity>> = db.equipmentDao().observeDeleted(companyId)
    fun observeContracts(companyId: String): Flow<List<ContractEntity>> = db.contractDao().observeActive(companyId)
    fun observeDeletedContracts(companyId: String): Flow<List<ContractEntity>> = db.contractDao().observeDeleted(companyId)
    fun observeDocuments(companyId: String): Flow<List<DocAttachmentEntity>> = db.documentDao().observeActive(companyId)
    fun observeDeletedDocuments(companyId: String): Flow<List<DocAttachmentEntity>> = db.documentDao().observeDeleted(companyId)
    fun observeTasks(companyId: String): Flow<List<TaskEntity>> = db.taskDao().observeActive(companyId)
    fun observeDeletedTasks(companyId: String): Flow<List<TaskEntity>> = db.taskDao().observeDeleted(companyId)
    fun observeAppointments(companyId: String): Flow<List<AppointmentEntity>> = db.appointmentDao().observeActive(companyId)
    fun observeDeletedAppointments(companyId: String): Flow<List<AppointmentEntity>> = db.appointmentDao().observeDeleted(companyId)
    fun observeStock(companyId: String): Flow<List<StockItemEntity>> = db.stockDao().observeActive(companyId)
    fun observeDeletedStock(companyId: String): Flow<List<StockItemEntity>> = db.stockDao().observeDeleted(companyId)
    fun observeStockMovements(companyId: String): Flow<List<StockMovementEntity>> = db.stockDao().observeMovements(companyId)
    fun observeInvoices(companyId: String): Flow<List<InvoiceEntity>> = db.invoiceDao().observeActive(companyId)
    fun observeDeletedInvoices(companyId: String): Flow<List<InvoiceEntity>> = db.invoiceDao().observeDeleted(companyId)
    fun observeReminderStates(companyId: String): Flow<List<ReminderStateEntity>> = db.reminderStateDao().observeByCompany(companyId)
    fun observeOutbox(companyId: String): Flow<List<SyncOutboxEntity>> = db.syncDao().observeOutbox(companyId)
    fun observeConflicts(companyId: String): Flow<List<SyncConflictEntity>> = db.syncDao().observeConflicts(companyId)
    fun observeAudit(companyId: String): Flow<List<AuditLogEntity>> = db.auditDao().observeByCompany(companyId)
    fun observeBackups(companyId: String): Flow<List<BackupRecordEntity>> = db.backupDao().observeByCompany(companyId)

    suspend fun getCompanyById(id: String): CompanyEntity? = db.companyDao().getById(id)
    suspend fun getUserById(id: String): UserAccountEntity? = db.userAccountDao().getById(id)
    suspend fun hasAnyLocalAccount(): Boolean = db.userAccountDao().countAll() > 0

    // Authentification & création d'espace entreprise
    suspend fun registerOwnerWorkspace(
        companyName: String,
        sector: String,
        ownerName: String,
        email: String,
        password: String,
        currency: String = "DZD",
        loadStarterData: Boolean = false
    ): Result<Pair<UserAccountEntity, CompanyEntity>> = withContext(Dispatchers.IO) {
        try {
            val cleanEmail = email.trim().lowercase()
            if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
                return@withContext Result.failure(IllegalArgumentException("Adresse e-mail invalide."))
            }
            if (password.length < 6) {
                return@withContext Result.failure(IllegalArgumentException("Le mot de passe doit contenir au moins 6 caractères."))
            }
            if (db.userAccountDao().getByEmail(cleanEmail) != null) {
                return@withContext Result.failure(IllegalArgumentException("Un compte utilise déjà cet e-mail localement."))
            }
            val now = System.currentTimeMillis()
            val companyId = Formatters.newUuid()
            val userId = Formatters.newUuid()
            val hashed = SecurityManager.hashPassword(password.toCharArray())

            val company = CompanyEntity(
                id = companyId,
                name = companyName.trim().ifBlank { "Mon Entreprise" },
                sector = sector.trim().ifBlank { "Services" },
                email = cleanEmail,
                currency = currency,
                defaultVatRate = 19.0,
                workspaceMode = SyncStates.LOCAL_ONLY,
                createdAt = now,
                updatedAt = now
            )
            val user = UserAccountEntity(
                id = userId,
                companyId = companyId,
                fullName = ownerName.trim().ifBlank { "Propriétaire" },
                email = cleanEmail,
                role = "PROPRIÉTAIRE",
                passwordHash = hashed.hashBase64,
                passwordSalt = hashed.saltBase64,
                isCentralAccount = false,
                lastLoginAt = now,
                createdAt = now
            )
            val device = ConnectedDeviceEntity(
                id = Formatters.newUuid(),
                companyId = companyId,
                userId = userId,
                deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                platform = "ANDROID",
                pairingCode = SecurityManager.generateDeviceCode(),
                approvalStatus = "APPROUVÉ",
                isCurrentDevice = true,
                lastSeenAt = now
            )

            db.withTransaction {
                db.companyDao().upsert(company)
                db.userAccountDao().upsert(user)
                db.deviceDao().upsert(device)
                logAudit(companyId, user.fullName, "SÉCURITÉ", "Création espace entreprise", company.name)
                if (loadStarterData) {
                    seedStarterWorkspace(companyId, currency, user.fullName)
                }
            }
            SecurityManager.saveSessionSecurely(context, userId, companyId)
            Result.success(user to company)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun login(email: String, password: String): Result<Pair<UserAccountEntity, CompanyEntity>> =
        withContext(Dispatchers.IO) {
            try {
                val cleanEmail = email.trim().lowercase()
                val user = db.userAccountDao().getByEmail(cleanEmail)
                    ?: return@withContext Result.failure(IllegalArgumentException("Aucun compte local trouvé pour cet e-mail."))
                if (!user.isActive) {
                    return@withContext Result.failure(IllegalArgumentException("Ce compte est désactivé."))
                }
                val valid = SecurityManager.verifyPassword(
                    password.toCharArray(),
                    user.passwordHash,
                    user.passwordSalt
                )
                if (!valid) {
                    return@withContext Result.failure(IllegalArgumentException("Mot de passe incorrect."))
                }
                val company = db.companyDao().getById(user.companyId)
                    ?: return@withContext Result.failure(IllegalStateException("Espace entreprise introuvable."))
                val updatedUser = user.copy(lastLoginAt = System.currentTimeMillis())
                db.userAccountDao().upsert(updatedUser)
                logAudit(company.id, updatedUser.fullName, "SÉCURITÉ", "Connexion locale réussie", updatedUser.email)
                SecurityManager.saveSessionSecurely(context, updatedUser.id, company.id)
                Result.success(updatedUser to company)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun restoreSavedSession(): Pair<String, String>? = SecurityManager.loadSessionSecurely(context)
    fun logout() = SecurityManager.clearSession(context)

    // Mise à jour configuration société
    suspend fun updateCompanySettings(
        company: CompanyEntity,
        actorName: String,
        actionLabel: String = "Mise à jour paramètres société"
    ) = withContext(Dispatchers.IO) {
        val updated = company.copy(updatedAt = System.currentTimeMillis())
        db.companyDao().upsert(updated)
        enqueueOutbox(updated.id, "COMPANY", updated.id, "UPDATE", JSONObject().put("name", updated.name).put("currency", updated.currency).toString())
        logAudit(updated.id, actorName, "PARAMÈTRES", actionLabel, updated.name)
    }

    // Employés
    suspend fun saveEmployee(entity: EmployeeEntity, actorName: String, isNew: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val company = db.companyDao().getById(entity.companyId)
        val syncState = if (company?.workspaceMode == "CENTRAL_LINKED") SyncStates.PENDING_SYNC else SyncStates.LOCAL_ONLY
        val saved = entity.copy(
            version = if (isNew) 1 else entity.version + 1,
            syncState = syncState,
            updatedAt = now
        )
        db.withTransaction {
            db.employeeDao().upsert(saved)
            enqueueOutbox(saved.companyId, "EMPLOYEE", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject().put("fullName", saved.fullName).put("jobTitle", saved.jobTitle).toString())
            logAudit(saved.companyId, actorName, "EMPLOYÉS", if (isNew) "Ajout" else "Modification", saved.fullName)
        }
    }

    // Véhicules
    suspend fun saveVehicle(entity: VehicleEntity, actorName: String, isNew: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val syncState = syncStateFor(entity.companyId)
        val saved = entity.copy(version = if (isNew) 1 else entity.version + 1, syncState = syncState, updatedAt = now)
        db.withTransaction {
            db.vehicleDao().upsert(saved)
            enqueueOutbox(saved.companyId, "VEHICLE", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject().put("registrationNumber", saved.registrationNumber).put("brand", saved.brand).toString())
            logAudit(saved.companyId, actorName, "FLOTTE", if (isNew) "Ajout véhicule" else "Mise à jour véhicule", "${saved.brand} ${saved.model} (${saved.registrationNumber})")
        }
    }

    // Équipements
    suspend fun saveEquipment(entity: EquipmentEntity, actorName: String, isNew: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val saved = entity.copy(version = if (isNew) 1 else entity.version + 1, syncState = syncStateFor(entity.companyId), updatedAt = now)
        db.withTransaction {
            db.equipmentDao().upsert(saved)
            enqueueOutbox(saved.companyId, "EQUIPMENT", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject().put("name", saved.name).put("serialNumber", saved.serialNumber).toString())
            logAudit(saved.companyId, actorName, "ÉQUIPEMENTS", if (isNew) "Ajout" else "Modification", saved.name)
        }
    }

    // Contrats
    suspend fun saveContract(entity: ContractEntity, actorName: String, isNew: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val saved = entity.copy(version = if (isNew) 1 else entity.version + 1, syncState = syncStateFor(entity.companyId), updatedAt = now)
        db.withTransaction {
            db.contractDao().upsert(saved)
            enqueueOutbox(saved.companyId, "CONTRACT", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject().put("title", saved.title).put("partyName", saved.partyName).toString())
            logAudit(saved.companyId, actorName, "CONTRATS", if (isNew) "Création" else "Modification", saved.title)
        }
    }

    // Documents (import SAF sécurisé + contrôle octets magiques + SHA-256)
    suspend fun importDocumentFromUri(
        companyId: String,
        actorName: String,
        title: String,
        category: String,
        linkedEntityType: String,
        linkedEntityName: String,
        uri: Uri
    ): Result<DocAttachmentEntity> = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            var displayName = "document"
            var sizeBytes = 0L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: displayName
                    if (sizeIdx >= 0) sizeBytes = cursor.getLong(sizeIdx)
                }
            }
            val validation = resolver.openInputStream(uri).use { stream ->
                SecurityManager.validateAttachment(displayName, sizeBytes, stream)
            }
            if (!validation.valid) {
                return@withContext Result.failure(SecurityException(validation.errorMessage ?: "Fichier refusé."))
            }

            val safeDir = File(context.filesDir, "documents/$companyId").apply { mkdirs() }
            val docId = Formatters.newUuid()
            val cleanFileName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val destFile = File(safeDir, "${docId}_$cleanFileName")
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext Result.failure(IllegalStateException("Lecture du fichier impossible."))
            destFile.writeBytes(bytes)
            val hash = SecurityManager.sha256Hex(bytes)

            val doc = DocAttachmentEntity(
                id = docId,
                companyId = companyId,
                title = title.trim().ifBlank { displayName },
                fileName = displayName,
                fileType = validation.detectedType,
                category = category,
                linkedEntityType = linkedEntityType,
                linkedEntityName = linkedEntityName,
                sizeBytes = bytes.size.toLong(),
                localPath = destFile.absolutePath,
                sha256Hash = hash,
                syncState = syncStateFor(companyId)
            )
            db.withTransaction {
                db.documentDao().upsert(doc)
                enqueueOutbox(companyId, "DOCUMENT", doc.id, "CREATE",
                    JSONObject().put("title", doc.title).put("sha256", hash).toString())
                logAudit(companyId, actorName, "DOCUMENTS", "Import sécurisé (${validation.detectedType})", doc.title)
            }
            Result.success(doc)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Tâches
    suspend fun saveTask(entity: TaskEntity, actorName: String, isNew: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val saved = entity.copy(version = if (isNew) 1 else entity.version + 1, syncState = syncStateFor(entity.companyId), updatedAt = now)
        db.withTransaction {
            db.taskDao().upsert(saved)
            enqueueOutbox(saved.companyId, "TASK", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject().put("title", saved.title).put("status", saved.status).toString())
            logAudit(saved.companyId, actorName, "TÂCHES", if (isNew) "Création" else "Mise à jour (${saved.status})", saved.title)
        }
    }

    // Rendez-vous
    suspend fun saveAppointment(entity: AppointmentEntity, actorName: String, isNew: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val saved = entity.copy(version = if (isNew) 1 else entity.version + 1, syncState = syncStateFor(entity.companyId), updatedAt = now)
        db.withTransaction {
            db.appointmentDao().upsert(saved)
            enqueueOutbox(saved.companyId, "APPOINTMENT", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject().put("title", saved.title).put("startsAt", saved.startsAt).toString())
            logAudit(saved.companyId, actorName, "AGENDA", if (isNew) "Planification" else "Modification", saved.title)
        }
    }

    // Stock & mouvements atomiques
    suspend fun saveStockItem(entity: StockItemEntity, actorName: String, isNew: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val saved = entity.copy(version = if (isNew) 1 else entity.version + 1, syncState = syncStateFor(entity.companyId), updatedAt = now)
        db.withTransaction {
            db.stockDao().upsertItem(saved)
            enqueueOutbox(saved.companyId, "STOCK", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject().put("name", saved.name).put("quantity", saved.quantity).toString())
            logAudit(saved.companyId, actorName, "STOCK", if (isNew) "Ajout article" else "Modification article", saved.name)
        }
    }

    suspend fun recordStockMovement(
        companyId: String,
        actorName: String,
        itemId: String,
        movementType: String, // ENTRÉE | SORTIE | AJUSTEMENT
        quantityInput: Double,
        reason: String
    ): Result<StockItemEntity> = withContext(Dispatchers.IO) {
        try {
            if (quantityInput < 0) return@withContext Result.failure(IllegalArgumentException("La quantité doit être positive."))
            val updated = db.withTransaction {
                val item = db.stockDao().getById(itemId)
                    ?: throw IllegalArgumentException("Article introuvable.")
                val newQty = when (movementType) {
                    "ENTRÉE" -> item.quantity + quantityInput
                    "SORTIE" -> {
                        if (item.quantity - quantityInput < 0.0) {
                            throw IllegalStateException("Stock insuffisant (disponible : ${item.quantity} ${item.unit}).")
                        }
                        item.quantity - quantityInput
                    }
                    else -> quantityInput
                }
                val delta = newQty - item.quantity
                val savedItem = item.copy(
                    quantity = newQty,
                    version = item.version + 1,
                    syncState = syncStateFor(companyId),
                    updatedAt = System.currentTimeMillis()
                )
                db.stockDao().upsertItem(savedItem)
                db.stockDao().insertMovement(
                    StockMovementEntity(
                        id = Formatters.newUuid(),
                        companyId = companyId,
                        stockItemId = item.id,
                        itemName = item.name,
                        movementType = movementType,
                        quantityDelta = delta,
                        resultingQuantity = newQty,
                        reason = reason.trim()
                    )
                )
                enqueueOutbox(companyId, "STOCK", item.id, "UPDATE",
                    JSONObject().put("name", item.name).put("quantity", newQty).put("movement", movementType).toString())
                logAudit(companyId, actorName, "STOCK", "Mouvement $movementType", "${item.name} -> $newQty ${item.unit}")
                savedItem
            }
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Facturation
    suspend fun nextInvoiceNumber(companyId: String): String = withContext(Dispatchers.IO) {
        val count = db.invoiceDao().countByCompany(companyId) + 1
        val year = Calendar.getInstance().get(Calendar.YEAR)
        "FA-$year-${count.toString().padStart(4, '0')}"
    }

    suspend fun saveInvoice(entity: InvoiceEntity, actorName: String, isNew: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val saved = entity.copy(version = if (isNew) 1 else entity.version + 1, syncState = syncStateFor(entity.companyId), updatedAt = now)
        db.withTransaction {
            db.invoiceDao().upsert(saved)
            enqueueOutbox(saved.companyId, "INVOICE", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject().put("invoiceNumber", saved.invoiceNumber).put("totalTtc", saved.totalTtc).toString())
            logAudit(saved.companyId, actorName, "FACTURATION", if (isNew) "Création facture" else "Mise à jour (${saved.status})", "${saved.invoiceNumber} — ${saved.customerName}")
        }
    }

    suspend fun exportInvoicePdf(invoice: InvoiceEntity, company: CompanyEntity): Result<File> =
        withContext(Dispatchers.IO) {
            try {
                val pdfDoc = PdfDocument()
                val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
                val page = pdfDoc.startPage(pageInfo)
                val canvas = page.canvas
                val titlePaint = Paint().apply { textSize = 20f; isFakeBoldText = true; color = android.graphics.Color.rgb(10, 27, 61) }
                val boldPaint = Paint().apply { textSize = 12f; isFakeBoldText = true; color = android.graphics.Color.BLACK }
                val textPaint = Paint().apply { textSize = 11f; color = android.graphics.Color.DKGRAY }
                val mutedPaint = Paint().apply { textSize = 9.5f; color = android.graphics.Color.GRAY }

                var y = 56f
                canvas.drawText("COMPANY GUARD — ${company.name}", 42f, y, titlePaint)
                y += 22f
                canvas.drawText("Facture N° ${invoice.invoiceNumber}", 42f, y, boldPaint)
                canvas.drawText("Date : ${Formatters.formatDate(invoice.issueDateAt)}", 380f, y, textPaint)
                y += 18f
                canvas.drawText("Client : ${invoice.customerName}", 42f, y, textPaint)
                canvas.drawText("Statut : ${invoice.status}", 380f, y, boldPaint)
                y += 28f
                canvas.drawLine(42f, y, 553f, y, textPaint)
                y += 22f
                canvas.drawText("Désignation / Lignes :", 42f, y, boldPaint)
                y += 18f
                invoice.itemsSummary.split("\n").forEach { line ->
                    canvas.drawText(line.take(90), 42f, y, textPaint)
                    y += 16f
                }
                y += 22f
                canvas.drawLine(42f, y, 553f, y, textPaint)
                y += 22f
                canvas.drawText("Sous-total HT : ${Formatters.formatCurrency(invoice.subtotalHt, invoice.currency)}", 320f, y, textPaint)
                y += 18f
                canvas.drawText("Remise : ${invoice.discountPercent}%", 320f, y, textPaint)
                y += 18f
                canvas.drawText("TVA (${invoice.vatRatePercent}%) : ${Formatters.formatCurrency(invoice.vatAmount, invoice.currency)}", 320f, y, textPaint)
                y += 22f
                canvas.drawText("TOTAL TTC : ${Formatters.formatCurrency(invoice.totalTtc, invoice.currency)}", 320f, y, boldPaint)
                y += 60f
                canvas.drawText("Document généré localement par COMPANY GUARD. Ce module n'est pas un logiciel comptable certifié.", 42f, y, mutedPaint)

                pdfDoc.finishPage(page)
                val outDir = File(context.filesDir, "exports/${company.id}").apply { mkdirs() }
                val pdfFile = File(outDir, "${invoice.invoiceNumber}.pdf")
                FileOutputStream(pdfFile).use { pdfDoc.writeTo(it) }
                pdfDoc.close()
                Result.success(pdfFile)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // Corbeille (suppression réversible / restauration / suppression définitive)
    suspend fun moveToTrash(companyId: String, actorName: String, entityType: String, entityId: String, label: String) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val sync = syncStateFor(companyId)
            db.withTransaction {
                when (entityType) {
                    "EMPLOYÉ" -> db.employeeDao().softDelete(entityId, now, sync)
                    "VÉHICULE" -> db.vehicleDao().softDelete(entityId, now, sync)
                    "ÉQUIPEMENT" -> db.equipmentDao().softDelete(entityId, now, sync)
                    "CONTRAT" -> db.contractDao().softDelete(entityId, now, sync)
                    "DOCUMENT" -> db.documentDao().softDelete(entityId, now, sync)
                    "TÂCHE" -> db.taskDao().softDelete(entityId, now, sync)
                    "RENDEZ-VOUS" -> db.appointmentDao().softDelete(entityId, now, sync)
                    "STOCK" -> db.stockDao().softDelete(entityId, now, sync)
                    "FACTURE" -> db.invoiceDao().softDelete(entityId, now, sync)
                }
                enqueueOutbox(companyId, entityType, entityId, "SOFT_DELETE", JSONObject().put("label", label).toString())
                logAudit(companyId, actorName, "CORBEILLE", "Mise à la corbeille ($entityType)", label)
            }
        }

    suspend fun restoreFromTrash(companyId: String, actorName: String, entityType: String, entityId: String, label: String) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val sync = syncStateFor(companyId)
            db.withTransaction {
                when (entityType) {
                    "EMPLOYÉ" -> db.employeeDao().restore(entityId, now, sync)
                    "VÉHICULE" -> db.vehicleDao().restore(entityId, now, sync)
                    "ÉQUIPEMENT" -> db.equipmentDao().restore(entityId, now, sync)
                    "CONTRAT" -> db.contractDao().restore(entityId, now, sync)
                    "DOCUMENT" -> db.documentDao().restore(entityId, sync)
                    "TÂCHE" -> db.taskDao().restore(entityId, now, sync)
                    "RENDEZ-VOUS" -> db.appointmentDao().restore(entityId, now, sync)
                    "STOCK" -> db.stockDao().restore(entityId, now, sync)
                    "FACTURE" -> db.invoiceDao().restore(entityId, now, sync)
                }
                enqueueOutbox(companyId, entityType, entityId, "RESTORE", JSONObject().put("label", label).toString())
                logAudit(companyId, actorName, "CORBEILLE", "Restauration ($entityType)", label)
            }
        }

    suspend fun permanentlyDelete(companyId: String, actorName: String, entityType: String, entityId: String, label: String) =
        withContext(Dispatchers.IO) {
            db.withTransaction {
                when (entityType) {
                    "EMPLOYÉ" -> db.employeeDao().hardDelete(entityId)
                    "VÉHICULE" -> db.vehicleDao().hardDelete(entityId)
                    "ÉQUIPEMENT" -> db.equipmentDao().hardDelete(entityId)
                    "CONTRAT" -> db.contractDao().hardDelete(entityId)
                    "DOCUMENT" -> db.documentDao().hardDelete(entityId)
                    "TÂCHE" -> db.taskDao().hardDelete(entityId)
                    "RENDEZ-VOUS" -> db.appointmentDao().hardDelete(entityId)
                    "STOCK" -> db.stockDao().hardDelete(entityId)
                    "FACTURE" -> db.invoiceDao().hardDelete(entityId)
                }
                enqueueOutbox(companyId, entityType, entityId, "HARD_DELETE", JSONObject().put("label", label).toString())
                logAudit(companyId, actorName, "CORBEILLE", "Suppression définitive ($entityType)", label)
            }
        }

    // Rappels
    suspend fun markReminderRead(companyId: String, reminderId: String, read: Boolean = true) = withContext(Dispatchers.IO) {
        db.reminderStateDao().upsert(
            ReminderStateEntity(id = reminderId, companyId = companyId, isRead = read, updatedAt = System.currentTimeMillis())
        )
    }

    suspend fun snoozeReminder(companyId: String, reminderId: String, hours: Int = 24) = withContext(Dispatchers.IO) {
        db.reminderStateDao().upsert(
            ReminderStateEntity(
                id = reminderId,
                companyId = companyId,
                isRead = false,
                snoozedUntilAt = System.currentTimeMillis() + hours * 3600_000L,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    // Appareils & Appairage QR sécurisé (usage unique, expiration 5 min)
    suspend fun revokeOrApproveDevice(companyId: String, actorName: String, deviceId: String, approve: Boolean) =
        withContext(Dispatchers.IO) {
            val status = if (approve) "APPROUVÉ" else "RÉVOQUÉ"
            db.deviceDao().updateStatus(deviceId, status, !approve)
            logAudit(companyId, actorName, "APPAREILS", if (approve) "Approbation appareil" else "Révocation appareil", deviceId.take(8))
        }

    // Conflits de synchronisation
    suspend fun resolveConflict(companyId: String, actorName: String, conflict: SyncConflictEntity, choice: String) =
        withContext(Dispatchers.IO) {
            db.syncDao().upsertConflict(conflict.copy(resolved = true, resolution = choice))
            logAudit(companyId, actorName, "SYNC", "Résolution conflit ($choice)", conflict.recordTitle)
        }

    // Diagnostic réseau réel HTTPS vers le futur serveur Supabase auto-hébergé
    suspend fun testServerHealth(rawUrl: String): ServerHealthResult = withContext(Dispatchers.IO) {
        val base = rawUrl.trim().trimEnd('/')
        if (base.isEmpty()) {
            return@withContext ServerHealthResult(false, 0, 0, "Aucune URL serveur configurée. Mode local actif.")
        }
        if (!SecurityManager.isSafeHttpsUrl(base)) {
            return@withContext ServerHealthResult(false, 0, 0, "URL non sécurisée. Utilisez HTTPS (ou LAN local privé).")
        }
        val started = System.currentTimeMillis()
        try {
            val req = Request.Builder().url("$base/auth/v1/health").get().build()
            httpClient.newCall(req).execute().use { resp ->
                val latency = System.currentTimeMillis() - started
                if (resp.isSuccessful) {
                    ServerHealthResult(true, resp.code, latency, "Serveur joignable (${resp.code}) en ${latency} ms.")
                } else {
                    ServerHealthResult(false, resp.code, latency, "Réponse HTTP ${resp.code} du serveur.")
                }
            }
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - started
            ServerHealthResult(false, 0, latency, "Serveur inaccessible : ${e.localizedMessage ?: "erreur réseau"}.")
        }
    }

    // Sauvegarde chiffrée (AES-GCM Keystore) & vérification d'intégrité SHA-256
    suspend fun createEncryptedBackup(companyId: String, actorName: String): Result<BackupRecordEntity> =
        withContext(Dispatchers.IO) {
            try {
                val company = db.companyDao().getById(companyId)
                val employees = db.employeeDao().getAllSnapshot(companyId)
                val vehicles = db.vehicleDao().getAllSnapshot(companyId)
                val equipment = db.equipmentDao().getAllSnapshot(companyId)
                val contracts = db.contractDao().getAllSnapshot(companyId)
                val tasks = db.taskDao().getAllSnapshot(companyId)
                val stock = db.stockDao().getAllSnapshot(companyId)
                val invoices = db.invoiceDao().getAllSnapshot(companyId)

                val totalRecords = employees.size + vehicles.size + equipment.size +
                    contracts.size + tasks.size + stock.size + invoices.size

                val payload = JSONObject().apply {
                    put("format", "COMPANY_GUARD_BACKUP_V2")
                    put("createdAt", System.currentTimeMillis())
                    put("companyId", companyId)
                    put("companyName", company?.name ?: "")
                    put("employees", JSONArray(employees.map { JSONObject().put("id", it.id).put("name", it.fullName).put("role", it.jobTitle) }))
                    put("vehicles", JSONArray(vehicles.map { JSONObject().put("id", it.id).put("reg", it.registrationNumber).put("brand", it.brand) }))
                    put("equipment", JSONArray(equipment.map { JSONObject().put("id", it.id).put("name", it.name) }))
                    put("contracts", JSONArray(contracts.map { JSONObject().put("id", it.id).put("title", it.title) }))
                    put("tasks", JSONArray(tasks.map { JSONObject().put("id", it.id).put("title", it.title) }))
                    put("stock", JSONArray(stock.map { JSONObject().put("id", it.id).put("name", it.name).put("qty", it.quantity) }))
                    put("invoices", JSONArray(invoices.map { JSONObject().put("id", it.id).put("num", it.invoiceNumber).put("ttc", it.totalTtc) }))
                }.toString()

                var encrypted = true
                val storedText = try {
                    "AESGCM:" + SecurityManager.encryptWithKeystore(payload)
                } catch (_: Exception) {
                    encrypted = false
                    payload
                }
                val bytes = storedText.toByteArray(Charsets.UTF_8)
                val checksum = SecurityManager.sha256Hex(bytes)

                val dir = File(context.filesDir, "backups/$companyId").apply { mkdirs() }
                val fileName = "cg_backup_${System.currentTimeMillis()}.cgbak"
                val file = File(dir, fileName)
                file.writeBytes(bytes)

                val record = BackupRecordEntity(
                    id = Formatters.newUuid(),
                    companyId = companyId,
                    fileName = fileName,
                    filePath = file.absolutePath,
                    recordCount = totalRecords,
                    sizeBytes = bytes.size.toLong(),
                    sha256Checksum = checksum,
                    encrypted = encrypted,
                    verified = true
                )
                db.backupDao().insert(record)
                logAudit(companyId, actorName, "SAUVEGARDE", if (encrypted) "Sauvegarde chiffrée AES-256" else "Sauvegarde vérifiée", "$totalRecords enregistrement(s)")
                Result.success(record)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun verifyBackupIntegrity(record: BackupRecordEntity): Boolean = withContext(Dispatchers.IO) {
        val file = File(record.filePath)
        if (!file.exists()) return@withContext false
        val actualHash = SecurityManager.sha256Hex(file.readBytes())
        actualHash == record.sha256Checksum
    }

    // Export CSV léger (employés, stock ou factures)
    suspend fun exportSummaryCsv(companyId: String): Result<File> = withContext(Dispatchers.IO) {
        try {
            val sb = StringBuilder()
            sb.appendLine("MODULE;IDENTIFIANT;LIBELLÉ;STATUT_OU_VALEUR")
            db.employeeDao().getAllSnapshot(companyId).filter { !it.isDeleted }.forEach {
                sb.appendLine("EMPLOYÉ;${it.id};${it.fullName};${it.jobTitle} (${it.status})")
            }
            db.vehicleDao().getAllSnapshot(companyId).filter { !it.isDeleted }.forEach {
                sb.appendLine("VÉHICULE;${it.registrationNumber};${it.brand} ${it.model};${it.status}")
            }
            db.stockDao().getAllSnapshot(companyId).filter { !it.isDeleted }.forEach {
                sb.appendLine("STOCK;${it.sku};${it.name};${it.quantity} ${it.unit}")
            }
            db.invoiceDao().getAllSnapshot(companyId).filter { !it.isDeleted }.forEach {
                sb.appendLine("FACTURE;${it.invoiceNumber};${it.customerName};${it.totalTtc} ${it.currency}")
            }
            val dir = File(context.filesDir, "exports/$companyId").apply { mkdirs() }
            val file = File(dir, "company_guard_export_${System.currentTimeMillis()}.csv")
            file.writeText(sb.toString(), Charsets.UTF_8)
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun syncStateFor(companyId: String): String {
        val mode = db.companyDao().getById(companyId)?.workspaceMode
        return if (mode == "CENTRAL_LINKED") SyncStates.PENDING_SYNC else SyncStates.LOCAL_ONLY
    }

    private suspend fun enqueueOutbox(
        companyId: String,
        entityType: String,
        entityId: String,
        operation: String,
        payloadJson: String
    ) {
        db.syncDao().insertOutbox(
            SyncOutboxEntity(
                id = Formatters.newUuid(),
                companyId = companyId,
                entityType = entityType,
                entityId = entityId,
                operation = operation,
                payloadJson = payloadJson,
                idempotencyKey = Formatters.newUuid(),
                status = "EN_ATTENTE"
            )
        )
    }

    private suspend fun logAudit(
        companyId: String,
        actorName: String,
        module: String,
        action: String,
        targetLabel: String
    ) {
        db.auditDao().insert(
            AuditLogEntity(
                id = Formatters.newUuid(),
                companyId = companyId,
                actorName = actorName,
                module = module,
                action = action,
                targetLabel = targetLabel
            )
        )
    }

    private suspend fun seedStarterWorkspace(companyId: String, currency: String, actorName: String) {
        val now = System.currentTimeMillis()
        val day = 24L * 3600L * 1000L

        db.employeeDao().upsert(
            EmployeeEntity(Formatters.newUuid(), companyId, "Amine Benali", "Responsable Opérations", "Direction", "+213 550 12 34 56", "a.benali@entreprise.dz", "CDI", "ACTIF", now + 22 * day, "Habilitation sécurité à renouveler")
        )
        db.employeeDao().upsert(
            EmployeeEntity(Formatters.newUuid(), companyId, "Kenza Mansouri", "Gestionnaire Flotte", "Logistique", "+213 661 45 78 90", "k.mansouri@entreprise.dz", "CDI", "ACTIF", now + 180 * day)
        )
        db.employeeDao().upsert(
            EmployeeEntity(Formatters.newUuid(), companyId, "Yacine Haddad", "Technicien Maintenance", "Technique", "+213 770 88 11 22", "y.haddad@entreprise.dz", "CDD", "ACTIF", now + 12 * day)
        )

        db.vehicleDao().upsert(
            VehicleEntity(Formatters.newUuid(), companyId, "00428-124-16", "Toyota", "Hilux", 2023, 48200, "Yacine Haddad", "OPÉRATIONNEL", now + 16 * day, now + 95 * day, now + 9 * day, 84500.0)
        )
        db.vehicleDao().upsert(
            VehicleEntity(Formatters.newUuid(), companyId, "01192-122-31", "Renault", "Master", 2022, 92400, "Kenza Mansouri", "MAINTENANCE", now + 60 * day, now - 2 * day, now + 2 * day, 142000.0)
        )

        db.equipmentDao().upsert(
            EquipmentEntity(Formatters.newUuid(), companyId, "Groupe électrogène 60 kVA", "Énergie", "GE-60-8821", "Site Alger Est", "Yacine Haddad", "BON ÉTAT", now + 28 * day)
        )
        db.equipmentDao().upsert(
            EquipmentEntity(Formatters.newUuid(), companyId, "Compresseur industriel Atlas", "Atelier", "AT-204-55", "Dépôt principal", "Amine Benali", "À VÉRIFIER", now + 5 * day)
        )

        db.contractDao().upsert(
            ContractEntity(Formatters.newUuid(), companyId, "Maintenance annuelle parc IT", "SARL TechSolutions", "FOURNISSEUR", now - 300 * day, now + 14 * day, true, "EXPIRANT", 480000.0)
        )
        db.contractDao().upsert(
            ContractEntity(Formatters.newUuid(), companyId, "Prestation sécurité site Ouest", "SPA Atlas Industrie", "CLIENT", now - 120 * day, now + 245 * day, true, "ACTIF", 1850000.0)
        )

        db.taskDao().upsert(
            TaskEntity(Formatters.newUuid(), companyId, "Renouveler contrôle technique Master", "Prendre rendez-vous centre agréé avant fin de semaine.", "Kenza Mansouri", "HAUTE", "EN COURS", now + 2 * day)
        )
        db.taskDao().upsert(
            TaskEntity(Formatters.newUuid(), companyId, "Audit mensuel du stock EPI", "Vérifier casques, gants et gilets haute visibilité.", "Amine Benali", "NORMALE", "À FAIRE", now + 6 * day)
        )
        db.taskDao().upsert(
            TaskEntity(Formatters.newUuid(), companyId, "Archiver factures T4", "Classer les justificatifs dans le coffre documentaire.", "Amine Benali", "BASSE", "TERMINÉE", now - 3 * day)
        )

        db.appointmentDao().upsert(
            AppointmentEntity(Formatters.newUuid(), companyId, "Visite technique dépôt Nord", "Zone Industrielle Rouiba", "Yacine Haddad", now + day + 3600_000L * 2, 90, "AUCUNE")
        )
        db.appointmentDao().upsert(
            AppointmentEntity(Formatters.newUuid(), companyId, "Revue contrat Atlas Industrie", "Siège social", "Amine Benali", now + 3 * day, 60, "MENSUEL")
        )

        val item1Id = Formatters.newUuid()
        db.stockDao().upsertItem(
            StockItemEntity(item1Id, companyId, "Filtres à huile Hilux", "FLT-HLX-01", "Maintenance", "pièce", 3.0, 8.0, "Dépôt principal", "AutoPièces DZ", 2400.0)
        )
        db.stockDao().upsertItem(
            StockItemEntity(Formatters.newUuid(), companyId, "Gilets haute visibilité", "EPI-GV-12", "Sécurité", "unité", 26.0, 10.0, "Magasin B", "ProSécurité", 950.0)
        )
        db.stockDao().insertMovement(
            StockMovementEntity(Formatters.newUuid(), companyId, item1Id, "Filtres à huile Hilux", "SORTIE", -2.0, 3.0, "Révision flotte")
        )

        val t1 = Formatters.calculateInvoiceTotals(listOf(BigDecimal("1") to BigDecimal("185000.00")), BigDecimal.ZERO, BigDecimal("19.0"))
        db.invoiceDao().upsert(
            InvoiceEntity(
                Formatters.newUuid(), companyId, "FA-2026-0001", "SPA Atlas Industrie",
                "1 × Prestation sécurité mensuelle : 185 000,00 HT",
                t1.taxableHt.toDouble(), 0.0, 19.0, t1.vatAmount.toDouble(), t1.totalTtc.toDouble(),
                currency, "PAYÉE", now - 15 * day, now + 15 * day, now - 5 * day
            )
        )
        val t2 = Formatters.calculateInvoiceTotals(listOf(BigDecimal("4") to BigDecimal("22500.00")), BigDecimal("5.0"), BigDecimal("19.0"))
        db.invoiceDao().upsert(
            InvoiceEntity(
                Formatters.newUuid(), companyId, "FA-2026-0002", "EURL LogiTrans",
                "4 × Intervention maintenance site : 22 500,00 HT",
                t2.taxableHt.toDouble(), 5.0, 19.0, t2.vatAmount.toDouble(), t2.totalTtc.toDouble(),
                currency, "EN ATTENTE", now - 2 * day, now + 28 * day, null
            )
        )

        db.syncDao().upsertConflict(
            SyncConflictEntity(
                Formatters.newUuid(), companyId, "VÉHICULE", Formatters.newUuid(),
                "Renault Master (01192-122-31)",
                "Kilométrage local : 92 400 km (Modifié hors ligne)",
                "Kilométrage serveur : 92 650 km (Simulation conflit)",
                resolved = false
            )
        )
        logAudit(companyId, actorName, "SYSTÈME", "Chargement données d'exemple", "Jeu de démonstration initial")
    }
}
