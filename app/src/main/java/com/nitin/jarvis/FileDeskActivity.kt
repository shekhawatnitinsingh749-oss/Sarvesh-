package com.nitin.jarvis

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

// PC-style Offline File Desk, Code Scratchpad, and Sandboxed HTML/JS Live Preview
class FileDeskActivity : Activity() {
    companion object {
        private const val REQ_OPEN = 201
        private const val REQ_SAVE_AS = 202
        private const val DEFAULT_HTML = """<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
  body { font-family: sans-serif; background: #fff5f7; color: #26161a; padding: 20px; text-align: center; }
  .card { background: #fff; border: 1px solid #f1cfd7; border-radius: 18px; padding: 18px; }
  h2 { color: #d7193f; margin-top: 0; }
  input { padding: 10px; border-radius: 10px; border: 1px solid #f1cfd7; width: 90%; font-size: 16px; }
  button { margin-top: 10px; background: #d7193f; color: #fff; border: none; padding: 10px 18px; border-radius: 12px; font-weight: bold; }
  #out { margin-top: 12px; font-size: 18px; color: #12805c; font-weight: bold; }
</style>
</head>
<body>
  <div class="card">
    <h2>Sarvesh Offline Sandbox</h2>
    <p>Paste HTML/JS from Claude or edit your code &amp; run it live offline!</p>
    <input id="expr" placeholder="e.g. 25 * 8 + 10" value="25 * 8 + 10">
    <br><button onclick="calc()">Calculate</button>
    <div id="out"></div>
  </div>
<script>
  function calc() {
    var v = document.getElementById('expr').value.replace(/[^0-9+\-*/(). ]/g, '');
    try { document.getElementById('out').textContent = '= ' + Function('"use strict";return (' + v + ')')(); }
    catch(e) { document.getElementById('out').textContent = 'Invalid math'; }
  }
</script>
</body>
</html>"""
    }

    private lateinit var editor: EditText
    private lateinit var webPreview: WebView
    private lateinit var statsTv: TextView
    private lateinit var fileTitleTv: TextView
    private lateinit var tabRow: LinearLayout
    private var currentFile: File? = null
    private var previewOn = false

    private fun dp(v: Int) = UiTheme.dp(this, v)
    private fun scratchDir(): File = File(filesDir, "scratch").apply { mkdirs() }

    private fun ensureStarterFiles() {
        val dir = scratchDir()
        if ((dir.listFiles()?.size ?: 0) == 0) {
            File(dir, "app.html").writeText(DEFAULT_HTML)
            File(dir, "notes.txt").writeText("# Sarvesh Offline Scratchpad\nYahan notes, prompts ya code snippets save karein.\n")
        }
    }

