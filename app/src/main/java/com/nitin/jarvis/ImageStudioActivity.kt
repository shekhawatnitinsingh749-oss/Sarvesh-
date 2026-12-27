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

// Offline Image Studio: creates high-res posters, logos, wallpapers, and graphic cards right on device
class ImageStudioActivity : Activity() {
    private var styleIdx = 0
    private var ratioIdx = 0
    private var currentBmp: Bitmap? = null

    private lateinit var previewImg: ImageView
    private lateinit var titleEt: EditText
    private lateinit var subEt: EditText

    private fun dp(v: Int) = UiTheme.dp(this, v)

    private fun render() {
        val next = MediaStudio.generateGraphic(
            titleEt.text.toString(),
            subEt.text.toString(),
            styleIdx,
            ratioIdx
        )
        previewImg.setImageBitmap(next)
        currentBmp?.recycle()
        currentBmp = next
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

        val initTitle = intent.getStringExtra("prompt").orEmpty().ifBlank { "Sarvesh V2.9" }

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
        TextView(this).apply { text = "Image Studio (Offline)"; textSize = 16.5f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD; tc.addView(this) }
        TextView(this).apply { text = "Posters, Logos, Wallpapers & Cards (PNG)"; textSize = 10f; setTextColor(UiTheme.MUTED); tc.addView(this) }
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
        card.addView(previewImg, LinearLayout.LayoutParams(-1, dp(290)))
        body.addView(card)

        // Controls
        fun field(hint: String, valTxt: String) = EditText(this).apply {
            this.hint = hint; setText(valTxt); setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED)
            background = UiTheme.round(this@ImageStudioActivity, UiTheme.CARD, 14, UiTheme.BORDER, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        titleEt = field("Main Title / Logo Text", initTitle)
        subEt = field("Subtitle (optional)", "Made offline with Sarvesh")

        TextView(this).apply {
            text = "Style"; textSize = 12f; setTextColor(UiTheme.MUTED); typeface = Typeface.DEFAULT_BOLD
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(4) })
        }
        body.addView(UiTheme.segmentedPills(this, MediaStudio.styleNames, styleIdx) { pos ->
            styleIdx = pos; render()
        })

        TextView(this).apply {
            text = "Size / Aspect"; textSize = 12f; setTextColor(UiTheme.MUTED); typeface = Typeface.DEFAULT_BOLD
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(4) })
        }
        body.addView(UiTheme.segmentedPills(this, MediaStudio.ratioNames, ratioIdx) { pos ->
            ratioIdx = pos; render()
        })

        fun btn(label: String, bg: Int, tc: Int, onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; textSize = 13f; setTextColor(tc)
            background = if (bg == UiTheme.RED) UiTheme.gradientRound(this@ImageStudioActivity, UiTheme.RED_LIGHT, UiTheme.RED, 14)
            else UiTheme.round(this@ImageStudioActivity, bg, 14)
            setOnClickListener { onClick() }
        }

        body.addView(btn("Generate / Update Preview", UiTheme.RED, UiTheme.WHITE) { render() },
            LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(14) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("Save to Gallery", UiTheme.EMERALD, UiTheme.WHITE) {
            render()
            val bmp = currentBmp ?: return@btn
            val uri = MediaStudio.saveToGallery(this, bmp, titleEt.text.toString())
            if (uri != null) Toast.makeText(this, "Saved to Pictures/Sarvesh!", Toast.LENGTH_LONG).show()
            else Toast.makeText(this, "Gallery save fail", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        row.addView(btn("Share PNG", UiTheme.SOFT_RED, UiTheme.RED) {
            render()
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
            text = "Note: Built-in offline studio instant posters, logos, wallpapers aur graphic cards banata hai. Photorealistic diffusion image generation 6 GB phone par practical nahi hai."
            textSize = 11f; setTextColor(UiTheme.MUTED)
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        setContentView(root)
        render()
    }

    override fun onDestroy() {
        currentBmp?.recycle()
        currentBmp = null
        super.onDestroy()
    }
}
