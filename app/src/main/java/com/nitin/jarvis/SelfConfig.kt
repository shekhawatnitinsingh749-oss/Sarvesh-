package com.nitin.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// Safe self-adapting rules & custom command memory:
// Lets the user teach Sarvesh ("jab main gym kahun to volume 90 karo aur spotify par phonk play karo")
// and change its own language, speed, nickname, default messaging app, direct send, and brain mode live.
object SelfConfig {
    private const val PREF = "sarvesh_self_rules"
    private const val KEY_RULES = "rules"

    fun listRules(c: Context): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val arr = try { JSONArray(c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_RULES, "[]")) } catch (_: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val trig = o.optString("trigger").trim()
            val action = o.optString("action").trim()
            if (trig.isNotBlank() && action.isNotBlank()) out.add(trig to action)
        }
        return out
    }

    fun addRule(c: Context, trigger: String, action: String): Int {
        val tr = trigger.lowercase(Locale.ROOT).trim()
        val ac = action.trim()
        if (tr.isBlank() || ac.isBlank()) return 0
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_RULES, "[]")) } catch (_: Exception) { JSONArray() }
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.optString("trigger").equals(tr, true)) next.put(o)
        }
        next.put(JSONObject().put("trigger", tr).put("action", ac))
        sp.edit().putString(KEY_RULES, next.toString()).apply()
        return next.length()
    }

    fun deleteRule(c: Context, index1Based: Int): Boolean {
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_RULES, "[]")) } catch (_: Exception) { JSONArray() }
        val idx = index1Based - 1
        if (idx < 0 || idx >= arr.length()) return false
        arr.remove(idx)
        sp.edit().putString(KEY_RULES, arr.toString()).apply()
        return true
    }

    fun clearRules(c: Context) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY_RULES).apply()
    }

    fun matchRule(c: Context, raw: String): String? {
        val norm = raw.lowercase(Locale.ROOT).trim()
        if (norm.isEmpty()) return null
        val rules = listRules(c)
        for ((trig, act) in rules) {
            if (norm == trig || norm.startsWith("$trig ") || norm.contains(" $trig ")) {
                return act
            }
        }
        return null
    }

    fun formatRules(c: Context): Pair<String, String> {
        val rules = listRules(c)
        val prefs = c.getSharedPreferences("j", Context.MODE_PRIVATE)
        val config = buildString {
            append("Current Self-Settings:\n")
            append("• Language: ").append(prefs.getString("lang", "hi")).append("\n")
            append("• Speed: ").append(prefs.getFloat("rate", 1.0f)).append("x\n")
            append("• Brain Mode: ").append(prefs.getString("brain_mode", NetworkUtils.MODE_AUTO)).append("\n")
            append("• Default Message: ").append(prefs.getString("default_msg_channel", "whatsapp")).append("\n")
            append("• Direct Send (exact match): ").append(if (prefs.getBoolean("direct_send", false)) "ON" else "OFF").append("\n")
            append("• WhatsApp Auto-Send: ").append(if (prefs.getBoolean("wa_autosend", true)) "ON" else "OFF").append("\n")
            append("• Charge Alert: ").append(if (prefs.getBoolean("charge_alert_on", true)) "${prefs.getInt("charge_alert_pct", 80)}%" else "OFF").append("\n")
            val nick = MemoryStore.getUserName(c)
            if (nick.isNotBlank()) append("• Nickname: ").append(nick).append("\n")
            append("\nLearned Rules (${rules.size}):\n")
            if (rules.isEmpty()) {
                append("Abhi koi custom rule nahi hai.\nExample: \"jab main gym kahun to volume 90 karo aur spotify par phonk play karo\"")
            } else {
                rules.forEachIndexed { idx, (tr, ac) -> append("${idx + 1}. \"$tr\" → $ac\n") }
            }
        }
        return "Mere settings aur ${rules.size} custom rules screen par hain." to config.trim()
    }
}
