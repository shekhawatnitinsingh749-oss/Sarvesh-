package com.nitin.jarvis

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class MathSolveResult(val expression: String, val answerText: String)

// Daily Streak Runner & Safe Game Co-Pilot for Duolingo, Matiks, and custom apps.
// - Schedules/launches apps on time and tracks daily streak history locally.
// - Safely advances start/continue/next menu buttons (NEVER clicks Super/Max/Trial/Buy/UPI/Ads!).
// - Solves readable on-screen arithmetic offline for Matiks (when user enables helper).
// - Honestly reports when a game renders on a custom Canvas/WebGL or needs human quiz/login input.
object StreakPilot {
    private const val PREF = "sarvesh_streaks"
    private val h = Handler(Looper.getMainLooper())
    private var tickRunnable: Runnable? = null

    @Volatile var isActive: Boolean = false
    @Volatile var activeKey: String = ""
    @Volatile var activeApp: String = ""
    @Volatile var activePkg: String = ""
    @Volatile var statusText: String = "Idle"
    @Volatile private var queueKeys: ArrayDeque<String> = ArrayDeque()
    @Volatile private var startedAt: Long = 0L
    @Volatile private var lastSolvedExpr: String = ""
    @Volatile private var lastSolvedAt: Long = 0L
    @Volatile private var lastCanvasWarnAt: Long = 0L
    @Volatile private var lastQuizHintAt: Long = 0L
    @Volatile private var lastAdvanceAt: Long = 0L

    private const val POLL_MS = 1400L
    private const val MAX_SESSION_MS = 12 * 60_000L

    val KNOWN_DUOLINGO_PKGS = listOf("com.duolingo")
    val KNOWN_MATIKS_PKGS = listOf("com.matiks.app", "com.matiks", "in.matiks.app", "com.app.matiks", "com.matiks.math")

    private val SAFE_ADVANCE_LABELS = setOf(
        "start", "start lesson", "start +10 xp", "start +15 xp", "start +20 xp",
        "continue", "continue lesson", "practice", "practice to earn hearts",
        "next", "got it", "no thanks", "maybe later", "skip", "not now",
        "play", "play now", "begin", "start game", "daily challenge", "daily duel",
        "start streak", "keep going", "claim", "ok", "okay", "done",
        "शुरू करें", "जारी रखें", "अगला", "खेलें", "आगे बढ़ें", "नहीं धन्यवाद"
    )

    private val BLOCKED_GAME_PROMOS = listOf(
        "try free", "free trial", "super duolingo", "duolingo max", "try super",
        "upgrade", "subscribe", "buy", "pay", "upi", "purchase", "checkout",
        "shop", "watch ad", "refill hearts", "get super", "delete", "uninstall",
        "reset", "logout", "sign out", "terms", "₹", "$", "rs."
    )

