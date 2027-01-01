package com.nitin.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Locale

// Luxury Voice, Tone & Bluetooth Mic Workstation (Sarvesh v2.9.8).
class VoiceStudioActivity : Activity() {
    private var tts: TextToSpeech? = null
    private lateinit var routeBadgeTv: TextView
    private lateinit var pitchValTv: TextView
    private lateinit var rateValTv: TextView
    private lateinit var pitchBar: SeekBar
    private lateinit var rateBar: SeekBar
    private lateinit var voiceListBox: LinearLayout
    private lateinit var presetGrid: LinearLayout
    private val p by lazy { getSharedPreferences("j", MODE_PRIVATE) }

    private fun dp(v: Int) = UiTheme.dp(this, v)
    private fun lang(): String = p.getString("lang", "hi") ?: "hi"

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = 0xFF14080C.toInt()
        @Suppress("DEPRECATION")
        window.navigationBarColor = 0xFF14080C.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF14080C.toInt())
        }

        // Top Bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(14), dp(10))
            setBackgroundColor(0xFF1D0C12.toInt())
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@VoiceStudioActivity, 0xFF33141E.toInt(), 18)
            addView(UiTheme.iconView(this@VoiceStudioActivity, R.drawable.ic_back, 0xFFFF8FA3.toInt(), 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply {
            text = "Voice & Mic Studio"
            textSize = 17f; setTextColor(UiTheme.WHITE); typeface = Typeface.DEFAULT_BOLD
            tc.addView(this)
        }
        TextView(this).apply {
            text = "Tone Presets • Pitch/Speed • Bluetooth Auto-Fallback"
            textSize = 10f; setTextColor(0xFFFFB4C2.toInt())
            tc.addView(this)
        }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        routeBadgeTv = TextView(this).apply {
            text = BluetoothMicRouter.currentRouteLabel
            textSize = 10f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF6EE7B7.toInt())
            background = UiTheme.round(this@VoiceStudioActivity, 0xFF0E2A22.toInt(), 12, 0xFF10B981.toInt(), 1)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            top.addView(this)
        }
        root.addView(top)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(28))
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Animated Hero Orb Card
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiTheme.gradientRound(this@VoiceStudioActivity, 0xFF4C0D20.toInt(), 0xFF1F0911.toInt(), 24)
            setPadding(dp(16), dp(18), dp(16), dp(18))
        }
        val orb = OrbView(this).apply { mode = 3 }
        hero.addView(orb, LinearLayout.LayoutParams(dp(96), dp(96)))
        val wave = WaveformView(this).apply { setRms(0.55f) }
        hero.addView(wave, LinearLayout.LayoutParams(dp(180), dp(28)).apply { topMargin = dp(6) })
        val testRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun glassBtn(lbl: String, accent: Int, fg: Int, onClick: () -> Unit): Button = Button(this).apply {
            text = lbl; isAllCaps = false; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg)
            background = UiTheme.round(this@VoiceStudioActivity, accent, 14)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { onClick() }
        }
        testRow.addView(glassBtn("Test Awaaz", UiTheme.RED, UiTheme.WHITE) { previewVoice() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(5) })
        testRow.addView(glassBtn("Voice → WAV", 0xFF12805C.toInt(), UiTheme.WHITE) {
            startActivity(Intent(this, CreatorStudioActivity::class.java).putExtra("tab", 0))
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(5) })
        hero.addView(testRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        body.addView(hero)

        fun darkCard(title: String, sub: String): LinearLayout {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiTheme.round(this@VoiceStudioActivity, 0xFF211016.toInt(), 20, 0xFF3E1C27.toInt(), 1)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            TextView(this).apply { text = title; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); c.addView(this) }
            TextView(this).apply { text = sub; textSize = 10.5f; setTextColor(0xFFD1A4B0.toInt()); c.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }) }
            body.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            return c
        }

        // 1. Language
        val cLang = darkCard("Voice Language", "Hindi / Hinglish / English offline pack")
        val langs = listOf("hi", "hinglish", "en")
        cLang.addView(UiTheme.segmentedPills(this, listOf("हिंदी", "Hinglish", "English"), langs.indexOf(lang()).coerceAtLeast(0)) { pos ->
            p.edit().putString("lang", langs[pos]).apply()
            refreshVoices()
            previewVoice()
        })

        // 2. Tone Presets (2-column sleek cards)
        val cPre = darkCard("Voice Personality Presets", "Bol kar bhi badal sakte ho: 'deep male voice'")
        presetGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cPre.addView(presetGrid)

        // 3. Pitch & Speed Studio Sliders
        val cTune = darkCard("Pitch & Speed Tuning", "Real-time acoustic shaping")
        val pHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        TextView(this).apply { text = "Voice Pitch (Depth)"; textSize = 12f; setTextColor(0xFFFCE7EC.toInt()); pHead.addView(this, LinearLayout.LayoutParams(0, -2, 1f)) }
        pitchValTv = TextView(this).apply { textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFFFF8FA3.toInt()); pHead.addView(this) }
        cTune.addView(pHead)
        pitchBar = SeekBar(this).apply {
            max = 65 // 0.70 .. 1.35
            progress = ((VoicePresets.savedPitch(this@VoiceStudioActivity) - 0.70f) * 100f).toInt().coerceIn(0, 65)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    val v = VoicePresets.clampPitch(0.70f + prog / 100f)
                    pitchValTv.text = String.format(Locale.US, "%.2f", v)
                    if (fromUser) p.edit().putFloat("pitch", v).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { previewVoice() }
            })
        }
        pitchValTv.text = String.format(Locale.US, "%.2f", VoicePresets.savedPitch(this))
        cTune.addView(pitchBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val rHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        TextView(this).apply { text = "Speaking Speed"; textSize = 12f; setTextColor(0xFFFCE7EC.toInt()); rHead.addView(this, LinearLayout.LayoutParams(0, -2, 1f)) }
        rateValTv = TextView(this).apply { textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF6EE7B7.toInt()); rHead.addView(this) }
        cTune.addView(rHead)
        rateBar = SeekBar(this).apply {
            max = 80 // 0.60 .. 1.40
            progress = ((VoicePresets.savedRate(this@VoiceStudioActivity) - 0.60f) * 100f).toInt().coerceIn(0, 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    val v = VoicePresets.clampRate(0.60f + prog / 100f)
                    rateValTv.text = String.format(Locale.US, "%.2fx", v)
                    if (fromUser) p.edit().putFloat("rate", v).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { previewVoice() }
            })
        }
        rateValTv.text = String.format(Locale.US, "%.2fx", VoicePresets.savedRate(this))
        cTune.addView(rateBar)

        // 4. Bluetooth Headset & Seamless Phone Mic Fallback
        val cBt = darkCard("Bluetooth Mic & Auto-Fallback", "Earphone band hone par bhi phone mic se sunega!")
        val btSwRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val btTxt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Bluetooth Headset Auto-Route"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); btTxt.addView(this) }
        TextView(this).apply { text = "Connected ho to BT se sune, disconnect par turant phone mic par switch!"; textSize = 10.5f; setTextColor(0xFFD1A4B0.toInt()); btTxt.addView(this) }
        val btSw = Switch(this).apply {
            isChecked = p.getBoolean("bt_mic_enabled", true)
            setOnCheckedChangeListener { _, on ->
                p.edit().putBoolean("bt_mic_enabled", on).apply()
                startService(Intent(this@VoiceStudioActivity, JarvisService::class.java).setAction("REFRESH_AUDIO"))
                refreshRouteBadge()
            }
        }
        btSwRow.addView(btTxt, LinearLayout.LayoutParams(0, -2, 1f))
        btSwRow.addView(btSw)
        cBt.addView(btSwRow)
        val btBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btBtns.addView(glassBtn("Re-Sync BT Audio", 0xFF3A1A26.toInt(), UiTheme.WHITE) {
            startService(Intent(this, JarvisService::class.java).setAction("REFRESH_AUDIO"))
            refreshRouteBadge()
            Toast.makeText(this, "Route: ${BluetoothMicRouter.currentRouteLabel}", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(4) })
        if (Build.VERSION.SDK_INT >= 31) {
            btBtns.addView(glassBtn("Allow BT Perm", UiTheme.RED, UiTheme.WHITE) {
                if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 51)
                } else {
                    Toast.makeText(this, "Bluetooth permission already granted!", Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(4) })
        }
        cBt.addView(btBtns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // 5. Installed Voices Browser
        val cList = darkCard("Installed System Voices", "Offline voice pack sabse upar rakhe gaye hain")
        voiceListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cList.addView(voiceListBox)

        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) runOnUiThread {
                refreshPresets()
                refreshVoices()
            }
        }
        refreshPresets()
        refreshRouteBadge()

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)
    }

    private fun refreshRouteBadge() {
        val btName = BluetoothMicRouter.detectAvailableBtName(this)
        val label = when {
            !p.getBoolean("bt_mic_enabled", true) -> "Phone Mic"
            BluetoothMicRouter.isBluetoothActive -> BluetoothMicRouter.currentRouteLabel
            btName != null -> "BT Ready: $btName"
            else -> "Phone Mic"
        }
        routeBadgeTv.text = label
    }

    private fun refreshPresets() {
        presetGrid.removeAllViews()
        val activeId = VoicePresets.savedPresetId(this)
        val pairs = VoicePresets.ALL.chunked(2)
        for (pair in pairs) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { idx, preset ->
                val sel = preset.id == activeId
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiTheme.round(
                        this@VoiceStudioActivity,
                        if (sel) 0xFF5A1228.toInt() else 0xFF2D161E.toInt(),
                        14,
                        if (sel) UiTheme.RED_LIGHT else 0xFF47212E.toInt(),
                        if (sel) 2 else 1
                    )
                    setPadding(dp(11), dp(10), dp(11), dp(10))
                    setOnClickListener {
                        VoicePresets.savePreset(this@VoiceStudioActivity, preset)
                        pitchBar.progress = ((preset.pitch - 0.70f) * 100f).toInt().coerceIn(0, 65)
                        rateBar.progress = ((preset.rate - 0.60f) * 100f).toInt().coerceIn(0, 80)
                        refreshPresets()
                        refreshVoices()
                        previewVoice()
                    }
                }
                TextView(this).apply { text = preset.title; textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); card.addView(this) }
                TextView(this).apply { text = preset.subtitle; textSize = 10f; setTextColor(0xFFE0B8C3.toInt()); card.addView(this) }
                TextView(this).apply {
                    text = String.format(Locale.US, "Pitch %.2f • %.2fx", preset.pitch, preset.rate)
                    textSize = 9.5f; setTextColor(if (sel) 0xFF6EE7B7.toInt() else 0xFFFF9DB2.toInt())
                    card.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                }
                row.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (idx == 0) rightMargin = dp(4) else leftMargin = dp(4)
                })
            }
            presetGrid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
    }

    private fun refreshVoices() {
        voiceListBox.removeAllViews()
        val t = tts ?: return
        val lg = lang()
        val preset = VoicePresets.byId(VoicePresets.savedPresetId(this))
        val voices = try { VoicePresets.rankVoices(t.voices ?: emptySet(), lg, preset?.preferMale == true) } catch (_: Exception) { emptyList() }
        val saved = p.getString("voice_$lg", "") ?: ""
        if (voices.isEmpty()) {
            TextView(this).apply {
                text = "Is language ka offline voice pack Phone Settings > Text-to-Speech mein download karein."
                textSize = 11.5f; setTextColor(0xFFD1A4B0.toInt())
                voiceListBox.addView(this)
            }
            return
        }
        for (v in voices.take(10)) {
            val sel = v.name == saved
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = UiTheme.round(this@VoiceStudioActivity, if (sel) 0xFF471526.toInt() else 0xFF2B141C.toInt(), 12, if (sel) UiTheme.RED_LIGHT else 0xFF3E1C27.toInt(), 1)
                setPadding(dp(10), dp(9), dp(10), dp(9))
                setOnClickListener {
                    p.edit().putString("voice_$lg", v.name).apply()
                    refreshVoices()
                    previewVoice()
                }
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val maleTag = if (VoicePresets.isLikelyMaleVoiceName(v.name)) " • Male" else ""
            TextView(this).apply {
                text = v.name.take(30) + maleTag
                textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE)
                col.addView(this)
            }
            TextView(this).apply {
                text = (if (v.isNetworkConnectionRequired) "Online voice" else "Offline pack") + " • Quality ${v.quality}"
                textSize = 10f; setTextColor(if (v.isNetworkConnectionRequired) 0xFFFCD34D.toInt() else 0xFF6EE7B7.toInt())
                col.addView(this)
            }
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            if (sel) {
                TextView(this).apply {
                    text = "ACTIVE"; textSize = 9.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF6EE7B7.toInt())
                    row.addView(this)
                }
            }
            voiceListBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }
    }

    private fun previewVoice() {
        val t = tts ?: return
        VoicePresets.applyTts(this, t)
        val sample = when (lang()) {
            "hi" -> "नमस्ते सर, मैं सर्वेश हूँ। आपकी चुनी हुई आवाज़ तैयार है!"
            "en" -> "Hello sir, I am Sarvesh. Your custom voice profile is active!"
            else -> "Namaste sir, main Sarvesh hoon. Bluetooth ya phone mic, har jagah sunne ke liye ready!"
        }
        try { t.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "preview") } catch (_: Exception) {}
        startService(Intent(this, JarvisService::class.java).setAction("REFRESH_VOICE"))
    }

    override fun onDestroy() {
        try { tts?.shutdown() } catch (_: Exception) {}
        super.onDestroy()
    }
}
