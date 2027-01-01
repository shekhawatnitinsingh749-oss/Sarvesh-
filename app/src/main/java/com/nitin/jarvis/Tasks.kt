package com.nitin.jarvis

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

data class TaskEntry(
    val id: Int,
    val at: Long,
    val repeat: String,
    val type: String,
    val title: String,
    val status: String,
    val lastResult: String,
    val lastRunAt: Long,
    val rawTask: JSONObject
)

// Aage ke kaam & Daily Task Box (Duolingo/Matiks streaks, routines, messages, reminders):
// Exact alarms + boot/update/timezone reschedule + WakeLock + status & retry tracking.
object Tasks {
    private val seq = AtomicInteger(1)

    private fun sp(c: Context) = c.getSharedPreferences("tasks", Context.MODE_PRIVATE)
    private fun load(c: Context): JSONArray = try { JSONArray(sp(c).getString("list", "[]")) } catch (_: Exception) { JSONArray() }
    private fun save(c: Context, a: JSONArray) { sp(c).edit().putString("list", a.toString()).apply() }

    private fun nextId(c: Context): Int {
        val last = sp(c).getInt("last_id", 100)
        val id = (last + seq.getAndIncrement()) and 0x3FFFFFFF
        sp(c).edit().putInt("last_id", id).apply()
        return if (id <= 0) 101 else id
    }

    private fun pi(c: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            c, id,
            Intent(c, TaskReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun arm(c: Context, id: Int, at: Long) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val p = pi(c, id)
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            }
        } catch (_: Exception) {
            am.set(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    fun describeTask(t: JSONObject): String {
        return when (t.optString("type", "remind")) {
            "sms" -> "SMS → ${t.optString("target")}: ${t.optString("text")}"
            "whatsapp" -> "WhatsApp → ${t.optString("target")}: ${t.optString("text")}"
            "streak_play" -> {
                val apps = t.optString("apps", "duolingo")
                    .split(',')
                    .map { it.trim().replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString() } }
                    .filter { it.isNotBlank() }
                    .joinToString(" + ")
                "Daily Streak: $apps"
            }
            "open_app" -> "Open App: ${t.optString("name")}"
            "run_routine" -> "Routine: ${t.optString("name")}"
            else -> t.optString("text").ifBlank { t.optString("title", "Reminder") }
        }
    }

    fun add(c: Context, at: Long, task: JSONObject): Int {
        val list = load(c)
        val id = nextId(c)
        task.put("_at", at)
        list.put(
            JSONObject()
                .put("id", id)
                .put("at", at)
                .put("task", task)
                .put("status", "pending")
                .put("lastResult", "")
                .put("lastRunAt", 0L)
        )
        save(c, list)
        arm(c, id, at)
        FloatingSidebarService.refreshState()
        return id
    }

    fun listAll(c: Context): List<TaskEntry> {
        val l = load(c)
        val out = ArrayList<TaskEntry>(l.length())
        for (i in 0 until l.length()) {
            val o = l.optJSONObject(i) ?: continue
            val t = o.optJSONObject("task") ?: JSONObject()
            out.add(
                TaskEntry(
                    id = o.optInt("id"),
                    at = o.optLong("at", 0L),
                    repeat = t.optString("repeat"),
                    type = t.optString("type", "remind"),
                    title = t.optString("box_title").ifBlank { describeTask(t) },
                    status = o.optString("status", "pending"),
                    lastResult = o.optString("lastResult", ""),
                    lastRunAt = o.optLong("lastRunAt", 0L),
                    rawTask = t
                )
            )
        }
        return out.sortedBy { it.at }
    }

    fun findById(c: Context, id: Int): TaskEntry? = listAll(c).firstOrNull { it.id == id }

    fun take(c: Context, id: Int): JSONObject? {
        val list = load(c)
        val keep = JSONArray()
        var found: JSONObject? = null
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            if (o.getInt("id") == id) found = o.getJSONObject("task") else keep.put(o)
        }
        save(c, keep)
        return found
    }

