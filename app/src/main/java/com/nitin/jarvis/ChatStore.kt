package com.nitin.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class ChatEntry(
    val role: String,
    val text: String,
    val selectable: Boolean = false,
    val ts: Long = 0L
)

// Chat history phone par hi save hoti hai (searchable + timestamps + privacy wipe)
object ChatStore {
    private const val PREF = "sarvesh_chat"
    private const val KEY = "entries"
    private const val MAX_ENTRIES = 160

    private fun sp(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun load(c: Context): List<ChatEntry> {
        val out = ArrayList<ChatEntry>()
        val arr = try { JSONArray(sp(c).getString(KEY, "[]")) } catch (_: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val role = o.optString("r")
            val text = o.optString("t")
            if (text.isNotBlank() && (role == "u" || role == "a")) {
                out.add(ChatEntry(role, text, o.optBoolean("sel", false), o.optLong("ts", 0L)))
            }
        }
        return out
    }

    fun searchEntries(entries: List<ChatEntry>, query: String): List<ChatEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return entries
        return entries.filter { it.text.lowercase(Locale.ROOT).contains(q) }
    }

    fun search(c: Context, query: String): List<ChatEntry> = searchEntries(load(c), query)

    fun append(c: Context, role: String, text: String, selectable: Boolean = false) {
        if ((role != "u" && role != "a") || text.isBlank()) return
        val arr = try { JSONArray(sp(c).getString(KEY, "[]")) } catch (_: Exception) { JSONArray() }
        arr.put(
            JSONObject()
                .put("r", role)
                .put("t", text)
                .put("sel", selectable)
                .put("ts", System.currentTimeMillis())
        )
        while (arr.length() > MAX_ENTRIES) arr.remove(0)
        sp(c).edit().putString(KEY, arr.toString()).apply()
    }

    fun clear(c: Context) {
        sp(c).edit().remove(KEY).apply()
    }
}
