package com.example.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.config.CloudConfig
import com.example.data.local.*
import com.example.security.SecurityManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class CloudConnectionOutcome(
    val connected: Boolean,
    val message: String,
    val pendingApproval: Boolean = false
)

data class CloudSyncOutcome(
    val success: Boolean,
    val pushed: Int,
    val pulled: Int,
    val conflicts: Int,
    val failed: Int,
    val message: String,
    val syncedAt: Long? = null,
    val nonRetryable: Boolean = false
)

enum class CredentialCheck { VALID, INVALID, UNREACHABLE }

data class CloudAccountOutcome(
    val authenticated: Boolean,
    val unreachable: Boolean = false,
    val pendingEmailConfirmation: Boolean = false,
    val message: String = "",
    val workspaces: List<Triple<String, String, String>> = emptyList(),
    val userId: String = "",
    val email: String = ""
)

data class PairingClaimOutcome(
    val connected: Boolean,
    val pendingApproval: Boolean,
    val message: String
)

/** Résultat serveur complet d'un appairage, avant toute création de mapping local. */
data class PairingRegistrationOutcome(
    val ok: Boolean,
    val pendingApproval: Boolean = false,
    val cloudCompanyId: String = "",
    val deviceId: String = "",
    val role: String = "LECTEUR",
    val approvalStatus: String = "",
    val message: String = ""
)

data class CloudLink(
    val localCompanyId: String,
    val cloudCompanyId: String,
    val role: String = "LECTEUR",
    val deviceId: String = "",
    val cursorAt: Long = 0L,
    val cursorType: String = "",
    val cursorId: String = ""
)

private data class CloudSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
    val userId: String,
    val email: String
)

private data class HttpOutcome(
    val ok: Boolean,
    val status: Int,
    val body: String,
    val error: String
)

/**
 * Connexion automatique et synchronisation bidirectionnelle avec Supabase (Android).
 * - Jetons conservés chiffrés via Android Keystore (jamais en clair).
 * - L'entreprise locale est associée une seule fois à une entreprise cloud.
 * - La file locale sync_outbox reste la source de vérité hors ligne : rien n'est perdu sans réseau.
 */