    fun updateMeta(c: Context, id: Int, status: String, result: String) {
        val list = load(c)
        var changed = false
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            if (o.optInt("id") == id) {
                o.put("status", status)
                o.put("lastResult", result.take(180))
                o.put("lastRunAt", System.currentTimeMillis())
                changed = true
            }
        }
        if (changed) save(c, list)
    }

    fun deleteById(c: Context, id: Int): Boolean {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val list = load(c)
        val keep = JSONArray()
        var removed = false
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            if (o.optInt("id") == id) {
                am.cancel(pi(c, id))
                removed = true
            } else {
                keep.put(o)
            }
        }
        if (removed) {
            save(c, keep)
            FloatingSidebarService.refreshState()
        }
        return removed
    }

    fun deleteAt(c: Context, index1Based: Int): Boolean {
        val sorted = listAll(c)
        val idx = index1Based - 1
        if (idx < 0 || idx >= sorted.size) return false
        return deleteById(c, sorted[idx].id)
    }

    fun runNow(c: Context, id: Int): String {
        val entry = findById(c, id) ?: return "!Task nahi mila."
        val t = JSONObject(entry.rawTask.toString()).put("confirmed", true)
        val lang = c.getSharedPreferences("j", Context.MODE_PRIVATE).getString("lang", "hi") ?: "hi"
        updateMeta(c, id, "running", "Running now…")
        val r = Actions.run(c, t, lang)
        val clean = r.removePrefix("=").removePrefix("!").removePrefix("?")
        val ok = !r.startsWith("!")
        updateMeta(c, id, if (ok) "done" else "failed", clean.ifBlank { if (ok) "Done" else "Failed" })
        return r
    }

    fun rescheduleAll(c: Context) {
        val l = load(c)
        val now = System.currentTimeMillis()
        for (i in 0 until l.length()) {
            val o = l.optJSONObject(i) ?: continue
            val t = o.optJSONObject("task") ?: continue
            var at = o.optLong("at", now + 60_000L)
            val rep = t.optString("repeat")
            if (at <= now && (rep == "daily" || rep == "weekly")) {
                val step = if (rep == "daily") 86_400_000L else 7L * 86_400_000L
                while (at <= now + 5000L) at += step
                o.put("at", at)
                t.put("_at", at)
            }
            arm(c, o.getInt("id"), maxOf(at, now + 3000L))
        }
        save(c, l)
    }

    fun count(c: Context): Int = load(c).length()

    fun formatList(c: Context, lang: String): Pair<String, String> {
        val entries = listAll(c)
        val hi = lang == "hi"
        if (entries.isEmpty()) {
            return (if (hi) "कोई काम शेड्यूल नहीं है।" else "Koi kaam schedule nahi hai.") to ""
        }
        val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        val lines = entries.mapIndexed { i, e ->
            val repTxt = when (e.repeat) {
                "daily" -> " [daily]"
                "weekly" -> " [weekly]"
                else -> ""
            }
            val stTxt = when (e.status) {
                "done" -> " ✓"
                "failed" -> " !"
                "running" -> " ▶"
                else -> ""
            }
            "${i + 1}. ${df.format(Date(e.at))}$repTxt$stTxt — ${e.title}"
        }
        val say = if (hi) "${entries.size} काम टास्क बॉक्स में शेड्यूल हैं।" else "${entries.size} kaam Task Box mein schedule hain."
        return say to lines.joinToString("\n")
    }

    fun clear(c: Context) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val l = load(c)
        for (i in 0 until l.length()) am.cancel(pi(c, l.getJSONObject(i).getInt("id")))
        save(c, JSONArray())
        FloatingSidebarService.refreshState()
    }

    fun notify(c: Context, title: String, text: String) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("tasks", "Sarvesh kaam", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            c, 7, Intent(c, TaskBoxActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(c, "tasks")
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(((System.currentTimeMillis() and 0x7FFF) + seq.getAndIncrement()).toInt(), n)
    }
}

class TaskReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val pm = c.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wl = try { pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sarvesh:task") } catch (_: Exception) { null }
        try { wl?.acquire(15_000L) } catch (_: Exception) {}
        try {
            val id = i.getIntExtra("id", -1)
            val t = Tasks.take(c, id) ?: return
            val copy = JSONObject(t.toString())
            val firedAt = t.optLong("_at", System.currentTimeMillis())
            val rep = t.optString("repeat")

            // Re-arm recurring tasks FIRST so tomorrow's streak alarm is NEVER lost even if an action throws!
            var nextId = -1
            if (rep == "daily" || rep == "weekly") {
                val step = if (rep == "daily") 86_400_000L else 7L * 86_400_000L
                var next = firedAt + step
                val now = System.currentTimeMillis()
                while (next <= now + 20_000L) next += step
                nextId = Tasks.add(c, next, copy)
            }

            val lang = c.getSharedPreferences("j", Context.MODE_PRIVATE).getString("lang", "hi") ?: "hi"
            t.put("confirmed", true)
            val r = Actions.run(c, t, lang)
            val ty = t.optString("type")
            val msg = r.removePrefix("=").removePrefix("!").removePrefix("?").ifBlank { "Task chala diya" }

            if (nextId >= 0) {
                Tasks.updateMeta(c, nextId, if (r.startsWith("!")) "failed" else "done", msg)
            }

            when {
                r.startsWith("!") -> Tasks.notify(c, "Task Box: Dhyan dein", msg)
                ty == "sms" -> Tasks.notify(c, "SMS bhej diya", t.optString("text"))
                ty == "streak_play" -> {
                    Tasks.notify(c, "Daily Streak Started!", msg)
                    JarvisService.speakAlert?.invoke(msg)
                }
                ty != "remind" -> Tasks.notify(c, "Task Box Complete", msg)
            }
        } finally {
            try { if (wl?.isHeld == true) wl.release() } catch (_: Exception) {}
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> Tasks.rescheduleAll(c)
        }
    }
}
