package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.EmployeeEntity
import com.example.data.local.StockItemEntity
import com.example.data.repository.CompanyGuardRepository
import com.example.security.SecurityManager
import com.example.util.Formatters
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun register_login_stockMovement_and_trashRestore_workOffline() = runBlocking {
        val reg = repo.registerOwnerWorkspace(
            companyName = "Atlas Test SARL",
            sector = "Logistique",
            ownerName = "Karim Test",
            email = "karim@atlas.dz",
            password = "SecretPassword1",
            currency = "DZD",
            loadStarterData = false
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
    fun fullBackup_preview_tamperDetection_and_restore_work() = runBlocking {
        val (user, company) = repo.registerOwnerWorkspace(
            "Backup SARL", "IT", "Nadia", "nadia@backup.dz", "Pass1234", "DZD", false
        ).getOrThrow()

        val empId = Formatters.newUuid()
        repo.saveEmployee(
            EmployeeEntity(empId, company.id, "Sami Boudiaf", "Ingénieur", "Technique", "0550000000", "sami@backup.dz"),
            user.fullName,
            true
        )

        val backup = repo.createEncryptedBackup(company.id, user.fullName).getOrThrow()
        assertTrue(repo.verifyBackupIntegrity(backup))

        val preview = repo.previewBackup(backup).getOrThrow()
        assertEquals(1, preview.employeesCount)
        assertTrue(preview.integrityValid)

        // Suppression puis restauration complète
        repo.permanentlyDelete(company.id, user.fullName, "EMPLOYÉ", empId, "Sami Boudiaf")
        assertEquals(0, repo.observeEmployees(company.id).first().size)

        val restored = repo.restoreBackup(backup, user.fullName).getOrThrow()
        assertEquals(1, restored)
        assertEquals("Sami Boudiaf", repo.observeEmployees(company.id).first().first().fullName)

        // Détection d'altération SHA-256
        File(backup.filePath).appendText("TAMPER")
        assertFalse(repo.verifyBackupIntegrity(backup))
        assertTrue(repo.previewBackup(backup).isFailure)
    }

    @Test
    fun pairingToken_enforcesExpiry_singleUse_and_rolePermissions() {
        val (token, exp) = SecurityManager.generateOneTimePairingToken()
        val session = SecurityManager.PairingTokenState(token, exp, "cmp-1")

        // Expiré
        assertTrue(SecurityManager.validatePairingToken(session, token, exp + 1).isFailure)
        // Mauvais jeton
        assertTrue(SecurityManager.validatePairingToken(session, "wrong-token", exp - 1000).isFailure)
        // Valide puis consommé (usage unique)
        val consumed = SecurityManager.validatePairingToken(session, token, exp - 1000).getOrThrow()
        assertTrue(consumed.consumed)
        assertTrue(SecurityManager.validatePairingToken(consumed, token, exp - 500).isFailure)

        // Permissions rôles
        assertTrue(SecurityManager.RolePermissions.canManageDevices("PROPRIÉTAIRE"))
        assertTrue(SecurityManager.RolePermissions.canRestoreBackup("ADMIN"))
        assertFalse(SecurityManager.RolePermissions.canPermanentlyDelete("GESTIONNAIRE"))
        assertFalse(SecurityManager.RolePermissions.canWriteBusinessRecords("LECTEUR"))
    }
}
