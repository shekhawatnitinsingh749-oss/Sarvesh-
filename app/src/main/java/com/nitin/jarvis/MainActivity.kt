package com.nitin.jarvis

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class MainActivity : Activity() {
    companion object {
        private const val REQ_VOICE = 77
        private const val REQ_IMPORT_GGUF = 88
        private const val REQ_PICK_IMAGE = 89
        private const val REQ_PICK_FILE = 90
    }

    private var tts: TextToSpeech? = null
    private var appliedTtsSig = ""
    private var inlineSr: SpeechRecognizer? = null
    private var inlineListening = false
    private var lastPartialText = ""
    private var pendingAttachment: AttachedItem? = null

    private val hist = JSONArray()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var dlPollRunnable: Runnable? = null
    private var bannerPollRunnable: Runnable? = null

    private lateinit var msgBox: LinearLayout
    private lateinit var msgScroll: ScrollView
    private lateinit var settings: ScrollView
    private lateinit var headerBar: LinearLayout
    private lateinit var settingsHeader: LinearLayout
    private lateinit var chipScroll: HorizontalScrollView
    private lateinit var composerWrap: LinearLayout
    private lateinit var attachBar: LinearLayout
    private lateinit var attachThumb: ImageView
    private lateinit var attachNameTv: TextView
    private lateinit var customRoutineBox: LinearLayout
    private lateinit var recBar: LinearLayout
    private lateinit var waveform: WaveformView
    private lateinit var recStatusTv: TextView
    private lateinit var micBtnWrap: FrameLayout
    private lateinit var awayBanner: LinearLayout
    private lateinit var watchBanner: LinearLayout
    private lateinit var watchBannerTv: TextView
    private lateinit var statusPill: TextView
    private lateinit var heroTelemetryTv: TextView
    private lateinit var ramBar: ProgressBar
    private lateinit var storageBar: ProgressBar
    private lateinit var modelStatusTv: TextView
    private lateinit var deviceHealthTv: TextView
    private lateinit var dlProgress: ProgressBar
    private lateinit var permListBox: LinearLayout
    private lateinit var watchStatusTv: TextView
    private lateinit var autoDmBadgeTv: TextView
    private lateinit var waAccBadgeTv: TextView
    private lateinit var waDiagTv: TextView
    private lateinit var rulesCountTv: TextView
    private lateinit var humanDigestTv: TextView
    private lateinit var memCountTv: TextView
    private lateinit var input: EditText
    private lateinit var key: EditText
    private lateinit var msg: EditText
    private lateinit var wifiOnlySw: Switch
    private lateinit var wakeSw: Switch
    private lateinit var alwaysSw: Switch
    private lateinit var awaySw: Switch
    private lateinit var autoDmSw: Switch
    private lateinit var orb: OrbView
    private lateinit var orbLabel: TextView
    private lateinit var cap: TextView
    private lateinit var vo: FrameLayout

    private var voiceUp = false
    private var warned = false
    private var modelBusy = false
    private var lastModelNotice = ""
    private var lastPausedReasonShown = -1

    private val p by lazy { getSharedPreferences("j", MODE_PRIVATE) }
    private val langs = listOf("hi", "hinglish", "en")
    private val rates = listOf(0.6f, 0.8f, 1.0f, 1.25f)
    private val modes = listOf(NetworkUtils.MODE_AUTO, NetworkUtils.MODE_OFFLINE, NetworkUtils.MODE_ONLINE)
    private val ctxSizes = listOf(1024, 1536, 2048)
    private val chargePcts = listOf(80, 85, 90, 100)

    private fun dp(v: Int) = UiTheme.dp(this, v)
    private fun lang(): String = p.getString("lang", "hi") ?: "hi"
    private fun effLang(): String = if (lang() == "hi" && p.getBoolean("hiMissing", false)) "hinglish" else lang()
    private fun selectedCtx(): Int = p.getInt("local_ctx", 1536).coerceIn(512, 2048)
    private fun scrollDown() { msgScroll.post { msgScroll.fullScroll(View.FOCUS_DOWN) } }

    private fun readBatteryPct(): Int {
        return try {
            val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        } catch (_: Exception) {
            val bi = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
            if (lvl >= 0) (lvl * 100) / scale else 0
        }
    }

    private fun refreshStatusPill() {
        val mode = NetworkUtils.brainMode(this)
        val online = NetworkUtils.isOnline(this)
        val hasKey = SecureVault.getApiKey(this).isNotBlank()
        val away = p.getBoolean("away_mode", false)
        val (label, bg, fg) = when {
            away -> Triple("AWAY • DM", UiTheme.AMBER_BG, UiTheme.AMBER)
            LlamaCppEngine.isReady() -> Triple("LOCAL AI", UiTheme.EMERALD_BG, UiTheme.EMERALD)
            mode == NetworkUtils.MODE_OFFLINE -> Triple("OFFLINE", UiTheme.SOFT_RED, UiTheme.RED)
            online && hasKey -> Triple("AUTO • ON", UiTheme.EMERALD_BG, UiTheme.EMERALD)
            else -> Triple("OFFLINE READY", UiTheme.SOFT_RED, UiTheme.RED)
        }
        statusPill.text = label
        statusPill.background = UiTheme.round(this, bg, 14, fg, 1)
        statusPill.setTextColor(fg)
        if (::awayBanner.isInitialized) awayBanner.visibility = if (away) View.VISIBLE else View.GONE
        if (::watchBanner.isInitialized) {
            if (AppWatch.isActive) {
                watchBanner.visibility = View.VISIBLE
                watchBannerTv.text = "Watching ${AppWatch.activeApp}: ${AppWatch.statusText.take(55)}"
            } else {
                watchBanner.visibility = View.GONE
            }
        }
    }

    private fun refreshLiveDashboard() {
        val h = ModelDownloadManager.deviceHealth(this)
        val freeGb = String.format(Locale.US, "%.1f", h.availStorageMb / 1024.0)
        val totalGb = String.format(Locale.US, "%.1f", h.totalStorageMb / 1024.0)
        val usedRamPct = if (h.totalRamMb > 0) (((h.totalRamMb - h.availRamMb) * 100) / h.totalRamMb).toInt().coerceIn(0, 100) else 0
        val usedStoPct = if (h.totalStorageMb > 0) (((h.totalStorageMb - h.availStorageMb) * 100) / h.totalStorageMb).toInt().coerceIn(0, 100) else 0
        val bat = readBatteryPct()
        val net = if (NetworkUtils.isOnline(this)) "Online" else "Offline"

        if (::heroTelemetryTv.isInitialized) {
            val aiLabel = when {
                LlamaCppEngine.isReady() -> "Qwen2.5 Local"
                NetworkUtils.brainMode(this) == NetworkUtils.MODE_OFFLINE -> "Built-in Offline"
                NetworkUtils.isOnline(this) && SecureVault.getApiKey(this).isNotBlank() -> "Auto + Gemini"
                else -> "Built-in Offline"
            }
            heroTelemetryTv.text = "RAM: ${h.availRamMb} MB free  •  Storage: $freeGb/$totalGb GB  •  Battery: $bat%  •  $net ($aiLabel)"
            ramBar.progress = usedRamPct
            storageBar.progress = usedStoPct
        }
        if (::deviceHealthTv.isInitialized) {
            deviceHealthTv.text = "Free RAM: ${h.availRamMb} MB / ${h.totalRamMb} MB  •  Free Storage: $freeGb GB"
        }
        if (::modelStatusTv.isInitialized) {
            val existing = ModelDownloadManager.existingValidModel(this)
            val partBytes = ModelDownloadManager.partialDownloadBytes(this)
            val dlId = ModelDownloadManager.savedDownloadId(this)
            val dlState = if (dlId >= 0L) ModelDownloadManager.query(this, dlId) else null
            val directActive = ModelDownloadManager.isDirectDownloading
            modelStatusTv.text = when {
                modelBusy -> lastModelNotice.ifBlank { "Kaam chal raha hai…" }
                directActive -> ModelDownloadManager.directStatusText.ifBlank {
                    "Downloading Qwen2.5… ${ModelDownloadManager.directProgressPercent()}%"
                }
                LlamaCppEngine.isReady() ->
                    "Loaded: ${ModelDownloadManager.MODEL_NAME} (${LlamaCppEngine.shared?.contextSize} ctx) • Offline ready!"
                dlState?.status == DownloadManager.STATUS_RUNNING || dlState?.status == DownloadManager.STATUS_PENDING ->
                    "Downloading model… ${dlState.progress}% (${ModelDownloadManager.formatBytes(dlState.downloadedBytes)})"
                dlState?.status == DownloadManager.STATUS_PAUSED ->
                    ModelDownloadManager.pausedReasonText(dlState.reason)
                dlState?.status == DownloadManager.STATUS_FAILED ->
                    ModelDownloadManager.failedReasonText(dlState.reason)
                existing != null && !LlamaCppEngine.nativeReady ->
                    "GGUF mila (${ModelDownloadManager.modelSizeLabel(existing)}), native engine error: ${LlamaCppEngine.nativeLoadError}"
                existing != null ->
                    "GGUF ready (${ModelDownloadManager.modelSizeLabel(existing)}) • 'Load Local AI' dabao."
                lastModelNotice.isNotBlank() -> lastModelNotice
                partBytes > 0L ->
                    "Download ruka hai: ${ModelDownloadManager.formatBytes(partBytes)} saved • 'Download' dabao resume ke liye."
                !LlamaCppEngine.nativeReady ->
                    "Native llama.cpp load nahi hua (${LlamaCppEngine.nativeLoadError.ifBlank { "absent" }}). Built-in offline engine active."
                else ->
                    "Model not installed. 'Download' (Direct HTTPS, ~1.12 GB) ya 'Import .gguf' dabao."
            }
            when {
                directActive -> {
                    dlProgress.visibility = View.VISIBLE
                    dlProgress.isIndeterminate = ModelDownloadManager.directDownloadedBytes <= 0L
                    dlProgress.progress = ModelDownloadManager.directProgressPercent()
                }
                dlState?.status == DownloadManager.STATUS_RUNNING || dlState?.status == DownloadManager.STATUS_PAUSED -> {
                    dlProgress.visibility = View.VISIBLE
                    dlProgress.isIndeterminate = false
                    dlProgress.progress = dlState.progress
                }
                else -> {
                    dlProgress.isIndeterminate = false
                    dlProgress.visibility = View.GONE
                }
            }
        }
        if (::autoDmBadgeTv.isInitialized) {
            val nlOk = SarveshNotificationListener.isEnabledInSettings(this)
            autoDmBadgeTv.text = if (nlOk) "Notification Access: ON" else "Notification Access: OFF"
            autoDmBadgeTv.setTextColor(if (nlOk) UiTheme.EMERALD else UiTheme.AMBER)
            autoDmBadgeTv.background = UiTheme.round(this, if (nlOk) UiTheme.EMERALD_BG else UiTheme.AMBER_BG, 10)
        }
        if (::waAccBadgeTv.isInitialized) {
            val enabledInSettings = JarvisAccessibility.isEnabledInSettings(this)
            val connected = JarvisAccessibility.inst != null
            val (txt, fg, bg) = when {
                connected -> Triple("Accessibility: CONNECTED", UiTheme.EMERALD, UiTheme.EMERALD_BG)
                enabledInSettings -> Triple("Accessibility: DISCONNECTED — toggle OFF/ON!", UiTheme.RED, UiTheme.SOFT_RED)
                else -> Triple("Accessibility: OFF", UiTheme.AMBER, UiTheme.AMBER_BG)
            }
            waAccBadgeTv.text = txt
            waAccBadgeTv.setTextColor(fg)
            waAccBadgeTv.background = UiTheme.round(this, bg, 10)
        }
        if (::waDiagTv.isInitialized) {
            waDiagTv.text = "Last diag: ${JarvisAccessibility.lastActionDiag}"
        }
        if (::rulesCountTv.isInitialized) {
            val rules = SelfConfig.listRules(this)
            rulesCountTv.text = if (rules.isEmpty()) {
                "Learned Rules: 0  •  Try: \"jab main gym kahun to volume 90 karo aur spotify par phonk play karo\""
            } else {
                "Learned Rules: ${rules.size}\n" + rules.take(4).mapIndexed { i, (tr, ac) -> "${i + 1}. \"$tr\" → $ac" }.joinToString("\n")
            }
        }
        if (::watchStatusTv.isInitialized) {
            watchStatusTv.text = AppWatch.summary()
        }
        if (::humanDigestTv.isInitialized) {
            val eCnt = DailyBrief.unseenCount(this, "email")
            val jCnt = DailyBrief.unseenCount(this, "job")
            val nlOk = SarveshNotificationListener.isEnabledInSettings(this)
            humanDigestTv.text = "Unread Emails: $eCnt  •  Unread Jobs (Apna/WorkIndia/Naukri): $jCnt  •  Notif Access: ${if (nlOk) "ON" else "OFF"}"
        }
        if (::memCountTv.isInitialized) {
            memCountTv.text = "Notes: ${MemoryStore.listNotes(this).size}  •  Tasks: ${Tasks.count(this)}  •  Auto-DMs: ${SarveshNotificationListener.logCount(this)}\n${StreakPilot.formatSummary(this)}"
        }
        if (::permListBox.isInitialized) {
            permListBox.removeAllViews()
            val items = mutableListOf(
                "Microphone" to (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED),
                "Phone Calls" to (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED),
                "Contacts" to (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED),
                "Direct SMS" to (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED),
                "Accessibility (Auto-Send & Watch)" to JarvisAccessibility.isEnabledInSettings(this),
                "Notification Access (Auto-DM)" to SarveshNotificationListener.isEnabledInSettings(this),
                "Overlay (Background Launch)" to Settings.canDrawOverlays(this)
            )
            if (Build.VERSION.SDK_INT >= 33) {
                items.add(4, "Notifications" to (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED))
            }
            for ((label, ok) in items) {
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                TextView(this).apply {
                    text = label
                    textSize = 12.5f
                    setTextColor(UiTheme.INK)
                    r.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
                }
                TextView(this).apply {
                    text = if (ok) "OK" else "ALLOW"
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (ok) UiTheme.EMERALD else UiTheme.RED)
                    background = UiTheme.round(this@MainActivity, if (ok) UiTheme.EMERALD_BG else UiTheme.SOFT_RED, 10)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    r.addView(this)
                }
                permListBox.addView(r)
            }
        }
        refreshStatusPill()
    }

    private fun startDownloadPolling() {
        stopDownloadPolling()
        lastPausedReasonShown = -1
        dlPollRunnable = object : Runnable {
            override fun run() {
                if (ModelDownloadManager.isDirectDownloading) {
                    refreshLiveDashboard()
                    uiHandler.postDelayed(this, 500L)
                    return
                }
                val dlId = ModelDownloadManager.savedDownloadId(this@MainActivity)
                if (dlId < 0L) {
                    refreshLiveDashboard()
                    stopDownloadPolling()
                    return
                }
                val st = ModelDownloadManager.query(this@MainActivity, dlId)
                refreshLiveDashboard()
                when (st?.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        val valid = ModelDownloadManager.validateDownloadedModel(this@MainActivity)
                        if (valid != null) {
                            modelNotice("Model download & GGUF verify ho gaya! Ab 'Load Local AI' dabao.")
                        } else {
                            modelNotice("Download complete par GGUF validation fail hui. Dobara koshish karo.")
                        }
                        stopDownloadPolling()
                    }
                    DownloadManager.STATUS_PAUSED -> {
                        if (st.reason != lastPausedReasonShown) {
                            lastPausedReasonShown = st.reason
                            modelNotice(ModelDownloadManager.pausedReasonText(st.reason))
                        }
                        uiHandler.postDelayed(this, 1200L)
                    }
                    DownloadManager.STATUS_FAILED -> {
                        modelNotice(ModelDownloadManager.failedReasonText(st.reason))
                        stopDownloadPolling()
                    }
                    else -> uiHandler.postDelayed(this, 1000L)
                }
            }
        }
        uiHandler.post(dlPollRunnable!!)
    }

    private fun stopDownloadPolling() {
        dlPollRunnable?.let { uiHandler.removeCallbacks(it) }
        dlPollRunnable = null
    }

    private fun startBannerPoll() {
        bannerPollRunnable?.let { uiHandler.removeCallbacks(it) }
        bannerPollRunnable = object : Runnable {
            override fun run() {
                refreshStatusPill()
                if (::watchStatusTv.isInitialized && settings.visibility == View.VISIBLE) {
                    watchStatusTv.text = AppWatch.summary()
                }
                if (::waDiagTv.isInitialized && settings.visibility == View.VISIBLE) {
                    waDiagTv.text = "Last diag: ${JarvisAccessibility.lastActionDiag}"
                }
                uiHandler.postDelayed(this, 2500L)
            }
        }
        uiHandler.postDelayed(bannerPollRunnable!!, 2500L)
    }

    private fun showChat() {
        save()
        settings.visibility = View.GONE
        settingsHeader.visibility = View.GONE
        headerBar.visibility = View.VISIBLE
        msgScroll.visibility = View.VISIBLE
        chipScroll.visibility = View.VISIBLE
        composerWrap.visibility = View.VISIBLE
        refreshStatusPill()
    }

    private fun showSettings() {
        stopInlineMic(submit = false)
        headerBar.visibility = View.GONE
        msgScroll.visibility = View.GONE
        chipScroll.visibility = View.GONE
        composerWrap.visibility = View.GONE
        settingsHeader.visibility = View.VISIBLE
        settings.visibility = View.VISIBLE
        refreshLiveDashboard()
    }

    private fun bubble(
        role: String,
        text: String,
        selectable: Boolean = false,
        persist: Boolean = false,
        badge: String = ""
    ): View {
        val w = resources.displayMetrics.widthPixels
        if (role == "u") {
            val tv = TextView(this).apply {
                this.text = text
                setTextColor(UiTheme.WHITE)
                textSize = 15f
                setLineSpacing(0f, 1.18f)
                background = UiTheme.gradientRound(this@MainActivity, UiTheme.RED_LIGHT, UiTheme.RED, 20)
                setPadding(dp(15), dp(10), dp(15), dp(10))
                maxWidth = (w * 0.78).toInt()
            }
            val lp = LinearLayout.LayoutParams(-2, -2).apply {
                setMargins(dp(12), dp(5), dp(12), dp(5))
                gravity = Gravity.END
            }
            msgBox.addView(tv, lp)
            if (persist) ChatStore.append(this, role, text, selectable)
            scrollDown()
            return tv
        }

        if (role == "s") {
            val tv = TextView(this).apply {
                this.text = text
                setTextColor(UiTheme.MUTED)
                textSize = 11.5f
                gravity = Gravity.CENTER
                background = UiTheme.round(this@MainActivity, UiTheme.SOFT_RED, 14)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                maxWidth = (w * 0.90).toInt()
            }
            val lp = LinearLayout.LayoutParams(-2, -2).apply {
                setMargins(dp(12), dp(4), dp(12), dp(4))
                gravity = Gravity.CENTER_HORIZONTAL
            }
            msgBox.addView(tv, lp)
            scrollDown()
            return tv
        }

        // Premium Assistant Card with crimson vertical accent pill
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiTheme.round(this@MainActivity, UiTheme.CARD, 18, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(10), dp(14), dp(10))
        }
        val accentBar = View(this).apply {
            background = UiTheme.round(this@MainActivity, if (selectable) UiTheme.AMBER else UiTheme.RED, 4)
        }
        card.addView(accentBar, LinearLayout.LayoutParams(dp(3), -1).apply { rightMargin = dp(10) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        TextView(this).apply {
            this.text = "SARVESH"
            textSize = 9.5f
            setTextColor(UiTheme.RED)
            typeface = Typeface.DEFAULT_BOLD
            topRow.addView(this)
        }
        if (badge.isNotBlank()) {
            TextView(this).apply {
                this.text = badge
                textSize = 8.5f
                setTextColor(UiTheme.MUTED)
                background = UiTheme.round(this@MainActivity, UiTheme.BG, 8)
                setPadding(dp(6), dp(1), dp(6), dp(1))
                topRow.addView(this, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
            }
        }
        col.addView(topRow)

        val bodyTv = TextView(this).apply {
            this.text = text
            setTextColor(UiTheme.INK)
            textSize = if (selectable) 13.5f else 15f
            typeface = if (selectable) Typeface.MONOSPACE else Typeface.DEFAULT
            setLineSpacing(0f, 1.2f)
            setTextIsSelectable(selectable)
            if (selectable) {
                background = UiTheme.round(this@MainActivity, UiTheme.CODE_BG, 10)
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
        }
        col.addView(bodyTv, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        card.addView(col, LinearLayout.LayoutParams(-2, -2))

        val lp = LinearLayout.LayoutParams(-2, -2).apply {
            setMargins(dp(12), dp(5), dp(18), dp(5))
            gravity = Gravity.START
        }
        bodyTv.maxWidth = (w * 0.80).toInt()
        msgBox.addView(card, lp)
        if (persist) ChatStore.append(this, role, text, selectable)
        scrollDown()
        return card
    }

    private fun addDraftButtons(currentChannel: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(-2, -2)
            lp.setMargins(dp(14), dp(2), dp(14), dp(8))
            layoutParams = lp
        }
        fun pill(label: String, active: Boolean, onClick: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            setTextColor(if (active) UiTheme.WHITE else UiTheme.INK)
            background = if (active) UiTheme.gradientRound(this@MainActivity, UiTheme.RED_LIGHT, UiTheme.RED, 14)
            else UiTheme.round(this@MainActivity, UiTheme.SOFT_RED, 14, UiTheme.BORDER, 1)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { onClick() }
        }
        row.addView(pill("WhatsApp", currentChannel == "whatsapp") {
            msgBox.removeView(row)
            process("whatsapp")
        }, LinearLayout.LayoutParams(-2, dp(36)))
        row.addView(pill("SMS", currentChannel == "sms") {
            msgBox.removeView(row)
            process("sms")
        }, LinearLayout.LayoutParams(-2, dp(36)).apply { leftMargin = dp(6) })
        row.addView(pill("Bolo / Speak", false) {
            toggleInlineMic()
        }, LinearLayout.LayoutParams(-2, dp(36)).apply { leftMargin = dp(6) })
        row.addView(pill("Radd", false) {
            msgBox.removeView(row)
            process("cancel")
        }, LinearLayout.LayoutParams(-2, dp(36)).apply { leftMargin = dp(6) })
        msgBox.addView(row)
        scrollDown()
    }

    private fun addConfirmButtons() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(-2, -2)
            lp.setMargins(dp(14), dp(2), dp(14), dp(8))
            layoutParams = lp
        }
        val yesBtn = Button(this).apply {
            text = "Send Now (Bhejo)"
            isAllCaps = false
            textSize = 12.5f
            setTextColor(UiTheme.WHITE)
            background = UiTheme.round(this@MainActivity, UiTheme.EMERALD, 14)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener {
                msgBox.removeView(row)
                process(if (effLang() == "hi") "हाँ" else "haan")
            }
        }
        val noBtn = Button(this).apply {
            text = "Cancel"
            isAllCaps = false
            textSize = 12.5f
            setTextColor(UiTheme.RED)
            background = UiTheme.round(this@MainActivity, UiTheme.SOFT_RED, 14, UiTheme.RED, 1)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener {
                msgBox.removeView(row)
                process(if (effLang() == "hi") "नहीं" else "nahi")
            }
        }
        row.addView(yesBtn, LinearLayout.LayoutParams(-2, dp(38)))
        row.addView(noBtn, LinearLayout.LayoutParams(-2, dp(38)).apply { leftMargin = dp(8) })
        msgBox.addView(row)
        scrollDown()
    }

    private fun addAccessibilityFixButton() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(-2, -2)
            lp.setMargins(dp(14), dp(2), dp(14), dp(8))
            layoutParams = lp
        }
        val btn = Button(this).apply {
            text = "Open Accessibility (OFF → ON)"
            isAllCaps = false
            textSize = 12f
            setTextColor(UiTheme.WHITE)
            background = UiTheme.gradientRound(this@MainActivity, UiTheme.RED_LIGHT, UiTheme.RED, 14)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        row.addView(btn, LinearLayout.LayoutParams(-2, dp(36)))
        msgBox.addView(row)
        scrollDown()
    }

    private fun addWelcomeHero() {
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.gradientRound(this@MainActivity, UiTheme.RED_LIGHT, UiTheme.RED_DARK, 24)
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(BrandMarkView(this), LinearLayout.LayoutParams(dp(44), dp(44)))
        val hCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply {
            text = "Namaste! Main Sarvesh V2.9 hoon"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiTheme.WHITE)
            hCol.addView(this)
        }
        TextView(this).apply {
            text = "Offline-first • Smart Messages • Away Auto-DM • AI Watchdog"
            textSize = 11.5f
            setTextColor(0xFFFFD8E0.toInt())
            hCol.addView(this)
        }
        topRow.addView(hCol, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        hero.addView(topRow)

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val starters = listOf(
            "bhai Ravi ko message karo" to "80% charge ho jaye to batana",
            "away mode on" to "claude se calculator app banana hai",
            "resume banao" to "python sikhao"
        )
        for ((a, b) in starters) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (cmd in listOf(a, b)) {
                val pTv = TextView(this).apply {
                    text = cmd
                    textSize = 11.5f
                    setTextColor(UiTheme.WHITE)
                    background = UiTheme.round(this@MainActivity, 0x2EFFFFFF, 14, 0x44FFFFFF, 1)
                    setPadding(dp(11), dp(8), dp(11), dp(8))
                    setOnClickListener { process(cmd) }
                }
                r.addView(pTv, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    setMargins(dp(3), dp(5), dp(3), dp(0))
                })
            }
            grid.addView(r)
        }
        hero.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        msgBox.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(8), dp(12), dp(8)) })
    }

    private fun log(s: String) { bubble("s", s) }

    private fun save() {
        if (!::key.isInitialized) return
        SecureVault.saveApiKey(this, key.text.toString())
        p.edit()
            .putString("msg", msg.text.toString().trim())
            .putBoolean("wake", wakeSw.isChecked)
            .putBoolean("always", alwaysSw.isChecked)
            .putBoolean("wifi_only_dl", wifiOnlySw.isChecked)
            .apply()
        refreshStatusPill()
    }

    private fun voiceList(): List<Voice> {
        val want = if (lang() == "hi") "hi" else "en"
        return try {
            (tts?.voices ?: emptySet<Voice>()).filter { it.locale.language == want }
                .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name })
        } catch (_: Exception) { emptyList() }
    }

    private fun applyTts(force: Boolean = false) {
        val t = tts ?: return
        val lg = lang()
        val saved = p.getString("voice_$lg", "") ?: ""
        val rate = VoicePresets.savedRate(this)
        val pitch = VoicePresets.savedPitch(this)
        val presetId = VoicePresets.savedPresetId(this)
        val sig = "$lg|$saved|$rate|$pitch|$presetId"
        if (!force && sig == appliedTtsSig) return
        appliedTtsSig = sig
        val missing = VoicePresets.applyTts(this, t)
        if (missing && !warned) {
            warned = true
            runOnUiThread { log("Hindi offline voice nahi mili; Roman mein bol raha hoon. Phone Settings > Text-to-speech se Hindi pack download karein.") }
        }
    }

    private fun sample(): String = when (effLang()) {
        "hi" -> "नमस्ते, मैं सर्वेश V2.9 हूँ। बताइए, क्या करूँ?"
        "en" -> "Hello, I am Sarvesh V2.9. How can I help you?"
        else -> "Namaste, main Sarvesh V2.9 hoon. Bataiye, kya karun?"
    }

    private fun speak(t: String) {
        if (t.isBlank()) return
        try { applyTts(); tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "u") }
        catch (_: Exception) { log("Voice output nahi chali") }
    }

    private fun nextVoice() {
        val vs = voiceList()
        if (vs.isEmpty()) { log("Is bhasha ki koi voice nahi mili."); return }
        val cur = p.getString("voice_" + lang(), null)
        val idx = vs.indexOfFirst { it.name == cur }
        val ni = ((if (idx < 0) 0 else idx) + 1) % vs.size
        p.edit().putString("voice_" + lang(), vs[ni].name).apply()
        applyTts(force = true)
        log("Awaaz ${ni + 1} / ${vs.size}: ${vs[ni].name}")
        speak(sample())
    }

    private fun pickVoice() {
        val vs = voiceList()
        if (vs.isEmpty()) { log("Is bhasha ki koi voice nahi mili."); return }
        val names = vs.mapIndexed { i, v ->
            "${i + 1}. ${v.name}" + (if (v.isNetworkConnectionRequired) " (online)" else " (offline)")
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Awaaz chuno (offline marked)")
            .setItems(names) { _, w ->
                p.edit().putString("voice_" + lang(), vs[w].name).apply()
                applyTts(force = true)
                log("Awaaz ${w + 1} chuni: ${vs[w].name}")
                speak(sample())
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showAttachMenu() {
        val options = arrayOf(
            "Antigravity Agent Console (18+ Tools)",
            "Photo / Image attach karo",
            "File attach karo (code / txt / pdf)",
            "Creator Studio (Voice WAV / Video MP4)",
            "Image create karo (Offline HD Studio)",
            "Nano Banana 2 (Cloud AI Image)",
            "Voice & Bluetooth Mic Studio",
            "Plugin Store (Add Custom Plugins)",
            "Human Look (Front Camera Check-In)",
            "Task Box & Daily Streaks",
            "File / HTML create karo (File Desk)"
        )
        AlertDialog.Builder(this)
            .setTitle("Add ya Create karo")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(this, AgentConsoleActivity::class.java))
                    1 -> try {
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                        }, REQ_PICK_IMAGE)
                    } catch (_: Exception) { log("Gallery picker nahi khula") }
                    2 -> try {
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                        }, REQ_PICK_FILE)
                    } catch (_: Exception) { log("File picker nahi khula") }
                    3 -> startActivity(Intent(this, CreatorStudioActivity::class.java))
                    4 -> startActivity(Intent(this, ImageStudioActivity::class.java).putExtra("engine", "offline"))
                    5 -> startActivity(Intent(this, ImageStudioActivity::class.java).putExtra("engine", "nano_banana"))
                    6 -> startActivity(Intent(this, VoiceStudioActivity::class.java))
                    7 -> startActivity(Intent(this, PluginStoreActivity::class.java))
                    8 -> startActivity(Intent(this, HumanVisionActivity::class.java).putExtra("autoSnap", true))
                    9 -> startActivity(Intent(this, TaskBoxActivity::class.java))
                    10 -> startActivity(Intent(this, FileDeskActivity::class.java))
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun clearAttachment() {
        pendingAttachment = null
        if (::attachBar.isInitialized) attachBar.visibility = View.GONE
    }

    private fun renderAttachmentChip(item: AttachedItem) {
        pendingAttachment = item
        attachBar.visibility = View.VISIBLE
        val kb = (item.sizeBytes / 1024L).coerceAtLeast(1L)
        attachNameTv.text = if (item.isImage) "${item.name} (${item.width}x${item.height} • ${kb}KB)"
        else "${item.name} (${kb}KB)"
        if (item.isImage && item.localFilePath.isNotBlank()) {
            try {
                attachThumb.setImageBitmap(android.graphics.BitmapFactory.decodeFile(item.localFilePath))
                attachThumb.visibility = View.VISIBLE
            } catch (_: Exception) {
                attachThumb.visibility = View.GONE
            }
        } else {
            attachThumb.setImageResource(R.drawable.ic_note)
            attachThumb.setColorFilter(UiTheme.RED)
            attachThumb.visibility = View.VISIBLE
        }
    }

    private fun imageBubble(role: String, path: String, caption: String, badge: String = "") {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (role == "u") UiTheme.gradientRound(this@MainActivity, UiTheme.RED_LIGHT, UiTheme.RED, 18)
            else UiTheme.round(this@MainActivity, UiTheme.CARD, 18, UiTheme.BORDER, 1)
            setPadding(dp(8), dp(8), dp(8), dp(10))
        }
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            try { setImageBitmap(android.graphics.BitmapFactory.decodeFile(path)) } catch (_: Exception) {}
            setOnClickListener {
                startActivity(Intent(this@MainActivity, ImageStudioActivity::class.java).putExtra("prompt", caption))
            }
        }
        card.addView(iv, LinearLayout.LayoutParams(dp(220), dp(190)))
        if (caption.isNotBlank()) {
            TextView(this).apply {
                text = (if (badge.isNotBlank() && role != "u") "[$badge] " else "") + caption
                textSize = 13f
                setTextColor(if (role == "u") UiTheme.WHITE else UiTheme.INK)
                setPadding(dp(4), dp(6), dp(4), 0)
                card.addView(this, LinearLayout.LayoutParams(dp(220), -2))
            }
        }
        val lp = LinearLayout.LayoutParams(-2, -2).apply {
            setMargins(dp(12), dp(5), dp(12), dp(5))
            gravity = if (role == "u") Gravity.END else Gravity.START
        }
        msgBox.addView(card, lp)
        scrollDown()
    }

    private fun process(q: String) {
        if (::key.isInitialized) save()
        val attach = pendingAttachment
        clearAttachment()

        // Installed Plugin trigger match (Macro & HTTPS Webhook plugins!)
        if (attach == null && Pending.draft == null && Pending.action == null && VipAlerts.pending == null) {
            val pm = PluginManager.matchTrigger(PluginManager.list(this), q)
            if (pm != null) {
                bubble("u", q, persist = true)
                val lg = effLang()
                Thread {
                    val (sayText, det) = PluginManager.execute(this, pm.plugin, pm.query, lg)
                    runOnUiThread {
                        bubble("a", sayText, persist = true, badge = "PLUGIN")
                        if (det.isNotBlank() && det != sayText) bubble("a", det, selectable = true, persist = true)
                        speak(Brain.spoken(sayText))
                    }
                }.start()
                return
            }
            val ruleAct = SelfConfig.matchRule(this, q)
            if (ruleAct != null) {
                bubble("u", q, persist = true)
                log("Rule matched → $ruleAct")
                val rParts = Workflows.splitChainedCommand(ruleAct, splitOnAur = true)
                for (part in rParts) processSingle(part, null, showUserBubble = false)
                return
            }
            val parts = Workflows.splitChainedCommand(q)
            if (parts.size > 1) {
                bubble("u", q, persist = true)
                for (part in parts) processSingle(part, null, showUserBubble = false)
                return
            }
        }
        processSingle(q, attach, showUserBubble = true)
    }

    private fun processSingle(qRaw: String, attach: AttachedItem?, showUserBubble: Boolean) {
        val q = qRaw.trim().ifBlank { if (attach != null) "Is attachment ko dekho aur samjhao." else "" }
        if (q.isEmpty()) return

        if (showUserBubble) {
            if (attach != null && attach.isImage && attach.localFilePath.isNotBlank()) {
                imageBubble("u", attach.localFilePath, q)
            } else if (attach != null) {
                bubble("u", "[File: ${attach.name}]\n$q", persist = true)
            } else {
                bubble("u", q, persist = true)
            }
        }
        val lg = effLang()
        val defChannel = p.getString("default_msg_channel", "whatsapp") ?: "whatsapp"

        // Instant yes/no handling for active Pending confirmation
        val pend = Pending.action
        if (attach == null && pend != null && System.currentTimeMillis() - Pending.at < 90_000L && Pending.draft == null) {
            if (Local.isNo(q)) {
                Pending.action = null
                val t = if (lg == "hi") "ठीक है, रद्द कर दिया।" else "Theek hai, radd kar diya."
                bubble("a", t, persist = true, badge = "ACTION"); speak(t)
                return
            }
            if (Local.isYes(q)) {
                Pending.action = null
                pend.put("confirmed", true)
                Thread {
                    val r = Actions.run(this, pend, lg)
                    val (say, det) = Actions.sayAndDetail(listOf(r), if (lg == "hi") "ठीक है" else "Ho gaya")
                    runOnUiThread {
                        if (say.isNotBlank()) bubble("a", say, persist = true, badge = "ACTION")
                        if (det.isNotBlank()) bubble("a", det, selectable = true, persist = true)
                        speak(Brain.spoken(say))
                        refreshStatusPill()
                    }
                }.start()
                return
            }
        }

        // Fast local path (0ms — no spinner blink for drafts/instant replies!)
        val instantLocal = if (attach == null) {
            Local.parse(q, lg, MemoryStore.getUserName(this), defaultMsgChannel = defChannel)
        } else null
        val isCloudImg = instantLocal?.optJSONArray("actions")?.let { arr ->
            (0 until arr.length()).any { i ->
                val ao = arr.optJSONObject(i)
                ao?.optString("type") == "generate_image" && ao.optString("engine") == "nano_banana"
            }
        } == true
        val th = when {
            isCloudImg -> bubble("a", "Nano Banana 2 se image ban rahi hai…")
            instantLocal == null -> bubble("a", "Soch raha hoon…")
            else -> null
        }

        Thread {
            val out = instantLocal ?: try {
                val res = Brain.respond(
                    this, hist, q, lg,
                    imageB64 = attach?.imageB64.orEmpty(),
                    attachedFileText = attach?.textSnippet.orEmpty()
                ) { e -> runOnUiThread { log(e) } }
                if (attach != null && res.optString("source") == "offline_fallback") {
                    if (attach.isImage && attach.localFilePath.isNotBlank()) {
                        val hex = MediaStudio.dominantColorHex(attach.localFilePath)
                        res.put("detail", "Offline Image Info:\n• File: ${attach.name}\n• Size: ${attach.width}×${attach.height} px (${(attach.sizeBytes / 1024L).coerceAtLeast(1)} KB)\n• Avg Color: $hex")
                    } else if (attach.textSnippet.isNotBlank()) {
                        res.put("detail", "File preview (${attach.name}):\n${attach.textSnippet.take(1200)}")
                    }
                }
                res
            } catch (e: Exception) {
                runOnUiThread { log(e.message ?: "Error") }
                JSONObject().put("say", "Kuch gadbad ho gayi.")
            }
            val bgResults = HashMap<Int, String>()
            val preActs = out.optJSONArray("actions")
            if (preActs != null) {
                for (i in 0 until preActs.length()) {
                    val ao = preActs.getJSONObject(i)
                    val tp = ao.optString("type")
                    if ((tp == "generate_image" && ao.optString("engine") == "nano_banana") || tp == "web_research" || tp == "read_url") {
                        bgResults[i] = Actions.run(this, ao, lg)
                    }
                }
            }
            runOnUiThread {
                try {
                    if (th != null) msgBox.removeView(th)
                    val isLocal = out.optBoolean("local")
                    val badge = when {
                        out.optBoolean("draft_prompt") -> "DRAFT"
                        out.optString("source") == "local_llm" -> "LOCAL AI"
                        out.optString("source") == "gemini" -> "GEMINI"
                        isLocal -> "OFFLINE"
                        else -> ""
                    }
                    val acts = out.optJSONArray("actions")
                    val results = ArrayList<String>()
                    var selfChanged = false
                    if (acts != null) for (i in 0 until acts.length()) {
                        val ao = acts.getJSONObject(i)
                        val tp = ao.optString("type")
                        if (tp == "self_setting" || tp == "voice_preset" || tp == "voice_pitch") selfChanged = true
                        if (tp == "bt_mic") startService(Intent(this, JarvisService::class.java).setAction("REFRESH_AUDIO"))
                        results.add(bgResults[i] ?: Actions.run(this, ao, lg))
                    }
                    if (selfChanged) {
                        applyTts(force = true)
                        if (settings.visibility == View.VISIBLE) refreshLiveDashboard()
                    }
                    val okSay = ContextTracker.humanAck(effLang(), MemoryStore.getUserName(this), "done")
                    val (say, det) = Actions.sayAndDetail(results, out.optString("say", okSay), out.optString("detail"))

                    if (say.startsWith("IMG:")) {
                        val imgPath = say.removePrefix("IMG:")
                        val imgBadge = if (det.contains("Nano Banana", true)) "NANO BANANA 2" else "STUDIO"
                        imageBubble("a", imgPath, det.ifBlank { "Image ready!" }, imgBadge)
                        speak("Image ban kar save ho gayi!")
                    } else {
                        if (say.isNotBlank()) bubble("a", say, persist = true, badge = badge)
                        if (det.isNotBlank()) bubble("a", det, selectable = true, persist = true, badge = "DETAILS")
                        speak(Brain.spoken(say))
                    }
                    if (out.optBoolean("draft_prompt")) {
                        addDraftButtons(out.optString("draft_channel", defChannel))
                    } else if (results.any { it.startsWith("?") }) {
                        addConfirmButtons()
                    } else if (JarvisAccessibility.inst == null && (say.contains("Accessibility", true) || say.contains("एक्सेसिबिलिटी"))) {
                        addAccessibilityFixButton()
                    }
                    if (!isLocal || out.optString("source") == "local_llm") {
                        val keep = JSONObject(out.toString()); keep.remove("detail")
                        hist.put(JSONObject().put("role", "user").put("content", q))
                        hist.put(JSONObject().put("role", "assistant").put("content", keep.toString()))
                    }
                    refreshStatusPill()
                } catch (e: Exception) {
                    log(e.message ?: "Error")
                }
            }
        }.start()
    }

    // Inline live microphone with RMS waveform + real-time partial transcript
    private fun toggleInlineMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            log("Microphone permission allow karein, phir mic dabayein.")
            return
        }
        if (inlineListening) {
            stopInlineMic(submit = true)
            return
        }
        try { tts?.stop() } catch (_: Exception) {}
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            fallbackVoicePopup()
            return
        }
        lastPartialText = ""
        inlineListening = true
        recBar.visibility = View.VISIBLE
        recStatusTv.text = "Sun raha hoon… bol kar mic dobara dabayein"
        micBtnWrap.background = UiTheme.gradientRound(this, UiTheme.RED_LIGHT, UiTheme.RED_DARK, 22)
        (micBtnWrap.getChildAt(0) as? ImageView)?.setColorFilter(UiTheme.WHITE)
        composerWrap.background = UiTheme.round(this, UiTheme.CARD, 26, UiTheme.RED, 2)

        if (inlineSr == null) {
            inlineSr = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        recStatusTv.text = "Boliye…"
                    }
                    override fun onBeginningOfSpeech() {
                        recStatusTv.text = "Sun raha hoon…"
                    }
                    override fun onRmsChanged(rmsdB: Float) {
                        waveform.setRms(((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f))
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val pt = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                        if (pt.isNotBlank()) {
                            val norm = VoiceFix.normalize(pt)
                            lastPartialText = norm
                            input.setText(norm)
                            input.setSelection(norm.length)
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                        val best = VoiceFix.pickBestCandidate(list)
                        val finalTxt = best.ifBlank { lastPartialText.trim() }
                        stopInlineMic(submit = false)
                        if (finalTxt.isNotBlank()) {
                            input.setText("")
                            process(finalTxt)
                        } else {
                            log("Kuch suna nahi — dobara bolein.")
                        }
                    }
                    override fun onError(error: Int) {
                        val keep = lastPartialText.trim()
                        stopInlineMic(submit = false)
                        if (keep.isNotBlank() && (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH)) {
                            input.setText("")
                            process(keep)
                        } else if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
                            log("Network slow hai — offline voice pack se dobara mic try karo ya type karo.")
                        } else if (error != SpeechRecognizer.ERROR_CLIENT && error != SpeechRecognizer.ERROR_NO_MATCH) {
                            log("Mic error ($error) — dobara koshish karein.")
                        }
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() { recStatusTv.text = "Samajh raha hoon…" }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }
        val preferOffline = NetworkUtils.brainMode(this) == NetworkUtils.MODE_OFFLINE || !NetworkUtils.isOnline(this)
        try {
            val srIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang() == "en") "en-IN" else "hi-IN")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 850L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 600L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 650L)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            if (Build.VERSION.SDK_INT >= 33) {
                srIntent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, VoiceFix.biasStrings)
            }
            inlineSr?.startListening(srIntent)
        } catch (_: Exception) {
            stopInlineMic(submit = false)
            fallbackVoicePopup()
        }
    }

    private fun stopInlineMic(submit: Boolean) {
        if (!inlineListening && !submit) return
        val pendingText = lastPartialText.trim()
        inlineListening = false
        recBar.visibility = View.GONE
        waveform.setRms(0.1f)
        micBtnWrap.background = UiTheme.round(this, UiTheme.SOFT_RED, 22)
        (micBtnWrap.getChildAt(0) as? ImageView)?.setColorFilter(UiTheme.RED)
        composerWrap.background = UiTheme.round(this, UiTheme.CARD, 26, UiTheme.BORDER, 1)
        try {
            if (submit) inlineSr?.stopListening() else inlineSr?.cancel()
        } catch (_: Exception) {}
        if (submit && pendingText.isNotBlank()) {
            lastPartialText = ""
            input.setText("")
            process(pendingText)
        }
    }

    private fun fallbackVoicePopup() {
        val preferOffline = NetworkUtils.brainMode(this) == NetworkUtils.MODE_OFFLINE || !NetworkUtils.isOnline(this)
        try {
            startActivityForResult(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang() == "en") "en-IN" else "hi-IN")
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Boliye..."),
                REQ_VOICE
            )
        } catch (_: Exception) { log("Voice input nahi mila. Likhkar bhejo.") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE) {
            if (resultCode == RESULT_OK) {
                val t = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                if (!t.isNullOrBlank()) process(t)
            }
        } else if ((requestCode == REQ_PICK_IMAGE || requestCode == REQ_PICK_FILE) && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Thread {
                val item = MediaStudio.inspectUri(this, uri)
                runOnUiThread { renderAttachmentChip(item) }
            }.start()
        } else if (requestCode == REQ_IMPORT_GGUF && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            modelBusy = true
            modelNotice("Local GGUF model import ho raha hai…")
            Thread {
                val res = ModelDownloadManager.importFromUri(this, uri)
                runOnUiThread {
                    modelBusy = false
                    res.onSuccess { f ->
                        modelNotice("Model import ho gaya (${ModelDownloadManager.modelSizeLabel(f)}). Ab 'Load Local AI' dabao.")
                    }.onFailure { e ->
                        modelNotice("Import fail: ${e.message}")
                    }
                    refreshLiveDashboard()
                }
            }.start()
        }
    }

    private fun startSvc(action: String) {
        try {
            val i = Intent(this, JarvisService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) { log("Service start fail: ${e.message}") }
    }

    private fun updateOrbState(s: Int) {
        orb.mode = s
        orbLabel.text = when (s) {
            1 -> "Sun raha hoon… (tap orb to stop)"
            2 -> "Soch raha hoon…"
            3 -> "Bol raha hoon… (tap orb to interrupt)"
            else -> "Ready • tap orb to speak"
        }
    }

    private fun openVoice() {
        stopInlineMic(submit = false)
        save()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            log("Mic permission do, phir voice mode dabao.")
            return
        }
        voiceUp = true
        vo.visibility = View.VISIBLE
        cap.text = "Sarvesh V2.9 • Boliye…"
        updateOrbState(1)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        JarvisService.state = { s -> runOnUiThread { updateOrbState(s) } }
        JarvisService.rms = { v -> orb.setRms(v) }
        JarvisService.partial = { txt -> runOnUiThread { if (voiceUp && txt.isNotBlank()) cap.text = txt.take(180) } }
        startSvc("VOICE_ON")
    }

    private fun closeVoice() {
        voiceUp = false
        vo.visibility = View.GONE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        JarvisService.state = null
        JarvisService.rms = null
        JarvisService.partial = null
        startSvc("VOICE_OFF")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            voiceUp -> closeVoice()
            settings.visibility == View.VISIBLE -> showChat()
            inlineListening -> stopInlineMic(submit = false)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun clearChat() {
        ChatStore.clear(this)
        while (hist.length() > 0) hist.remove(0)
        msgBox.removeAllViews()
        addWelcomeHero()
    }

    private fun studioCard(parent: LinearLayout, iconRes: Int, title: String, subtitle: String = ""): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.round(this@MainActivity, UiTheme.CARD, 20, UiTheme.BORDER, 1)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val badge = FrameLayout(this).apply {
            background = UiTheme.round(this@MainActivity, UiTheme.SOFT_RED, 12)
            addView(UiTheme.iconView(this@MainActivity, iconRes, UiTheme.RED, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        head.addView(badge, LinearLayout.LayoutParams(dp(34), dp(34)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply {
            text = title; textSize = 14.5f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD
            tc.addView(this)
        }
        if (subtitle.isNotBlank()) {
            TextView(this).apply {
                text = subtitle; textSize = 11f; setTextColor(UiTheme.MUTED)
                tc.addView(this)
            }
        }
        head.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        card.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        return card
    }

    private fun modelNotice(text: String, toast: Boolean = true, persist: Boolean = true) {
        lastModelNotice = text
        if (::modelStatusTv.isInitialized) modelStatusTv.text = text
        if (persist) log(text)
        if (toast) Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
    }

    private fun showModelDialog(title: String, message: String, posLabel: String = "OK", onPos: (() -> Unit)? = null, negLabel: String? = null, onNeg: (() -> Unit)? = null) {
        if (isFinishing || isDestroyed) return
        val b = AlertDialog.Builder(this).setTitle(title).setMessage(message)
        if (onPos != null) b.setPositiveButton(posLabel) { _, _ -> onPos() }
        else b.setPositiveButton(posLabel, null)
        if (negLabel != null) b.setNegativeButton(negLabel) { _, _ -> onNeg?.invoke() }
        b.show()
    }

    private fun openGgufPicker() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            }, REQ_IMPORT_GGUF)
        } catch (_: Exception) {
            modelNotice("File picker nahi khula.")
        }
    }

    private fun startQwenDownload(forceMobileData: Boolean = false) {
        save()
        if (forceMobileData && ::wifiOnlySw.isInitialized) {
            wifiOnlySw.isChecked = false
            p.edit().putBoolean("wifi_only_dl", false).apply()
        }
        val wifiOnly = if (forceMobileData) false else if (::wifiOnlySw.isInitialized) wifiOnlySw.isChecked else false
        lastModelNotice = ""
        val res = ModelDownloadManager.startDirectDownload(
            context = this,
            wifiOnly = wifiOnly,
            onProgress = { pct, downloaded, _, _, status ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (::modelStatusTv.isInitialized) modelStatusTv.text = status
                    if (::dlProgress.isInitialized) {
                        dlProgress.visibility = View.VISIBLE
                        dlProgress.isIndeterminate = downloaded <= 0L
                        dlProgress.progress = pct
                    }
                }
            },
            onFinished = { result ->
                runOnUiThread {
                    stopDownloadPolling()
                    result.onSuccess { file ->
                        val msg = "Qwen2.5 download & GGUF verify ho gaya (${ModelDownloadManager.modelSizeLabel(file)})!"
                        modelNotice(msg)
                        showModelDialog(
                            title = "Model Ready!",
                            message = "$msg\n\nAb 'Load Local AI' dabakar offline chat chalu karein.",
                            posLabel = "Load Local AI",
                            onPos = { promptLoadLocalAi() },
                            negLabel = "Baad mein"
                        )
                    }.onFailure { err ->
                        val msg = err.message ?: "Download fail hui."
                        modelNotice(msg)
                        if (!isFinishing && !isDestroyed) {
                            showModelDialog(
                                title = "Qwen Download Ruka",
                                message = "$msg\n\nRetry ke liye 'Download' dabao — jahan ruka tha wahin se resume hoga.",
                                posLabel = "Retry / Resume",
                                onPos = { startQwenDownload(forceMobileData = false) },
                                negLabel = "Band karein"
                            )
                        }
                    }
                    if (!isFinishing && !isDestroyed) refreshLiveDashboard()
                }
            }
        )
        res.onSuccess {
            modelNotice("Direct HTTPS download shuru ho gayi (~1.04 GB). Screen par % aur MB dikhega.", toast = true, persist = true)
            startDownloadPolling()
        }.onFailure { e ->
            if (e is WifiOnlyDownloadException) {
                modelNotice(e.message ?: "Wi-Fi ka wait kar raha hai.", toast = true, persist = false)
                showModelDialog(
                    title = "Sirf Wi-Fi Mode ON Hai",
                    message = "Abhi Mobile Data chal raha hai aur 'Sirf Wi-Fi par' switch ON hai.\n\nModel size ~1.04 GB (1.12 GB) hai. Kya abhi Mobile Data se download shuru karein?",
                    posLabel = "Mobile Data se Download",
                    onPos = { startQwenDownload(forceMobileData = true) },
                    negLabel = "Cancel"
                )
            } else {
                val msg = e.message ?: "Download error"
                modelNotice(msg)
                showModelDialog("Download Start Nahi Hui", msg)
            }
        }
        refreshLiveDashboard()
    }

    private fun promptLoadLocalAi() {
        if (modelBusy) {
            modelNotice("Abhi model ka kaam chal raha hai, thoda ruk jao.", toast = true, persist = false)
            return
        }
        if (LlamaCppEngine.isReady()) {
            val msg = "Local AI pehle se loaded hai (${LlamaCppEngine.shared?.contextSize} ctx). Seedha chat karein!"
            modelNotice(msg, toast = true, persist = false)
            refreshLiveDashboard()
            return
        }
        val h = ModelDownloadManager.deviceHealth(this)
        val file = ModelDownloadManager.existingValidModel(this)
        val check = ModelDownloadManager.evaluateLoadPreconditions(
            nativeReady = LlamaCppEngine.nativeReady,
            nativeError = LlamaCppEngine.nativeLoadError,
            hasModelFile = file != null,
            availRamMb = h.availRamMb,
            lowMemory = h.lowMemory,
            requestedCtx = selectedCtx()
        )
        if (check.missingNative) {
            val info = "Build native flag: ${BuildConfig.LLAMA_NATIVE_ENABLED}\nABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}\n${check.hardBlock}"
            modelNotice(check.hardBlock ?: "Native llama.cpp ready nahi hai.")
            showModelDialog("Native Engine Issue", info)
            refreshLiveDashboard()
            return
        }
        if (check.missingModel || file == null) {
            val partBytes = ModelDownloadManager.partialDownloadBytes(this)
            val extra = if (partBytes > 0L) "\n\nAdhoora download mila: ${ModelDownloadManager.formatBytes(partBytes)} saved (resume ho jayega)." else ""
            val msg = "Qwen2.5 GGUF model abhi phone mein nahi hai.$extra"
            modelNotice(msg, toast = true, persist = false)
            showModelDialog(
                title = "Model Download Zaroori Hai",
                message = "$msg\n\nPehle 'Download Qwen2.5' ya 'Import .gguf' dabao.",
                posLabel = if (partBytes > 0L) "Resume Download" else "Download Qwen2.5",
                onPos = { startQwenDownload() },
                negLabel = "Import .gguf",
                onNeg = { openGgufPicker() }
            )
            refreshLiveDashboard()
            return
        }
        if (check.hardBlock != null) {
            modelNotice(check.hardBlock)
            showModelDialog("Local AI Load Nahi Ho Saka", check.hardBlock)
            refreshLiveDashboard()
            return
        }
        if (check.warning != null) {
            modelNotice(check.warning, toast = false, persist = false)
            showModelDialog(
                title = "Free RAM Kam Hai",
                message = check.warning,
                posLabel = "Load Anyway (${check.recommendedCtx} ctx)",
                onPos = { executeLocalAiLoad(file, check.recommendedCtx) },
                negLabel = "Cancel"
            )
            return
        }
        executeLocalAiLoad(file, check.recommendedCtx)
    }

    private fun executeLocalAiLoad(file: java.io.File, ctx: Int) {
        modelBusy = true
        modelNotice("Qwen2.5 load ho raha hai ($ctx ctx)… 5–15 sec rukna.", toast = true, persist = false)
        refreshLiveDashboard()
        Thread {
            try {
                val eng = LlamaCppEngine()
                kotlinx.coroutines.runBlocking { eng.load(file, ctx) }
                LlamaCppEngine.shared = eng
                runOnUiThread {
                    lastModelNotice = ""
                    modelNotice("Local AI loaded ($ctx ctx)! Airplane mode mein bhi chalega.")
                    showModelDialog("Local AI Ready!", "Qwen2.5 ($ctx ctx) successfully load ho gaya. Ab offline / airplane mode mein bhi AI chat kaam karegi!")
                }
            } catch (t: Throwable) {
                val msg = "Load fail: ${t.message ?: t.javaClass.simpleName}"
                runOnUiThread {
                    modelNotice(msg)
                    showModelDialog("Local AI Load Fail", "$msg\n\nBaaki apps band karke 1024 ctx par dobara try karein.")
                }
            } finally {
                runOnUiThread {
                    modelBusy = false
                    refreshLiveDashboard()
                }
            }
        }.start()
    }

    private fun actionBtn(label: String, bg: Int = UiTheme.SOFT_RED, tc: Int = UiTheme.INK, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12.5f
            setTextColor(tc)
            background = if (bg == UiTheme.RED) UiTheme.gradientRound(this@MainActivity, UiTheme.RED_LIGHT, UiTheme.RED, 13)
            else UiTheme.round(this@MainActivity, bg, 13)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }

    private fun twoCol(parent: LinearLayout, left: View, right: View) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(left, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(4) })
        row.addView(right, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(4) })
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun iconCircleBtn(iconRes: Int, bg: Int, tint: Int, sizeDp: Int = 42, onClick: () -> Unit): FrameLayout =
        FrameLayout(this).apply {
            background = UiTheme.round(this@MainActivity, bg, sizeDp / 2)
            addView(UiTheme.iconView(this@MainActivity, iconRes, tint, 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { onClick() }
        }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val darkMode = p.getBoolean("dark_theme", true)
        UiTheme.applyPalette(darkMode)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkMode
            isAppearanceLightNavigationBars = !darkMode
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = UiTheme.BG
        @Suppress("DEPRECATION")
        window.navigationBarColor = UiTheme.BG

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.BG) }

        // Main Chat Header
        headerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.CARD)
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }
        headerBar.addView(BrandMarkView(this), LinearLayout.LayoutParams(dp(34), dp(34)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply {
            text = "SARVESH"; textSize = 17f; setTextColor(UiTheme.RED); typeface = Typeface.DEFAULT_BOLD
            titleCol.addView(this)
        }
        TextView(this).apply {
            text = "V2.9 • STUDIO OFFLINE"; textSize = 9f; setTextColor(UiTheme.MUTED)
            titleCol.addView(this)
        }
        headerBar.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        statusPill = TextView(this).apply {
            textSize = 9.5f; typeface = Typeface.DEFAULT_BOLD; setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { showSettings() }
        }
        headerBar.addView(statusPill)
        headerBar.addView(
            iconCircleBtn(R.drawable.ic_trash, UiTheme.BG, UiTheme.MUTED, 36) {
                AlertDialog.Builder(this)
                    .setTitle("Chat saaf karein?")
                    .setPositiveButton("Haan") { _, _ -> clearChat() }
                    .setNegativeButton("Nahi", null).show()
            },
            LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(6) }
        )
        headerBar.addView(
            iconCircleBtn(R.drawable.ic_settings, UiTheme.SOFT_RED, UiTheme.RED, 36) { showSettings() },
            LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(6) }
        )
        root.addView(headerBar, LinearLayout.LayoutParams(-1, -2))

        // Dedicated Settings Control Center Header
        settingsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.CARD)
            setPadding(dp(12), dp(10), dp(14), dp(10))
            visibility = View.GONE
        }
        settingsHeader.addView(
            iconCircleBtn(R.drawable.ic_back, UiTheme.SOFT_RED, UiTheme.RED, 36) { showChat() },
            LinearLayout.LayoutParams(dp(36), dp(36))
        )
        val scCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply {
            text = "Control Center"; textSize = 17f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD
            scCol.addView(this)
        }
        TextView(this).apply {
            text = "Sarvesh v${BuildConfig.VERSION_NAME} • Antigravity Agent Edition"; textSize = 10f; setTextColor(UiTheme.MUTED)
            scCol.addView(this)
        }
        settingsHeader.addView(scCol, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(settingsHeader, LinearLayout.LayoutParams(-1, -2))

        root.addView(View(this).apply { setBackgroundColor(UiTheme.BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))

        // Live Away Mode Banner
        awayBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.AMBER_BG)
            setPadding(dp(14), dp(6), dp(10), dp(6))
            visibility = View.GONE
        }
        TextView(this).apply {
            text = "Away Mode ON — Calls & Auto-DM active"
            textSize = 11.5f; setTextColor(UiTheme.AMBER); typeface = Typeface.DEFAULT_BOLD
            awayBanner.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        awayBanner.addView(TextView(this).apply {
            text = "OFF"; textSize = 10.5f; setTextColor(UiTheme.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = UiTheme.round(this@MainActivity, UiTheme.AMBER, 10)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            setOnClickListener { process("away mode off") }
        })
        root.addView(awayBanner, LinearLayout.LayoutParams(-1, -2))

        // Live AI Watchdog Banner
        watchBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.SOFT_RED)
            setPadding(dp(14), dp(6), dp(10), dp(6))
            visibility = View.GONE
        }
        watchBannerTv = TextView(this).apply {
            textSize = 11.5f; setTextColor(UiTheme.RED); typeface = Typeface.DEFAULT_BOLD
            watchBanner.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        watchBanner.addView(TextView(this).apply {
            text = "STOP"; textSize = 10.5f; setTextColor(UiTheme.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = UiTheme.round(this@MainActivity, UiTheme.RED, 10)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            setOnClickListener { AppWatch.stop(); refreshStatusPill() }
        })
        root.addView(watchBanner, LinearLayout.LayoutParams(-1, -2))

        // Chat area
        msgBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(12)) }
        msgScroll = ScrollView(this).apply { addView(msgBox) }
        root.addView(msgScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Settings Control Center body
        val sp = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(28)) }
        settings = ScrollView(this).apply { addView(sp); visibility = View.GONE }
        root.addView(settings, LinearLayout.LayoutParams(-1, 0, 1f))

        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) runOnUiThread { applyTts(force = true) }
            else runOnUiThread { log("Voice engine nahi mila, sirf likha jawab aayega.") }
        }

        // === HERO TELEMETRY CARD ===
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.gradientRound(this@MainActivity, UiTheme.RED_LIGHT, UiTheme.RED_DARK, 22)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        TextView(this).apply {
            text = "Device & AI Telemetry"; textSize = 15f; setTextColor(UiTheme.WHITE); typeface = Typeface.DEFAULT_BOLD
            heroCard.addView(this)
        }
        heroTelemetryTv = TextView(this).apply {
            text = "Loading status…"; textSize = 11.5f; setTextColor(0xFFFFDFE6.toInt())
            heroCard.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        TextView(this).apply {
            text = "RAM used"; textSize = 10f; setTextColor(0xFFFFDFE6.toInt())
            heroCard.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        ramBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        heroCard.addView(ramBar, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(3) })
        TextView(this).apply {
            text = "Storage used"; textSize = 10f; setTextColor(0xFFFFDFE6.toInt())
            heroCard.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        storageBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        heroCard.addView(storageBar, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(3) })
        sp.addView(heroCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // === ANTIGRAVITY AGENT CONSOLE HERO BANNER ===
        val agentBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.gradientRound(this@MainActivity, 0xFF0F2027.toInt(), 0xFF203A43.toInt(), 18)
            setPadding(dp(14), dp(12), dp(12), dp(12))
            elevation = dp(5).toFloat()
            setOnClickListener { startActivity(Intent(this@MainActivity, AgentConsoleActivity::class.java)) }
            addView(UiTheme.iconView(this@MainActivity, R.drawable.ic_cpu, 0xFF67E8F9.toInt(), 24))
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            TextView(this@MainActivity).apply {
                text = "Antigravity Agent Console"
                textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE)
                col.addView(this)
            }
            TextView(this@MainActivity).apply {
                text = "Any-Game Player • Planner • Terminal • Web • Grep"
                textSize = 10f; setTextColor(0xFFBAE6FD.toInt())
                col.addView(this)
            }
            addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
            TextView(this@MainActivity).apply {
                text = "OPEN"; textSize = 10f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF0F172A.toInt())
                background = UiTheme.round(this@MainActivity, 0xFF67E8F9.toInt(), 10)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                addView(this)
            }
        }
        sp.addView(agentBanner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // === 2x2 LUXURY STUDIO HUB GRID (Voice, Creator, Plugins, VIP) ===
        fun hubTile(iconRes: Int, title: String, sub: String, c1: Int, c2: Int, onClick: () -> Unit): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiTheme.gradientRound(this@MainActivity, c1, c2, 18)
                setPadding(dp(13), dp(12), dp(13), dp(12))
                elevation = dp(4).toFloat()
                setOnClickListener { onClick() }
                addView(UiTheme.iconView(this@MainActivity, iconRes, UiTheme.WHITE, 22))
                TextView(this@MainActivity).apply {
                    text = title; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE)
                    addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                }
                TextView(this@MainActivity).apply {
                    text = sub; textSize = 9.5f; setTextColor(0xF0FFFFFF.toInt())
                    addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                }
            }
        val hubRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hubRow1.addView(
            hubTile(R.drawable.ic_volume, "Voice & BT Studio", "Presets • Pitch • Earphone", 0xFF6B0F2B.toInt(), 0xFF280812.toInt()) {
                startActivity(Intent(this, VoiceStudioActivity::class.java))
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) }
        )
        hubRow1.addView(
            hubTile(R.drawable.ic_image, "Creator Studio", "Voice WAV • Video • Img", 0xFF0E6F52.toInt(), 0xFF073B2B.toInt()) {
                startActivity(Intent(this, CreatorStudioActivity::class.java))
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) }
        )
        sp.addView(hubRow1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val hubRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hubRow2.addView(
            hubTile(R.drawable.ic_bolt, "Plugin Store", "Add • Macro • Webhooks", 0xFF9A4D09.toInt(), 0xFF4A2104.toInt()) {
                startActivity(Intent(this, PluginStoreActivity::class.java))
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) }
        )
        hubRow2.addView(
            hubTile(R.drawable.ic_shield, "Task Box & Streaks", "Duolingo • Matiks • HUD", 0xFF4A154B.toInt(), 0xFF1F0A26.toInt()) {
                startActivity(Intent(this, TaskBoxActivity::class.java))
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) }
        )
        sp.addView(hubRow2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // === 1. BRAIN MODE ===
        val cBrain = studioCard(sp, R.drawable.ic_bolt, "Brain Mode", "Offline Only = zero network calls")
        cBrain.addView(
            UiTheme.segmentedPills(
                this,
                listOf("Auto", "Offline", "Online"),
                modes.indexOf(NetworkUtils.brainMode(this)).coerceAtLeast(0)
            ) { pos ->
                p.edit().putString("brain_mode", modes[pos]).apply()
                refreshLiveDashboard()
            }
        )
        deviceHealthTv = TextView(this).apply {
            textSize = 11.5f; setTextColor(UiTheme.MUTED)
            cBrain.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }

        // === 2. MESSAGING & CONFIRM-ONCE SEND ===
        val cMsg = studioCard(sp, R.drawable.ic_chat, "Smart Messaging (Ask-Once)", "Ek baar poochkar mic kholega, Haan par bhej dega!")
        waAccBadgeTv = TextView(this).apply {
            textSize = 10.5f; typeface = Typeface.DEFAULT_BOLD; setPadding(dp(8), dp(3), dp(8), dp(3))
            cMsg.addView(this, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(4) })
        }
        waDiagTv = TextView(this).apply {
            text = "Last diag: ${JarvisAccessibility.lastActionDiag}"
            textSize = 10.5f; setTextColor(UiTheme.MUTED)
            cMsg.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val curCh = p.getString("default_msg_channel", "whatsapp") ?: "whatsapp"
        cMsg.addView(UiTheme.segmentedPills(this, listOf("Default: WhatsApp", "Default: SMS"), if (curCh == "sms") 1 else 0) { pos ->
            p.edit().putString("default_msg_channel", if (pos == 1) "sms" else "whatsapp").apply()
        })
        cMsg.addView(UiTheme.switchRow(this, "Ek baar poochkar bhejo (Recommended)", "Ravi ko message bolne par ek baar poochega, Haan bolte hi bhej dega", !p.getBoolean("direct_send", false)) { askOnce ->
            p.edit().putBoolean("direct_send", !askOnce).apply()
        }.first)
        cMsg.addView(UiTheme.switchRow(this, "WhatsApp Auto-Send", "Send button khud dabaye (Accessibility zaroori)", p.getBoolean("wa_autosend", true)) {
            p.edit().putBoolean("wa_autosend", it).apply()
        }.first)
        cMsg.addView(actionBtn("Accessibility Settings kholo (Auto-Send ke liye)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })

        // === 2b. VIP URGENT MESSAGE ALERTS (EVEN WHEN SCREEN LOCKED) ===
        val cVip = studioCard(sp, R.drawable.ic_shield, "VIP Urgent Message Alerts", "Jaruri logo ka message phone lock par bhi bolkar bataye!")
        cVip.addView(UiTheme.switchRow(this, "VIP Spoken Alert (Screen Locked)", "Screen OFF/locked ho tab bhi alarm volume par bolega", p.getBoolean("vip_alert_on", true)) {
            p.edit().putBoolean("vip_alert_on", it).putBoolean("vip_speak_locked", it).apply()
        }.first)
        cVip.addView(UiTheme.switchRow(this, "Auto-Listen Reply / Call / Ignore", "Alert ke baad khud mic khol kar 'reply karo' ya 'call karo' sune", p.getBoolean("vip_listen_reply", true)) {
            p.edit().putBoolean("vip_listen_reply", it).apply()
        }.first)
        val vipChipsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderVipList() {
            vipChipsBox.removeAllViews()
            val vips = VipAlerts.list(this)
            if (vips.isEmpty()) {
                TextView(this).apply {
                    text = "Abhi koi VIP contact nahi hai. '+ Add VIP' dabao ya bolo: 'Mummy ko VIP mein add karo'"
                    textSize = 11f; setTextColor(UiTheme.MUTED)
                    vipChipsBox.addView(this)
                }
                return
            }
            for (nm in vips) {
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = UiTheme.round(this@MainActivity, UiTheme.SOFT_RED, 10)
                    setPadding(dp(10), dp(6), dp(6), dp(6))
                }
                TextView(this).apply {
                    text = "★ $nm"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.RED)
                    r.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
                }
                r.addView(TextView(this).apply {
                    text = "×"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.MUTED)
                    setPadding(dp(8), 0, dp(6), 0)
                    setOnClickListener { VipAlerts.remove(this@MainActivity, nm); renderVipList() }
                })
                vipChipsBox.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }
        }
        cVip.addView(vipChipsBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        twoCol(cVip,
            actionBtn("+ Add VIP Contact", UiTheme.RED, UiTheme.WHITE) {
                val et = EditText(this).apply { hint = "e.g. Mummy, Papa, Ravi, Boss" }
                AlertDialog.Builder(this).setTitle("Add VIP Contact").setView(et)
                    .setPositiveButton("Add") { _, _ ->
                        val nm = et.text.toString().trim()
                        if (VipAlerts.add(this, nm)) renderVipList()
                        else Toast.makeText(this, "Valid naam dalo!", Toast.LENGTH_SHORT).show()
                    }.setNegativeButton("Cancel", null).show()
            },
            actionBtn("Test VIP Alert", UiTheme.EMERALD, UiTheme.WHITE) {
                val sampleSender = VipAlerts.list(this).firstOrNull() ?: "Mummy"
                val msg = VipAlerts.buildAnnouncement(sampleSender, "WhatsApp", "Ghar kab aa rahe ho?", effLang())
                VipAlerts.postLockscreenAlert(this, sampleSender, "WhatsApp", "Ghar kab aa rahe ho?")
                speak(msg)
                Toast.makeText(this, "VIP Lockscreen alert tested!", Toast.LENGTH_SHORT).show()
            }
        )
        TextView(this).apply {
            text = "Honest note: Screen OFF/locked hone par (Notification Access + service ON) alert bolkar aata hai; battery dead ya phone poori tarah power-off ho to koi bhi Android app nahi chal sakta."
            textSize = 10f; setTextColor(UiTheme.MUTED)
            cVip.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        renderVipList()

        // === 3. AWAY MODE & AUTO-DM ===
        val cAway = studioCard(sp, R.drawable.ic_shield, "Away Mode & Auto-DM", "Calls & WhatsApp/Instagram/SMS/Telegram reply")
        autoDmBadgeTv = TextView(this).apply {
            textSize = 10.5f; typeface = Typeface.DEFAULT_BOLD; setPadding(dp(8), dp(3), dp(8), dp(3))
            cAway.addView(this, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6) })
        }
        val (awayRow, awSw) = UiTheme.switchRow(this, "Away Mode (Calls + Messages)", "Bahar jaane par SMS/speaker + Auto-DM ON", p.getBoolean("away_mode", false)) {
            p.edit().putBoolean("away_mode", it).putBoolean("auto_dm_on", it).apply()
            refreshStatusPill()
        }
        awaySw = awSw; cAway.addView(awayRow)
        val (dmRow, dmSw) = UiTheme.switchRow(this, "Auto-DM Reply", "Incoming message notification ka direct reply (10m cooldown)", p.getBoolean("auto_dm_on", false)) {
            p.edit().putBoolean("auto_dm_on", it).apply()
        }
        autoDmSw = dmSw; cAway.addView(dmRow)
        twoCol(cAway,
            UiTheme.switchRow(this, "WhatsApp", "DM reply", p.getBoolean("dm_wa", true)) { p.edit().putBoolean("dm_wa", it).apply() }.first,
            UiTheme.switchRow(this, "Instagram", "DM reply", p.getBoolean("dm_ig", true)) { p.edit().putBoolean("dm_ig", it).apply() }.first
        )
        twoCol(cAway,
            UiTheme.switchRow(this, "SMS", "Direct reply", p.getBoolean("dm_sms", true)) { p.edit().putBoolean("dm_sms", it).apply() }.first,
            UiTheme.switchRow(this, "Telegram", "DM reply", p.getBoolean("dm_tg", true)) { p.edit().putBoolean("dm_tg", it).apply() }.first
        )
        TextView(this).apply {
            text = "Away / Missed call message:"
            textSize = 11.5f; setTextColor(UiTheme.MUTED)
            cAway.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        msg = EditText(this).apply {
            hint = "Namaste, main abhi busy hoon…"
            setText(p.getString("msg", "") ?: "")
            setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED)
            background = UiTheme.round(this@MainActivity, UiTheme.BG, 12, UiTheme.BORDER, 1)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            cAway.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        TextView(this).apply {
            text = "Note: Non-root Android call audio stream mein TTS inject block karta hai; Away SMS + Auto-DM sabse reliable tareeka hai."
            textSize = 10.5f; setTextColor(UiTheme.MUTED)
            cAway.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        twoCol(cAway,
            actionBtn("Notification Access ON", UiTheme.RED, UiTheme.WHITE) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            actionBtn("Auto-Reply Log") {
                showChat()
                val (s, d) = SarveshNotificationListener.formatLog(this, effLang())
                bubble("a", s, badge = "AUTO-DM")
                if (d.isNotBlank()) bubble("a", d, selectable = true, badge = "LOG")
            }
        )

        // === 4. BATTERY CHARGE ALERT ===
        val cBat = studioCard(sp, R.drawable.ic_battery, "Battery Charge Alert", "Bolkar aur notification se bataye")
        cBat.addView(UiTheme.switchRow(this, "Charge Complete Voice Alert", "Set % par bolkar batayega (service ON rakhein)", p.getBoolean("charge_alert_on", true)) {
            p.edit().putBoolean("charge_alert_on", it).apply()
        }.first)
        val curPct = p.getInt("charge_alert_pct", 80)
        cBat.addView(UiTheme.segmentedPills(this, chargePcts.map { "$it%" }, chargePcts.indexOf(curPct).let { if (it < 0) 0 else it }) { pos ->
            p.edit().putInt("charge_alert_pct", chargePcts[pos]).apply()
        })
        cBat.addView(UiTheme.switchRow(this, "Low Battery Alert (20%)", "20% se kam par charger ki yaad dilaye", p.getBoolean("low_battery_alert", true)) {
            p.edit().putBoolean("low_battery_alert", it).apply()
        }.first)

        // === 5. CLAUDE / AI APP WATCHDOG ===
        val cWatch = studioCard(sp, R.drawable.ic_watch, "Claude & AI App Watchdog", "Prompt type + completion/error alerts")
        watchStatusTv = TextView(this).apply {
            text = AppWatch.summary(); textSize = 12f; setTextColor(UiTheme.MUTED)
            cWatch.addView(this)
        }
        twoCol(cWatch,
            actionBtn("Claude Handoff Test", UiTheme.RED, UiTheme.WHITE) {
                showChat(); process("claude se calculator app banana hai")
            },
            actionBtn("Stop Watch") {
                AppWatch.stop(); refreshLiveDashboard()
            }
        )

        // === 6. JOB PROFILE & CAREER HELPER ===
        val cJob = studioCard(sp, R.drawable.ic_note, "Job Profile & Career Helper", "Offline resume, cover letter, HR DM & interview prep")
        val prof = JobHelper.getProfile(this)
        fun jf(h: String, k: String) = EditText(this).apply {
            hint = h; setText(prof.optString(k)); setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED)
            textSize = 13f
            background = UiTheme.round(this@MainActivity, UiTheme.BG, 10, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            cJob.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }
        val jName = jf("Full Name", "name")
        val jRole = jf("Target Role (e.g. Android Developer)", "role")
        val jSkills = jf("Skills (e.g. Kotlin, Python, Git)", "skills")
        val jExp = jf("Experience (e.g. Fresher / 1 year)", "exp")
        val jCity = jf("City", "city")
        val jPhone = jf("Phone", "phone")
        val jEmail = jf("Email", "email")
        cJob.addView(actionBtn("Save Job Profile", UiTheme.EMERALD, UiTheme.WHITE) {
            JobHelper.saveProfile(this, jName.text.toString(), jRole.text.toString(), jSkills.text.toString(), jExp.text.toString(), jCity.text.toString(), jPhone.text.toString(), jEmail.text.toString())
            Toast.makeText(this, "Job profile saved offline!", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })
        twoCol(cJob,
            actionBtn("Resume Banao") { showChat(); process("resume banao") },
            actionBtn("Cover Letter") { showChat(); process("cover letter banao") }
        )
        twoCol(cJob,
            actionBtn("HR Cold Message") { showChat(); process("hr message") },
            actionBtn("Interview Prep") { showChat(); process("interview prep") }
        )

        // === 7. OFFLINE AI MODEL (Qwen2.5 1.5B) ===
        val cModel = studioCard(sp, R.drawable.ic_cpu, "Offline AI Model (Qwen2.5 1.5B)", "Direct HTTPS (Resumable) • ~1.04 GB (Apache-2.0)")
        modelStatusTv = TextView(this).apply {
            textSize = 12f
            setTextColor(UiTheme.INK)
            setPadding(0, dp(2), 0, dp(4))
            cModel.addView(this)
        }
        dlProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
            cModel.addView(this, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(6) })
        }
        val (wfRow, wfSw) = UiTheme.switchRow(this, "Download sirf Wi-Fi par", "OFF = Mobile Data aur Wi-Fi dono par chalega", p.getBoolean("wifi_only_dl", false)) {
            p.edit().putBoolean("wifi_only_dl", it).apply()
        }
        wifiOnlySw = wfSw; cModel.addView(wfRow)
        cModel.addView(UiTheme.segmentedPills(this, ctxSizes.map { "$it ctx" }, ctxSizes.indexOf(selectedCtx()).let { if (it < 0) 1 else it }) { pos ->
            p.edit().putInt("local_ctx", ctxSizes[pos]).apply()
        })
        twoCol(cModel,
            actionBtn("Download", UiTheme.RED, UiTheme.WHITE) {
                startQwenDownload()
            },
            actionBtn("Import .gguf") {
                openGgufPicker()
            }
        )
        twoCol(cModel,
            actionBtn("Load Local AI", UiTheme.EMERALD, UiTheme.WHITE) {
                promptLoadLocalAi()
            },
            actionBtn("Unload AI") {
                if (!LlamaCppEngine.isReady()) {
                    modelNotice("Local AI abhi loaded nahi hai.", toast = true, persist = false)
                } else {
                    LlamaCppEngine.unloadShared()
                    lastModelNotice = ""
                    modelNotice("Local AI unload ho gaya.", toast = true, persist = true)
                }
                refreshLiveDashboard()
            }
        )
        twoCol(cModel,
            actionBtn("Cancel Download") {
                val active = ModelDownloadManager.isDirectDownloading || ModelDownloadManager.savedDownloadId(this) >= 0L
                ModelDownloadManager.cancelDownload(this)
                stopDownloadPolling()
                if (active) {
                    modelNotice("Download cancel/pause kar di gayi.", toast = true, persist = false)
                } else {
                    modelNotice("Koi download abhi chal nahi rahi hai.", toast = true, persist = false)
                }
                refreshLiveDashboard()
            },
            actionBtn("Delete Model") {
                AlertDialog.Builder(this).setTitle("Model delete karein?")
                    .setMessage("Downloaded Qwen2.5 file aur adhoori .part file dono delete ho jayengi.")
                    .setPositiveButton("Delete") { _, _ ->
                        val removed = ModelDownloadManager.deleteModel(this)
                        stopDownloadPolling()
                        lastModelNotice = ""
                        modelNotice(
                            if (removed) "Model aur temp files delete ho gayi." else "Delete karne ke liye koi model file nahi mili.",
                            toast = true,
                            persist = false
                        )
                        refreshLiveDashboard()
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        )

        // === 8. LANGUAGE, VOICE & BLUETOOTH MIC ===
        val activePreset = VoicePresets.byId(VoicePresets.savedPresetId(this))?.title ?: "Warm Classic"
        val cVoice = studioCard(sp, R.drawable.ic_volume, "Language, Awaaz & Bluetooth Mic", "Preset: $activePreset • Pitch ${String.format(Locale.US, "%.2f", VoicePresets.savedPitch(this))} • ${BluetoothMicRouter.currentRouteLabel}")
        cVoice.addView(UiTheme.segmentedPills(this, listOf("हिंदी", "Hinglish", "English"), langs.indexOf(lang()).coerceAtLeast(0)) { pos ->
            p.edit().putString("lang", langs[pos]).apply(); applyTts(force = true)
        })
        val curRate = p.getFloat("rate", 1.0f)
        val rateRow = UiTheme.segmentedPills(this, listOf("0.6x", "0.8x", "1.0x", "1.25x"), rates.indexOfFirst { it == curRate }.let { if (it < 0) 2 else it }) { pos ->
            p.edit().putFloat("rate", rates[pos]).apply(); applyTts(force = true)
        }
        cVoice.addView(rateRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        cVoice.addView(UiTheme.switchRow(this, "Bluetooth Mic Auto-Switch", "Earphone band hone par phone mic khud chalu rahega", p.getBoolean("bt_mic_enabled", true)) {
            p.edit().putBoolean("bt_mic_enabled", it).apply()
            startService(Intent(this, JarvisService::class.java).setAction("REFRESH_AUDIO"))
        }.first)
        twoCol(cVoice,
            actionBtn("Voice & BT Studio", UiTheme.RED, UiTheme.WHITE) { startActivity(Intent(this, VoiceStudioActivity::class.java)) },
            actionBtn("Awaaz Test", UiTheme.EMERALD, UiTheme.WHITE) { showChat(); speak(sample()) }
        )
        twoCol(cVoice,
            actionBtn("Awaaz Chuno") { showChat(); pickVoice() },
            actionBtn("Next Voice") { showChat(); nextVoice() }
        )

        // === 8b. PC ROUTINES & WORKSPACE STUDIO ===
        val cStudio = studioCard(sp, R.drawable.ic_image, "Studio Tools, Task Box & Sidebar", "Streaks, Edge Sidebar, File Desk, Nano Banana 2")
        twoCol(cStudio,
            actionBtn("Task Box & Streaks", UiTheme.RED, UiTheme.WHITE) { startActivity(Intent(this, TaskBoxActivity::class.java)) },
            actionBtn("Toggle Edge Sidebar", UiTheme.AMBER, UiTheme.WHITE) {
                if (FloatingSidebarService.isRunning) {
                    FloatingSidebarService.stop(this)
                    Toast.makeText(this, "Sidebar band kar diya", Toast.LENGTH_SHORT).show()
                } else if (!Settings.canDrawOverlays(this)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    FloatingSidebarService.start(this)
                    Toast.makeText(this, "Floating Edge Sidebar ON!", Toast.LENGTH_SHORT).show()
                }
            }
        )
        twoCol(cStudio,
            actionBtn("File Desk / Code", UiTheme.SOFT_RED, UiTheme.RED) { startActivity(Intent(this, FileDeskActivity::class.java)) },
            actionBtn("Image / Nano Banana 2", UiTheme.EMERALD, UiTheme.WHITE) { startActivity(Intent(this, ImageStudioActivity::class.java)) }
        )
        twoCol(cStudio,
            actionBtn("Morning Routine") { showChat(); process("morning routine") },
            actionBtn("Study Mode") { showChat(); process("study mode") }
        )
        twoCol(cStudio,
            actionBtn("Night Mode") { showChat(); process("night mode") },
            actionBtn("Coding Mode") { showChat(); process("coding mode") }
        )
        val rNameEt = EditText(this).apply {
            hint = "Custom routine naam (e.g. gym)"; setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED); textSize = 12.5f
            background = UiTheme.round(this@MainActivity, UiTheme.BG, 10, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            cStudio.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        val rStepsEt = EditText(this).apply {
            hint = "Steps ';' se alag (e.g. volume 90; 45 min timer)"; setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED); textSize = 12.5f
            background = UiTheme.round(this@MainActivity, UiTheme.BG, 10, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            cStudio.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }
        customRoutineBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun refreshRoutineList() {
            customRoutineBox.removeAllViews()
            for ((nm, st) in Workflows.listCustom(this)) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(2)) }
                TextView(this).apply {
                    text = "$nm → ${st.take(32)}"; textSize = 11.5f; setTextColor(UiTheme.INK)
                    r.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
                }
                r.addView(actionBtn("Run", UiTheme.SOFT_RED, UiTheme.RED) { showChat(); process("routine $nm") }, LinearLayout.LayoutParams(-2, dp(30)))
                r.addView(actionBtn("X", UiTheme.BG, UiTheme.MUTED) { Workflows.deleteCustom(this, nm); refreshRoutineList() }, LinearLayout.LayoutParams(dp(34), dp(30)).apply { leftMargin = dp(4) })
                customRoutineBox.addView(r)
            }
        }
        cStudio.addView(actionBtn("Save Custom Routine", UiTheme.SOFT_RED, UiTheme.RED) {
            if (Workflows.saveCustom(this, rNameEt.text.toString(), rStepsEt.text.toString())) {
                rNameEt.setText(""); rStepsEt.setText(""); refreshRoutineList()
                Toast.makeText(this, "Routine saved!", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(6) })
        cStudio.addView(customRoutineBox)
        refreshRoutineList()

        // === 8b2. HUMAN COMPANION & UNLOCK PA ===
        val cHuman = studioCard(sp, R.drawable.ic_chat, "Human Companion & Unlock PA", "Phone kholte hi greeting • Emails, Apna/WorkIndia & Mirror Eye")
        humanDigestTv = TextView(this).apply {
            textSize = 11.5f; setTextColor(UiTheme.MUTED)
            cHuman.addView(this)
        }
        cHuman.addView(UiTheme.switchRow(this, "Phone Unlock Greeting", "Phone unlock hote hi hello + email/job summary", p.getBoolean("human_unlock_on", true)) {
            p.edit().putBoolean("human_unlock_on", it).apply()
        }.first)
        cHuman.addView(UiTheme.switchRow(this, "Speak Greeting Aloud", "Silent/Vibrate mode par khud chup rahega", p.getBoolean("human_speak_on_unlock", true)) {
            p.edit().putBoolean("human_speak_on_unlock", it).apply()
        }.first)
        val cdVals = listOf(15, 30, 60)
        val curCd = p.getInt("human_unlock_cooldown_min", 30)
        cHuman.addView(UiTheme.segmentedPills(this, listOf("Cooldown 15m", "30m", "60m"), cdVals.indexOf(curCd).let { if (it < 0) 1 else it }) { pos ->
            p.edit().putInt("human_unlock_cooldown_min", cdVals[pos]).apply()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        twoCol(cHuman,
            actionBtn("Human Look (Eye)", UiTheme.RED, UiTheme.WHITE) {
                startActivity(Intent(this, HumanVisionActivity::class.java).putExtra("autoSnap", true))
            },
            actionBtn("Daily Brief", UiTheme.EMERALD, UiTheme.WHITE) {
                showChat(); process("daily brief")
            }
        )
        twoCol(cHuman,
            actionBtn("Jobs (Apna/WorkIndia)") { showChat(); process("jobs batao") },
            actionBtn("Emails Inbox") { showChat(); process("emails batao") }
        )
        cHuman.addView(actionBtn("Clear Email/Job Digest") {
            DailyBrief.clear(this); refreshLiveDashboard()
            Toast.makeText(this, "Local email/job digest cleared!", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(6) })

        // === 8b3. ANTI-THEFT FACE GUARD & LOST PHONE ===
        val cGuard = studioCard(sp, R.drawable.ic_shield, "Anti-Theft Face Guard", "Face Check • Siren • Intruder Photo • GPS • Trusted SMS")
        val guardState = if (AntiTheftGuard.isGuardArmed(this)) "ARMED • Protecting unlock" else "Disarmed • Set PIN + Enroll Face to arm"
        cGuard.addView(TextView(this).apply {
            text = "Status: $guardState  •  Events: ${AntiTheftGuard.listEvents(this@MainActivity).size}"
            textSize = 11.5f; setTextColor(UiTheme.MUTED)
        })
        twoCol(cGuard,
            actionBtn("Open Face Guard", UiTheme.RED, UiTheme.WHITE) {
                startActivity(Intent(this, SecurityGuardActivity::class.java).putExtra("mode", "dashboard"))
            },
            actionBtn("Phone Location", UiTheme.EMERALD, UiTheme.WHITE) {
                showChat(); process("meri location batao")
            }
        )
        twoCol(cGuard,
            actionBtn("Enroll Owner Face") {
                startActivity(Intent(this, SecurityGuardActivity::class.java).putExtra("mode", "enroll"))
            },
            actionBtn("Upwork Mail Demo") {
                showChat(); process("mail mein saare upwork ke email lakar do")
            }
        )

        // === 8c. SELF-LEARNING & CUSTOM RULES ===
        val cSelf = studioCard(sp, R.drawable.ic_bolt, "Self-Learning & Custom Rules", "Bol kar apna rule sikhao ya setting badlo")
        rulesCountTv = TextView(this).apply {
            textSize = 11.5f; setTextColor(UiTheme.MUTED)
            cSelf.addView(this)
        }
        twoCol(cSelf,
            actionBtn("View Config & Rules", UiTheme.RED, UiTheme.WHITE) {
                showChat(); process("apne rules dikhao")
            },
            actionBtn("Clear Rules") {
                SelfConfig.clearRules(this); refreshLiveDashboard()
                Toast.makeText(this, "Saare custom rules hata diye!", Toast.LENGTH_SHORT).show()
            }
        )

        // === 9. NOTES, MEMORY & TASKS ===
        val cMem = studioCard(sp, R.drawable.ic_note, "Notes, Memory Hub & Tasks")
        memCountTv = TextView(this).apply { textSize = 12f; setTextColor(UiTheme.MUTED); cMem.addView(this) }
        twoCol(cMem,
            actionBtn("Memory Hub", UiTheme.RED, UiTheme.WHITE) { startActivity(Intent(this, MemoryDashboardActivity::class.java)) },
            actionBtn("Privacy & Audit", UiTheme.EMERALD, UiTheme.WHITE) { startActivity(Intent(this, PrivacySecurityActivity::class.java)) }
        )
        twoCol(cMem,
            actionBtn("Notes Dekho") { showChat(); process("mere notes dikhao") },
            actionBtn("Tasks Dekho") { showChat(); process("mere tasks dikhao") }
        )
        twoCol(cMem,
            actionBtn("Clear Notes") { MemoryStore.clearNotes(this); refreshLiveDashboard() },
            actionBtn("Routine Logs") {
                val logs = Workflows.loadLogs(this)
                AlertDialog.Builder(this)
                    .setTitle("Automation Execution Logs")
                    .setMessage(if (logs.isEmpty()) "Abhi koi routine run log nahi hai." else logs.take(12).joinToString("\n\n"))
                    .setPositiveButton("OK", null).show()
            }
        )
        cMem.addView(UiTheme.switchRow(this, "Futuristic Dark Theme", "Restart screen immediately on toggle", p.getBoolean("dark_theme", true)) { dark ->
            p.edit().putBoolean("dark_theme", dark).apply()
            UiTheme.applyPalette(dark)
            recreate()
        }.first)

        // === 10. PERMISSIONS HEALTH & SERVICE ===
        val cSvc = studioCard(sp, R.drawable.ic_shield, "Permissions & Background Service", "Live health status")
        permListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; cSvc.addView(this) }
        val (mgRow, _) = UiTheme.switchRow(this, "Reel / Video Audio Guard", "Reel/YouTube chalte waqt mic band (awaj mute nahi hogi)", p.getBoolean("media_guard", true)) {
            p.edit().putBoolean("media_guard", it).apply()
            if (it) startSvc("START")
        }
        cSvc.addView(mgRow)
        val (wkRow, wkS) = UiTheme.switchRow(this, "Strict Wake Word: Sarvesh / Jarvis", "Sirf shuru mein 'Hello Sarvesh' / 'Hey Jarvis' par suno", p.getBoolean("wake", false)) {
            p.edit().putBoolean("wake", it).apply()
        }
        wakeSw = wkS; cSvc.addView(wkRow)
        val (alRow, alS) = UiTheme.switchRow(this, "Always Listening (Risky)", "OFF rakhein — ON par TV/Reel ki baat bhi sun sakta hai", p.getBoolean("always", false)) { on ->
            if (on) {
                AlertDialog.Builder(this)
                    .setTitle("Always Listening ON karein?")
                    .setMessage("Isse bina 'Sarvesh' bole bhi mic sunega aur TV ya aas-paas ke logon ki baat maan sakta hai. Behtar hai sirf 'Strict Wake Word' ON rakhein.")
                    .setPositiveButton("Phir bhi ON") { _, _ -> p.edit().putBoolean("always", true).apply() }
                    .setNegativeButton("OFF rakhein (Safe)") { _, _ ->
                        alwaysSw.isChecked = false
                        p.edit().putBoolean("always", false).apply()
                    }.show()
            } else {
                p.edit().putBoolean("always", false).apply()
            }
        }
        alwaysSw = alS; cSvc.addView(alRow)
        twoCol(cSvc,
            actionBtn("Allow Permissions", UiTheme.RED, UiTheme.WHITE) {
                val perms = mutableListOf(
                    Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE,
                    Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_CONTACTS,
                    Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.SEND_SMS
                )
                if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
                requestPermissions(perms.toTypedArray(), 1)
            },
            actionBtn("Battery Unrestricted") { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        )
        twoCol(cSvc,
            actionBtn("Overlay Allow") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            actionBtn("Notif Access") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        )
        twoCol(cSvc,
            actionBtn("START Service", UiTheme.EMERALD, UiTheme.WHITE) {
                save(); startSvc("START"); showChat(); log("Sarvesh background service chalu hai (Voice + Battery Alert + Away Mode).")
            },
            actionBtn("STOP Service", UiTheme.RED, UiTheme.WHITE) {
                stopService(Intent(this, JarvisService::class.java)); showChat(); log("Service band.")
            }
        )

        // === 11. OPTIONAL GEMINI API KEY (ENCRYPTED VAULT) ===
        val cApi = studioCard(sp, R.drawable.ic_key, "Optional Gemini API Key", "Encrypted via AndroidKeyStore AES-256-GCM")
        key = EditText(this).apply {
            hint = "AIza... (optional)"
            setText(SecureVault.getApiKey(this@MainActivity))
            setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED)
            background = UiTheme.round(this@MainActivity, UiTheme.BG, 12, UiTheme.BORDER, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            cApi.addView(this)
        }
        cApi.addView(actionBtn("Key Check", UiTheme.AMBER, UiTheme.WHITE) {
            save()
            val k = SecureVault.getApiKey(this)
            showChat(); log("Key check chal raha hai…")
            Thread { val r = Brain.check(k); runOnUiThread { log(r) } }.start()
        }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })

        // Quick-Action Horizontal Chips
        chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(10), dp(6), dp(10), dp(4))
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = listOf(
            "Memory Hub" to "memory dashboard kholo",
            "Privacy" to "security audit karo",
            "Guard" to "anti theft guard",
            "Location" to "meri location batao",
            "Upwork Mail" to "mail mein saare upwork ke email lakar do",
            "Screen Q&A" to "screen par sawal ka jawab do",
            "Brief" to "daily brief",
            "Look" to "dekho main kya kar raha hoon",
            "Jobs" to "jobs batao",
            "Emails" to "emails batao",
            "Task Box" to "task box kholo",
            "Sidebar" to "sidebar on",
            "Duolingo" to "duolingo daily streak",
            "Matiks" to "matiks daily streak",
            "Nano Banana" to "nano banana 2 image studio",
            "Phonk" to "spotify on kar phonk song play",
            "Rules" to "apne rules dikhao",
            "Image" to "image studio",
            "File Desk" to "file desk kholo",
            "Morning" to "morning routine",
            "Night" to "night mode",
            "Message" to "bhai Ravi ko message karo",
            "Away Mode" to "away mode on",
            "80% Alert" to "80% charge ho jaye to batana",
            "Claude" to "claude se calculator app banana hai",
            "Watch Chat" to "is chat par dhyan rakho jo poocha wo bata dena",
            "Resume" to "resume banao",
            "Torch ON" to "torch on",
            "Torch OFF" to "torch off",
            "Tasks" to "mere tasks dikhao",
            "Notes" to "mere notes dikhao",
            "Battery" to "battery",
            "Help" to "help"
        )
        for ((lbl, cmd) in chips) {
            val tv = TextView(this).apply {
                text = lbl; textSize = 11.5f; setTextColor(UiTheme.RED); typeface = Typeface.DEFAULT_BOLD
                background = UiTheme.round(this@MainActivity, UiTheme.CARD, 16, UiTheme.BORDER, 1)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { process(cmd) }
            }
            chipRow.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        chipScroll.addView(chipRow)
        root.addView(chipScroll, LinearLayout.LayoutParams(-1, -2))

        // Attachment Preview Chip Strip
        attachBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.round(this@MainActivity, UiTheme.CARD, 14, UiTheme.RED, 1)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            visibility = View.GONE
        }
        attachThumb = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        attachBar.addView(attachThumb, LinearLayout.LayoutParams(dp(34), dp(34)))
        attachNameTv = TextView(this).apply {
            textSize = 12f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD
            attachBar.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        }
        attachBar.addView(iconCircleBtn(R.drawable.ic_close, UiTheme.SOFT_RED, UiTheme.RED, 28) { clearAttachment() })
        root.addView(attachBar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(2), dp(10), dp(2)) })

        // Live Inline Recording Equalizer Strip
        recBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.round(this@MainActivity, UiTheme.SOFT_RED, 16, UiTheme.RED, 1)
            setPadding(dp(12), dp(6), dp(10), dp(6))
            visibility = View.GONE
        }
        waveform = WaveformView(this)
        recBar.addView(waveform, LinearLayout.LayoutParams(dp(90), dp(26)))
        recStatusTv = TextView(this).apply {
            text = "Sun raha hoon…"; textSize = 12f; setTextColor(UiTheme.RED); typeface = Typeface.DEFAULT_BOLD
            recBar.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        }
        recBar.addView(iconCircleBtn(R.drawable.ic_close, UiTheme.CARD, UiTheme.RED, 28) { stopInlineMic(submit = false) })
        root.addView(recBar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(2), dp(10), dp(2)) })

        // Floating Pill Composer Bar with + Attach and vector icons
        composerWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiTheme.round(this@MainActivity, UiTheme.CARD, 26, UiTheme.BORDER, 1)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        composerWrap.addView(
            iconCircleBtn(R.drawable.ic_plus, UiTheme.SOFT_RED, UiTheme.RED, 38) { showAttachMenu() },
            LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(4) }
        )
        input = EditText(this).apply {
            hint = "Boliye, likhiye ya + se attach karein…"
            setHintTextColor(UiTheme.MUTED)
            setTextColor(UiTheme.INK)
            background = null
            textSize = 14.5f
            setPadding(dp(6), dp(8), dp(6), dp(8))
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        composerWrap.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        fun sendTyped() {
            val q = input.text.toString().trim()
            if (q.isNotEmpty() || pendingAttachment != null) { process(q); input.setText("") }
        }
        input.setOnEditorActionListener { _, _, _ -> sendTyped(); true }

        micBtnWrap = iconCircleBtn(R.drawable.ic_mic, UiTheme.SOFT_RED, UiTheme.RED, 40) { toggleInlineMic() }
        composerWrap.addView(micBtnWrap, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(4) })
        composerWrap.addView(
            iconCircleBtn(R.drawable.ic_wave, UiTheme.EMERALD, UiTheme.WHITE, 40) { openVoice() },
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(5) }
        )
        val sendBtn = FrameLayout(this).apply {
            background = UiTheme.gradientRound(this@MainActivity, UiTheme.RED_LIGHT, UiTheme.RED_DARK, 20)
            addView(UiTheme.iconView(this@MainActivity, R.drawable.ic_send, UiTheme.WHITE, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { sendTyped() }
        }
        composerWrap.addView(sendBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(5) })
        root.addView(composerWrap, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(4), dp(10), dp(10)) })

        // Voice Mode Overlay — Red & Light radial aesthetic with reactive orb & tap-to-interrupt
        vo = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFFFFF5F7.toInt(), 0xFFFFDCE5.toInt())
            )
            visibility = View.GONE
            isClickable = true
        }
        orb = OrbView(this).apply {
            setOnClickListener { startSvc("INTERRUPT") }
        }
        vo.addView(orb, FrameLayout.LayoutParams(-1, -1))
        orbLabel = TextView(this).apply {
            text = "Sun raha hoon…"; setTextColor(UiTheme.RED); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        }
        vo.addView(orbLabel, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(76) })
        cap = TextView(this).apply {
            setTextColor(UiTheme.INK); textSize = 15.5f; gravity = Gravity.CENTER
            background = UiTheme.round(this@MainActivity, 0xCCFFFFFF.toInt(), 18, UiTheme.BORDER, 1)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        vo.addView(cap, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(20), 0, dp(20), dp(128))
        })
        val vRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        vRow.addView(actionBtn("Pause / Resume", UiTheme.CARD, UiTheme.INK) { startSvc("PAUSE_TOGGLE") },
            LinearLayout.LayoutParams(-2, dp(48)).apply { rightMargin = dp(10) })
        vRow.addView(actionBtn("Band karo", UiTheme.RED, UiTheme.WHITE) { closeVoice() },
            LinearLayout.LayoutParams(-2, dp(48)))
        vo.addView(vRow, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(54) })

        val frame = FrameLayout(this)
        frame.addView(root, FrameLayout.LayoutParams(-1, -1))
        frame.addView(vo, FrameLayout.LayoutParams(-1, -1))

        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        JarvisService.log = { s -> runOnUiThread { log(s); if (voiceUp) cap.text = s.take(180) } }
        setContentView(frame)

        // Restore saved offline chat history or display unique welcome hero card
        val saved = ChatStore.load(this)
        if (saved.isNotEmpty()) {
            for (e in saved) bubble(e.role, e.text, e.selectable, persist = false)
        } else {
            addWelcomeHero()
        }

        refreshStatusPill()
        startBannerPoll()
        Thread { Match.warmApps(this) }.start()
        if (ModelDownloadManager.isDirectDownloading || (ModelDownloadManager.savedDownloadId(this) >= 0L && ModelDownloadManager.existingValidModel(this) == null)) {
            startDownloadPolling()
        }
    }

    override fun onResume() {
        super.onResume()
        if (ModelDownloadManager.isDirectDownloading && dlPollRunnable == null) {
            startDownloadPolling()
        }
        if (::settings.isInitialized && settings.visibility == View.VISIBLE) {
            refreshLiveDashboard()
        } else {
            refreshStatusPill()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            LlamaCppEngine.unloadShared()
            refreshLiveDashboard()
        }
    }

    override fun onDestroy() {
        stopDownloadPolling()
        bannerPollRunnable?.let { uiHandler.removeCallbacks(it) }
        try { inlineSr?.destroy() } catch (_: Exception) {}
        JarvisService.log = null
        JarvisService.state = null
        JarvisService.rms = null
        JarvisService.partial = null
        tts?.shutdown()
        super.onDestroy()
    }
}
