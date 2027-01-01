package com.nitin.jarvis

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.util.Locale

// Unified Creator Studio: Prompt -> Voice (.wav), Video (.mp4 H.264 Motion), and Image (HD / Nano Banana 2)!
class CreatorStudioActivity : Activity() {
    private var tabIdx = 0 // 0 = Voice WAV, 1 = Video MP4, 2 = Image
    private var styleIdx = 0
    private var ratioIdx = 1 // 9:16 default for Reels/Shorts
    private var durationIdx = 1 // 10s
    private var presetIdx = 0
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var player: MediaPlayer? = null
    private var lastAudioFile: File? = null
    private var lastVideoFile: File? = null
    private var busy = false

    private lateinit var voiceSection: LinearLayout
    private lateinit var videoSection: LinearLayout
    private lateinit var imageSection: LinearLayout
    private lateinit var promptEt: EditText
    private lateinit var subEt: EditText
    private lateinit var statusTv: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var audioBtnsRow: LinearLayout
    private lateinit var videoBtnsRow: LinearLayout

    private val durations = listOf(5, 10, 15)
    private fun dp(v: Int) = UiTheme.dp(this, v)
    private fun lang(): String = getSharedPreferences("j", MODE_PRIVATE).getString("lang", "hi") ?: "hi"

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

