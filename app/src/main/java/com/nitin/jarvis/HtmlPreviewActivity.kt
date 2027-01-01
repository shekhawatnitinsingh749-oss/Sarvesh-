package com.nitin.jarvis

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

// Sandboxed local HTML/CSS/JS live previewer for apps/games created by Sarvesh AgentLoop (v2.9.16).
// Security: file access, content access, DOM storage, and external redirects are disabled!
class HtmlPreviewActivity : Activity() {
    private lateinit var webView: WebView
    private var fileName: String = ""
    private fun dp(v: Int) = UiTheme.dp(this, v)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = 0xFF0C1017.toInt()

        val requested = intent.getStringExtra("file").orEmpty().trim()
        val targetFile = if (requested.isNotBlank()) {
            AgentTools.wsList(this).firstOrNull { it.name.equals(AgentTools.safeFileName(requested), true) }
        } else {
            AgentTools.latestHtmlFile(this)
        }
        fileName = targetFile?.name.orEmpty()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0C1017.toInt())
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF131A26.toInt())
            setPadding(dp(10), dp(10), dp(12), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@HtmlPreviewActivity, 0xFF1F2A3C.toInt(), 16)
            addView(UiTheme.iconView(this@HtmlPreviewActivity, R.drawable.ic_back, 0xFF67E8F9.toInt(), 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(34), dp(34)))
        TextView(this).apply {
            text = if (fileName.isNotBlank()) "Live Preview • $fileName" else "Live Preview"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiTheme.WHITE)
            top.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        }
        TextView(this).apply {
            text = "Reload"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF6EE7B7.toInt())
            background = UiTheme.round(this@HtmlPreviewActivity, 0xFF0E2A22.toInt(), 10)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { loadCurrent() }
            top.addView(this, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        TextView(this).apply {
            text = "Share"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF93C5FD.toInt())
            background = UiTheme.round(this@HtmlPreviewActivity, 0xFF172554.toInt(), 10)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { shareCode() }
            top.addView(this)
        }
        root.addView(top)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString().orEmpty()
                    if (url.startsWith("https://sarvesh.local/")) return false
                    Toast.makeText(this@HtmlPreviewActivity, "Sandbox preview: external link blocked", Toast.LENGTH_SHORT).show()
                    return true
                }
            }
        }
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)
        loadCurrent()
    }

    private fun loadCurrent() {
        val html = if (fileName.isNotBlank()) AgentTools.wsRead(this, fileName) else null
        if (html == null) {
            val empty = "<html><body style='background:#0c1017;color:#cbd5e1;font-family:sans-serif;padding:28px;text-align:center'><h3>Koi HTML file nahi mili</h3><p>Agent Console mein 'Build Calculator App' dabao ya goal likhkar Run Agent chalao!</p></body></html>"
            webView.loadDataWithBaseURL("https://sarvesh.local/", empty, "text/html", "UTF-8", null)
        } else {
            webView.loadDataWithBaseURL("https://sarvesh.local/", html, "text/html", "UTF-8", null)
        }
    }

    private fun shareCode() {
        val code = if (fileName.isNotBlank()) AgentTools.wsRead(this, fileName) else null
        if (code.isNullOrBlank()) {
            Toast.makeText(this, "Share karne ke liye koi HTML file nahi hai.", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            putExtra(Intent.EXTRA_TEXT, code)
        }, "Share $fileName"))
    }

    override fun onDestroy() {
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }
}
