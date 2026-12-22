package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.repository.BackgroundSyncOutcome
import com.example.data.repository.CompanyGuardRepository
import com.example.security.SecurityManager
import com.example.util.LocalNotificationHelper
import com.example.util.ReminderAlarmScheduler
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderAndOfflinePolicyTest {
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
        SecurityManager.clearSession(context)
        context.getSharedPreferences("cg_reminder_schedule", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("cg_notif_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("cg_cloud_session", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun leadDays_defaultsAreCategorySpecific_andOverridable() {
        val vehicle = ReminderAlarmScheduler.leadDays(context, "VÉHICULE", "ATTENTION")
        val task = ReminderAlarmScheduler.leadDays(context, "TÂCHE", "ATTENTION")
        assertTrue(vehicle.contains(30L))
        assertFalse(task.contains(30L))
        assertTrue(task.contains(1L))

        ReminderAlarmScheduler.setLeadDays(context, "CONTRAT", listOf(60, 15, 3, 0))
        assertEquals(listOf(60L, 15L, 3L, 0L), ReminderAlarmScheduler.leadDays(context, "CONTRAT", "ATTENTION"))
    }

    @Test
    fun notificationPreferences_persistMuteSoundAndQuietHours() {
        LocalNotificationHelper.setMuted(context, true)
        LocalNotificationHelper.setSoundEnabled(context, false)
        LocalNotificationHelper.setQuietHours(context, true, 21, 6)
        assertTrue(LocalNotificationHelper.isMuted(context))
        assertFalse(LocalNotificationHelper.isSoundEnabled(context))
        assertTrue(LocalNotificationHelper.isQuietHoursEnabled(context))
        assertEquals(21 to 6, LocalNotificationHelper.quietHours(context))
    }

    @Test
    fun backgroundSync_withoutAuthenticatedSession_isSkipped() = runBlocking {
        val outcome = repo.runBackgroundSync()
        assertEquals(BackgroundSyncOutcome.Skipped, outcome)
    }

    @Test
    fun serverPairing_rejectsShortTokensBeforeAnyNetworkCall() = runBlocking {
        val outcome = repo.cloud.claimPairingToken("company-1", "too-short", "Pixel")
        assertFalse(outcome.connected)
        assertFalse(outcome.pendingApproval)
        assertTrue(outcome.message.contains("invalide", ignoreCase = true))
    }
}
