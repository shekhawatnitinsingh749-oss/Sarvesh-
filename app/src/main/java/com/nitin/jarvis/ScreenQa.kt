package com.nitin.jarvis

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class ScreenQaResult(val say: String, val detail: String, val suggestedTap: String = "")

// Real Screen Q&A Engine (replaces the old "Screen summary screen par hai!" placeholder!).
// Reads visible screen text + clickable options (excluding Sarvesh's own window & keyboard),
// then answers directly:
//   1. Math/arithmetic/comparison expressions -> exact solved answer offline
//   2. MCQs / Duolingo / trivia questions -> Gemini Vision/Text online, or offline vocab/knowledge/overlap
//   3. Specific questions about visible content ("kiski mail hai", "price kitna hai") -> direct matching answer
//   4. General screen summary -> speaks the REAL top content lines instead of boilerplate!
object ScreenQa {

    private val UI_NOISE = setOf(
        "back", "home", "recents", "menu", "more options", "navigate up",
        "search", "settings", "close", "share", "copy", "like", "comment"
    )

    // Built-in offline Duolingo starter vocab (Hindi<->English, Spanish<->English, French<->English)
    val DUOLINGO_VOCAB: Map<String, List<String>> = mapOf(
        "namaste" to listOf("hello", "hi", "greetings"),
        "नमस्ते" to listOf("hello", "hi"),
        "shukriya" to listOf("thank you", "thanks"),
        "dhanyavad" to listOf("thank you", "thanks"),
        "धन्यवाद" to listOf("thank you", "thanks"),
        "paani" to listOf("water"),
        "पानी" to listOf("water"),
        "chai" to listOf("tea"),
        "चाय" to listOf("tea"),
        "doodh" to listOf("milk"),
        "दूध" to listOf("milk"),
        "khana" to listOf("food", "eat", "meal"),
        "खाना" to listOf("food", "eat"),
        "ghar" to listOf("house", "home"),
        "घर" to listOf("house", "home"),
        "kitab" to listOf("book"),
        "किताब" to listOf("book"),
        "seb" to listOf("apple"),
        "सेब" to listOf("apple"),
        "ladka" to listOf("boy"),
        "लड़का" to listOf("boy"),
        "ladki" to listOf("girl"),
        "लड़की" to listOf("girl"),
        "aadmi" to listOf("man"),
        "आदमी" to listOf("man"),
        "aurat" to listOf("woman"),
        "औरत" to listOf("woman"),
        "haan" to listOf("yes"),
        "हाँ" to listOf("yes"),
        "nahi" to listOf("no"),
        "नहीं" to listOf("no"),
        "billi" to listOf("cat"),
        "बिल्ली" to listOf("cat"),
        "kutta" to listOf("dog"),
        "कुत्ता" to listOf("dog"),
        "dost" to listOf("friend"),
        "दोस्त" to listOf("friend"),
        "naam" to listOf("name"),
        "नाम" to listOf("name"),
        "mera" to listOf("my"),
        "मेरा" to listOf("my"),
        "aap" to listOf("you"),
        "आप" to listOf("you"),
        "main" to listOf("i", "am"),
        "मैं" to listOf("i"),
        "hola" to listOf("hello", "hi"),
        "adios" to listOf("goodbye", "bye"),
        "adiós" to listOf("goodbye", "bye"),
        "gracias" to listOf("thank you", "thanks"),
        "agua" to listOf("water"),
        "leche" to listOf("milk"),
        "pan" to listOf("bread"),
        "café" to listOf("coffee"),
        "cafe" to listOf("coffee"),
        "té" to listOf("tea"),
        "manzana" to listOf("apple"),
        "gato" to listOf("cat"),
        "perro" to listOf("dog"),
        "casa" to listOf("house", "home"),
        "libro" to listOf("book"),
        "niño" to listOf("boy", "child"),
        "niña" to listOf("girl"),
        "hombre" to listOf("man"),
        "mujer" to listOf("woman"),
        "sí" to listOf("yes"),
        "bonjour" to listOf("hello", "good morning"),
        "merci" to listOf("thank you", "thanks"),
        "eau" to listOf("water"),
        "lait" to listOf("milk"),
        "pain" to listOf("bread"),
        "chat" to listOf("cat"),
        "chien" to listOf("dog"),
        "maison" to listOf("house", "home"),
        "pomme" to listOf("apple")
    )

