package com.nitin.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// PC-style multi-step routines / macros: built-in Morning, Study/Work, Night, Coding + user custom routines
object Workflows {
    private const val PREF = "sarvesh_workflows"
    private const val KEY = "custom"

    fun listCustom(c: Context): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val arr = try { JSONArray(c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]")) } catch (_: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            val steps = o.optString("steps").trim()
            if (name.isNotBlank() && steps.isNotBlank()) out.add(name to steps)
        }
        return out
    }

    fun saveCustom(c: Context, name: String, steps: String): Boolean {
        val nm = name.trim().lowercase(Locale.ROOT)
        val st = steps.trim()
        if (nm.isBlank() || st.isBlank()) return false
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY, "[]")) } catch (_: Exception) { JSONArray() }
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.optString("name").equals(nm, true)) next.put(o)
        }
        next.put(JSONObject().put("name", nm).put("steps", st))
        sp.edit().putString(KEY, next.toString()).apply()
        return true
    }

    fun deleteCustom(c: Context, name: String): Boolean {
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY, "[]")) } catch (_: Exception) { JSONArray() }
        val next = JSONArray()
        var found = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("name").equals(name.trim(), true)) found = true else next.put(o)
        }
        sp.edit().putString(KEY, next.toString()).apply()
        return found
    }

    fun splitSteps(raw: String): List<String> =
        raw.split(Regex("[;\\n]+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

    // Split natural chained commands like "torch on karo aur phir battery batao"
    fun splitChainedCommand(raw: String, splitOnAur: Boolean = false): List<String> {
        val trimmed = raw.trim()
        if (trimmed.contains(';')) return splitSteps(trimmed)
        val low = trimmed.lowercase(Locale.ROOT)
        // Do NOT split message/note/claude/rule-teach prompts that naturally contain "aur"
        val skipSplit = listOf(
            "message", "msg", "whatsapp", "sms", "yaad rakho", "note", "claude", "chatgpt", "gemini",
            "yaad dilao", "remind", "resume", "cover letter", "type ", "likho ",
            "jab main", "whenever i say", "जब मैं", "seekho", "sikho", "सीखो", "learn rule"
        )
        if (skipSplit.any { low.contains(it) }) return listOf(trimmed)
        val rx = if (splitOnAur) {
            Regex("\\s+(?:aur\\s+phir|aur\\s+fir|phir|fir|and\\s+then|then|aur|and|फिर|और\\s+फिर|और)\\s+", RegexOption.IGNORE_CASE)
        } else {
            Regex("\\s+(?:aur\\s+phir|aur\\s+fir|phir|fir|and\\s+then|then|फिर|और\\s+फिर)\\s+", RegexOption.IGNORE_CASE)
        }
        val parts = trimmed.split(rx)
            .map { it.trim() }
            .filter { it.length >= 2 }
        return if (parts.size in 2..5) parts else listOf(trimmed)
    }

    fun findStepsForRoutine(c: Context?, name: String): List<String>? {
        val key = name.lowercase(Locale.ROOT).trim()
        // Built-in routines
        when (key) {
            "morning", "subah" -> return listOf("__morning_brief")
            "study", "work", "focus" -> return listOf("volume 25", "25 minute ka timer", "mere notes dikhao")
            "night", "sleep" -> return listOf("torch off", "volume 15", "away mode on", "battery")
            "coding", "code" -> return listOf("file desk kholo")
        }
        if (c != null) {
            val found = listCustom(c).firstOrNull { it.first.equals(key, true) }
            if (found != null) return splitSteps(found.second)
        }
        return null
    }

    fun morningBrief(c: Context, lang: String): Pair<String, String> {
        val hi = lang == "hi"
        val nm = MemoryStore.getUserName(c)
        val greetName = if (nm.isNotBlank()) " $nm" else ""
        val time = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())
        val date = SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(Date())
        val h = ModelDownloadManager.deviceHealth(c)
        val tasksCount = Tasks.count(c)
        val notesCount = MemoryStore.listNotes(c).size
        val dmCount = SarveshNotificationListener.logCount(c)
        val (_, tasksDet) = Tasks.formatList(c, lang)
        val say = if (hi) {
            "सुप्रभात$greetName! अभी $time हुए हैं। $tasksCount टास्क और $notesCount नोट सेव हैं।"
        } else {
            "Good morning$greetName! Abhi $time hue hain. $tasksCount tasks aur $notesCount notes save hain."
        }
        val det = buildString {
            append("Morning Briefing — $date ($time)\n")
            append("• Free RAM: ${h.availRamMb} MB / ${h.totalRamMb} MB\n")
            append("• Free Storage: ${String.format(Locale.US, "%.1f", h.availStorageMb / 1024.0)} GB\n")
            append("• Saved Notes: $notesCount  |  Auto-DMs Logged: $dmCount\n")
            if (tasksCount > 0 && tasksDet.isNotBlank()) {
                append("\nScheduled Tasks:\n").append(tasksDet)
            }
        }
        return say to det
    }

    private const val PREF_LOGS = "sarvesh_workflow_logs"
    private const val KEY_LOGS = "entries"

    /** Pure JVM-testable conditional automation gate (battery<30, battery>80, charging, offline, online, night, morning). */
    fun evaluateCondition(
        conditionRaw: String,
        batteryPct: Int,
        charging: Boolean,
        online: Boolean,
        hourOfDay: Int
    ): Boolean {
        val c = conditionRaw.trim().lowercase(Locale.ROOT)
        if (c.isEmpty() || c == "always") return true
        Regex("battery\\s*<\\s*(\\d{1,3})").find(c)?.let { return batteryPct < it.groupValues[1].toInt() }
        Regex("battery\\s*>\\s*(\\d{1,3})").find(c)?.let { return batteryPct > it.groupValues[1].toInt() }
        return when (c) {
            "charging" -> charging
            "unplugged", "not_charging" -> !charging
            "offline" -> !online
            "online" -> online
            "night" -> hourOfDay >= 21 || hourOfDay < 6
            "morning" -> hourOfDay in 5..11
            else -> true
        }
    }

    fun logRun(c: Context, routineName: String, ok: Boolean, detail: String) {
        val sp = c.getSharedPreferences(PREF_LOGS, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_LOGS, "[]")) } catch (_: Exception) { JSONArray() }
        arr.put(
            JSONObject()
                .put("n", routineName.take(40))
                .put("ok", ok)
                .put("d", detail.take(180))
                .put("ts", System.currentTimeMillis())
        )
        while (arr.length() > 40) arr.remove(0)
        sp.edit().putString(KEY_LOGS, arr.toString()).apply()
    }

    fun loadLogs(c: Context): List<String> {
        val arr = try { JSONArray(c.getSharedPreferences(PREF_LOGS, Context.MODE_PRIVATE).getString(KEY_LOGS, "[]")) } catch (_: Exception) { JSONArray() }
        val df = SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH)
        val out = ArrayList<String>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val badge = if (o.optBoolean("ok")) "OK" else "FAIL"
            out.add("[$badge • ${df.format(Date(o.optLong("ts", 0L)))}] ${o.optString("n")}: ${o.optString("d")}")
        }
        return out
    }

    fun formatCustomList(c: Context): String {
        val list = listCustom(c)
        val builtIn = "• morning (date/time, RAM, tasks, notes)\n• study (volume 25, 25m timer, notes)\n• night (torch off, vol 15, Away Mode, battery)\n• coding (opens File Desk & HTML preview)"
        if (list.isEmpty()) return "Built-in Routines:\n$builtIn\n\nCustom routine add karne ke liye Control Center > PC Routines kholo."
        val customTxt = list.joinToString("\n") { "• ${it.first} → ${it.second}" }
        return "Built-in Routines:\n$builtIn\n\nCustom Routines:\n$customTxt"
    }
}
