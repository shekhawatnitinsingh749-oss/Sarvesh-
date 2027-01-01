package com.nitin.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class MemoryItem(
    val id: String,
    val text: String,
    val category: String, // note | preference | fact | project
    val ts: Long
)

/**
 * Advanced Long-Term Local Memory Store (v3.0).
 * Supports categories, search, edit, delete by ID, export, privacy toggle,
 * and query-relevant context retrieval — 100% private on device.
 */
object MemoryStore {
    private const val PREF = "sarvesh_memory"
    private const val KEY_NOTES = "notes"
    private const val KEY_NAME = "user_name"
    private const val KEY_ENABLED = "memory_enabled"
    private const val MAX_NOTES = 200
    val CATEGORIES = listOf("note", "preference", "fact", "project")

    private fun sp(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isMemoryEnabled(c: Context): Boolean = sp(c).getBoolean(KEY_ENABLED, true)

    fun setMemoryEnabled(c: Context, enabled: Boolean) {
        sp(c).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getUserName(c: Context): String = sp(c).getString(KEY_NAME, "") ?: ""

    fun setUserName(c: Context, name: String) {
        sp(c).edit().putString(KEY_NAME, name.trim().take(40)).apply()
    }

    private fun loadRaw(c: Context): JSONArray =
        try { JSONArray(sp(c).getString(KEY_NOTES, "[]")) } catch (_: Exception) { JSONArray() }

    private fun saveRaw(c: Context, arr: JSONArray) {
        sp(c).edit().putString(KEY_NOTES, arr.toString()).apply()
    }

    fun addNote(c: Context, text: String, category: String = "note"): Int {
        val clean = text.trim()
        if (clean.isEmpty()) return 0
        val cat = if (category.lowercase(Locale.ROOT) in CATEGORIES) category.lowercase(Locale.ROOT) else "note"
        val arr = loadRaw(c)
        val obj = JSONObject()
            .put("id", UUID.randomUUID().toString().take(8))
            .put("text", clean)
            .put("cat", cat)
            .put("ts", System.currentTimeMillis())
        arr.put(obj)
        while (arr.length() > MAX_NOTES) arr.remove(0)
        saveRaw(c, arr)
        return arr.length()
    }

    fun listItems(c: Context, categoryFilter: String = "all"): List<MemoryItem> {
        val arr = loadRaw(c)
        val out = ArrayList<MemoryItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = o.optString("text").trim()
            if (t.isBlank()) continue
            val cat = o.optString("cat", "note").ifBlank { "note" }
            if (categoryFilter != "all" && !cat.equals(categoryFilter, true)) continue
            val id = o.optString("id").ifBlank { "m$i" }
            out.add(MemoryItem(id, t, cat, o.optLong("ts", 0L)))
        }
        return out
    }

    fun listNotes(c: Context): List<Pair<String, Long>> =
        listItems(c).map { it.text to it.ts }

    fun searchItems(items: List<MemoryItem>, query: String): List<MemoryItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return items
        return items.filter {
            it.text.lowercase(Locale.ROOT).contains(q) || it.category.lowercase(Locale.ROOT).contains(q)
        }
    }

    fun search(c: Context, query: String): List<MemoryItem> = searchItems(listItems(c), query)

    fun updateItem(c: Context, id: String, newText: String, newCategory: String? = null): Boolean {
        val clean = newText.trim()
        if (clean.isEmpty()) return false
        val arr = loadRaw(c)
        var changed = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val oid = o.optString("id").ifBlank { "m$i" }
            if (oid == id) {
                o.put("id", oid)
                o.put("text", clean)
                if (newCategory != null && newCategory.lowercase(Locale.ROOT) in CATEGORIES) {
                    o.put("cat", newCategory.lowercase(Locale.ROOT))
                }
                o.put("ts", System.currentTimeMillis())
                changed = true
                break
            }
        }
        if (changed) saveRaw(c, arr)
        return changed
    }

    fun deleteById(c: Context, id: String): Boolean {
        val arr = loadRaw(c)
        val next = JSONArray()
        var removed = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val oid = o.optString("id").ifBlank { "m$i" }
            if (oid == id) removed = true else next.put(o)
        }
        if (removed) saveRaw(c, next)
        return removed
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

    fun exportText(c: Context): String {
        val items = listItems(c)
        val name = getUserName(c)
        return buildString {
            appendLine("=== SARVESH MEMORY EXPORT ===")
            if (name.isNotBlank()) appendLine("User: $name")
            appendLine("Total items: ${items.size}")
            val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH)
            items.forEachIndexed { i, it ->
                val d = if (it.ts > 0L) df.format(Date(it.ts)) else "-"
                appendLine("${i + 1}. [${it.category.uppercase(Locale.ROOT)}] ${it.text} ($d)")
            }
        }.trim()
    }

    fun formatNotes(c: Context, lang: String): Pair<String, String> {
        val notes = listItems(c)
        val hi = lang == "hi"
        if (notes.isEmpty()) {
            val msg = if (hi) "अभी कोई नोट सेव नहीं है।" else "Abhi koi note save nahi hai."
            return msg to ""
        }
        val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        val detail = notes.mapIndexed { i, item ->
            val whenStr = if (item.ts > 0L) " (${df.format(Date(item.ts))})" else ""
            val tag = if (item.category != "note") "[${item.category}] " else ""
            "${i + 1}. $tag${item.text}$whenStr"
        }.joinToString("\n")
        val say = if (hi) "आपके ${notes.size} नोट/मेमोरी सेव हैं।" else "Aapke ${notes.size} note/memory save hain."
        return say to detail
    }

    /** Pure JVM-testable keyword relevance scorer for context retrieval. */
    fun pickRelevantMemories(items: List<MemoryItem>, query: String, maxCount: Int = 5): List<MemoryItem> {
        if (items.isEmpty()) return emptyList()
        val qTokens = query.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}0-9]+"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 }
            .toSet()
        if (qTokens.isEmpty()) return items.takeLast(maxCount)
        return items.sortedByDescending { item ->
            val low = item.text.lowercase(Locale.ROOT)
            var score = if (item.category == "preference") 2 else 0
            for (tk in qTokens) if (low.contains(tk)) score += 4
            score * 1000L + (item.ts / 1_000_000L)
        }.take(maxCount)
    }

    fun contextSummary(c: Context, query: String = ""): String {
        if (!isMemoryEnabled(c)) return ""
        val parts = ArrayList<String>()
        val name = getUserName(c)
        if (name.isNotBlank()) parts.add("User ka naam: $name")
        val picked = pickRelevantMemories(listItems(c), query, maxCount = 5)
        if (picked.isNotEmpty()) {
            parts.add("Relevant memory: " + picked.joinToString("; ") { "[${it.category}] ${it.text.take(80)}" })
        }
        return parts.joinToString(". ")
    }
}
