package com.nitin.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Visual Task Box & Daily Streak Control Center (Duolingo, Matiks, Routines, Messages & Reminders)
class TaskBoxActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private var pickedHour = 8
    private var pickedMinute = 0
    private var repeatMode = "daily"
    private var taskKindIdx = 0

    private lateinit var pilotBanner: TextView
    private lateinit var duoMetaTv: TextView
    private lateinit var duoBadgeTv: TextView
    private lateinit var matMetaTv: TextView
    private lateinit var matBadgeTv: TextView
    private lateinit var timeBtn: Button
    private lateinit var customInput: EditText
    private lateinit var sidebarBtn: Button
    private lateinit var taskListBox: LinearLayout

    private val pollRunnable = object : Runnable {
        override fun run() {
            refreshUi()
            h.postDelayed(this, 2000L)
        }
    }

    private fun dp(v: Int) = UiTheme.dp(this, v)
    private val p by lazy { getSharedPreferences("j", MODE_PRIVATE) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = UiTheme.BG
        @Suppress("DEPRECATION")
        window.navigationBarColor = UiTheme.BG

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.BG) }

        // Top Bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.CARD); setPadding(dp(12), dp(10), dp(14), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@TaskBoxActivity, UiTheme.SOFT_RED, 18)
            addView(UiTheme.iconView(this@TaskBoxActivity, R.drawable.ic_back, UiTheme.RED, 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Task Box & Daily Streaks"; textSize = 16.5f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD; tc.addView(this) }
        TextView(this).apply { text = "Duolingo • Matiks • Timed Tasks • Edge Sidebar"; textSize = 10f; setTextColor(UiTheme.MUTED); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        root.addView(View(this).apply { setBackgroundColor(UiTheme.BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(28)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun card(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.round(this@TaskBoxActivity, UiTheme.CARD, 20, UiTheme.BORDER, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }

        fun pillBtn(label: String, bg: Int = UiTheme.SOFT_RED, fg: Int = UiTheme.INK, onClick: () -> Unit): Button =
            Button(this).apply {
                text = label; isAllCaps = false; textSize = 12f; setTextColor(fg)
                background = if (bg == UiTheme.RED) UiTheme.gradientRound(this@TaskBoxActivity, UiTheme.RED_LIGHT, UiTheme.RED, 12)
                else UiTheme.round(this@TaskBoxActivity, bg, 12)
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener { onClick() }
            }

        // Active Pilot Status Banner
        pilotBanner = TextView(this).apply {
            textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.RED)
            background = UiTheme.round(this@TaskBoxActivity, UiTheme.SOFT_RED, 14, UiTheme.RED, 1)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener { if (StreakPilot.isActive) { StreakPilot.stop(); refreshUi() } }
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }

        // === STREAK CARDS: DUOLINGO & MATIKS ===
        fun streakCard(appKey: String, display: String, desc: String): Pair<TextView, TextView> {
            val c = card()
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            TextView(this).apply { text = display; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK); col.addView(this) }
            val meta = TextView(this).apply { text = desc; textSize = 11.5f; setTextColor(UiTheme.MUTED); col.addView(this) }
            head.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            val badge = TextView(this).apply {
                textSize = 10f; typeface = Typeface.DEFAULT_BOLD; setPadding(dp(9), dp(3), dp(9), dp(3))
                head.addView(this)
            }
            c.addView(head)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(pillBtn("Play / Pilot Now", UiTheme.RED, UiTheme.WHITE) {
                val res = StreakPilot.startSingle(this, appKey) { m -> JarvisService.speakAlert?.invoke(m); JarvisService.log?.invoke(m) }
                Toast.makeText(this, res.removePrefix("=").removePrefix("!"), Toast.LENGTH_LONG).show()
                refreshUi()
            }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(4) })
            row.addView(pillBtn("Mark Done", UiTheme.EMERALD, UiTheme.WHITE) {
                val cnt = StreakPilot.markDoneToday(this, appKey)
                Toast.makeText(this, "$display streak updated: $cnt days!", Toast.LENGTH_SHORT).show()
                refreshUi()
            }, LinearLayout.LayoutParams(-2, dp(38)).apply { leftMargin = dp(4) })
            c.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            return meta to badge
        }

        val dPair = streakCard("duolingo", "Duolingo Daily Streak", "Safe menu advance + quiz alerts")
        duoMetaTv = dPair.first; duoBadgeTv = dPair.second
        val mPair = streakCard("matiks", "Matiks Daily Streak", "Offline math solver helper + streak tracker")
        matMetaTv = mPair.first; matBadgeTv = mPair.second

        // === HELPER CONTROLS & FLOATING SIDEBAR ===
        val cAssist = card()
        TextView(this).apply {
            text = "Automation & Independent Edge Sidebar"; textSize = 13.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            cAssist.addView(this)
        }
        cAssist.addView(UiTheme.switchRow(this, "Safe Menu Auto-Advance", "Start/Continue/Next dabaye (Super/Ads/Buy blocked)", p.getBoolean("pilot_auto_advance", true)) {
            p.edit().putBoolean("pilot_auto_advance", it).apply()
        }.first)
        cAssist.addView(UiTheme.switchRow(this, "Matiks Offline Math Solver", "Screen math read karke solve & answer tap kare", p.getBoolean("pilot_auto_math", true)) {
            p.edit().putBoolean("pilot_auto_math", it).apply()
        }.first)
        val rowBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sidebarBtn = pillBtn("Start Floating Sidebar", UiTheme.RED, UiTheme.WHITE) {
            if (FloatingSidebarService.isRunning) {
                FloatingSidebarService.stop(this)
                Toast.makeText(this, "Sidebar band kar diya", Toast.LENGTH_SHORT).show()
            } else if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                Toast.makeText(this, "'Display over other apps' allow karo, phir dubara dabao!", Toast.LENGTH_LONG).show()
            } else {
                FloatingSidebarService.start(this)
                Toast.makeText(this, "Sarvesh Edge Sidebar chalu ho gaya!", Toast.LENGTH_SHORT).show()
            }
            refreshUi()
        }
        rowBar.addView(sidebarBtn, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        rowBar.addView(pillBtn("Accessibility") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, LinearLayout.LayoutParams(-2, dp(40)).apply { leftMargin = dp(4) })
        rowBar.addView(pillBtn("Copy Debug") {
            val rep = StreakPilot.buildDebugReport(this)
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("sarvesh_game_diag", rep))
            Toast.makeText(this, "Game Debug copied! Paste karke bhej sakte ho.", Toast.LENGTH_LONG).show()
        }, LinearLayout.LayoutParams(-2, dp(40)).apply { leftMargin = dp(4) })
        cAssist.addView(rowBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME} Auto-Player: Real touch gestures + fuzzy Start/Check/Continue + Sidebar live HUD. Offline mode: Matiks readable math/keypad + Duo Hindi/German/English starter vocab. Full Duo translations & Canvas games: Settings mein Gemini API key dalkar Auto/Online rakho."
            textSize = 10.5f; setTextColor(UiTheme.MUTED)
            cAssist.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }

        // === ADD TIMED TASK TO TASK BOX ===
        val cAdd = card()
        TextView(this).apply {
            text = "Add Scheduled Task (Exact Time)"; textSize = 13.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            cAdd.addView(this)
        }
        val kinds = listOf("Both Streaks", "Duolingo", "Matiks", "Reminder")
        cAdd.addView(UiTheme.segmentedPills(this, kinds, taskKindIdx) { pos ->
            taskKindIdx = pos
            customInput.visibility = if (pos == 3) View.VISIBLE else View.GONE
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        customInput = EditText(this).apply {
            hint = "Reminder text (e.g. Pani pina hai / Revision)"
            setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED); textSize = 13f
            background = UiTheme.round(this@TaskBoxActivity, UiTheme.BG, 10, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            cAdd.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }

        val repLabels = listOf("Daily", "Weekly", "Once")
        val repValues = listOf("daily", "weekly", "")
        cAdd.addView(UiTheme.segmentedPills(this, repLabels, 0) { pos ->
            repeatMode = repValues[pos]
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val tRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        timeBtn = pillBtn(formatPickedTime()) {
            TimePickerDialog(this, { _, hr, mi ->
                pickedHour = hr; pickedMinute = mi
                timeBtn.text = formatPickedTime()
            }, pickedHour, pickedMinute, false).show()
        }
        tRow.addView(timeBtn, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        tRow.addView(pillBtn("Add to Task Box", UiTheme.EMERALD, UiTheme.WHITE) {
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, pickedHour)
                set(Calendar.MINUTE, pickedMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis() + 15_000L) add(Calendar.DAY_OF_YEAR, 1)
            }
            val task = JSONObject()
            when (taskKindIdx) {
                0 -> task.put("type", "streak_play").put("apps", "duolingo,matiks").put("box_title", "Duolingo + Matiks Daily Streak")
                1 -> task.put("type", "streak_play").put("apps", "duolingo").put("box_title", "Duolingo Daily Streak")
                2 -> task.put("type", "streak_play").put("apps", "matiks").put("box_title", "Matiks Daily Streak")
                else -> {
                    val txt = customInput.text.toString().trim().ifBlank { "Daily task time!" }
                    task.put("type", "remind").put("title", "Sarvesh Task Box").put("text", txt).put("box_title", txt)
                    customInput.setText("")
                }
            }
            if (repeatMode.isNotBlank()) task.put("repeat", repeatMode)
            Tasks.add(this, cal.timeInMillis, task)
            Toast.makeText(this, "Task Box mein save ho gaya (${formatPickedTime()})!", Toast.LENGTH_SHORT).show()
            refreshUi()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
        cAdd.addView(tRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // === TASK QUEUE LIST ===
        val cList = card()
        val lHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        TextView(this).apply {
            text = "Scheduled Queue"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            lHead.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        TextView(this).apply {
            text = "Clear All"; textSize = 11f; setTextColor(UiTheme.RED); typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                AlertDialog.Builder(this@TaskBoxActivity).setTitle("Saare tasks hatayein?")
                    .setPositiveButton("Clear") { _, _ -> Tasks.clear(this@TaskBoxActivity); refreshUi() }
                    .setNegativeButton("Cancel", null).show()
            }
            lHead.addView(this)
        }
        cList.addView(lHead)
        taskListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cList.addView(taskListBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)
        refreshUi()
    }

    private fun formatPickedTime(): String {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, pickedHour)
            set(Calendar.MINUTE, pickedMinute)
        }
        return "Time: " + SimpleDateFormat("h:mm a", Locale.ENGLISH).format(cal.time)
    }

    private fun refreshUi() {
        val duoCnt = StreakPilot.streakCount(this, "duolingo")
        val duoDone = StreakPilot.isDoneToday(this, "duolingo")
        val duoInstalled = StreakPilot.resolvePackage(this, "duolingo") != null
        duoMetaTv.text = "Streak: $duoCnt days  •  " + (if (duoInstalled) "App ready" else "Not installed")
        duoBadgeTv.text = if (duoDone) "DONE TODAY" else "PENDING"
        duoBadgeTv.setTextColor(if (duoDone) UiTheme.EMERALD else UiTheme.AMBER)
        duoBadgeTv.background = UiTheme.round(this, if (duoDone) UiTheme.EMERALD_BG else UiTheme.AMBER_BG, 10)

        val matCnt = StreakPilot.streakCount(this, "matiks")
        val matDone = StreakPilot.isDoneToday(this, "matiks")
        val matInstalled = StreakPilot.resolvePackage(this, "matiks") != null
        matMetaTv.text = "Streak: $matCnt days  •  " + (if (matInstalled) "App ready" else "Not installed")
        matBadgeTv.text = if (matDone) "DONE TODAY" else "PENDING"
        matBadgeTv.setTextColor(if (matDone) UiTheme.EMERALD else UiTheme.AMBER)
        matBadgeTv.background = UiTheme.round(this, if (matDone) UiTheme.EMERALD_BG else UiTheme.AMBER_BG, 10)

        val hasKey = !(p.getString("key", "") ?: "").filter { !it.isWhitespace() }.isBlank()
        val aiReady = hasKey && NetworkUtils.brainMode(this) != NetworkUtils.MODE_OFFLINE
        val readyLine = "Acc: ${if (JarvisAccessibility.inst != null) "ON" else "OFF/DISC"}  •  HUD: ${if (Settings.canDrawOverlays(this)) "ON" else "OFF"}  •  Vision AI: ${if (aiReady) "READY" else "OFFLINE"}"
        pilotBanner.text = if (StreakPilot.isActive) {
            "ACTIVE: ${StreakPilot.statusText}  (tap to STOP)\n$readyLine"
        } else {
            "Pilot: ${StreakPilot.statusText}\n$readyLine"
        }
        sidebarBtn.text = if (FloatingSidebarService.isRunning) "Stop Floating Sidebar" else "Start Floating Sidebar"

        taskListBox.removeAllViews()
        val entries = Tasks.listAll(this)
        if (entries.isEmpty()) {
            TextView(this).apply {
                text = "Abhi koi scheduled task nahi hai. Upar se Duolingo + Matiks daily time add karo!"
                textSize = 12f; setTextColor(UiTheme.MUTED)
                taskListBox.addView(this)
            }
            return
        }
        val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        for (e in entries) {
            val rowCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiTheme.round(this@TaskBoxActivity, UiTheme.BG, 12, UiTheme.BORDER, 1)
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            val topR = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            TextView(this).apply {
                text = e.title; textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
                topR.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
            }
            val (stLabel, stFg, stBg) = when (e.status) {
                "done" -> Triple("DONE", UiTheme.EMERALD, UiTheme.EMERALD_BG)
                "failed" -> Triple("CHECK", UiTheme.RED, UiTheme.SOFT_RED)
                "running" -> Triple("RUN", UiTheme.AMBER, UiTheme.AMBER_BG)
                else -> Triple(if (e.repeat.isNotBlank()) e.repeat.uppercase(Locale.ROOT) else "ONCE", UiTheme.RED, UiTheme.SOFT_RED)
            }
            TextView(this).apply {
                text = stLabel; textSize = 9.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(stFg)
                background = UiTheme.round(this@TaskBoxActivity, stBg, 8)
                setPadding(dp(7), dp(2), dp(7), dp(2))
                topR.addView(this)
            }
            rowCard.addView(topR)
            TextView(this).apply {
                text = df.format(Date(e.at)) + if (e.lastResult.isNotBlank()) "  •  ${e.lastResult.take(60)}" else ""
                textSize = 11f; setTextColor(UiTheme.MUTED)
                rowCard.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            }
            val actR = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actR.addView(Button(this).apply {
                text = "Run Now"; isAllCaps = false; textSize = 11f; setTextColor(UiTheme.WHITE)
                background = UiTheme.round(this@TaskBoxActivity, UiTheme.RED, 10)
                setOnClickListener {
                    val res = Tasks.runNow(this@TaskBoxActivity, e.id)
                    Toast.makeText(this@TaskBoxActivity, res.removePrefix("=").removePrefix("!"), Toast.LENGTH_LONG).show()
                    refreshUi()
                }
            }, LinearLayout.LayoutParams(0, dp(32), 1f).apply { rightMargin = dp(4) })
            actR.addView(Button(this).apply {
                text = "Delete"; isAllCaps = false; textSize = 11f; setTextColor(UiTheme.RED)
                background = UiTheme.round(this@TaskBoxActivity, UiTheme.SOFT_RED, 10)
                setOnClickListener { Tasks.deleteById(this@TaskBoxActivity, e.id); refreshUi() }
            }, LinearLayout.LayoutParams(-2, dp(32)).apply { leftMargin = dp(4) })
            rowCard.addView(actR, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            taskListBox.addView(rowCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        h.postDelayed(pollRunnable, 2000L)
    }

    override fun onPause() {
        h.removeCallbacks(pollRunnable)
        super.onPause()
    }
}
