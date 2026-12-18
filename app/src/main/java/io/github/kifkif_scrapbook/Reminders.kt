package io.github.kifkif_scrapbook

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Reminders for the user's own events (never the friend's): a notification 15 or 30 min,
 * 1 hour or 1 day before. Off unless chosen on the event.
 *
 * Exact alarms when the phone allows them, otherwise battery-friendly ones (a few minutes
 * late). They are set again after a restart, an update, and each time KifKif opens; a
 * reminder missed meanwhile (some phones drop alarms of swiped-away apps) shows on opening.
 */
object Reminders {
    /** [Entry.reminder] values: minutes before the event, or [NONE]. */
    const val NONE = -1
    val CHOICES: List<Pair<Int, String>> = listOf(
        NONE to "No reminder",
        15 to "15 min before",
        30 to "30 min before",
        60 to "1 hour before",
        1440 to "1 day before"
    )

    /** Values still understood from older versions (1.4.0 offered "At the time"). */
    fun isValid(minutes: Int): Boolean = minutes == 0 || CHOICES.any { it.first == minutes }

    private const val CHANNEL = "event_reminders"
    private const val PREFS = "kifkif_reminders"
    const val EXTRA_ID = "entry_id"
    const val EXTRA_TITLE = "title"
    const val EXTRA_WHEN = "when"
    const val EXTRA_DUE = "due"

    /** Events without a time are reminded at 9:00 that day. */
    private val DEFAULT_TIME: LocalTime = LocalTime.of(9, 0)

    fun label(minutes: Int): String =
        if (minutes == 0) "At the time" else CHOICES.firstOrNull { it.first == minutes }?.second ?: "No reminder"

    /** "18:30", "18h30", "18.30", "18" → a time; anything else → null. */
    fun parseTime(raw: String): LocalTime? {
        val m = Regex("""^\s*(\d{1,2})(?:\s*[:h.]\s*(\d{2}))?\s*$""", RegexOption.IGNORE_CASE).find(raw) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifBlank { "0" }.toInt()
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    /** When the event starts (epoch ms), or null (not an event, no date). */
    private fun eventAt(entry: Entry): Long? {
        if (entry.kind != "Event") return null
        val date = runCatching { LocalDate.parse(entry.eventDate) }.getOrNull() ?: return null
        return LocalDateTime.of(date, parseTime(entry.eventTime) ?: DEFAULT_TIME)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    /** When the reminder of [entry] is due (epoch ms, past or future), or null (none chosen). */
    fun dueAt(entry: Entry): Long? {
        if (entry.reminder < 0) return null
        return eventAt(entry)?.minus(entry.reminder * 60_000L)
    }

    /** When the reminder of [entry] fires (epoch ms), or null (none, no date, or already past). */
    fun triggerAt(entry: Entry, now: Long = System.currentTimeMillis()): Long? = dueAt(entry)?.takeIf { it > now }

    /** For the event's details: "1 day before · Mon 14 Dec, 11:00". */
    fun describe(entry: Entry): String {
        val due = dueAt(entry) ?: return label(entry.reminder)
        val whenText = java.time.Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, HH:mm"))
        return "${label(entry.reminder)} · $whenText"
    }

    /**
     * Makes the scheduled alarms match [entries]: sets those with a future reminder,
     * cancels those removed or changed to "No reminder". Cheap: only events count.
     *
     * With [catchUp] (when KifKif opens): a reminder that was due while its alarm couldn't
     * ring (some phones cancel alarms when an app is swiped away or put to sleep) is shown
     * now, as long as the event hasn't started yet. Each reminder is shown once.
     */
    fun sync(context: Context, entries: List<Entry>, catchUp: Boolean = false) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val before = runCatching {
            val a = JSONArray(prefs.getString("scheduled", "[]"))
            (0 until a.length()).map { a.optString(it) }.toSet()
        }.getOrDefault(emptySet())

        val now = System.currentTimeMillis()
        val scheduled = mutableSetOf<String>()
        // Exact timing when the phone allows it (Android 12+ may ask the user); otherwise
        // Android's battery-friendly timing, which can be a few minutes late.
        val exact = if (Build.VERSION.SDK_INT >= 31) alarms.canScheduleExactAlarms() else true
        entries.forEach { e ->
            val due = dueAt(e) ?: return@forEach
            if (due > now) {
                val pi = pendingIntent(context, e)
                // If exact alarms were just turned off, fall back instead of failing.
                val set = exact && runCatching { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pi) }.isSuccess
                if (!set) alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pi)
                scheduled += e.id
            } else if (catchUp && (eventAt(e) ?: 0L) > now && !wasShown(context, e.id, due)) {
                show(context, e.id, e.title, catchUpText(e))
                markShown(context, e.id, due)
            }
        }
        (before - scheduled).forEach { id -> alarms.cancel(pendingIntent(context, id, "", "")) }
        prefs.edit().putString("scheduled", JSONArray(scheduled.toList()).toString()).apply()
    }

    private fun pendingIntent(context: Context, e: Entry): PendingIntent {
        val time = parseTime(e.eventTime)?.toString()
        val whenText = when (e.reminder) {
            0 -> if (time != null) "Now · $time" else "Today"
            15, 30 -> if (time != null) "In ${e.reminder} min · $time" else "Today"
            60 -> if (time != null) "In 1 hour · $time" else "Today"
            1440 -> if (time != null) "Tomorrow · $time" else "Tomorrow"
            else -> ""
        }
        return pendingIntent(context, e.id, e.title, whenText, dueAt(e) ?: 0L)
    }

    private fun catchUpText(e: Entry): String {
        val time = parseTime(e.eventTime)?.toString()
        val date = runCatching { LocalDate.parse(e.eventDate) }.getOrNull()
        val day = when (date) {
            LocalDate.now() -> "Today"
            LocalDate.now().plusDays(1) -> "Tomorrow"
            else -> date?.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")) ?: ""
        }
        return listOf(day, time.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** Remembers which reminders were shown ("id@due"), so none shows twice. Keeps the last 200. */
    private fun wasShown(context: Context, id: String, due: Long): Boolean =
        "$id@$due" in shownSet(context)

    fun markShown(context: Context, id: String, due: Long) {
        val list = (shownSet(context) + "$id@$due").toList().takeLast(200)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("shown", JSONArray(list).toString()).apply()
    }

    private fun shownSet(context: Context): Set<String> = runCatching {
        val a = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("shown", "[]"))
        (0 until a.length()).map { a.optString(it) }.toSet()
    }.getOrDefault(emptySet())

    /** One alarm per event (its id); the same id updates or cancels it. */
    private fun pendingIntent(context: Context, id: String, title: String, whenText: String, due: Long = 0L): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "io.github.kifkif_scrapbook.REMINDER.$id"
            putExtra(EXTRA_ID, id)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_WHEN, whenText)
            putExtra(EXTRA_DUE, due)
        }
        return PendingIntent.getBroadcast(context, id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Event reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Reminders you chose for your own events."
            }
        )
    }

    /** Shows the reminder (the event's title, on the user's own phone). */
    fun show(context: Context, id: String, title: String, whenText: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, 10,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_kifkif)
            .setContentTitle(title.ifBlank { "Event" })
            .setContentText(whenText.ifBlank { "Reminder" })
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(id.hashCode(), notification)
    }
}

