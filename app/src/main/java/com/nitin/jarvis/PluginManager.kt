package com.nitin.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class SarveshPlugin(
    val id: String,
    val name: String,
    val trigger: String,
    val kind: String, // "macro" or "webhook"
    val payload: String, // macro commands separated by ';' OR https:// URL template with {{query}}
    val description: String = "",
    val method: String = "GET", // GET or POST for webhook
    val authHeader: String = "", // optional Authorization / API key header value
    val enabled: Boolean = true
)

data class PluginMatch(val plugin: SarveshPlugin, val query: String)

// Safe, extensible Plugin Engine for Sarvesh (no arbitrary code execution / no untrusted dex loading).
// Supports:
//  1) Macro plugins: voice trigger -> chained Sarvesh actions (e.g. "focus mode" -> "volume 20; 25 min timer")
//  2) Webhook/API plugins: voice trigger -> HTTPS GET/POST with {{query}} -> speaks & logs response
object PluginManager {
    private const val PREF = "sarvesh_plugins"
    private const val KEY = "items"

    val TEMPLATES: List<SarveshPlugin> = listOf(
        SarveshPlugin(
            id = "tpl_weather",
            name = "Live Weather",
            trigger = "mausam",
            kind = "webhook",
            payload = "https://wttr.in/{{query}}?format=3",
            description = "Kisi bhi shahar ka mausam (e.g. 'mausam Jaipur') — free, bina key!"
        ),
        SarveshPlugin(
            id = "tpl_wiki",
            name = "Wikipedia Quick Info",
            trigger = "wiki",
            kind = "webhook",
            payload = "https://en.wikipedia.org/api/rest_v1/page/summary/{{query}}",
            description = "Kisi bhi topic ka short summary (e.g. 'wiki Chandrayaan')"
        ),
        SarveshPlugin(
            id = "tpl_quote",
            name = "Daily Motivation",
            trigger = "motivation",
            kind = "webhook",
            payload = "https://zenquotes.io/api/random",
            description = "Har baar naya inspiring quote bolkar sunaye"
        ),
        SarveshPlugin(
            id = "tpl_focus",
            name = "Study Focus Macro",
            trigger = "focus mode",
            kind = "macro",
            payload = "volume 15; 25 min timer",
            description = "Offline: volume kam + 25 min Pomodoro timer"
        ),
        SarveshPlugin(
            id = "tpl_night",
            name = "Bedtime Macro",
            trigger = "sleep mode",
            kind = "macro",
            payload = "volume 10; torch off",
            description = "Offline: volume slow + torch off"
        ),
        SarveshPlugin(
            id = "tpl_telegram",
            name = "Custom Webhook / n8n / Zapier",
            trigger = "webhook",
            kind = "webhook",
            payload = "https://example.com/hook?q={{query}}",
            description = "Apna HTTPS webhook URL dalkar smart home / Zapier / Telegram jodein",
            method = "POST"
        )
    )

    // Pure JVM-testable validator (enforces HTTPS only on webhooks, non-empty trigger & payload)
    fun validate(name: String, trigger: String, kind: String, payload: String): String? {
        if (name.trim().length < 2) return "Plugin naam kam se kam 2 अक्षर ka ho."
        if (trigger.trim().length < 2) return "Voice trigger word zaroori hai (e.g. 'mausam')."
        if (kind != "macro" && kind != "webhook") return "Sirf 'macro' ya 'webhook' type allowed hai."
        val pay = payload.trim()
        if (pay.isEmpty()) return "Action commands ya HTTPS URL zaroori hai."
        if (kind == "webhook" && !pay.lowercase(Locale.ROOT).startsWith("https://")) {
            return "Security ke liye webhook URL 'https://' se shuru hona chahiye."
        }
        return null
    }

    // Pure JVM-testable trigger matcher returning plugin + trailing user query
    fun matchTrigger(plugins: List<SarveshPlugin>, rawText: String): PluginMatch? {
        val clean = rawText.trim()
        if (clean.isEmpty()) return null
        val low = clean.lowercase(Locale.ROOT)
        for (p in plugins.filter { it.enabled }.sortedByDescending { it.trigger.length }) {
            val trig = p.trigger.trim().lowercase(Locale.ROOT)
            if (trig.isBlank()) continue
            if (low == trig) return PluginMatch(p, "")
            if (low.startsWith("$trig ")) {
                return PluginMatch(p, clean.substring(trig.length).trim())
            }
            if (trig.length >= 4 && low.contains(" $trig ")) {
                val idx = low.indexOf(" $trig ")
                val after = clean.substring(idx + trig.length + 2).trim()
                return PluginMatch(p, after)
            }
            if (trig.length >= 4 && low.endsWith(" $trig")) {
                val before = clean.substring(0, low.length - trig.length).trim()
                return PluginMatch(p, before)
            }
        }
        return null
    }

    fun renderUrlTemplate(template: String, query: String): String {
        val encoded = try {
            URLEncoder.encode(query.ifBlank { "Jaipur" }, "UTF-8").replace("+", "%20")
        } catch (_: Exception) {
            query
        }
        return template.replace("{{query}}", encoded)
    }