    // Pure JVM-testable offline Duo/MCQ option matcher
    fun solveOfflineQuiz(lines: List<String>, options: List<String>): String? {
        if (options.isEmpty()) return null
        val joined = lines.joinToString(" ").lowercase(Locale.ROOT)

        // Reverse lookup map too (English -> Hindi/Spanish/French)
        val optMap = options.associateBy { it.trim().lowercase(Locale.ROOT) }
        for ((src, targets) in DUOLINGO_VOCAB) {
            if (joined.contains(src)) {
                // Skip if src itself is an option and prompt asks to translate it
                val hit = targets.firstOrNull { optMap.containsKey(it) }
                if (hit != null) return optMap[hit]
            }
            if (targets.any { t -> t.length >= 3 && Regex("\\b${Regex.escape(t)}\\b").containsMatchIn(joined) }) {
                if (optMap.containsKey(src)) return optMap[src]
            }
        }
        return null
    }

    // Pure JVM-testable offline screen Q&A (no Android Context required!)
    fun answerOffline(
        userQuestion: String,
        appLabel: String,
        lines: List<String>,
        options: List<String>,
        lang: String
    ): ScreenQaResult {
        val hi = lang == "hi"
        val cleanLines = lines.map { it.trim() }
            .filter { it.length >= 2 && it.lowercase(Locale.ROOT) !in UI_NOISE }
            .distinct()

        if (cleanLines.isEmpty()) {
            val msg = if (hi) "स्क्रीन पर पढ़ने लायक टेक्स्ट नहीं मिला — शायद यह Canvas/Image ऐप है।"
            else "Screen par padhne layak text nahi mila — shayad ye canvas/image screen hai."
            return ScreenQaResult(msg, "")
        }

        // 1. Check if there is a math question right on screen!
        val mathHit = StreakPilot.extractAndSolveMath(cleanLines)
        if (mathHit != null) {
            val say = if (hi) "स्क्रीन का सवाल ${mathHit.expression} है — सही जवाब ${mathHit.answerText} है।"
            else "Screen par sawal '${mathHit.expression}' hai — sahi jawab '${mathHit.answerText}' hai!"
            val det = "App: $appLabel\nSawal: ${mathHit.expression}\nJawab: ${mathHit.answerText}"
            return ScreenQaResult(say, det, suggestedTap = mathHit.answerText)
        }

        // 2. Check offline Duolingo / vocab MCQ match
        val quizHit = solveOfflineQuiz(cleanLines, options)
        if (quizHit != null) {
            val say = if (hi) "सही जवाब '$quizHit' लग रहा है!" else "Sahi jawab '$quizHit' lag raha hai!"
            val det = "App: $appLabel\nScreen: ${cleanLines.take(5).joinToString(" | ")}\nMatch: $quizHit"
            return ScreenQaResult(say, det, suggestedTap = quizHit)
        }

        // 3. Check if screen contains a question or user asked a targeted question
        val qLow = userQuestion.lowercase(Locale.ROOT)
        val isGeneric = qLow.isBlank() || listOf(
            "read screen", "screen padh", "screen par kya", "kya dikh", "summarize", "sawal jawab",
            "स्क्रीन पढ़", "स्क्रीन पर क्या", "सवाल जवाब"
        ).any { qLow.contains(it) } && !qLow.contains("price") && !qLow.contains("kitn") && !qLow.contains("kaun") && !qLow.contains("kiski")

        val questionLine = cleanLines.firstOrNull { it.contains("?") }

        if (!isGeneric) {
            // Try OfflineMath / OfflineKnowledge on the screen question line or user query
            val probe = questionLine ?: userQuestion
            OfflineMath.tryEvaluate(probe, lang)?.let { (s, d) ->
                return ScreenQaResult(s, "App: $appLabel\n$d")
            }
            OfflineKnowledge.answer(probe, lang, "")?.let { (s, d) ->
                return ScreenQaResult(s, "App: $appLabel\n$d")
            }
            // Keyword match against visible lines (e.g. "price kitna hai", "otp", "sender")
            val stop = setOf("screen", "par", "mein", "hai", "kya", "ka", "ki", "ke", "batao", "do", "ye", "is", "sawal", "jawab", "answer", "what", "the", "on", "this")
            val kw = qLow.replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
                .split(Regex("\\s+")).filter { it.length >= 2 && it !in stop }
            val matched = cleanLines.filter { ln ->
                val ll = ln.lowercase(Locale.ROOT)
                kw.any { ll.contains(it) }
            }
            if (matched.isNotEmpty()) {
                val best = matched.take(3).joinToString(". ")
                return ScreenQaResult(best.take(200), "App: $appLabel\nMatches:\n• " + matched.take(8).joinToString("\n• "))
            }
        }

        // 4. Direct content-first summary (NEVER just "Screen summary screen par hai!")
        val topSpoken = buildString {
            if (appLabel.isNotBlank()) append(if (hi) "$appLabel खुला है। " else "$appLabel khula hai. ")
            if (questionLine != null) {
                append(if (hi) "सवाल दिख रहा है: ${questionLine.take(120)}. " else "Sawal dikh raha hai: ${questionLine.take(120)}. ")
            } else {
                append(cleanLines.take(3).joinToString(". ").take(170))
            }
            if (options.isNotEmpty()) {
                append(if (hi) " विकल्प: ${options.take(4).joinToString(", ")}." else " Options: ${options.take(4).joinToString(", ")}.")
            }
        }.trim()

        val detail = buildString {
            append("App: $appLabel\n\nVisible Screen:\n")
            cleanLines.take(16).forEach { append("• ").append(it.take(120)).append('\n') }
            if (options.isNotEmpty()) {
                append("\nClickable Options:\n").append(options.take(12).joinToString("  •  "))
            }
        }.trim()

        return ScreenQaResult(topSpoken, detail)
    }

