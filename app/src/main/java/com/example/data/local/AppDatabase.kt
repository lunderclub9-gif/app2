package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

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
        AuditLogEntity::class,
        BackupRecordEntity::class
    ],
    version = 1,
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
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