        tabIdx = intent.getIntExtra("tab", 0).coerceIn(0, 2)
        val initPrompt = intent.getStringExtra("prompt").orEmpty()
        val autoRun = intent.getBooleanExtra("autoRun", false)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF14080C.toInt()) }

        // Top Bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF1D0C12.toInt()); setPadding(dp(12), dp(12), dp(14), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@CreatorStudioActivity, 0xFF33141E.toInt(), 18)
            addView(UiTheme.iconView(this@CreatorStudioActivity, R.drawable.ic_back, 0xFFFF8FA3.toInt(), 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Creator Studio (Offline + AI)"; textSize = 16.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); tc.addView(this) }
        TextView(this).apply { text = "Prompt → Voice (.wav) • Video (.mp4) • Image (.png)"; textSize = 10f; setTextColor(0xFFFFB4C2.toInt()); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(top)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(28)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun darkCard(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.round(this@CreatorStudioActivity, 0xFF211016.toInt(), 20, 0xFF3E1C27.toInt(), 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        fun btn(lbl: String, bg: Int, fg: Int, onClick: () -> Unit) = Button(this).apply {
            text = lbl; isAllCaps = false; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg)
            background = if (bg == UiTheme.RED) UiTheme.gradientRound(this@CreatorStudioActivity, UiTheme.RED_LIGHT, UiTheme.RED, 14)
            else UiTheme.round(this@CreatorStudioActivity, bg, 14)
            setOnClickListener { onClick() }
        }

        // Tabs
        body.addView(UiTheme.segmentedPills(this, listOf("Voice (WAV)", "Video (MP4)", "Image (HD/AI)"), tabIdx) { pos ->
            tabIdx = pos
            updateTabs()
        })

        // Shared Prompt Card
        val pCard = darkCard()
        promptEt = EditText(this).apply {
            hint = "Apna prompt ya script likho (e.g. Namaste doston, aaj hum AI seekhenge!)"
            setText(initPrompt)
            minLines = 3
            setTextColor(UiTheme.WHITE); setHintTextColor(0xFFB58996.toInt()); textSize = 13.5f
            background = UiTheme.round(this@CreatorStudioActivity, 0xFF2D161E.toInt(), 12, 0xFF47212E.toInt(), 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            pCard.addView(this)
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
            pCard.addView(this, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(8) })
        }
        statusTv = TextView(this).apply {
            text = "Ready — bina internet aur API key ke Voice & Motion Video bana sakte ho!"
            textSize = 11f; setTextColor(0xFF6EE7B7.toInt())
            pCard.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        body.addView(pCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // === VOICE TAB ===
        voiceSection = darkCard()
        TextView(this).apply { text = "Voice Tone Preset"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); voiceSection.addView(this) }
        val pLabels = VoicePresets.ALL.take(3).map { it.title }
        voiceSection.addView(UiTheme.segmentedPills(this, pLabels, presetIdx) { presetIdx = it }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        voiceSection.addView(btn("Generate Real Voice (.wav)", UiTheme.RED, UiTheme.WHITE) {
            generateVoice()
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(12) })
        audioBtnsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        audioBtnsRow.addView(btn("Play", 0xFF12805C.toInt(), UiTheme.WHITE) {
            val f = lastAudioFile ?: return@btn
            playAudio(f)
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        audioBtnsRow.addView(btn("Save Music", 0xFF3A1A26.toInt(), UiTheme.WHITE) {
            val f = lastAudioFile ?: return@btn
            val uri = VoiceVideoStudio.saveAudioToGallery(this, f, promptEt.text.toString())
            Toast.makeText(this, if (uri != null) "Saved to Music/Sarvesh!" else "Save failed", Toast.LENGTH_LONG).show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        audioBtnsRow.addView(btn("Share", 0xFF3A1A26.toInt(), UiTheme.WHITE) {
            val f = lastAudioFile ?: return@btn
            val uri = VoiceVideoStudio.saveAudioToGallery(this, f, promptEt.text.toString()) ?: return@btn
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "audio/wav"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Share Voice"))
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
        voiceSection.addView(audioBtnsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        body.addView(voiceSection, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // === VIDEO TAB ===
        videoSection = darkCard()
        subEt = EditText(this).apply {
            hint = "Footer / Channel tag (optional)"
            setTextColor(UiTheme.WHITE); setHintTextColor(0xFFB58996.toInt()); textSize = 12.5f
            background = UiTheme.round(this@CreatorStudioActivity, 0xFF2D161E.toInt(), 10, 0xFF47212E.toInt(), 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            videoSection.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        TextView(this).apply { text = "Visual Theme"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); videoSection.addView(this) }
        videoSection.addView(UiTheme.segmentedPills(this, MediaStudio.styleNames.take(4), styleIdx) { styleIdx = it }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
        TextView(this).apply { text = "Aspect Ratio & Duration"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); videoSection.addView(this) }
        videoSection.addView(UiTheme.segmentedPills(this, listOf("1:1 Sq", "9:16 Reel", "16:9 YT"), ratioIdx) { ratioIdx = it }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(6) })
        videoSection.addView(UiTheme.segmentedPills(this, durations.map { "${it}s" }, durationIdx) { durationIdx = it }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        videoSection.addView(btn("Render Real Motion Video (.mp4)", UiTheme.RED, UiTheme.WHITE) {
            generateVideo()
        }, LinearLayout.LayoutParams(-1, dp(46)))
        videoBtnsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        videoBtnsRow.addView(btn("Save Gallery", 0xFF12805C.toInt(), UiTheme.WHITE) {
            val f = lastVideoFile ?: return@btn
            val uri = VoiceVideoStudio.saveVideoToGallery(this, f, promptEt.text.toString())
            Toast.makeText(this, if (uri != null) "Saved to Movies/Sarvesh!" else "Save failed", Toast.LENGTH_LONG).show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        videoBtnsRow.addView(btn("Play / Share MP4", 0xFF3A1A26.toInt(), UiTheme.WHITE) {
            val f = lastVideoFile ?: return@btn
            val uri = VoiceVideoStudio.saveVideoToGallery(this, f, promptEt.text.toString()) ?: return@btn
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Share Video"))
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
        videoSection.addView(videoBtnsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        TextView(this).apply {
            text = "Honest note: Offline engine kinetic animated caption MP4 (H.264) banata hai. Photorealistic AI cinema videos (Veo/Sora) 6 GB phone par locally nahi chal sakte."
            textSize = 10f; setTextColor(0xFFD1A4B0.toInt())
            videoSection.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        body.addView(videoSection, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // === IMAGE TAB ===
        imageSection = darkCard()
        TextView(this).apply {
            text = "Image Studio (Offline HD Posters + Nano Banana 2 AI)"
            textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE)
            imageSection.addView(this)
        }
        imageSection.addView(btn("Open Offline HD Poster / Logo Studio", UiTheme.RED, UiTheme.WHITE) {
            startActivity(Intent(this, ImageStudioActivity::class.java)
                .putExtra("prompt", promptEt.text.toString()).putExtra("engine", "offline"))
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
        imageSection.addView(btn("Open Nano Banana 2 (Cloud AI)", 0xFF12805C.toInt(), UiTheme.WHITE) {
            startActivity(Intent(this, ImageStudioActivity::class.java)
                .putExtra("prompt", promptEt.text.toString()).putExtra("engine", "nano_banana"))
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        body.addView(imageSection, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        tts = TextToSpeech(this) { st ->
            ttsReady = (st == TextToSpeech.SUCCESS)
            if (ttsReady && autoRun && tabIdx == 0 && initPrompt.isNotBlank()) {
                runOnUiThread { generateVoice() }
            }
        }
        updateTabs()
        if (autoRun && tabIdx == 1 && initPrompt.isNotBlank()) {
            videoSection.postDelayed({ generateVideo() }, 300L)
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)
    }

    private fun updateTabs() {
        voiceSection.visibility = if (tabIdx == 0) View.VISIBLE else View.GONE
        videoSection.visibility = if (tabIdx == 1) View.VISIBLE else View.GONE
        imageSection.visibility = if (tabIdx == 2) View.VISIBLE else View.GONE
    }

    private fun generateVoice() {
        val t = tts
        if (!ttsReady || t == null) { statusTv.text = "Voice engine initialize ho raha hai…"; return }
        val script = promptEt.text.toString().trim()
        if (script.isBlank()) { statusTv.text = "Pehle voice script/prompt likho!"; return }
        val preset = VoicePresets.ALL.getOrNull(presetIdx) ?: VoicePresets.ALL[0]
        statusTv.text = "Generating .wav with '${preset.title}'…"
        VoiceVideoStudio.synthesizeVoiceWav(this, t, script, lang(), preset.pitch, preset.rate) { res ->
            runOnUiThread {
                res.onSuccess { file ->
                    lastAudioFile = file
                    audioBtnsRow.visibility = View.VISIBLE
                    statusTv.text = String.format(Locale.US, "Voice ready! (%.1f KB) — Play / Save / Share dabao.", file.length() / 1024f)
                    playAudio(file)
                }.onFailure { e ->
                    statusTv.text = e.message ?: "Voice generation fail"
                }
            }
        }
    }

    private fun playAudio(file: File) {
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                start()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Play error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun generateVideo() {
        if (busy) return
        val prompt = promptEt.text.toString().trim()
        if (prompt.isBlank()) { statusTv.text = "Pehle video prompt likho!"; return }
        busy = true
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 2
        val dur = durations[durationIdx]
        val sub = subEt.text.toString()
        val st = styleIdx
        val rt = ratioIdx
        statusTv.text = "Rendering ${dur}s H.264 MP4 on-device…"

        Thread {
            val res = VoiceVideoStudio.generateMotionVideoMp4(this, prompt, sub, st, rt, dur) { pct ->
                runOnUiThread { progressBar.progress = pct }
            }
            runOnUiThread {
                busy = false
                progressBar.visibility = View.GONE
                res.onSuccess { file ->
                    lastVideoFile = file
                    videoBtnsRow.visibility = View.VISIBLE
                    val saved = VoiceVideoStudio.saveVideoToGallery(this, file, prompt)
                    val note = if (saved != null) " (Gallery > Movies/Sarvesh saved!)" else ""
                    statusTv.text = String.format(Locale.US, "Video ready! %.2f MB MP4$note", file.length() / (1024f * 1024f))
                    if (saved != null) {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(saved.toString()), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        } catch (_: Exception) {}
                    }
                }.onFailure { e ->
                    statusTv.text = e.message ?: "Video render fail"
                }
            }
        }.start()
    }

    override fun onDestroy() {
        try { player?.release() } catch (_: Exception) {}
        try { tts?.shutdown() } catch (_: Exception) {}
        super.onDestroy()
    }
}