    private val STREAK_DONE_HINTS = listOf(
        "lesson complete", "you earned", "streak extended", "day streak!",
        "keep your streak", "daily goal reached", "practice complete",
        "game over", "match complete", "victory!", "well done!", "you won"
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

    // Pure JVM-testable math solver for Matiks-style arithmetic & comparison prompts
    fun extractAndSolveMath(lines: List<String>): MathSolveResult? {
        val cmpRx = Regex("^\\s*(-?\\d+(?:\\.\\d+)?)\\s*[?_]+\\s*(-?\\d+(?:\\.\\d+)?)\\s*$")
        val binRx = Regex("(-?\\d+(?:\\.\\d+)?)\\s*([+\\-×xX*÷/])\\s*(-?\\d+(?:\\.\\d+)?)(?:\\s*=\\s*[?_]?)?")
        val sqRx = Regex("(-?\\d+)\\s*(?:²|\\^\\s*2)")
        val sqrtRx = Regex("[√]\\s*(\\d+(?:\\.\\d+)?)")

        for (raw in lines) {
            val line = raw.trim().replace("−", "-").replace("–", "-")
            if (line.length !in 2..32) continue
            // Skip timer / clock lines like "12:30" or "2026-12-27"
            if (line.contains(':') || Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(line)) continue

            cmpRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val b = m.groupValues[2].toDoubleOrNull() ?: return@let
                val sym = when { a > b -> ">"; a < b -> "<"; else -> "=" }
                return MathSolveResult(line, sym)
            }
            sqrtRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val ans = kotlin.math.sqrt(a)
                return MathSolveResult(line, formatNum(ans))
            }
            sqRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                return MathSolveResult(line, formatNum(a * a))
            }
            binRx.find(line)?.let { m ->
                val a = m.groupValues[1].toDoubleOrNull() ?: return@let
                val op = m.groupValues[2]
                val b = m.groupValues[3].toDoubleOrNull() ?: return@let
                val ans = when (op) {
                    "+" -> a + b
                    "-" -> a - b
                    "×", "x", "X", "*" -> a * b
                    "÷", "/" -> if (b == 0.0) return@let else a / b
                    else -> return@let
                }
                if (!ans.isFinite()) return@let
                return MathSolveResult("${m.groupValues[1]} $op ${m.groupValues[3]}", formatNum(ans))
            }
        }
        return null
    }

    private fun formatNum(v: Double): String {
        val rounded = v.roundToInt()
        return if (kotlin.math.abs(v - rounded) < 1e-6) rounded.toString()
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
        lastSolvedExpr = ""
        lastSolvedAt = 0L
        lastCanvasWarnAt = 0L
        lastQuizHintAt = 0L
        lastAdvanceAt = 0L
        statusText = "$label khul gaya — streak helper ON…"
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
                    stop(silent = true)
                    val msg = "$nm streak helper 12 min baad ruk gaya."
                    statusText = msg
                    Tasks.notify(appCtx, "Streak Pilot", msg)
                    alert(msg)
                    FloatingSidebarService.refreshState()
                    return
                }
                val acc = JarvisAccessibility.inst
                if (acc == null) {
                    statusText = "$activeApp khula hai (Accessibility OFF/disconnected — auto-tap paused)"
                    FloatingSidebarService.refreshState()
                    h.postDelayed(this, POLL_MS * 2)
                    return
                }

                val snap = acc.snapshotForeground(setOf(activePkg))
                if (snap != null && snap.pkg == activePkg) {
                    val lines = snap.text.lines().map { it.trim() }.filter { it.isNotBlank() }
                    val low = snap.text.lowercase(Locale.ROOT)

                    // 1. Detect streak / lesson completion
                    if (STREAK_DONE_HINTS.any { low.contains(it) } && (now - startedAt > 8000L)) {
                        val cnt = markDoneToday(appCtx, activeKey)
                        val doneMsg = "Badhai! $activeApp ka aaj ka session complete — streak: $cnt din!"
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

                    // 2. Matiks offline math solver helper (when enabled & text readable via Accessibility)
                    if (autoMath && (activeKey == "matiks" || low.contains("matiks"))) {
                        val solved = extractAndSolveMath(lines)
                        if (solved != null) {
                            if (solved.expression != lastSolvedExpr || now - lastSolvedAt > 1800L) {
                                lastSolvedExpr = solved.expression
                                lastSolvedAt = now
                                val tapped = acc.clickExactAnswer(solved.answerText, setOf(activePkg), ::isBlockedGamePromo)
                                statusText = if (tapped) "Matiks: ${solved.expression} = ${solved.answerText} (tapped)"
                                else "Matiks hint: ${solved.expression} = ${solved.answerText}"
                                if (!tapped) alert("${solved.expression} barabar ${solved.answerText}")
                                FloatingSidebarService.refreshState()
                                h.postDelayed(this, 650L)
                                return
                            }
                        } else if (lines.size <= 3 && now - startedAt > 10_000L && now - lastCanvasWarnAt > 60_000L) {
                            lastCanvasWarnAt = now
                            statusText = "Matiks canvas render par hai — screen text read nahi hua, manually play karein."
                            alert("Matiks ka game canvas par chal raha hai, text read nahi ho raha — aap play karo, main streak track kar raha hoon.")
                        }
                    }

                    // 3. Safe menu advance (Start / Continue / Practice / Next — skips Super/Max/Trial/Buy/Ads!)
                    if (autoAdvance && now - lastAdvanceAt > 1600L) {
                        val clicked = acc.clickSafeButtonFiltered(SAFE_ADVANCE_LABELS, setOf(activePkg), ::isBlockedGamePromo)
                        if (clicked) {
                            lastAdvanceAt = now
                            statusText = "$activeApp: safe button dabakar aage badhaya…"
                            FloatingSidebarService.refreshState()
                            h.postDelayed(this, POLL_MS)
                            return
                        }
                    }

                    // 4. Duolingo quiz prompt alert (never fake solving audio/visual exercises offline)
                    if (activeKey == "duolingo" && now - startedAt > 9000L && now - lastQuizHintAt > 75_000L &&
                        (low.contains("translate") || low.contains("tap the pairs") || low.contains("listen") || low.contains("speak this") || low.contains("select the correct"))) {
                        lastQuizHintAt = now
                        statusText = "Duolingo lesson active — Sawal poora karke 'Done' ya Mark Done dabao!"
                        alert("Duolingo lesson khul gaya hai! Audio/translation sawal aap khud solve karein — help chahiye to sidebar se Screen Padh dabayein.")
                    }
                    FloatingSidebarService.refreshState()
                }
                h.postDelayed(this, POLL_MS)
            }
        }
        tickRunnable = r
        h.postDelayed(r, 1300L)

        val accNote = if (JarvisAccessibility.inst == null) {
            " Auto-tap ke liye Accessibility ON (OFF→ON) karein."
        } else ""
        val queueNote = if (queueKeys.isNotEmpty()) " (Next: ${queueKeys.joinToString(", ")})" else ""
        return "=$label khol diya hai aur StreakPilot ON hai!$queueNote$accNote"
    }

    fun stop(silent: Boolean = false) {
        tickRunnable?.let { h.removeCallbacks(it) }
        tickRunnable = null
        isActive = false
        val oldApp = activeApp
        activeKey = ""
        activeApp = ""
        activePkg = ""
        queueKeys.clear()
        if (!silent) {
            statusText = if (oldApp.isNotBlank()) "$oldApp StreakPilot band kar diya." else "Idle"
        }
        FloatingSidebarService.refreshState()
    }

    fun formatSummary(c: Context): String {
        val duo = "${streakCount(c, "duolingo")}d" + if (isDoneToday(c, "duolingo")) " (Done today)" else " (Pending)"
        val mat = "${streakCount(c, "matiks")}d" + if (isDoneToday(c, "matiks")) " (Done today)" else " (Pending)"
        return "Duolingo: $duo  •  Matiks: $mat"
    }
}
