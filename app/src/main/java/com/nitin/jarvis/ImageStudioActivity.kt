package com.nitin.jarvis

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

// Dual-mode Image Studio:
// 1) Offline HD Studio (instant posters, logos, wallpapers, cards — zero API key, zero internet)
// 2) Nano Banana 2 (Google Gemini native AI image generation & editing — requires internet + Gemini API key with billing)
class ImageStudioActivity : Activity() {
    companion object {
        private const val REQ_REF_IMG = 91
    }

    private var modeIdx = 0 // 0 = Offline HD, 1 = Nano Banana 2 (AI)
    private var styleIdx = 0
    private var ratioIdx = 0
    private var currentBmp: Bitmap? = null
    private var refImageB64 = ""
    private var refImageName = ""
    private var busy = false

    private lateinit var previewImg: ImageView
    private lateinit var titleEt: EditText
    private lateinit var subEt: EditText
    private lateinit var styleSection: LinearLayout
    private lateinit var refBtn: Button
    private lateinit var statusTv: TextView
    private lateinit var genBtn: Button
    private lateinit var progressBar: ProgressBar

    private fun dp(v: Int) = UiTheme.dp(this, v)

    private fun renderOffline() {
        val next = MediaStudio.generateGraphic(
            titleEt.text.toString(),
            subEt.text.toString(),
            styleIdx,
            ratioIdx
        )
        previewImg.setImageBitmap(next)
        currentBmp?.recycle()
        currentBmp = next
        statusTv.text = "Offline HD ready (${MediaStudio.styleNames[styleIdx]} • ${MediaStudio.aspectRatioString(ratioIdx)})"
    }

