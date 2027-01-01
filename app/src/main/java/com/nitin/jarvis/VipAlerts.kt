package com.nitin.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import java.util.Locale

data class VipMessageContext(
    val sender: String,
    val appLabel: String,
    val pkg: String,
    val message: String,
    val at: Long,
    val notifReplyAction: Notification.Action? = null
)

// VIP / Important People Urgent Message Alert System.
// Speaks & posts a public lockscreen heads-up notification even when the screen is OFF/locked
// (note: no Android app can run if battery is dead or phone is fully powered OFF).
object VipAlerts {
    private const val PREF = "sarvesh_vip"
    private const val KEY_LIST = "contacts"

    @Volatile var pending: VipMessageContext? = null

    private val lastAlertByKey = HashMap<String, Long>()

    fun normalizeName(raw: String): String =
        raw.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}\\s]"), " ").replace(Regex("\\s+"), " ").trim()

    // Pure JVM-testable sender matcher against user's VIP list
    fun matchesVip(sender: String, vipList: List<String>): String? {
        val s = normalizeName(sender)
        if (s.isBlank() || vipList.isEmpty()) return null
        for (raw in vipList) {
            val v = normalizeName(raw)
            if (v.length < 2) continue
            if (s == v || s.contains(v) || v.contains(s) && s.length >= 3) return raw.trim()
        }
        return null
    }

    fun list(c: Context): List<String> {
        val raw = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_LIST, "[]") ?: "[]"
        val out = ArrayList<String>()
        val arr = try { JSONArray(raw) } catch (_: Exception) { return out }
        for (i in 0 until arr.length()) {
            val v = arr.optString(i).trim()
            if (v.isNotBlank()) out.add(v)
        }
        return out
    }

    fun add(c: Context, nameRaw: String): Boolean {
        val nm = nameRaw.trim()
        if (nm.length < 2) return false
        val cur = list(c).toMutableList()
        if (cur.any { it.equals(nm, ignoreCase = true) }) return false
        cur.add(nm)
        val arr = JSONArray(); cur.forEach { arr.put(it) }
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_LIST, arr.toString()).apply()
        return true
    }

    fun remove(c: Context, nameRaw: String): Boolean {
        val cur = list(c)
        val next = cur.filterNot { it.equals(nameRaw.trim(), ignoreCase = true) }
        if (next.size == cur.size) return false
        val arr = JSONArray(); next.forEach { arr.put(it) }
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_LIST, arr.toString()).apply()
        return true
    }

    fun shouldAlertNow(key: String, nowMs: Long = System.currentTimeMillis(), cooldownMs: Long = 20_000L): Boolean {
        synchronized(lastAlertByKey) {
            val prev = lastAlertByKey[key]
            if (prev != null && nowMs - prev < cooldownMs) return false
            lastAlertByKey[key] = nowMs
            return true
        }
    }

    fun buildAnnouncement(sender: String, appLabel: String, message: String, lang: String): String {
        val snippet = message.replace(Regex("\\s+"), " ").trim().take(110)
        return when (lang) {
            "hi" -> "ज़रूरी मैसेज! $sender का $appLabel आया है: $snippet। क्या करूँ — रिप्लाई करूँ, कॉल करूँ, या इग्नोर करूँ?"
            "en" -> "Urgent message! $sender sent a $appLabel: $snippet. What should I do — reply, call, or ignore?"
            else -> "Zaroori message! $sender ka $appLabel aaya hai: $snippet. Kya karun — reply karun, call karun, ya ignore karun?"
        }
    }

    fun postLockscreenAlert(c: Context, sender: String, appLabel: String, message: String) {
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = "vip_urgent"
            val channel = NotificationChannel(ch, "Sarvesh VIP Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Urgent spoken alerts for important contacts even when screen is locked"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
            val openPi = PendingIntent.getActivity(
                c, 41, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val talkPi = PendingIntent.getService(
                c, 42, Intent(c, JarvisService::class.java).setAction("TALK"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val talkAct = Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(c, android.R.drawable.ic_btn_speak_now),
                "Speak Reply/Call", talkPi
            ).build()
            val n = Notification.Builder(c, ch)
                .setContentTitle("VIP $appLabel: $sender")
                .setContentText(message.take(140))
                .setStyle(Notification.BigTextStyle().bigText("$message\n\nBoliye: 'reply karo ...', 'call karo', ya 'ignore'"))
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setFullScreenIntent(openPi, true)
                .setContentIntent(openPi)
                .addAction(talkAct)
                .setAutoCancel(true)
                .build()
            nm.notify(2980, n)
        } catch (_: Exception) {}
    }

    fun replyToPending(c: Context, replyText: String): Boolean {
        val ctx = pending ?: return false
        val action = ctx.notifReplyAction ?: return false
        val inputs = action.remoteInputs ?: return false
        return try {
            val intent = Intent()
            val b = android.os.Bundle()
            for (ri in inputs) b.putCharSequence(ri.resultKey, replyText)
            android.app.RemoteInput.addResultsToIntent(inputs, intent, b)
            action.actionIntent.send(c, 0, intent)
            SarveshNotificationListener.recordLog(c, ctx.appLabel, ctx.sender, ctx.message, replyText)
            pending = null
            true
        } catch (_: Exception) {
            false
        }
    }
}
