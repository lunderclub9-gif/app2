package com.example.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.CompanyGuardApp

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
            // La synchronisation réelle est pilotée par le dépôt ; ici on déclenche
            // uniquement si une session cloud valide est disponible.
            app.repository.runBackgroundSync()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}