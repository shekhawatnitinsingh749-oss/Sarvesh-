package com.nitin.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

// Antigravity Pocket Console (Sarvesh V2.9.9):
// Live Multi-Step Goal Planner • Any-Game Auto-Play Picker • Safe Mini-Terminal • Web Research • Workspace Tools!
class AgentConsoleActivity : Activity() {
    private lateinit var planBox: LinearLayout
    private lateinit var termOutTv: TextView
    private lateinit var termEt: EditText
    private lateinit var goalEt: EditText
    private fun dp(v: Int) = UiTheme.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = 0xFF0C1017.toInt()
        @Suppress("DEPRECATION")
        window.navigationBarColor = 0xFF0C1017.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0C1017.toInt())
        }

        // Top Bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF131A26.toInt()); setPadding(dp(12), dp(12), dp(14), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@AgentConsoleActivity, 0xFF1F2A3C.toInt(), 18)
            addView(UiTheme.iconView(this@AgentConsoleActivity, R.drawable.ic_back, 0xFF67E8F9.toInt(), 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Antigravity Agent Console"; textSize = 16.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); tc.addView(this) }
        TextView(this).apply { text = "Sarvesh v${BuildConfig.VERSION_NAME} • Game Player • Planner • Terminal • Web"; textSize = 10f; setTextColor(0xFF93C5FD.toInt()); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        TextView(this).apply {
            text = "18+ TOOLS"; textSize = 9.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF6EE7B7.toInt())
            background = UiTheme.round(this@AgentConsoleActivity, 0xFF0E2A22.toInt(), 10, 0xFF10B981.toInt(), 1)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            top.addView(this)
        }
        root.addView(top)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(28)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun card(title: String, sub: String): LinearLayout {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiTheme.round(this@AgentConsoleActivity, 0xFF151C28.toInt(), 18, 0xFF283548.toInt(), 1)
                setPadding(dp(13), dp(12), dp(13), dp(12))
            }
            TextView(this).apply { text = title; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); c.addView(this) }
            TextView(this).apply { text = sub; textSize = 10.5f; setTextColor(0xFF94A3B8.toInt()); c.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }) }
            body.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            return c
        }
        fun btn(lbl: String, bg: Int, fg: Int = UiTheme.WHITE, fn: () -> Unit) = Button(this).apply {
            text = lbl; isAllCaps = false; textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg)
            background = UiTheme.round(this@AgentConsoleActivity, bg, 12)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { fn() }
        }

        // === 0. AUTONOMOUS AGENT LOOP (TRUE ANTIGRAVITY: PLAN → THINK → TOOL → OBSERVE → DONE!) ===
        val cLoop = card("Autonomous Agent Loop (Antigravity Clone)", "Think → Tool → Observe → Edit → Verify (max 5 steps, safe tools only)")
        val agentEt = EditText(this).apply {
            hint = "Koi bhi kaam likho (e.g. Calculator index.html banao / Kotlin research karke notes.md save karo)"
            setTextColor(UiTheme.WHITE); setHintTextColor(0xFF64748B.toInt()); textSize = 12.5f
            minLines = 2
            background = UiTheme.round(this@AgentConsoleActivity, 0xFF0D131D.toInt(), 10, 0xFF283548.toInt(), 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            cLoop.addView(this)
        }
        val traceTv = TextView(this).apply {
            text = "Ready — goal likhkar 'Run Agent' dabao! (Safe tools only: files, replace, grep, web, URL, screen, calc)"
            textSize = 10.5f; setTextColor(0xFF93C5FD.toInt()); typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            background = UiTheme.round(this@AgentConsoleActivity, 0xFF070A10.toInt(), 12, 0xFF1E293B.toInt(), 1)
            setPadding(dp(10), dp(9), dp(10), dp(9))
        }
        fun launchAgent(goalRaw: String) {
            val g = goalRaw.trim()
            if (g.isBlank()) return
            if (AgentLoop.isRunning) {
                Toast.makeText(this, "Agent pehle se chal raha hai — Stop dabao!", Toast.LENGTH_SHORT).show()
                return
            }
            val lg = getSharedPreferences("j", MODE_PRIVATE).getString("lang", "hi") ?: "hi"
            val lines = ArrayList<String>()
            traceTv.text = "[START] Goal: $g\n"
            Thread {
                val out = AgentLoop.runGoal(this, g, lg) { ev ->
                    val tag = when (ev.kind) {
                        "plan" -> "[PLAN]"
                        "think" -> "[THINK ${ev.step}/${ev.maxSteps}]"
                        "tool" -> "[TOOL]"
                        "observe" -> "[OBS]"
                        "done" -> "[DONE ✅]"
                        "stopped" -> "[STOP]"
                        else -> "[ERR]"
                    }
                    lines.add("$tag ${ev.message}")
                    val joined = lines.takeLast(14).joinToString("\n")
                    runOnUiThread {
                        traceTv.text = joined
                        renderPlan()
                    }
                }
                runOnUiThread {
                    JarvisService.log?.invoke("AgentLoop: $out")
                    renderPlan()
                }
            }.start()
        }
        val aRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        aRow.addView(btn("Run", 0xFF0891B2.toInt()) {
            val g = agentEt.text.toString().trim()
            if (g.isNotBlank()) launchAgent(g)
        }, LinearLayout.LayoutParams(0, dp(38), 0.9f).apply { rightMargin = dp(3) })
        val pauseBtn = btn("Pause", 0xFFD97706.toInt()) {}
        pauseBtn.setOnClickListener {
            if (!AgentLoop.isRunning) {
                Toast.makeText(this, "Abhi agent run nahi ho raha.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val next = !AgentLoop.isPaused
            AgentLoop.setPaused(next)
            pauseBtn.text = if (next) "Resume" else "Pause"
        }
        aRow.addView(pauseBtn, LinearLayout.LayoutParams(0, dp(38), 0.8f).apply { leftMargin = dp(2); rightMargin = dp(3) })
        aRow.addView(btn("Stop", 0xFFBE123C.toInt()) {
            AgentLoop.requestStop()
            pauseBtn.text = "Pause"
            Toast.makeText(this, "Stop signal bhej diya", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(38), 0.7f).apply { leftMargin = dp(2); rightMargin = dp(3) })
        aRow.addView(btn("Preview", 0xFF059669.toInt()) {
            startActivity(Intent(this, HtmlPreviewActivity::class.java))
        }, LinearLayout.LayoutParams(0, dp(38), 0.85f).apply { leftMargin = dp(2) })
        cLoop.addView(aRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7); bottomMargin = dp(6) })
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "Calculator" to "Ek working dark-mode Calculator index.html banao aur verify karo",
            "Research" to "Android Kotlin coroutines research karke notes.md mein save karo",
            "History" to "__HISTORY__"
        ).forEachIndexed { i, (lbl, prompt) ->
            chipRow.addView(btn(lbl, 0xFF1E293B.toInt(), 0xFFE2E8F0.toInt()) {
                if (prompt == "__HISTORY__") {
                    val hist = AgentLoop.loadRunHistory(this)
                    AlertDialog.Builder(this)
                        .setTitle("Agent Task History (${hist.size})")
                        .setMessage(if (hist.isEmpty()) "Abhi koi history nahi hai." else hist.take(10).joinToString("\n\n"))
                        .setPositiveButton("OK", null).show()
                } else {
                    agentEt.setText(prompt)
                    launchAgent(prompt)
                }
            }, LinearLayout.LayoutParams(0, dp(32), 1f).apply { if (i > 0) leftMargin = dp(3) })
        }
        cLoop.addView(chipRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        cLoop.addView(traceTv)

        // === 1. GAME AUTO-PLAY DOCK (NEVER REFUSES!) ===
        val cGame = card("StreakPilot Game Auto-Play Dock", "Real touch gestures + Math + Vocab + Vision tap_xy (NO refusals!)")
        val gRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        gRow1.addView(btn("Play Duolingo", 0xFF15803D.toInt()) { startGame("duolingo") }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        gRow1.addView(btn("Play Matiks", 0xFFBE123C.toInt()) { startGame("matiks") }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
        cGame.addView(gRow1)
        val gRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        gRow2.addView(btn("Play Current Screen", 0xFF0284C7.toInt()) {
            val r = StreakPilot.attachCurrentApp(this) { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
            Toast.makeText(this, r.removePrefix("=").removePrefix("!"), Toast.LENGTH_LONG).show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        gRow2.addView(btn("Pick ANY Game App", 0xFFD97706.toInt()) { openAppPickerForGame() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
        cGame.addView(gRow2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // === 2. LIVE MULTI-STEP GOAL PLANNER (LIKE ANTIGRAVITY CHECKLIST!) ===
        val cPlan = card("Goal Checklist Planner", "Bada kaam steps mein todo aur tap karke tick karo")
        goalEt = EditText(this).apply {
            hint = "Goal likho (e.g. Build quiz game / Learn Python)"
            setTextColor(UiTheme.WHITE); setHintTextColor(0xFF64748B.toInt()); textSize = 12.5f
            background = UiTheme.round(this@AgentConsoleActivity, 0xFF0D131D.toInt(), 10, 0xFF283548.toInt(), 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            cPlan.addView(this)
        }
        cPlan.addView(btn("Create Step-by-Step Plan", 0xFF0E7490.toInt()) {
            val g = goalEt.text.toString().trim().ifBlank { "New Android Project" }
            AgentTools.savePlan(this, g, AgentTools.buildPlanSteps(g))
            goalEt.setText("")
            renderPlan()
        }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(6); bottomMargin = dp(8) })
        planBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cPlan.addView(planBox)
        renderPlan()

        // === 3. SAFE MINI-TERMINAL (LS, CAT, GREP, REPLACE, VER, CALC, WEB, MEM, STREAKS) ===
        val cTerm = card("Safe Tool Terminal", "ls • cat • grep • replace • preview • ver • calc • mem • streaks • help")
        termOutTv = TextView(this).apply {
            text = AgentTools.runSafeCmd(this@AgentConsoleActivity, "help")
            textSize = 10.5f; setTextColor(0xFF6EE7B7.toInt()); typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            background = UiTheme.round(this@AgentConsoleActivity, 0xFF070A10.toInt(), 12, 0xFF1E293B.toInt(), 1)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            cTerm.addView(this)
        }
        val tRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        termEt = EditText(this).apply {
            hint = "ls / ver / preview index.html / calc 25*8"
            setTextColor(UiTheme.WHITE); setHintTextColor(0xFF64748B.toInt()); textSize = 12.5f
            typeface = Typeface.MONOSPACE
            background = UiTheme.round(this@AgentConsoleActivity, 0xFF0D131D.toInt(), 10, 0xFF283548.toInt(), 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            tRow.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
        }
        tRow.addView(btn("Run", 0xFF10B981.toInt()) {
            val cmd = termEt.text.toString().trim()
            if (cmd.lowercase().startsWith("preview")) {
                val fn = cmd.substringAfter(' ', "").trim()
                startActivity(Intent(this, HtmlPreviewActivity::class.java).putExtra("file", fn))
            } else {
                termOutTv.text = "$ $cmd\n" + AgentTools.runSafeCmd(this, cmd)
            }
            termEt.setText("")
        }, LinearLayout.LayoutParams(-2, dp(38)))
        cTerm.addView(tRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("ls", "ver", "mem", "streaks", "plugins").forEachIndexed { i, q ->
            quickRow.addView(btn(q, 0xFF243044.toInt(), 0xFFCBD5E1.toInt()) {
                termOutTv.text = "$ $q\n" + AgentTools.runSafeCmd(this, q)
            }, LinearLayout.LayoutParams(0, dp(32), 1f).apply { if (i > 0) leftMargin = dp(3) })
        }
        cTerm.addView(quickRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // === 4. LIVE WEB RESEARCH & URL READER ===
        val cWeb = card("Live Web Research & URL Reader", "Free instant answers (0 API key) & safe HTTPS reader")
        val webEt = EditText(this).apply {
            hint = "Topic ya https://... URL likho"
            setTextColor(UiTheme.WHITE); setHintTextColor(0xFF64748B.toInt()); textSize = 12.5f
            background = UiTheme.round(this@AgentConsoleActivity, 0xFF0D131D.toInt(), 10, 0xFF283548.toInt(), 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            cWeb.addView(this)
        }
        val wRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wRow.addView(btn("Web Search", 0xFF2563EB.toInt()) {
            val q = webEt.text.toString().trim()
            if (q.isBlank()) return@btn
            termOutTv.text = "Searching web for '$q'…"
            Thread {
                val (_, det) = AgentTools.webSearchLive(this, q)
                runOnUiThread { termOutTv.text = det.ifBlank { "No result found for '$q'." } }
            }.start()
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(4) })
        wRow.addView(btn("Read URL", 0xFF7C3AED.toInt()) {
            val u = webEt.text.toString().trim()
            if (u.isBlank()) return@btn
            termOutTv.text = "Reading $u…"
            Thread {
                val (_, det) = AgentTools.fetchUrlReadable(this, u)
                runOnUiThread { termOutTv.text = det.ifBlank { "Could not read URL." } }
            }.start()
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(4) })
        cWeb.addView(wRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // === 5. ALL STUDIOS LAUNCHER ===
        val cHub = card("All Connected Agent Studios", "Ek hi jagah se har studio kholo")
        val h1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        h1.addView(btn("Voice & BT", 0xFF9F1239.toInt()) { startActivity(Intent(this, VoiceStudioActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(3) })
        h1.addView(btn("Creator", 0xFF047857.toInt()) { startActivity(Intent(this, CreatorStudioActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        h1.addView(btn("Plugins", 0xFFB45309.toInt()) { startActivity(Intent(this, PluginStoreActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(3) })
        cHub.addView(h1)
        val h2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        h2.addView(btn("File Desk", 0xFF334155.toInt()) { startActivity(Intent(this, FileDeskActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(3) })
        h2.addView(btn("Task Box", 0xFF4338CA.toInt()) { startActivity(Intent(this, TaskBoxActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        h2.addView(btn("Face Guard", 0xFF7F1D1D.toInt()) { startActivity(Intent(this, SecurityGuardActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(3) })
        cHub.addView(h2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        val h3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        h3.addView(btn("Memory Hub", 0xFF0E7490.toInt()) { startActivity(Intent(this, MemoryDashboardActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(3) })
        h3.addView(btn("Privacy & Audit", 0xFF065F46.toInt()) { startActivity(Intent(this, PrivacySecurityActivity::class.java)) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(3) })
        cHub.addView(h3, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)

        val autoGoal = intent.getStringExtra("auto_goal").orEmpty().trim()
        if (b == null && autoGoal.isNotBlank()) {
            agentEt.setText(autoGoal)
            launchAgent(autoGoal)
        }
    }

    private fun startGame(key: String) {
        val r = StreakPilot.startSingle(this, key) { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
        Toast.makeText(this, r.removePrefix("=").removePrefix("!"), Toast.LENGTH_LONG).show()
    }

    private fun openAppPickerForGame() {
        val pm = packageManager
        val launchable = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.MATCH_ALL
        ).map { ri ->
            ri.loadLabel(pm).toString() to ri.activityInfo.packageName
        }.filter { it.second != packageName }.distinctBy { it.second }.sortedBy { it.first.lowercase() }

        if (launchable.isEmpty()) {
            Toast.makeText(this, "Koi app list nahi mili", Toast.LENGTH_SHORT).show()
            return
        }
        val names = launchable.map { it.first }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Kaunsa Game Auto-Play karein?")
            .setItems(names) { _, idx ->
                val (lbl, pkg) = launchable[idx]
                startGame(lbl.ifBlank { pkg })
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderPlan() {
        planBox.removeAllViews()
        val (goal, steps) = AgentTools.loadPlan(this)
        if (steps.isEmpty()) {
            TextView(this).apply {
                text = "Abhi koi active plan nahi hai. Upar goal likho!"
                textSize = 11.5f; setTextColor(0xFF94A3B8.toInt())
                planBox.addView(this)
            }
            return
        }
        TextView(this).apply {
            text = "GOAL: $goal"
            textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF67E8F9.toInt())
            planBox.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        steps.forEachIndexed { idx, s ->
            val icon = when (s.status) { "done" -> "✓"; "running" -> "▶"; else -> "○" }
            val fg = when (s.status) { "done" -> 0xFF6EE7B7.toInt(); "running" -> 0xFFFCD34D.toInt(); else -> 0xFFCBD5E1.toInt() }
            TextView(this).apply {
                text = "$icon  ${s.title}"
                textSize = 12f; setTextColor(fg)
                background = UiTheme.round(this@AgentConsoleActivity, 0xFF0E141E.toInt(), 10)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setOnClickListener { AgentTools.toggleStep(this@AgentConsoleActivity, idx); renderPlan() }
                planBox.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }
        }
    }
}
