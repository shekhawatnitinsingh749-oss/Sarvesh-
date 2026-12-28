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
    @Volatile private var queueKeys: ArrayDeque<String> = ArrayDeque()
    @Volatile private var startedAt: Long = 0L
    @Volatile private var lastSolvedExpr: String = ""
    @Volatile private var lastSolvedAt: Long = 0L
    @Volatile private var lastCanvasWarnAt: Long = 0L
    @Volatile private var lastAdvanceAt: Long = 0L
    @Volatile private var lastAiMoveAt: Long = 0L
    @Volatile private var lastScreenSig: String = ""
    @Volatile private var aiMoveInFlight: Boolean = false
    @Volatile private var keypadInFlight: Boolean = false

    private const val POLL_MS = 1200L
    private const val MAX_SESSION_MS = 12 * 60_000L

    val KNOWN_DUOLINGO_PKGS = listOf("com.duolingo")
    val KNOWN_MATIKS_PKGS = listOf("com.matiks.app", "com.matiks", "in.matiks.app", "com.app.matiks", "com.matiks.math")

    private val SAFE_SKIP_AUDIO_LABELS = setOf(
        "can't listen now", "i can't listen now", "cant listen now",
        "can't speak now", "i can't speak now", "cant speak now",
        "skip for now"
    )

    private val SAFE_ADVANCE_LABELS = setOf(
        "start", "start lesson", "start +10 xp", "start +15 xp", "start +20 xp",
        "start +25 xp", "start +30 xp", "start +40 xp", "claim xp", "keep learning",
        "continue", "continue lesson", "continue anyway", "continue to lesson",
        "practice", "practice to earn hearts", "get started",
        "next", "check", "got it", "no thanks", "maybe later", "skip", "not now", "later",
        "play", "play now", "begin", "start game", "daily challenge", "daily duel",
        "start streak", "keep going", "claim", "ok", "okay", "done",
        "शुरू करें", "जारी रखें", "अगला", "खेलें", "आगे बढ़ें", "नहीं धन्यवाद", "चेक", "जाँचें"
    ) + SAFE_SKIP_AUDIO_LABELS

    private val BLOCKED_GAME_PROMOS = listOf(
        "try free", "free trial", "super duolingo", "duolingo max", "try super",
        "upgrade", "subscribe", "buy", "pay", "upi", "purchase", "checkout",
        "shop", "watch ad", "refill hearts", "get super", "delete", "uninstall",
        "reset", "logout", "sign out", "terms", "₹", "$", "rs."
    )

    private val STREAK_DONE_HINTS = listOf(
        "lesson complete", "you earned", "streak extended", "day streak!",
        "keep your streak", "daily goal reached", "practice complete",
        "game over", "match complete", "victory!", "well done!", "you won",
        "session complete", "streak saved"
    )

    fun isBlockedGamePromo(label: String): Boolean {
        val l = label.lowercase(Locale.ROOT).trim()
        if (JarvisAccessibility.isBlockedSensitiveClick(l)) return true
        return BLOCKED_GAME_PROMOS.any { l.contains(it) }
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

    // Pure JVM-testable math solver for Matiks-style arithmetic, split-node, missing operand, PEMDAS, %, fraction compare & word math
    fun extractAndSolveMath(lines: List<String>): MathSolveResult? {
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
        stop(silent = true)
        queueKeys = ArrayDeque(clean)
        val first = queueKeys.removeFirst()
        return startSingle(c, first, alert)
    }

    fun startSingle(c: Context, appKeyRaw: String, alert: (String) -> Unit): String {
        val appKey = appKeyRaw.lowercase(Locale.ROOT).trim()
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

        isActive = true
        activeKey = appKey
        activeApp = label
        activePkg = pkg
        startedAt = System.currentTimeMillis()
        playedCount = 0
        lastSolvedExpr = ""
        lastSolvedAt = 0L
        lastCanvasWarnAt = 0L
        lastAdvanceAt = 0L
        lastAiMoveAt = 0L
        lastScreenSig = ""
        aiMoveInFlight = false
        keypadInFlight = false
        statusText = "$label khul gaya — Auto-Player ON…"
        FloatingSidebarService.refreshState()

        val appCtx = c.applicationContext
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
                    statusText = "$activeApp khula hai — AUTO-PLAY ke liye Accessibility OFF→ON karein!"
                    FloatingSidebarService.refreshState()
                    h.postDelayed(this, POLL_MS * 2)
                    return
                }
                if (aiMoveInFlight || keypadInFlight) {
                    h.postDelayed(this, 600L)
                    return
                }

                val dump = acc.collectScreenDump(setOf(activePkg))
                if (dump != null && dump.pkg == activePkg) {
                    val lines = dump.lines
                    val options = dump.clickables
                    val low = lines.joinToString(" ").lowercase(Locale.ROOT)
                    val screenSig = (lines.take(8).joinToString("|") + "||" + options.take(8).joinToString("|")).hashCode().toString()

                    // 1. Detect lesson / match completion & increment streak!
                    if (STREAK_DONE_HINTS.any { low.contains(it) } && (now - startedAt > 7000L)) {
                        val cnt = markDoneToday(appCtx, activeKey)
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
                    if (activeKey == "duolingo" && autoAdvance) {
                        val skipped = acc.clickSafeButtonFiltered(SAFE_SKIP_AUDIO_LABELS, setOf(activePkg), ::isBlockedGamePromo)
                        if (skipped) {
                            lastAdvanceAt = now
                            statusText = "Duolingo: audio/speak skip karke aage badhaya…"
                            FloatingSidebarService.refreshState()
                            h.postDelayed(this, 900L)
                            return
                        }
                    }

                    // 3. Offline math solver (Matiks & Duolingo Math!) — taps option button OR keypad digits!
                    if (autoMath && (activeKey == "matiks" || activeKey == "duolingo" || low.contains("matiks"))) {
                        val solved = extractAndSolveMath(lines)
                        if (solved != null && (solved.expression != lastSolvedExpr || now - lastSolvedAt > 1800L)) {
                            lastSolvedExpr = solved.expression
                            lastSolvedAt = now
                            if (acc.tapGameOption(solved.answerText, setOf(activePkg), ::isBlockedGamePromo)) {
                                playedCount++
                                statusText = "$activeApp #$playedCount: ${solved.expression} = ${solved.answerText} (tapped)"
                                FloatingSidebarService.refreshState()
                                h.postDelayed({
                                    acc.clickSafeButtonFiltered(setOf("check", "next", "continue", "जाँचें"), setOf(activePkg), ::isBlockedGamePromo)
                                }, 320L)
                                h.postDelayed(this, 700L)
                                return
                            } else {
                                // Fallback: try numeric keypad sequence (0..9 + Enter/OK)
                                keypadInFlight = true
                                acc.tapKeypadSequence(solved.answerText, setOf(activePkg), ::isBlockedGamePromo) { ok ->
                                    keypadInFlight = false
                                    if (ok) {
                                        playedCount++
                                        statusText = "$activeApp #$playedCount: ${solved.expression} = ${solved.answerText} (keypad)"
                                    } else {
                                        statusText = "$activeApp hint: ${solved.expression} = ${solved.answerText}"
                                        alert("${solved.expression} barabar ${solved.answerText}")
                                    }
                                    FloatingSidebarService.refreshState()
                                }
                                h.postDelayed(this, 900L)
                                return
                            }
                        }
                    }

                    // 4. Offline Duolingo vocab MCQ solver (works without API key!)
                    if (activeKey == "duolingo" && options.isNotEmpty() && screenSig != lastScreenSig) {
                        val quizAns = ScreenQa.solveOfflineQuiz(lines, options)
                        if (quizAns != null && acc.tapGameOption(quizAns, setOf(activePkg), ::isBlockedGamePromo)) {
                            lastScreenSig = screenSig
                            playedCount++
                            statusText = "Duolingo #$playedCount: tapped '$quizAns'"
                            FloatingSidebarService.refreshState()
                            h.postDelayed({
                                acc.clickSafeButtonFiltered(setOf("check", "continue", "next", "चेक", "जाँचें"), setOf(activePkg), ::isBlockedGamePromo)
                            }, 350L)
                            h.postDelayed(this, 950L)
                            return
                        }
                    }

                    // 5. Online Gemini Auto-Player (plays FULL Duolingo word-bank/MCQ/typing & canvas Matiks games!)
                    val apiKey = (prefs.getString("key", "") ?: "").filter { !it.isWhitespace() }
                    val canUseAi = NetworkUtils.brainMode(appCtx) != NetworkUtils.MODE_OFFLINE &&
                        NetworkUtils.isOnline(appCtx) && apiKey.isNotBlank()
                    val isQuizScreen = lines.size >= 3 || options.isNotEmpty() || dump.hasEditable
                    val isCanvasScreen = lines.size <= 3 && (activeKey == "matiks" || activeKey == "duolingo")

                    if (canUseAi && (screenSig != lastScreenSig || now - lastAiMoveAt > 6500L) && (isQuizScreen || (isCanvasScreen && Build.VERSION.SDK_INT >= 30))) {
                        aiMoveInFlight = true
                        lastAiMoveAt = now
                        lastScreenSig = screenSig
                        val targetPkgCopy = activePkg
                        val appLabelCopy = activeApp

                        fun runMoveWithBitmap(bmp: android.graphics.Bitmap?) {
                            Thread {
                                val move = try {
                                    ScreenQa.askGeminiGameMove(apiKey, appLabelCopy, lines, options, bmp)
                                } finally {
                                    bmp?.recycle()
                                }
                                h.post {
                                    aiMoveInFlight = false
                                    if (!isActive || move == null) return@post
                                    when (move.action) {
                                        "type" -> {
                                            if (move.typeText.isNotBlank() && acc.typeGameAnswer(move.typeText, setOf(targetPkgCopy), true, ::isBlockedGamePromo)) {
                                                playedCount++
                                                statusText = "$appLabelCopy #$playedCount: typed '${move.typeText}'"
                                            }
                                        }
                                        "tap" -> {
                                            executeTapSequence(acc, move.targets, targetPkgCopy, appLabelCopy)
                                        }
                                    }
                                    FloatingSidebarService.refreshState()
                                }
                            }.start()
                        }

                        if (isCanvasScreen && Build.VERSION.SDK_INT >= 30) {
                            acc.captureScreenBitmap { bmp -> runMoveWithBitmap(bmp) }
                        } else {
                            runMoveWithBitmap(null)
                        }
                        h.postDelayed(this, 1600L)
                        return
                    }

                    // 6. Safe menu advance (Start / Continue / Practice / Check / Next — skips Super/Max/Trial/Buy/Ads!)
                    if (autoAdvance && now - lastAdvanceAt > 1400L) {
                        val clicked = acc.clickSafeButtonFiltered(SAFE_ADVANCE_LABELS, setOf(activePkg), ::isBlockedGamePromo)
                        if (clicked) {
                            lastAdvanceAt = now
                            statusText = "$activeApp: next/start daba kar aage badhaya ($playedCount Qs)"
                            FloatingSidebarService.refreshState()
                            h.postDelayed(this, POLL_MS)
                            return
                        }
                    }

                    // 7. Honest canvas notice when offline on non-text Canvas/WebGL games
                    if (isCanvasScreen && !canUseAi && now - startedAt > 9000L && now - lastCanvasWarnAt > 60_000L) {
                        lastCanvasWarnAt = now
                        statusText = "$activeApp canvas mode — Gemini key (online) se visual auto-play chalega."
                        alert("$activeApp ka screen text read nahi ho raha (canvas game). Online Gemini API key dalne se screenshot dekhkar khel sakta hoon, ya aap play karo main streak track kar raha hoon.")
                    }
                    FloatingSidebarService.refreshState()
                }
                h.postDelayed(this, POLL_MS)
            }
        }
        tickRunnable = r
        h.postDelayed(r, 1100L)

        val apiKey = (prefs.getString("key", "") ?: "").filter { !it.isWhitespace() }
        val aiReady = NetworkUtils.isOnline(appCtx) && apiKey.isNotBlank() && NetworkUtils.brainMode(appCtx) != NetworkUtils.MODE_OFFLINE
        val modeNote = when {
            JarvisAccessibility.inst == null -> " Auto-play ke liye Accessibility ON (OFF→ON) karein."
            aiReady -> " Full AI Auto-Player ON (questions solve + CHECK + CONTINUE)!"
            else -> " Offline Auto-Player ON (Matiks math + keypad + Duo starter vocab + safe skip). Full Duo translations ke liye Gemini key add karein."
        }
        val queueNote = if (queueKeys.isNotEmpty()) " (Next: ${queueKeys.joinToString(", ")})" else ""
        return "=$label khol diya hai — StreakPilot Auto-Player chal raha hai!$queueNote$modeNote"
    }

    private fun executeTapSequence(acc: JarvisAccessibility, targets: List<String>, targetPkg: String, appLabel: String) {
        if (targets.isEmpty()) return
        var idx = 0
        var tappedAny = false
        fun step() {
            if (!isActive || idx >= targets.size) {
                if (tappedAny) {
                    playedCount++
                    statusText = "$appLabel #$playedCount: played (${targets.take(3).joinToString(" ")})"
                    h.postDelayed({
                        acc.clickSafeButtonFiltered(setOf("check", "continue", "next", "जाँचें", "चेक"), setOf(targetPkg), ::isBlockedGamePromo)
                    }, 350L)
                }
                return
            }
            val tgt = targets[idx]
            if (!isBlockedGamePromo(tgt) && acc.tapGameOption(tgt, setOf(targetPkg), ::isBlockedGamePromo)) {
                tappedAny = true
            }
            idx++
            h.postDelayed({ step() }, 210L)
        }
        step()
    }

    fun stop(silent: Boolean = false) {
        tickRunnable?.let { h.removeCallbacks(it) }
        tickRunnable = null
        isActive = false
        aiMoveInFlight = false
        keypadInFlight = false
        val oldApp = activeApp
        activeKey = ""
        activeApp = ""
        activePkg = ""
        queueKeys.clear()
        if (!silent) {
            statusText = if (oldApp.isNotBlank()) "$oldApp Auto-Player band kar diya ($playedCount moves)." else "Idle"
        }
        FloatingSidebarService.refreshState()
    }

    fun formatSummary(c: Context): String {
        val duo = "${streakCount(c, "duolingo")}d" + if (isDoneToday(c, "duolingo")) " (Done)" else " (Pending)"
        val mat = "${streakCount(c, "matiks")}d" + if (isDoneToday(c, "matiks")) " (Done)" else " (Pending)"
        return "Duolingo: $duo  •  Matiks: $mat"
    }
}
