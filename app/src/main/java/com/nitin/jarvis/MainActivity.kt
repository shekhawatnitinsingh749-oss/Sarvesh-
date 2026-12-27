package com.nitin.jarvis

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.Gravity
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

// Animated Voice Orb matching Sarvesh Red & Light theme
class OrbView(c: android.content.Context) : View(c) {
    var mode = 0
        set(v) { field = v; invalidate() }
    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatCount = android.animation.ValueAnimator.INFINITE
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val base = minOf(width, height) * 0.19f
        val color = when (mode) {
            1 -> 0xFFD7193F.toInt() // listening - Sarvesh Red
            2 -> 0xFFD97706.toInt() // thinking - Amber
            3 -> 0xFF1B8A5A.toInt() // speaking - Emerald
            else -> 0xFFB08E96.toInt() // idle
        }
        val amp = when (mode) { 1 -> 0.11f; 2 -> 0.06f; 3 -> 0.22f; else -> 0.03f }
        val spd = if (mode == 2) 3f else 1f
        val s = Math.sin(t * spd * 2 * Math.PI).toFloat()
        val r = base * (1f + amp * s)
        paint.style = Paint.Style.FILL
        for (i in 3 downTo 1) {
            paint.color = color
            paint.alpha = 26 + (3 - i) * 14
            cv.drawCircle(cx, cy, r * (1f + 0.30f * i), paint)
        }
        paint.color = color
        paint.alpha = 255
        cv.drawCircle(cx, cy, r, paint)
    }
}

class MainActivity : Activity() {
    companion object {
        private const val REQ_VOICE = 77
        private const val REQ_IMPORT_GGUF = 88
    }

    // Sarvesh V2.9 Red & Light Palette (no black UI)
    private val bgc = 0xFFFFF5F6.toInt()
    private val cardc = 0xFFFFFFFF.toInt()
    private val softRed = 0xFFFCE8EC.toInt()
    private val borderc = 0xFFF0CFD6.toInt()
    private val red = 0xFFD7193F.toInt()
    private val emerald = 0xFF1B8A5A.toInt()
    private val amber = 0xFFD97706.toInt()
    private val ink = 0xFF271A1D.toInt()
    private val mutedInk = 0xFF6E555A.toInt()
    private val white = 0xFFFFFFFF.toInt()

    private var tts: TextToSpeech? = null
    private val hist = JSONArray()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var dlPollRunnable: Runnable? = null

    private lateinit var msgBox: LinearLayout
    private lateinit var msgScroll: ScrollView
    private lateinit var settings: ScrollView
    private lateinit var statusPill: TextView
    private lateinit var modelStatusTv: TextView
    private lateinit var deviceHealthTv: TextView
    private lateinit var dlProgress: ProgressBar
    private lateinit var wifiOnlyCb: CheckBox
    private lateinit var input: EditText
    private lateinit var key: EditText
    private lateinit var msg: EditText
    private lateinit var wk: CheckBox
    private lateinit var alw: CheckBox
    private lateinit var orb: OrbView
    private lateinit var orbLabel: TextView
    private lateinit var cap: TextView
    private lateinit var vo: FrameLayout

    private var voiceUp = false
    private var warned = false
    private var modelBusy = false

