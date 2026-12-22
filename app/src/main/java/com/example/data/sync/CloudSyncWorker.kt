package com.example.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.CompanyGuardApp
import com.example.data.repository.BackgroundSyncOutcome

/**
 * Tâche périodique WorkManager pour la synchronisation cloud hors application.
 * Respecte les contraintes réseau et la batterie. Ne promet pas un travail continu.
 */
class CloudSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? CompanyGuardApp ?: return Result.failure()
        return try {
            when (app.repository.runBackgroundSync()) {
                BackgroundSyncOutcome.Success, BackgroundSyncOutcome.Skipped -> Result.success()
                BackgroundSyncOutcome.Retry -> Result.retry()
                BackgroundSyncOutcome.Failure -> Result.failure()
            }
        } catch (e: Exception) {
            Result.retry()
        }
    }
}