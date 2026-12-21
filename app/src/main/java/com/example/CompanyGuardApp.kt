package com.example

import android.app.Application
import com.example.data.local.AppDatabase
import com.example.data.repository.CompanyGuardRepository
import com.example.util.LocalNotificationHelper

class CompanyGuardApp : Application() {
    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val repository: CompanyGuardRepository by lazy { CompanyGuardRepository(this, database) }

    override fun onCreate() {
        super.onCreate()
        LocalNotificationHelper.ensureChannel(this)
    }
}
