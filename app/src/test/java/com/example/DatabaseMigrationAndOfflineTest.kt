package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.EmployeeEntity
import com.example.data.repository.CompanyGuardRepository
import com.example.security.SecurityManager
import com.example.util.Formatters
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationAndOfflineTest {

    @Test
    fun migration1To2_preservesExistingBackupRecords() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "cg_migration_test_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)

        // Crée un schéma backup_records v1 minimal
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS backup_records (
                            id TEXT NOT NULL PRIMARY KEY,
                            companyId TEXT NOT NULL,
                            fileName TEXT NOT NULL,
                            filePath TEXT NOT NULL,
                            recordCount INTEGER NOT NULL,
                            sizeBytes INTEGER NOT NULL,
                            sha256Checksum TEXT NOT NULL,
                            encrypted INTEGER NOT NULL,
                            verified INTEGER NOT NULL,
                            createdAt INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO backup_records VALUES
                        ('bk-1', 'cmp-1', 'old.cgbak', '/tmp/old.cgbak', 12, 2048, 'abc123', 1, 1, 1700000000000)
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val rawDb = helper.writableDatabase
        try {
            AppDatabase.MIGRATION_1_2.migrate(rawDb)
            val cursor = rawDb.query("SELECT id, fileName, recordCount, formatVersion, encryptionMode, kdfInfo FROM backup_records WHERE id = 'bk-1'")
            try {
                assertTrue(cursor.moveToFirst())
                assertEquals("old.cgbak", cursor.getString(1))
                assertEquals(12, cursor.getInt(2))
                assertEquals(2, cursor.getInt(3))
                assertEquals("LEGACY_KEYSTORE", cursor.getString(4))
                assertTrue(cursor.getString(5).contains("Keystore"))
            } finally {
                cursor.close()
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migration2To3_addsDurableSyncContractColumns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "cg_sync_migration_test_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE sync_outbox (id TEXT NOT NULL PRIMARY KEY, companyId TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL, operation TEXT NOT NULL, payloadJson TEXT NOT NULL, idempotencyKey TEXT NOT NULL, status TEXT NOT NULL, attempts INTEGER NOT NULL, lastError TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE sync_conflicts (id TEXT NOT NULL PRIMARY KEY, companyId TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL, recordTitle TEXT NOT NULL, localSummary TEXT NOT NULL, serverSummary TEXT NOT NULL, resolved INTEGER NOT NULL, resolution TEXT NOT NULL, detectedAt INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO sync_outbox VALUES ('op-1','co-1','VEHICLE','v-1','UPDATE','{}','idem-1','EN_ATTENTE',0,'',1)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val rawDb = helper.writableDatabase
        try {
            AppDatabase.MIGRATION_2_3.migrate(rawDb)
            val cursor = rawDb.query("SELECT baseVersion, remoteConflictId FROM sync_outbox WHERE id = 'op-1'")
            try {
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
                assertEquals("", cursor.getString(1))
            } finally { cursor.close() }
            val table = rawDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='sync_server_versions'")
            try { assertTrue(table.moveToFirst()) } finally { table.close() }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun offlineRestart_persistsDataAndRehashesLegacyAccount() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "cg_offline_restart_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)

        // Session 1 : création, ajout employé, fermeture DB
        val db1 = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()
        val repo1 = CompanyGuardRepository(context, db1)
        val (user, company) = repo1.registerOwnerWorkspace(
            "Persistance SARL", "Transport", "Hakim", "hakim@persist.dz", "Persist#2026", "DZD"
        ).getOrThrow()

        // Force un hash legacy 100k pour vérifier la mise à niveau automatique à la reconnexion
        val legacyHash = SecurityManager.hashPassword(
            "Persist#2026".toCharArray(),
            existingSalt = ByteArray(16) { (it + 3).toByte() },
            iterations = SecurityManager.LEGACY_PBKDF2_ITERATIONS
        )
        db1.userAccountDao().upsert(user.copy(passwordHash = legacyHash.hashBase64, passwordSalt = legacyHash.saltBase64))
        val employeeId = Formatters.newUuid()
        repo1.saveEmployee(EmployeeEntity(employeeId, company.id, "Mourad A.", "Chauffeur", "Flotte"), user.fullName, true)
        db1.syncDao().upsertConflict(
            com.example.data.local.SyncConflictEntity(
                id = "local-conflict-1",
                companyId = company.id,
                entityType = "EMPLOYEE",
                entityId = employeeId,
                recordTitle = "Mourad A.",
                localSummary = "payload local",
                serverSummary = "payload serveur",
                remoteConflictId = "remote-conflict-1",
                operation = "UPDATE",
                serverVersion = 7,
                localPayloadJson = """{"fullName":"Mourad A.","version":2}""",
                serverPayloadJson = """{"fullName":"Mourad A.","version":7}"""
            )
        )
        db1.close()

        // Session 2 : réouverture à froid
        val db2 = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()
        try {
            val repo2 = CompanyGuardRepository(context, db2)
            val saved = repo2.restoreSavedSession()
            assertEquals(user.id, saved?.first)
            assertEquals(company.id, saved?.second)
            assertEquals("Mourad A.", repo2.observeEmployees(company.id).first().first().fullName)
            val persistedConflict = db2.syncDao().getAllConflictsSnapshot(company.id).single()
            assertEquals("remote-conflict-1", persistedConflict.remoteConflictId)
            assertEquals(7, persistedConflict.serverVersion)
            assertTrue(persistedConflict.localPayloadJson.contains("Mourad A."))
            assertTrue(persistedConflict.serverPayloadJson.contains("version"))

            val employee = db2.employeeDao().getAllSnapshot(company.id).first { it.fullName == "Mourad A." }
            val firstQueued = db2.syncDao().getLatestOutboxForEntity(company.id, "EMPLOYEE", employee.id)
                ?: throw AssertionError("Expected initial CREATE outbox operation")
            db2.syncDao().insertOutbox(firstQueued.copy(status = "CONFLIT", remoteConflictId = "remote-conflict-1"))
            db2.syncDao().upsertServerVersion(
                com.example.data.local.SyncServerVersionEntity(
                    id = "${company.id}:EMPLOYEE:${employee.id}",
                    companyId = company.id,
                    entityType = "EMPLOYEE",
                    entityId = employee.id,
                    serverVersion = 7
                )
            )
            Thread.sleep(5) // Keep the two persisted outbox timestamps strictly ordered.
            repo2.saveEmployee(employee.copy(jobTitle = "Responsable"), user.fullName, false)
            val queued = db2.syncDao().getAllOutboxSnapshot(company.id)
                .filter { it.entityId == employee.id }
                .sortedBy { it.createdAt }
            assertEquals(2, queued.size)
            assertEquals(0, queued[0].baseVersion)
            assertEquals(7, queued[1].baseVersion)

            val loggedIn = repo2.login("hakim@persist.dz", "Persist#2026").getOrThrow().first
            assertFalse(SecurityManager.needsPasswordRehash(loggedIn.passwordSalt))
            assertTrue(loggedIn.passwordSalt.startsWith("v2$210000$"))
        } finally {
            db2.close()
            context.deleteDatabase(dbName)
            SecurityManager.clearSession(context)
        }
    }
}
