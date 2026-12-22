package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Notifications système locales (hors ligne autorisé) avec canaux de sévérité,
 * son système, mode silencieux, plage de silence et déduplication.
 */
object LocalNotificationHelper {
    private const val CHANNEL_NORMAL = "company_guard_reminders"
    private const val CHANNEL_IMPORTANT = "company_guard_reminders_important"
    private const val CHANNEL_URGENT = "company_guard_reminders_urgent"
    private const val CHANNEL_SILENT = "company_guard_reminders_silent"
    private const val PREFS = "cg_notif_prefs"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val normal = NotificationChannel(
                CHANNEL_NORMAL,
                context.getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notif_channel_desc)
                enableVibration(false)
            }
            val important = NotificationChannel(
                CHANNEL_IMPORTANT,
                "Rappels importants",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Échéances proches (assurances, contrats, tâches, factures)."
                enableVibration(true)
            }
            val urgent = NotificationChannel(
                CHANNEL_URGENT,
                "Rappels urgents",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Échéances imminentes ou dépassées."
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400)
            }
            val silent = NotificationChannel(
                CHANNEL_SILENT,
                "Rappels silencieux",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Rappels affichés sans son pendant le mode silencieux ou les heures calmes."
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannels(listOf(normal, important, urgent, silent))
        }
    }

    // ---- Préférences utilisateur (persistées localement) ----
    fun setMuted(context: Context, muted: Boolean) =
        prefs(context).edit().putBoolean("muted", muted).apply()

    fun isMuted(context: Context): Boolean = prefs(context).getBoolean("muted", false)

    fun setSoundEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("sound_enabled", enabled).apply()

    fun isSoundEnabled(context: Context): Boolean = prefs(context).getBoolean("sound_enabled", true)

    fun setQuietHours(context: Context, enabled: Boolean, startHour: Int = 22, endHour: Int = 7) {
        prefs(context).edit()
            .putBoolean("quiet_enabled", enabled)
            .putInt("quiet_start", startHour.coerceIn(0, 23))
            .putInt("quiet_end", endHour.coerceIn(0, 23))
            .apply()
    }

    fun isQuietHoursEnabled(context: Context): Boolean = prefs(context).getBoolean("quiet_enabled", false)

    fun quietHours(context: Context): Pair<Int, Int> =
        prefs(context).getInt("quiet_start", 22) to prefs(context).getInt("quiet_end", 7)

    fun isQuietNow(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean("quiet_enabled", false)) return false
        val start = p.getInt("quiet_start", 22)
        val end = p.getInt("quiet_end", 7)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return if (start <= end) hour in start until end else (hour >= start || hour < end)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun wasDelivered(context: Context, key: String): Boolean =
        prefs(context).getStringSet("delivered_keys", emptySet()).orEmpty().contains(key)

    private fun markDelivered(context: Context, key: String) {
        val current = prefs(context).getStringSet("delivered_keys", emptySet()).orEmpty().toMutableSet()
        current.add(key)
        val trimmed = if (current.size > 300) current.toList().takeLast(200).toSet() else current
        prefs(context).edit().putStringSet("delivered_keys", trimmed).apply()
    }

    /** Compatibilité avec les appels existants (test manuel). */
    fun showReminder(context: Context, id: Int, title: String, body: String): Boolean =
        showReminder(context, id, title, body, severity = "ATTENTION", dedupeKey = null, force = true)

    fun showReminder(
        context: Context,
        id: Int,
        title: String,
        body: String,
        severity: String,
        dedupeKey: String? = null,
        force: Boolean = false,
        reminderId: String? = null
    ): Boolean {
        if (isMuted(context) && !force) return false
        if (dedupeKey != null && !force) {
            if (wasDelivered(context, dedupeKey)) return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        ensureChannel(context)
        val sev = severity.uppercase()
        val silent = isQuietNow(context) || !isSoundEnabled(context)
        val channel = when {
            silent -> CHANNEL_SILENT
            sev == "URGENT" -> CHANNEL_URGENT
            sev == "ATTENTION" || sev == "IMPORTANT" -> CHANNEL_IMPORTANT
            else -> CHANNEL_NORMAL
        }
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_route", "REMINDERS")
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            id,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(
                when {
                    silent -> NotificationCompat.PRIORITY_LOW
                    sev == "URGENT" || sev == "ATTENTION" -> NotificationCompat.PRIORITY_HIGH
                    else -> NotificationCompat.PRIORITY_DEFAULT
                }
            )
            .setCategory(if (sev == "URGENT") NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
        if (!reminderId.isNullOrBlank()) {
            val notifId = reminderId.hashCode()
            val snoozeIntent = Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderAlarmScheduler.ACTION_SNOOZE
                putExtra("reminder_id", reminderId)
                putExtra("notification_id", notifId)
            }
            val readIntent = Intent(context, ReminderActionReceiver::class.java).apply {
                action = ReminderAlarmScheduler.ACTION_MARK_READ
                putExtra("reminder_id", reminderId)
                putExtra("notification_id", notifId)
            }
            val snoozePi = PendingIntent.getBroadcast(
                context, notifId xor 0x5A5A, snoozeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val readPi = PendingIntent.getBroadcast(
                context, notifId xor 0x1A1A, readIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Reporter 24 h", snoozePi)
            builder.addAction(0, "Marquer comme lu", readPi)
        }
        if (silent) builder.setSilent(true)
        val notification = builder.build()
        return try {
            NotificationManagerCompat.from(context).notify(id, notification)
            if (dedupeKey != null) markDelivered(context, dedupeKey)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
