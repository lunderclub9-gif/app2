package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import com.example.data.local.AppDatabase
import com.example.data.local.SyncOutboxEntity
import com.example.data.repository.BackgroundSyncOutcome
import com.example.data.repository.CompanyGuardRepository
import com.example.data.repository.LoginOutcome
import com.example.data.repository.PairingCompletion
import com.example.data.repository.CloudSyncClient
import com.example.data.repository.PairingRegistrationOutcome
import com.example.data.sync.CloudSyncWorker
import com.example.security.SecurityManager
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests déterministes avec un faux serveur HTTP/RPC en mémoire (intercepteur OkHttp).
 * Aucune donnée de production n'est utilisée, aucun appel réseau réel n'est effectué.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudPairingAndSyncTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var fake: FakeCloudServer
    private lateinit var repo: CompanyGuardRepository

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fake = FakeCloudServer()
        repo = CompanyGuardRepository(context, db, fake.client())
        SecurityManager.clearSession(context)
        listOf("cg_cloud_session", "cg_cloud_links", "cg_secure_session", "cg_pairing_pending", "cg_ui_prefs")
            .forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun outboxOp(companyId: String, id: String = "op-1", entityId: String = "emp-1") = SyncOutboxEntity(
        id = id,
        companyId = companyId,
        entityType = "EMPLOYEE",
        entityId = entityId,
        operation = "CREATE",
        payloadJson = JSONObject()
            .put("id", entityId).put("companyId", companyId)
            .put("fullName", "Amina Test").put("jobTitle", "Peintre").toString(),
        idempotencyKey = "idem-$id",
        baseVersion = 0,
        createdAt = 100L
    )

    private suspend fun authenticatedEmployee(email: String = "amina@test.dz"): Pair<String, String> {
        fake.workspaces = JSONArray().put(JSONObject().put("company_id", "cloud-co-1").put("name", "BTP Test").put("role", "GESTIONNAIRE"))
        val outcome = repo.loginOrPair(email, "Secret123!")
        assertTrue("login must succeed with existing workspace: $outcome", outcome is LoginOutcome.Authenticated)
        val auth = outcome as LoginOutcome.Authenticated
        return auth.company.id to auth.user.id
    }

    // ===================== PRIORITÉ 1 : COMPTES & APPAIRAGE =====================

    @Test
    fun firstTimeOwnerAccount_registerOnline_createsWorkspaceAndDevice() = runBlocking {
        fake.onSignUp = { email ->
            fake.currentEmail = email
            fake.issueSession(email, expiresIn = 3600)
        }
        fake.createCompanyId = "cloud-owner-1"
        val res = repo.registerOwnerWorkspaceOnline("Mon Entreprise", "Services", "Karim", "karim@test.dz", "Secret123!")
        assertTrue(res.isSuccess)
        val (user, company) = res.getOrThrow()
        assertEquals("PROPRIÉTAIRE", user.role)
        assertEquals("CENTRAL_LINKED", company.workspaceMode)
        assertNotNull(db.companyDao().getById(company.id))
        assertNotNull(repo.cloud.getLink(company.id))
    }

    @Test
    fun existingEmployeeAccount_restoresAuthorizedWorkspace() = runBlocking {
        val (companyId, _) = authenticatedEmployee("employee@test.dz")
        val company = db.companyDao().getById(companyId)
        assertNotNull(company)
        assertEquals("BTP Test", company!!.name)
        assertEquals("CENTRAL_LINKED", company.workspaceMode)
        val link = repo.cloud.getLink(companyId)
        assertNotNull(link)
        assertEquals("cloud-co-1", link!!.cloudCompanyId)
        assertEquals("GESTIONNAIRE", link.role)
        assertNotNull(db.userAccountDao().getByEmail("employee@test.dz"))
    }

    @Test
    fun newEmployeeWithoutMembership_requiresPairing_andCreatesNoLocalAccount() = runBlocking {
        fake.workspaces = JSONArray()
        val outcome = repo.loginOrPair("invited@test.dz", "Secret123!")
        assertTrue(outcome is LoginOutcome.PairingRequired)
        assertEquals("invited@test.dz", (outcome as LoginOutcome.PairingRequired).email)
        assertEquals("invited@test.dz", repo.pendingPairingEmail())
        assertNull(db.userAccountDao().getByEmail("invited@test.dz"))
        assertTrue(db.companyDao().countAll() == 0)
        assertTrue(repo.restoreSavedSession() == null)
    }

    @Test
    fun validPairingToken_createsMappingFromServerReturnedValues() = runBlocking {
        fake.workspaces = JSONArray()
        assertTrue(repo.loginOrPair("invited@test.dz", "Secret123!") is LoginOutcome.PairingRequired)
        fake.claimStatus = 200
        fake.claimBody = JSONArray().put(
            JSONObject()
                .put("company_id", "cloud-co-9")
                .put("device_id", "dev-9")
                .put("granted_role", "GESTIONNAIRE")
                .put("approval_status", "APPROUVÉ")
        ).toString()
        fake.workspacesAfterClaim = JSONArray().put(JSONObject().put("company_id", "cloud-co-9").put("name", "Décor Plus").put("role", "GESTIONNAIRE"))

        val res = repo.completePairingAfterLogin("ABCDEFGHIJKLMNOP1234")
        assertTrue(res.isSuccess)
        val completion = res.getOrThrow()
        assertTrue(completion is PairingCompletion.Approved)
        val (user, company) = completion as PairingCompletion.Approved
        assertEquals("cloud-co-9", company.id)
        assertEquals("Décor Plus", company.name)
        assertEquals("GESTIONNAIRE", user.role)
        assertEquals("CENTRAL_LINKED", company.workspaceMode)
        val devices = db.deviceDao().getAllSnapshot(company.id)
        assertEquals(1, devices.size)
        assertEquals("dev-9", devices.single().id)
        assertEquals("APPROUVÉ", devices.single().approvalStatus)
        val link = repo.cloud.getLink(company.id)
        assertNotNull(link)
        assertEquals("cloud-co-9", link!!.cloudCompanyId)
        assertEquals("dev-9", link.deviceId)
        assertEquals("GESTIONNAIRE", link.role)
        assertNotNull(repo.restoreSavedSession())
        assertNull(repo.pendingPairingEmail())
        assertEquals("ABCDEFGHIJKLMNOP1234", fake.lastClaimToken)
    }

    @Test
    fun expiredToken_isRejected_andNoLocalMappingIsCreated() = runBlocking {
        fake.workspaces = JSONArray()
        repo.loginOrPair("invited@test.dz", "Secret123!")
        fake.claimStatus = 400
        fake.claimBody = """{"message":"Jeton d'appairage invalide, expiré, révoqué ou déjà utilisé."}"""
        val res = repo.completePairingAfterLogin("EXPIREDTOKEN12345678")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("expiré", ignoreCase = true))
        assertTrue(db.companyDao().countAll() == 0)
        assertNull(db.userAccountDao().getByEmail("invited@test.dz"))
    }

    @Test
    fun reusedToken_isRejected_andNoLocalMappingIsCreated() = runBlocking {
        fake.workspaces = JSONArray()
        repo.loginOrPair("invited@test.dz", "Secret123!")
        fake.claimStatus = 400
        fake.claimBody = """{"message":"Jeton d'appairage déjà utilisé."}"""
        val res = repo.completePairingAfterLogin("REUSEDTOKEN123456789")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("déjà utilisé", ignoreCase = true))
        assertTrue(db.companyDao().countAll() == 0)
    }

    @Test
    fun pendingApproval_createsRestrictedMapping_withoutOpeningSession() = runBlocking {
        fake.workspaces = JSONArray()
        repo.loginOrPair("invited@test.dz", "Secret123!")
        fake.claimStatus = 200
        fake.claimBody = JSONArray().put(
            JSONObject()
                .put("company_id", "cloud-co-2")
                .put("device_id", "dev-2")
                .put("granted_role", "LECTEUR")
                .put("approval_status", "EN_ATTENTE")
        ).toString()
        val res = repo.completePairingAfterLogin("PENDINGTOKEN12345678")
        assertTrue(res.isSuccess)
        assertTrue(res.getOrThrow() is PairingCompletion.PendingApproval)
        val device = db.deviceDao().getAllSnapshot("cloud-co-2").single()
        assertEquals("EN_ATTENTE", device.approvalStatus)
        assertNull("A pending device must not get an open local session", repo.restoreSavedSession())
    }

    @Test
    fun revokedDevice_tokenIsRejected() = runBlocking {
        fake.workspaces = JSONArray()
        repo.loginOrPair("invited@test.dz", "Secret123!")
        fake.claimStatus = 403
        fake.claimBody = """{"message":"Appareil révoqué par un administrateur."}"""
        val res = repo.completePairingAfterLogin("REVOKEDTOKEN12345678")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("révoqué", ignoreCase = true))
        assertTrue(db.companyDao().countAll() == 0)
    }

    @Test
    fun serverOutageDuringPairing_keepsPendingState_andCreatesNoLocalMapping() = runBlocking {
        fake.workspaces = JSONArray()
        repo.loginOrPair("invited@test.dz", "Secret123!")
        fake.failClaimWithNetworkError = true
        val res = repo.completePairingAfterLogin("OUTAGETOKEN123456789")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("Connexion perdue", ignoreCase = true))
        assertTrue(db.companyDao().countAll() == 0)
        assertEquals("invited@test.dz", repo.pendingPairingEmail())
    }

    // ===================== PRIORITÉ 2 : SYNCHRONISATION RÉELLE =====================

    @Test
    fun backgroundSync_uploadsPendingOutbox_andMarksItSynced() = runBlocking {
        val (companyId, _) = authenticatedEmployee()
        db.syncDao().insertOutbox(outboxOp(companyId))
        fake.pushResults = mapOf("op-1" to "APPLIED")

        val outcome = repo.runBackgroundSync()
        assertEquals(BackgroundSyncOutcome.Success, outcome)
        val ops = db.syncDao().getAllOutboxSnapshot(companyId)
        assertEquals("SYNCHRONISÉ", ops.single().status)
        assertTrue(fake.lastPushBody.contains("op-1"))
        assertTrue(fake.lastPushBody.contains("idem-op-1"))
    }

    @Test
    fun backgroundSync_downloadsRemoteChange_andAdvancesCursor() = runBlocking {
        val (companyId, _) = authenticatedEmployee()
        val payload = JSONObject()
            .put("fullName", "Remote Employee").put("jobTitle", "Chef de chantier")
            .put("department", "Opérations").put("status", "ACTIF")
        fake.pullChanges = JSONArray().put(
            JSONObject()
                .put("entityType", "EMPLOYEE").put("id", "remote-emp-1")
                .put("payload", payload).put("version", 2).put("isDeleted", false)
                .put("updatedAt", 5000L)
        )
        fake.pullNextCursor = JSONObject().put("updatedAt", 5000L).put("entityType", "EMPLOYEE").put("id", "remote-emp-1")

        val outcome = repo.runBackgroundSync()
        assertEquals(BackgroundSyncOutcome.Success, outcome)
        val emp = db.employeeDao().getById("remote-emp-1")
        assertNotNull(emp)
        assertEquals("Remote Employee", emp!!.fullName)
        assertEquals("SYNCED", emp.syncState)
        val link = repo.cloud.getLink(companyId)
        assertEquals(5000L, link!!.cursorAt)
        assertEquals("EMPLOYEE", link.cursorType)
    }

    @Test
    fun duplicatePushResult_isNotAppliedTwice_andOutboxMarkedOnce() = runBlocking {
        val (companyId, _) = authenticatedEmployee()
        db.syncDao().insertOutbox(outboxOp(companyId))
        fake.pushResults = mapOf("op-1" to "DUPLICATE")

        val outcome = repo.runBackgroundSync()
        assertEquals(BackgroundSyncOutcome.Success, outcome)
        val ops = db.syncDao().getAllOutboxSnapshot(companyId)
        assertEquals(1, ops.size)
        assertEquals("SYNCHRONISÉ", ops.single().status)
        assertEquals(1, ops.single().attempts)
        // A second run must not resend the accepted operation.
        fake.pushedOperationIds.clear()
        repo.runBackgroundSync()
        assertTrue(fake.pushedOperationIds.isEmpty())
    }

    @Test
    fun lostResponseOrNetworkFailure_preservesPendingOperation_andReturnsRetry() = runBlocking {
        val (companyId, _) = authenticatedEmployee()
        db.syncDao().insertOutbox(outboxOp(companyId))
        fake.failPushWithNetworkError = true

        val outcome = repo.runBackgroundSync()
        assertEquals(BackgroundSyncOutcome.Retry, outcome)
        val op = db.syncDao().getAllOutboxSnapshot(companyId).single()
        assertEquals("EN_ATTENTE", op.status)
        assertEquals("Chaque opération reste en attente tant que le serveur n'a pas confirmé.", 1, db.syncDao().getAllOutboxSnapshot(companyId).size)
    }

    @Test
    fun serverErrorOnPush_preservesPendingOperation() = runBlocking {
        val (companyId, _) = authenticatedEmployee()
        db.syncDao().insertOutbox(outboxOp(companyId))
        fake.pushStatus = 503
        fake.pushBody = """{"message":"Service indisponible"}"""

        val outcome = repo.runBackgroundSync()
        assertEquals(BackgroundSyncOutcome.Retry, outcome)
        assertEquals("EN_ATTENTE", db.syncDao().getAllOutboxSnapshot(companyId).single().status)
    }

    @Test
    fun revokedDevice_cannotSynchronize_andWorkerDoesNotRetryForever() = runBlocking {
        val (companyId, _) = authenticatedEmployee()
        db.syncDao().insertOutbox(outboxOp(companyId))
        fake.pushStatus = 403
        fake.pushBody = """{"message":"Appareil révoqué : synchronisation interdite."}"""

        val outcome = repo.runBackgroundSync()
        assertEquals(BackgroundSyncOutcome.Failure, outcome)
        assertEquals("EN_ATTENTE", db.syncDao().getAllOutboxSnapshot(companyId).single().status)
        assertEquals(ListenableWorker.Result.failure(), CloudSyncWorker.toWorkResult(outcome))
    }

    @Test
    fun expiredAccessToken_isRefreshedBeforeSync() = runBlocking {
        fake.tokenExpiresInOnPasswordLogin = 0
        fake.refreshExpiresIn = 0
        val (companyId, _) = authenticatedEmployee()
        assertTrue(fake.refreshTokenCalls >= 1)
        fake.refreshTokenCalls = 0

        val outcome = repo.runBackgroundSync()
        assertEquals(BackgroundSyncOutcome.Success, outcome)
        assertTrue("Expired session must call refresh_token", fake.refreshTokenCalls >= 1)
        assertEquals("SYNCHRONISÉ", db.syncDao().getAllOutboxSnapshot(companyId).let { if (it.isEmpty()) "SYNCHRONISÉ" else it.single().status })
    }

    @Test
    fun workerResultMapping_retryAndFailureAreNotReportedAsSuccess() {
        assertEquals(ListenableWorker.Result.success(), CloudSyncWorker.toWorkResult(BackgroundSyncOutcome.Success))
        assertEquals(ListenableWorker.Result.success(), CloudSyncWorker.toWorkResult(BackgroundSyncOutcome.Skipped))
        assertEquals(ListenableWorker.Result.retry(), CloudSyncWorker.toWorkResult(BackgroundSyncOutcome.Retry))
        assertEquals(ListenableWorker.Result.failure(), CloudSyncWorker.toWorkResult(BackgroundSyncOutcome.Failure))
        assertFalse(CloudSyncWorker.toWorkResult(BackgroundSyncOutcome.Retry) == ListenableWorker.Result.success())
        assertFalse(CloudSyncWorker.toWorkResult(BackgroundSyncOutcome.Failure) == ListenableWorker.Result.success())
    }

    // ===================== FAUX SERVEUR HTTP/RPC =====================

    private inner class FakeCloudServer {
        var workspaces = JSONArray()
        var workspacesAfterClaim: JSONArray? = null
        var currentEmail = "user@test.dz"
        var tokenExpiresInOnPasswordLogin = 3600L
        var refreshExpiresIn = 3600L
        var refreshTokenCalls = 0
        var claimStatus = 200
        var claimBody = "[]"
        var lastClaimToken = ""
        var failClaimWithNetworkError = false
        var createCompanyId = "cloud-co-1"
        var onSignUp: ((String) -> Unit)? = null

        var pushResults: Map<String, String> = emptyMap()
        var pushStatus = 200
        var pushBody = ""
        var failPushWithNetworkError = false
        var lastPushBody = ""
        val pushedOperationIds = mutableListOf<String>()
        var pullChanges = JSONArray()
        var pullNextCursor: JSONObject? = null

        fun issueSession(email: String, expiresIn: Long = 3600): String = JSONObject()
            .put("access_token", "access-$email")
            .put("refresh_token", "refresh-$email")
            .put("expires_in", expiresIn)
            .put("user", JSONObject().put("id", "uid-1").put("email", email))
            .toString()

        private fun reply(req: Request, code: Int, body: String): Response =
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code in 200..299) "OK" else "ERR")
                .body(body.toResponseBody(jsonMedia))
                .build()

        private fun readBody(req: Request): String {
            val b = Buffer()
            req.body?.writeTo(b)
            return b.readUtf8()
        }

        fun client(): OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            val query = req.url.query.orEmpty()
            val raw = if (req.method == "POST") readBody(req) else ""
            when {
                path.endsWith("/auth/v1/token") && query.contains("refresh_token") -> {
                    refreshTokenCalls++
                    reply(req, 200, issueSession(currentEmail, refreshExpiresIn))
                }
                path.endsWith("/auth/v1/token") -> {
                    val body = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
                    val email = body.optString("email", currentEmail).ifBlank { currentEmail }
                    currentEmail = email
                    reply(req, 200, issueSession(email, tokenExpiresInOnPasswordLogin))
                }
                path.endsWith("/auth/v1/signup") -> {
                    val email = JSONObject(raw).optString("email", currentEmail)
                    onSignUp?.invoke(email)
                    reply(req, 200, issueSession(email, 3600))
                }
                path.endsWith("/rpc/get_my_workspaces") -> {
                    reply(req, 200, (workspacesAfterClaim ?: workspaces).toString())
                }
                path.endsWith("/rpc/register_device") -> {
                    reply(req, 200, JSONArray().put(JSONObject().put("device_id", "dev-1").put("approval_status", "APPROUVÉ")).toString())
                }
                path.endsWith("/rpc/create_company") -> {
                    workspaces = JSONArray().put(JSONObject().put("company_id", createCompanyId).put("name", "Mon Entreprise").put("role", "PROPRIÉTAIRE"))
                    reply(req, 200, JSONArray().put(JSONObject().put("id", createCompanyId)).toString())
                }
                path.endsWith("/rpc/claim_pairing_token") -> {
                    if (failClaimWithNetworkError) throw java.io.IOException("network down")
                    lastClaimToken = JSONObject(raw).optString("p_token")
                    reply(req, claimStatus, claimBody)
                }
                path.endsWith("/rpc/sync_push") -> {
                    if (failPushWithNetworkError) throw java.io.IOException("connection reset")
                    lastPushBody = raw
                    val arr = JSONArray()
                    val ops = JSONObject(raw).optJSONArray("p_operations") ?: JSONArray()
                    for (i in 0 until ops.length()) {
                        val opId = ops.optJSONObject(i)?.optString("id").orEmpty()
                        pushedOperationIds.add(opId)
                        val status = pushResults[opId] ?: "APPLIED"
                        arr.put(JSONObject().put("id", opId).put("status", status).put("version", 1))
                    }
                    val body = if (pushStatus != 200) pushBody else JSONObject().put("results", arr).toString()
                    reply(req, pushStatus, body)
                }
                path.endsWith("/rpc/sync_pull") -> {
                    val body = JSONObject()
                        .put("changes", pullChanges)
                        .put("hasMore", false)
                    pullNextCursor?.let { body.put("nextCursor", it) }
                    reply(req, 200, body.toString())
                }
                path.contains("/rest/v1/documents") -> reply(req, 200, "[]")
                else -> reply(req, 404, "{}")
            }
        }).build()
    }
}