/** Fires a reminder; also sets reminders again after a restart or an update. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                Reminders.sync(context, loadEntries(context))
            else -> {
                val id = intent.getStringExtra(Reminders.EXTRA_ID) ?: return
                Reminders.show(
                    context, id,
                    intent.getStringExtra(Reminders.EXTRA_TITLE).orEmpty(),
                    intent.getStringExtra(Reminders.EXTRA_WHEN).orEmpty()
                )
                Reminders.markShown(context, id, intent.getLongExtra(Reminders.EXTRA_DUE, 0L))
            }
        }
    }
}

/** "Remind me" in the add / edit window of an event: none (default), 15/30 min, 1 hour or 1 day before. */
@androidx.compose.runtime.Composable
internal fun ReminderPicker(selected: Int, onChange: (Int) -> Unit) {
    androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
        androidx.compose.material3.Text("Remind me", color = androidx.compose.ui.graphics.Color.Gray, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        androidx.compose.foundation.layout.Row(
            androidx.compose.ui.Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
        ) {
            // An older "At the time" reminder (1.4.0) stays shown until changed.
            (if (selected == 0) Reminders.CHOICES + (0 to "At the time") else Reminders.CHOICES).forEach { (minutes, label) ->
                val on = selected == minutes
                androidx.compose.material3.Surface(
                    onClick = { onChange(minutes) },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                    color = if (on) coral.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.White,
                    border = androidx.compose.foundation.BorderStroke(if (on) 1.5.dp else 1.dp, if (on) coral else ink.copy(alpha = 0.15f)),
                    modifier = androidx.compose.ui.Modifier.height(36.dp)
                ) {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.padding(horizontal = 14.dp),
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        androidx.compose.material3.Text(label.replace("No reminder", "None").replace(" before", ""), color = if (on) coral else ink.copy(alpha = 0.75f), maxLines = 1)
                    }
                }
            }
        }
        if (selected >= 0) androidx.compose.material3.Text(
            "Only on your phone. Events without a time count as 9:00.",
            color = androidx.compose.ui.graphics.Color.Gray,
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall
        )
    }
}
