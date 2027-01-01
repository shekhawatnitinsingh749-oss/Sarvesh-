package com.nitin.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

// Modern Plugin Store & Custom Extension Manager (Macro & HTTPS Webhook plugins — voice-triggerable!).
class PluginStoreActivity : Activity() {
    private lateinit var installedBox: LinearLayout
    private lateinit var templateBox: LinearLayout
    private fun dp(v: Int) = UiTheme.dp(this, v)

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

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.CARD); setPadding(dp(12), dp(10), dp(14), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@PluginStoreActivity, UiTheme.SOFT_RED, 18)
            addView(UiTheme.iconView(this@PluginStoreActivity, R.drawable.ic_back, UiTheme.RED, 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Plugin Store & Extensions"; textSize = 16.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK); tc.addView(this) }
        TextView(this).apply { text = "Voice Macros • Safe HTTPS Webhooks • JSON Import/Export"; textSize = 10f; setTextColor(UiTheme.MUTED); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(top)
        root.addView(View(this).apply { setBackgroundColor(UiTheme.BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(28)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun btn(lbl: String, bg: Int, fg: Int, onClick: () -> Unit) = Button(this).apply {
            text = lbl; isAllCaps = false; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg)
            background = if (bg == UiTheme.RED) UiTheme.gradientRound(this@PluginStoreActivity, UiTheme.RED_LIGHT, UiTheme.RED, 12)
            else UiTheme.round(this@PluginStoreActivity, bg, 12)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { onClick() }
        }

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(btn("+ Add Custom Plugin", UiTheme.RED, UiTheme.WHITE) { showAddDialog(null) }, LinearLayout.LayoutParams(0, dp(42), 1.4f).apply { rightMargin = dp(4) })
        actionRow.addView(btn("Export", UiTheme.SOFT_RED, UiTheme.RED) {
            val json = PluginManager.exportJson(this)
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("sarvesh_plugins", json))
            Toast.makeText(this, "Plugins JSON copied!", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(42), 0.8f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        actionRow.addView(btn("Import", UiTheme.EMERALD, UiTheme.WHITE) { showImportDialog() }, LinearLayout.LayoutParams(0, dp(42), 0.8f).apply { leftMargin = dp(3) })
        body.addView(actionRow)

        TextView(this).apply {
            text = "Installed Plugins"
            textSize = 13.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(4) })
        }
        installedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(installedBox)

        TextView(this).apply {
            text = "1-Tap Built-in Templates"
            textSize = 13.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16); bottomMargin = dp(4) })
        }
        templateBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(templateBox)

        TextView(this).apply {
            text = "Safety note: Webhooks sirf HTTPS allow karte hain aur koi untrusted executable code run nahi hota. Add karne ke baad bas trigger word boliye (e.g. 'mausam Jaipur' ya 'focus mode')!"
            textSize = 10.5f; setTextColor(UiTheme.MUTED)
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }

        renderInstalled()
        renderTemplates()

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)
    }

    private fun renderInstalled() {
        installedBox.removeAllViews()
        val list = PluginManager.list(this)
        if (list.isEmpty()) {
            TextView(this).apply {
                text = "Abhi koi plugin installed nahi hai. Neeche se 1-tap template add karo ya '+ Add Custom Plugin' dabao!"
                textSize = 12f; setTextColor(UiTheme.MUTED)
                background = UiTheme.round(this@PluginStoreActivity, UiTheme.CARD, 14, UiTheme.BORDER, 1)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                installedBox.addView(this)
            }
            return
        }
        for (pl in list) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiTheme.round(this@PluginStoreActivity, UiTheme.CARD, 16, UiTheme.BORDER, 1)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            TextView(this).apply { text = pl.name; textSize = 13.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK); col.addView(this) }
            TextView(this).apply {
                text = "Bol: \"${pl.trigger}\"  •  ${pl.kind.uppercase()}"
                textSize = 10.5f; setTextColor(UiTheme.RED); col.addView(this)
            }
            head.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            val sw = Switch(this).apply {
                isChecked = pl.enabled
                setOnCheckedChangeListener { _, on -> PluginManager.setEnabled(this@PluginStoreActivity, pl.id, on) }
            }
            head.addView(sw)
            card.addView(head)
            TextView(this).apply {
                text = pl.payload.take(70)
                textSize = 10.5f; setTextColor(UiTheme.MUTED)
                card.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }
            val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun sm(lbl: String, bg: Int, fg: Int, fn: () -> Unit) = Button(this).apply {
                text = lbl; isAllCaps = false; textSize = 11f; setTextColor(fg)
                background = UiTheme.round(this@PluginStoreActivity, bg, 10)
                setOnClickListener { fn() }
            }
            btns.addView(sm("Test Run", UiTheme.EMERALD, UiTheme.WHITE) {
                Toast.makeText(this, "Running '${pl.name}'…", Toast.LENGTH_SHORT).show()
                val lg = getSharedPreferences("j", MODE_PRIVATE).getString("lang", "hinglish") ?: "hinglish"
                Thread {
                    val (say, det) = PluginManager.execute(this, pl, "Jaipur", lg)
                    runOnUiThread {
                        AlertDialog.Builder(this).setTitle(pl.name).setMessage(if (det.isNotBlank()) det else say).setPositiveButton("OK", null).show()
                    }
                }.start()
            }, LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(4) })
            btns.addView(sm("Edit", UiTheme.SOFT_RED, UiTheme.RED) { showAddDialog(pl) }, LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(4) })
            btns.addView(sm("Del", UiTheme.BG, UiTheme.MUTED) { PluginManager.delete(this, pl.id); renderInstalled() }, LinearLayout.LayoutParams(-2, dp(34)))
            card.addView(btns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            installedBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        }
    }

    private fun renderTemplates() {
        templateBox.removeAllViews()
        for (tpl in PluginManager.TEMPLATES) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = UiTheme.round(this@PluginStoreActivity, UiTheme.CARD, 14, UiTheme.BORDER, 1)
                setPadding(dp(12), dp(10), dp(10), dp(10))
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            TextView(this).apply { text = "${tpl.name} (${tpl.kind})"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK); col.addView(this) }
            TextView(this).apply { text = tpl.description; textSize = 10.5f; setTextColor(UiTheme.MUTED); col.addView(this) }
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply {
                text = "Add"; isAllCaps = false; textSize = 11.5f; setTextColor(UiTheme.WHITE)
                background = UiTheme.round(this@PluginStoreActivity, UiTheme.RED, 10)
                setOnClickListener {
                    if (tpl.id == "tpl_telegram") {
                        showAddDialog(tpl.copy(id = "pl_${System.currentTimeMillis()}"))
                    } else {
                        PluginManager.upsert(this@PluginStoreActivity, tpl.copy(id = tpl.id))
                        Toast.makeText(this@PluginStoreActivity, "${tpl.name} installed! Boliye: '${tpl.trigger}'", Toast.LENGTH_SHORT).show()
                        renderInstalled()
                    }
                }
            }, LinearLayout.LayoutParams(-2, dp(34)).apply { leftMargin = dp(6) })
            templateBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
    }

    private fun showAddDialog(existing: SarveshPlugin?) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(4)) }
        fun field(h: String, v: String) = EditText(this).apply {
            hint = h; setText(v); textSize = 13f
            box.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        val nameEt = field("Plugin Name (e.g. News Check)", existing?.name.orEmpty())
        val trigEt = field("Voice Trigger (e.g. mausam / news)", existing?.trigger.orEmpty())
        var kind = existing?.kind ?: "webhook"
        var method = existing?.method ?: "GET"
        box.addView(UiTheme.segmentedPills(this, listOf("HTTPS Webhook", "Offline Macro"), if (kind == "macro") 1 else 0) {
            kind = if (it == 1) "macro" else "webhook"
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val payEt = field("HTTPS URL ({{query}}) ya Macro (; separated)", existing?.payload.orEmpty())
        val authEt = field("Optional Authorization Header (Bearer ...)", existing?.authHeader.orEmpty())
        box.addView(UiTheme.segmentedPills(this, listOf("GET", "POST"), if (method == "POST") 1 else 0) {
            method = if (it == 1) "POST" else "GET"
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add Custom Plugin" else "Edit Plugin")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val pl = SarveshPlugin(
                    id = existing?.id ?: "pl_${System.currentTimeMillis()}",
                    name = nameEt.text.toString().trim(),
                    trigger = trigEt.text.toString().trim().lowercase(),
                    kind = kind,
                    payload = payEt.text.toString().trim(),
                    method = method,
                    authHeader = authEt.text.toString().trim(),
                    enabled = true
                )
                val err = PluginManager.upsert(this, pl)
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                else {
                    Toast.makeText(this, "Plugin saved! Bol kar chalao: '${pl.trigger}'", Toast.LENGTH_SHORT).show()
                    renderInstalled()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showImportDialog() {
        val et = EditText(this).apply { hint = "Paste plugins JSON array here"; minLines = 4 }
        AlertDialog.Builder(this)
            .setTitle("Import Plugins JSON")
            .setView(et)
            .setPositiveButton("Import") { _, _ ->
                val cnt = PluginManager.importJson(this, et.text.toString())
                Toast.makeText(this, if (cnt > 0) "$cnt plugin(s) imported!" else "Valid plugins JSON nahi mila.", Toast.LENGTH_SHORT).show()
                renderInstalled()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
