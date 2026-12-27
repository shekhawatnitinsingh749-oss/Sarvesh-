package com.nitin.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.Locale

// Active AI app monitor (e.g. Claude, ChatGPT, Gemini): watches screen text via Accessibility,
// detects completion, errors, or "Continue/Retry" prompts, and alerts user by voice + notification.
object AppWatch {
    private val h = Handler(Looper.getMainLooper())
    private var tickRunnable: Runnable? = null

    @Volatile var activeApp: String = ""
    @Volatile private var targetPkgs: Set<String> = emptySet()
    @Volatile private var startedAt: Long = 0L
    @Volatile private var lastText: String = ""
    @Volatile private var lastChangeAt: Long = 0L
    @Volatile private var sawChange: Boolean = false
    @Volatile private var alertedIdle: Boolean = false
    @Volatile private var alertedPrompt: String = ""
    @Volatile var statusText: String = ""

    private const val MAX_WATCH_MS = 15 * 60_000L
    private const val POLL_MS = 2500L
    private const val IDLE_DONE_MS = 6500L

    private val BUSY_WORDS = listOf("generating", "thinking", "writing", "stop generating", "creating", "typing", "loading")
    private val PROMPT_WORDS = listOf("continue generating", "try again", "something went wrong", "rate limit", "usage limit", "network error", "connection lost", "retry", "allow permission", "accept terms")

    val isActive: Boolean
        get() = activeApp.isNotBlank() && tickRunnable != null

    fun start(c: Context, appLabel: String, pkg: String, alert: (String) -> Unit) {
        stop()
        activeApp = appLabel
        targetPkgs = if (pkg.isNotBlank()) setOf(pkg) else emptySet()
        startedAt = System.currentTimeMillis()
        lastText = ""
        lastChangeAt = startedAt
        sawChange = false
        alertedIdle = false
        alertedPrompt = ""
        statusText = "$appLabel par dhyan rakh raha hoon…"

        val appCtx = c.applicationContext
        val r = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                if (now - startedAt > MAX_WATCH_MS) {
                    val nm = activeApp
                    stop()
                    val msg = "$nm monitoring 15 minute baad band kar di."
                    Tasks.notify(appCtx, "Sarvesh Watch", msg)
                    alert(msg)
                    return
                }
                val acc = JarvisAccessibility.inst
                if (acc == null) {
                    statusText = "Accessibility OFF hai — $activeApp monitor karne ke liye ON karo."
                    h.postDelayed(this, POLL_MS * 2)
                    return
                }
                val snap = acc.snapshotForeground()
                if (snap != null && (targetPkgs.isEmpty() || snap.pkg in targetPkgs)) {
                    val low = snap.text.lowercase(Locale.ROOT)

                    // Check error / retry / continue prompts
                    val hit = PROMPT_WORDS.firstOrNull { low.contains(it) }
                    if (hit != null && hit != alertedPrompt) {
                        alertedPrompt = hit
                        val msg = "$activeApp mein '$hit' dikh raha hai — ek baar screen check kar lo!"
                        statusText = msg
                        Tasks.notify(appCtx, "$activeApp Alert", msg)
                        alert(msg)
                    }

                    // Track generation progress -> settled / ready
                    val busy = BUSY_WORDS.any { low.contains(it) }
                    if (snap.text.length > 20 && snap.text != lastText) {
                        if (lastText.isNotBlank()) sawChange = true
                        lastText = snap.text
                        lastChangeAt = now
                        alertedIdle = false
                        statusText = if (busy) "$activeApp abhi kaam kar raha hai…" else "$activeApp update ho raha hai…"
                    } else if (sawChange && !busy && !alertedIdle && now - lastChangeAt >= IDLE_DONE_MS) {
                        alertedIdle = true
                        val msg = "$activeApp ka kaam ya jawab taiyar lag raha hai! 'screen padh' kaho to suna doon."
                        statusText = msg
                        Tasks.notify(appCtx, "$activeApp Ready", msg)
                        alert(msg)
                    }
                }
                h.postDelayed(this, POLL_MS)
            }
        }
        tickRunnable = r
        h.postDelayed(r, 2000L)
    }

    fun stop() {
        tickRunnable?.let { h.removeCallbacks(it) }
        tickRunnable = null
        activeApp = ""
        targetPkgs = emptySet()
        statusText = ""
    }

    fun summary(): String {
        return if (isActive) {
            "Abhi $activeApp monitor ho raha hai. $statusText"
        } else {
            "Abhi koi app monitor nahi ho raha hai."
        }
    }
}