class CloudSyncClient(
    private val context: Context,
    private val db: AppDatabase,
    private val http: OkHttpClient
) {
    private val sessionPrefs = context.getSharedPreferences("cg_cloud_session", Context.MODE_PRIVATE)
    private val linksPrefs = context.getSharedPreferences("cg_cloud_links", Context.MODE_PRIVATE)
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    // ===================== Session =====================

    fun hasStoredSession(): Boolean = loadSession() != null

    private fun isRobolectric(): Boolean =
        android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

    private fun loadSession(): CloudSession? {
        val stored = sessionPrefs.getString("session_v1", null) ?: return null
        val raw = when {
            stored.startsWith("PLAIN_TEST:") && isRobolectric() -> try {
                String(android.util.Base64.decode(stored.removePrefix("PLAIN_TEST:"), android.util.Base64.NO_WRAP), Charsets.UTF_8)
            } catch (_: Exception) { null }
            else -> SecurityManager.decryptWithKeystore(stored)
        } ?: return null
        return try {
            val o = JSONObject(raw)
            val access = o.optString("accessToken")
            val refresh = o.optString("refreshToken")
            if (access.isBlank() || refresh.isBlank()) null
            else CloudSession(access, refresh, o.optLong("expiresAtMs"), o.optString("userId"), o.optString("email"))
        } catch (_: Exception) {
            null
        }
    }

    private fun saveSession(session: CloudSession) {
        try {
            val json = JSONObject()
                .put("accessToken", session.accessToken)
                .put("refreshToken", session.refreshToken)
                .put("expiresAtMs", session.expiresAtMs)
                .put("userId", session.userId)
                .put("email", session.email)
                .toString()
            val stored = try {
                SecurityManager.encryptWithKeystore(json)
            } catch (e: Exception) {
                if (isRobolectric()) "PLAIN_TEST:" + android.util.Base64.encodeToString(json.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                else throw e
            }
            sessionPrefs.edit().putString("session_v1", stored).apply()
        } catch (_: Exception) {
            // Ne jamais bloquer l'application si l'écriture échoue.
        }
    }

    private fun clearSession() = sessionPrefs.edit().remove("session_v1").apply()

    // ===================== Liens entreprise locale <-> cloud =====================

    fun getLink(localCompanyId: String): CloudLink? {
        return try {
            val all = JSONObject(linksPrefs.getString("links_v1", "{}") ?: "{}")
            val o = all.optJSONObject(localCompanyId) ?: return null
            CloudLink(
                localCompanyId = localCompanyId,
                cloudCompanyId = o.optString("cloudCompanyId"),
                role = o.optString("role", "LECTEUR"),
                deviceId = o.optString("deviceId"),
                cursorAt = o.optLong("cursorAt", 0L),
                cursorType = o.optString("cursorType"),
                cursorId = o.optString("cursorId")
            )
        } catch (_: Exception) {
            null
        }
    }

    /** Enregistre un lien déjà validé par le serveur (appairage d'un nouvel appareil). */
    fun saveClaimedLink(localCompanyId: String, cloudCompanyId: String, role: String, deviceId: String) {
        val existing = getLink(localCompanyId)
        saveLink(
            CloudLink(
                localCompanyId = localCompanyId,
                cloudCompanyId = cloudCompanyId,
                role = role,
                deviceId = deviceId,
                cursorAt = existing?.cursorAt ?: 0L,
                cursorType = existing?.cursorType ?: "",
                cursorId = existing?.cursorId ?: ""
            )
        )
    }

    /** Nom d'entreprise lisible pour un espace cloud déjà validé (facultatif). */
    suspend fun workspaceName(cloudCompanyId: String): String {
        val session = loadSession() ?: return ""
        val ws = fetchWorkspaces(session.accessToken)
        if (!ws.ok) return ""
        return ws.items.firstOrNull { it.first == cloudCompanyId }?.second.orEmpty()
    }

    private fun saveLink(link: CloudLink) {
        try {
            val all = JSONObject(linksPrefs.getString("links_v1", "{}") ?: "{}")
            all.put(
                link.localCompanyId,
                JSONObject()
                    .put("cloudCompanyId", link.cloudCompanyId)
                    .put("role", link.role)
                    .put("deviceId", link.deviceId)
                    .put("cursorAt", link.cursorAt)
                    .put("cursorType", link.cursorType)
                    .put("cursorId", link.cursorId)
            )
            linksPrefs.edit().putString("links_v1", all.toString()).apply()
        } catch (_: Exception) {
        }
    }

    // ===================== HTTP de base =====================

    private fun execute(req: Request): HttpOutcome {
        return try {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) HttpOutcome(true, resp.code, raw, "")
                else HttpOutcome(false, resp.code, raw, extractError(raw, resp.code))
            }
        } catch (e: Exception) {
            HttpOutcome(false, 0, "", "Connexion perdue : ${e.localizedMessage ?: "réseau indisponible"}")
        }
    }

    private fun extractError(body: String, status: Int): String {
        try {
            val o = JSONObject(body)
            for (key in listOf("error_description", "msg", "message", "error")) {
                val v = o.optString(key)
                if (v.isNotBlank()) return v
            }
        } catch (_: Exception) {
        }
        return "Erreur serveur (HTTP $status)."
    }

    private fun authPost(path: String, body: JSONObject, accessToken: String? = null): HttpOutcome {
        val builder = Request.Builder()
            .url("${CloudConfig.authBase}$path")
            .header("apikey", CloudConfig.publishableKey)
            .header("Authorization", "Bearer ${accessToken ?: CloudConfig.publishableKey}")
            .post(body.toString().toRequestBody(jsonMedia))
        return execute(builder.build())
    }

    private fun rpc(functionName: String, body: JSONObject, token: String): HttpOutcome {
        val req = Request.Builder()
            .url("${CloudConfig.restBase}/rpc/$functionName")
            .header("apikey", CloudConfig.publishableKey)
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        return execute(req)
    }

    private fun parseSession(o: JSONObject): CloudSession? {
        val access = o.optString("access_token")
        val refresh = o.optString("refresh_token")
        if (access.isBlank() || refresh.isBlank()) return null
        val expiresIn = o.optLong("expires_in", 3600L)
        val user = o.optJSONObject("user")
        return CloudSession(
            accessToken = access,
            refreshToken = refresh,
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L - 30_000L,
            userId = user?.optString("id").orEmpty(),
            email = user?.optString("email").orEmpty()
        )
    }

    private suspend fun ensureSession(
        email: String,
        password: String?,
        fullName: String,
        allowSignUp: Boolean
    ): Pair<CloudSession?, String> {
        val existing = loadSession()
        if (existing != null && existing.expiresAtMs > System.currentTimeMillis() + 5000L) {
            return existing to ""
        }
        if (existing != null) {
            val refreshed = authPost(
                "/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", existing.refreshToken)
            )
            if (refreshed.ok) {
                val parsed = try { parseSession(JSONObject(refreshed.body)) } catch (_: Exception) { null }
                if (parsed != null) {
                    saveSession(parsed)
                    return parsed to ""
                }
            }
        }
        if (email.isBlank() || password.isNullOrEmpty()) {
            return null to "Session cloud expirée. Reconnectez-vous à l'application."
        }
        val signIn = authPost(
            "/token?grant_type=password",
            JSONObject().put("email", email.trim().lowercase()).put("password", password)
        )
        if (signIn.ok) {
            val parsed = try { parseSession(JSONObject(signIn.body)) } catch (_: Exception) { null }
            if (parsed != null) {
                saveSession(parsed)
                return parsed to ""
            }
        }
        if (allowSignUp) {
            val signUp = authPost(
                "/signup",
                JSONObject()
                    .put("email", email.trim().lowercase())
                    .put("password", password)
                    .put("data", JSONObject().put("full_name", fullName))
            )
            if (signUp.ok) {
                val parsed = try { parseSession(JSONObject(signUp.body)) } catch (_: Exception) { null }
                if (parsed != null) {
                    saveSession(parsed)
                    return parsed to ""
                }
                return null to "Compte créé. Confirmez votre adresse e-mail (lien reçu par e-mail), puis reconnectez-vous pour activer la synchronisation."
            }
            return null to "Connexion cloud impossible : ${signUp.error}"
        }
        return null to "Connexion cloud impossible : ${signIn.error.ifBlank { "identifiants refusés" }}"
    }

    // ===================== Connexion automatique =====================

    suspend fun connect(
        localCompany: CompanyEntity,
        user: UserAccountEntity,
        password: String?,
        allowSignUp: Boolean
    ): CloudConnectionOutcome {
        val (session, sessionError) = ensureSession(user.email, password, user.fullName, allowSignUp)
        if (session == null) return CloudConnectionOutcome(false, sessionError)

        var workspacesOutcome = fetchWorkspaces(session.accessToken)
        if (!workspacesOutcome.ok) return CloudConnectionOutcome(false, workspacesOutcome.error)
        val existingLink = getLink(localCompany.id)
        if (workspacesOutcome.items.isEmpty()) {
            val created = rpc(
                "create_company",
                JSONObject()
                    .put("p_name", localCompany.name)
                    .put("p_owner_name", user.fullName)
                    .put("p_sector", localCompany.sector)
                    .put("p_currency", localCompany.currency)
                    .put("p_vat_rate", localCompany.defaultVatRate),
                session.accessToken
            )
            if (!created.ok) return CloudConnectionOutcome(false, "Création de l'espace cloud impossible : ${created.error}")
            workspacesOutcome = fetchWorkspaces(session.accessToken)
            if (!workspacesOutcome.ok || workspacesOutcome.items.isEmpty()) {
                return CloudConnectionOutcome(false, "Espace cloud introuvable après création.")
            }
        }
        // Fail closed: never attach a local company to an arbitrary workspace.
        val chosen = if (existingLink != null) {
            workspacesOutcome.items.firstOrNull { it.first == existingLink.cloudCompanyId }
                ?: return CloudConnectionOutcome(
                    false,
                    "L'espace cloud déjà associé n'est plus accessible. Aucune réassociation automatique n'a été effectuée. Vérifiez le compte ou demandez une réparation du lien."
                )
        } else {
            if (workspacesOutcome.items.size != 1) {
                return CloudConnectionOutcome(
                    false,
                    "Plusieurs espaces cloud sont disponibles. Sélectionnez explicitement l'entreprise à associer avant de continuer."
                )
            }
            workspacesOutcome.items.single()
        }
        val deviceId = existingLink?.deviceId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()

        val reg = rpc(
            "register_device",
            JSONObject()
                .put("p_company_id", chosen.first)
                .put("p_device_id", deviceId)
                .put("p_device_name", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim())
                .put("p_platform", "ANDROID"),
            session.accessToken
        )
        if (!reg.ok) return CloudConnectionOutcome(false, "Appareil refusé : ${reg.error}")
        // L'identifiant effectif est celui renvoyé par la base (source de vérité).
        val dbDeviceId = try {
            val row = JSONArray(reg.body).optJSONObject(0)
            val parsed = row?.optString("device_id").orEmpty()
            if (parsed.isNotBlank()) parsed else deviceId
        } catch (_: Exception) {
            deviceId
        }
        val approval = try {
            JSONArray(reg.body).optJSONObject(0)?.optString("approval_status") ?: "APPROUVÉ"
        } catch (_: Exception) {
            "APPROUVÉ"
        }
        val link = CloudLink(
            localCompanyId = localCompany.id,
            cloudCompanyId = chosen.first,
            role = chosen.third,
            deviceId = dbDeviceId,
            cursorAt = existingLink?.cursorAt ?: 0L,
            cursorType = existingLink?.cursorType ?: "",
            cursorId = existingLink?.cursorId ?: ""
        )
        saveLink(link)
        if (approval == "EN_ATTENTE") {
            return CloudConnectionOutcome(false, "Cet appareil attend l'approbation d'un administrateur.", pendingApproval = true)
        }
        return CloudConnectionOutcome(true, "Connecté à l'espace « ${chosen.second} » (${chosen.third}).")
    }

    private data class WorkspacesOutcome(
        val ok: Boolean,
        val items: List<Triple<String, String, String>>,
        val error: String
    )

    private fun fetchWorkspaces(token: String): WorkspacesOutcome {
        val res = rpc("get_my_workspaces", JSONObject(), token)
        if (!res.ok) return WorkspacesOutcome(false, emptyList(), res.error)
        val items = mutableListOf<Triple<String, String, String>>()
        try {
            val arr = JSONArray(res.body)
            for (i in 0 until arr.length()) {
                val w = arr.optJSONObject(i) ?: continue
                val cid = w.optString("company_id")
                if (cid.isNotBlank()) {
                    items.add(Triple(cid, w.optString("name"), w.optString("role", "LECTEUR")))
                }
            }
        } catch (_: Exception) {
            return WorkspacesOutcome(false, emptyList(), "Réponse serveur illisible.")
        }
        return WorkspacesOutcome(true, items, "")
    }

    // ===================== Synchronisation bidirectionnelle =====================

    suspend fun sync(companyId: String): CloudSyncOutcome {
        val link = getLink(companyId)
            ?: return CloudSyncOutcome(false, 0, 0, 0, 0, "Espace non encore associé au cloud. Reconnectez-vous.")
        var session = loadSession()
            ?: return CloudSyncOutcome(false, 0, 0, 0, 0, "Session expirée. Reconnectez-vous à l'application.")
        if (session.expiresAtMs <= System.currentTimeMillis() + 5000L) {
            val refreshed = authPost(
                "/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", session.refreshToken)
            )
            val parsed = try { parseSession(JSONObject(refreshed.body)) } catch (_: Exception) { null }
            if (!refreshed.ok || parsed == null) {
                return CloudSyncOutcome(false, 0, 0, 0, 0, "Connexion perdue. Mode hors ligne actif.")
            }
            saveSession(parsed)
            session = parsed
        }
        val token = session.accessToken
        var pushed = 0
        var conflicts = 0
        var failed = 0
        var pulled = 0

        // ----- 1) Push des opérations locales en attente -----
        for (batch in 0 until 10) {
            val pending = db.syncDao().getAllOutboxSnapshot(companyId)
                .filter { it.status == "EN_ATTENTE" || it.status == "ÉCHEC" }
                .take(200)
            if (pending.isEmpty()) break
            val ops = JSONArray()
            pending.forEach { op ->
                ops.put(
                    JSONObject()
                        .put("id", op.id)
                        .put("entityType", normalizeEntityType(op.entityType))
                        .put("entityId", op.entityId)
                        .put("operation", op.operation)
                        .put("idempotencyKey", op.idempotencyKey)
                        .put("baseVersion", op.baseVersion)
                        .put("payload", try { JSONObject(op.payloadJson) } catch (_: Exception) { JSONObject() })
                )
            }
            val pushRes = rpc(
                "sync_push",
                JSONObject()
                    .put("p_company_id", link.cloudCompanyId)
                    .put("p_device_id", link.deviceId)
                    .put("p_operations", ops),
                token
            )
            if (!pushRes.ok) {
                return CloudSyncOutcome(
                    false, pushed, pulled, conflicts, failed + pending.size,
                    "Connexion perdue pendant l'envoi : ${pushRes.error} Vos modifications restent en attente.",
                    nonRetryable = isAccessDenied(pushRes.status, pushRes.error)
                )
            }
            val results = try { JSONObject(pushRes.body).optJSONArray("results") ?: JSONArray() } catch (_: Exception) { JSONArray() }
            val byId = pending.associateBy { it.id }
            for (i in 0 until results.length()) {
                val r = results.optJSONObject(i) ?: continue
                val op = byId[r.optString("id")] ?: continue
                when (r.optString("status")) {
                    "APPLIED" -> {
                        rememberServerVersion(companyId, op.entityType, op.entityId, r.optInt("version", op.baseVersion + 1))
                        if (normalizeEntityType(op.entityType) == "DOCUMENT") {
                            val docErr = uploadDocument(companyId, link, token, op)
                            if (docErr == null) {
                                db.syncDao().insertOutbox(op.copy(status = "SYNCHRONISÉ", attempts = op.attempts + 1, lastError = ""))
                                pushed++
                            } else {
                                db.syncDao().insertOutbox(op.copy(status = "ÉCHEC", attempts = op.attempts + 1, lastError = docErr))
                                failed++
                            }
                        } else {
                            db.syncDao().insertOutbox(op.copy(status = "SYNCHRONISÉ", attempts = op.attempts + 1, lastError = ""))
                            pushed++
                        }
                    }
                    "DUPLICATE" -> {
                        rememberServerVersion(companyId, op.entityType, op.entityId, r.optInt("version", op.baseVersion + 1))
                        if (normalizeEntityType(op.entityType) == "DOCUMENT") {
                            val docErr = uploadDocument(companyId, link, token, op)
                            if (docErr != null) {
                                db.syncDao().insertOutbox(op.copy(status = "ÉCHEC", attempts = op.attempts + 1, lastError = docErr))
                                failed++
                                continue
                            }
                        }
                        db.syncDao().insertOutbox(op.copy(status = "SYNCHRONISÉ", attempts = op.attempts + 1, lastError = ""))
                        pushed++
                    }
                    "CONFLICT" -> {
                        // The server conflict row is authoritative. Persist its id and
                        // full snapshots so the user can resolve it after an app restart.
                        val remote = fetchRemoteConflict(link, token, op.entityType, op.entityId)
                        val remoteId = remote?.optString("id").orEmpty()
                        val localPayload = remote?.optJSONObject("local_payload")?.toString() ?: op.payloadJson
                        val serverPayload = remote?.optJSONObject("server_payload")?.toString() ?: "{}"
                        val serverVersion = remote?.optInt("server_version", r.optInt("serverVersion", 0))
                            ?: r.optInt("serverVersion", 0)
                        // The push response includes serverVersion even if the follow-up
                        // conflict snapshot read is temporarily unavailable.
                        rememberServerVersion(companyId, op.entityType, op.entityId, serverVersion)
                        val conflict = SyncConflictEntity(
                            id = remoteId.ifBlank { com.example.util.Formatters.newUuid() },
                            companyId = companyId,
                            entityType = r.optString("entityType").ifBlank { op.entityType },
                            entityId = r.optString("entityId").ifBlank { op.entityId },
                            recordTitle = "${op.entityType} (${op.entityId.take(8)})",
                            localSummary = op.payloadJson.take(180),
                            serverSummary = r.optString("message", "Version serveur plus récente"),
                            remoteConflictId = remoteId,
                            operation = remote?.optString("operation").orEmpty().ifBlank { op.operation },
                            serverVersion = serverVersion,
                            localPayloadJson = localPayload,
                            serverPayloadJson = serverPayload,
                            resolved = false
                        )
                        db.syncDao().insertOutbox(op.copy(
                            status = "CONFLIT",
                            remoteConflictId = remoteId,
                            attempts = op.attempts + 1,
                            lastError = r.optString("message", "Conflit de version")
                        ))
                        db.syncDao().upsertConflict(conflict)
                        conflicts++
                    }
                    else -> {
                        db.syncDao().insertOutbox(op.copy(status = "ÉCHEC", attempts = op.attempts + 1, lastError = r.optString("message", "Rejeté par le serveur")))
                        failed++
                    }
                }
            }
        }

        // Entités avec une modification locale non résolue : ne jamais les écraser lors du pull.
        val pendingEntityIds = db.syncDao().getAllOutboxSnapshot(companyId)
            .filter { it.status == "EN_ATTENTE" || it.status == "ÉCHEC" || it.status == "CONFLIT" }
            .map { it.entityId }
            .toSet()

        // ----- 2) Pull des changements distants et application locale -----
        var cursorAt = link.cursorAt
        var cursorType = link.cursorType
        var cursorId = link.cursorId
        var currentLink = link
        for (page in 0 until 50) {
            val pullRes = rpc(
                "sync_pull",
                JSONObject()
                    .put("p_company_id", link.cloudCompanyId)
                    .put("p_since", cursorAt)
                    .put("p_since_type", cursorType)
                    .put("p_since_id", cursorId)
                    .put("p_limit", 200)
                    .put("p_device_id", link.deviceId),
                token
            )
            if (!pullRes.ok) {
                return CloudSyncOutcome(
                    false, pushed, pulled, conflicts, failed,
                    "Envoi OK ($pushed), mais réception interrompue : ${pullRes.error}",
                    nonRetryable = isAccessDenied(pullRes.status, pullRes.error)
                )
            }
            val body = try { JSONObject(pullRes.body) } catch (e: Exception) { return CloudSyncOutcome(false, pushed, pulled, conflicts, failed + 1, "Réponse de réception invalide : ${e.message ?: "JSON incorrect"}") }
            val changes = body.optJSONArray("changes") ?: JSONArray()
            var pageSkipped = false
            var lastAppliedAt = cursorAt
            var lastAppliedType = cursorType
            var lastAppliedId = cursorId
            for (i in 0 until changes.length()) {
                val change = changes.optJSONObject(i)
                    ?: return CloudSyncOutcome(false, pushed, pulled, conflicts, failed + 1, "Changement cloud invalide : objet manquant.")
                val entityType = change.optString("entityType")
                val id = change.optString("id")
                if (entityType.isBlank() || id.isBlank())
                    return CloudSyncOutcome(false, pushed, pulled, conflicts, failed + 1, "Changement cloud invalide : identifiant ou type manquant.")
                // Ne jamais écraser une modification locale non résolue : on arrête la page
                // et on n'avance pas le curseur au-delà de ce changement.
                if (pendingEntityIds.contains(id)) {
                    pageSkipped = true
                    break
                }
                val payload = change.optJSONObject("payload")
                    ?: return CloudSyncOutcome(false, pushed, pulled, conflicts, failed + 1, "Changement cloud invalide : contenu manquant pour $entityType/$id.")
                val version = change.optInt("version", 1)
                val isDeleted = change.optBoolean("isDeleted", false)
                val deletedAt = if (change.has("deletedAt") && !change.isNull("deletedAt")) change.optLong("deletedAt") else null
                val updatedAt = change.optLong("updatedAt", System.currentTimeMillis())
                if (applyRemoteChange(companyId, entityType, id, payload, version, isDeleted, deletedAt, updatedAt)) {
                    rememberServerVersion(companyId, entityType, id, version)
                    pulled++
                }
                lastAppliedAt = updatedAt
                lastAppliedType = entityType
                lastAppliedId = id
            }
            if (pageSkipped) {
                cursorAt = lastAppliedAt
                cursorType = lastAppliedType
                cursorId = lastAppliedId
                currentLink = currentLink.copy(cursorAt = cursorAt, cursorType = cursorType, cursorId = cursorId)
                saveLink(currentLink)
                break
            }
            val next = body.optJSONObject("nextCursor")
            if (next != null) {
                cursorAt = next.optLong("updatedAt", cursorAt)
                cursorType = next.optString("entityType", cursorType)
                cursorId = next.optString("id", cursorId)
            }
            currentLink = currentLink.copy(cursorAt = cursorAt, cursorType = cursorType, cursorId = cursorId)
            saveLink(currentLink)
            if (!body.optBoolean("hasMore", false)) break
        }

        // ----- 3) Documents : téléchargement des pièces manquantes -----
        var documentFailures = 0
        val docsRes = execute(
            Request.Builder()
                .url("${CloudConfig.restBase}/documents?select=id,title,file_name,file_type,size_bytes,sha256_hash,storage_path,created_at&company_id=eq.${link.cloudCompanyId}&order=created_at.desc&limit=500")
                .header("apikey", CloudConfig.publishableKey)
                .header("Authorization", "Bearer $token")
                .get().build()
        )
        if (docsRes.ok) {
            try {
                val arr = JSONArray(docsRes.body)
                val localDocs = db.documentDao().getAllSnapshot(companyId).associateBy { it.id }
                val dir = File(context.filesDir, "documents/$companyId").apply { mkdirs() }
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    val id = d.optString("id")
                    if (id.isBlank()) continue
                    val existing = localDocs[id]
                    if (existing != null && existing.localPath.isNotBlank() && File(existing.localPath).exists()) continue
                    val storagePath = d.optString("storage_path")
                    if (storagePath.isBlank()) continue
                    val fileName = d.optString("file_name", "document").ifBlank { "document" }
                    val hash = d.optString("sha256_hash")
                    val rawBytes = downloadBytes(storagePath, token)
                    if (rawBytes == null) { documentFailures++; continue }
                    if (hash.isNotBlank() && !SecurityManager.sha256Hex(rawBytes).equals(hash, ignoreCase = true)) { documentFailures++; continue }
                    val safeName = fileName.map { ch -> if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') ch else '_' }.joinToString("")
                    val dest = File(dir, "${id}_$safeName")
                    if (!dest.canonicalPath.startsWith(dir.canonicalPath + File.separator)) { documentFailures++; continue }
                    FileOutputStream(dest).use { it.write(rawBytes) }
                    val created = d.optLong("created_at", System.currentTimeMillis())
                    db.documentDao().upsert(
                        DocAttachmentEntity(
                            id = id,
                            companyId = companyId,
                            title = d.optString("title", fileName).ifBlank { fileName },
                            fileName = fileName,
                            fileType = d.optString("file_type", "UNKNOWN").ifBlank { "UNKNOWN" },
                            category = "Administratif",
                            linkedEntityType = "GÉNÉRAL",
                            linkedEntityName = "",
                            sizeBytes = rawBytes.size.toLong(),
                            localPath = dest.absolutePath,
                            sha256Hash = hash,
                            version = 1,
                            syncState = SyncStates.SYNCED,
                            isDeleted = false,
                            deletedAt = null,
                            createdAt = created
                        )
                    )
                }
            } catch (_: Exception) {
                // Une erreur de pièce jointe ne doit jamais être annoncée comme une synchronisation complète.
                documentFailures++
            }
        } else {
            documentFailures++
        }
        failed += documentFailures

        val now = System.currentTimeMillis()
        logCloudAudit(companyId, "Synchronisation cloud", "Envoyé: $pushed, Reçu: $pulled, Conflits: $conflicts, Échecs: $failed")
        val msg = "Synchronisation ${if (failed == 0) "terminée" else "partielle"} : $pushed envoyé(s), $conflicts conflit(s), $pulled reçu(s), $failed échec(s) dont $documentFailures téléchargement(s) de document(s)."
        return CloudSyncOutcome(failed == 0, pushed, pulled, conflicts, failed, msg, if (failed == 0) now else null)
    }

    private suspend fun logCloudAudit(companyId: String, action: String, label: String) {
        try {
            db.auditDao().insert(
                AuditLogEntity(
                    id = com.example.util.Formatters.newUuid(),
                    companyId = companyId,
                    actorName = "Système",
                    module = "SYNC",
                    action = action,
                    targetLabel = label
                )
            )
        } catch (_: Exception) {
        }
    }

    private fun downloadBytes(objectPath: String, token: String): ByteArray? {
        return try {
            val req = Request.Builder()
                .url("${CloudConfig.storageBase}/object/authenticated/${CloudConfig.documentsBucket}/${escapePath(objectPath)}")
                .header("apikey", CloudConfig.publishableKey)
                .header("Authorization", "Bearer $token")
                .get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.bytes()
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun rememberServerVersion(companyId: String, entityType: String, entityId: String, version: Int) {
        if (version < 0) return
        val normalized = normalizeEntityType(entityType)
        db.syncDao().upsertServerVersion(
            SyncServerVersionEntity(
                id = "$companyId:$normalized:$entityId",
                companyId = companyId,
                entityType = normalized,
                entityId = entityId,
                serverVersion = version
            )
        )
    }

    private fun fetchRemoteConflict(
        link: CloudLink,
        token: String,
        entityType: String,
        entityId: String,
        conflictId: String = ""
    ): JSONObject? {
        return try {
            val builder = Uri.parse("${CloudConfig.restBase}/sync_conflicts").buildUpon()
                .appendQueryParameter("select", "id,company_id,entity_type,entity_id,operation,local_payload,server_payload,server_version,device_id,resolved")
                .appendQueryParameter("company_id", "eq.${link.cloudCompanyId}")
                .appendQueryParameter("device_id", "eq.${link.deviceId}")
                .appendQueryParameter("order", "detected_at.desc")
                .appendQueryParameter("limit", "1")
            if (conflictId.isNotBlank()) builder.appendQueryParameter("id", "eq.$conflictId")
            else {
                builder.appendQueryParameter("resolved", "eq.false")
                builder.appendQueryParameter("entity_type", "eq.${normalizeEntityType(entityType)}")
                builder.appendQueryParameter("entity_id", "eq.$entityId")
            }
            val request = Request.Builder()
                .url(builder.build().toString())
                .header("apikey", CloudConfig.publishableKey)
                .header("Authorization", "Bearer $token")
                .get().build()
            val response = execute(request)
            if (!response.ok) null else JSONArray(response.body).optJSONObject(0)
        } catch (_: Exception) { null }
    }

    private fun fetchServerRecord(
        link: CloudLink,
        token: String,
        entityType: String,
        entityId: String
    ): JSONObject? {
        return try {
            val url = Uri.parse("${CloudConfig.restBase}/business_records").buildUpon()
                .appendQueryParameter("select", "entity_type,id,payload_json,version,is_deleted,deleted_at,updated_at")
                .appendQueryParameter("company_id", "eq.${link.cloudCompanyId}")
                .appendQueryParameter("entity_type", "eq.${normalizeEntityType(entityType)}")
                .appendQueryParameter("id", "eq.$entityId")
                .appendQueryParameter("limit", "1").build()
            val request = Request.Builder().url(url.toString())
                .header("apikey", CloudConfig.publishableKey)
                .header("Authorization", "Bearer $token").get().build()
            val response = execute(request)
            if (!response.ok) null else JSONArray(response.body).optJSONObject(0)
        } catch (_: Exception) { null }
    }

    private suspend fun removeLocalEntity(entityType: String, entityId: String) {
        when (normalizeEntityType(entityType)) {
            "EMPLOYEE" -> db.employeeDao().hardDelete(entityId)
            "VEHICLE" -> db.vehicleDao().hardDelete(entityId)
            "EQUIPMENT" -> db.equipmentDao().hardDelete(entityId)
            "CONTRACT" -> db.contractDao().hardDelete(entityId)
            "DOCUMENT" -> db.documentDao().hardDelete(entityId)
            "TASK" -> db.taskDao().hardDelete(entityId)
            "APPOINTMENT" -> db.appointmentDao().hardDelete(entityId)
            "STOCK" -> db.stockDao().hardDelete(entityId)
            "INVOICE" -> db.invoiceDao().hardDelete(entityId)
            "COMPANY" -> Unit
        }
    }

    suspend fun resolveConflict(
        companyId: String,
        conflict: SyncConflictEntity,
        choice: String
    ): CloudSyncOutcome {
        val link = getLink(companyId)
            ?: return CloudSyncOutcome(false, 0, 0, 1, 1, "Espace cloud indisponible : conflit conservé localement.")
        val session = loadSession()
            ?: return CloudSyncOutcome(false, 0, 0, 1, 1, "Session cloud expirée : conflit conservé localement.")
        val token = session.accessToken
        val resolution = when (choice) {
            "GARDER_LOCAL", "KEEP_LOCAL" -> "KEEP_LOCAL"
            "GARDER_SERVEUR", "KEEP_SERVER" -> "KEEP_SERVER"
            else -> return CloudSyncOutcome(false, 0, 0, 1, 1, "Choix de résolution invalide.")
        }
        val remote = fetchRemoteConflict(link, token, conflict.entityType, conflict.entityId, conflict.remoteConflictId)
            ?: return CloudSyncOutcome(false, 0, 0, 1, 1, "Conflit serveur introuvable ou inaccessible. Aucune modification locale n'a été supprimée.")
        val remoteId = remote.optString("id")
        if (remoteId.isBlank()) return CloudSyncOutcome(false, 0, 0, 1, 1, "Identifiant de conflit serveur manquant.")
        // Recover the local outbox link when the original conflict fetch was
        // interrupted before its remote id could be persisted.
        val localPending = db.syncDao().getAllOutboxSnapshot(companyId)
            .firstOrNull { it.entityId == conflict.entityId && it.status == "CONFLIT" }
        if (localPending != null && localPending.remoteConflictId != remoteId) {
            db.syncDao().insertOutbox(localPending.copy(remoteConflictId = remoteId))
        }
        val resolved = rpc(
            "resolve_sync_conflict",
            JSONObject().put("p_conflict_id", remoteId)
                .put("p_device_id", link.deviceId)
                .put("p_resolution", resolution),
            token
        )
        if (!resolved.ok) {
            return CloudSyncOutcome(false, 0, 0, 1, 1, "Le serveur a refusé la résolution : ${resolved.error}. Le conflit reste ouvert.")
        }
        val record = fetchServerRecord(link, token, conflict.entityType, conflict.entityId)
        if (record == null && resolution == "KEEP_SERVER") {
            removeLocalEntity(conflict.entityType, conflict.entityId)
            val pending = db.syncDao().getOutboxForRemoteConflict(companyId, remoteId)
            if (pending != null) db.syncDao().insertOutbox(pending.copy(
                status = "SYNCHRONISÉ", remoteConflictId = "",
                lastError = "Résolu côté serveur : KEEP_SERVER (record absent)"
            ))
            db.syncDao().upsertConflict(conflict.copy(
                remoteConflictId = remoteId, resolved = true, resolution = resolution,
                serverVersion = 0, serverPayloadJson = "{}"
            ))
            return CloudSyncOutcome(true, 0, 1, 0, 0, "Conflit résolu : version serveur absente conservée.")
        }
        if (record == null) return CloudSyncOutcome(false, 0, 0, 1, 1, "Résolution serveur confirmée, mais relecture du record impossible. Le conflit local est conservé pour récupération.")
        val payload = record.optJSONObject("payload_json")
            ?: return CloudSyncOutcome(false, 0, 0, 1, 1, "Réponse serveur sans payload valide. Le conflit local est conservé.")
        val version = record.optInt("version", 0)
        val deletedAt = if (record.has("deleted_at") && !record.isNull("deleted_at")) record.optLong("deleted_at") else null
        val applied = applyRemoteChange(
            companyId, conflict.entityType, conflict.entityId, payload, version,
            record.optBoolean("is_deleted", false), deletedAt, record.optLong("updated_at", System.currentTimeMillis())
        )
        if (!applied) return CloudSyncOutcome(false, 0, 0, 1, 1, "Impossible d'appliquer la version serveur localement. Le conflit reste disponible.")
        rememberServerVersion(companyId, conflict.entityType, conflict.entityId, version)
        val outbox = db.syncDao().getOutboxForRemoteConflict(companyId, remoteId)
        if (outbox != null) {
            db.syncDao().insertOutbox(outbox.copy(
                status = "SYNCHRONISÉ",
                lastError = "Résolu côté serveur : $resolution",
                remoteConflictId = ""
            ))
        }
        db.syncDao().upsertConflict(conflict.copy(
            remoteConflictId = remoteId,
            serverVersion = version,
            serverPayloadJson = payload.toString(),
            resolved = true,
            resolution = resolution
        ))
        return CloudSyncOutcome(true, 0, 1, 0, 0, "Conflit résolu : $resolution.")
    }

    private suspend fun uploadDocument(companyId: String, link: CloudLink, token: String, op: SyncOutboxEntity): String? {
        return try {
            val doc = db.documentDao().getAllSnapshot(companyId).firstOrNull { it.id == op.entityId }
                ?: return "Document local introuvable."
            if (doc.localPath.isBlank()) return "Fichier local introuvable."
            val file = File(doc.localPath)
            if (!file.exists()) return "Fichier local introuvable."
            val bytes = file.readBytes()
            val sha = SecurityManager.sha256Hex(bytes)
            if (doc.sha256Hash.isNotBlank() && !sha.equals(doc.sha256Hash, ignoreCase = true)) {
                return "Empreinte SHA-256 locale non conforme."
            }
            val safeName = doc.fileName.map { ch -> if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') ch else '_' }.joinToString("")
            val objectPath = "${link.cloudCompanyId}/${doc.id}_$safeName"
            val upload = execute(
                Request.Builder()
                    .url("${CloudConfig.storageBase}/object/${CloudConfig.documentsBucket}/${escapePath(objectPath)}")
                    .header("apikey", CloudConfig.publishableKey)
                    .header("Authorization", "Bearer $token")
                    .header("x-upsert", "true")
                    .post(bytes.toRequestBody(contentTypeFor(doc.fileType).toMediaType()))
                    .build()
            )
            if (!upload.ok) return upload.error
            val reg = rpc(
                "register_document",
                JSONObject()
                    .put("p_id", doc.id)
                    .put("p_company_id", link.cloudCompanyId)
                    .put("p_title", doc.title)
                    .put("p_file_name", doc.fileName)
                    .put("p_file_type", doc.fileType)
                    .put("p_size_bytes", bytes.size.toLong())
                    .put("p_sha256_hash", sha)
                    .put("p_storage_path", objectPath),
                token
            )
            if (!reg.ok && !reg.error.contains("duplicate key", ignoreCase = true) && !reg.error.contains("existe déjà", ignoreCase = true)) {
                return reg.error
            }
            null
        } catch (e: Exception) {
            e.localizedMessage ?: "Échec du téléversement."
        }
    }

    private fun escapePath(path: String): String =
        path.split('/').filter { it.isNotEmpty() }.joinToString("/") { Uri.encode(it) }

    private fun contentTypeFor(fileType: String): String = when (fileType.uppercase()) {
        "PDF" -> "application/pdf"
        "PNG" -> "image/png"
        "JPEG" -> "image/jpeg"
        "DOCX" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "XLSX" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "TXT" -> "text/plain"
        "CSV" -> "text/csv"
        else -> "application/octet-stream"
    }

    private fun normalizeEntityType(raw: String): String = when (raw.trim().uppercase()) {
        "EMPLOYÉ" -> "EMPLOYEE"
        "VÉHICULE" -> "VEHICLE"
        "ÉQUIPEMENT" -> "EQUIPMENT"
        "CONTRAT" -> "CONTRACT"
        "TÂCHE" -> "TASK"
        "RENDEZ-VOUS" -> "APPOINTMENT"
        "FACTURE" -> "INVOICE"
        else -> raw.trim().uppercase()
    }

    // ===================== Application locale des changements distants =====================

    private fun JSONObject.str(name: String, def: String = ""): String {
        if (!has(name) || isNull(name)) return def
        return optString(name, def)
    }

    private fun JSONObject.longOrNull(name: String): Long? {
        if (!has(name) || isNull(name)) return null
        val v = opt(name)
        return when (v) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull()
            else -> null
        }
    }

    private suspend fun applyRemoteChange(
        companyId: String,
        entityType: String,
        entityId: String,
        p: JSONObject,
        version: Int,
        isDeleted: Boolean,
        deletedAt: Long?,
        updatedAt: Long
    ): Boolean {
        when (normalizeEntityType(entityType)) {
            "COMPANY" -> db.companyDao().upsert(
                CompanyEntity(
                    id = entityId, name = p.str("name"), sector = p.str("sector", "Services"),
                    taxId = p.str("taxId"), address = p.str("address"), phone = p.str("phone"),
                    email = p.str("email"), currency = p.str("currency", "DZD"),
                    defaultVatRate = p.optDouble("defaultVatRate", 19.0),
                    updatedAt = updatedAt
                )
            )
            "EMPLOYEE" -> db.employeeDao().upsert(
                EmployeeEntity(
                    id = entityId, companyId = companyId,
                    fullName = p.str("fullName"), jobTitle = p.str("jobTitle"),
                    department = p.str("department", "Opérations"), phone = p.str("phone"), email = p.str("email"),
                    contractType = p.str("contractType", "CDI"), status = p.str("status", "ACTIF"),
                    documentExpiryAt = p.longOrNull("documentExpiryAt"), notes = p.str("notes"),
                    version = version, syncState = SyncStates.SYNCED, isDeleted = isDeleted, deletedAt = deletedAt,
                    createdAt = p.optLong("createdAt", updatedAt), updatedAt = updatedAt
                )
            )
            "VEHICLE" -> db.vehicleDao().upsert(
                VehicleEntity(
                    id = entityId, companyId = companyId,
                    registrationNumber = p.str("registrationNumber"), brand = p.str("brand"), model = p.str("model"),
                    year = p.optInt("year", 2024), mileageKm = p.optInt("mileageKm"),
                    assignedEmployee = p.str("assignedEmployee"), status = p.str("status", "OPÉRATIONNEL"),
                    insuranceExpiryAt = p.longOrNull("insuranceExpiryAt"), inspectionExpiryAt = p.longOrNull("inspectionExpiryAt"),
                    nextMaintenanceAt = p.longOrNull("nextMaintenanceAt"), totalExpenses = p.optDouble("totalExpenses", 0.0),
                    notes = p.str("notes"), version = version, syncState = SyncStates.SYNCED,
                    isDeleted = isDeleted, deletedAt = deletedAt, updatedAt = updatedAt
                )
            )
            "EQUIPMENT" -> db.equipmentDao().upsert(
                EquipmentEntity(
                    id = entityId, companyId = companyId, name = p.str("name"), category = p.str("category", "Général"),
                    serialNumber = p.str("serialNumber"), location = p.str("location"),
                    assignedEmployee = p.str("assignedEmployee"), conditionStatus = p.str("conditionStatus", "BON ÉTAT"),
                    nextMaintenanceAt = p.longOrNull("nextMaintenanceAt"), notes = p.str("notes"),
                    version = version, syncState = SyncStates.SYNCED, isDeleted = isDeleted, deletedAt = deletedAt,
                    updatedAt = updatedAt
                )
            )
            "CONTRACT" -> db.contractDao().upsert(
                ContractEntity(
                    id = entityId, companyId = companyId, title = p.str("title"), partyName = p.str("partyName"),
                    contractType = p.str("contractType", "CLIENT"), startDateAt = p.optLong("startDateAt", updatedAt),
                    endDateAt = p.longOrNull("endDateAt"), autoRenew = p.optBoolean("autoRenew", false),
                    status = p.str("status", "ACTIF"), valueAmount = p.optDouble("valueAmount", 0.0), notes = p.str("notes"),
                    version = version, syncState = SyncStates.SYNCED, isDeleted = isDeleted, deletedAt = deletedAt,
                    updatedAt = updatedAt
                )
            )
            "DOCUMENT" -> {
                val existingPath = db.documentDao().getAllSnapshot(companyId).firstOrNull { it.id == entityId }?.localPath ?: ""
                val fileName = p.str("fileName", "document").ifBlank { "document" }
                db.documentDao().upsert(
                    DocAttachmentEntity(
                        id = entityId, companyId = companyId, title = p.str("title", fileName).ifBlank { fileName },
                        fileName = fileName, fileType = p.str("fileType", "UNKNOWN").ifBlank { "UNKNOWN" },
                        category = p.str("category", "Administratif"), linkedEntityType = p.str("linkedEntityType", "GÉNÉRAL"),
                        linkedEntityName = p.str("linkedEntityName"), sizeBytes = p.optLong("sizeBytes", 0L),
                        localPath = existingPath, sha256Hash = p.str("sha256Hash"), version = version,
                        syncState = SyncStates.SYNCED, isDeleted = isDeleted, deletedAt = deletedAt,
                        createdAt = p.optLong("createdAt", updatedAt)
                    )
                )
            }
            "TASK" -> db.taskDao().upsert(
                TaskEntity(
                    id = entityId, companyId = companyId, title = p.str("title"), description = p.str("description"),
                    assigneeName = p.str("assigneeName"), priority = p.str("priority", "NORMALE"),
                    status = p.str("status", "À FAIRE"), dueDateAt = p.longOrNull("dueDateAt"),
                    version = version, syncState = SyncStates.SYNCED, isDeleted = isDeleted, deletedAt = deletedAt,
                    updatedAt = updatedAt
                )
            )
            "APPOINTMENT" -> db.appointmentDao().upsert(
                AppointmentEntity(
                    id = entityId, companyId = companyId, title = p.str("title"), location = p.str("location"),
                    assignedEmployee = p.str("assignedEmployee"), startsAt = p.optLong("startsAt", updatedAt),
                    durationMinutes = p.optInt("durationMinutes", 60), recurrence = p.str("recurrence", "AUCUNE"),
                    notes = p.str("notes"), version = version, syncState = SyncStates.SYNCED,
                    isDeleted = isDeleted, deletedAt = deletedAt, updatedAt = updatedAt
                )
            )
            "STOCK" -> db.stockDao().upsertItem(
                StockItemEntity(
                    id = entityId, companyId = companyId, name = p.str("name"), sku = p.str("sku"),
                    category = p.str("category", "Général"), unit = p.str("unit", "unité"),
                    quantity = p.optDouble("quantity", 0.0), minThreshold = p.optDouble("minThreshold", 5.0),
                    location = p.str("location", "Dépôt principal"), supplierName = p.str("supplierName"),
                    unitPrice = p.optDouble("unitPrice", 0.0), version = version, syncState = SyncStates.SYNCED,
                    isDeleted = isDeleted, deletedAt = deletedAt, updatedAt = updatedAt
                )
            )
            "INVOICE" -> db.invoiceDao().upsert(
                InvoiceEntity(
                    id = entityId, companyId = companyId, invoiceNumber = p.str("invoiceNumber"),
                    customerName = p.str("customerName"), itemsSummary = p.str("itemsSummary"),
                    subtotalHt = p.optDouble("subtotalHt", 0.0), discountPercent = p.optDouble("discountPercent", 0.0),
                    vatRatePercent = p.optDouble("vatRatePercent", 19.0), vatAmount = p.optDouble("vatAmount", 0.0),
                    totalTtc = p.optDouble("totalTtc", 0.0), currency = p.str("currency", "DZD"),
                    status = p.str("status", "EN ATTENTE"), issueDateAt = p.optLong("issueDateAt", updatedAt),
                    dueDateAt = p.longOrNull("dueDateAt"), paidAt = p.longOrNull("paidAt"),
                    version = version, syncState = SyncStates.SYNCED, isDeleted = isDeleted, deletedAt = deletedAt,
                    updatedAt = updatedAt
                )
            )
            else -> return false
        }
        return true
    }

    // ===================== Comptes serveur, appairage et approbation =====================

    fun sessionEmail(): String? = loadSession()?.email?.takeIf { it.isNotBlank() }

    /** Efface la session cloud locale (déconnexion complète sur cet appareil). */
    fun forgetSession() = clearSession()

    /**
     * Authentifie réellement le compte auprès de Supabase.
     * VALID = identifiants acceptés et session sauvegardée ; INVALID = refus explicite ;
     * UNREACHABLE = serveur/réseau indisponible (seul cas où le mode hors ligne est permis).
     */
    suspend fun checkCredentials(rawEmail: String, password: String): CredentialCheck {
        val email = rawEmail.trim().lowercase()
        if (email.isBlank() || password.isEmpty()) return CredentialCheck.INVALID
        val signIn = authPost(
            "/token?grant_type=password",
            JSONObject().put("email", email).put("password", password)
        )
        if (signIn.ok) {
            val parsed = try { parseSession(JSONObject(signIn.body)) } catch (_: Exception) { null }
                ?: return CredentialCheck.INVALID
            if (parsed.email.isNotBlank() && !parsed.email.trim().equals(email, ignoreCase = true)) {
                return CredentialCheck.INVALID
            }
            saveSession(parsed)
            return CredentialCheck.VALID
        }
        return if (signIn.status == 0 || signIn.status >= 500) CredentialCheck.UNREACHABLE
        else CredentialCheck.INVALID
    }

    /** Première connexion sur un nouvel appareil : authentification serveur obligatoire. */
    suspend fun signInAndFetchWorkspaces(rawEmail: String, password: String): CloudAccountOutcome {
        val email = rawEmail.trim().lowercase()
        if (email.isBlank() || password.isEmpty()) {
            return CloudAccountOutcome(false, message = "E-mail et mot de passe requis.")
        }
        val signIn = authPost(
            "/token?grant_type=password",
            JSONObject().put("email", email).put("password", password)
        )
        if (!signIn.ok) {
            return when {
                signIn.status == 0 || signIn.status >= 500 -> CloudAccountOutcome(
                    false, unreachable = true,
                    message = "Serveur indisponible. La première connexion exige une authentification en ligne."
                )
                signIn.status == 400 || signIn.status == 401 -> CloudAccountOutcome(
                    false, message = "Identifiants refusés par le serveur."
                )
                else -> CloudAccountOutcome(false, message = "Connexion refusée : ${signIn.error}")
            }
        }
        val parsed = try { parseSession(JSONObject(signIn.body)) } catch (_: Exception) { null }
            ?: return CloudAccountOutcome(false, message = "Réponse d'authentification invalide.")
        if (parsed.email.isNotBlank() && !parsed.email.trim().equals(email, ignoreCase = true)) {
            return CloudAccountOutcome(false, message = "Le compte retourné ne correspond pas à l'adresse demandée.")
        }
        saveSession(parsed)
        val ws = fetchWorkspaces(parsed.accessToken)
        if (!ws.ok) return CloudAccountOutcome(false, unreachable = true, message = ws.error)
        return CloudAccountOutcome(
            true, message = "Authentifié sur le serveur.", workspaces = ws.items,
            userId = parsed.userId, email = parsed.email
        )
    }

    /**
     * Création de compte explicitement demandée depuis l'écran d'inscription.
     * Ne crée jamais de compte local si le serveur refuse ou est injoignable.
     */
    suspend fun registerCloudAccount(rawEmail: String, password: String, fullName: String): CloudAccountOutcome {
        val email = rawEmail.trim().lowercase()
        if (email.isBlank() || !email.contains("@")) {
            return CloudAccountOutcome(false, message = "Adresse e-mail invalide.")
        }
        if (password.length < SecurityManager.MIN_ACCOUNT_PASSWORD_LEN) {
            return CloudAccountOutcome(
                false,
                message = "Le mot de passe doit contenir au moins ${SecurityManager.MIN_ACCOUNT_PASSWORD_LEN} caractères."
            )
        }
        val signUp = authPost(
            "/signup",
            JSONObject()
                .put("email", email)
                .put("password", password)
                .put("data", JSONObject().put("full_name", fullName))
        )
        if (!signUp.ok) {
            val err = signUp.error
            return when {
                signUp.status == 0 || signUp.status >= 500 -> CloudAccountOutcome(
                    false, unreachable = true,
                    message = "Serveur indisponible : la création de compte exige une connexion en ligne."
                )
                err.contains("already", ignoreCase = true) || err.contains("déjà", ignoreCase = true) ||
                    err.contains("registered", ignoreCase = true) -> CloudAccountOutcome(
                    false, message = "Un compte existe déjà pour cet e-mail. Utilisez la connexion."
                )
                else -> CloudAccountOutcome(false, message = "Création du compte refusée : $err")
            }
        }
        val parsed = try { parseSession(JSONObject(signUp.body)) } catch (_: Exception) { null }
        if (parsed == null) {
            return CloudAccountOutcome(
                false, pendingEmailConfirmation = true,
                message = "Compte créé. Confirmez votre adresse e-mail puis connectez-vous pour activer la synchronisation."
            )
        }
        saveSession(parsed)
        val ws = fetchWorkspaces(parsed.accessToken)
        if (!ws.ok) return CloudAccountOutcome(false, unreachable = true, message = ws.error)
        return CloudAccountOutcome(
            true, message = "Compte cloud créé.", workspaces = ws.items,
            userId = parsed.userId, email = parsed.email
        )
    }

    private fun isAccessDenied(status: Int, error: String): Boolean {
        if (status == 401 || status == 403) return true
        val m = error.lowercase()
        return m.contains("révoqué") || m.contains("refusé") || m.contains("expiré") ||
            m.contains("approbation") || m.contains("interdit") || m.contains("denied") || m.contains("revoked")
    }

    /**
     * Valide un jeton auprès du RPC serveur claim_pairing_token (source de vérité).
     * Ne crée ni lien local ni société : l'appelant décide après le retour serveur.
     */
    private suspend fun claimPairingOnServer(token: String, deviceName: String): PairingRegistrationOutcome {
        val cleaned = token.trim()
        if (cleaned.length < 16) return PairingRegistrationOutcome(false, message = "Jeton d'appairage invalide.")
        var session = loadSession()
            ?: return PairingRegistrationOutcome(false, message = "Connectez-vous avec votre compte serveur avant d'appairer cet appareil.")
        if (session.expiresAtMs <= System.currentTimeMillis() + 5000L) {
            val refreshed = authPost(
                "/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", session.refreshToken)
            )
            val parsed = try { parseSession(JSONObject(refreshed.body)) } catch (_: Exception) { null }
            if (!refreshed.ok || parsed == null) {
                return PairingRegistrationOutcome(false, message = "Session expirée : reconnectez-vous avec votre compte.")
            }
            saveSession(parsed)
            session = parsed
        }
        val res = rpc(
            "claim_pairing_token",
            JSONObject()
                .put("p_token", cleaned)
                .put("p_device_name", deviceName.ifBlank { "Appareil Android" }.take(120))
                .put("p_platform", "ANDROID"),
            session.accessToken
        )
        if (!res.ok) return PairingRegistrationOutcome(false, message = "Appairage refusé par le serveur : ${res.error}")
        val row = try { JSONArray(res.body).optJSONObject(0) } catch (_: Exception) { null }
            ?: return PairingRegistrationOutcome(false, message = "Réponse serveur d'appairage invalide.")
        val cloudCompanyId = row.optString("company_id")
        val deviceId = row.optString("device_id")
        val role = row.optString("granted_role").ifBlank { "LECTEUR" }
        val status = row.optString("approval_status").ifBlank { "APPROUVÉ" }
        if (cloudCompanyId.isBlank() || deviceId.isBlank()) {
            return PairingRegistrationOutcome(false, message = "Réponse serveur d'appairage incomplète.")
        }
        val pending = status == "EN_ATTENTE"
        return PairingRegistrationOutcome(
            ok = true,
            pendingApproval = pending,
            cloudCompanyId = cloudCompanyId,
            deviceId = deviceId,
            role = role,
            approvalStatus = status,
            message = if (pending)
                "Appareil enregistré. Il attend l'approbation d'un administrateur avant la synchronisation."
            else "Appareil appairé à l'espace cloud ($role)."
        )
    }

    /** Appairage d'un appareil déjà rattaché à une société locale existante. */
    suspend fun claimPairingToken(localCompanyId: String, token: String, deviceName: String): PairingClaimOutcome {
        val outcome = claimPairingOnServer(token, deviceName)
        if (!outcome.ok) return PairingClaimOutcome(false, false, outcome.message)
        saveClaimedLink(localCompanyId, outcome.cloudCompanyId, outcome.role, outcome.deviceId)
        if (outcome.pendingApproval) {
            return PairingClaimOutcome(false, true, outcome.message)
        }
        return PairingClaimOutcome(true, false, outcome.message)
    }

    /** Appairage d'un nouveau compte sans espace : renvoie uniquement les données validées par le serveur. */
    suspend fun claimPairingForNewAccount(token: String, deviceName: String): PairingRegistrationOutcome =
        claimPairingOnServer(token, deviceName)

    /** Approbation ou révocation d'un appareil côté serveur (admin). */
    suspend fun setDeviceApproval(localCompanyId: String, remoteDeviceId: String, approve: Boolean): CloudSyncOutcome {
        val link = getLink(localCompanyId)
            ?: return CloudSyncOutcome(false, 0, 0, 0, 1, "Espace non associé au cloud.")
        var session = loadSession()
            ?: return CloudSyncOutcome(false, 0, 0, 0, 1, "Session cloud expirée. Reconnectez-vous.")
        if (session.expiresAtMs <= System.currentTimeMillis() + 5000L) {
            val refreshed = authPost(
                "/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", session.refreshToken)
            )
            val parsed = try { parseSession(JSONObject(refreshed.body)) } catch (_: Exception) { null }
            if (!refreshed.ok || parsed == null) {
                return CloudSyncOutcome(false, 0, 0, 0, 1, "Session expirée : action serveur impossible.")
            }
            saveSession(parsed)
            session = parsed
        }
        val targetId = remoteDeviceId.ifBlank { link.deviceId }
        val res = rpc(
            "set_device_approval",
            JSONObject().put("p_device_id", targetId).put("p_approved", approve),
            session.accessToken
        )
        if (!res.ok) return CloudSyncOutcome(false, 0, 0, 0, 1, "Le serveur a refusé l'opération : ${res.error}")
        return CloudSyncOutcome(true, 0, 0, 0, 0, if (approve) "Appareil approuvé sur le serveur." else "Appareil révoqué sur le serveur.")
    }
}