    private fun refreshTabs() {
        tabRow.removeAllViews()
        val files = scratchDir().listFiles()?.sortedBy { it.name } ?: emptyList()
        for (f in files) {
            val active = currentFile?.absolutePath == f.absolutePath
            val tv = TextView(this).apply {
                text = f.name
                textSize = 11.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) UiTheme.WHITE else UiTheme.INK)
                background = if (active) UiTheme.gradientRound(this@FileDeskActivity, UiTheme.RED_LIGHT, UiTheme.RED, 12)
                else UiTheme.round(this@FileDeskActivity, UiTheme.SOFT_RED, 12, UiTheme.BORDER, 1)
                setPadding(dp(11), dp(6), dp(11), dp(6))
                setOnClickListener {
                    saveCurrent()
                    openScratchFile(f)
                }
            }
            tabRow.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
    }

    private fun openScratchFile(f: File) {
        currentFile = f
        fileTitleTv.text = f.name
        val txt = try { f.readText() } catch (_: Exception) { "" }
        editor.setText(txt)
        updateStats()
        refreshTabs()
        if (previewOn) renderPreview()
    }

    private fun saveCurrent() {
        val f = currentFile ?: return
        try { f.writeText(editor.text.toString()) } catch (_: Exception) {}
    }

    private fun updateStats() {
        val s = editor.text.toString()
        val lines = if (s.isEmpty()) 0 else s.count { it == '\n' } + 1
        statsTv.text = "$lines lines  •  ${s.length} chars  •  Offline Sandbox"
    }

    private fun renderPreview() {
        val raw = editor.text.toString()
        val html = if (raw.contains("<html", true) || raw.contains("<body", true) || raw.contains("<div", true) || raw.contains("<script", true)) {
            raw
        } else {
            val esc = raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            "<html><body style='font-family:monospace;white-space:pre-wrap;padding:16px;background:#fff5f7;color:#26161a'>$esc</body></html>"
        }
        webPreview.loadDataWithBaseURL("about:blank", html, "text/html", "UTF-8", null)
    }

    private fun btn(label: String, bg: Int = UiTheme.SOFT_RED, tc: Int = UiTheme.INK, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label; isAllCaps = false; textSize = 11.5f; setTextColor(tc)
            background = if (bg == UiTheme.RED) UiTheme.gradientRound(this@FileDeskActivity, UiTheme.RED_LIGHT, UiTheme.RED, 12)
            else UiTheme.round(this@FileDeskActivity, bg, 12)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { onClick() }
        }

    @SuppressLint("SetJavaScriptEnabled")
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

        ensureStarterFiles()

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.BG) }

        // Top Bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.CARD); setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val back = FrameLayout(this).apply {
            background = UiTheme.round(this@FileDeskActivity, UiTheme.SOFT_RED, 18)
            addView(UiTheme.iconView(this@FileDeskActivity, R.drawable.ic_back, UiTheme.RED, 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { saveCurrent(); finish() }
        }
        top.addView(back, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "File Desk & Sandbox"; textSize = 16.5f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD; tc.addView(this) }
        fileTitleTv = TextView(this).apply { text = "app.html"; textSize = 10.5f; setTextColor(UiTheme.RED); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })

        val modeBtn = btn("Live Preview", UiTheme.RED, UiTheme.WHITE) {}
        modeBtn.setOnClickListener {
            saveCurrent()
            previewOn = !previewOn
            if (previewOn) {
                editor.visibility = View.GONE
                webPreview.visibility = View.VISIBLE
                renderPreview()
                modeBtn.text = "Edit Code"
            } else {
                webPreview.visibility = View.GONE
                editor.visibility = View.VISIBLE
                modeBtn.text = "Live Preview"
            }
        }
        top.addView(modeBtn, LinearLayout.LayoutParams(-2, dp(36)))
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        root.addView(View(this).apply { setBackgroundColor(UiTheme.BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))

        // Tabs bar
        val tabScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setPadding(dp(10), dp(8), dp(10), dp(4)) }
        tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabScroll.addView(tabRow)
        root.addView(tabScroll, LinearLayout.LayoutParams(-1, -2))

        // Action Toolbar
        val toolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(2), dp(10), dp(6)) }
        fun addTool(lbl: String, onClick: () -> Unit) {
            toolRow.addView(btn(lbl, UiTheme.CARD, UiTheme.INK, onClick), LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        addTool("+ New") {
            val nmInput = EditText(this).apply { hint = "e.g. demo.html or note.txt" }
            AlertDialog.Builder(this).setTitle("Nayi file banao").setView(nmInput)
                .setPositiveButton("Create") { _, _ ->
                    val rawName = nmInput.text.toString().trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    if (rawName.isNotBlank()) {
                        saveCurrent()
                        val f = File(scratchDir(), rawName)
                        if (!f.exists()) f.writeText(if (rawName.endsWith(".html", true)) DEFAULT_HTML else "")
                        openScratchFile(f)
                    }
                }.setNegativeButton("Cancel", null).show()
        }
        addTool("Open") {
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                }, REQ_OPEN)
            } catch (_: Exception) { Toast.makeText(this, "File picker unavailable", Toast.LENGTH_SHORT).show() }
        }
        addTool("Save As") {
            saveCurrent()
            try {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TITLE, currentFile?.name ?: "sarvesh_note.txt")
                }, REQ_SAVE_AS)
            } catch (_: Exception) {}
        }
        addTool("Copy") {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("sarvesh_file", editor.text.toString()))
            Toast.makeText(this, "Copied!", Toast.LENGTH_SHORT).show()
        }
        root.addView(toolRow, LinearLayout.LayoutParams(-1, -2))

        // Workspace Area (Editor + Sandboxed Offline Preview WebView)
        val workspace = FrameLayout(this)
        editor = EditText(this).apply {
            setBackgroundColor(UiTheme.CARD)
            setTextColor(UiTheme.INK)
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(14), dp(12), dp(14), dp(12))
            hint = "Code ya notes yahan likho… (HTML/JS ko Live Preview se offline chalao)"
            setHintTextColor(UiTheme.MUTED)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { updateStats() }
            })
        }
        workspace.addView(editor, FrameLayout.LayoutParams(-1, -1))

        // Strictly sandboxed offline WebView: NO network, NO file access, NO content provider access
        webPreview = WebView(this).apply {
            visibility = View.GONE
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                blockNetworkImage = true
                setGeolocationEnabled(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
            }
        }
        workspace.addView(webPreview, FrameLayout.LayoutParams(-1, -1))
        root.addView(workspace, LinearLayout.LayoutParams(-1, 0, 1f))

        // Bottom Status Bar
        statsTv = TextView(this).apply {
            textSize = 11f; setTextColor(UiTheme.MUTED); setBackgroundColor(UiTheme.CARD)
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }
        root.addView(View(this).apply { setBackgroundColor(UiTheme.BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))
        root.addView(statsTv, LinearLayout.LayoutParams(-1, -2))

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        setContentView(root)
        val first = scratchDir().listFiles()?.sortedBy { it.name }?.firstOrNull()
        if (first != null) openScratchFile(first)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        if (requestCode == REQ_OPEN) {
            try {
                val content = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(200_000) } ?: ""
                val nm = "imported_" + (System.currentTimeMillis() % 10000) + ".txt"
                val f = File(scratchDir(), nm)
                f.writeText(content)
                openScratchFile(f)
            } catch (e: Exception) {
                Toast.makeText(this, "Open fail: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == REQ_SAVE_AS) {
            try {
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(editor.text.toString()) }
                Toast.makeText(this, "File exported!", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Save fail: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onPause() {
        saveCurrent()
        super.onPause()
    }

    override fun onDestroy() {
        saveCurrent()
        webPreview.destroy()
        super.onDestroy()
    }
}
