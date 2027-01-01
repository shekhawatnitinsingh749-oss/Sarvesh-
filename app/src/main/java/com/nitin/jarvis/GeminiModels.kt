package com.nitin.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

// Future-proof Gemini API model router & auto-discovery (Sarvesh v2.9.11).
// Effective Dec 2026, gemini-2.5-flash is deprecated / 404 for newer keys;
// gemini-3.5-flash-lite & gemini-3.8-flash are the active replacements.
// On HTTP 404, queries GET /v1beta/models once to discover live generateContent models
// supported by the user's API key so Sarvesh never gets stuck on stale model IDs.
object GeminiModels {
    const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

    val DEFAULT_MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite",
        "gemini-3.8-flash",
        "gemini-flash-lite-latest",
        "gemini-flash-latest",
        "gemini-2.5-flash-lite"
    )

    private val EXCLUDED_KEYWORDS = listOf(
        "embedding", "imagen", "veo", "tts", "audio", "robotics",
        "computer-use", "decision", "aqa", "gemma", "learnlm",
        "banana", "image", "live", "moderation", "bisect", "whisper"
    )

    @Volatile private var cachedKeyHash: Int = 0
    @Volatile private var cachedWorkingModel: String = ""
    @Volatile private var discoveredModels: List<String> = emptyList()
    @Volatile private var lastDiscoverAtMs: Long = 0L
    @Volatile var lastDiscoveryError: String = ""

    private const val DISCOVER_COOLDOWN_MS = 10 * 60_000L

    private fun ensureKeyScope(key: String) {
        val h = key.hashCode()
        if (h != cachedKeyHash) {
            cachedKeyHash = h
            cachedWorkingModel = ""
            discoveredModels = emptyList()
            lastDiscoverAtMs = 0L
            lastDiscoveryError = ""
        }
    }

    fun getCandidates(key: String): List<String> {
        ensureKeyScope(key)
        val out = LinkedHashSet<String>()
        if (cachedWorkingModel.isNotBlank()) out.add(cachedWorkingModel)
        out.addAll(discoveredModels)
        out.addAll(DEFAULT_MODELS)
        return out.toList().take(6)
    }

    fun rememberSuccess(key: String, model: String) {
        ensureKeyScope(key)
        if (model.isNotBlank()) cachedWorkingModel = model
    }

    fun clearCache() {
        cachedKeyHash = 0
        cachedWorkingModel = ""
        discoveredModels = emptyList()
        lastDiscoverAtMs = 0L
        lastDiscoveryError = ""
    }

    // Apply model-family-safe thinkingConfig (never send deprecated thinkingBudget to 3.x/4.x models!).
    fun applyThinkingConfig(gc: JSONObject, model: String) {
        if (model.startsWith("gemini-2.5-flash")) {
            gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        }
    }

    // Sanitized short error string for HUD / DBG (never leaks API key!).
    fun summarizeApiError(code: Int, respBody: String, key: String, model: String): String {
        val apiMsg = try {
            JSONObject(respBody).optJSONObject("error")?.optString("message").orEmpty()
                .replace(key, "[redacted]")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(65)
        } catch (_: Exception) {
            ""
        }
        return when (code) {
            400 -> if (apiMsg.isNotBlank()) "HTTP 400: $apiMsg" else "HTTP 400 (API key/req invalid)"
            401 -> if (apiMsg.isNotBlank()) "HTTP 401: $apiMsg" else "HTTP 401 (unauthorized key)"
            403 -> if (apiMsg.isNotBlank()) "HTTP 403: $apiMsg" else "HTTP 403 (API key restricted)"
            404 -> if (apiMsg.isNotBlank()) "HTTP 404 ($model): $apiMsg" else "HTTP 404 ($model unavailable)"
            429 -> if (apiMsg.isNotBlank()) "HTTP 429: $apiMsg" else "HTTP 429 (quota/rate limit)"
            else -> if (apiMsg.isNotBlank()) "HTTP $code: $apiMsg" else "HTTP $code ($model)"
        }
    }

    // Pure JVM-testable parser & ranker for GET /v1beta/models JSON response.
    fun rankDiscoveredModels(rawJson: String): List<String> {
        val modelsArr: JSONArray = try {
            JSONObject(rawJson).optJSONArray("models") ?: return emptyList()
        } catch (_: Exception) {
            return emptyList()
        }
        val verRx = Regex("gemini-(\\d+)(?:\\.(\\d+))?")
        val scored = ArrayList<Pair<String, Int>>()
        for (i in 0 until modelsArr.length()) {
            val obj = modelsArr.optJSONObject(i) ?: continue
            val methods = obj.optJSONArray("supportedGenerationMethods") ?: continue
            var supportsGen = false
            for (j in 0 until methods.length()) {
                if (methods.optString(j) == "generateContent") {
                    supportsGen = true
                    break
                }
            }
            if (!supportsGen) continue
            val id = obj.optString("name").removePrefix("models/").trim()
            val low = id.lowercase(Locale.ROOT)
            if (!low.startsWith("gemini-")) continue
            if (EXCLUDED_KEYWORDS.any { low.contains(it) }) continue

            var score = when {
                low.contains("flash-lite") -> 100
                low.contains("flash") -> 85
                low.contains("helium") || low.contains("neon") -> 75
                low.contains("carbon") -> 65
                low.contains("pro") -> 40
                else -> 30
            }
            val vm = verRx.find(low)
            if (vm != null) {
                val maj = vm.groupValues[1].toIntOrNull() ?: 0
                val min = vm.groupValues[2].toIntOrNull() ?: 0
                score += maj * 10 + min
            }
            if (low.contains("preview") || low.contains("exp")) score -= 12
            if (Regex("-\\d{3}$|-\\d{2}-\\d{2}$|-\\d{4}$").containsMatchIn(low)) score -= 18
            if (low.contains("latest")) score -= 5
            scored.add(id to score)
        }
        return scored.sortedByDescending { it.second }.map { it.first }.distinct().take(6)
    }

    // Fetch live models once on 404 (rate-limited to once per 10 min per key).
    fun discoverModels(key: String, force: Boolean = false): List<String> {
        ensureKeyScope(key)
        val now = System.currentTimeMillis()
        if (!force && discoveredModels.isNotEmpty() && now - lastDiscoverAtMs < DISCOVER_COOLDOWN_MS) {
            return discoveredModels
        }
        if (!force && lastDiscoverAtMs > 0L && now - lastDiscoverAtMs < 60_000L) {
            return discoveredModels
        }
        lastDiscoverAtMs = now
        return try {
            val conn = URL("$BASE_URL/models?pageSize=100").openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 4500
            conn.readTimeout = 8000
            conn.setRequestProperty("x-goog-api-key", key)
            val code = conn.responseCode
            val resp = (if (code < 300) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            if (code in 200..299) {
                val ranked = rankDiscoveredModels(resp)
                discoveredModels = ranked
                lastDiscoveryError = if (ranked.isEmpty()) "No generateContent Gemini models found" else ""
                ranked
            } else {
                lastDiscoveryError = summarizeApiError(code, resp, key, "models.list")
                emptyList()
            }
        } catch (e: Exception) {
            lastDiscoveryError = "Discovery net err: ${(e.message ?: e.javaClass.simpleName).take(40)}"
            emptyList()
        }
    }
}
