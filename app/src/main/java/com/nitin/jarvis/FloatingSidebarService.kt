package com.nitin.jarvis

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

// Independent floating edge sidebar running over ANY app (Duolingo, Matiks, WhatsApp, Spotify, Claude).
// Requires SYSTEM_ALERT_WINDOW ("Display over other apps"). Collapses to a tiny draggable crimson pill.
class FloatingSidebarService : Service() {
    companion object {
        @Volatile var inst: FloatingSidebarService? = null
        @Volatile var isRunning: Boolean = false

        fun refreshState() {
            inst?.updateLiveUi()
        }

        fun start(c: Context): Boolean {
            if (!Settings.canDrawOverlays(c)) return false
            return try {
                c.startService(Intent(c, FloatingSidebarService::class.java))
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stop(c: Context) {
            try {
                c.stopService(Intent(c, FloatingSidebarService::class.java))
            } catch (_: Exception) {}
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var container: FrameLayout
    private lateinit var collapsedRow: LinearLayout
    private lateinit var hudStrip: LinearLayout
    private lateinit var hudTextTv: TextView
    private lateinit var pillView: LinearLayout
    private lateinit var panelView: LinearLayout
    private lateinit var dotView: View
    private lateinit var statusTv: TextView
    private lateinit var stopBtn: TextView

    private val h = Handler(Looper.getMainLooper())
    private var expanded = false
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            updateLiveUi()
            h.postDelayed(this, if (StreakPilot.isActive) 1000L else 2000L)
        }
    }

    private fun dp(v: Int) = UiTheme.dp(this, v)

    private fun copyGameDiag() {
        val rep = StreakPilot.buildDebugReport(this)
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("sarvesh_game_diag", rep))
            Toast.makeText(this, "Game Debug copied! Paste karke bhej sakte ho.", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, rep.take(160), Toast.LENGTH_LONG).show()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        inst = this
        isRunning = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val savedY = getSharedPreferences("j", MODE_PRIVATE).getInt("sidebar_y", dp(180))
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(4)
            y = savedY
        }

        buildViews()
        try {
            wm.addView(container, params)
            h.postDelayed(pollRunnable, 1000L)
        } catch (_: Exception) {
            isRunning = false
            stopSelf()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildViews() {
        container = FrameLayout(this)

        collapsedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Compact live Auto-Play HUD strip (visible ONLY while StreakPilot is active!)
        hudStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.round(this@FloatingSidebarService, 0xEC1A1416.toInt(), 14, UiTheme.RED, 1)
            setPadding(dp(8), dp(6), dp(6), dp(6))
            elevation = dp(6).toFloat()
            visibility = View.GONE
        }
        hudTextTv = TextView(this).apply {
            text = "PLAY"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiTheme.WHITE)
            maxLines = 2
            maxWidth = dp(170)
            setOnClickListener { setExpanded(true) }
            hudStrip.addView(this, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        fun miniAction(lbl: String, bg: Int, onClick: () -> Unit): TextView = TextView(this).apply {
            text = lbl
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiTheme.WHITE)
            background = UiTheme.round(this@FloatingSidebarService, bg, 8)
            setPadding(dp(7), dp(4), dp(7), dp(4))
            setOnClickListener { onClick() }
            hudStrip.addView(this, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(3) })
        }
        miniAction("▶", UiTheme.EMERALD) {
            StreakPilot.triggerStepNow(this) { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
        }
        miniAction("DBG", 0xFF4B5563.toInt()) { copyGameDiag() }
        miniAction("■", UiTheme.RED) {
            StreakPilot.stop()
            SocialPilot.stop()
            updateLiveUi()
        }

        // Collapsed slim edge pill (won't block gameplay or typing!)
        pillView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(UiTheme.RED_LIGHT, UiTheme.RED_DARK)
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0x66FFFFFF)
            }
            setPadding(dp(8), dp(12), dp(8), dp(12))
            elevation = dp(6).toFloat()
        }
        dotView = View(this).apply {
            background = UiTheme.round(this@FloatingSidebarService, UiTheme.EMERALD, 6)
        }
        pillView.addView(dotView, LinearLayout.LayoutParams(dp(8), dp(8)).apply { bottomMargin = dp(6) })
        TextView(this).apply {
            text = "S"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE)
            pillView.addView(this)
        }
        TextView(this).apply {
            text = "‹"; textSize = 11f; setTextColor(0xFFFFD8E0.toInt())
            pillView.addView(this)
        }

        var downY = 0f
        var startY = 0
        var moved = false
        pillView.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downY = ev.rawY
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (ev.rawY - downY).toInt()
                    if (abs(dy) > dp(6)) moved = true
                    if (moved) {
                        val maxH = (resources.displayMetrics.heightPixels - dp(120)).coerceAtLeast(dp(100))
                        params.y = (startY + dy).coerceIn(dp(60), maxH)
                        try { wm.updateViewLayout(container, params) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        getSharedPreferences("j", MODE_PRIVATE).edit().putInt("sidebar_y", params.y).apply()
                    } else {
                        setExpanded(true)
                    }
                    true
                }
                else -> false
            }
        }

        collapsedRow.addView(hudStrip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        collapsedRow.addView(pillView)

        // Expanded floating Quick Bar panel
        panelView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.round(this@FloatingSidebarService, 0xF5FFF8F9.toInt(), 20, UiTheme.RED, 1)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        TextView(this).apply {
            text = "SARVESH BAR v${BuildConfig.VERSION_NAME}"; textSize = 10f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.RED)
            head.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        TextView(this).apply {
            text = "×"; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.MUTED)
            setPadding(dp(8), 0, dp(2), 0)
            setOnClickListener { setExpanded(false) }
            head.addView(this)
        }
        panelView.addView(head)

        statusTv = TextView(this).apply {
            text = "Ready"
            textSize = 10f
            setTextColor(UiTheme.MUTED)
            maxLines = 3
            panelView.addView(this, LinearLayout.LayoutParams(dp(168), -2).apply { topMargin = dp(2); bottomMargin = dp(6) })
        }

        fun barBtn(label: String, bg: Int = UiTheme.SOFT_RED, fg: Int = UiTheme.INK, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(fg)
                gravity = Gravity.CENTER
                background = UiTheme.round(this@FloatingSidebarService, bg, 11)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener { onClick() }
                panelView.addView(this, LinearLayout.LayoutParams(dp(168), -2).apply { topMargin = dp(4) })
            }

        barBtn("Mic / Voice", UiTheme.RED, UiTheme.WHITE) {
            setExpanded(false)
            val i = Intent(this, JarvisService::class.java).setAction("TALK")
            try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i) } catch (_: Exception) {}
            Toast.makeText(this, "Sarvesh sun raha hai…", Toast.LENGTH_SHORT).show()
        }
        barBtn("Play Current Game", UiTheme.EMERALD, UiTheme.WHITE) {
            setExpanded(false)
            val r = StreakPilot.attachCurrentApp(this) { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
            Toast.makeText(this, r.removePrefix("=").removePrefix("!"), Toast.LENGTH_LONG).show()
        }
        barBtn("Step Now (Test Move)", UiTheme.SOFT_RED, UiTheme.EMERALD) {
            val r = StreakPilot.triggerStepNow(this) { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
            Toast.makeText(this, r.removePrefix("=").removePrefix("!"), Toast.LENGTH_SHORT).show()
        }
        barBtn("Duolingo Streak") {
            setExpanded(false)
            val r = StreakPilot.startSingle(this, "duolingo") { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
            Toast.makeText(this, r.removePrefix("=").removePrefix("!"), Toast.LENGTH_SHORT).show()
        }
        barBtn("Matiks Streak") {
            setExpanded(false)
            val r = StreakPilot.startSingle(this, "matiks") { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
            Toast.makeText(this, r.removePrefix("=").removePrefix("!"), Toast.LENGTH_SHORT).show()
        }
        barBtn("IG Reels Auto-Scroll", UiTheme.SOFT_RED, UiTheme.INK) {
            setExpanded(false)
            val r = SocialPilot.startReelScroll(this, "instagram") { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
            Toast.makeText(this, r.removePrefix("=").removePrefix("!"), Toast.LENGTH_LONG).show()
        }
        barBtn("YT Shorts Auto-Scroll", UiTheme.SOFT_RED, UiTheme.INK) {
            setExpanded(false)
            val r = SocialPilot.startReelScroll(this, "youtube") { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
            Toast.makeText(this, r.removePrefix("=").removePrefix("!"), Toast.LENGTH_LONG).show()
        }
        barBtn("Answer Screen (Q&A)") {
            setExpanded(false)
            val acc = JarvisAccessibility.inst
            if (acc == null) {
                Toast.makeText(this, "Accessibility OFF/disconnected!", Toast.LENGTH_SHORT).show()
            } else {
                val lg = getSharedPreferences("j", MODE_PRIVATE).getString("lang", "hinglish") ?: "hinglish"
                Toast.makeText(this, "Screen padhkar jawab nikal raha hoon…", Toast.LENGTH_SHORT).show()
                Thread {
                    val res = ScreenQa.answerLive(this, "", acc, lg, tapAnswerIfFound = false)
                    JarvisService.speakAlert?.invoke(Brain.spoken(res.say))
                    JarvisService.log?.invoke(if (res.detail.isNotBlank()) "${res.say}\n\n${res.detail}" else res.say)
                    h.post { Toast.makeText(this, res.say.take(150), Toast.LENGTH_LONG).show() }
                }.start()
            }
        }
        barBtn("Copy Game Diag", UiTheme.BG, UiTheme.MUTED) { copyGameDiag() }
        barBtn("Human Look (Eye)", UiTheme.SOFT_RED, UiTheme.RED) {
            setExpanded(false)
            startActivity(Intent(this, HumanVisionActivity::class.java).putExtra("autoSnap", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        barBtn("Task Box & Streaks") {
            setExpanded(false)
            startActivity(Intent(this, TaskBoxActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        barBtn("Anti-Theft Guard", UiTheme.SOFT_RED, UiTheme.RED) {
            setExpanded(false)
            startActivity(Intent(this, SecurityGuardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        stopBtn = barBtn("Stop Active Pilot", UiTheme.AMBER, UiTheme.WHITE) {
            StreakPilot.stop()
            SocialPilot.stop()
            AppWatch.stop()
            updateLiveUi()
            Toast.makeText(this, "Pilot / Scroll / Watch band kar diya", Toast.LENGTH_SHORT).show()
        }
        barBtn("Open Sarvesh App", UiTheme.BG, UiTheme.INK) {
            setExpanded(false)
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        barBtn("Hide Sidebar", UiTheme.BG, UiTheme.MUTED) {
            stopSelf()
        }

        container.addView(collapsedRow)
        container.addView(panelView)
        updateLiveUi()
    }

    private fun setExpanded(exp: Boolean) {
        expanded = exp
        collapsedRow.visibility = if (exp) View.GONE else View.VISIBLE
        panelView.visibility = if (exp) View.VISIBLE else View.GONE
        updateLiveUi()
        try { wm.updateViewLayout(container, params) } catch (_: Exception) {}
    }

    private fun updateLiveUi() {
        h.post {
            if (!::dotView.isInitialized) return@post
            val dotColor = when {
                StreakPilot.isActive && (JarvisAccessibility.inst == null || StreakPilot.statusText.startsWith("AI err")) -> UiTheme.RED
                StreakPilot.isActive || SocialPilot.isActive -> UiTheme.AMBER
                AppWatch.isActive -> UiTheme.RED
                else -> UiTheme.EMERALD
            }
            dotView.background = UiTheme.round(this, dotColor, 6)
            hudStrip.visibility = if (!expanded && (StreakPilot.isActive || SocialPilot.isActive)) View.VISIBLE else View.GONE
            if (StreakPilot.isActive) {
                hudTextTv.text = "${StreakPilot.activeApp.take(10)} #${StreakPilot.playedCount}: ${StreakPilot.statusText.take(42)}"
            } else if (SocialPilot.isActive) {
                hudTextTv.text = "${SocialPilot.activeApp.take(10)}: ${SocialPilot.statusText.take(42)}"
            }
            statusTv.text = when {
                StreakPilot.isActive -> "${StreakPilot.activeApp} (${StreakPilot.lastNodeCount}n/${StreakPilot.lastClickableCount}c)\n${StreakPilot.statusText.take(78)}"
                SocialPilot.isActive -> "${SocialPilot.activeApp} Auto-Scroll\n${SocialPilot.statusText.take(78)}"
                AppWatch.isActive -> "Watching ${AppWatch.activeApp}"
                else -> "E:${DailyBrief.unseenCount(this, "email")} • J:${DailyBrief.unseenCount(this, "job")} • T:${Tasks.count(this)}"
            }
            stopBtn.visibility = if (StreakPilot.isActive || SocialPilot.isActive || AppWatch.isActive) View.VISIBLE else View.GONE
            try { if (::container.isInitialized && container.isAttachedToWindow) wm.updateViewLayout(container, params) } catch (_: Exception) {}
        }
    }

    override fun onDestroy() {
        isRunning = false
        inst = null
        h.removeCallbacks(pollRunnable)
        try { if (::container.isInitialized) wm.removeView(container) } catch (_: Exception) {}
        super.onDestroy()
    }
}
