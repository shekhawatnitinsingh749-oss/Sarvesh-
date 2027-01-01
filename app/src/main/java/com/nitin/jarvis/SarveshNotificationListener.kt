package com.nitin.jarvis

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

// Official Android NotificationListenerService for Away Mode Auto-Reply & Auto-DM
// Supports WhatsApp, WhatsApp Business, SMS/Messages, Instagram DM, and Telegram via RemoteInput.
class SarveshNotificationListener : NotificationListenerService() {

    companion object {
        private const val PREF_LOG = "sarvesh_autoreply_log"
        private const val KEY_LOG = "entries"
        private const val MAX_LOG = 50
        private const val COOLDOWN_MS = 10 * 60_000L

        private val lastReplied = ConcurrentHashMap<String, Long>()

        private val APP_LABELS = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Biz",
            "com.instagram.android" to "Instagram DM",
            "org.telegram.messenger" to "Telegram",
            "com.google.android.apps.messaging" to "SMS",
            "com.android.mms" to "SMS",
            "com.samsung.android.messaging" to "SMS",
            "com.vivo.mms" to "SMS"
        )

        fun isEnabledInSettings(c: Context): Boolean {
            return try {
                val flat = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
                val target = ComponentName(c, SarveshNotificationListener::class.java).flattenToString()
                flat.split(':').any { it.equals(target, true) }
            } catch (_: Exception) {
                false
            }
        }

        fun defaultAwayMsg(c: Context): String {
            val saved = c.getSharedPreferences("j", Context.MODE_PRIVATE).getString("msg", "") ?: ""
            return saved.ifBlank {
                "Namaste, main abhi busy/bahar hoon. Sarvesh assistant bol raha hoon — apna message ya kaam likh dein, main jald wapas reply karunga."
            }
        }

        fun recordLog(c: Context, app: String, sender: String, incoming: String, reply: String) {
            val sp = c.getSharedPreferences(PREF_LOG, Context.MODE_PRIVATE)
            val arr = try { JSONArray(sp.getString(KEY_LOG, "[]")) } catch (_: Exception) { JSONArray() }
            arr.put(
                JSONObject()
                    .put("ts", System.currentTimeMillis())
                    .put("app", app)
                    .put("sender", sender.take(60))
                    .put("in", incoming.take(120))
                    .put("out", reply.take(140))
            )
            while (arr.length() > MAX_LOG) arr.remove(0)
            sp.edit().putString(KEY_LOG, arr.toString()).apply()
        }

        fun formatLog(c: Context, lang: String): Pair<String, String> {
            val sp = c.getSharedPreferences(PREF_LOG, Context.MODE_PRIVATE)
            val arr = try { JSONArray(sp.getString(KEY_LOG, "[]")) } catch (_: Exception) { JSONArray() }
            val hi = lang == "hi"
            if (arr.length() == 0) {
                return (if (hi) "अभी कोई ऑटो-रिप्लाई या DM लॉग नहीं है।" else "Abhi koi auto-reply ya DM log nahi hai.") to ""
            }
            val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
            val lines = ArrayList<String>()
            val start = maxOf(0, arr.length() - 12)
            for (i in arr.length() - 1 downTo start) {
                val o = arr.optJSONObject(i) ?: continue
                lines.add("• [${o.optString("app")}] ${o.optString("sender")} (${df.format(Date(o.optLong("ts")))})\n  In: ${o.optString("in")}\n  Replied: ${o.optString("out")}")
            }
            val say = if (hi) "कुल ${arr.length()} ऑटो-रिप्लाई भेजे गए हैं।" else "Kul ${arr.length()} auto-reply bheje gaye hain."
            return say to lines.joinToString("\n\n")
        }

        fun clearLog(c: Context) {
            c.getSharedPreferences(PREF_LOG, Context.MODE_PRIVATE).edit().remove(KEY_LOG).apply()
            lastReplied.clear()
        }

        fun logCount(c: Context): Int {
            val sp = c.getSharedPreferences(PREF_LOG, Context.MODE_PRIVATE)
            return try { JSONArray(sp.getString(KEY_LOG, "[]")).length() } catch (_: Exception) { 0 }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return

        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return
        if ((notif.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val incoming = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()

        // Always record Email & Apna / WorkIndia / Job notifications locally for the Human Unlock Briefing!
        if (DailyBrief.record(this, pkg, sender, incoming)) {
            FloatingSidebarService.refreshState()
        }

        val appLabel = APP_LABELS[pkg] ?: when (pkg) {
            "com.google.android.gm" -> "Gmail"
            "com.microsoft.office.outlook" -> "Outlook"
            else -> null
        } ?: return
        val prefs = getSharedPreferences("j", Context.MODE_PRIVATE)
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val isNoise = incoming.isBlank() || sender.isBlank() ||
            incoming.contains("new messages", true) || sender.equals("WhatsApp", true) || sender.equals("Instagram", true)
        val replyAction = notif.actions?.firstOrNull { act ->
            val inputs = act.remoteInputs
            inputs != null && inputs.isNotEmpty() && act.actionIntent != null
        }

        // VIP / Important People urgent alert (works even when screen is locked/OFF & Away Mode is OFF!)
        if (!isGroup && !isNoise && prefs.getBoolean("vip_alert_on", true)) {
            val matchedVip = VipAlerts.matchesVip(sender, VipAlerts.list(this))
            if (matchedVip != null && VipAlerts.shouldAlertNow("vip|$pkg|$matchedVip")) {
                VipAlerts.pending = VipMessageContext(sender, appLabel, pkg, incoming, System.currentTimeMillis(), replyAction)
                VipAlerts.postLockscreenAlert(this, sender, appLabel, incoming)
                if (prefs.getBoolean("vip_speak_locked", true)) {
                    JarvisService.announceVip?.invoke(sender, appLabel, incoming)
                }
                JarvisService.log?.invoke("VIP Alert ($appLabel • $sender): \"$incoming\"")
            }
        }

        if (pkg !in APP_LABELS) return
        val awayOn = prefs.getBoolean("away_mode", false)
        val autoDmOn = prefs.getBoolean("auto_dm_on", false)
        if (!awayOn && !autoDmOn) return

        // Respect per-app toggles
        when (pkg) {
            "com.whatsapp", "com.whatsapp.w4b" -> if (!prefs.getBoolean("dm_wa", true)) return
            "com.instagram.android" -> if (!prefs.getBoolean("dm_ig", true)) return
            "org.telegram.messenger" -> if (!prefs.getBoolean("dm_tg", true)) return
            else -> if (!prefs.getBoolean("dm_sms", true)) return
        }

        if (isGroup || isNoise) return
        val actReply = replyAction ?: return

        val key = "$pkg|$sender"
        val now = System.currentTimeMillis()
        val prev = lastReplied[key] ?: 0L
        if (now - prev < COOLDOWN_MS) return

        val replyText = defaultAwayMsg(this)
        val remoteInputs = actReply.remoteInputs ?: return
        val replyIntent = Intent()
        val bundle = Bundle()
        for (ri in remoteInputs) {
            bundle.putCharSequence(ri.resultKey, replyText)
        }
        RemoteInput.addResultsToIntent(remoteInputs, replyIntent, bundle)

        try {
            actReply.actionIntent.send(this, 0, replyIntent)
            lastReplied[key] = now
            recordLog(this, appLabel, sender, incoming, replyText)
            JarvisService.log?.invoke("Auto-DM ($appLabel → $sender): \"$replyText\"")
        } catch (_: Exception) {}
    }
}
