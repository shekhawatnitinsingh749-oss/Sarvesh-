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
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

// Aage ke kaam (kal / 2 din baad / roz / har hafte): phone band ho kar chalu ho jaye tab bhi yaad rehte hain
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

    fun add(c: Context, at: Long, task: JSONObject): Int {
        val list = load(c)
        val id = nextId(c)
        task.put("_at", at)
        list.put(JSONObject().put("id", id).put("at", at).put("task", task))
        save(c, list)
        arm(c, id, at)
        return id
    }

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

    fun deleteAt(c: Context, index1Based: Int): Boolean {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val list = load(c)
        val idx = index1Based - 1
        if (idx < 0 || idx >= list.length()) return false
        val id = list.getJSONObject(idx).getInt("id")
        am.cancel(pi(c, id))
        val keep = JSONArray()
        for (i in 0 until list.length()) if (i != idx) keep.put(list.getJSONObject(i))
        save(c, keep)
        return true
    }

    fun rescheduleAll(c: Context) {
        val l = load(c)
        val now = System.currentTimeMillis()
        for (i in 0 until l.length()) {
            val o = l.getJSONObject(i)
            arm(c, o.getInt("id"), maxOf(o.getLong("at"), now + 3000))
        }
    }

    fun count(c: Context): Int = load(c).length()

    fun formatList(c: Context, lang: String): Pair<String, String> {
        val l = load(c)
        val hi = lang == "hi"
        if (l.length() == 0) {
            return (if (hi) "कोई काम शेड्यूल नहीं है।" else "Koi kaam schedule nahi hai.") to ""
        }
        val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        val lines = ArrayList<String>()
        for (i in 0 until l.length()) {
            val o = l.getJSONObject(i)
            val at = o.optLong("at", 0L)
            val t = o.optJSONObject("task") ?: JSONObject()
            val ty = t.optString("type", "remind")
            val rep = t.optString("repeat")
            val repTxt = when (rep) {
                "daily" -> " [daily]"
                "weekly" -> " [weekly]"
                else -> ""
            }
            val desc = when (ty) {
                "sms" -> "SMS → ${t.optString("target")}: ${t.optString("text")}"
                "whatsapp" -> "WhatsApp → ${t.optString("target")}: ${t.optString("text")}"
                else -> t.optString("text").ifBlank { t.optString("title", "Reminder") }
            }
            lines.add("${i + 1}. ${df.format(Date(at))}$repTxt — $desc")
        }
        val say = if (hi) "${l.length()} काम शेड्यूल हैं।" else "${l.length()} kaam schedule hain."
        return say to lines.joinToString("\n")
    }

    fun clear(c: Context) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val l = load(c)
        for (i in 0 until l.length()) am.cancel(pi(c, l.getJSONObject(i).getInt("id")))
        save(c, JSONArray())
    }

    fun notify(c: Context, title: String, text: String) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("tasks", "Sarvesh kaam", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            c, 7, Intent(c, MainActivity::class.java),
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
        val id = i.getIntExtra("id", -1)
        val t = Tasks.take(c, id) ?: return
        val copy = JSONObject(t.toString())
        val firedAt = t.optLong("_at", System.currentTimeMillis())
        val rep = t.optString("repeat")
        val lang = c.getSharedPreferences("j", Context.MODE_PRIVATE).getString("lang", "hi") ?: "hi"
        t.put("confirmed", true)
        val r = Actions.run(c, t, lang)
        val ty = t.optString("type")
        if (r.startsWith("!")) Tasks.notify(c, "Kaam nahi ho paya", r.substring(1))
        else if (ty == "sms") Tasks.notify(c, "SMS bhej diya", t.optString("text"))
        else if (ty != "remind") Tasks.notify(c, "Sarvesh", "Kaam ho gaya")

        if (rep == "daily" || rep == "weekly") {
            val step = if (rep == "daily") 86_400_000L else 7L * 86_400_000L
            var next = firedAt + step
            val now = System.currentTimeMillis()
            while (next <= now + 20_000L) next += step
            Tasks.add(c, next, copy)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED) {
            Tasks.rescheduleAll(c)
        }
    }
}
