package com.nitin.jarvis

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class MathSolveResult(val expression: String, val answerText: String)

// Autonomous Daily Streak Player & Safe Game Co-Pilot for Duolingo, Matiks, and custom apps.
// - Matiks: solves single-line, split-node, 3-term PEMDAS, missing-operand, %, fraction compare & word math;
//   taps MCQ button OR enters multi-digit answers on keypad (0..9 + OK/Submit).
// - Duolingo: skips listening/speaking prompts ("Can't listen now"), solves offline vocab MCQs,
//   AND when Gemini API key + internet are ON, plays word-bank translations, MCQs, pairs & typing quizzes
//   and taps CHECK -> CONTINUE automatically!
// - API 30+ Canvas fallback: reads visual canvas/game screens in memory (zero disk save) when online + API key.
// - Strict safety guard: NEVER clicks Super/Max/Trial/Buy/Pay/UPI/Shop/Watch Ad/Delete buttons!
object StreakPilot {
    private const val PREF = "sarvesh_streaks"
    private val h = Handler(Looper.getMainLooper())
    private var tickRunnable: Runnable? = null

    @Volatile var isActive: Boolean = false
    @Volatile var activeKey: String = ""
    @Volatile var activeApp: String = ""
    @Volatile var activePkg: String = ""
    @Volatile var statusText: String = "Idle"
    @Volatile var playedCount: Int = 0
    @Volatile var lastPkgSeen: String = ""
    @Volatile var lastNodeCount: Int = 0
    @Volatile var lastClickableCount: Int = 0
    @Volatile var lastAiDiag: String = ""
    @Volatile var lastMoveError: String = ""
    @Volatile private var queueKeys: ArrayDeque<String> = ArrayDeque()
    @Volatile private var startedAt: Long = 0L
    @Volatile private var lastSolvedExpr: String = ""
    @Volatile private var lastSolvedAt: Long = 0L
    @Volatile private var lastCanvasWarnAt: Long = 0L
    @Volatile private var lastAdvanceAt: Long = 0L
    @Volatile private var lastAiMoveAt: Long = 0L
    @Volatile private var lastScreenSig: String = ""
    @Volatile private var lastSucceededSig: String = ""
    @Volatile private var forceNextTick: Boolean = false
    @Volatile private var aiMoveInFlight: Boolean = false
    @Volatile private var keypadInFlight: Boolean = false
    private val failedSigCounts: MutableMap<String, Int> = mutableMapOf()
    private val matchedPairKeys: MutableSet<String> = mutableSetOf()
    private var activeAlertCb: ((String) -> Unit)? = null

    private const val POLL_MS = 850L
    private const val MAX_SESSION_MS = 12 * 60_000L
    @Volatile private var aiCooldownUntilMs: Long = 0L
    @Volatile private var ai429Count: Int = 0

    val KNOWN_DUOLINGO_PKGS = listOf("com.duolingo")
    val KNOWN_MATIKS_PKGS = listOf("com.matiks.app", "com.matiks", "in.matiks.app", "com.app.matiks", "com.matiks.math")

    private val SAFE_SKIP_AUDIO_LABELS = setOf(
        "can't listen now", "i can't listen now", "cant listen now",
        "can't speak now", "i can't speak now", "cant speak now",
        "skip for now",
        "अभी सुन नहीं सकते", "मैं अभी सुन नहीं सकता", "अभी सुन नहीं सकता",
        "अभी बोल नहीं सकते", "मैं अभी बोल नहीं सकता", "अभी बोल नहीं सकता"
    )

    val POST_ANSWER_SUBMIT_LABELS = setOf(
        "check", "continue", "next", "चेक", "चेक करें", "जाँचें", "जांचें",
        "आगे बढ़ें", "आगे चलें", "जारी रखें", "जारी रखो", "अगला"
    )

    private val CHECK_ONLY_LABELS = setOf("check", "चेक", "चेक करें", "जाँचें", "जांचें")

    private val SAFE_ADVANCE_LABELS = setOf(
        "start", "start lesson", "start +10 xp", "start +15 xp", "start +20 xp",
        "start +25 xp", "start +30 xp", "start +40 xp", "claim xp", "keep learning",
        "continue", "continue lesson", "continue anyway", "continue to lesson",
        "practice", "practice to earn hearts", "get started", "keep practicing",
        "next", "check", "got it", "no thanks", "no, thanks", "maybe later", "skip", "not now", "later",
        "play", "play now", "play again", "try again", "retry", "rematch", "new game",
        "begin", "start game", "daily challenge", "daily duel", "skip lesson",
        "start streak", "keep going", "claim", "ok", "okay", "done", "dismiss", "close",
        "शुरू करें", "चलो शुरू करें", "जारी रखें", "जारी रखो", "अगला", "अगला सबक",
        "खेलें", "फिर से खेलें", "आगे बढ़ें", "आगे चलें", "नहीं धन्यवाद", "चलो", "प्रैक्टिस",
        "चेक", "चेक करें", "जाँचें", "जांचें", "छोड़ें", "अभी नहीं", "ठीक है", "समझ गया", "समझ गए"
    ) + SAFE_SKIP_AUDIO_LABELS

    // Menu/Continue-only labels used on active quiz/sentence screens so we NEVER click CHECK before all answer words are tapped!
    private val SAFE_MENU_ONLY_LABELS = SAFE_ADVANCE_LABELS - CHECK_ONLY_LABELS

    private val SAFE_PREFIX_WORDS = setOf(
        "start", "continue", "check", "next", "claim", "practice", "play",
        "begin", "skip", "keep", "can't", "cant", "i can't", "no thanks", "maybe later",
        "शुरू", "जारी", "आगे", "जांच", "जाँच", "चेक"
    )

    private val BLOCKED_GAME_PROMOS = listOf(
        "try free", "free trial", "super duolingo", "duolingo max", "try super",
        "upgrade", "subscribe", "buy", "pay", "upi", "purchase", "checkout",
        "shop", "watch ad", "refill hearts", "get super", "delete", "uninstall",
        "reset", "logout", "sign out", "terms", "premium", "₹", "$", "rs."
    )

    private val STREAK_DONE_HINTS = listOf(
        "lesson complete", "streak extended", "day streak!",
        "keep your streak", "daily goal reached", "practice complete",
        "game over", "match complete", "victory!", "you won",
        "session complete", "streak saved", "सबक पूरा"
    )

    fun isBlockedGamePromo(label: String): Boolean {
        val l = label.lowercase(Locale.ROOT).trim()
        if (JarvisAccessibility.isBlockedSensitiveClick(l)) return true
        return BLOCKED_GAME_PROMOS.any { l.contains(it) }
    }

