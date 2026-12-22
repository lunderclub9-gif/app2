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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

data class DatabaseDiagnostics(
    val dbSizeBytes: Long,
    val keystoreAvailable: Boolean,
    val jvmUsedMemoryMb: Long,
    val jvmMaxMemoryMb: Long,
    val pendingOutboxCount: Int,
    val openConflictsCount: Int
)

sealed class BackgroundSyncOutcome {
    object Success : BackgroundSyncOutcome()
    object Skipped : BackgroundSyncOutcome()
    object Retry : BackgroundSyncOutcome()
    object Failure : BackgroundSyncOutcome()
}

/** Résultat de connexion : soit un espace existe, soit le compte doit appairer son appareil. */
sealed class LoginOutcome {
    data class Authenticated(val user: UserAccountEntity, val company: CompanyEntity) : LoginOutcome()
    data class PairingRequired(val email: String, val message: String) : LoginOutcome()
    data class Failed(val message: String) : LoginOutcome()
}

sealed class PairingCompletion {
    data class Approved(val user: UserAccountEntity, val company: CompanyEntity) : PairingCompletion()
    data class PendingApproval(val message: String) : PairingCompletion()
}

data class SyncRunResult(
    val success: Boolean,
    val pushedCount: Int,
    val pulledCount: Int,
    val conflictCount: Int,
    val failedCount: Int,
    val message: String,
    val syncedAt: Long? = null
)

data class ServerLoginResult(
    val success: Boolean,
    val accessToken: String = "",
    val remoteCompanyId: String = "",
    val remoteDeviceId: String = "",
    val message: String
)

fun composeServerBaseUrl(rawUrl: String, rawPort: String = ""): Result<String> {
    val cleaned = rawUrl.trim().trimEnd('/')
    if (cleaned.isEmpty()) return Result.failure(IllegalArgumentException("Aucune URL serveur configurée."))
    val portTrimmed = rawPort.trim()
    val withPort = if (portTrimmed.isEmpty()) {
        cleaned
    } else {
        val portNum = portTrimmed.toIntOrNull()
        if (portNum == null || portNum !in 1..65535) {
            return Result.failure(IllegalArgumentException("Port invalide (1 à 65535)."))
        }
        try {
            val uri = java.net.URI(cleaned)
            if (uri.scheme.isNullOrBlank() || uri.host.isNullOrBlank()) {
                return Result.failure(IllegalArgumentException("Format d'URL invalide (ex. https://serveur-prive)."))
            }
            if (uri.port != -1) cleaned else "${uri.scheme}://${uri.host}:$portNum${uri.rawPath.orEmpty().trimEnd('/')}"
        } catch (_: Exception) {
            return Result.failure(IllegalArgumentException("Format d'URL invalide."))
        }
    }
    return if (SecurityManager.isSafeHttpsUrl(withPort)) {
        Result.success(withPort)
    } else {
        Result.failure(IllegalArgumentException("URL non sécurisée. Utilisez HTTPS (ou réseau local privé)."))
    }
}

