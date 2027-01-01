package com.nitin.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.Locale

// Active AI / Chat App Co-Pilot (Claude, ChatGPT, Gemini, or any active chat app):
// - Watches screen via multi-window Accessibility (works even while keyboard is open)
// - Auto-clicks safe "Continue generating" / "Continue" buttons
// - Detects when the app ASKS a question (extracts & reads the exact question aloud!)
// - Remembers targetPkg so user can just say "reply <answer>" and Sarvesh sends it directly!
object AppWatch {
    private val h = Handler(Looper.getMainLooper())
    private var tickRunnable: Runnable? = null

    @Volatile var activeApp: String = ""
    @Volatile var activePkg: String = ""
    @Volatile private var targetPkgs: Set<String> = emptySet()
    @Volatile private var startedAt: Long = 0L
    @Volatile private var lastText: String = ""
    @Volatile private var lastChangeAt: Long = 0L
    @Volatile private var sawChange: Boolean = false
    @Volatile private var alertedIdle: Boolean = false
    @Volatile private var alertedPrompt: String = ""
    @Volatile private var lastQuestionLine: String = ""
    @Volatile var statusText: String = ""

    private const val MAX_WATCH_MS = 20 * 60_000L
    private const val POLL_MS = 2200L
    private const val IDLE_DONE_MS = 6000L

    private val BUSY_WORDS = listOf("generating", "thinking", "writing", "stop generating", "creating", "typing", "loading")
    private val ERROR_WORDS = listOf("try again", "something went wrong", "rate limit", "usage limit", "network error", "connection lost", "retry", "allow permission", "accept terms")
    private val QUESTION_HINTS = listOf("?", "which ", "what kind", "would you like", "please specify", "choose ", "kaunsa", "kya chahiye", "batao")
    private val CONTINUE_LABELS = setOf("continue", "continue generating", "keep going")

    val isActive: Boolean
        get() = activeApp.isNotBlank() && tickRunnable != null

    fun targetPackageSet(): Set<String> = if (targetPkgs.isNotEmpty()) targetPkgs else if (activePkg.isNotBlank()) setOf(activePkg) else emptySet()

    fun start(c: Context, appLabel: String, pkg: String, alert: (String) -> Unit) {
        stop()
        activeApp = appLabel
        activePkg = pkg
        targetPkgs = if (pkg.isNotBlank()) setOf(pkg) else emptySet()
        startedAt = System.currentTimeMillis()
        lastText = ""
        lastChangeAt = startedAt
        sawChange = false
        alertedIdle = false
        alertedPrompt = ""
        lastQuestionLine = ""
        statusText = "$appLabel par dhyan rakh raha hoon…"

        val appCtx = c.applicationContext
        val r = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                if (now - startedAt > MAX_WATCH_MS) {
                    val nm = activeApp
                    stop()
                    val msg = "$nm monitoring 20 minute baad band kar di."
                    Tasks.notify(appCtx, "Sarvesh Watch", msg)
                    alert(msg)
                    return
                }
                val acc = JarvisAccessibility.inst
                if (acc == null) {
                    statusText = "Accessibility disconnected — toggle OFF/ON karo."
                    h.postDelayed(this, POLL_MS * 2)
                    return
                }
                val snap = acc.snapshotForeground(targetPkgs)
                if (snap != null && snap.pkg != appCtx.packageName && (targetPkgs.isEmpty() || snap.pkg in targetPkgs)) {
                    if (activePkg.isBlank() && snap.pkg.isNotBlank()) {
                        activePkg = snap.pkg
                        if (activeApp == "Chat App") {
                            activeApp = try {
                                val ai = appCtx.packageManager.getApplicationInfo(snap.pkg, 0)
                                appCtx.packageManager.getApplicationLabel(ai).toString()
                            } catch (_: Exception) {
                                snap.pkg.substringAfterLast('.')
                            }
                        }
                    }
                    val low = snap.text.lowercase(Locale.ROOT)

                    // Safe auto-click for "Continue generating"
                    if (low.contains("continue generating")) {
                        acc.clickSafeButtonLabel(CONTINUE_LABELS, targetPkgs)
                    }

                    // Error / retry / permission alerts
                    val hit = ERROR_WORDS.firstOrNull { low.contains(it) }
                    if (hit != null && hit != alertedPrompt) {
                        alertedPrompt = hit
                        val msg = "$activeApp mein '$hit' dikh raha hai — screen check kar lo."
                        statusText = msg
                        Tasks.notify(appCtx, "$activeApp Alert", msg)
                        alert(msg)
                    }

                    val busy = BUSY_WORDS.any { low.contains(it) }
                    if (snap.text.length > 20 && snap.text != lastText) {
                        if (lastText.isNotBlank()) sawChange = true
                        lastText = snap.text
                        lastChangeAt = now
                        alertedIdle = false
                        statusText = if (busy) "$activeApp abhi kaam kar raha hai…" else "$activeApp update ho raha hai…"
                    } else if (sawChange && !busy && !alertedIdle && now - lastChangeAt >= IDLE_DONE_MS) {
                        alertedIdle = true
                        // Check if the app actually asked a question and read it directly to the user!
                        val question = snap.text.lines()
                            .map { it.trim() }
                            .filter { it.length in 10..180 && !it.startsWith("[") }
                            .lastOrNull { line -> QUESTION_HINTS.any { line.lowercase(Locale.ROOT).contains(it) } }
                            .orEmpty()

                        if (question.isNotBlank() && question != lastQuestionLine) {
                            lastQuestionLine = question
                            val msg = "$activeApp pooch raha hai: \"$question\" — jawab bhejne ke liye kaho: reply <jawab>"
                            statusText = "Question detected! Waiting for your reply."
                            Tasks.notify(appCtx, "$activeApp ne sawal poocha", question)
                            alert(msg)
                        } else {
                            val msg = "$activeApp ka jawab taiyar hai! 'screen padh' kaho to suna doon."
                            statusText = msg
                            Tasks.notify(appCtx, "$activeApp Ready", msg)
                            alert(msg)
                        }
                    }
                }
                h.postDelayed(this, POLL_MS)
            }
        }
        tickRunnable = r
        h.postDelayed(r, 1800L)
    }

    fun stop() {
        tickRunnable?.let { h.removeCallbacks(it) }
        tickRunnable = null
        activeApp = ""
        activePkg = ""
        targetPkgs = emptySet()
        statusText = ""
        lastQuestionLine = ""
    }

    fun summary(): String {
        return if (isActive) {
            "Abhi $activeApp monitor ho raha hai. $statusText"
        } else {
            "Abhi koi app monitor nahi ho raha hai."
        }
    }
}