    // Pure JVM-testable Unicode NFC + nuqta + punctuation normalizer (fixes फ़ U+095E vs फ़ U+092B U+093C, जाँचें vs जांचें!)
    fun normalizeLabel(raw: String): String {
        val nfc = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFC)
            .replace("\u095E", "फ़")
            .replace("\u0958", "क़")
            .replace("\u0959", "ख़")
            .replace("\u095A", "ग़")
            .replace("\u095B", "ज़")
            .replace("\u095C", "ड़")
            .replace("\u095D", "ढ़")
            .replace("फ़", "फ")
            .replace("ज़", "ज")
            .replace("ँ", "ं")
        return nfc.lowercase(Locale.ROOT)
            .replace(Regex("(^|\\s)'+|'+(\\s|$)"), " ")
            .replace("'", "")
            .replace(Regex("[→➔➜►▶»✓✔!?.:,;·•|()\\[\\]{}\"“”‘’]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun matchesSafeLabel(candidate: String, allowedLabels: Set<String>): Boolean {
        val c = normalizeLabel(candidate)
        if (c.isBlank()) return false
        if (isBlockedGamePromo(candidate) || isBlockedGamePromo(c)) return false
        for (rawAllowed in allowedLabels) {
            val a = normalizeLabel(rawAllowed)
            if (a.isBlank()) continue
            if (c == a) return true
            if (a in SAFE_PREFIX_WORDS && (c.startsWith("$a ") || c.startsWith("$a+") || c.startsWith("$a-"))) {
                if (!c.contains("super") && !c.contains("trial") && !c.contains("max") && !c.contains("premium")) {
                    return true
                }
            }
            if (a.contains(' ') && a.length >= 8 && c.contains(a)) return true
        }
        return false
    }

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun yesterdayKey(): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -1)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    fun streakCount(c: Context, appKey: String): Int {
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val last = sp.getString("last_$appKey", "") ?: ""
        val cnt = sp.getInt("cnt_$appKey", 0)
        return if (last == todayKey() || last == yesterdayKey()) cnt else 0
    }

    fun isDoneToday(c: Context, appKey: String): Boolean {
        val last = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("last_$appKey", "") ?: ""
        return last == todayKey()
    }

    fun markDoneToday(c: Context, appKey: String): Int {
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val today = todayKey()
        val last = sp.getString("last_$appKey", "") ?: ""
        val old = sp.getInt("cnt_$appKey", 0)
        val next = when (last) {
            today -> old.coerceAtLeast(1)
            yesterdayKey() -> old + 1
            else -> 1
        }
        sp.edit().putString("last_$appKey", today).putInt("cnt_$appKey", next).apply()
        return next
    }

    fun resolvePackage(c: Context, appKey: String): Pair<String, String>? {
        val pm = c.packageManager
        val low = appKey.lowercase(Locale.ROOT).trim()
        val known = when (low) {
            "duolingo" -> KNOWN_DUOLINGO_PKGS
            "matiks" -> KNOWN_MATIKS_PKGS
            else -> emptyList()
        }
        for (pkg in known) {
            if (pm.getLaunchIntentForPackage(pkg) != null) {
                val lbl = when (low) { "duolingo" -> "Duolingo"; "matiks" -> "Matiks"; else -> appKey }
                return lbl to pkg
            }
        }
        return Match.app(c, appKey)
    }

    private fun normalizeOpToken(raw: String): String = when (raw.trim()) {
        "+", "＋" -> "+"
        "-", "−", "–" -> "-"
        "×", "✕", "✖", "*", "x", "X" -> "×"
        "÷", "/" -> "÷"
        else -> ""
    }

    // Detect Matiks-style tile equation builder boards (e.g. clickable ×, +, =, CLEAR + number tiles)
    fun isTileEquationScreen(options: List<String>): Boolean {
        if (options.size < 5) return false
        var hasEq = false
        var opCount = 0
        var numCount = 0
        for (raw in options) {
            val t = raw.trim()
            if (t == "=") hasEq = true
            else if (normalizeOpToken(t).isNotEmpty()) opCount++
            else if (t.toIntOrNull() != null && t.length <= 5) numCount++
        }
        return hasEq && opCount >= 1 && numCount >= 3
    }

    // Pure JVM-testable Matiks tile-equation solver: finds valid [a, op, b, "=", c] taps using DISTINCT clickable tiles
    fun findTileEquations(options: List<String>): List<List<String>> {
        val eqTok = options.firstOrNull { it.trim() == "=" }?.trim() ?: return emptyList()
        val ops = ArrayList<Pair<String, String>>() // (canonicalOp, rawLabel)
        val nums = ArrayList<Pair<Int, String>>()   // (intValue, rawLabel)
        val seenOps = HashSet<String>()
        for (raw in options) {
            val t = raw.trim()
            if (t.isBlank() || t == "=" || t.equals("clear", true)) continue
            val canon = normalizeOpToken(t)
            if (canon.isNotEmpty()) {
                if (seenOps.add(canon)) ops.add(canon to t)
            } else {
                val n = t.toIntOrNull()
                if (n != null && t.length <= 5) nums.add(n to t)
            }
        }
        if (ops.isEmpty() || nums.size < 3) return emptyList()

        val found = LinkedHashMap<String, Pair<List<String>, Int>>()
        for (i in nums.indices) {
            for (j in nums.indices) {
                if (j == i) continue
                for (k in nums.indices) {
                    if (k == i || k == j) continue
                    val (a, aLbl) = nums[i]
                    val (b, bLbl) = nums[j]
                    val (c, cLbl) = nums[k]
                    for ((canon, opLbl) in ops) {
                        val valid = when (canon) {
                            "+" -> a + b == c
                            "-" -> a - b == c
                            "×" -> a.toLong() * b.toLong() == c.toLong()
                            "÷" -> b != 0 && a % b == 0 && a / b == c
                            else -> false
                        }
                        if (valid) {
                            val seq = listOf(aLbl, opLbl, bLbl, eqTok, cLbl)
                            val key = seq.joinToString("|")
                            if (!found.containsKey(key)) {
                                var score = when (canon) { "×", "÷" -> 20; else -> 10 }
                                if ((canon == "×" || canon == "÷") && (a == 1 || b == 1)) score -= 12
                                if ((canon == "+" || canon == "-") && (a == 0 || b == 0)) score -= 12
                                found[key] = seq to score
                            }
                        }
                    }
                }
            }
        }
        return found.values.sortedByDescending { it.second }.map { it.first }
    }