class CompanyGuardRepository(
    private val context: Context,
    private val db: AppDatabase,
    httpClientOverride: OkHttpClient? = null,
    cloudOverride: CloudSyncClient? = null
) {
    private val backupManager = BackupManager(context, db)
    private val httpClient = httpClientOverride ?: OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    // Synchronisation cloud automatique REVÊTEMENT (Supabase)
    val cloud: CloudSyncClient = cloudOverride ?: CloudSyncClient(context, db, httpClient)
    private val pairingPrefs = context.getSharedPreferences("cg_pairing_pending", Context.MODE_PRIVATE)
    private fun deviceName() = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Appareil Android" }

    /**
     * Point d'entrée WorkManager : restaure la session protégée, vérifie le lien société,
     * pousse la file locale, tire les changements distants et persiste le résultat.
     * Aucune opération en attente n'est supprimée avant acceptation confirmée par le serveur.
     */
    suspend fun runBackgroundSync(): BackgroundSyncOutcome = withContext(Dispatchers.IO) {
        try {
            val session = SecurityManager.refreshSessionIfValid(context)
                ?: return@withContext BackgroundSyncOutcome.Skipped
            val user = db.userAccountDao().getById(session.userId)
                ?: return@withContext BackgroundSyncOutcome.Skipped
            val company = db.companyDao().getById(session.companyId)
                ?: return@withContext BackgroundSyncOutcome.Skipped
            if (!cloud.hasStoredSession()) return@withContext BackgroundSyncOutcome.Skipped
            if (cloud.getLink(company.id) == null) {
                val connection = cloud.connect(company, user, null, false)
                if (!connection.connected) {
                    return@withContext when {
                        connection.pendingApproval -> BackgroundSyncOutcome.Skipped
                        isTransientSyncMessage(connection.message) -> BackgroundSyncOutcome.Retry
                        else -> BackgroundSyncOutcome.Failure
                    }
                }
                db.companyDao().upsert(company.copy(workspaceMode = "CENTRAL_LINKED"))
            }
            val res = cloud.sync(company.id)
            if (res.success) {
                context.getSharedPreferences("cg_ui_prefs", Context.MODE_PRIVATE).edit()
                    .putLong("last_sync_at", res.syncedAt ?: System.currentTimeMillis())
                    .apply()
                BackgroundSyncOutcome.Success
            } else if (res.nonRetryable) {
                // Appareil révoqué, jeton refusé ou accès retiré : ne pas réessayer en boucle.
                BackgroundSyncOutcome.Failure
            } else if (isTransientSyncMessage(res.message)) {
                BackgroundSyncOutcome.Retry
            } else {
                BackgroundSyncOutcome.Failure
            }
        } catch (e: Exception) {
            BackgroundSyncOutcome.Retry
        }
    }

    private fun isTransientSyncMessage(message: String): Boolean {
        val m = message.lowercase()
        if (m.contains("révoqué") || m.contains("refusé") || m.contains("session expirée") || m.contains("reconnectez")) {
            return false
        }
        return m.contains("connexion perdue") || m.contains("réseau") || m.contains("interrompue") ||
            m.contains("indisponible") || m.contains("timeout") || m.contains("inaccessible") || m.contains("attente d'approbation")
    }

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
        currency: String = "DZD"
    ): Result<Pair<UserAccountEntity, CompanyEntity>> = withContext(Dispatchers.IO) {
        try {
            val cleanEmail = email.trim().lowercase()
            if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
                return@withContext Result.failure(IllegalArgumentException("Adresse e-mail invalide."))
            }
            if (password.length < SecurityManager.MIN_ACCOUNT_PASSWORD_LEN) {
                return@withContext Result.failure(
                    IllegalArgumentException("Le mot de passe doit contenir au moins ${SecurityManager.MIN_ACCOUNT_PASSWORD_LEN} caractères.")
                )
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
                val updatedUser = if (SecurityManager.needsPasswordRehash(user.passwordSalt)) {
                    val upgraded = SecurityManager.hashPassword(password.toCharArray())
                    user.copy(
                        passwordHash = upgraded.hashBase64,
                        passwordSalt = upgraded.saltBase64,
                        lastLoginAt = System.currentTimeMillis()
                    )
                } else {
                    user.copy(lastLoginAt = System.currentTimeMillis())
                }
                db.userAccountDao().upsert(updatedUser)
                logAudit(company.id, updatedUser.fullName, "SÉCURITÉ", "Connexion locale réussie", updatedUser.email)
                SecurityManager.saveSessionSecurely(context, updatedUser.id, company.id)
                Result.success(updatedUser to company)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Connexion "central compte" : le serveur reste l'autorité dès qu'il est joignable.
     * - Compte local existant : identifiants vérifiés en ligne ; si le serveur est
     *   indisponible (statut 0/5xx), l'accès hors ligne protégé reste permis.
     * - Compte inconnu de cet appareil : authentification serveur obligatoire, puis cache local.
     */
    suspend fun loginVerified(email: String, password: String): Result<Pair<UserAccountEntity, CompanyEntity>> =
        when (val outcome = loginOrPair(email, password)) {
            is LoginOutcome.Authenticated -> Result.success(outcome.user to outcome.company)
            is LoginOutcome.PairingRequired -> Result.failure(IllegalArgumentException(outcome.message))
            is LoginOutcome.Failed -> Result.failure(IllegalArgumentException(outcome.message))
        }

    /**
     * Connexion complète : restaure l'espace existant, ou demande un appairage contrôlé
     * si le compte serveur n'a encore aucune adhésion. Aucun compte local autonome n'est créé.
     */
    suspend fun loginOrPair(email: String, password: String): LoginOutcome = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() || password.isEmpty()) {
            return@withContext LoginOutcome.Failed("E-mail et mot de passe requis.")
        }
        val existing = db.userAccountDao().getByEmail(cleanEmail)
        if (existing != null) {
            val local = when (cloud.checkCredentials(cleanEmail, password)) {
                CredentialCheck.INVALID -> Result.failure<Pair<UserAccountEntity, CompanyEntity>>(IllegalArgumentException("Identifiants refusés par le serveur."))
                CredentialCheck.UNREACHABLE -> login(cleanEmail, password)
                CredentialCheck.VALID -> {
                    if (!SecurityManager.verifyPassword(password.toCharArray(), existing.passwordHash, existing.passwordSalt)) {
                        val upgraded = SecurityManager.hashPassword(password.toCharArray())
                        db.userAccountDao().upsert(
                            existing.copy(passwordHash = upgraded.hashBase64, passwordSalt = upgraded.saltBase64)
                        )
                    }
                    login(cleanEmail, password)
                }
            }
            return@withContext local.fold(
                onSuccess = { (u, c) -> LoginOutcome.Authenticated(u, c) },
                onFailure = { LoginOutcome.Failed(it.message ?: "Échec de connexion.") }
            )
        }
        loginFirstTimeCloud(cleanEmail, password)
    }

    /** E-mail du compte serveur en attente d'appairage, s'il existe. */
    fun pendingPairingEmail(): String? =
        pairingPrefs.getString("email", null)?.takeIf { it.isNotBlank() }

    fun clearPendingPairing() {
        pairingPrefs.edit().remove("email").apply()
        cloud.forgetSession()
    }

    private suspend fun loginFirstTimeCloud(cleanEmail: String, password: String): LoginOutcome =
        withContext(Dispatchers.IO) {
            val outcome = cloud.signInAndFetchWorkspaces(cleanEmail, password)
            if (!outcome.authenticated) {
                return@withContext LoginOutcome.Failed(
                    outcome.message.ifBlank { "Connexion refusée par le serveur." }
                )
            }
            if (outcome.workspaces.isEmpty()) {
                pairingPrefs.edit().putString("email", cleanEmail).apply()
                return@withContext LoginOutcome.PairingRequired(
                    cleanEmail,
                    "Compte reconnu. Saisissez le jeton d'appairage fourni par votre administrateur pour rejoindre votre entreprise."
                )
            }
            if (outcome.workspaces.size > 1) {
                return@withContext LoginOutcome.Failed(
                    "Ce compte appartient à plusieurs entreprises. Contactez un administrateur."
                )
            }
            val ws = outcome.workspaces.single()
            val now = System.currentTimeMillis()
            val hashed = SecurityManager.hashPassword(password.toCharArray())
            val companyId = Formatters.newUuid()
            val userId = Formatters.newUuid()
            val company = CompanyEntity(
                id = companyId,
                name = ws.second.ifBlank { "Entreprise" },
                email = cleanEmail,
                currency = "DZD",
                workspaceMode = "CENTRAL_LINKED",
                createdAt = now,
                updatedAt = now
            )
            val user = UserAccountEntity(
                id = userId,
                companyId = companyId,
                fullName = cleanEmail.substringBefore('@'),
                email = cleanEmail,
                role = ws.third.ifBlank { "LECTEUR" },
                passwordHash = hashed.hashBase64,
                passwordSalt = hashed.saltBase64,
                isCentralAccount = true,
                lastLoginAt = now,
                createdAt = now
            )
            val device = ConnectedDeviceEntity(
                id = Formatters.newUuid(),
                companyId = companyId,
                userId = userId,
                deviceName = deviceName(),
                platform = "ANDROID",
                pairingCode = SecurityManager.generateDeviceCode(),
                approvalStatus = "EN_ATTENTE",
                isCurrentDevice = true,
                lastSeenAt = now
            )
            db.withTransaction {
                db.companyDao().upsert(company)
                db.userAccountDao().upsert(user)
                db.deviceDao().upsert(device)
                logAudit(companyId, user.fullName, "SÉCURITÉ", "Connexion serveur sur nouvel appareil", cleanEmail)
            }
            val connection = cloud.connect(company, user, null, false)
            val status = if (connection.connected) "APPROUVÉ" else "EN_ATTENTE"
            db.deviceDao().updateStatus(device.id, status, false)
            SecurityManager.saveSessionSecurely(context, userId, companyId)
            LoginOutcome.Authenticated(user, company)
        }

    /**
     * Finalise l'appairage d'un compte sans espace. Le RPC claim_pairing_token valide
     * le jeton (expiration, usage unique, révocation). Le mapping local n'est créé
     * qu'après un retour serveur valide, avec l'entreprise, le rôle, l'appareil et
     * le statut d'approbation renvoyés par le serveur.
     */
    suspend fun completePairingAfterLogin(token: String): Result<PairingCompletion> = withContext(Dispatchers.IO) {
        val email = pendingPairingEmail()
            ?: return@withContext Result.failure(IllegalStateException("Aucune connexion en attente d'appairage."))
        if (token.trim().length < 16) {
            return@withContext Result.failure(IllegalArgumentException("Jeton d'appairage invalide."))
        }
        if (!cloud.hasStoredSession()) {
            return@withContext Result.failure(IllegalStateException("Session expirée. Reconnectez-vous pour appairer cet appareil."))
        }
        val claim = cloud.claimPairingForNewAccount(token, deviceName())
        if (!claim.ok) {
            return@withContext Result.failure(IllegalStateException(claim.message.ifBlank { "Appairage refusé par le serveur." }))
        }
        if (db.companyDao().getById(claim.cloudCompanyId) != null) {
            return@withContext Result.failure(IllegalStateException("Cet espace est déjà présent sur cet appareil."))
        }
        val now = System.currentTimeMillis()
        val workspaceLabel = cloud.workspaceName(claim.cloudCompanyId).ifBlank { "Entreprise" }
        val company = CompanyEntity(
            id = claim.cloudCompanyId,
            name = workspaceLabel,
            email = email,
            currency = "DZD",
            workspaceMode = "CENTRAL_LINKED",
            createdAt = now,
            updatedAt = now
        )
        val user = UserAccountEntity(
            id = Formatters.newUuid(),
            companyId = company.id,
            fullName = email.substringBefore('@'),
            email = email,
            role = claim.role,
            passwordHash = "",
            passwordSalt = "",
            isCentralAccount = true,
            lastLoginAt = now,
            createdAt = now
        )
        val device = ConnectedDeviceEntity(
            id = claim.deviceId,
            companyId = company.id,
            userId = user.id,
            deviceName = deviceName(),
            platform = "ANDROID",
            pairingCode = SecurityManager.generateDeviceCode(),
            approvalStatus = claim.approvalStatus,
            isCurrentDevice = true,
            lastSeenAt = now
        )
        cloud.saveClaimedLink(company.id, claim.cloudCompanyId, claim.role, claim.deviceId)
        db.withTransaction {
            db.companyDao().upsert(company)
            db.userAccountDao().upsert(user)
            db.deviceDao().upsert(device)
            logAudit(company.id, user.fullName, "APPAREILS", "Appairage nouvel appareil", claim.approvalStatus)
        }
        pairingPrefs.edit().remove("email").apply()
        if (claim.pendingApproval) {
            return@withContext Result.success(
                PairingCompletion.PendingApproval(
                    "Appareil enregistré. Il attend l'approbation d'un administrateur avant l'accès aux données."
                )
            )
        }
        SecurityManager.saveSessionSecurely(context, user.id, company.id)
        Result.success(PairingCompletion.Approved(user, company))
    }

    /**
     * Inscription explicite : le compte serveur doit être créé ou confirmé avant
     * toute création d'espace local. Aucun compte local autonome n'est créé sinon.
     */
    suspend fun registerOwnerWorkspaceOnline(
        companyName: String,
        sector: String,
        ownerName: String,
        email: String,
        password: String,
        currency: String = "DZD"
    ): Result<Pair<UserAccountEntity, CompanyEntity>> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
            return@withContext Result.failure(IllegalArgumentException("Adresse e-mail invalide."))
        }
        if (password.length < SecurityManager.MIN_ACCOUNT_PASSWORD_LEN) {
            return@withContext Result.failure(
                IllegalArgumentException("Le mot de passe doit contenir au moins ${SecurityManager.MIN_ACCOUNT_PASSWORD_LEN} caractères.")
            )
        }
        if (db.userAccountDao().getByEmail(cleanEmail) != null) {
            return@withContext Result.failure(IllegalArgumentException("Un compte utilise déjà cet e-mail localement."))
        }
        val account = cloud.registerCloudAccount(cleanEmail, password, ownerName)
        if (!account.authenticated) {
            return@withContext Result.failure(IllegalStateException(account.message.ifBlank { "Création du compte impossible." }))
        }
        val created = registerOwnerWorkspace(companyName, sector, ownerName, cleanEmail, password, currency)
        if (created.isFailure) return@withContext created
        val (user, company) = created.getOrThrow()
        val connection = cloud.connect(company, user, null, false)
        if (!connection.connected && !connection.pendingApproval) {
            return@withContext Result.failure(
                IllegalStateException("Compte créé, mais association de l'appareil impossible : ${connection.message}")
            )
        }
        val updated = company.copy(workspaceMode = "CENTRAL_LINKED")
        db.companyDao().upsert(updated)
        Result.success(user to updated)
    }

    /** Appairage réel via le RPC serveur claim_pairing_token (jeton fourni par un admin). */
    suspend fun claimPairingToken(companyId: String, token: String): Result<String> = withContext(Dispatchers.IO) {
        val outcome = cloud.claimPairingToken(
            companyId,
            token,
            "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        )
        if (outcome.connected) {
            val company = db.companyDao().getById(companyId)
            if (company != null) db.companyDao().upsert(company.copy(workspaceMode = "CENTRAL_LINKED"))
            logAudit(companyId, "Système", "APPAREILS", "Appairage serveur réussi", "Appareil Android")
        }
        return@withContext if (outcome.connected || outcome.pendingApproval) {
            Result.success(outcome.message)
        } else {
            Result.failure(IllegalStateException(outcome.message))
        }
    }

    fun restoreSavedSession(): Pair<String, String>? {
        return SecurityManager.refreshSessionIfValid(context)?.let { it.userId to it.companyId }
    }
    fun logout() = SecurityManager.clearSession(context)

    // Mise à jour configuration société
    suspend fun updateCompanySettings(
        company: CompanyEntity,
        actorName: String,
        actionLabel: String = "Mise à jour paramètres société"
    ) = withContext(Dispatchers.IO) {
        val updated = company.copy(updatedAt = System.currentTimeMillis())
        db.companyDao().upsert(updated)
        enqueueOutbox(updated.id, "COMPANY", updated.id, "UPDATE", JSONObject()
            .put("id", updated.id).put("name", updated.name).put("sector", updated.sector)
            .put("taxId", updated.taxId).put("address", updated.address).put("phone", updated.phone)
            .put("email", updated.email).put("currency", updated.currency)
            .put("defaultVatRate", updated.defaultVatRate).put("updatedAt", updated.updatedAt).toString())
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
            enqueueOutbox(
                saved.companyId, "EMPLOYEE", saved.id, if (isNew) "CREATE" else "UPDATE",
                JSONObject()
                    .put("id", saved.id).put("companyId", saved.companyId)
                    .put("fullName", saved.fullName).put("jobTitle", saved.jobTitle)
                    .put("department", saved.department).put("phone", saved.phone)
                    .put("email", saved.email).put("contractType", saved.contractType)
                    .put("status", saved.status).put("documentExpiryAt", saved.documentExpiryAt ?: JSONObject.NULL)
                    .put("notes", saved.notes).put("version", saved.version)
                    .put("isDeleted", saved.isDeleted).put("deletedAt", saved.deletedAt ?: JSONObject.NULL)
                    .put("createdAt", saved.createdAt).put("updatedAt", saved.updatedAt)
                    .toString()
            )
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
                JSONObject()
                    .put("id", saved.id).put("companyId", saved.companyId)
                    .put("registrationNumber", saved.registrationNumber).put("brand", saved.brand).put("model", saved.model)
                    .put("year", saved.year).put("mileageKm", saved.mileageKm).put("assignedEmployee", saved.assignedEmployee)
                    .put("status", saved.status).put("insuranceExpiryAt", saved.insuranceExpiryAt ?: JSONObject.NULL)
                    .put("inspectionExpiryAt", saved.inspectionExpiryAt ?: JSONObject.NULL)
                    .put("nextMaintenanceAt", saved.nextMaintenanceAt ?: JSONObject.NULL)
                    .put("totalExpenses", saved.totalExpenses).put("notes", saved.notes).put("version", saved.version)
                    .put("isDeleted", saved.isDeleted).put("deletedAt", saved.deletedAt ?: JSONObject.NULL)
                    .put("updatedAt", saved.updatedAt).toString())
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
                JSONObject()
                    .put("id", saved.id).put("companyId", saved.companyId).put("name", saved.name)
                    .put("category", saved.category).put("serialNumber", saved.serialNumber).put("location", saved.location)
                    .put("assignedEmployee", saved.assignedEmployee).put("conditionStatus", saved.conditionStatus)
                    .put("nextMaintenanceAt", saved.nextMaintenanceAt ?: JSONObject.NULL).put("notes", saved.notes)
                    .put("version", saved.version).put("isDeleted", saved.isDeleted)
                    .put("deletedAt", saved.deletedAt ?: JSONObject.NULL).put("updatedAt", saved.updatedAt).toString())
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
                JSONObject()
                    .put("id", saved.id).put("companyId", saved.companyId).put("title", saved.title)
                    .put("partyName", saved.partyName).put("contractType", saved.contractType)
                    .put("startDateAt", saved.startDateAt).put("endDateAt", saved.endDateAt ?: JSONObject.NULL)
                    .put("autoRenew", saved.autoRenew).put("status", saved.status).put("valueAmount", saved.valueAmount)
                    .put("notes", saved.notes).put("version", saved.version).put("isDeleted", saved.isDeleted)
                    .put("deletedAt", saved.deletedAt ?: JSONObject.NULL).put("updatedAt", saved.updatedAt).toString())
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
                    JSONObject()
                        .put("id", doc.id).put("companyId", doc.companyId).put("title", doc.title)
                        .put("fileName", doc.fileName).put("fileType", doc.fileType).put("category", doc.category)
                        .put("linkedEntityType", doc.linkedEntityType).put("linkedEntityName", doc.linkedEntityName)
                        .put("sizeBytes", doc.sizeBytes).put("sha256Hash", hash).put("version", doc.version)
                        .put("isDeleted", doc.isDeleted).put("deletedAt", doc.deletedAt ?: JSONObject.NULL)
                        .put("createdAt", doc.createdAt).toString())
                logAudit(companyId, actorName, "DOCUMENTS", "Import sécurisé (${validation.detectedType})", doc.title)
            }
            Result.success(doc)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun verifyDocumentIntegrity(doc: DocAttachmentEntity): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val file = File(doc.localPath)
            if (!file.exists()) {
                return@withContext Result.failure(IllegalStateException("Fichier local introuvable sur l'appareil."))
            }
            val actualHash = SecurityManager.sha256Hex(file.readBytes())
            Result.success(actualHash.equals(doc.sha256Hash, ignoreCase = true))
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
                JSONObject()
                    .put("id", saved.id).put("companyId", saved.companyId).put("title", saved.title)
                    .put("description", saved.description).put("assigneeName", saved.assigneeName)
                    .put("priority", saved.priority).put("status", saved.status)
                    .put("dueDateAt", saved.dueDateAt ?: JSONObject.NULL).put("version", saved.version)
                    .put("isDeleted", saved.isDeleted).put("deletedAt", saved.deletedAt ?: JSONObject.NULL)
                    .put("updatedAt", saved.updatedAt).toString())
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
                JSONObject()
                    .put("id", saved.id).put("companyId", saved.companyId).put("title", saved.title)
                    .put("location", saved.location).put("assignedEmployee", saved.assignedEmployee)
                    .put("startsAt", saved.startsAt).put("durationMinutes", saved.durationMinutes)
                    .put("recurrence", saved.recurrence).put("notes", saved.notes).put("version", saved.version)
                    .put("isDeleted", saved.isDeleted).put("deletedAt", saved.deletedAt ?: JSONObject.NULL)
                    .put("updatedAt", saved.updatedAt).toString())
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
                JSONObject()
                    .put("id", saved.id).put("companyId", saved.companyId).put("name", saved.name)
                    .put("sku", saved.sku).put("category", saved.category).put("unit", saved.unit)
                    .put("quantity", saved.quantity).put("minThreshold", saved.minThreshold)
                    .put("location", saved.location).put("supplierName", saved.supplierName)
                    .put("unitPrice", saved.unitPrice).put("version", saved.version)
                    .put("isDeleted", saved.isDeleted).put("deletedAt", saved.deletedAt ?: JSONObject.NULL)
                    .put("updatedAt", saved.updatedAt).toString())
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
                    JSONObject()
                        .put("id", item.id).put("companyId", companyId).put("name", item.name)
                        .put("sku", item.sku).put("category", item.category).put("unit", item.unit)
                        .put("quantity", newQty).put("minThreshold", item.minThreshold)
                        .put("location", item.location).put("supplierName", item.supplierName)
                        .put("unitPrice", item.unitPrice).put("version", item.version + 1)
                        .put("movementType", movementType).put("quantityDelta", delta)
                        .put("resultingQuantity", newQty).put("reason", reason.trim())
                        .put("movementAt", System.currentTimeMillis()).put("isDeleted", false)
                        .put("updatedAt", System.currentTimeMillis()).toString())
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
                JSONObject()
                    .put("id", saved.id).put("companyId", saved.companyId)
                    .put("invoiceNumber", saved.invoiceNumber).put("customerName", saved.customerName)
                    .put("itemsSummary", saved.itemsSummary).put("subtotalHt", saved.subtotalHt)
                    .put("discountPercent", saved.discountPercent).put("vatRatePercent", saved.vatRatePercent)
                    .put("vatAmount", saved.vatAmount).put("totalTtc", saved.totalTtc)
                    .put("currency", saved.currency).put("status", saved.status)
                    .put("issueDateAt", saved.issueDateAt).put("dueDateAt", saved.dueDateAt ?: JSONObject.NULL)
                    .put("paidAt", saved.paidAt ?: JSONObject.NULL).put("version", saved.version)
                    .put("isDeleted", saved.isDeleted).put("deletedAt", saved.deletedAt ?: JSONObject.NULL)
                    .put("updatedAt", saved.updatedAt).toString())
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
                canvas.drawText("REVÊTEMENT — ${company.name}", 42f, y, titlePaint)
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
                canvas.drawText("Document généré localement par REVÊTEMENT. Ce module n'est pas un logiciel comptable certifié.", 42f, y, mutedPaint)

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
                val baseVersion = currentEntityVersion(entityType, entityId) ?: 0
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
                enqueueOutbox(companyId, entityType, entityId, "SOFT_DELETE", JSONObject().put("label", label).toString(), baseVersion)
                logAudit(companyId, actorName, "CORBEILLE", "Mise à la corbeille ($entityType)", label)
            }
        }

    suspend fun restoreFromTrash(companyId: String, actorName: String, entityType: String, entityId: String, label: String) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val sync = syncStateFor(companyId)
            db.withTransaction {
                val baseVersion = currentEntityVersion(entityType, entityId) ?: 0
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
                enqueueOutbox(companyId, entityType, entityId, "RESTORE", JSONObject().put("label", label).toString(), baseVersion)
                logAudit(companyId, actorName, "CORBEILLE", "Restauration ($entityType)", label)
            }
        }

    suspend fun permanentlyDelete(companyId: String, actorName: String, entityType: String, entityId: String, label: String) =
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val baseVersion = currentEntityVersion(entityType, entityId) ?: 0
                val wasAlreadyTombstoned = currentEntityIsDeleted(entityType, entityId)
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
                // The server keeps tombstones for cursor replication. If this row was
                // already soft-deleted, its SOFT_DELETE was either queued or committed;
                // sending HARD_DELETE would be a second delete against an existing tombstone.
                if (!wasAlreadyTombstoned) {
                    enqueueOutbox(companyId, entityType, entityId, "HARD_DELETE", JSONObject().put("label", label).toString(), baseVersion)
                }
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
            // « Garder serveur » : on abandonne la modification locale en conflit pour que
            // la prochaine synchronisation ré-applique la version serveur (re-téléchargement immédiat).
            if (choice == "GARDER_SERVEUR") {
                val pending = db.syncDao().getAllOutboxSnapshot(companyId)
                    .firstOrNull { it.entityId == conflict.entityId && it.status == "CONFLIT" }
                if (pending != null) {
                    db.syncDao().insertOutbox(pending.copy(status = "SYNCHRONISÉ", lastError = "Résolu : garder serveur"))
                }
            }
            logAudit(companyId, actorName, "SYNC", "Résolution conflit ($choice)", conflict.recordTitle)
        }

    // Diagnostic réseau réel HTTPS vers le serveur privé indépendant (API Node ou Supabase)
    suspend fun testServerHealth(rawUrl: String, rawPort: String = ""): ServerHealthResult = withContext(Dispatchers.IO) {
        val base = composeServerBaseUrl(rawUrl, rawPort).getOrElse { err ->
            return@withContext ServerHealthResult(false, 0, 0, err.message ?: "URL serveur invalide.")
        }
        val started = System.currentTimeMillis()
        try {
            val endpoints = listOf("$base/api/health", "$base/auth/v1/health")
            var lastCode = 0
            for (ep in endpoints) {
                val req = Request.Builder().url(ep).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    lastCode = resp.code
                    if (resp.isSuccessful) {
                        val latency = System.currentTimeMillis() - started
                        return@withContext ServerHealthResult(true, resp.code, latency, "Serveur joignable (${resp.code}) en ${latency} ms.")
                    }
                }
            }
            val latency = System.currentTimeMillis() - started
            ServerHealthResult(false, lastCode, latency, "Serveur joint mais réponse HTTP $lastCode.")
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - started
            ServerHealthResult(false, 0, latency, "Serveur inaccessible : ${e.localizedMessage ?: "erreur réseau"}.")
        }
    }

    /**
     * Authentification réelle auprès du serveur privé indépendant (POST /api/auth/login).
     * Aucune clé service_role n'est stockée ni transmise côté client.
     */
    suspend fun loginToRemoteServer(
        rawUrl: String,
        rawPort: String,
        email: String,
        password: String,
        deviceName: String
    ): ServerLoginResult = withContext(Dispatchers.IO) {
        val base = composeServerBaseUrl(rawUrl, rawPort).getOrElse { err ->
            return@withContext ServerLoginResult(false, message = err.message ?: "URL invalide.")
        }
        if (email.isBlank() || password.isEmpty()) {
            return@withContext ServerLoginResult(false, message = "E-mail et mot de passe serveur requis.")
        }
        val mediaJson = "application/json; charset=utf-8".toMediaType()
        val payload = JSONObject()
            .put("email", email.trim().lowercase())
            .put("password", password)
            .put("deviceName", deviceName)
            .put("platform", "ANDROID")
            .toString()
            .toRequestBody(mediaJson)
        try {
            val req = Request.Builder().url("$base/api/auth/login").post(payload).build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = try { JSONObject(raw).optString("error") } catch (_: Exception) { "" }
                    return@withContext ServerLoginResult(
                        false,
                        message = if (errMsg.isNotBlank()) "Connexion refusée : $errMsg" else "Échec connexion serveur (HTTP ${resp.code})."
                    )
                }
                val json = JSONObject(raw)
                val token = json.optString("accessToken")
                val userObj = json.optJSONObject("user")
                val remoteCid = userObj?.optString("companyId").orEmpty()
                val remoteDevId = json.optString("deviceId")
                if (token.isBlank()) {
                    return@withContext ServerLoginResult(false, message = "Réponse serveur invalide (jeton absent).")
                }
                ServerLoginResult(
                    success = true,
                    accessToken = token,
                    remoteCompanyId = remoteCid,
                    remoteDeviceId = remoteDevId,
                    message = "Connecté au serveur privé."
                )
            }
        } catch (e: Exception) {
            ServerLoginResult(false, message = "Serveur inaccessible : ${e.localizedMessage ?: "erreur réseau"}.")
        }
    }

    /**
     * Synchronisation bidirectionnelle réelle (push idempotent des opérations outbox + pull incrémental).
     * Nécessite une URL HTTPS/LAN valide et un jeton JWT émis par le serveur central.
     */
    suspend fun syncWithServer(
        companyId: String,
        actorName: String,
        rawServerUrl: String,
        bearerToken: String,
        deviceId: String,
        rawPort: String = "",
        remoteCompanyId: String = ""
    ): SyncRunResult = withContext(Dispatchers.IO) {
        val base = composeServerBaseUrl(rawServerUrl, rawPort).getOrElse { err ->
            return@withContext SyncRunResult(false, 0, 0, 0, 0, err.message ?: "URL serveur invalide.")
        }
        if (bearerToken.isBlank()) {
            return@withContext SyncRunResult(false, 0, 0, 0, 0, "Session serveur non connectée. Utilisez « Se connecter au serveur ».")
        }
        val targetCompanyId = remoteCompanyId.ifBlank { companyId }
        val mediaJson = "application/json; charset=utf-8".toMediaType()
        val pending = db.syncDao().getPendingOutbox(companyId)
        var pushed = 0
        var conflicts = 0
        var failed = 0

        if (pending.isNotEmpty()) {
            val opsJson = JSONArray()
            pending.forEach { op ->
                opsJson.put(
                    JSONObject()
                        .put("id", op.id)
                        .put("idempotencyKey", op.idempotencyKey)
                        .put("entityType", op.entityType)
                        .put("entityId", op.entityId)
                        .put("operation", op.operation)
                        .put("payload", try { JSONObject(op.payloadJson) } catch (_: Exception) { JSONObject().put("raw", op.payloadJson) })
                )
            }
            val pushBody = JSONObject()
                .put("companyId", targetCompanyId)
                .put("deviceId", deviceId)
                .put("operations", opsJson)
                .toString()
                .toRequestBody(mediaJson)

            try {
                val req = Request.Builder()
                    .url("$base/api/sync/push")
                    .header("Authorization", "Bearer $bearerToken")
                    .post(pushBody)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext SyncRunResult(false, 0, 0, 0, pending.size, "Échec push serveur (HTTP ${resp.code}).")
                    }
                    val body = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                    val results = body.optJSONArray("results") ?: JSONArray()
                    val byKey = pending.associateBy { it.idempotencyKey }
                    val byId = pending.associateBy { it.id }
                    db.withTransaction {
                        for (i in 0 until results.length()) {
                            val r = results.getJSONObject(i)
                            val key = r.optString("idempotencyKey")
                            val rid = r.optString("id")
                            val status = r.optString("status")
                            val op = byKey[key] ?: byId[rid] ?: continue
                            when (status) {
                                "APPLIED", "DUPLICATE" -> {
                                    db.syncDao().insertOutbox(op.copy(status = "SYNCHRONISÉ", attempts = op.attempts + 1, lastError = ""))
                                    pushed++
                                }
                                "CONFLICT" -> {
                                    db.syncDao().insertOutbox(op.copy(status = "CONFLIT", attempts = op.attempts + 1, lastError = r.optString("message", "Conflit de version")))
                                    db.syncDao().upsertConflict(
                                        SyncConflictEntity(
                                            id = Formatters.newUuid(),
                                            companyId = companyId,
                                            entityType = op.entityType,
                                            entityId = op.entityId,
                                            recordTitle = "${op.entityType} (${op.entityId.take(8)})",
                                            localSummary = op.payloadJson.take(180),
                                            serverSummary = r.optString("message", "Version serveur plus récente"),
                                            resolved = false
                                        )
                                    )
                                    conflicts++
                                }
                                else -> {
                                    db.syncDao().insertOutbox(op.copy(status = "ÉCHEC", attempts = op.attempts + 1, lastError = r.optString("message", "Erreur serveur")))
                                    failed++
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                return@withContext SyncRunResult(false, 0, 0, 0, pending.size, "Erreur réseau push : ${e.localizedMessage ?: "inconnue"}.")
            }
        }

        // Pull incrémental depuis le serveur
        var pulled = 0
        try {
            val req = Request.Builder()
                .url("$base/api/sync/pull?companyId=$targetCompanyId&since=0")
                .header("Authorization", "Bearer $bearerToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext SyncRunResult(false, pushed, 0, conflicts, 1, "Push OK ($pushed), mais échec pull HTTP ${resp.code}.")
                }
                val body = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                pulled = body.optJSONArray("changes")?.length() ?: 0
            }
        } catch (e: Exception) {
            return@withContext SyncRunResult(false, pushed, 0, conflicts, 1, "Push OK ($pushed), mais pull interrompu : ${e.localizedMessage ?: "réseau"}.")
        }

        val syncedAt = System.currentTimeMillis()
        logAudit(companyId, actorName, "SYNC", "Synchronisation effectuée", "Push: $pushed, Pull: $pulled, Conflits: $conflicts, Échecs: $failed")
        SyncRunResult(
            success = failed == 0,
            pushedCount = pushed,
            pulledCount = pulled,
            conflictCount = conflicts,
            failedCount = failed,
            message = "Sync réussie : $pushed envoyé(s), $pulled reçu(s), $conflicts conflit(s), $failed échec(s).",
            syncedAt = if (failed == 0) syncedAt else null
        )
    }

    // Sauvegardes portables chiffrées (PBKDF2-HMAC-SHA256 210k + AES-256-GCM + AAD)
    suspend fun createPortableBackup(
        companyId: String,
        actorName: String,
        password: CharArray
    ): Result<BackupRecordEntity> = backupManager.createPortableBackup(companyId, actorName, password)

    suspend fun checkBackupFileIntegrity(record: BackupRecordEntity): BackupIntegrityCheck =
        backupManager.checkBackupFileIntegrity(record)

    suspend fun verifyBackupIntegrity(record: BackupRecordEntity): Boolean =
        backupManager.checkBackupFileIntegrity(record).sha256Matches

    suspend fun exportBackupToUri(record: BackupRecordEntity, destUri: Uri): Result<Long> =
        backupManager.exportBackupToUri(record, destUri)

    suspend fun importBackupFileFromUri(
        companyId: String,
        actorName: String,
        srcUri: Uri
    ): Result<BackupRecordEntity> = backupManager.importBackupFileFromUri(companyId, actorName, srcUri)

    suspend fun previewPortableBackup(
        record: BackupRecordEntity,
        password: CharArray
    ): Result<BackupPreview> = backupManager.previewPortableBackup(record, password)

    suspend fun restorePortableBackup(
        record: BackupRecordEntity,
        password: CharArray,
        actorName: String,
        targetCompanyId: String? = null
    ): Result<Int> = backupManager.restorePortableBackup(record, password, actorName, targetCompanyId)

    suspend fun getDatabaseDiagnostics(companyId: String): DatabaseDiagnostics = withContext(Dispatchers.IO) {
        val dbFile = context.getDatabasePath("company_guard_v2.db")
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val maxMb = rt.maxMemory() / (1024L * 1024L)
        val pending = db.syncDao().getPendingOutbox(companyId).size
        val openConflicts = db.syncDao().getAllConflictsSnapshot(companyId).count { !it.resolved }
        DatabaseDiagnostics(
            dbSizeBytes = if (dbFile.exists()) dbFile.length() else 0L,
            keystoreAvailable = SecurityManager.isKeystoreAvailable(),
            jvmUsedMemoryMb = usedMb,
            jvmMaxMemoryMb = maxMb,
            pendingOutboxCount = pending,
            openConflictsCount = openConflicts
        )
    }

    // Export CSV léger (employés, stock ou factures)
    suspend fun exportSummaryCsv(companyId: String): Result<File> = withContext(Dispatchers.IO) {
        try {
            val sb = StringBuilder()
            sb.appendLine("MODULE;IDENTIFIANT;LIBELLÉ;STATUT_OU_VALEUR")
            db.employeeDao().getAllSnapshot(companyId).filter { !it.isDeleted }.forEach {
                sb.appendLine("${Formatters.csvEscape("EMPLOYÉ")};${Formatters.csvEscape(it.id)};${Formatters.csvEscape(it.fullName)};${Formatters.csvEscape("${it.jobTitle} (${it.status})")}")
            }
            db.vehicleDao().getAllSnapshot(companyId).filter { !it.isDeleted }.forEach {
                sb.appendLine("${Formatters.csvEscape("VÉHICULE")};${Formatters.csvEscape(it.registrationNumber)};${Formatters.csvEscape("${it.brand} ${it.model}")};${Formatters.csvEscape(it.status)}")
            }
            db.stockDao().getAllSnapshot(companyId).filter { !it.isDeleted }.forEach {
                sb.appendLine("${Formatters.csvEscape("STOCK")};${Formatters.csvEscape(it.sku)};${Formatters.csvEscape(it.name)};${Formatters.csvEscape("${it.quantity} ${it.unit}")}")
            }
            db.invoiceDao().getAllSnapshot(companyId).filter { !it.isDeleted }.forEach {
                sb.appendLine("${Formatters.csvEscape("FACTURE")};${Formatters.csvEscape(it.invoiceNumber)};${Formatters.csvEscape(it.customerName)};${Formatters.csvEscape("${it.totalTtc} ${it.currency}")}")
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

    private suspend fun currentEntityIsDeleted(entityType: String, entityId: String): Boolean {
        val table = when (entityType) {
            "EMPLOYÉ", "EMPLOYEE" -> "employees"
            "VÉHICULE", "VEHICLE" -> "vehicles"
            "ÉQUIPEMENT", "EQUIPMENT" -> "equipment"
            "CONTRAT", "CONTRACT" -> "contracts"
            "DOCUMENT" -> "doc_attachments"
            "TÂCHE", "TASK" -> "tasks"
            "RENDEZ-VOUS", "APPOINTMENT" -> "appointments"
            "STOCK" -> "stock_items"
            "FACTURE", "INVOICE" -> "invoices"
            else -> return false
        }
        return db.openHelper.readableDatabase.query(
            "SELECT isDeleted FROM $table WHERE id = ? LIMIT 1",
            arrayOf(entityId)
        ).use { cursor -> cursor.moveToFirst() && cursor.getInt(0) != 0 }
    }

    private fun normalizeSyncEntityType(raw: String): String = when (raw.trim().uppercase()) {
        "EMPLOYÉ" -> "EMPLOYEE"
        "VÉHICULE" -> "VEHICLE"
        "ÉQUIPEMENT" -> "EQUIPMENT"
        "CONTRAT" -> "CONTRACT"
        "TÂCHE" -> "TASK"
        "RENDEZ-VOUS" -> "APPOINTMENT"
        "FACTURE" -> "INVOICE"
        else -> raw.trim().uppercase()
    }

    private suspend fun currentEntityVersion(entityType: String, entityId: String): Int? {
        val table = when (entityType) {
            "EMPLOYÉ", "EMPLOYEE" -> "employees"
            "VÉHICULE", "VEHICLE" -> "vehicles"
            "ÉQUIPEMENT", "EQUIPMENT" -> "equipment"
            "CONTRAT", "CONTRACT" -> "contracts"
            "DOCUMENT" -> "doc_attachments"
            "TÂCHE", "TASK" -> "tasks"
            "RENDEZ-VOUS", "APPOINTMENT" -> "appointments"
            "STOCK" -> "stock_items"
            "FACTURE", "INVOICE" -> "invoices"
            else -> return null
        }
        return db.openHelper.readableDatabase.query(
            "SELECT version FROM $table WHERE id = ? LIMIT 1",
            arrayOf(entityId)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }
    }

    private suspend fun enqueueOutbox(
        companyId: String,
        entityType: String,
        entityId: String,
        operation: String,
        payloadJson: String,
        baseVersion: Int? = null
    ) {
        // Entity payload versions are incremented locally before enqueue. The
        // previous version is the server base; never send the incremented local
        // counter as the server version. Tombstone operations pass the version
        // captured before their local DAO mutation.
        val payloadVersion = try { JSONObject(payloadJson).optInt("version", 1) } catch (_: Exception) { 1 }
        val previous = db.syncDao().getLatestOutboxForEntity(companyId, entityType, entityId)
        val authoritativeVersion = db.syncDao().getServerVersion(companyId, normalizeSyncEntityType(entityType), entityId)
        val derivedBase = when {
            operation == "CREATE" -> 0
            baseVersion != null -> baseVersion
            previous?.status == "CONFLIT" && authoritativeVersion != null -> authoritativeVersion
            previous != null && previous.status != "CONFLIT" -> previous.baseVersion + 1
            authoritativeVersion != null -> authoritativeVersion
            else -> (payloadVersion - 1).coerceAtLeast(0)
        }
        db.syncDao().insertOutbox(
            SyncOutboxEntity(
                id = Formatters.newUuid(),
                companyId = companyId,
                entityType = entityType,
                entityId = entityId,
                operation = operation,
                payloadJson = payloadJson,
                idempotencyKey = Formatters.newUuid(),
                baseVersion = derivedBase,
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
}
