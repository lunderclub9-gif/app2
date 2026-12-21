package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.CompanyGuardRepository
import com.example.security.SecurityManager
import com.example.util.Formatters
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompanyGuardRobolectricTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: CompanyGuardRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = CompanyGuardRepository(context, db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun appName_isCompanyGuard() {
        assertEquals("COMPANY GUARD", context.getString(R.string.app_name))
    }

    @Test
    fun crud_allBusinessModules_and_pendingOutbox_workOffline() = runBlocking {
        val (user, company) = repo.registerOwnerWorkspace(
            "CRUD Atlas SARL", "Industrie", "Amine", "amine@crud.dz", "StrongPass!2026", "DZD"
        ).getOrThrow()

        // Employé
        val empId = Formatters.newUuid()
        repo.saveEmployee(EmployeeEntity(empId, company.id, "Nabil K.", "Chef de site", "Opérations"), user.fullName, true)
        repo.saveEmployee(db.employeeDao().getById(empId)!!.copy(phone = "0551112233"), user.fullName, false)
        assertEquals("0551112233", repo.observeEmployees(company.id).first().first().phone)
        assertEquals(2, repo.observeEmployees(company.id).first().first().version)

        // Véhicule
        val vehId = Formatters.newUuid()
        repo.saveVehicle(VehicleEntity(vehId, company.id, "00123-124-16", "Toyota", "Hilux"), user.fullName, true)
        assertEquals(1, repo.observeVehicles(company.id).first().size)

        // Équipement
        val eqId = Formatters.newUuid()
        repo.saveEquipment(EquipmentEntity(eqId, company.id, "Groupe 40kVA", "Énergie", "SN-40"), user.fullName, true)
        assertEquals(1, repo.observeEquipment(company.id).first().size)

        // Contrat
        val ctrId = Formatters.newUuid()
        repo.saveContract(ContractEntity(ctrId, company.id, "Maintenance Nord", "SPA Nord", "CLIENT"), user.fullName, true)
        assertEquals(1, repo.observeContracts(company.id).first().size)

        // Tâche
        val taskId = Formatters.newUuid()
        repo.saveTask(TaskEntity(taskId, company.id, "Vérifier extincteurs", priority = "HAUTE"), user.fullName, true)
        assertEquals(1, repo.observeTasks(company.id).first().size)

        // Rendez-vous
        val apptId = Formatters.newUuid()
        repo.saveAppointment(AppointmentEntity(apptId, company.id, "Réunion direction", startsAt = System.currentTimeMillis() + 3600_000L), user.fullName, true)
        assertEquals(1, repo.observeAppointments(company.id).first().size)

        // Stock + mouvement
        val stkId = Formatters.newUuid()
        repo.saveStockItem(StockItemEntity(stkId, company.id, "Gants EPI", "EPI-1", quantity = 10.0), user.fullName, true)
        assertTrue(repo.recordStockMovement(company.id, user.fullName, stkId, "SORTIE", 3.0, "Chantier").isSuccess)
        assertEquals(7.0, repo.observeStock(company.id).first().first().quantity, 0.001)

        // Facture
        val invId = Formatters.newUuid()
        repo.saveInvoice(
            InvoiceEntity(invId, company.id, "FA-2026-0001", "SPA Nord", "Prestation", 10000.0, 0.0, 19.0, 1900.0, 11900.0),
            user.fullName, true
        )
        assertEquals(1, repo.observeInvoices(company.id).first().size)

        // Outbox & clés d'idempotence uniques
        val outbox = db.syncDao().getAllOutboxSnapshot(company.id)
        assertTrue(outbox.size >= 9)
        assertEquals(outbox.size, outbox.map { it.idempotencyKey }.toSet().size)
        assertTrue(outbox.all { it.status == "EN_ATTENTE" })

        // Passage mode CENTRAL_LINKED => PENDING_SYNC
        repo.updateCompanySettings(company.copy(workspaceMode = "CENTRAL_LINKED"), user.fullName)
        repo.saveEmployee(EmployeeEntity(Formatters.newUuid(), company.id, "Farid Z.", "Technicien", "Technique"), user.fullName, true)
        assertTrue(repo.observeEmployees(company.id).first().any { it.syncState == SyncStates.PENDING_SYNC })
    }

    @Test
    fun concurrentStockMovements_stayAtomicAndNonNegative() = runBlocking {
        val (user, company) = repo.registerOwnerWorkspace(
            "Stock Concurrent SARL", "Logistique", "Sara", "sara@stock.dz", "PassStock!2026", "DZD"
        ).getOrThrow()

        val itemId = Formatters.newUuid()
        repo.saveStockItem(StockItemEntity(itemId, company.id, "Pièce X", "PX-1", quantity = 10.0), user.fullName, true)

        val results = (1..8).map { idx ->
            async {
                repo.recordStockMovement(company.id, user.fullName, itemId, "SORTIE", 2.0, "Sortie $idx")
            }
        }.awaitAll()

        val successes = results.count { it.isSuccess }
        val failures = results.count { it.isFailure }
        assertEquals(5, successes)
        assertEquals(3, failures)

        val finalItem = db.stockDao().getById(itemId)!!
        assertEquals(0.0, finalItem.quantity, 0.001)
        assertEquals(5, db.stockDao().getAllMovementsSnapshot(company.id).size)
    }

    @Test
    fun register_login_stockMovement_and_trashRestore_workOffline() = runBlocking {
        val reg = repo.registerOwnerWorkspace(
            companyName = "Atlas Test SARL",
            sector = "Logistique",
            ownerName = "Karim Test",
            email = "karim@atlas.dz",
            password = "SecretPassword1",
            currency = "DZD"
        )
        assertTrue(reg.isSuccess)
        val (user, company) = reg.getOrThrow()

        assertTrue(repo.login("karim@atlas.dz", "wrongpass").isFailure)
        assertTrue(repo.login("karim@atlas.dz", "SecretPassword1").isSuccess)

        val itemId = Formatters.newUuid()
        repo.saveStockItem(
            StockItemEntity(itemId, company.id, "Câble 10m", "CBL-10", "Atelier", "unité", 4.0, 2.0),
            user.fullName,
            true
        )
        assertTrue(repo.recordStockMovement(company.id, user.fullName, itemId, "SORTIE", 10.0, "Test").isFailure)

        val validOut = repo.recordStockMovement(company.id, user.fullName, itemId, "SORTIE", 2.0, "Livraison")
        assertTrue(validOut.isSuccess)
        assertEquals(2.0, validOut.getOrThrow().quantity, 0.001)

        repo.moveToTrash(company.id, user.fullName, "STOCK", itemId, "Câble 10m")
        assertEquals(0, repo.observeStock(company.id).first().size)
        assertEquals(1, repo.observeDeletedStock(company.id).first().size)

        repo.restoreFromTrash(company.id, user.fullName, "STOCK", itemId, "Câble 10m")
        assertEquals(1, repo.observeStock(company.id).first().size)
    }

    @Test
    fun portableBackup_restoresOnFreshDatabase_withAttachments_andRejectsWrongPasswordOrTamper() = runBlocking {
        val (user, company) = repo.registerOwnerWorkspace(
            "Portable SARL", "IT", "Nadia", "nadia@portable.dz", "Pass1234!", "DZD"
        ).getOrThrow()

        val empId = Formatters.newUuid()
        repo.saveEmployee(
            EmployeeEntity(empId, company.id, "Sami Boudiaf", "Ingénieur", "Technique", "0550000000", "sami@portable.dz"),
            user.fullName,
            true
        )
        // Ajouter un document avec vrai fichier local
        val docDir = File(context.filesDir, "documents/${company.id}").apply { mkdirs() }
        val docBytes = "%PDF-1.7\nContrat test portable\n%%EOF".toByteArray(Charsets.UTF_8)
        val docId = Formatters.newUuid()
        val docFile = File(docDir, "${docId}_contrat.pdf").apply { writeBytes(docBytes) }
        val docHash = SecurityManager.sha256Hex(docBytes)
        db.documentDao().upsert(
            DocAttachmentEntity(
                id = docId, companyId = company.id, title = "Contrat Alpha",
                fileName = "contrat.pdf", fileType = "PDF", sizeBytes = docBytes.size.toLong(),
                localPath = docFile.absolutePath, sha256Hash = docHash
            )
        )
        repo.markReminderRead(company.id, "contract:alpha", true)

        val backupPass = "BackupSecret#2026"
        val backup = repo.createPortableBackup(company.id, user.fullName, backupPass.toCharArray()).getOrThrow()
        assertEquals(3, backup.formatVersion)
        assertEquals("PORTABLE_AES256GCM", backup.encryptionMode)

        // Intégrité fichier OK
        val intCheck = repo.checkBackupFileIntegrity(backup)
        assertTrue(intCheck.fileExists)
        assertTrue(intCheck.sha256Matches)

        // Mauvais mot de passe rejeté
        assertTrue(repo.previewPortableBackup(backup, "WrongPassword!".toCharArray()).isFailure)

        // Prévisualisation avec bon mot de passe
        val preview = repo.previewPortableBackup(backup, backupPass.toCharArray()).getOrThrow()
        assertTrue(preview.fileIntegrityValid)
        assertTrue(preview.authenticityValid)
        assertEquals(1, preview.employeesCount)
        assertEquals(1, preview.documentsCount)
        assertEquals(1, preview.attachmentsIncludedCount)
        assertTrue(preview.outboxCount >= 1)

        // Supprimer le fichier local original pour simuler une réinstallation / nouvel appareil
        docFile.delete()
        assertTrue(repo.verifyDocumentIntegrity(db.documentDao().getAllSnapshot(company.id).first()).isFailure)

        // Restauration dans une BASE VIERGE #2 (simulation autre appareil / réinstallation)
        val freshDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val freshRepo = CompanyGuardRepository(context, freshDb)
            val portableRecord = backup.copy(sha256Checksum = "") // autre appareil ne connaît pas la table backup_records
            val restored = freshRepo.restorePortableBackup(
                portableRecord, backupPass.toCharArray(), "Restaurateur"
            ).getOrThrow()
            assertEquals(2, restored) // 1 employé + 1 document

            val restoredCompany = freshRepo.getCompanyById(company.id)!!
            assertEquals("Portable SARL", restoredCompany.name)
            assertEquals("Sami Boudiaf", freshRepo.observeEmployees(company.id).first().first().fullName)
            assertEquals(1, freshDb.reminderStateDao().getAllSnapshot(company.id).size)
            assertTrue(freshDb.syncDao().getAllOutboxSnapshot(company.id).isNotEmpty())

            // Vérification SHA-256 de la pièce jointe restaurée
            val restoredDoc = freshRepo.observeDocuments(company.id).first().first()
            assertTrue(File(restoredDoc.localPath).exists())
            assertTrue(freshRepo.verifyDocumentIntegrity(restoredDoc).getOrThrow())
        } finally {
            freshDb.close()
        }

        // Falsification de l'en-tête AAD / ciphertext détectée même sans checksum SHA-256
        val envJson = JSONObject(File(backup.filePath).readText(Charsets.UTF_8))
        envJson.put("companyId", "tampered-company-id")
        val tamperedFile = File(context.cacheDir, "tampered.cgbak").apply { writeText(envJson.toString()) }
        val tamperedRec = backup.copy(filePath = tamperedFile.absolutePath, sha256Checksum = "")
        assertTrue(repo.restorePortableBackup(tamperedRec, backupPass.toCharArray(), user.fullName).isFailure)

        // Fichier tronqué / corrompu rejeté sans altérer les données existantes
        val existingCountBefore = repo.observeEmployees(company.id).first().size
        val truncatedFile = File(context.cacheDir, "truncated.cgbak").apply { writeText("{corrupt") }
        val truncatedRec = backup.copy(filePath = truncatedFile.absolutePath, sha256Checksum = "")
        assertTrue(repo.restorePortableBackup(truncatedRec, backupPass.toCharArray(), user.fullName).isFailure)
        assertEquals(existingCountBefore, repo.observeEmployees(company.id).first().size)

        // Altération SHA-256 détectée
        File(backup.filePath).appendText("TAMPER")
        assertFalse(repo.verifyBackupIntegrity(backup))
        assertTrue(repo.previewPortableBackup(backup, backupPass.toCharArray()).isFailure)

        tamperedFile.delete()
        truncatedFile.delete()
        Unit
    }

    @Test
    fun attachmentIntegrity_detectsMissingAndModifiedFiles() = runBlocking {
        val (_, company) = repo.registerOwnerWorkspace(
            "Doc Check SARL", "Conseil", "Ali", "ali@doc.dz", "PassDoc!2026", "DZD"
        ).getOrThrow()

        val original = "%PDF-1.5\nOriginal".toByteArray(Charsets.UTF_8)
        val file = File(context.cacheDir, "check_doc.pdf").apply { writeBytes(original) }
        val doc = DocAttachmentEntity(
            id = Formatters.newUuid(), companyId = company.id, title = "Attestation",
            fileName = "check_doc.pdf", fileType = "PDF", sizeBytes = original.size.toLong(),
            localPath = file.absolutePath, sha256Hash = SecurityManager.sha256Hex(original)
        )
        assertTrue(repo.verifyDocumentIntegrity(doc).getOrThrow())

        // Modification d'un octet
        file.writeBytes("%PDF-1.5\nModifie!".toByteArray(Charsets.UTF_8))
        assertFalse(repo.verifyDocumentIntegrity(doc).getOrThrow())

        // Fichier manquant
        file.delete()
        assertTrue(repo.verifyDocumentIntegrity(doc).isFailure)
    }

    @Test
    fun pairingToken_enforcesExpiry_revocation_singleUse_and_rolePermissions() {
        val (token, exp) = SecurityManager.generateOneTimePairingToken()
        val session = SecurityManager.PairingTokenState(token, exp, "cmp-1")

        // Expiré
        assertTrue(SecurityManager.validatePairingToken(session, token, exp + 1).isFailure)
        // Mauvais jeton
        assertTrue(SecurityManager.validatePairingToken(session, "wrong-token", exp - 1000).isFailure)
        // Révoqué
        val revoked = session.copy(revoked = true)
        assertTrue(SecurityManager.validatePairingToken(revoked, token, exp - 1000).isFailure)
        // Valide puis consommé (usage unique)
        val consumed = SecurityManager.validatePairingToken(session, token, exp - 1000).getOrThrow()
        assertTrue(consumed.consumed)
        assertTrue(SecurityManager.validatePairingToken(consumed, token, exp - 500).isFailure)
        assertNotEquals(token, consumed.tokenHashSha256())

        // Permissions rôles complètes
        assertTrue(SecurityManager.RolePermissions.canManageDevices("PROPRIÉTAIRE"))
        assertTrue(SecurityManager.RolePermissions.canRestoreBackup("ADMIN"))
        assertTrue(SecurityManager.RolePermissions.canEditServerSettings("ADMIN"))
        assertFalse(SecurityManager.RolePermissions.canManageDevices("GESTIONNAIRE"))
        assertFalse(SecurityManager.RolePermissions.canPermanentlyDelete("GESTIONNAIRE"))
        assertTrue(SecurityManager.RolePermissions.canWriteBusinessRecords("GESTIONNAIRE"))
        assertFalse(SecurityManager.RolePermissions.canWriteBusinessRecords("LECTEUR"))
    }

    @Test
    fun registerWorkspace_startsCompletelyEmpty_andRejectsShortPassword() = runBlocking {
        // Mot de passe < 8 caractères rejeté
        val weak = repo.registerOwnerWorkspace(
            "Test Vide SARL", "Services", "Yacine", "yacine@vide.dz", "1234567", "DZD"
        )
        assertTrue(weak.isFailure)

        // Compte valide -> espace 100 % vierge (aucune donnée de démo ni faux conflit)
        val (_, company) = repo.registerOwnerWorkspace(
            "Test Vide SARL", "Services", "Yacine", "yacine@vide.dz", "StrongPass8", "DZD"
        ).getOrThrow()

        assertEquals(0, repo.observeEmployees(company.id).first().size)
        assertEquals(0, repo.observeVehicles(company.id).first().size)
        assertEquals(0, repo.observeEquipment(company.id).first().size)
        assertEquals(0, repo.observeContracts(company.id).first().size)
        assertEquals(0, repo.observeDocuments(company.id).first().size)
        assertEquals(0, repo.observeTasks(company.id).first().size)
        assertEquals(0, repo.observeAppointments(company.id).first().size)
        assertEquals(0, repo.observeStock(company.id).first().size)
        assertEquals(0, repo.observeInvoices(company.id).first().size)
        assertEquals(0, repo.observeConflicts(company.id).first().size)
    }

    @Test
    fun csvEscape_neutralizesFormulaInjection_andQuotesCorrectly() {
        assertEquals("\"'=SUM(A1:A2)\"", Formatters.csvEscape("=SUM(A1:A2)"))
        assertEquals("\"'+123\"", Formatters.csvEscape("+123"))
        assertEquals("\"'-123\"", Formatters.csvEscape("-123"))
        assertEquals("\"'@malicious\"", Formatters.csvEscape("@malicious"))
        assertEquals("\"\"\"quoted\"\",val\"", Formatters.csvEscape("\"quoted\",val"))
        assertEquals("\"Simple Text\"", Formatters.csvEscape("Simple Text"))
        assertEquals("\"'=cmd|' /C calc'!A0\"", Formatters.csvEscape("=cmd|' /C calc'!A0"))
    }
}