    private val p by lazy { getSharedPreferences("j", MODE_PRIVATE) }
    private val langs = listOf("hi", "hinglish", "en")
    private val rates = listOf(0.6f, 0.8f, 1.0f, 1.25f)
    private val modes = listOf(NetworkUtils.MODE_AUTO, NetworkUtils.MODE_OFFLINE, NetworkUtils.MODE_ONLINE)
    private val ctxSizes = listOf(1024, 1536, 2048)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(fill: Int, r: Int = 18, strokeColor: Int? = null, strokeDp: Int = 1) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(r).toFloat()
        if (strokeColor != null) setStroke(dp(strokeDp), strokeColor)
    }

    private fun lang(): String = p.getString("lang", "hi") ?: "hi"
    private fun effLang(): String = if (lang() == "hi" && p.getBoolean("hiMissing", false)) "hinglish" else lang()
    private fun selectedCtx(): Int = p.getInt("local_ctx", 1536).coerceIn(512, 2048)
    private fun scrollDown() { msgScroll.post { msgScroll.fullScroll(View.FOCUS_DOWN) } }

    private fun refreshStatusPill() {
        val mode = NetworkUtils.brainMode(this)
        val online = NetworkUtils.isOnline(this)
        val hasKey = !(p.getString("key", "") ?: "").isBlank()
        val (label, bg, fg) = when {
            LlamaCppEngine.isReady() -> Triple("LOCAL AI", 0xFFE3F5EC.toInt(), emerald)
            mode == NetworkUtils.MODE_OFFLINE -> Triple("OFFLINE", softRed, red)
            online && hasKey -> Triple("AUTO • ONLINE", 0xFFE3F5EC.toInt(), emerald)
            else -> Triple("OFFLINE READY", softRed, red)
        }
        statusPill.text = label
        statusPill.background = rounded(bg, 14, fg, 1)
        statusPill.setTextColor(fg)
    }

    private fun refreshModelPanel() {
        if (!::modelStatusTv.isInitialized) return
        val h = ModelDownloadManager.deviceHealth(this)
        val freeGb = String.format(Locale.US, "%.1f", h.availStorageMb / 1024.0)
        deviceHealthTv.text = "RAM: ${h.availRamMb} MB free / ${h.totalRamMb} MB • Storage: $freeGb GB free"

        val existing = ModelDownloadManager.existingValidModel(this)
        val dlId = ModelDownloadManager.savedDownloadId(this)
        val dlState = if (dlId >= 0L) ModelDownloadManager.query(this, dlId) else null

        val statusTxt = when {
            modelBusy -> "Kaam chal raha hai…"
            LlamaCppEngine.isReady() -> "Loaded: ${ModelDownloadManager.MODEL_NAME} (${LlamaCppEngine.shared?.contextSize} ctx) — 100% offline!"
            dlState?.status == DownloadManager.STATUS_RUNNING || dlState?.status == DownloadManager.STATUS_PENDING ->
                "Downloading model… ${dlState.progress}%"
            existing != null && !LlamaCppEngine.nativeReady ->
                "GGUF mila (${ModelDownloadManager.modelSizeLabel(existing)}), par is build mein native llama.cpp nahi hai."
            existing != null ->
                "GGUF ready (${ModelDownloadManager.modelSizeLabel(existing)}) • 'Load Local AI' dabao."
            !LlamaCppEngine.nativeReady ->
                "Built-in offline engine active. Local GGUF AI ke liye native llama.cpp APK chahiye (GitHub Actions build)."
            else ->
                "Model installed nahi hai. Built-in offline engine abhi ready hai; full LLM chat ke liye download ya import karo."
        }
        modelStatusTv.text = statusTxt
        if (dlState?.status == DownloadManager.STATUS_RUNNING) {
            dlProgress.visibility = View.VISIBLE
            dlProgress.progress = dlState.progress
        } else {
            dlProgress.visibility = View.GONE
        }
        refreshStatusPill()
    }

    private fun startDownloadPolling() {
        stopDownloadPolling()
        dlPollRunnable = object : Runnable {
            override fun run() {
                val dlId = ModelDownloadManager.savedDownloadId(this@MainActivity)
                if (dlId < 0L) return
                val st = ModelDownloadManager.query(this@MainActivity, dlId)
                refreshModelPanel()
                when (st?.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        val valid = ModelDownloadManager.validateDownloadedModel(this@MainActivity)
                        if (valid != null) log("\u2705 Model download & GGUF verify ho gaya! Settings > Load Local AI dabao.")
                        else log("\u26A0 Download complete par GGUF validation fail hui. Dobara koshish karo.")
                        stopDownloadPolling()
                    }
                    DownloadManager.STATUS_FAILED -> {
                        log("\u26A0 Model download fail hui (code ${st.reason}). Wi-Fi check karo ya local .gguf import karo.")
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

    private fun bubble(role: String, text: String, selectable: Boolean = false, persist: Boolean = false): TextView {
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(when (role) { "u" -> white; "s" -> mutedInk; else -> ink })
            textSize = if (role == "s") 12f else 15.5f
            setLineSpacing(0f, 1.18f)
            setTextIsSelectable(selectable)
        }
        val lp = LinearLayout.LayoutParams(-2, -2)
        lp.setMargins(dp(12), dp(5), dp(12), dp(5))
        val w = resources.displayMetrics.widthPixels
        when (role) {
            "u" -> {
                tv.background = rounded(red, 20)
                tv.setPadding(dp(14), dp(10), dp(14), dp(10))
                lp.gravity = Gravity.END
                tv.maxWidth = (w * 0.80).toInt()
            }
            "a" -> {
                tv.background = rounded(cardc, 18, borderc, 1)
                tv.setPadding(dp(14), dp(10), dp(14), dp(10))
                lp.gravity = Gravity.START
                tv.maxWidth = (w * 0.90).toInt()
            }
            else -> {
                tv.background = rounded(softRed, 14)
                tv.setPadding(dp(12), dp(6), dp(12), dp(6))
                tv.gravity = Gravity.CENTER
                lp.gravity = Gravity.CENTER_HORIZONTAL
                tv.maxWidth = (w * 0.92).toInt()
            }
        }
        tv.layoutParams = lp
        msgBox.addView(tv)
        if (persist) ChatStore.append(this, role, text, selectable)
        scrollDown()
        return tv
    }

    private fun addConfirmButtons() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(-2, -2)
            lp.setMargins(dp(14), dp(2), dp(14), dp(8))
            layoutParams = lp
        }
        val yesBtn = Button(this).apply {
            text = "Haan, bhejo"
            isAllCaps = false
            setTextColor(white)
            background = rounded(emerald, 14)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener {
                msgBox.removeView(row)
                process(if (effLang() == "hi") "हाँ" else "haan")
            }
        }
        val noBtn = Button(this).apply {
            text = "Nahi, radd"
            isAllCaps = false
            setTextColor(red)
            background = rounded(softRed, 14, red, 1)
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

    private fun log(s: String) { bubble("s", s) }

    private fun save() {
        p.edit()
            .putString("key", key.text.toString().filter { !it.isWhitespace() })
            .putString("msg", msg.text.toString().trim())
            .putBoolean("wake", wk.isChecked)
            .putBoolean("always", alw.isChecked)
            .putBoolean("wifi_only_dl", wifiOnlyCb.isChecked)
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

    private fun applyTts() {
        val t = tts ?: return
        val want = if (lang() == "hi") Locale("hi", "IN") else Locale("en", "IN")
        val r = t.setLanguage(want)
        val missing = r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED
        p.edit().putBoolean("hiMissing", lang() == "hi" && missing).apply()
        if (missing) {
            if (!warned) {
                warned = true
                runOnUiThread { log("\u26A0 Hindi voice nahi mili, abhi Roman mein bolunga. Hindi offline voice ke liye Phone Settings > Text-to-speech > Google engine > Hindi download karo.") }
            }
            if (t.setLanguage(Locale("en", "IN")) < TextToSpeech.LANG_AVAILABLE) t.setLanguage(Locale.US)
        } else {
            val vs = voiceList()
            val saved = p.getString("voice_" + lang(), null)
            val v = vs.firstOrNull { it.name == saved } ?: vs.firstOrNull()
            if (v != null) try { t.voice = v } catch (_: Exception) {}
        }
        t.setSpeechRate(p.getFloat("rate", 1.0f))
        t.setPitch(1.0f)
    }

    private fun sample(): String = when (effLang()) {
        "hi" -> "नमस्ते, मैं सर्वेश V2.9 हूँ। बताइए, क्या करूँ?"
        "en" -> "Hello, I am Sarvesh V2.9. How can I help you?"
        else -> "Namaste, main Sarvesh V2.9 hoon. Bataiye, kya karun?"
    }

    private fun speak(t: String) {
        try { applyTts(); tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "u") }
        catch (_: Exception) { log("\u26A0 Voice output nahi chali") }
    }

    private fun nextVoice() {
        val vs = voiceList()
        if (vs.isEmpty()) { log("\u26A0 Is bhasha ki koi voice nahi mili."); return }
        val cur = p.getString("voice_" + lang(), null)
        val idx = vs.indexOfFirst { it.name == cur }
        val ni = ((if (idx < 0) 0 else idx) + 1) % vs.size
        p.edit().putString("voice_" + lang(), vs[ni].name).apply()
        log("Awaaz ${ni + 1} / ${vs.size}: ${vs[ni].name}")
        speak(sample())
    }

    private fun pickVoice() {
        val vs = voiceList()
        if (vs.isEmpty()) { log("\u26A0 Is bhasha ki koi voice nahi mili."); return }
        val names = vs.mapIndexed { i, v ->
            "${i + 1}. ${v.name}" + (if (v.isNetworkConnectionRequired) " (online)" else " (offline)")
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Awaaz chuno (offline marked)")
            .setItems(names) { _, w ->
                p.edit().putString("voice_" + lang(), vs[w].name).apply()
                log("Awaaz ${w + 1} chuni: ${vs[w].name}")
                speak(sample())
            }.setNegativeButton("Cancel", null).show()
    }

    private fun process(q: String) {
        if (::key.isInitialized) save()
        bubble("u", q, persist = true)
        val lg = effLang()
        // If user replies haan/nahi to pending confirmation (now cleanly via Local.isYes / Local.isNo)
        val pend = Pending.action
        if (pend != null && System.currentTimeMillis() - Pending.at < 90000) {
            if (Local.isNo(q)) {
                Pending.action = null
                val t = if (lg == "hi") "ठीक है, रद्द कर दिया।" else "Theek hai, radd kar diya."
                bubble("a", t, persist = true); speak(t)
                return
            }
            if (Local.isYes(q)) {
                Pending.action = null
                pend.put("confirmed", true)
                val r = Actions.run(this, pend, lg)
                val (say, det) = Actions.sayAndDetail(listOf(r), if (lg == "hi") "ठीक है" else "Ho gaya")
                if (say.isNotBlank()) bubble("a", say, persist = true)
                if (det.isNotBlank()) bubble("a", det, selectable = true, persist = true)
                speak(Brain.spoken(say))
                return
            }
        }

        val th = bubble("a", "Soch raha hoon…")
        Thread {
            val out = try {
                Brain.respond(this, hist, q, lg) { e -> runOnUiThread { log("\u26A0 $e") } }
            } catch (e: Exception) {
                runOnUiThread { log("\u26A0 ${e.message}") }
                JSONObject().put("say", "Kuch gadbad ho gayi.")
            }
            runOnUiThread {
                try {
                    msgBox.removeView(th)
                    val isLocal = out.optBoolean("local")
                    val acts = out.optJSONArray("actions")
                    val results = ArrayList<String>()
                    if (acts != null) for (i in 0 until acts.length()) results.add(Actions.run(this, acts.getJSONObject(i), lg))
                    val okSay = if (lg == "hi") "ठीक है" else "Ho gaya"
                    val (say, det) = Actions.sayAndDetail(results, out.optString("say", okSay), out.optString("detail"))
                    if (say.isNotBlank()) bubble("a", say, persist = true)
                    if (det.isNotBlank()) bubble("a", det, selectable = true, persist = true)
                    if (results.any { it.startsWith("?") }) addConfirmButtons()
                    if (!isLocal || out.optString("source") == "local_llm") {
                        val keep = JSONObject(out.toString()); keep.remove("detail")
                        hist.put(JSONObject().put("role", "user").put("content", q))
                        hist.put(JSONObject().put("role", "assistant").put("content", keep.toString()))
                    }
                    speak(Brain.spoken(say))
                    refreshStatusPill()
                } catch (e: Exception) {
                    log("\u26A0 ${e.message}")
                }
            }
        }.start()
    }

    private fun startVoice() {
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
        } catch (_: Exception) {
            log("\u26A0 Voice input nahi mila. Likhkar bhejo.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE) {
            if (resultCode == RESULT_OK) {
                val t = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                if (!t.isNullOrBlank()) process(t) else log("\u26A0 Kuch suna nahi")
            } else if (resultCode != RESULT_CANCELED) {
                log("\u26A0 Voice cancel ya fail hui (code $resultCode)")
            }
        } else if (requestCode == REQ_IMPORT_GGUF && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            modelBusy = true
            refreshModelPanel()
            log("Importing local GGUF model…")
            Thread {
                val res = ModelDownloadManager.importFromUri(this, uri)
                runOnUiThread {
                    modelBusy = false
                    res.onSuccess { f ->
                        log("\u2705 Model import ho gaya (${ModelDownloadManager.modelSizeLabel(f)}). Ab 'Load Local AI' dabao.")
                    }.onFailure { e ->
                        log("\u26A0 Import fail: ${e.message}")
                    }
                    refreshModelPanel()
                }
            }.start()
        }
    }

    private fun startSvc(action: String) {
        try {
            val i = Intent(this, JarvisService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) {
            log("\u26A0 Service start fail: ${e.message}")
        }
    }

    private fun updateOrbState(s: Int) {
        orb.mode = s
        orbLabel.text = when (s) {
            1 -> "Sun raha hoon…"
            2 -> "Soch raha hoon…"
            3 -> "Bol raha hoon…"
            else -> "Ready"
        }
    }

    private fun openVoice() {
        save()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            log("\u26A0 Mic permission do, phir dobara dabao")
            return
        }
        voiceUp = true
        vo.visibility = View.VISIBLE
        cap.text = "Sarvesh V2.9 • Boliye…"
        updateOrbState(1)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        JarvisService.state = { s -> runOnUiThread { updateOrbState(s) } }
        startSvc("VOICE_ON")
    }

    private fun closeVoice() {
        voiceUp = false
        vo.visibility = View.GONE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        JarvisService.state = null
        startSvc("VOICE_OFF")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (voiceUp) closeVoice()
        else if (settings.visibility == View.VISIBLE) {
            settings.visibility = View.GONE
            msgScroll.visibility = View.VISIBLE
        } else super.onBackPressed()
    }

    private fun clearChat() {
        ChatStore.clear(this)
        while (hist.length() > 0) hist.remove(0)
        msgBox.removeAllViews()
        bubble("a", "Chat saaf ho gayi. Sarvesh V2.9 offline aur ready hai!")
    }

    private fun sectionCard(parent: LinearLayout, title: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(cardc, 18, borderc, 1)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val lp = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        parent.addView(card, lp)
        TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(red)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
            card.addView(this)
        }
        return card
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = bgc
        @Suppress("DEPRECATION")
        window.navigationBarColor = bgc

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgc)
        }

        // Top bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cardc)
            setPadding(dp(16), dp(12), dp(10), dp(10))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply {
            text = "SARVESH"
            textSize = 19f
            setTextColor(red)
            typeface = Typeface.DEFAULT_BOLD
            titleCol.addView(this)
        }
        TextView(this).apply {
            text = "V2.9 • OFFLINE FIRST"
            textSize = 10f
            setTextColor(mutedInk)
            titleCol.addView(this)
        }
        top.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))

        statusPill = TextView(this).apply {
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        top.addView(statusPill)

        val clearBtn = TextView(this).apply {
            text = "\uD83D\uDDD1"
            textSize = 18f
            setPadding(dp(12), dp(4), dp(6), dp(4))
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Chat saaf karein?")
                    .setPositiveButton("Haan") { _, _ -> clearChat() }
                    .setNegativeButton("Nahi", null)
                    .show()
            }
        }
        top.addView(clearBtn)

        val gear = TextView(this).apply {
            text = "\u2699"
            textSize = 23f
            setTextColor(red)
            setPadding(dp(8), dp(2), dp(10), dp(2))
        }
        top.addView(gear)
        root.addView(top, LinearLayout.LayoutParams(-1, -2))

        // Subtle divider
        root.addView(View(this).apply { setBackgroundColor(borderc) }, LinearLayout.LayoutParams(-1, dp(1)))

        // Chat area
        msgBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(14)) }
        msgScroll = ScrollView(this).apply { addView(msgBox) }
        root.addView(msgScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Settings screen
        val sp = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(28)) }
        settings = ScrollView(this).apply { addView(sp); visibility = View.GONE }
        root.addView(settings, LinearLayout.LayoutParams(-1, 0, 1f))

        fun cardLabel(card: LinearLayout, t: String, color: Int = ink, size: Float = 13f) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color); setPadding(0, dp(8), 0, dp(2)); card.addView(this)
        }
        fun cardField(card: LinearLayout, h: String, v: String) = EditText(this).apply {
            hint = h; setText(v); setTextColor(ink); setHintTextColor(mutedInk)
            background = rounded(bgc, 12, borderc, 1); setPadding(dp(12), dp(10), dp(12), dp(10))
            card.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        fun cardBtn(card: LinearLayout, t: String, bg: Int = softRed, tc: Int = ink, f: () -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; setTextColor(tc); background = rounded(bg, 14)
            setOnClickListener { f() }
            val lp = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            card.addView(this, lp)
        }
        fun cardSpinner(card: LinearLayout, items: List<String>, sel: Int, onPick: (Int) -> Unit) = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, items)
                .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(sel.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(a: AdapterView<*>?, v: View?, pos: Int, id: Long) { onPick(pos) }
                override fun onNothingSelected(a: AdapterView<*>?) {}
            }
            card.addView(this)
        }

        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) runOnUiThread { applyTts() }
            else runOnUiThread { log("\u26A0 Voice engine nahi mila, sirf likha jawab aayega") }
        }

        // Card 1: Brain Mode
        val cBrain = sectionCard(sp, "1. Brain Mode (Offline-First)")
        cardLabel(cBrain, "Offline Only mein koi bhi API call nahi hoti (airplane mode ready).", mutedInk, 12f)
        cardSpinner(
            cBrain,
            listOf("Auto (Offline-first + Gemini if key)", "Offline Only (No internet / No key)", "Online Priority (Gemini + Fallback)"),
            modes.indexOf(NetworkUtils.brainMode(this)).coerceAtLeast(0)
        ) { pos ->
            p.edit().putString("brain_mode", modes[pos]).apply()
            refreshStatusPill()
        }
        deviceHealthTv = cardLabel(cBrain, "Checking device RAM & storage…", mutedInk, 12f)

        // Card 2: Offline AI Model (Qwen2.5-1.5B GGUF)
        val cModel = sectionCard(sp, "2. Offline AI Model (Qwen2.5 1.5B Q4_K_M)")
        modelStatusTv = cardLabel(cModel, "Checking model…", ink, 12.5f)
        dlProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            cModel.addView(this, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(6) })
        }
        wifiOnlyCb = CheckBox(this).apply {
            text = "Download sirf Wi-Fi par karein (~1.12 GB)"
            setTextColor(ink)
            isChecked = p.getBoolean("wifi_only_dl", true)
            cModel.addView(this)
        }
        cardLabel(cModel, "Context size (6 GB RAM ke liye 1024 ya 1536 best hai)", mutedInk, 12f)
        cardSpinner(
            cModel,
            listOf("1024 (Low RAM)", "1536 (Balanced)", "2048 (Max)"),
            ctxSizes.indexOf(selectedCtx()).let { if (it < 0) 1 else it }
        ) { pos -> p.edit().putInt("local_ctx", ctxSizes[pos]).apply() }

        cardBtn(cModel, "Download Model (Qwen2.5 1.5B)", red, white) {
            save()
            val res = ModelDownloadManager.startDownload(this, wifiOnlyCb.isChecked)
            res.onSuccess {
                log("Model download shuru ho gayi (~1.12 GB). Progress Settings mein dikhegi.")
                startDownloadPolling()
            }.onFailure { e ->
                log("\u26A0 ${e.message}")
            }
            refreshModelPanel()
        }
        cardBtn(cModel, "Cancel Download") {
            ModelDownloadManager.cancelDownload(this)
            stopDownloadPolling()
            refreshModelPanel()
            log("Download cancel kar di gayi.")
        }
        cardBtn(cModel, "Import Local .gguf File (No internet needed)") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            try { startActivityForResult(intent, REQ_IMPORT_GGUF) }
            catch (_: Exception) { log("\u26A0 File picker nahi khula") }
        }
        cardBtn(cModel, "Load Local AI", emerald, white) {
            val block = ModelDownloadManager.canLoadSafely(this)
            if (block != null) { log("\u26A0 $block"); refreshModelPanel(); return@cardBtn }
            val file = ModelDownloadManager.existingValidModel(this)
            if (file == null) { log("\u26A0 Valid GGUF model nahi mila. Pehle download ya import karo."); return@cardBtn }
            if (LlamaCppEngine.isReady()) { log("Local AI pehle se loaded hai."); return@cardBtn }
            modelBusy = true
            refreshModelPanel()
            val ctx = selectedCtx()
            log("Loading Qwen2.5 model ($ctx ctx)… thoda waqt lag sakta hai.")
            Thread {
                try {
                    val eng = LlamaCppEngine()
                    kotlinx.coroutines.runBlocking { eng.load(file, ctx) }
                    LlamaCppEngine.shared = eng
                    runOnUiThread { log("\u2705 Local AI loaded! Ab airplane mode mein bhi full chat chalegi.") }
                } catch (e: Exception) {
                    runOnUiThread { log("\u26A0 Model load fail: ${e.message}") }
                } finally {
                    runOnUiThread { modelBusy = false; refreshModelPanel() }
                }
            }.start()
        }
        cardBtn(cModel, "Unload Local AI (RAM free karo)") {
            LlamaCppEngine.unloadShared()
            refreshModelPanel()
            log("Local AI unload ho gaya, RAM free hai.")
        }
        cardBtn(cModel, "Delete Model File") {
            AlertDialog.Builder(this)
                .setTitle("GGUF model delete karein?")
                .setMessage("Isse storage khali ho jayegi (~1.12 GB).")
                .setPositiveButton("Delete") { _, _ ->
                    ModelDownloadManager.deleteModel(this)
                    stopDownloadPolling()
                    refreshModelPanel()
                    log("Model file delete ho gayi.")
                }
                .setNegativeButton("Cancel", null).show()
        }

        // Card 3: Optional Gemini API Key
        val cApi = sectionCard(sp, "3. Optional Gemini API Key")
        cardLabel(cApi, "Zaroori nahi hai! Sirf tab bharo jab online Gemini AI use karna ho.", mutedInk, 12f)
        key = cardField(cApi, "AIza... (optional)", p.getString("key", "") ?: "")
        cardBtn(cApi, "Key Check", amber, white) {
            save()
            val k = p.getString("key", "") ?: ""
            settings.visibility = View.GONE; msgScroll.visibility = View.VISIBLE
            log("Key check chal raha hai…")
            Thread { val r = Brain.check(k); runOnUiThread { log(r) } }.start()
        }

        // Card 4: Language & Voice
        val cVoice = sectionCard(sp, "4. Language, Awaaz & Speed")
        cardLabel(cVoice, "Sarvesh kis bhasha mein bole?")
        cardSpinner(cVoice, listOf("हिंदी (देवनागरी)", "Hinglish (Roman)", "English"), langs.indexOf(lang()).coerceAtLeast(0)) { pos ->
            p.edit().putString("lang", langs[pos]).apply(); applyTts()
        }
        cardLabel(cVoice, "Bolne ki speed")
        val curRate = p.getFloat("rate", 1.0f)
        cardSpinner(cVoice, listOf("Bahut dheere", "Dheere", "Normal", "Tez"), rates.indexOfFirst { it == curRate }.let { if (it < 0) 2 else it }) { pos ->
            p.edit().putFloat("rate", rates[pos]).apply(); applyTts()
        }
        cardBtn(cVoice, "Awaaz chuno (offline / online list)") { settings.visibility = View.GONE; msgScroll.visibility = View.VISIBLE; pickVoice() }
        cardBtn(cVoice, "Awaaz badlo (next voice)") { settings.visibility = View.GONE; msgScroll.visibility = View.VISIBLE; nextVoice() }
        cardBtn(cVoice, "Awaaz test") { settings.visibility = View.GONE; msgScroll.visibility = View.VISIBLE; speak(sample()) }

        // Card 5: Offline Memory & Tasks
        val cMem = sectionCard(sp, "5. Notes, Memory & Scheduled Tasks")
        cardBtn(cMem, "Mere Notes dekho") {
            settings.visibility = View.GONE; msgScroll.visibility = View.VISIBLE
            val (s, d) = MemoryStore.formatNotes(this, effLang())
            bubble("a", if (d.isNotBlank()) "$s\n$d" else s, selectable = d.isNotBlank())
        }
        cardBtn(cMem, "Scheduled Tasks dekho") {
            settings.visibility = View.GONE; msgScroll.visibility = View.VISIBLE
            val (s, d) = Tasks.formatList(this, effLang())
            bubble("a", if (d.isNotBlank()) "$s\n$d" else s, selectable = d.isNotBlank())
        }
        cardBtn(cMem, "Saare Notes clear karo") { MemoryStore.clearNotes(this); log("Notes saaf kar diye.") }
        cardBtn(cMem, "Saare Tasks clear karo") { Tasks.clear(this); log("Scheduled tasks saaf kar diye.") }

        // Card 6: Background Service & Permissions
        val cSvc = sectionCard(sp, "6. Hello Sarvesh, Calls & Permissions")
        cardLabel(cSvc, "Missed call par caller ko message (khali = default)", mutedInk, 12f)
        msg = cardField(cSvc, "Auto-reply SMS message", p.getString("msg", "") ?: "")
        wk = CheckBox(this).apply {
            text = "Hamesha sunna: Hello Sarvesh (experimental)"
            setTextColor(ink); isChecked = p.getBoolean("wake", false); cSvc.addView(this)
        }
        alw = CheckBox(this).apply {
            text = "Bina wake word ke bhi hamesha sunna"
            setTextColor(ink); isChecked = p.getBoolean("always", false); cSvc.addView(this)
        }
        cardBtn(cSvc, "1. Permissions do (mic, call, contacts, SMS)") {
            val perms = mutableListOf(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE,
                Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_CONTACTS,
                Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.SEND_SMS
            )
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 1)
        }
        cardBtn(cSvc, "2. Accessibility ON karo (Sarvesh)") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        cardBtn(cSvc, "3. Display over other apps allow karo") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        cardBtn(cSvc, "4. Battery: Unrestricted karo") { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        cardBtn(cSvc, "START Background Service", emerald, white) {
            try {
                save()
                startSvc("START")
                settings.visibility = View.GONE; msgScroll.visibility = View.VISIBLE
                log("\u2705 Sarvesh background mein chalu hai")
            } catch (e: Exception) { log("\u26A0 Service start fail: ${e.message}") }
        }
        cardBtn(cSvc, "STOP Service", red, white) {
            stopService(Intent(this, JarvisService::class.java))
            settings.visibility = View.GONE; msgScroll.visibility = View.VISIBLE
            log("Service band")
        }

        gear.setOnClickListener {
            val show = settings.visibility != View.VISIBLE
            if (show) refreshModelPanel() else save()
            settings.visibility = if (show) View.VISIBLE else View.GONE
            msgScroll.visibility = if (show) View.GONE else View.VISIBLE
        }

        // Quick offline command chips
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setPadding(dp(10), dp(4), dp(10), dp(2)) }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = listOf(
            "Torch ON" to "torch on",
            "Torch OFF" to "torch off",
            "Battery" to "battery",
            "Time" to "time",
            "Tasks" to "mere tasks dikhao",
            "Notes" to "mere notes dikhao",
            "RAM/Storage" to "phone info",
            "Help" to "help",
            "Python" to "python sikhao"
        )
        for ((lbl, cmd) in chips) {
            val bChip = TextView(this).apply {
                text = lbl
                textSize = 12f
                setTextColor(red)
                background = rounded(softRed, 16, borderc, 1)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { process(cmd) }
            }
            chipRow.addView(bChip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        chipScroll.addView(chipRow)
        root.addView(chipScroll, LinearLayout.LayoutParams(-1, -2))

        // Bottom input bar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cardc)
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        input = EditText(this).apply {
            hint = "Sarvesh se kuch bhi kaho (offline ready)…"
            setHintTextColor(mutedInk)
            setTextColor(ink)
            background = rounded(bgc, 24, borderc, 1)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        bar.addView(input, LinearLayout.LayoutParams(0, -2, 1f))

        fun roundBtn(label: String, bg: Int, tc: Int, f: () -> Unit) = Button(this).apply {
            text = label; setTextColor(tc); background = rounded(bg, 22)
            setPadding(0, 0, 0, 0); textSize = 18f
            setOnClickListener { f() }
            bar.addView(this, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(6) })
        }
        fun sendTyped() {
            val q = input.text.toString().trim()
            if (q.isNotEmpty()) { process(q); input.setText("") }
        }
        input.setOnEditorActionListener { _, _, _ -> sendTyped(); true }
        roundBtn("\uD83C\uDFA4", softRed, red) { startVoice() }
        roundBtn("\uD83C\uDFA7", emerald, white) { openVoice() }
        roundBtn("\u2191", red, white) { sendTyped() }
        root.addView(View(this).apply { setBackgroundColor(borderc) }, LinearLayout.LayoutParams(-1, dp(1)))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        // Voice Mode Overlay — Red & Light gradient (NO black UI!)
        vo = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFFFFF5F6.toInt(), 0xFFFFE1E7.toInt())
            )
            visibility = View.GONE
            isClickable = true
        }
        orb = OrbView(this)
        vo.addView(orb, FrameLayout.LayoutParams(-1, -1))
        orbLabel = TextView(this).apply {
            text = "Sun raha hoon…"
            setTextColor(red)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        vo.addView(orbLabel, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(84) })
        cap = TextView(this).apply {
            setTextColor(ink)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(24), 0, dp(24), 0)
        }
        vo.addView(cap, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(136) })
        val closeBtn = Button(this).apply {
            text = "\u2715  Band karo"
            isAllCaps = false
            setTextColor(white)
            background = rounded(red, 26)
            setPadding(dp(22), 0, dp(22), 0)
            setOnClickListener { closeVoice() }
        }
        vo.addView(closeBtn, FrameLayout.LayoutParams(-2, dp(50), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(54) })

        val frame = FrameLayout(this)
        frame.addView(root, FrameLayout.LayoutParams(-1, -1))
        frame.addView(vo, FrameLayout.LayoutParams(-1, -1))

        // Handle Android 15 edge-to-edge system bars & keyboard cleanly
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        JarvisService.log = { s -> runOnUiThread { log(s); if (voiceUp) cap.text = s.take(160) } }
        setContentView(frame)

        // Restore saved offline chat history
        val saved = ChatStore.load(this)
        if (saved.isNotEmpty()) {
            for (e in saved) bubble(e.role, e.text, e.selectable, persist = false)
        } else {
            bubble("a", "नमस्ते! मैं सर्वेश V2.9 हूँ। अब बिना API की के भी ऑफलाइन मोड में तैयार हूँ — लिखिए, नीचे quick chip दबाइए, या माइक से बोलिए।")
            log("Offline ready: call, torch, alarm, repeating tasks, notes, math, unit converter, coding/hacking guides + optional Qwen2.5 1.5B local AI.")
        }

        refreshStatusPill()
        if (ModelDownloadManager.savedDownloadId(this) >= 0L && ModelDownloadManager.existingValidModel(this) == null) {
            startDownloadPolling()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            LlamaCppEngine.unloadShared()
            refreshModelPanel()
        }
    }

    override fun onDestroy() {
        stopDownloadPolling()
        JarvisService.log = null
        JarvisService.state = null
        tts?.shutdown()
        super.onDestroy()
    }
}
