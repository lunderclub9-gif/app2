package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.DerivedReminder
import com.example.util.LocalNotificationHelper
import com.example.util.ReminderActionReceiver
import com.example.util.ReminderAlarmScheduler
import com.example.util.ReminderAlarmReceiver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Tests de livraison réelle des notifications (NotificationManager Robolectric),
 * d'exécution des receivers, de report et de restauration après redémarrage.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotificationDeliveryTest {
    private lateinit var app: Application
    private lateinit var nm: NotificationManager

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        listOf("cg_notif_prefs", "cg_reminder_schedule").forEach {
            app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        nm.cancelAll()
        LocalNotificationHelper.ensureChannel(app)
    }

    @After
    fun tearDown() {
        nm.cancelAll()
    }

    private fun reminder(id: String, dueAt: Long, category: String = "TÂCHE", severity: String = "ATTENTION") =
        DerivedReminder(
            id = id,
            title = "Vérifier chantier $id",
            subtitle = "Rue des Oliviers",
            category = category,
            dueAt = dueAt,
            severity = severity
        )

    @Test
    fun urgentReminder_postsNotificationWithSnoozeAndReadActions() {
        val ok = LocalNotificationHelper.showReminder(
            app, 1001, "Échéance aujourd'hui", "Contrat à renouveler",
            severity = "URGENT", reminderId = "TÂCHE:task-1"
        )
        assertTrue(ok)
        val posted = shadowOf(nm).allNotifications
        assertEquals(1, posted.size)
        val notification = posted.single()
        assertEquals("company_guard_reminders_urgent", notification.channelId)
        assertEquals(2, notification.actions.size)
        assertEquals("Reporter 24 h", notification.actions[0].title.toString())
        assertEquals("Marquer comme lu", notification.actions[1].title.toString())
    }

    @Test
    fun duplicateDelivery_isDeduplicated() {
        assertTrue(LocalNotificationHelper.showReminder(app, 1002, "Titre", "Corps", "ATTENTION", dedupeKey = "k-1"))
        assertFalse(LocalNotificationHelper.showReminder(app, 1002, "Titre", "Corps", "ATTENTION", dedupeKey = "k-1"))
        assertEquals(1, shadowOf(nm).allNotifications.size)
    }

    @Test
    fun muteAndQuietHours_useSilentChannel() {
        LocalNotificationHelper.setQuietHours(app, true, 0, 23)
        assertTrue(LocalNotificationHelper.isQuietNow(app))
        assertTrue(LocalNotificationHelper.showReminder(app, 1003, "Calme", "Sans son", "URGENT"))
        assertEquals("company_guard_reminders_silent", shadowOf(nm).allNotifications.single().channelId)

        LocalNotificationHelper.setMuted(app, true)
        assertFalse(LocalNotificationHelper.showReminder(app, 1004, "Muet", "Bloqué", "URGENT"))
    }

    @Test
    fun notificationPermissionDenied_returnsFalseAndPostsNothing() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(LocalNotificationHelper.showReminder(app, 1005, "Titre", "Corps", "ATTENTION"))
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
    }

    @Test
    fun alarmReceiver_executesAndPostsForOverdueReminder() {
        val overdue = reminder("t-overdue", System.currentTimeMillis() - 3_600_000L, severity = "URGENT")
        ReminderAlarmScheduler.syncSchedule(app, listOf(overdue))
        // Simule le déclenchement de l'alarme (réveil après redémarrage / Doze).
        ReminderAlarmReceiver().onReceive(
            app,
            Intent(app, ReminderAlarmReceiver::class.java).putExtra("reminder_id", overdue.id)
        )
        val posted = shadowOf(nm).allNotifications
        assertEquals(1, posted.size)
        assertTrue(posted.single().extras.getString("android.title")!!.contains("Échéance"))
    }

    @Test
    fun bootReceiver_reschedulesAlarmsAfterRestart() {
        val future = reminder("t-boot", System.currentTimeMillis() + 2L * 86_400_000L)
        ReminderAlarmScheduler.syncSchedule(app, listOf(future))
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAm = shadowOf(am)
        // Réinitialise les alarmes pour simuler un redémarrage.
        shadowAm.scheduledAlarms.clear()
        val boot = Intent(Intent.ACTION_BOOT_COMPLETED)
        com.example.util.ReminderBootReceiver().onReceive(app, boot)
        assertTrue("Boot receiver must restore alarms", shadowAm.scheduledAlarms.isNotEmpty())
    }

    @Test
    fun snoozeAction_marksSnoozedAndSchedulesAgain_thenRefires() {
        val overdue = reminder("t-snooze", System.currentTimeMillis() - 3_600_000L)
        ReminderAlarmScheduler.syncSchedule(app, listOf(overdue))
        LocalNotificationHelper.showReminder(app, overdue.id.hashCode(), "Rappel", "Corps", "URGENT", reminderId = overdue.id)
        assertEquals(1, shadowOf(nm).allNotifications.size)

        val action = Intent(app, ReminderActionReceiver::class.java).apply {
            action = ReminderAlarmScheduler.ACTION_SNOOZE
            putExtra("reminder_id", overdue.id)
            putExtra("notification_id", overdue.id.hashCode())
        }
        ReminderActionReceiver().onReceive(app, action)
        assertTrue("Notification must be cleared by snooze action", shadowOf(nm).allNotifications.isEmpty())
        val snoozed = app.getSharedPreferences("cg_reminder_schedule", Context.MODE_PRIVATE)
        assertTrue(snoozed.getLong("snooze_until_${overdue.id}", 0L) > System.currentTimeMillis())

        // Réveil après la fin du report : la notification revient et le report est levé.
        snoozed.edit().putLong("snooze_until_${overdue.id}", System.currentTimeMillis() - 1000L).commit()
        ReminderAlarmReceiver().onReceive(
            app,
            Intent(app, ReminderAlarmReceiver::class.java).putExtra("reminder_id", overdue.id)
        )
        assertEquals(1, shadowOf(nm).allNotifications.size)
        assertTrue(shadowOf(nm).allNotifications.single().extras.getString("android.title")!!.contains("reporté"))
    }

    @Test
    fun markReadAction_clearsNotificationAndRemovesReminder() {
        val overdue = reminder("t-read", System.currentTimeMillis() - 3_600_000L)
        ReminderAlarmScheduler.syncSchedule(app, listOf(overdue))
        LocalNotificationHelper.showReminder(app, overdue.id.hashCode(), "Rappel", "Corps", "URGENT", reminderId = overdue.id)
        val action = Intent(app, ReminderActionReceiver::class.java).apply {
            action = ReminderAlarmScheduler.ACTION_MARK_READ
            putExtra("reminder_id", overdue.id)
            putExtra("notification_id", overdue.id.hashCode())
        }
        ReminderActionReceiver().onReceive(app, action)
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
        val stored = app.getSharedPreferences("cg_reminder_schedule", Context.MODE_PRIVATE).getString("reminders_v1", "[]")
        assertFalse(stored!!.contains("t-read"))
    }

    @Test
    fun syncSchedule_preservesSnoozedRemindersAcrossRefreshes() {
        val overdue = reminder("t-keep", System.currentTimeMillis() - 3_600_000L)
        ReminderAlarmScheduler.syncSchedule(app, listOf(overdue))
        ReminderAlarmScheduler.snooze(app, overdue.id, 24)
        ReminderAlarmScheduler.syncSchedule(app, listOf(overdue.copy(isSnoozed = true)))
        val stored = app.getSharedPreferences("cg_reminder_schedule", Context.MODE_PRIVATE).getString("reminders_v1", "[]")
        assertTrue(stored!!.contains("t-keep"))
    }
}
