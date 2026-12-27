package com.nitin.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Offline notes aur user ki zaroori jaankari (naam, yaad rakhne wali baatein) phone par hi save hoti hain
object MemoryStore {
    private const val PREF = "sarvesh_memory"
    private const val KEY_NOTES = "notes"
    private const val KEY_NAME = "user_name"
    private const val MAX_NOTES = 100

    private fun sp(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun getUserName(c: Context): String = sp(c).getString(KEY_NAME, "") ?: ""

    fun setUserName(c: Context, name: String) {
        sp(c).edit().putString(KEY_NAME, name.trim().take(40)).apply()
    }

    private fun loadRaw(c: Context): JSONArray =
        try { JSONArray(sp(c).getString(KEY_NOTES, "[]")) } catch (_: Exception) { JSONArray() }

    private fun saveRaw(c: Context, arr: JSONArray) {
        sp(c).edit().putString(KEY_NOTES, arr.toString()).apply()
    }

    fun addNote(c: Context, text: String): Int {
        val clean = text.trim()
        if (clean.isEmpty()) return 0
        val arr = loadRaw(c)
        val obj = JSONObject()
            .put("text", clean)
            .put("ts", System.currentTimeMillis())
        arr.put(obj)
        while (arr.length() > MAX_NOTES) arr.remove(0)
        saveRaw(c, arr)
        return arr.length()
    }

    fun listNotes(c: Context): List<Pair<String, Long>> {
        val arr = loadRaw(c)
        val out = ArrayList<Pair<String, Long>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = o.optString("text")
            if (t.isNotBlank()) out.add(t to o.optLong("ts", 0L))
        }
        return out
    }

    fun deleteNote(c: Context, index1Based: Int): Boolean {
        val arr = loadRaw(c)
        val idx = index1Based - 1
        if (idx < 0 || idx >= arr.length()) return false
        arr.remove(idx)
        saveRaw(c, arr)
        return true
    }

    fun clearNotes(c: Context) {
        saveRaw(c, JSONArray())
    }

    fun formatNotes(c: Context, lang: String): Pair<String, String> {
        val notes = listNotes(c)
        val hi = lang == "hi"
        if (notes.isEmpty()) {
            val msg = if (hi) "अभी कोई नोट सेव नहीं है।" else "Abhi koi note save nahi hai."
            return msg to ""
        }
        val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        val detail = notes.mapIndexed { i, (t, ts) ->
            val whenStr = if (ts > 0L) " (${df.format(Date(ts))})" else ""
            "${i + 1}. $t$whenStr"
        }.joinToString("\n")
        val say = if (hi) "आपके ${notes.size} नोट सेव हैं।" else "Aapke ${notes.size} note save hain."
        return say to detail
    }

    fun contextSummary(c: Context): String {
        val parts = ArrayList<String>()
        val name = getUserName(c)
        if (name.isNotBlank()) parts.add("User ka naam: $name")
        val notes = listNotes(c).takeLast(5)
        if (notes.isNotEmpty()) {
            parts.add("Recent saved notes: " + notes.joinToString("; ") { it.first.take(80) })
        }
        return parts.joinToString(". ")
    }
}
