package com.example

import android.app.Application
import android.util.Log
import androidx.work.Constraints
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.local.AppDatabase
import com.example.data.repository.CompanyGuardRepository
import com.example.data.sync.CloudSyncWorker
import com.example.util.LocalNotificationHelper
import com.example.util.ReminderAlarmScheduler
import java.util.concurrent.TimeUnit

class CompanyGuardApp : Application(), Configuration.Provider {
    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val repository: CompanyGuardRepository by lazy { CompanyGuardRepository(this, database) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(Log.INFO)
            .build()

    override fun onCreate() {
        super.onCreate()
        LocalNotificationHelper.ensureChannel(this)
        ReminderAlarmScheduler.rescheduleAll(this)
        scheduleBackgroundSync()
    }

    private fun scheduleBackgroundSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<CloudSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "revetement_cloud_sync",
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