    // Full Android Screen Q&A (uses Gemini Text/Vision when API key + internet are active, else rich offline engine!)
    fun answerLive(
        c: Context,
        userQuestion: String,
        acc: JarvisAccessibility,
        lang: String,
        tapAnswerIfFound: Boolean = false
    ): ScreenQaResult {
        val dump = acc.collectScreenDump() ?: return ScreenQaResult(
            if (lang == "hi") "अभी कोई दूसरी ऐप स्क्रीन पर नहीं दिखी।" else "Abhi koi dusri app screen par nahi dikhi.",
            ""
        )
        val appLabel = try {
            val ai = c.packageManager.getApplicationInfo(dump.pkg, 0)
            c.packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            dump.pkg.substringAfterLast('.')
        }

        val key = (c.getSharedPreferences("j", Context.MODE_PRIVATE).getString("key", "") ?: "")
            .filter { !it.isWhitespace() }
        val online = NetworkUtils.isOnline(c)
        val mode = NetworkUtils.brainMode(c)

        if (mode != NetworkUtils.MODE_OFFLINE && online && key.isNotBlank()) {
            val onlineAns = askGeminiScreen(key, userQuestion, appLabel, dump.lines, dump.clickables, null, lang)
            if (onlineAns != null) {
                if (tapAnswerIfFound && onlineAns.suggestedTap.isNotBlank()) {
                    acc.tapGameOption(onlineAns.suggestedTap, setOf(dump.pkg), ::isSensitiveTap)
                }
                return onlineAns
            }
        }

        val offline = answerOffline(userQuestion, appLabel, dump.lines, dump.clickables, lang)
        if (tapAnswerIfFound && offline.suggestedTap.isNotBlank()) {
            val tapped = acc.tapGameOption(offline.suggestedTap, setOf(dump.pkg), ::isSensitiveTap)
            if (tapped) {
                return offline.copy(say = offline.say + " (Maine tap bhi kar diya!)")
            }
        }
        return offline
    }

    private fun isSensitiveTap(lbl: String): Boolean =
        JarvisAccessibility.isBlockedSensitiveClick(lbl) || StreakPilot.isBlockedGamePromo(lbl)