    private fun generateCurrent() {
        if (busy) return
        if (modeIdx == 0) {
            renderOffline()
            return
        }
        val prompt = titleEt.text.toString().trim()
        if (prompt.isBlank()) {
            statusTv.text = "Nano Banana 2 prompt likho!"
            return
        }
        busy = true
        progressBar.visibility = View.VISIBLE
        genBtn.text = "Generating with Nano Banana 2…"
        statusTv.text = "Google Gemini Nano Banana 2 API se photorealistic image ban rahi hai…"
        val snapRatio = ratioIdx
        val snapRef = refImageB64

        Thread {
            val res = MediaStudio.generateNanoBanana(this, prompt, snapRatio, snapRef)
            runOnUiThread {
                busy = false
                progressBar.visibility = View.GONE
                genBtn.text = "Generate with Nano Banana 2"
                res.onSuccess { (bmp, modelUsed) ->
                    previewImg.setImageBitmap(bmp)
                    currentBmp?.recycle()
                    currentBmp = bmp
                    statusTv.text = "Done via $modelUsed (${MediaStudio.aspectRatioString(snapRatio)})! Gallery mein save karo."
                }.onFailure { e ->
                    statusTv.text = e.message ?: "Nano Banana 2 fail — Offline HD Studio try karein."
                    Toast.makeText(this, statusTv.text, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_REF_IMG && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Thread {
                val item = MediaStudio.inspectUri(this, uri)
                runOnUiThread {
                    if (item.isImage && item.imageB64.isNotBlank()) {
                        refImageB64 = item.imageB64
                        refImageName = item.name
                        refBtn.text = "Ref: ${item.name.take(20)} (tap to change)"
                        statusTv.text = "Reference photo ready! Ab edit prompt likho."
                    }
                }
            }.start()
        }
    }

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

        val initTitle = intent.getStringExtra("prompt").orEmpty().ifBlank { "Sarvesh V2.9.4" }
        val initMode = if (intent.getStringExtra("engine") == "nano_banana") 1 else 0
        modeIdx = initMode

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.BG) }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.CARD); setPadding(dp(12), dp(10), dp(14), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@ImageStudioActivity, UiTheme.SOFT_RED, 18)
            addView(UiTheme.iconView(this@ImageStudioActivity, R.drawable.ic_back, UiTheme.RED, 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Image Studio & Nano Banana 2"; textSize = 16f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD; tc.addView(this) }
        TextView(this).apply { text = "Offline HD Posters/Logos • Cloud Nano Banana 2 AI"; textSize = 10f; setTextColor(UiTheme.MUTED); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        root.addView(View(this).apply { setBackgroundColor(UiTheme.BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(24)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Preview frame
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = UiTheme.round(this@ImageStudioActivity, UiTheme.CARD, 20, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        previewImg = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        card.addView(previewImg, LinearLayout.LayoutParams(-1, dp(270)))
        progressBar = ProgressBar(this).apply { visibility = View.GONE }
        card.addView(progressBar, LinearLayout.LayoutParams(dp(32), dp(32)).apply { topMargin = dp(6) })
        statusTv = TextView(this).apply {
            textSize = 11f; setTextColor(UiTheme.MUTED); gravity = Gravity.CENTER
            card.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        body.addView(card)

        // Engine switcher
        TextView(this).apply {
            text = "Generator Mode"; textSize = 12f; setTextColor(UiTheme.MUTED); typeface = Typeface.DEFAULT_BOLD
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(4) })
        }
        body.addView(UiTheme.segmentedPills(this, listOf("Offline HD Studio", "Nano Banana 2 (AI)"), modeIdx) { pos ->
            modeIdx = pos
            val isAi = pos == 1
            styleSection.visibility = if (isAi) View.GONE else View.VISIBLE
            subEt.visibility = if (isAi) View.GONE else View.VISIBLE
            refBtn.visibility = if (isAi) View.VISIBLE else View.GONE
            titleEt.hint = if (isAi) "Detailed AI prompt (e.g. futuristic red sports car in Jaipur sunset, 4K)" else "Main Title / Logo Text"
            genBtn.text = if (isAi) "Generate with Nano Banana 2" else "Generate / Update Preview"
            statusTv.text = if (isAi) "Cloud mode: Gemini API key (paid image billing) + internet chahiye." else "Offline mode ready!"
        })

        fun field(hint: String, valTxt: String) = EditText(this).apply {
            this.hint = hint; setText(valTxt); setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED)
            background = UiTheme.round(this@ImageStudioActivity, UiTheme.CARD, 14, UiTheme.BORDER, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        titleEt = field("Main Title / Logo Text", initTitle)
        subEt = field("Subtitle (optional)", "Made offline with Sarvesh")

        fun btn(label: String, bg: Int, tc: Int, onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; textSize = 12.5f; setTextColor(tc)
            background = if (bg == UiTheme.RED) UiTheme.gradientRound(this@ImageStudioActivity, UiTheme.RED_LIGHT, UiTheme.RED, 14)
            else UiTheme.round(this@ImageStudioActivity, bg, 14)
            setOnClickListener { onClick() }
        }

        refBtn = btn("Attach Reference Photo (Optional Edit)", UiTheme.SOFT_RED, UiTheme.RED) {
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                }, REQ_REF_IMG)
            } catch (_: Exception) { Toast.makeText(this, "Picker nahi khula", Toast.LENGTH_SHORT).show() }
        }
        refBtn.visibility = if (modeIdx == 1) View.VISIBLE else View.GONE
        body.addView(refBtn, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })

        styleSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply {
            text = "Offline Style"; textSize = 12f; setTextColor(UiTheme.MUTED); typeface = Typeface.DEFAULT_BOLD
            styleSection.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(4) })
        }
        styleSection.addView(UiTheme.segmentedPills(this, MediaStudio.styleNames, styleIdx) { pos ->
            styleIdx = pos; renderOffline()
        })
        styleSection.visibility = if (modeIdx == 1) View.GONE else View.VISIBLE
        body.addView(styleSection)

        TextView(this).apply {
            text = "Size / Aspect"; textSize = 12f; setTextColor(UiTheme.MUTED); typeface = Typeface.DEFAULT_BOLD
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(4) })
        }
        body.addView(UiTheme.segmentedPills(this, MediaStudio.ratioNames, ratioIdx) { pos ->
            ratioIdx = pos; if (modeIdx == 0) renderOffline()
        })

        genBtn = btn(if (modeIdx == 1) "Generate with Nano Banana 2" else "Generate / Update Preview", UiTheme.RED, UiTheme.WHITE) {
            generateCurrent()
        }
        body.addView(genBtn, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(14) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("Save to Gallery", UiTheme.EMERALD, UiTheme.WHITE) {
            val bmp = currentBmp ?: return@btn
            val uri = MediaStudio.saveToGallery(this, bmp, titleEt.text.toString())
            if (uri != null) Toast.makeText(this, "Saved to Pictures/Sarvesh!", Toast.LENGTH_LONG).show()
            else Toast.makeText(this, "Gallery save fail", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        row.addView(btn("Share PNG", UiTheme.SOFT_RED, UiTheme.RED) {
            val bmp = currentBmp ?: return@btn
            val uri = MediaStudio.saveToGallery(this, bmp, titleEt.text.toString())
            if (uri != null) {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Share image"))
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        TextView(this).apply {
            text = "Honest note: Offline HD Studio bina internet/key 7 styles mein posters/logos/wallpapers banata hai. Photorealistic Nano Banana 2 images (`gemini-nano-banana-2.1` / `gemini-3.1-flash-image`) cloud API se banti hain — iske liye internet aur Gemini API key (image billing enabled) chahiye; 6 GB phone par locally diffusion chalana practical nahi hai."
            textSize = 10.5f; setTextColor(UiTheme.MUTED)
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }

        if (modeIdx == 1) {
            subEt.visibility = View.GONE
            titleEt.hint = "Detailed AI prompt (e.g. futuristic red sports car in Jaipur sunset, 4K)"
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        setContentView(root)
        renderOffline()
    }

    override fun onDestroy() {
        currentBmp?.recycle()
        currentBmp = null
        super.onDestroy()
    }
}
