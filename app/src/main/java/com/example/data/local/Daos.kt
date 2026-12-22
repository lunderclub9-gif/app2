package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CompanyDao {
    @Query("SELECT * FROM companies ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<CompanyEntity>>

    @Query("SELECT * FROM companies WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CompanyEntity?

    @Query("SELECT COUNT(*) FROM companies")
    suspend fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(company: CompanyEntity)
}

@Dao
interface UserAccountDao {
    @Query("SELECT * FROM user_accounts WHERE companyId = :companyId ORDER BY createdAt ASC")
    fun observeByCompany(companyId: String): Flow<List<UserAccountEntity>>

    @Query("SELECT * FROM user_accounts WHERE LOWER(email) = LOWER(:email) LIMIT 1")
    suspend fun getByEmail(email: String): UserAccountEntity?

    @Query("SELECT * FROM user_accounts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): UserAccountEntity?

    @Query("SELECT COUNT(*) FROM user_accounts")
    suspend fun countAll(): Int

    @Query("SELECT * FROM user_accounts WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<UserAccountEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(user: UserAccountEntity)
}

@Dao
interface DeviceDao {
    @Query("SELECT * FROM connected_devices WHERE companyId = :companyId ORDER BY lastSeenAt DESC")
    fun observeByCompany(companyId: String): Flow<List<ConnectedDeviceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: ConnectedDeviceEntity)

    @Query("SELECT * FROM connected_devices WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<ConnectedDeviceEntity>

    @Query("UPDATE connected_devices SET approvalStatus = :status, isRevoked = :revoked WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, revoked: Boolean)
}

@Dao
interface EmployeeDao {
    @Query("SELECT * FROM employees WHERE companyId = :companyId AND isDeleted = 0 ORDER BY fullName ASC")
    fun observeActive(companyId: String): Flow<List<EmployeeEntity>>

    @Query("SELECT * FROM employees WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<EmployeeEntity>>

    @Query("SELECT * FROM employees WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<EmployeeEntity>

    @Query("SELECT * FROM employees WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EmployeeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EmployeeEntity)

    @Query("UPDATE employees SET isDeleted = 1, deletedAt = :now, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE employees SET isDeleted = 0, deletedAt = NULL, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, now: Long, syncState: String)

    @Query("DELETE FROM employees WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface VehicleDao {
    @Query("SELECT * FROM vehicles WHERE companyId = :companyId AND isDeleted = 0 ORDER BY brand ASC, model ASC")
    fun observeActive(companyId: String): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<VehicleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: VehicleEntity)

    @Query("UPDATE vehicles SET isDeleted = 1, deletedAt = :now, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE vehicles SET isDeleted = 0, deletedAt = NULL, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, now: Long, syncState: String)

    @Query("DELETE FROM vehicles WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface EquipmentDao {
    @Query("SELECT * FROM equipment WHERE companyId = :companyId AND isDeleted = 0 ORDER BY name ASC")
    fun observeActive(companyId: String): Flow<List<EquipmentEntity>>

    @Query("SELECT * FROM equipment WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<EquipmentEntity>>

    @Query("SELECT * FROM equipment WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<EquipmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EquipmentEntity)

    @Query("UPDATE equipment SET isDeleted = 1, deletedAt = :now, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE equipment SET isDeleted = 0, deletedAt = NULL, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, now: Long, syncState: String)

    @Query("DELETE FROM equipment WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface ContractDao {
    @Query("SELECT * FROM contracts WHERE companyId = :companyId AND isDeleted = 0 ORDER BY endDateAt ASC")
    fun observeActive(companyId: String): Flow<List<ContractEntity>>

    @Query("SELECT * FROM contracts WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<ContractEntity>>

    @Query("SELECT * FROM contracts WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<ContractEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ContractEntity)

    @Query("UPDATE contracts SET isDeleted = 1, deletedAt = :now, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE contracts SET isDeleted = 0, deletedAt = NULL, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, now: Long, syncState: String)

    @Query("DELETE FROM contracts WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM doc_attachments WHERE companyId = :companyId AND isDeleted = 0 ORDER BY createdAt DESC")
    fun observeActive(companyId: String): Flow<List<DocAttachmentEntity>>

    @Query("SELECT * FROM doc_attachments WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<DocAttachmentEntity>>

    @Query("SELECT * FROM doc_attachments WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<DocAttachmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DocAttachmentEntity)

    @Query("UPDATE doc_attachments SET isDeleted = 1, deletedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE doc_attachments SET isDeleted = 0, deletedAt = NULL, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, syncState: String)

    @Query("DELETE FROM doc_attachments WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE companyId = :companyId AND isDeleted = 0 ORDER BY CASE status WHEN 'EN COURS' THEN 0 WHEN 'À FAIRE' THEN 1 ELSE 2 END, dueDateAt ASC")
    fun observeActive(companyId: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<TaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TaskEntity)

    @Query("UPDATE tasks SET isDeleted = 1, deletedAt = :now, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE tasks SET isDeleted = 0, deletedAt = NULL, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, now: Long, syncState: String)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface AppointmentDao {
    @Query("SELECT * FROM appointments WHERE companyId = :companyId AND isDeleted = 0 ORDER BY startsAt ASC")
    fun observeActive(companyId: String): Flow<List<AppointmentEntity>>

    @Query("SELECT * FROM appointments WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<AppointmentEntity>>

    @Query("SELECT * FROM appointments WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<AppointmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AppointmentEntity)

    @Query("UPDATE appointments SET isDeleted = 1, deletedAt = :now, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE appointments SET isDeleted = 0, deletedAt = NULL, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, now: Long, syncState: String)

    @Query("DELETE FROM appointments WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface StockDao {
    @Query("SELECT * FROM stock_items WHERE companyId = :companyId AND isDeleted = 0 ORDER BY name ASC")
    fun observeActive(companyId: String): Flow<List<StockItemEntity>>

    @Query("SELECT * FROM stock_items WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<StockItemEntity>>

    @Query("SELECT * FROM stock_items WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<StockItemEntity>

    @Query("SELECT * FROM stock_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): StockItemEntity?

    @Query("SELECT * FROM stock_movements WHERE companyId = :companyId ORDER BY createdAt DESC LIMIT 100")
    fun observeMovements(companyId: String): Flow<List<StockMovementEntity>>

    @Query("SELECT * FROM stock_movements WHERE companyId = :companyId ORDER BY createdAt ASC")
    suspend fun getAllMovementsSnapshot(companyId: String): List<StockMovementEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(item: StockItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMovement(movement: StockMovementEntity)

    @Query("UPDATE stock_items SET isDeleted = 1, deletedAt = :now, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE stock_items SET isDeleted = 0, deletedAt = NULL, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, now: Long, syncState: String)

    @Query("DELETE FROM stock_items WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface InvoiceDao {
    @Query("SELECT * FROM invoices WHERE companyId = :companyId AND isDeleted = 0 ORDER BY issueDateAt DESC")
    fun observeActive(companyId: String): Flow<List<InvoiceEntity>>

    @Query("SELECT * FROM invoices WHERE companyId = :companyId AND isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeleted(companyId: String): Flow<List<InvoiceEntity>>

    @Query("SELECT * FROM invoices WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<InvoiceEntity>

    @Query("SELECT COUNT(*) FROM invoices WHERE companyId = :companyId")
    suspend fun countByCompany(companyId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(invoice: InvoiceEntity)

    @Query("UPDATE invoices SET isDeleted = 1, deletedAt = :now, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun softDelete(id: String, now: Long, syncState: String)

    @Query("UPDATE invoices SET isDeleted = 0, deletedAt = NULL, updatedAt = :now, version = version + 1, syncState = :syncState WHERE id = :id")
    suspend fun restore(id: String, now: Long, syncState: String)

    @Query("DELETE FROM invoices WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface ReminderStateDao {
    @Query("SELECT * FROM reminder_states WHERE companyId = :companyId")
    fun observeByCompany(companyId: String): Flow<List<ReminderStateEntity>>

    @Query("SELECT * FROM reminder_states WHERE companyId = :companyId")
    suspend fun getAllSnapshot(companyId: String): List<ReminderStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ReminderStateEntity)
}

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_outbox WHERE companyId = :companyId ORDER BY createdAt DESC LIMIT 120")
    fun observeOutbox(companyId: String): Flow<List<SyncOutboxEntity>>

    @Query("SELECT * FROM sync_outbox WHERE companyId = :companyId AND status = 'EN_ATTENTE' ORDER BY createdAt ASC, rowid ASC")
    suspend fun getPendingOutbox(companyId: String): List<SyncOutboxEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOutbox(entry: SyncOutboxEntity)

    @Update
    suspend fun updateOutbox(entry: SyncOutboxEntity)

    @Query("SELECT * FROM sync_outbox WHERE companyId = :companyId ORDER BY createdAt ASC, rowid ASC")
    suspend fun getAllOutboxSnapshot(companyId: String): List<SyncOutboxEntity>

    @Query("SELECT * FROM sync_outbox WHERE companyId = :companyId AND entityType = :entityType AND entityId = :entityId ORDER BY createdAt DESC, rowid DESC LIMIT 1")
    suspend fun getLatestOutboxForEntity(companyId: String, entityType: String, entityId: String): SyncOutboxEntity?

    @Query("SELECT * FROM sync_outbox WHERE companyId = :companyId AND remoteConflictId = :conflictId LIMIT 1")
    suspend fun getOutboxForRemoteConflict(companyId: String, conflictId: String): SyncOutboxEntity?

    @Query("SELECT serverVersion FROM sync_server_versions WHERE companyId = :companyId AND entityType = :entityType AND entityId = :entityId LIMIT 1")
    suspend fun getServerVersion(companyId: String, entityType: String, entityId: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertServerVersion(version: SyncServerVersionEntity)

    @Query("SELECT * FROM sync_conflicts WHERE companyId = :companyId ORDER BY resolved ASC, detectedAt DESC")
    fun observeConflicts(companyId: String): Flow<List<SyncConflictEntity>>

    @Query("SELECT * FROM sync_conflicts WHERE companyId = :companyId")
    suspend fun getAllConflictsSnapshot(companyId: String): List<SyncConflictEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConflict(conflict: SyncConflictEntity)
}

@Dao
interface AuditDao {
    @Query("SELECT * FROM audit_logs WHERE companyId = :companyId ORDER BY createdAt DESC LIMIT 100")
    fun observeByCompany(companyId: String): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs WHERE companyId = :companyId ORDER BY createdAt ASC")
    suspend fun getAllSnapshot(companyId: String): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: AuditLogEntity)
}

@Dao
interface BackupDao {
    @Query("SELECT * FROM backup_records WHERE companyId = :companyId ORDER BY createdAt DESC LIMIT 40")
    fun observeByCompany(companyId: String): Flow<List<BackupRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: BackupRecordEntity)
}
