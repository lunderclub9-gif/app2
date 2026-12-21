package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.StockItemEntity
import com.example.data.repository.CompanyGuardRepository
import com.example.util.Formatters
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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

        // Mauvais mot de passe refusé
        assertTrue(repo.login("karim@atlas.dz", "wrongpass").isFailure)
        // Bon mot de passe accepté
        assertTrue(repo.login("karim@atlas.dz", "SecretPassword1").isSuccess)

        // Stock atomique : refus sortie > disponible
        val itemId = Formatters.newUuid()
        repo.saveStockItem(
            StockItemEntity(itemId, company.id, "Câble 10m", "CBL-10", "Atelier", "unité", 4.0, 2.0),
            user.fullName,
            true
        )
        val tooMuch = repo.recordStockMovement(company.id, user.fullName, itemId, "SORTIE", 10.0, "Test")
        assertTrue(tooMuch.isFailure)

        val validOut = repo.recordStockMovement(company.id, user.fullName, itemId, "SORTIE", 2.0, "Livraison")
        assertTrue(validOut.isSuccess)
        assertEquals(2.0, validOut.getOrThrow().quantity, 0.001)

        // Corbeille réversible & restauration
        repo.moveToTrash(company.id, user.fullName, "STOCK", itemId, "Câble 10m")
        assertEquals(0, repo.observeStock(company.id).first().size)
        assertEquals(1, repo.observeDeletedStock(company.id).first().size)

        repo.restoreFromTrash(company.id, user.fullName, "STOCK", itemId, "Câble 10m")
        assertEquals(1, repo.observeStock(company.id).first().size)
    }
}
