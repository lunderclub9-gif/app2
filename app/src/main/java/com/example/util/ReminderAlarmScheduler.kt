package com.example.util

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.repository.DerivedReminder
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Planificateur local des rappels (AlarmManager + receivers).
 * - Fonctionne hors ligne à partir des données déjà synchronisées.
 * - Se réarme au redémarrage de l'appareil (BOOT_COMPLETED).
 * - Notifie immédiatement les échéances dépassées pendant que l'appareil était éteint.
 * - Délais d'alerte configurables par catégorie (préférence "lead_<CATEGORIE>", ex. "30,7,1,0").
 */
object ReminderAlarmScheduler {
    private const val PREFS = "cg_reminder_schedule"
    private const val KEY_REMINDERS = "reminders_v1"
    private const val ACTION_ALARM = "com.example.revêtement.REMINDER_ALARM"
    private const val DAY_MS = 86_400_000L
    private const val OVERDUE_WINDOW_MS = 7L * DAY_MS

    private val defaultThresholds: Map<String, List<Long>> = mapOf(
        "VÉHICULE" to listOf(30, 7, 1, 0),
        "ÉQUIPEMENT" to listOf(30, 7, 1, 0),
        "CONTRAT" to listOf(30, 7, 1, 0),
        "EMPLOYÉ" to listOf(30, 7, 1, 0),
        "TÂCHE" to listOf(7, 1, 0),
        "RENDEZ-VOUS" to listOf(7, 1, 0),
        "FACTURE" to listOf(7, 1, 0)
    )

    fun setLeadDays(context: Context, category: String, daysBefore: List<Long>) {
        val clean = daysBefore.map { it.coerceIn(0, 365) }.sortedDescending().joinToString(",") { it.toString() }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("lead_${category.uppercase()}", clean).apply()
    }

    fun leadDays(context: Context, category: String, severity: String): List<Long> {
        val key = "lead_${category.uppercase()}"
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)
        if (!raw.isNullOrBlank()) {
            val parsed = raw.split(",").mapNotNull { it.trim().toLongOrNull() }
            if (parsed.isNotEmpty()) return parsed
        }
        val base: List<Long> = defaultThresholds[category.uppercase()] ?: listOf(7L, 1L, 0L)
        return if (severity.uppercase() == "URGENT") base.filter { it <= 7L }.ifEmpty { listOf(0L) } else base
    }

    private fun readAll(context: Context): MutableList<DerivedReminder> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_REMINDERS, null)
            ?: return mutableListOf()
        val out = mutableListOf<DerivedReminder>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                out.add(
                    DerivedReminder(
                        id = id,
                        title = o.optString("title"),
                        subtitle = o.optString("subtitle"),
                        category = o.optString("category"),
                        dueAt = if (o.has("dueAt") && !o.isNull("dueAt")) o.optLong("dueAt") else null,
                        severity = o.optString("severity", "ATTENTION"),
                        isRead = o.optBoolean("isRead", false),
                        isSnoozed = o.optBoolean("isSnoozed", false)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun persist(context: Context, reminders: List<DerivedReminder>) {
        val arr = JSONArray()
        reminders.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id).put("title", r.title).put("subtitle", r.subtitle)
                    .put("category", r.category).put("dueAt", r.dueAt ?: JSONObject.NULL)
                    .put("severity", r.severity).put("isRead", r.isRead).put("isSnoozed", r.isSnoozed)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_REMINDERS, arr.toString()).apply()
    }

    /** Remplace la liste planifiée à partir des rappels calculés localement. */
    fun syncSchedule(context: Context, reminders: List<DerivedReminder>) {
        val active = reminders.filter { !it.isRead && !it.isSnoozed }
        persist(context, active)
        active.forEach { scheduleNext(context, it, System.currentTimeMillis()) }
    }

    /** Réarme tous les rappels mémorisés (démarrage appareil ou application). */
    fun rescheduleAll(context: Context) {
        val reminders = readAll(context)
        val now = System.currentTimeMillis()
        reminders.forEach { r ->
            notifyIfOverdue(context, r, now)
            scheduleNext(context, r, now)
        }
    }

    private fun notifyIfOverdue(context: Context, reminder: DerivedReminder, now: Long) {
        val due = reminder.dueAt ?: return
        if (reminder.isRead || reminder.isSnoozed) return
        if (due <= now && now - due <= OVERDUE_WINDOW_MS) {
            val day = dayStamp(now)
            val key = "${reminder.id}:overdue:$day"
            LocalNotificationHelper.showReminder(
                context,
                reminder.id.hashCode(),
                "Échéance dépassée : ${reminder.title}",
                reminder.subtitle.ifBlank { "Cette échéance est arrivée à terme." },
                severity = "URGENT",
                dedupeKey = key
            )
        }
    }

    private fun dayStamp(now: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        return "%04d%02d%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
    }

    private fun thresholdsFor(reminder: DerivedReminder, context: Context): List<Long> {
        val due = reminder.dueAt ?: return emptyList()
        val leads = leadDays(context, reminder.category, reminder.severity)
        val times = leads.map { due - it * DAY_MS }.toMutableList()
        // Alerte de dépassement si l'appareil était hors service au moment de l'échéance.
        times.add(due + DAY_MS)
        return times
    }

    private fun scheduleNext(context: Context, reminder: DerivedReminder, now: Long) {
        if (reminder.dueAt == null) return
        val next = thresholdsFor(reminder, context).filter { it > now }.minOrNull() ?: return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ACTION_ALARM
            putExtra("reminder_id", reminder.id)
        }
        val pending = PendingIntent.getBroadcast(
            context,
            reminder.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
        } catch (_: SecurityException) {
        }
    }

    internal fun handleAlarm(context: Context, reminderId: String) {
        val now = System.currentTimeMillis()
        val reminders = readAll(context)
        val reminder = reminders.firstOrNull { it.id == reminderId } ?: return
        if (reminder.isRead || reminder.isSnoozed) return
        val due = reminder.dueAt ?: return
        val thresholds = thresholdsFor(reminder, context)
        val reached = thresholds.filter { it <= now && now - it <= 2 * DAY_MS }.maxOrNull()
        val fired = thresholds.filter { it <= now }.maxOrNull()
        if (fired != null && reached != null) {
            val lead = ((due - reached) / DAY_MS).toInt()
            val key = "${reminder.id}:$lead:${dayStamp(now)}"
            val overdue = now > due
            val title = when {
                overdue -> "Échéance dépassée : ${reminder.title}"
                lead == 0 -> "Échéance aujourd'hui : ${reminder.title}"
                else -> "Rappel J-$lead : ${reminder.title}"
            }
            LocalNotificationHelper.showReminder(
                context,
                reminder.id.hashCode(),
                title,
                reminder.subtitle.ifBlank { reminder.category },
                severity = if (overdue || lead <= 1) "URGENT" else reminder.severity,
                dedupeKey = key
            )
        }
        scheduleNext(context, reminder, now)
    }
}

class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getStringExtra("reminder_id") ?: return
        ReminderAlarmScheduler.handleAlarm(context, id)
    }
}

class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            LocalNotificationHelper.ensureChannel(context)
            ReminderAlarmScheduler.rescheduleAll(context)
        }
    }
}
