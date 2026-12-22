package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CompanyEntity::class,
        UserAccountEntity::class,
        ConnectedDeviceEntity::class,
        EmployeeEntity::class,
        VehicleEntity::class,
        EquipmentEntity::class,
        ContractEntity::class,
        DocAttachmentEntity::class,
        TaskEntity::class,
        AppointmentEntity::class,
        StockItemEntity::class,
        StockMovementEntity::class,
        InvoiceEntity::class,
        ReminderStateEntity::class,
        SyncOutboxEntity::class,
        SyncConflictEntity::class,
        SyncServerVersionEntity::class,
        AuditLogEntity::class,
        BackupRecordEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun companyDao(): CompanyDao
    abstract fun userAccountDao(): UserAccountDao
    abstract fun deviceDao(): DeviceDao
    abstract fun employeeDao(): EmployeeDao
    abstract fun vehicleDao(): VehicleDao
    abstract fun equipmentDao(): EquipmentDao
    abstract fun contractDao(): ContractDao
    abstract fun documentDao(): DocumentDao
    abstract fun taskDao(): TaskDao
    abstract fun appointmentDao(): AppointmentDao
    abstract fun stockDao(): StockDao
    abstract fun invoiceDao(): InvoiceDao
    abstract fun reminderStateDao(): ReminderStateDao
    abstract fun syncDao(): SyncDao
    abstract fun auditDao(): AuditDao
    abstract fun backupDao(): BackupDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE backup_records ADD COLUMN formatVersion INTEGER NOT NULL DEFAULT 2"
                )
                db.execSQL(
                    "ALTER TABLE backup_records ADD COLUMN encryptionMode TEXT NOT NULL DEFAULT 'LEGACY_KEYSTORE'"
                )
                db.execSQL(
                    "ALTER TABLE backup_records ADD COLUMN kdfInfo TEXT NOT NULL DEFAULT 'Android Keystore AES-GCM (non portable)'"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_outbox ADD COLUMN baseVersion INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sync_outbox ADD COLUMN remoteConflictId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sync_conflicts ADD COLUMN remoteConflictId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sync_conflicts ADD COLUMN operation TEXT NOT NULL DEFAULT 'UPDATE'")
                db.execSQL("ALTER TABLE sync_conflicts ADD COLUMN serverVersion INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sync_conflicts ADD COLUMN localPayloadJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("ALTER TABLE sync_conflicts ADD COLUMN serverPayloadJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS sync_server_versions (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        entityType TEXT NOT NULL,
                        entityId TEXT NOT NULL,
                        serverVersion INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sync_server_versions_companyId ON sync_server_versions(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sync_server_versions_entityType_entityId ON sync_server_versions(entityType, entityId)")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "company_guard_v2.db"
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