    // Pure JVM-testable math solver for Matiks-style arithmetic, split-node, missing operand, PEMDAS, %, fraction compare & word math
    fun extractAndSolveMath(lines: List<String>, options: List<String> = emptyList()): MathSolveResult? {
        // Never stitch random tile labels (like "60", "+", "8") on a tile-equation board!
        if (options.isNotEmpty() && isTileEquationScreen(options)) return null
        val candidates = ArrayList<String>()
        for (raw in lines) {
            val cleaned = raw.trim().replace("−", "-").replace("–", "-").replace("✕", "×").replace("✖", "×")
            if (cleaned.isNotBlank()) candidates.add(cleaned)
        }
        // Stitch adjacent short tokens so split TextViews like ["12", "+", "7", "=", "?"] combine into "12 + 7 = ?"
        val shortTokens = candidates.filter { it.length <= 8 }
        for (i in 0 until shortTokens.size) {
            for (len in 3..5) {
                if (i + len <= shortTokens.size) {
                    val joined = shortTokens.subList(i, i + len).joinToString(" ")
                    if (joined.any { it in "+-×xX*÷/?_" }) candidates.add(joined)
                }
            }
        }

        val fracCmpRx = Regex("(\\d+)\\s*/\\s*(\\d+)\\s*[?_]+\\s*(\\d+)\\s*/\\s*(\\d+)")
        val cmpRx = Regex("^\\s*(-?\\d+(?:\\.\\d+)?)\\s*[?_]+\\s*(-?\\d+(?:\\.\\d+)?)\\s*$")
        val pctRx = Regex("(-?\\d+(?:\\.\\d+)?)\\s*%\\s*(?:of|का)\\s*(-?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
        val halfRx = Regex("\\bhalf\\s+of\\s+(-?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
        val doubleRx = Regex("\\bdouble\\s+(?:of\\s+)?(-?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
        val wordMulRx = Regex("(-?\\d+(?:\\.\\d+)?)\\s+times\\s+(-?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
        val missLeftRx = Regex("[?_]+\\s*([+\\-×xX*÷/])\\s*(-?\\d+(?:\\.\\d+)?)\\s*=\\s*(-?\\d+(?:\\.\\d+)?)")
        val missRightRx = Regex("(-?\\d+(?:\\.\\d+)?)\\s*([+\\-×xX*÷/])\\s*[?_]+\\s*=\\s*(-?\\d+(?:\\.\\d+)?)")
        val threeTermRx = Regex("(-?\\d+(?:\\.\\d+)?)\\s*([+\\-×xX*÷/])\\s*(-?\\d+(?:\\.\\d+)?)\\s*([+\\-×xX*÷/])\\s*(-?\\d+(?:\\.\\d+)?)")
        val binRx = Regex("(-?\\d+(?:\\.\\d+)?)\\s*([+\\-×xX*÷/])\\s*(-?\\d+(?:\\.\\d+)?)(?:\\s*=\\s*[?_]?)?")
        val sqRx = Regex("(-?\\d+)\\s*(?:²|\\^\\s*2)")
        val sqrtRx = Regex("[√]\\s*(\\d+(?:\\.\\d+)?)")

        for (line in candidates) {
            if (line.length !in 2..48) continue
            // Skip timer / clock / date lines like "12:30" or "2026-12-27"
            if (line.contains(':') || Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(line)) continue

            fracCmpRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val b = m.groupValues[2].toDoubleOrNull()?.takeIf { it != 0.0 } ?: return@let
                val c = m.groupValues[3].toDoubleOrNull() ?: return@let
                val d = m.groupValues[4].toDoubleOrNull()?.takeIf { it != 0.0 } ?: return@let
                val v1 = a / b; val v2 = c / d
                val sym = when { v1 > v2 + 1e-9 -> ">"; v1 < v2 - 1e-9 -> "<"; else -> "=" }
                return MathSolveResult(line, sym)
            }
            cmpRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val b = m.groupValues[2].toDoubleOrNull() ?: return@let
                val sym = when { a > b -> ">"; a < b -> "<"; else -> "=" }
                return MathSolveResult(line, sym)
            }
            pctRx.find(line)?.let { m ->
                val p = m.groupValues[1].toDoubleOrNull() ?: return@let
                val v = m.groupValues[2].toDoubleOrNull() ?: return@let
                return MathSolveResult(line, formatNum((p / 100.0) * v))
            }
            halfRx.find(line)?.let { m ->
                val v = m.groupValues[1].toDoubleOrNull() ?: return@let
                return MathSolveResult(line, formatNum(v / 2.0))
            }
            doubleRx.find(line)?.let { m ->
                val v = m.groupValues[1].toDoubleOrNull() ?: return@let
                return MathSolveResult(line, formatNum(v * 2.0))
            }
            wordMulRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val b = m.groupValues[2].toDoubleOrNull() ?: return@let
                return MathSolveResult(line, formatNum(a * b))
            }
            missLeftRx.find(line)?.let { m ->
                val op = m.groupValues[1]
                val b = m.groupValues[2].toDoubleOrNull() ?: return@let
                val res = m.groupValues[3].toDoubleOrNull() ?: return@let
                val ans = when (op) {
                    "+" -> res - b
                    "-" -> res + b
                    "×", "x", "X", "*" -> if (b == 0.0) return@let else res / b
                    "÷", "/" -> res * b
                    else -> return@let
                }
                if (ans.isFinite()) return MathSolveResult(line, formatNum(ans))
            }
            missRightRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val op = m.groupValues[2]
                val res = m.groupValues[3].toDoubleOrNull() ?: return@let
                val ans = when (op) {
                    "+" -> res - a
                    "-" -> a - res
                    "×", "x", "X", "*" -> if (a == 0.0) return@let else res / a
                    "÷", "/" -> if (res == 0.0) return@let else a / res
                    else -> return@let
                }
                if (ans.isFinite()) return MathSolveResult(line, formatNum(ans))
            }
            sqrtRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                return MathSolveResult(line, formatNum(kotlin.math.sqrt(a)))
            }
            sqRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                return MathSolveResult(line, formatNum(a * a))
            }
            threeTermRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val op1 = m.groupValues[2]
                val b = m.groupValues[3].toDoubleOrNull() ?: return@let
                val op2 = m.groupValues[4]
                val c = m.groupValues[5].toDoubleOrNull() ?: return@let
                val ans = evalThreeTerm(a, op1, b, op2, c) ?: return@let
                if (ans.isFinite()) return MathSolveResult("${m.groupValues[1]} $op1 ${m.groupValues[3]} $op2 ${m.groupValues[5]}", formatNum(ans))
            }
            binRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val op = m.groupValues[2]
                val b = m.groupValues[3].toDoubleOrNull() ?: return@let
                val ans = applyOp(a, op, b) ?: return@let
                if (ans.isFinite()) return MathSolveResult("${m.groupValues[1]} $op ${m.groupValues[3]}", formatNum(ans))
            }
        }
        return null
    }

    private fun isMulDiv(op: String) = op in listOf("×", "x", "X", "*", "÷", "/")

    private fun applyOp(a: Double, op: String, b: Double): Double? = when (op) {
        "+" -> a + b
        "-" -> a - b
        "×", "x", "X", "*" -> a * b
        "÷", "/" -> if (b == 0.0) null else a / b
        else -> null
    }

    private fun evalThreeTerm(a: Double, op1: String, b: Double, op2: String, c: Double): Double? {
        return if (!isMulDiv(op1) && isMulDiv(op2)) {
            val right = applyOp(b, op2, c) ?: return null
            applyOp(a, op1, right)
        } else {
            val left = applyOp(a, op1, b) ?: return null
            applyOp(left, op2, c)
        }
    }

    private fun formatNum(v: Double): String {
        val rounded = v.roundToInt()
        return if (abs(v - rounded) < 1e-6) rounded.toString()
        else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
    }

    fun startQueue(c: Context, apps: List<String>, alert: (String) -> Unit): String {
        val clean = apps.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return "!Koi app select nahi hua."
        if (clean.size == 1 && clean[0] == "current") return attachCurrentApp(c, alert)
        stop(silent = true)
        queueKeys = ArrayDeque(clean)
        val first = queueKeys.removeFirst()
        return startSingle(c, first, alert)
    }

    fun attachCurrentApp(c: Context, alert: (String) -> Unit): String {
        val acc = JarvisAccessibility.inst
        if (acc == null) {
            statusText = "Accessibility OFF — Settings mein OFF→ON karein!"
            FloatingSidebarService.refreshState()
            return "!Auto-play ke liye Accessibility ON (ya OFF→ON) karein, phir game khol kar 'game khelo' bolein."
        }
        val fgPkg = acc.currentForegroundPackage()
        if (fgPkg.isBlank() || JarvisAccessibility.isLauncherPackage(fgPkg) || fgPkg == c.packageName) {
            statusText = "Koi game screen par nahi mila (fg=${fgPkg.ifBlank { "none" }})"
            FloatingSidebarService.refreshState()
            return "!Pehle game app kholo, phir 'ye game khelo' kaho (ya sidha 'Duolingo khelo' / 'Matiks khelo' kaho)."
        }
        val label = try {
            val ai = c.packageManager.getApplicationInfo(fgPkg, 0)
            c.packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            fgPkg.substringAfterLast('.')
        }
        val appKey = when {
            fgPkg.lowercase(Locale.ROOT).contains("duolingo") -> "duolingo"
            fgPkg.lowercase(Locale.ROOT).contains("matiks") -> "matiks"
            else -> "current"
        }
        stop(silent = true)
        return beginSession(c.applicationContext, appKey, label, fgPkg, alert, launched = false)
    }

    fun triggerStepNow(c: Context, alert: (String) -> Unit): String {
        if (!isActive) return attachCurrentApp(c, alert)
        lastScreenSig = ""
        lastSucceededSig = ""
        lastAiMoveAt = 0L
        lastSolvedAt = 0L
        lastAdvanceAt = 0L
        forceNextTick = true
        statusText = "$activeApp: abhi move try kar raha hoon…"
        FloatingSidebarService.refreshState()
        tickRunnable?.let {
            h.removeCallbacks(it)
            h.post(it)
        }
        return "=$activeApp par turant move try kiya!"
    }

    fun buildDebugReport(c: Context): String {
        val appCtx = c.applicationContext
        val prefs = appCtx.getSharedPreferences("j", Context.MODE_PRIVATE)
        val keyLen = (prefs.getString("key", "") ?: "").filter { !it.isWhitespace() }.length
        val acc = JarvisAccessibility.inst
        val accSet = JarvisAccessibility.isEnabledInSettings(appCtx)
        val overlay = android.provider.Settings.canDrawOverlays(appCtx)
        val online = NetworkUtils.isOnline(appCtx)
        val mode = NetworkUtils.brainMode(appCtx)
        val liveDump = acc?.collectScreenDump(emptySet())
        val cdLeft = ((aiCooldownUntilMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
        return buildString {
            appendLine("=== SARVESH GAME DEBUG v${BuildConfig.VERSION_NAME} ===")
            appendLine("SDK: ${Build.VERSION.SDK_INT} | AccSetting: $accSet | AccConn: ${acc != null} | Overlay: $overlay")
            appendLine("Online: $online | Mode: $mode | GeminiKey: ${if (keyLen > 0) "SET($keyLen chars)" else "MISSING"}")
            appendLine("Active: $isActive | App: $activeApp ($activeKey) | TargetPkg: $activePkg")
            appendLine("LastPkg: $lastPkgSeen | Nodes: $lastNodeCount | Clicks: $lastClickableCount | Moves: $playedCount")
            appendLine("Status: $statusText | AiCooldown: ${cdLeft}s")
            appendLine("LastAction: ${JarvisAccessibility.lastActionDiag}")
            appendLine("LastGesture: ${JarvisAccessibility.lastGestureDiag.ifBlank { "none" }}")
            appendLine("LastAI: ${ScreenQa.lastGameAiError.ifBlank { lastAiDiag.ifBlank { "none" } }} | Model: ${ScreenQa.lastGameAiModel.ifBlank { "none" }}")
            if (liveDump != null) {
                val tileFlag = isTileEquationScreen(liveDump.clickables)
                val sentFlag = ScreenQa.isSentenceTranslationScreen(liveDump.lines, liveDump.clickables)
                val pairsFlag = ScreenQa.isMatchPairsScreen(liveDump.lines)
                appendLine("LivePkg: ${liveDump.pkg} | HasEdit: ${liveDump.hasEditable} | TileEq: $tileFlag | Sent: $sentFlag | Pairs: $pairsFlag")
                appendLine("LiveLines(${liveDump.lines.size}): ${liveDump.lines.take(16).joinToString(" | ")}")
                appendLine("LiveClicks(${liveDump.clickables.size}): ${liveDump.clickables.take(14).joinToString(" | ")}")
            } else {
                appendLine("LiveDump: null")
            }
        }.trim()
    }

    fun startSingle(c: Context, appKeyRaw: String, alert: (String) -> Unit): String {
        val appKey = appKeyRaw.lowercase(Locale.ROOT).trim()
        if (appKey == "current") return attachCurrentApp(c, alert)
        val resolved = resolvePackage(c, appKey)
        if (resolved == null) {
            statusText = "$appKey phone par installed nahi mila."
            if (queueKeys.isNotEmpty()) {
                val next = queueKeys.removeFirst()
                val nextMsg = startSingle(c, next, alert)
                return "!$appKey nahi mila. $nextMsg"
            }
            return "!$appKey app phone par nahi mila. Play Store se install karke dobara try karo."
        }
        val (label, pkg) = resolved
        val li = c.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return "!$label launch nahi ho paya."

        try {
            val acc = JarvisAccessibility.inst
            if (acc != null) acc.startActivity(li) else c.startActivity(li)
        } catch (e: Exception) {
            return "!$label open fail: ${e.message ?: "error"}"
        }
        return beginSession(c.applicationContext, appKey, label, pkg, alert, launched = true)
    }

    private fun beginSession(
        appCtx: Context,
        appKey: String,
        label: String,
        pkg: String,
        alert: (String) -> Unit,
        launched: Boolean
    ): String {
        isActive = true
        activeKey = appKey
        activeApp = label
        activePkg = pkg
        activeAlertCb = alert
        startedAt = System.currentTimeMillis()
        playedCount = 0
        lastPkgSeen = ""
        lastNodeCount = 0
        lastClickableCount = 0
        lastAiDiag = ""
        lastMoveError = ""
        lastSolvedExpr = ""
        lastSolvedAt = 0L
        lastCanvasWarnAt = 0L
        lastAdvanceAt = 0L
        lastAiMoveAt = 0L
        lastScreenSig = ""
        lastSucceededSig = ""
        forceNextTick = false
        aiMoveInFlight = false
        keypadInFlight = false
        aiCooldownUntilMs = 0L
        ai429Count = 0
        failedSigCounts.clear()
        matchedPairKeys.clear()
        statusText = if (launched) "$label khul gaya — Auto-Player ON…" else "$label se jud gaya — Auto-Player ON…"

        if (android.provider.Settings.canDrawOverlays(appCtx) && !FloatingSidebarService.isRunning) {
            FloatingSidebarService.start(appCtx)
        }
        FloatingSidebarService.refreshState()

        val prefs = appCtx.getSharedPreferences("j", Context.MODE_PRIVATE)
        val autoAdvance = prefs.getBoolean("pilot_auto_advance", true)
        val autoMath = prefs.getBoolean("pilot_auto_math", true)

        tickRunnable?.let { h.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (!isActive) return
                val now = System.currentTimeMillis()
                if (now - startedAt > MAX_SESSION_MS) {
                    val nm = activeApp
                    val cnt = playedCount
                    stop(silent = true)
                    val msg = "$nm Auto-Player 12 min baad ruka ($cnt moves khele)."
                    statusText = msg
                    Tasks.notify(appCtx, "Streak Pilot", msg)
                    alert(msg)
                    FloatingSidebarService.refreshState()
                    return
                }
                val acc = JarvisAccessibility.inst
                if (acc == null) {
                    statusText = "Acc OFF — Settings mein OFF→ON karein!"
                    FloatingSidebarService.refreshState()
                    h.postDelayed(this, 1800L)
                    return
                }
                if (aiMoveInFlight || keypadInFlight) {
                    h.postDelayed(this, 500L)
                    return
                }

                // Prefer target package, but fall back to foreground non-system app so package variants/WebViews NEVER silently drop ticks!
                var dump = acc.collectScreenDump(setOf(activePkg))
                if (dump == null || (dump.lines.isEmpty() && dump.clickables.isEmpty())) {
                    val fgDump = acc.collectScreenDump(emptySet())
                    if (fgDump != null &&
                        fgDump.pkg != appCtx.packageName &&
                        !JarvisAccessibility.isLauncherPackage(fgDump.pkg) &&
                        !JarvisAccessibility.isIgnoredOverlayPackage(fgDump.pkg, appCtx.packageName)) {
                        dump = fgDump
                        val fgLow = fgDump.pkg.lowercase(Locale.ROOT)
                        if (activeKey == "current" || fgLow.contains("matiks") || fgLow.contains("duolingo")) {
                            activePkg = fgDump.pkg
                        }
                    }
                }

                if (dump == null) {
                    val fg = acc.currentForegroundPackage().ifBlank { "none" }
                    statusText = "Wait $activeApp screen (fg=$fg)"
                    FloatingSidebarService.refreshState()
                    h.postDelayed(this, POLL_MS)
                    return
                }

                val targetPkgs = setOf(dump.pkg)
                lastPkgSeen = dump.pkg
                lastNodeCount = dump.lines.size
                lastClickableCount = dump.clickables.size
                val lines = dump.lines
                val options = dump.clickables
                val low = lines.joinToString(" ").lowercase(Locale.ROOT)
                val screenSig = (dump.pkg + "||" + lines.take(10).joinToString("|") + "||" + options.take(10).joinToString("|")).hashCode().toString()
                val isForce = forceNextTick
                forceNextTick = false

                // 1. Detect lesson / match completion & increment streak (skip early popups)
                if (STREAK_DONE_HINTS.any { low.contains(it) } && (now - startedAt > 9000L)) {
                    val doneKey = if (activeKey == "current") dump.pkg else activeKey
                    val cnt = markDoneToday(appCtx, doneKey)
                    val doneMsg = "Badhai! $activeApp complete ($playedCount moves) — Streak: $cnt din!"
                    statusText = doneMsg
                    Tasks.notify(appCtx, "$activeApp Streak Done ($cnt d)", doneMsg)
                    alert(doneMsg)
                    if (queueKeys.isNotEmpty()) {
                        val nextApp = queueKeys.removeFirst()
                        h.postDelayed({ startSingle(appCtx, nextApp, alert) }, 2200L)
                        return
                    }
                    stop(silent = true)
                    statusText = doneMsg
                    FloatingSidebarService.refreshState()
                    return
                }

                // 2. Skip listening/speaking prompts immediately in Duolingo so quiz keeps rolling hands-free!
                if ((activeKey == "duolingo" || dump.pkg.contains("duolingo")) && autoAdvance) {
                    val skipped = acc.clickSafeButtonFiltered(SAFE_SKIP_AUDIO_LABELS, targetPkgs, ::isBlockedGamePromo, preferGesture = true)
                    if (skipped) {
                        lastAdvanceAt = now
                        lastSucceededSig = screenSig
                        statusText = "Duo: audio/speak skip → next"
                        FloatingSidebarService.refreshState()
                        h.postDelayed(this, 850L)
                        return
                    }
                }

                // 3. Offline math solver (Matiks MCQ/keypad, Duolingo Math, or any open math quiz!)
                val apiKey = (prefs.getString("key", "") ?: "").filter { !it.isWhitespace() }
                val aiCooldownLeftSec = ((aiCooldownUntilMs - now) / 1000L).coerceAtLeast(0L)
                val canUseAi = NetworkUtils.brainMode(appCtx) != NetworkUtils.MODE_OFFLINE &&
                    NetworkUtils.isOnline(appCtx) && apiKey.isNotBlank() &&
                    now >= aiCooldownUntilMs
                val isTileEq = isTileEquationScreen(options)
                val isPairs = (activeKey == "duolingo" || activeKey == "current") && ScreenQa.isMatchPairsScreen(lines)
                val isSent = !isPairs && (activeKey == "duolingo" || activeKey == "current") && ScreenQa.isSentenceTranslationScreen(lines, options)
                val isDuoImg = !isPairs && (activeKey == "duolingo" || activeKey == "current") && ScreenQa.isDuoImageQuizScreen(lines)
                if (!isPairs && matchedPairKeys.isNotEmpty()) matchedPairKeys.clear()

                if (autoMath && !isTileEq && !isSent && !isPairs && (activeKey == "matiks" || activeKey == "duolingo" || activeKey == "current" || low.contains("matiks"))) {
                    val solved = extractAndSolveMath(lines, options)
                    if (solved != null && (isForce || solved.expression != lastSolvedExpr || now - lastSolvedAt > 1400L)) {
                        lastSolvedExpr = solved.expression
                        lastSolvedAt = now
                        if (acc.tapGameOption(solved.answerText, targetPkgs, ::isBlockedGamePromo, preferGesture = true)) {
                            playedCount++
                            lastSucceededSig = screenSig
                            statusText = "#$playedCount: ${solved.expression} = ${solved.answerText} (tap)"
                            FloatingSidebarService.refreshState()
                            h.postDelayed({
                                acc.clickSafeButtonFiltered(POST_ANSWER_SUBMIT_LABELS, targetPkgs, ::isBlockedGamePromo, preferGesture = true)
                            }, 340L)
                            h.postDelayed(this, 680L)
                            return
                        } else {
                            keypadInFlight = true
                            acc.tapKeypadSequence(solved.answerText, targetPkgs, ::isBlockedGamePromo) { ok ->
                                keypadInFlight = false
                                if (ok) {
                                    playedCount++
                                    lastSucceededSig = screenSig
                                    statusText = "#$playedCount: ${solved.expression} = ${solved.answerText} (keys)"
                                } else {
                                    failedSigCounts[screenSig] = (failedSigCounts[screenSig] ?: 0) + 1
                                    statusText = "Math ${solved.expression}=${solved.answerText} (tap miss→AI)"
                                }
                                FloatingSidebarService.refreshState()
                            }
                            h.postDelayed(this, 850L)
                            return
                        }
                    }
                }

                // 3b. Matiks Tile-Equation board solver (taps [a, op, b, "=", c] when unique OR when AI is offline/in cooldown!)
                if (autoMath && isTileEq && (isForce || screenSig != lastSucceededSig)) {
                    val eqs = findTileEquations(options)
                    if (eqs.size == 1 || (!canUseAi && eqs.isNotEmpty())) {
                        val seq = eqs[0]
                        statusText = "Tile eq: ${seq.joinToString(" ")}"
                        FloatingSidebarService.refreshState()
                        executeTapSequence(acc, ScreenQa.GameMove("tap", seq, reason = "tile_eq"), screenSig, targetPkgs)
                        h.postDelayed(this, 2050L)
                        return
                    }
                }

                // 4. Offline Duolingo solver: Match-Pairs (even pairs ONLY), exact full-sentence word-bank, OR single-word MCQ!
                if ((activeKey == "duolingo" || activeKey == "current") && lines.size >= 2 && (isForce || screenSig != lastSucceededSig)) {
                    if (isPairs) {
                        val pairSeq = ScreenQa.solveOfflineMatchPairs(lines, options, matchedPairKeys)
                        if (pairSeq.size >= 2 && pairSeq.size % 2 == 0) {
                            statusText = "Pairs: ${pairSeq.size / 2} jodiyaan mila raha hoon…"
                            FloatingSidebarService.refreshState()
                            executeTapSequence(
                                acc,
                                ScreenQa.GameMove("tap", pairSeq, reason = "offline_pairs"),
                                screenSig,
                                targetPkgs,
                                allowSubmit = false,
                                stepDelayMs = 360L,
                                markSucceeded = false,
                                onComplete = {
                                    for (i in 0 until pairSeq.size step 2) {
                                        matchedPairKeys.add(ScreenQa.canonicalPairKey(pairSeq[i], pairSeq[i + 1]))
                                    }
                                }
                            )
                            h.postDelayed(this, 390L * pairSeq.size + 650L)
                            return
                        }
                    } else if (isSent) {
                        val sentWords = ScreenQa.solveOfflineSentence(lines, options)
                        if (sentWords != null) {
                            statusText = "Sentence: ${sentWords.joinToString(" ")}"
                            FloatingSidebarService.refreshState()
                            executeTapSequence(acc, ScreenQa.GameMove("tap", sentWords, reason = "offline_sent"), screenSig, targetPkgs)
                            h.postDelayed(this, 300L * sentWords.size + 700L)
                            return
                        }
                    } else {
                        val quizAns = ScreenQa.solveOfflineQuiz(lines, options)
                        if (quizAns != null && acc.tapGameOption(quizAns, targetPkgs, ::isBlockedGamePromo, preferGesture = true)) {
                            lastSucceededSig = screenSig
                            playedCount++
                            statusText = "#$playedCount: vocab tap '$quizAns'"
                            FloatingSidebarService.refreshState()
                            h.postDelayed({
                                acc.clickSafeButtonFiltered(POST_ANSWER_SUBMIT_LABELS, targetPkgs, ::isBlockedGamePromo, preferGesture = true)
                            }, 420L)
                            h.postDelayed(this, 900L)
                            return
                        }
                    }
                }

                // 5. Online Gemini + Vision Auto-Player (plays Duolingo pairs/word-bank/MCQ/typing, Matiks tile/MCQ & Canvas games via tap_xy!)
                val retryCoolOk = isForce ||
                    (screenSig != lastScreenSig && now - lastAiMoveAt > 1200L) ||
                    (screenSig != lastSucceededSig && now - lastAiMoveAt > 2800L) ||
                    (now - lastAiMoveAt > 6500L)
                val failCount = failedSigCounts[screenSig] ?: 0
                val needScreenshot = Build.VERSION.SDK_INT >= 30 && (isTileEq || isPairs || lines.size <= 6 || options.size <= 2 || failCount > 0 || isForce)
                val canQueryScreen = lines.size >= 2 || options.isNotEmpty() || dump.hasEditable || needScreenshot

                if (canUseAi && retryCoolOk && canQueryScreen) {
                    aiMoveInFlight = true
                    lastAiMoveAt = now
                    lastScreenSig = screenSig
                    val targetPkgCopy = dump.pkg
                    val appLabelCopy = activeApp
                    statusText = if (needScreenshot) "Vision AI dekh raha hai…" else "AI move soch raha hai…"
                    FloatingSidebarService.refreshState()

                    fun runMoveWithBitmap(bmp: android.graphics.Bitmap?) {
                        Thread {
                            val move = try {
                                ScreenQa.askGeminiGameMove(apiKey, appLabelCopy, lines, options, bmp)
                            } finally {
                                bmp?.recycle()
                            }
                            h.post {
                                aiMoveInFlight = false
                                lastAiDiag = ScreenQa.lastGameAiError
                                if (!isActive) return@post
                                if (move == null) {
                                    lastMoveError = ScreenQa.lastGameAiError
                                    val code = ScreenQa.lastGameAiHttpCode
                                    when (code) {
                                        429 -> {
                                            ai429Count = (ai429Count + 1).coerceAtMost(3)
                                            val waitMs = minOf(90_000L, 30_000L * ai429Count)
                                            aiCooldownUntilMs = System.currentTimeMillis() + waitMs
                                            statusText = "AI 429 (wait ${waitMs / 1000L}s) → offline"
                                        }
                                        404 -> {
                                            aiCooldownUntilMs = System.currentTimeMillis() + 45_000L
                                            statusText = "AI 404 (wait 45s) → offline"
                                        }
                                        400, 401, 403 -> {
                                            aiCooldownUntilMs = System.currentTimeMillis() + 60_000L
                                            statusText = "AI $code key err → offline"
                                        }
                                        else -> {
                                            statusText = "AI err: ${ScreenQa.lastGameAiError.take(36)}"
                                        }
                                    }
                                    FloatingSidebarService.refreshState()
                                    return@post
                                }
                                ai429Count = 0
                                aiCooldownUntilMs = 0L
                                when (move.action) {
                                    "type" -> {
                                        if (move.typeText.isNotBlank() && acc.typeGameAnswer(move.typeText, setOf(targetPkgCopy), true, ::isBlockedGamePromo)) {
                                            playedCount++
                                            lastSucceededSig = screenSig
                                            statusText = "#$playedCount: typed '${move.typeText}'"
                                        } else {
                                            failedSigCounts[screenSig] = (failedSigCounts[screenSig] ?: 0) + 1
                                            statusText = "Type miss → Vision retry"
                                        }
                                    }
                                    "tap_xy" -> {
                                        if (move.tapX >= 0 && move.tapY >= 0 && acc.tapNormalizedPoint(move.tapX, move.tapY)) {
                                            playedCount++
                                            lastSucceededSig = screenSig
                                            statusText = "#$playedCount: Vision (${move.tapX},${move.tapY})"
                                        } else {
                                            failedSigCounts[screenSig] = (failedSigCounts[screenSig] ?: 0) + 1
                                            statusText = "Vision tap failed"
                                        }
                                    }
                                    "tap" -> {
                                        if (isPairs && (move.targets.size < 2 || move.targets.size % 2 != 0)) {
                                            // Refuse unpaired half-tap so we NEVER leave a dangling wrong selection!
                                            failedSigCounts[screenSig] = (failedSigCounts[screenSig] ?: 0) + 1
                                            statusText = "Pair odd (${move.targets.size}) → Vision retry"
                                        } else {
                                            executeTapSequence(
                                                acc,
                                                move,
                                                screenSig,
                                                setOf(targetPkgCopy),
                                                allowSubmit = !isPairs,
                                                stepDelayMs = if (isPairs) 360L else 280L,
                                                markSucceeded = !isPairs,
                                                onComplete = if (isPairs) {
                                                    {
                                                        for (i in 0 until move.targets.size step 2) {
                                                            matchedPairKeys.add(ScreenQa.canonicalPairKey(move.targets[i], move.targets[i + 1]))
                                                        }
                                                    }
                                                } else null
                                            )
                                        }
                                    }
                                    else -> {
                                        statusText = "AI wait: ${move.reason.ifBlank { "loading" }.take(28)}"
                                    }
                                }
                                FloatingSidebarService.refreshState()
                            }
                        }.start()
                    }

                    if (needScreenshot && Build.VERSION.SDK_INT >= 30) {
                        acc.captureScreenBitmap { bmp -> runMoveWithBitmap(bmp) }
                    } else {
                        runMoveWithBitmap(null)
                    }
                    h.postDelayed(this, 1300L)
                    return
                }

                // 6. Safe menu advance — on active quiz/sentence/pairs screens exclude CHECK buttons so we NEVER burn energy on empty/partial answers!
                if (autoAdvance && (isForce || now - lastAdvanceAt > 1200L)) {
                    val safeLabels = if ((isSent || isDuoImg || isPairs) && screenSig != lastSucceededSig) SAFE_MENU_ONLY_LABELS else SAFE_ADVANCE_LABELS
                    val clicked = acc.clickSafeButtonFiltered(safeLabels, targetPkgs, ::isBlockedGamePromo, preferGesture = true)
                    if (clicked) {
                        lastAdvanceAt = now
                        statusText = "Next/Start (${lines.size} nodes)"
                        FloatingSidebarService.refreshState()
                        h.postDelayed(this, POLL_MS)
                        return
                    }
                }

                // 7. Honest live diagnostic message so user NEVER wonders why it paused!
                if (isSent && !canUseAi && screenSig != lastSucceededSig) {
                    statusText = if (aiCooldownLeftSec > 0L) "Sentence safe (AI wait ${aiCooldownLeftSec}s)"
                    else "Sentence needs AI key (no energy lost)"
                } else if (isPairs && !canUseAi && screenSig != lastSucceededSig) {
                    statusText = if (aiCooldownLeftSec > 0L) "Pairs safe (AI wait ${aiCooldownLeftSec}s)"
                    else "Pairs: unknown words need AI"
                } else if (aiCooldownLeftSec > 0L) {
                    statusText = "Offline fallback (${aiCooldownLeftSec}s AI wait)"
                } else if (!canUseAi && lines.size <= 3) {
                    statusText = "Canvas (${lines.size}n) — Gemini key dalo"
                    if (now - startedAt > 9000L && now - lastCanvasWarnAt > 60_000L) {
                        lastCanvasWarnAt = now
                        alert("$activeApp mein sirf ${lines.size} text node mile (Canvas/Image screen). Offline mode mein sirf readable math/vocab chalta hai — full game khelne ke liye Settings mein Gemini API key dalkar Auto/Online rakho.")
                    }
                } else if (!canUseAi && apiKey.isBlank() && screenSig != lastSucceededSig) {
                    statusText = "Offline (${lines.size}n/${options.size}c) — AI key missing"
                } else if (!canUseAi && !NetworkUtils.isOnline(appCtx)) {
                    statusText = "No net (${lines.size}n) — offline solver"
                } else if (lastMoveError.isNotBlank() && canUseAi) {
                    statusText = "Retry: ${lastMoveError.take(36)}"
                } else {
                    statusText = "Scan ${lines.size}n/${options.size}c (#$playedCount)"
                }
                FloatingSidebarService.refreshState()
                h.postDelayed(this, POLL_MS)
            }
        }
        tickRunnable = r
        h.postDelayed(r, if (launched) 1100L else 300L)

        val apiKey = (prefs.getString("key", "") ?: "").filter { !it.isWhitespace() }
        val aiReady = NetworkUtils.isOnline(appCtx) && apiKey.isNotBlank() && NetworkUtils.brainMode(appCtx) != NetworkUtils.MODE_OFFLINE
        val modeNote = when {
            JarvisAccessibility.inst == null -> " Auto-play ke liye Accessibility ON (OFF→ON) karein."
            aiReady -> " Full AI + Vision Auto-Player ON (real touch + tap_xy + CHECK/CONTINUE)!"
            else -> " Offline Auto-Player ON (math + keypad + starter vocab + fuzzy Start/Next). Full Duo/Canvas ke liye Gemini key add karein."
        }
        val queueNote = if (queueKeys.isNotEmpty()) " (Next: ${queueKeys.joinToString(", ")})" else ""
        val verb = if (launched) "khol diya hai" else "se connect ho gaya"
        return "=$label $verb — StreakPilot v${BuildConfig.VERSION_NAME} chal raha hai!$queueNote$modeNote"
    }

    private fun executeTapSequence(
        acc: JarvisAccessibility,
        move: ScreenQa.GameMove,
        screenSig: String,
        targetPkgs: Set<String>,
        allowSubmit: Boolean = true,
        stepDelayMs: Long = 280L,
        markSucceeded: Boolean = true,
        onComplete: (() -> Unit)? = null
    ) {
        val targets = move.targets
        if (targets.isEmpty()) {
            if (move.tapX >= 0 && move.tapY >= 0 && acc.tapNormalizedPoint(move.tapX, move.tapY)) {
                playedCount++
                lastSucceededSig = screenSig
                statusText = "#$playedCount: Vision (${move.tapX},${move.tapY})"
            } else {
                failedSigCounts[screenSig] = (failedSigCounts[screenSig] ?: 0) + 1
                statusText = "AI empty tap → Vision retry"
            }
            return
        }
        var idx = 0
        var tappedCount = 0
        fun step() {
            if (!isActive || idx >= targets.size) {
                if (tappedCount == targets.size) {
                    playedCount++
                    if (markSucceeded) lastSucceededSig = screenSig
                    onComplete?.invoke()
                    statusText = "#$playedCount: '${targets.take(3).joinToString(" ")}'"
                    FloatingSidebarService.refreshState()
                    if (allowSubmit) {
                        h.postDelayed({
                            acc.clickSafeButtonFiltered(POST_ANSWER_SUBMIT_LABELS, targetPkgs, ::isBlockedGamePromo, preferGesture = true)
                        }, 380L)
                    }
                } else if (tappedCount > 0) {
                    // Partial sequence tapped — DO NOT hit CHECK (prevents burning Duolingo energy!)
                    failedSigCounts[screenSig] = (failedSigCounts[screenSig] ?: 0) + 1
                    statusText = "Partial tap ($tappedCount/${targets.size}) — no submit"
                    FloatingSidebarService.refreshState()
                } else if (move.tapX >= 0 && move.tapY >= 0 && acc.tapNormalizedPoint(move.tapX, move.tapY)) {
                    playedCount++
                    lastSucceededSig = screenSig
                    statusText = "#$playedCount: Vision fallback (${move.tapX},${move.tapY})"
                    FloatingSidebarService.refreshState()
                } else {
                    failedSigCounts[screenSig] = (failedSigCounts[screenSig] ?: 0) + 1
                    statusText = "Label miss '${targets.first().take(16)}' → Vision"
                    FloatingSidebarService.refreshState()
                }
                return
            }
            val tgt = targets[idx]
            if (!isBlockedGamePromo(tgt) && acc.tapGameOption(tgt, targetPkgs, ::isBlockedGamePromo, preferGesture = true)) {
                tappedCount++
            }
            idx++
            h.postDelayed({ step() }, stepDelayMs)
        }
        step()
    }

    fun stop(silent: Boolean = false) {
        tickRunnable?.let { h.removeCallbacks(it) }
        tickRunnable = null
        isActive = false
        aiMoveInFlight = false
        keypadInFlight = false
        forceNextTick = false
        matchedPairKeys.clear()
        activeAlertCb = null
        val oldApp = activeApp
        activeKey = ""
        activeApp = ""
        activePkg = ""
        queueKeys.clear()
        if (!silent) {
            statusText = if (oldApp.isNotBlank()) "$oldApp Auto-Player band ($playedCount moves)." else "Idle"
        }
        FloatingSidebarService.refreshState()
    }

    fun formatSummary(c: Context): String {
        val duo = "${streakCount(c, "duolingo")}d" + if (isDoneToday(c, "duolingo")) " (Done)" else " (Pending)"
        val mat = "${streakCount(c, "matiks")}d" + if (isDoneToday(c, "matiks")) " (Done)" else " (Pending)"
        return "Duolingo: $duo  •  Matiks: $mat"
    }
}