    fun extractReadableResponse(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return "Plugin response khali mila."
        if (t.startsWith("{")) {
            return try {
                val o = JSONObject(t)
                for (k in listOf("extract", "say", "message", "text", "result", "answer", "summary", "quote", "q")) {
                    val v = o.optString(k).trim()
                    if (v.isNotBlank()) return v.take(360)
                }
                t.take(320)
            } catch (_: Exception) { t.take(320) }
        }
        if (t.startsWith("[")) {
            return try {
                val arr = JSONArray(t)
                val first = arr.optJSONObject(0)
                if (first != null) {
                    val q = first.optString("q").trim()
                    val a = first.optString("a").trim()
                    if (q.isNotBlank()) return if (a.isNotBlank()) "\"$q\" — $a" else q
                    for (k in listOf("text", "message", "title")) {
                        val v = first.optString(k).trim()
                        if (v.isNotBlank()) return v.take(320)
                    }
                }
                t.take(320)
            } catch (_: Exception) { t.take(320) }
        }
        return t.replace(Regex("\\s+"), " ").take(320)
    }

    fun serialize(list: List<SarveshPlugin>): String {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("trigger", p.trigger)
                    .put("kind", p.kind)
                    .put("payload", p.payload)
                    .put("description", p.description)
                    .put("method", p.method)
                    .put("authHeader", p.authHeader)
                    .put("enabled", p.enabled)
            )
        }
        return arr.toString()
    }

    fun deserialize(rawJson: String): List<SarveshPlugin> {
        val out = ArrayList<SarveshPlugin>()
        val arr = try { JSONArray(rawJson) } catch (_: Exception) { return out }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            val trigger = o.optString("trigger").trim()
            val kind = o.optString("kind", "macro").trim().lowercase(Locale.ROOT)
            val payload = o.optString("payload").trim()
            if (validate(name, trigger, kind, payload) != null) continue
            out.add(
                SarveshPlugin(
                    id = o.optString("id").ifBlank { "pl_${System.currentTimeMillis()}_$i" },
                    name = name,
                    trigger = trigger,
                    kind = kind,
                    payload = payload,
                    description = o.optString("description").trim(),
                    method = if (o.optString("method").equals("POST", true)) "POST" else "GET",
                    authHeader = o.optString("authHeader").trim(),
                    enabled = o.optBoolean("enabled", true)
                )
            )
        }
        return out
    }

    fun list(c: Context): List<SarveshPlugin> {
        val raw = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        return deserialize(raw)
    }

    fun saveAll(c: Context, items: List<SarveshPlugin>) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, serialize(items)).apply()
    }

    fun upsert(c: Context, plugin: SarveshPlugin): String? {
        val err = validate(plugin.name, plugin.trigger, plugin.kind, plugin.payload)
        if (err != null) return err
        val cur = list(c).toMutableList()
        val idx = cur.indexOfFirst { it.id == plugin.id || it.trigger.equals(plugin.trigger, true) }
        if (idx >= 0) cur[idx] = plugin else cur.add(0, plugin)
        saveAll(c, cur)
        return null
    }

    fun setEnabled(c: Context, id: String, enabled: Boolean) {
        val next = list(c).map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveAll(c, next)
    }

    fun delete(c: Context, id: String) {
        saveAll(c, list(c).filterNot { it.id == id })
    }

    fun importJson(c: Context, jsonText: String): Int {
        val incoming = deserialize(jsonText)
        if (incoming.isEmpty()) return 0
        var count = 0
        for (p in incoming) {
            if (upsert(c, p) == null) count++
        }
        return count
    }

    fun exportJson(c: Context): String = serialize(list(c))

    fun executeWebhook(plugin: SarveshPlugin, query: String): Result<String> {
        if (plugin.kind != "webhook") return Result.failure(IllegalArgumentException("Not a webhook plugin"))
        val urlStr = renderUrlTemplate(plugin.payload, query)
        if (!urlStr.lowercase(Locale.ROOT).startsWith("https://")) {
            return Result.failure(SecurityException("Only HTTPS URLs allowed"))
        }
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = plugin.method
                connectTimeout = 6000
                readTimeout = 9000
                setRequestProperty("Accept", "application/json, text/plain")
                if (plugin.authHeader.isNotBlank()) setRequestProperty("Authorization", plugin.authHeader)
            }
            if (plugin.method == "POST") {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val body = JSONObject().put("query", query).put("plugin", plugin.name).toString()
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val txt = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            if (code in 200..299) Result.success(extractReadableResponse(txt))
            else Result.failure(RuntimeException("Plugin HTTP $code"))
        } catch (e: Exception) {
            Result.failure(RuntimeException("Plugin network error: ${e.message ?: "offline"}"))
        }
    }

    fun execute(c: Context, plugin: SarveshPlugin, query: String, lang: String): Pair<String, String> {
        return if (plugin.kind == "macro") {
            val steps = plugin.payload.split(';').map { it.trim() }.filter { it.isNotBlank() }
            val logs = ArrayList<String>()
            for (step in steps) {
                val parsed = Local.parse(step, lang, MemoryStore.getUserName(c))
                val acts = parsed?.optJSONArray("actions")
                if (acts != null && acts.length() > 0) {
                    val r = Actions.run(c, acts.getJSONObject(0), lang)
                    logs.add("• $step → ${Actions.sayFor(listOf(r), "ok")}")
                } else if (parsed != null) {
                    logs.add("• $step → ${parsed.optString("say", "ok")}")
                } else {
                    logs.add("• $step → skipped")
                }
            }
            "${plugin.name} chala diya (${steps.size} steps)!" to logs.joinToString("\n")
        } else {
            if (!NetworkUtils.isOnline(c)) {
                return "Internet band hai — '${plugin.name}' ke liye online chahiye." to ""
            }
            executeWebhook(plugin, query).fold(
                onSuccess = { msg -> msg.take(190) to "[${plugin.name}]\n$msg" },
                onFailure = { e -> (e.message ?: "Plugin fail") to "" }
            )
        }
    }
}