    fun askGeminiScreen(
        key: String,
        userQuestion: String,
        appLabel: String,
        lines: List<String>,
        options: List<String>,
        screenshotBmp: Bitmap?,
        lang: String
    ): ScreenQaResult? {
        val rule = if (lang == "hi") "Shuddh simple Hindi (Devanagari) mein jawab do." else "Clear concise Hinglish (Roman) mein jawab do."
        val q = userQuestion.ifBlank { "Screen par jo bhi sawal ya important baat hai, uska seedha jawab do." }
        val sys = """Tum Sarvesh ho. User apne Android phone ki CURRENT SCREEN ke baare mein pooch raha hai.
$rule KABHI mat kaho ki 'screen summary screen par hai' — SEEDHA jawab bolkar do!
Sirf JSON return karo: {"say":"seedha 1-2 line ka jawab","detail":"poora explanation ya options","tap":"exact clickable option text agar koi sahi MCQ/button dabana ho warna empty"}"""
        val contentText = buildString {
            append("App: $appLabel\n")
            append("User question: $q\n")
            if (lines.isNotEmpty()) append("Visible text:\n").append(lines.take(45).joinToString("\n")).append('\n')
            if (options.isNotEmpty()) append("Clickable buttons/options:\n").append(options.take(25).joinToString(" | "))
        }
        val parts = JSONArray().put(JSONObject().put("text", contentText))
        if (screenshotBmp != null) {
            try {
                val bos = ByteArrayOutputStream()
                screenshotBmp.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                val b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
            } catch (_: Exception) {}
        }
        val bodyBase = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))

        for (model in listOf("gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-flash-latest")) {
            try {
                val gc = JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 480)
                if (model.startsWith("gemini-2.5-flash")) gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                val body = JSONObject(bodyBase.toString()).put("generationConfig", gc)
                val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.connectTimeout = 5000; conn.readTimeout = 11000
                conn.setRequestProperty("x-goog-api-key", key)
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                val resp = (if (code < 300) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                conn.disconnect()
                if (code in 200..299) {
                    val txt = JSONObject(resp).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")?.trim().orEmpty()
                    val s = txt.indexOf('{'); val e = txt.lastIndexOf('}')
                    if (s >= 0 && e > s) {
                        val obj = JSONObject(txt.substring(s, e + 1))
                        val say = obj.optString("say").trim()
                        val det = obj.optString("detail").trim()
                        val tap = obj.optString("tap").trim()
                        if (say.isNotBlank()) return ScreenQaResult(say, det, tap)
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    // Diagnostic fields for StreakPilot live HUD (never store secrets/keys!)
    @Volatile var lastGameAiError: String = ""
    @Volatile var lastGameAiModel: String = ""

    // Gemini-backed Duolingo / Matiks / Canvas Game Solver
    // Supports text-label taps, multi-word bank sequences, typing, AND Vision tap_xy (0..1000 normalized screen coordinates!)
    data class GameMove(
        val action: String,
        val targets: List<String> = emptyList(),
        val typeText: String = "",
        val reason: String = "",
        val tapX: Int = -1,
        val tapY: Int = -1
    )

    // Pure JVM-testable parser for Gemini game move JSON (handles markdown fences & tap_xy 0..1000 or 0..1 normalization)
    fun parseGameMoveJson(rawTxt: String): GameMove? {
        val cleaned = rawTxt.replace("```json", "", ignoreCase = true).replace("```", "").trim()
        val s = cleaned.indexOf('{')
        val e = cleaned.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try {
            val obj = JSONObject(cleaned.substring(s, e + 1))
            var action = obj.optString("action", "wait").lowercase(Locale.ROOT).trim()
            val arr = obj.optJSONArray("targets")
            val tgts = ArrayList<String>()
            if (arr != null) for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotBlank() && !isSensitiveTap(item)) tgts.add(item)
            }
            var tx = -1
            var ty = -1
            val xyArr = obj.optJSONArray("tap_xy")
            if (xyArr != null && xyArr.length() >= 2) {
                val rx = xyArr.optDouble(0, Double.NaN)
                val ry = xyArr.optDouble(1, Double.NaN)
                if (rx.isFinite() && ry.isFinite() && rx >= 0.0 && ry >= 0.0) {
                    val nx = if (rx <= 1.0 && ry <= 1.0 && (rx > 0.0 || ry > 0.0)) (rx * 1000.0).toInt() else rx.toInt()
                    val ny = if (rx <= 1.0 && ry <= 1.0 && (rx > 0.0 || ry > 0.0)) (ry * 1000.0).toInt() else ry.toInt()
                    tx = nx.coerceIn(5, 995)
                    ty = ny.coerceIn(5, 995)
                }
            }
            if (action == "tap" && tgts.isEmpty() && tx >= 0 && ty >= 0) {
                action = "tap_xy"
            }
            GameMove(action, tgts, obj.optString("text").trim(), obj.optString("reason").trim(), tx, ty)
        } catch (_: Exception) {
            null
        }
    }

    fun askGeminiGameMove(
        key: String,
        appLabel: String,
        lines: List<String>,
        options: List<String>,
        screenshotBmp: Bitmap?
    ): GameMove? {
        val hasImg = screenshotBmp != null
        val prompt = """You are playing $appLabel (a language, math, puzzle, or quiz game) on Android.
Read the visible text and clickable options${if (hasImg) " AND inspect the attached screenshot carefully" else ""}.
Choose the SINGLE NEXT SAFE MOVE to play and advance the game accurately.
Rules:
- NEVER tap Buy, Super, Max, Free Trial, Upgrade, Shop, Subscribe, Watch Ad, Pay, UPI, Premium, or Delete.
- If it is a listening or speaking exercise ("listen", "speak this"), return {"action":"tap","targets":["Can't listen now"]} or "Can't speak now".
- If there is a word-bank sentence translation, return {"action":"tap","targets":["word1","word2",...]} in EXACT order matching clickable options verbatim.
- If it is a multiple choice / math / pair match with a readable clickable label, return {"action":"tap","targets":["exact option text"]}.
- If an answer is already selected and CHECK / CONTINUE / NEXT / START is ready, return {"action":"tap","targets":["CHECK"]} or ["CONTINUE"] or ["START"].
- If it requires typing into a text box, return {"action":"type","text":"answer"}.
${if (hasImg) "- IMPORTANT FOR CANVAS/IMAGE/CUSTOM BUTTONS: If clickable labels are missing OR unreliable, return {\"action\":\"tap_xy\",\"tap_xy\":[x,y],\"reason\":\"...\"} where x=0..1000 (left to right) and y=0..1000 (top to bottom) pointing to the exact center of the right answer/button on the screenshot!\n" else ""}- Return ONLY valid JSON: {"action":"tap|tap_xy|type|wait","targets":[],"text":"","tap_xy":null,"reason":"short note"}

Visible text:
${lines.take(45).joinToString("\n")}

Clickable labels:
${options.take(40).joinToString(" | ")}"""

        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (screenshotBmp != null) {
            try {
                val bos = ByteArrayOutputStream()
                screenshotBmp.compress(Bitmap.CompressFormat.JPEG, 68, bos)
                val b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
            } catch (_: Exception) {}
        }
        val bodyBase = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))

        var lastErr = "No Gemini response"
        for (model in listOf("gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-flash-latest")) {
            try {
                val gc = JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 420)
                if (model.startsWith("gemini-2.5-flash")) gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                val body = JSONObject(bodyBase.toString()).put("generationConfig", gc)
                val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.connectTimeout = 4500; conn.readTimeout = 10000
                conn.setRequestProperty("x-goog-api-key", key)
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                val resp = (if (code < 300) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                conn.disconnect()
                if (code in 200..299) {
                    val txt = JSONObject(resp).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")?.trim().orEmpty()
                    val parsed = parseGameMoveJson(txt)
                    if (parsed != null) {
                        lastGameAiModel = model
                        lastGameAiError = "OK ($model)"
                        return parsed
                    }
                    lastErr = "Bad JSON ($model)"
                } else {
                    lastErr = when (code) {
                        400 -> "HTTP 400 (API key/req invalid)"
                        403 -> "HTTP 403 (API key restricted)"
                        404 -> "HTTP 404 ($model unavailable)"
                        429 -> "HTTP 429 (quota/rate limit)"
                        else -> "HTTP $code ($model)"
                    }
                }
            } catch (e: Exception) {
                lastErr = "Net err: ${(e.message ?: e.javaClass.simpleName).take(32)}"
            }
        }
        lastGameAiError = lastErr
        return null
    }
}
