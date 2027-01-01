package com.nitin.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Advanced Memory & Searchable Chat History Dashboard (v3.0, Futuristic Dark UI).
 * Real features: categories, add/edit/delete, privacy toggle, export, and live search.
 */
class MemoryDashboardActivity : Activity() {
    private lateinit var memBox: LinearLayout
    private lateinit var chatBox: LinearLayout
    private lateinit var searchEt: EditText
    private lateinit var countTv: TextView
    private var activeCat = "all"
    private fun dp(v: Int) = UiTheme.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = 0xFF080C14.toInt()
        @Suppress("DEPRECATION")
        window.navigationBarColor = 0xFF080C14.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF080C14.toInt())
        }

        // Top Bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF101725.toInt()); setPadding(dp(12), dp(12), dp(14), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@MemoryDashboardActivity, 0xFF1B253A.toInt(), 18)
            addView(UiTheme.iconView(this@MemoryDashboardActivity, R.drawable.ic_back, 0xFF22D3EE.toInt(), 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Memory & History Hub"; textSize = 16.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); tc.addView(this) }
        countTv = TextView(this).apply { textSize = 10.5f; setTextColor(0xFF67E8F9.toInt()); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(top)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(28)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun card(title: String, sub: String): LinearLayout {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiTheme.round(this@MemoryDashboardActivity, 0xFF101725.toInt(), 18, 0xFF23304A.toInt(), 1)
                setPadding(dp(13), dp(12), dp(13), dp(12))
            }
            TextView(this).apply { text = title; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); c.addView(this) }
            TextView(this).apply { text = sub; textSize = 10.5f; setTextColor(0xFF94A3B8.toInt()); c.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }) }
            body.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            return c
        }
        fun btn(lbl: String, bg: Int, fn: () -> Unit) = Button(this).apply {
            text = lbl; isAllCaps = false; textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE)
            background = UiTheme.round(this@MemoryDashboardActivity, bg, 11)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { fn() }
        }

        // Controls card
        val cCtrl = card("Privacy & Search", "100% phone par local — cloud upload sirf context ke liye jab online ho")
        val (memRow, _) = UiTheme.switchRow(
            this, "Use Long-Term Memory in AI Context", "OFF karne par AI purani memories nahi bhejega",
            MemoryStore.isMemoryEnabled(this)
        ) { MemoryStore.setMemoryEnabled(this, it) }
        (memRow.getChildAt(0) as? LinearLayout)?.let { tc2 ->
            (tc2.getChildAt(0) as? TextView)?.setTextColor(UiTheme.WHITE)
            (tc2.getChildAt(1) as? TextView)?.setTextColor(0xFF94A3B8.toInt())
        }
        cCtrl.addView(memRow)
        searchEt = EditText(this).apply {
            hint = "Memories ya chat history search karo…"
            setTextColor(UiTheme.WHITE); setHintTextColor(0xFF64748B.toInt()); textSize = 13f
            background = UiTheme.round(this@MemoryDashboardActivity, 0xFF0A0F1A.toInt(), 12, 0xFF23304A.toInt(), 1)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) { renderAll() }
            })
            cCtrl.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actRow.addView(btn("+ Add Memory", 0xFF0891B2.toInt()) { showAddOrEditDialog(null) }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(4) })
        actRow.addView(btn("Export", 0xFF059669.toInt()) {
            val txt = MemoryStore.exportText(this)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, txt)
            }, "Export Sarvesh Memory"))
        }, LinearLayout.LayoutParams(0, dp(38), 0.7f).apply { leftMargin = dp(2); rightMargin = dp(2) })
        actRow.addView(btn("Wipe", 0xFFBE123C.toInt()) {
            AlertDialog.Builder(this)
                .setTitle("Saari memory delete karein?")
                .setMessage("Saved notes, facts aur chat history delete ho jayegi.")
                .setPositiveButton("Delete All") { _, _ ->
                    MemoryStore.clearNotes(this)
                    ChatStore.clear(this)
                    renderAll()
                }
                .setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(0, dp(38), 0.7f).apply { leftMargin = dp(4) })
        cCtrl.addView(actRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // Category pills
        val cats = listOf("all") + MemoryStore.CATEGORIES
        val pillRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pillTvs = ArrayList<TextView>()
        fun paintPills() {
            cats.forEachIndexed { idx, cat ->
                val active = cat == activeCat
                pillTvs[idx].background = UiTheme.round(this, if (active) 0xFF22D3EE.toInt() else 0xFF1A2438.toInt(), 10)
                pillTvs[idx].setTextColor(if (active) 0xFF080C14.toInt() else 0xFFCBD5E1.toInt())
                pillTvs[idx].typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }
        cats.forEachIndexed { i, cat ->
            val tv = TextView(this).apply {
                text = cat.replaceFirstChar { it.uppercase() }
                textSize = 11f; gravity = Gravity.CENTER
                setPadding(dp(6), dp(7), dp(6), dp(7))
                setOnClickListener { activeCat = cat; paintPills(); renderAll() }
            }
            pillTvs.add(tv)
            pillRow.addView(tv, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dp(4) })
        }
        paintPills()
        cCtrl.addView(pillRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val cMem = card("Saved Long-Term Memories", "Tap karke Edit ya Delete karein")
        memBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; cMem.addView(this) }

        val cChat = card("Searchable Chat History", "Latest matching messages (timestamps ke saath)")
        chatBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; cChat.addView(this) }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)
        renderAll()
    }

    private fun showAddOrEditDialog(existing: MemoryItem?) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(6)) }
        val et = EditText(this).apply {
            hint = "Memory / preference likho…"
            setText(existing?.text.orEmpty())
            minLines = 2
            box.addView(this)
        }
        val catNames = MemoryStore.CATEGORIES.toTypedArray()
        val spn = Spinner(this).apply {
            adapter = ArrayAdapter(this@MemoryDashboardActivity, android.R.layout.simple_spinner_dropdown_item, catNames)
            val idx = catNames.indexOf(existing?.category ?: "note").coerceAtLeast(0)
            setSelection(idx)
            box.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        val b = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "New Memory Add Karein" else "Memory Edit Karein")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val txt = et.text.toString().trim()
                val cat = catNames[spn.selectedItemPosition]
                if (txt.isNotBlank()) {
                    if (existing == null) MemoryStore.addNote(this, txt, cat)
                    else MemoryStore.updateItem(this, existing.id, txt, cat)
                    renderAll()
                }
            }
            .setNegativeButton("Cancel", null)
        if (existing != null) {
            b.setNeutralButton("Delete") { _, _ ->
                MemoryStore.deleteById(this, existing.id)
                renderAll()
            }
        }
        b.show()
    }

    private fun renderAll() {
        val q = if (::searchEt.isInitialized) searchEt.text.toString() else ""
        val allMem = MemoryStore.listItems(this, activeCat)
        val filteredMem = MemoryStore.searchItems(allMem, q)
        val allChat = ChatStore.load(this)
        val filteredChat = ChatStore.searchEntries(allChat, q).takeLast(30).reversed()
        countTv.text = "Memories: ${allMem.size} • Chats: ${allChat.size} • Vault: ${if (MemoryStore.isMemoryEnabled(this)) "ACTIVE" else "PAUSED"}"

        val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        memBox.removeAllViews()
        if (filteredMem.isEmpty()) {
            TextView(this).apply {
                text = "Koi matching memory nahi mili."
                textSize = 12f; setTextColor(0xFF94A3B8.toInt()); memBox.addView(this)
            }
        } else {
            for (item in filteredMem.reversed()) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiTheme.round(this@MemoryDashboardActivity, 0xFF0A0F1A.toInt(), 12, 0xFF1E293B.toInt(), 1)
                    setPadding(dp(11), dp(9), dp(11), dp(9))
                    setOnClickListener { showAddOrEditDialog(item) }
                }
                val tag = "[${item.category.uppercase(Locale.ROOT)}] • ${if (item.ts > 0L) df.format(Date(item.ts)) else "saved"}"
                TextView(this).apply { text = tag; textSize = 9.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF22D3EE.toInt()); row.addView(this) }
                TextView(this).apply { text = item.text; textSize = 12.5f; setTextColor(UiTheme.WHITE); row.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) }) }
                memBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }
        }

        chatBox.removeAllViews()
        if (filteredChat.isEmpty()) {
            TextView(this).apply {
                text = "Koi matching chat message nahi mila."
                textSize = 12f; setTextColor(0xFF94A3B8.toInt()); chatBox.addView(this)
            }
        } else {
            for (entry in filteredChat) {
                val who = if (entry.role == "u") "YOU" else "SARVESH"
                val fg = if (entry.role == "u") 0xFFFB7185.toInt() else 0xFF34D399.toInt()
                val whenStr = if (entry.ts > 0L) " • ${df.format(Date(entry.ts))}" else ""
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiTheme.round(this@MemoryDashboardActivity, 0xFF0A0F1A.toInt(), 11)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
                TextView(this).apply { text = "$who$whenStr"; textSize = 9.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg); card.addView(this) }
                TextView(this).apply { text = entry.text.take(260); textSize = 12f; setTextColor(0xFFE2E8F0.toInt()); card.addView(this) }
                chatBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            }
        }
    }
}
